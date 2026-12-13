import SwiftUI

/// 迷你播放器 → 全屏播放页的连续形变状态。
///
/// 设计要点：
/// - `progress` 0 = 完全处于底栏迷你态，1 = 完全展开为全屏播放页；
/// - `miniCoverFrame` / `fullCoverFrame` 都是 **全局坐标**，分别由底栏封面和全屏页
///   封面通过 `GeometryReader` 实时上报，因此旋转、分栏宽度变化、播放器隐藏等
///   情况都能自动取到最新锚点；
/// - 只有当两个锚点都存在时才启用形变，否则调用方退回原来的整页滑动。
///
/// 这个对象只保存轻量的几何/进度值，绝不持有 AppState 或播放队列，
/// 避免展开动画期间触发业务层的大对象重算。
final class PlayerMorphModel: ObservableObject {
    /// 0 = 底栏迷你态，1 = 全屏态。由 PlayerOverlayHost 在拖拽 / 弹簧动画中更新。
    @Published private(set) var progress: CGFloat = 1

    /// 是否正在展示全屏播放页（供底栏淡出使用）。
    @Published private(set) var isPresenting: Bool = false

    /// 是否处于「收起」阶段（按钮关闭或拖拽松手已决定收起）。
    ///
    /// 播放页自身已经按 progress 淡出，如果底栏迷你条再按 1 - progress 二次淡入，
    /// 收起后半段迷你条几乎不可见，最后一帧会像闪了一下空白。
    /// 收起阶段让迷你条保持完全不透明，由淡出的播放页自然把它「揭开」，
    /// 形变封面落点前迷你条就已经在原位，卸载 overlay 时不会出现空档。
    @Published private(set) var isCollapsing: Bool = false

    /// 底栏封面在全局坐标中的 frame 与圆角。
    @Published private(set) var miniCoverFrame: CGRect?
    @Published private(set) var miniCornerRadius: CGFloat = 12

    /// 全屏播放页主封面在全局坐标中的 frame 与圆角。
    @Published private(set) var fullCoverFrame: CGRect?
    @Published private(set) var fullCornerRadius: CGFloat = 26

    /// 全屏锚点是否来自「沉浸式封面」的铺满画布（而不是居中的方形 Hero 封面）。
    ///
    /// 沉浸式封面在静止态铺满整个宽度并在上下用渐变淡出，与方形 Hero 的
    /// 裁切 / 尺寸完全不同。形变封面必须按同一套几何和渐变收尾，否则末帧
    /// 交接时会从方形封面突然跳到铺满画布，产生一道割裂的渐变。
    @Published private(set) var fullCoverIsImmersive = false

    var hasAnchors: Bool {
        guard let mini = miniCoverFrame, let full = fullCoverFrame else { return false }
        return mini.width > 1 && mini.height > 1 && full.width > 1 && full.height > 1
    }

    /// 底栏淡出系数：展开时随进度消失；收起时保持不透明，交给播放页淡出揭开。
    var miniBarOpacity: Double {
        if isCollapsing { return 1 }
        return isPresenting ? Double(max(0, min(1, 1 - progress))) : 1
    }

    // MARK: - 生命周期

    /// 在插入 PlayerOverlayHost 之前调用：先让页面以 0 进度布局，避免首帧闪一下全屏。
    func prepareForPresentation() {
        isCollapsing = false
        progress = 0
        fullCoverIsImmersive = false
    }

    /// 播放页真正出现后调用。
    func beginPresenting() {
        isPresenting = true
    }

    /// 收起动画开始、播放页还没卸载时调用。
    ///
    /// 必须在本帧（无动画）把迷你条恢复为完全不透明：此时播放页通常还盖在
    /// 底栏上，所以看不到这次切换；随着播放页淡出，迷你条会从一开始就完整可见。
    func beginCollapsing() {
        isCollapsing = true
    }

