import SwiftUI
import QuartzCore

/// 迷你播放器 → 全屏播放页的「单一形变表面」状态。
///
/// 对齐 Android `PlayerHost` / `PlayerMorphSurface` 的做法：
/// - `progress` 0 = 完全贴合底栏迷你条，1 = 完全展开为全屏播放页；
/// - 播放页本身被放进**同一张**从迷你条长到全屏的卡片里：容器 frame、圆角、
///   背景透明度、封面的位置 / 尺寸 / 圆角全部由 `progress` 连续插值；
/// - 不再有「形变封面层 + 底下完整播放页」两套视图的交接，因此末帧不可能出现
///   两层像素对不齐的缝。
///
/// 进度由 CADisplayLink 逐帧驱动的解析弹簧推进（等价 Compose 的
/// `Animatable.animateTo(spring)`）：拖拽时直接 `setProgress` 跟手，
/// 松手后 `animate(to:)` 从当前进度接续。这样订阅者每帧拿到的是真实插值，
/// 不依赖 SwiftUI 事务动画，叶子 modifier 只做 GPU 变换、不重建视图树。
///
/// 这个对象只保存轻量的进度与几何，绝不持有 AppState / 播放队列，
/// 避免展开动画期间触发业务层的大对象重算。
/// 高频形变进度独立容器：仅由 `PlayerSurfaceHost` 与播放页内的 3 个轻量叶子 modifier 订阅。
/// 与 `PlayerMorphModel` 的低频展示状态（`isPresenting`）彻底解耦，确保 120fps 展开/收起期间
/// 底栏迷你播放器 (`ClioMiniPlayerBar` / `NativeAppleMusicAccessoryBar`) 零重绘，且卡片裁切与内部封面
/// 严格同帧步进，消除 Combine 转发延迟与量化跳阶。
final class MorphProgressState: ObservableObject {
    @Published var progress: CGFloat = 0

    init(initial: CGFloat = 0) {
        self.progress = initial
    }
}

/// 迷你条的真实排版风格：供 `SurfaceMiniContent` 镜像对应底栏的几何、字体与按钮布局，
/// 确保收起末段归位交接时歌名、歌手与播控按钮零横向跳变、零字号闪动。
enum MiniBarStyle: Equatable {
    case nativeLiquidAccessory
    case floatingCard
}

final class PlayerMorphModel: ObservableObject {
    /// 高频进度（0 = 底栏迷你态，1 = 全屏态），独立发布，不惊动底栏。
    let progressState = MorphProgressState(initial: 0)

    /// 便捷读写当前进度（同步写入 `progressState.progress`）。
    var progress: CGFloat {
        progressState.progress
    }

    /// 是否正在展示全屏播放页（底栏根据它隐藏/恢复）。
    @Published private(set) var isPresenting: Bool = false

    /// 迷你条整条胶囊（玻璃底）在全局坐标中的 frame、圆角与排版风格。
    /// 非 @Published：只在宿主展开瞬间读取，避免滚动或布局期间触发底栏重绘。
    private(set) var miniBarFrame: CGRect?
    private(set) var miniBarCornerRadius: CGFloat = 26
    private(set) var miniBarStyle: MiniBarStyle = .floatingCard

    /// 迷你条封面在全局坐标中的 frame 与圆角（形变封面的起点）。
    private(set) var miniCoverFrame: CGRect?
    private(set) var miniCoverCornerRadius: CGFloat = 12

    var hasMiniAnchor: Bool {
        guard let bar = miniBarFrame, let cover = miniCoverFrame else { return false }
        return bar.width > 1 && bar.height > 1 && cover.width > 1 && cover.height > 1
    }

    /// 迷你条的淡出系数。
    ///
    /// 单一表面的迷你内容与底栏 1:1 同位同排版：表面一出现（p = 0 时卡片
    /// 恰好盖住底栏），底栏就整条隐藏，由表面接管，避免两层文字重影。
    /// 收起完成后（isPresenting = false）底栏立即恢复，此时卡片已卸载。
    var miniBarOpacity: Double {
        isPresenting ? 0 : 1
    }