    /// 收起完成、播放页卸载后调用。
    ///
    /// 这里刻意不再把 progress 改回 1：overlay 卸载与模型更新即使被 SwiftUI
    /// 拆到相邻两帧，也不会让已经淡出的播放页/形变封面瞬间跳回全屏态。
    /// 下一次展开前 `prepareForPresentation()` 会把 progress 归零。
    func finishPresentation() {
        isPresenting = false
        isCollapsing = false
    }

    // MARK: - 进度

    func setProgress(_ value: CGFloat) {
        let clamped = max(0, min(1, value))
        guard abs(clamped - progress) > 0.0005 else { return }
        progress = clamped
    }

    // MARK: - 锚点

    func updateMiniCoverFrame(_ frame: CGRect, cornerRadius: CGFloat) {
        let f = frame.standardized
        guard f.width > 1, f.height > 1, f.origin.x.isFinite, f.origin.y.isFinite else { return }
        if let old = miniCoverFrame,
           abs(old.minX - f.minX) < 0.5,
           abs(old.minY - f.minY) < 0.5,
           abs(old.width - f.width) < 0.5,
           abs(old.height - f.height) < 0.5,
           abs(miniCornerRadius - cornerRadius) < 0.5 {
            return
        }
        miniCoverFrame = f
        miniCornerRadius = cornerRadius
    }

    func updateFullCoverFrame(
        _ frame: CGRect,
        cornerRadius: CGFloat? = nil,
        immersive: Bool? = nil
    ) {
        let f = frame.standardized
        guard f.width > 1, f.height > 1, f.origin.x.isFinite, f.origin.y.isFinite else { return }
        if let immersive, fullCoverIsImmersive != immersive {
            fullCoverIsImmersive = immersive
        }
        if let radius = cornerRadius {
            if abs(fullCornerRadius - radius) > 0.5 {
                fullCornerRadius = radius
            }
        }
        if let old = fullCoverFrame,
           abs(old.minX - f.minX) < 0.75,
           abs(old.minY - f.minY) < 0.75,
           abs(old.width - f.width) < 0.75,
           abs(old.height - f.height) < 0.75 {
            return
        }
        fullCoverFrame = f
    }

    // MARK: - 插值

    /// 当前进度下封面应处的全局 frame（迷你态 → 全屏态线性插值）。
    var interpolatedCoverFrame: CGRect? {
        guard let mini = miniCoverFrame, let full = fullCoverFrame else { return nil }
        let p = max(0, min(1, progress))
        return CGRect(
            x: mini.minX + (full.minX - mini.minX) * p,
            y: mini.minY + (full.minY - mini.minY) * p,
            width: mini.width + (full.width - mini.width) * p,
            height: mini.height + (full.height - mini.height) * p
        )
    }

    var interpolatedCornerRadius: CGFloat {
        let p = max(0, min(1, progress))
        return miniCornerRadius + (fullCornerRadius - miniCornerRadius) * p
    }
}

// MARK: - 锚点上报

/// 给底栏封面挂背景 GeometryReader，把它的全局位置与圆角写给模型。
///
/// 两条硬性约束，避免布局期反馈死循环：
/// 1. 上报一律异步到下一个 runloop，绝不在当前布局回合里改 `@Published`；
/// 2. 只有位置 / 尺寸变化超过 `threshold` 才上报，入场过渡的逐帧小位移会被过滤，
///    静止后不再产生任何更新。
struct MiniCoverFrameReporter: ViewModifier {
    let model: PlayerMorphModel
    let cornerRadius: CGFloat
    /// 小于该像素的变化视为噪声，不上报。
    var threshold: CGFloat = 12

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                let frame = proxy.frame(in: .global)
                Color.clear
                    .onAppear {
                        report(frame, force: true)
                    }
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

/// 给全屏播放页封面挂背景 GeometryReader。
/// - `squareSize == nil`：直接采用封面自身 frame（竖屏 Hero 封面）；
/// - `squareSize != nil`：容器可能比封面宽（横屏左栏 / Coverflow 舞台），
///   取容器中心、按封面边长上报一个正方形。
struct FullCoverFrameReporter: ViewModifier {
    let model: PlayerMorphModel
    let cornerRadius: CGFloat
    var squareSize: CGFloat? = nil

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                let raw = proxy.frame(in: .global)
                let rect: CGRect = {
                    guard let side = squareSize, side > 1 else { return raw }
                    return CGRect(
                        x: raw.midX - side / 2,
                        y: raw.midY - side / 2,
                        width: side,
                        height: side
                    )
                }()
                Color.clear
                    .onAppear {
                        model.updateFullCoverFrame(rect, cornerRadius: cornerRadius)
                    }
                    .onChange(of: rect) { newRect in
                        model.updateFullCoverFrame(newRect, cornerRadius: cornerRadius)
                    }
            }
        )
    }
}