    // MARK: - 弹簧驱动

    private var displayLink: CADisplayLink?
    private var springTarget: CGFloat = 0
    private var springStart: CGFloat = 0
    private var springStartVelocity: CGFloat = 0
    private var springVelocity: CGFloat = 0
    private var springStartTime: CFTimeInterval = 0
    private var springCompletion: (() -> Void)?
    private var lastSetProgressTime: CFTimeInterval = 0

    /// 临界阻尼弹簧参数（damping = 1.0）：零过冲、零撞墙回弹、末段平滑收束至零速度。
    private var springResponse: CGFloat = 0.38
    private var springDamping: CGFloat = 1.0

    /// 中途打断收起、重新展开的信号计数（供宿主复位 isClosing）。
    @Published private(set) var reopenSignal: Int = 0

    /// 验收辅助：可通过 UserDefaults `clioMorphSlowMo` 把弹簧放慢（例如 2.0 = 2 秒收敛）。
    /// 正常用户不会设置该键；仅用于 VM 逐帧抓帧验收。
    private func currentSlowMoMultiplier() -> CGFloat {
        let v = UserDefaults.standard.double(forKey: "clioMorphSlowMo")
        return v > 0.1 ? CGFloat(v) : 1.0
    }

    deinit {
        displayLink?.invalidate()
    }