/// 全屏播放页内部使用的命名坐标空间。
/// 封面锚点在这个空间里测量，外层的展开位移 / 收起拖拽不会改变测量结果，
/// 从而保证展开动画期间锚点只上报一次，不会每帧触发播放页重算。
enum ClioPlayerMorphSpace {
    static let name = "clioPlayerMorphRoot"
}

/// 闭包版本的全屏封面锚点上报（PlayerView 不需要知道 PlayerMorphModel 的存在）。
/// 上报的是「静止态全局坐标」：命名空间内的局部 frame + 宿主静止原点。
struct CoverFrameCallbackReporter: ViewModifier {
    let cornerRadius: CGFloat
    var squareSize: CGFloat? = nil
    var spaceOrigin: CGPoint = .zero
    /// 关闭后不再上报（例如沉浸式封面模式下，隐藏的方形 Hero 不应和铺满画布抢锚点）。
    var isEnabled: Bool = true
    /// 当前锚点是否来自沉浸式封面的铺满画布。
    var isImmersive: Bool = false
    let onFrame: (CGRect, CGFloat, Bool) -> Void

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                let local = proxy.frame(in: .named(ClioPlayerMorphSpace.name))
                let raw = local.offsetBy(dx: spaceOrigin.x, dy: spaceOrigin.y)
                let rect: CGRect = {
                    guard let side = squareSize, side > 1 else { return raw }
                    return CGRect(
                        x: raw.midX - side / 2,
                        y: raw.midY - side / 2,
                        width: side,
                        height: side
                    )
                }()
                Color.clear
                    .onAppear { if isEnabled { onFrame(rect, cornerRadius, isImmersive) } }
                    .onChange(of: rect) { newRect in
                        if isEnabled { onFrame(newRect, cornerRadius, isImmersive) }
                    }
                    .onChange(of: spaceOrigin) { _ in
                        if isEnabled { onFrame(rect, cornerRadius, isImmersive) }
                    }
                    .onChange(of: isEnabled) { enabled in
                        if enabled { onFrame(rect, cornerRadius, isImmersive) }
                    }
            }
        )
    }
}

extension View {
    func reportMiniCoverFrame(to model: PlayerMorphModel, cornerRadius: CGFloat) -> some View {
        modifier(MiniCoverFrameReporter(model: model, cornerRadius: cornerRadius))
    }

    func reportCoverFrame(
        cornerRadius: CGFloat,
        squareSize: CGFloat? = nil,
        spaceOrigin: CGPoint = .zero,
        isEnabled: Bool = true,
        isImmersive: Bool = false,
        onFrame: @escaping (CGRect, CGFloat, Bool) -> Void
    ) -> some View {
        modifier(CoverFrameCallbackReporter(
            cornerRadius: cornerRadius,
            squareSize: squareSize,
            spaceOrigin: spaceOrigin,
            isEnabled: isEnabled,
            isImmersive: isImmersive,
            onFrame: onFrame
        ))
    }

    func reportFullCoverFrame(
        to model: PlayerMorphModel,
        cornerRadius: CGFloat,
        squareSize: CGFloat? = nil
    ) -> some View {
        modifier(FullCoverFrameReporter(model: model, cornerRadius: cornerRadius, squareSize: squareSize))
    }
}