    /// 从当前进度向 target 跑一条带初速度连续的解析弹簧；每帧写 @Published progress。
    /// 中途再次调用会从当前进度与当前速度重新起弹簧（收起 / 展开可随时丝滑打断）。
    func animate(to target: CGFloat, initialVelocity: CGFloat? = nil, completion: (() -> Void)? = nil) {
        let inheritedVelocity = initialVelocity ?? springVelocity
        stopAnimation()
        springTarget = max(0, min(1, target))
        springStart = progress
        // 验收慢放：clioMorphSlowMo = 响应时间倍率（2.0 ≈ 2 秒收敛）。
        springResponse = 0.38 * currentSlowMoMultiplier()
        let w0 = 2 * CGFloat.pi / max(0.05, springResponse)
        let clampedVel = max(-8, min(8, inheritedVelocity))
        // 临界阻尼零过冲解析上界：沿朝向 target 方向的初速度不超过 w0 * |y0|，
        // 数学上严格保证任意快滑或中途打断下都不会冲过 0 / 1 边界产生末端回弹或硬截断。
        let y0 = springStart - springTarget
        if y0 < 0 {
            springStartVelocity = min(clampedVel, w0 * abs(y0))
        } else if y0 > 0 {
            springStartVelocity = max(clampedVel, -w0 * abs(y0))
        } else {
            springStartVelocity = 0
        }
        springVelocity = springStartVelocity
        springCompletion = completion
        if abs(springTarget - springStart) < 0.0003 && abs(springStartVelocity) < 0.015 {
            progressState.progress = springTarget
            springVelocity = 0
            let done = springCompletion
            springCompletion = nil
            done?()
            return
        }
        let link = CADisplayLink(target: DisplayLinkProxy(self), selector: #selector(DisplayLinkProxy.step(_:)))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        springStartTime = CACurrentMediaTime()
        displayLink = link
        link.add(to: .main, forMode: .common)
    }

    /// 停止当前弹簧（进度停在原地）。
    func stopAnimation() {
        displayLink?.invalidate()
        displayLink = nil
        springCompletion = nil
        springVelocity = 0
    }

    private func stepFrame(_ time: CFTimeInterval) {
        let t = max(0, time - springStartTime)
        let w0 = 2 * CGFloat.pi / max(0.05, springResponse)
        let z = springDamping
        let y0 = springStart - springTarget
        let v0 = springStartVelocity
        let y: CGFloat
        let v: CGFloat
        if z < 1 {
            let wd = w0 * (1 - z * z).squareRoot()
            let decay = exp(-z * w0 * t)
            let c1 = y0
            let c2 = (v0 + z * w0 * y0) / wd
            let cosTerm = cos(wd * t)
            let sinTerm = sin(wd * t)
            y = decay * (c1 * cosTerm + c2 * sinTerm)
            v = decay * ((c2 * wd - z * w0 * c1) * cosTerm - (c1 * wd + z * w0 * c2) * sinTerm)
        } else {
            let decay = exp(-w0 * t)
            let c1 = y0
            let c2 = v0 + w0 * y0
            y = decay * (c1 + c2 * t)
            v = decay * (c2 - w0 * (c1 + c2 * t))
        }
        let raw = springTarget + y
        let clamped = max(0, min(1, raw))
        springVelocity = v
        let settled = (abs(clamped - springTarget) < 0.00035 && abs(v) < 0.015 && t > springResponse * 0.4)
            || t > springResponse * 3.0
        let nextProgress = settled ? springTarget : clamped
        if abs(nextProgress - progressState.progress) > 0.00005 || settled {
            progressState.progress = nextProgress
        }
        if settled {
            // 先取出完成回调再 stopAnimation()，避免回调被提前清成 nil！
            let done = springCompletion
            stopAnimation()
            done?()
        }
    }

    /// CADisplayLink 需要 Objective-C 兼容 target；用代理弱持有模型避免循环。
    private final class DisplayLinkProxy: NSObject {
        private weak var model: PlayerMorphModel?
        init(_ model: PlayerMorphModel) { self.model = model }
        @objc func step(_ link: CADisplayLink) {
            guard let model else {
                link.invalidate()
                return
            }
            // 使用 vsync 目标呈现时间戳，消除主线程调度抖动造成的步长不均。
            let ts = link.targetTimestamp > 0 ? link.targetTimestamp : CACurrentMediaTime()
            model.stepFrame(ts)
        }
    }

    // MARK: - 生命周期

    /// 在插入全屏表面之前调用：先让卡片以 0 进度、贴合迷你条的尺寸布局，
    /// 避免首帧闪一下全屏。
    func prepareForPresentation() {
        stopAnimation()
        progressState.progress = 0
    }

    /// 全屏表面真正出现后调用。
    func beginPresenting() {
        isPresenting = true
    }

    /// 收起完成、表面卸载后调用。
    ///
    /// 刻意不再把 progress 改回 1：卸载与模型更新即使被 SwiftUI 拆到相邻两帧，
    /// 也不会让已经落回迷你条的卡片瞬间跳回全屏态。下一次展开前
    /// `prepareForPresentation()` 会把 progress 归零。
    func finishPresentation() {
        stopAnimation()
        isPresenting = false
    }

    /// 若播放页正在收起途中被再次点开，发出打断信号恢复展开。
    func requestReopen() {
        reopenSignal &+= 1
    }

    // MARK: - 进度

    func setProgress(_ value: CGFloat) {
        stopAnimation()
        let now = CACurrentMediaTime()
        let clamped = max(0, min(1, value))
        let dt = now - lastSetProgressTime
        if dt > 0.002 && dt < 0.12 {
            let instVel = (clamped - progress) / CGFloat(dt)
            springVelocity = max(-6, min(6, instVel * 0.5))
        } else {
            springVelocity = 0
        }
        lastSetProgressTime = now
        guard abs(clamped - progress) > 0.0003 || clamped == 0 || clamped == 1 else { return }
        progressState.progress = clamped
    }

    // MARK: - 锚点

    func updateMiniBarFrame(_ frame: CGRect, cornerRadius: CGFloat, style: MiniBarStyle) {
        let f = frame.standardized
        guard f.width > 1, f.height > 1, f.origin.x.isFinite, f.origin.y.isFinite else { return }
        if let old = miniBarFrame,
           abs(old.minX - f.minX) < 0.5,
           abs(old.minY - f.minY) < 0.5,
           abs(old.width - f.width) < 0.5,
           abs(old.height - f.height) < 0.5,
           abs(miniBarCornerRadius - cornerRadius) < 0.5,
           miniBarStyle == style {
            return
        }
        miniBarFrame = f
        miniBarCornerRadius = cornerRadius
        miniBarStyle = style
    }

    func updateMiniCoverFrame(_ frame: CGRect, cornerRadius: CGFloat) {
        let f = frame.standardized
        guard f.width > 1, f.height > 1, f.origin.x.isFinite, f.origin.y.isFinite else { return }
        if let old = miniCoverFrame,
           abs(old.minX - f.minX) < 0.5,
           abs(old.minY - f.minY) < 0.5,
           abs(old.width - f.width) < 0.5,
           abs(old.height - f.height) < 0.5,
           abs(miniCoverCornerRadius - cornerRadius) < 0.5 {
            return
        }
        miniCoverFrame = f
        miniCoverCornerRadius = cornerRadius
    }
}

// MARK: - 锚点上报

/// 给底栏整条迷你条挂背景 GeometryReader，把它的全局位置 / 尺寸 / 圆角写给模型。
///
/// 硬性约束（避免布局期反馈死循环）：
/// 1. 上报一律异步到下一个 runloop，绝不在当前布局回合里改 `@Published`；
/// 2. 只有变化超过 `threshold` 才上报，入场过渡的逐帧小位移会被过滤。
struct MiniBarFrameReporter: ViewModifier {
    let model: PlayerMorphModel
    let cornerRadius: CGFloat
    let style: MiniBarStyle
    var threshold: CGFloat = 0.5

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                let frame = proxy.frame(in: .global)
                Color.clear
                    .onAppear { report(frame, force: true) }
                    .onChange(of: frame) { newFrame in
                        report(newFrame, force: false)
                    }
            }
        )
    }

    private func report(_ frame: CGRect, force: Bool) {
        guard frame.width > 1, frame.height > 1,
              frame.origin.x.isFinite, frame.origin.y.isFinite else { return }
        // 展开 / 收起动画期间底栏正在淡出，锚点不需要再跟随，避免无谓重算。
        guard !model.isPresenting else { return }
        if !force, let old = model.miniBarFrame,
           model.miniBarStyle == style,
           abs(old.minX - frame.minX) < threshold,
           abs(old.minY - frame.minY) < threshold,
           abs(old.width - frame.width) < threshold,
           abs(old.height - frame.height) < threshold {
            return
        }
        DispatchQueue.main.async {
            model.updateMiniBarFrame(frame, cornerRadius: cornerRadius, style: style)
        }
    }
}

/// 给底栏封面挂背景 GeometryReader，把它的全局位置与圆角写给模型。
struct MiniCoverFrameReporter: ViewModifier {
    let model: PlayerMorphModel
    let cornerRadius: CGFloat
    var threshold: CGFloat = 0.5

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                let frame = proxy.frame(in: .global)
                Color.clear
                    .onAppear { report(frame, force: true) }
                    .onChange(of: frame) { newFrame in
                        report(newFrame, force: false)
                    }
            }
        )
    }

    private func report(_ frame: CGRect, force: Bool) {
        guard frame.width > 1, frame.height > 1,
              frame.origin.x.isFinite, frame.origin.y.isFinite else { return }
        guard !model.isPresenting else { return }
        if !force, let old = model.miniCoverFrame,
           abs(old.minX - frame.minX) < threshold,
           abs(old.minY - frame.minY) < threshold,
           abs(old.width - frame.width) < threshold,
           abs(old.height - frame.height) < threshold {
            return
        }
        DispatchQueue.main.async {
            model.updateMiniCoverFrame(frame, cornerRadius: cornerRadius)
        }
    }
}

extension View {
    /// 上报整条迷你条（玻璃胶囊）的全局 frame 与排版风格。
    func reportMiniBarFrame(
        to model: PlayerMorphModel,
        cornerRadius: CGFloat,
        style: MiniBarStyle = .floatingCard
    ) -> some View {
        modifier(MiniBarFrameReporter(model: model, cornerRadius: cornerRadius, style: style))
    }

    /// 上报迷你条封面的全局 frame。
    func reportMiniCoverFrame(to model: PlayerMorphModel, cornerRadius: CGFloat) -> some View {
        modifier(MiniCoverFrameReporter(model: model, cornerRadius: cornerRadius))
    }
}
