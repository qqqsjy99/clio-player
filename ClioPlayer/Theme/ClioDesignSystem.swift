import CoreGraphics
import ImageIO
import SwiftUI
import UIKit

enum ClioSpring {
    static let snappy = Animation.spring(response: 0.30, dampingFraction: 0.84)
    static let bouncy = Animation.spring(response: 0.38, dampingFraction: 0.78)
    static let liquid = Animation.interactiveSpring(response: 0.34, dampingFraction: 0.80, blendDuration: 0.22)
    static let playerExpand = Animation.spring(response: 0.42, dampingFraction: 0.86)
    static let fluidOrb = Animation.easeInOut(duration: 9.0).repeatForever(autoreverses: true)
}

enum ClioHaptics {
    #if !targetEnvironment(macCatalyst)
    private static let lightGenerator = UIImpactFeedbackGenerator(style: .light)
    private static let mediumGenerator = UIImpactFeedbackGenerator(style: .medium)
    private static let selectionGenerator = UISelectionFeedbackGenerator()
    #endif

    static func light() {
        #if !targetEnvironment(macCatalyst)
        lightGenerator.impactOccurred()
        #endif
    }

    static func medium() {
        #if !targetEnvironment(macCatalyst)
        mediumGenerator.impactOccurred()
        #endif
    }

    static func selection() {
        #if !targetEnvironment(macCatalyst)
        selectionGenerator.selectionChanged()
        #endif
    }
}

/// 三大界面风格（Hyper / Material / One）的真实排版与圆角规范
struct ClioStyleMetrics {
    let cardCorner: CGFloat
    let innerCorner: CGFloat
    let sectionSpacing: CGFloat
    let groupTitleSize: CGFloat
    let cardStrokeOpacity: Double
    let usesTintedSurface: Bool

    static func forStyle(_ style: AppInterfaceStyle) -> ClioStyleMetrics {
        switch style {
        case .hyper:
            return ClioStyleMetrics(
                cardCorner: 22,
                innerCorner: 14,
                sectionSpacing: 20,
                groupTitleSize: 13,
                cardStrokeOpacity: 0.14,
                usesTintedSurface: false
            )
        case .material:
            return ClioStyleMetrics(
                cardCorner: 28,
                innerCorner: 18,
                sectionSpacing: 24,
                groupTitleSize: 14,
                cardStrokeOpacity: 0.0,
                usesTintedSurface: true
            )
        case .one:
            return ClioStyleMetrics(
                cardCorner: 26,
                innerCorner: 16,
                sectionSpacing: 26,
                groupTitleSize: 14,
                cardStrokeOpacity: 0.06,
                usesTintedSurface: false
            )
        }
    }
}

/// 苹果原生 Liquid Glass 材质修饰器：
/// - iOS 26+ / macCatalyst 26+ SDK 自动调用 Apple 原生 `.glassEffect(.regular.interactive())`
/// - iOS 16–18 / macOS 15 使用清澈高透光学玻璃（去除浑浊实色遮罩，保留背景透视感与镜面高光折射边）
struct ClioLiquidGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    let config: NavMaterialConfig
    let style: NavigationBarStyle
    let disableAdvancedMaterial: Bool
    var shadowRadius: CGFloat = 14
    var isPressed: Bool = false

    func body(content: Content) -> some View {
        if disableAdvancedMaterial {
            content
                .background {
                    shape
                        .fill(Color(.secondarySystemGroupedBackground))
                        .shadow(color: Color.black.opacity(0.10), radius: shadowRadius * 0.6, x: 0, y: 4)
                }
        } else {
            #if compiler(>=6.2)
            if #available(iOS 26.0, macCatalyst 26.0, *), style == .liquidGlass {
                content
                    .glassEffect(.regular.interactive(), in: shape)
            } else {
                clearAppleGlass(content: content)
            }
            #else
            clearAppleGlass(content: content)
            #endif
        }
    }

    @ViewBuilder
    private func clearAppleGlass(content: Content) -> some View {
        let boost = isPressed ? (1.0 + config.pressBoost * 0.45) : 1.0
        let hi = min(1.0, config.highlightAlpha * boost)
        let refStrength = max(0.0, min(2.0, config.refraction / 100.0))
        let thick = max(0.5, min(2.2, config.thickness / 65.0))

        content
            .background {
                ZStack {
                    // 1. 基础光学玻璃透视层（HyperOS 偏厚实，Liquid Glass 极清澈通透）
                    if style == .hyperOsFloating {
                        shape.fill(.regularMaterial)
                        shape.fill(Color(.secondarySystemGroupedBackground).opacity(min(0.42, config.surfaceAlpha)))
                    } else if style == .harmonyOsFloating {
                        shape.fill(.thinMaterial)
                        shape.fill(Color.white.opacity(min(0.12, config.surfaceAlpha * 0.35)))
                    } else {
                        // 苹果液态玻璃：即使在 macOS 15 / iOS 18 也能看清立体折射胶囊与边缘镜面高光
                        shape.fill(.ultraThinMaterial)
                        shape.fill(
                            LinearGradient(
                                colors: [
                                    Color.white.opacity(0.32 * refStrength * boost),
                                    Color(red: 0.72, green: 0.85, blue: 1.0).opacity(0.08 * refStrength),
                                    Color.white.opacity(0.18 * refStrength)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }

                    // 2. 棱镜色散边缘折射（仅 Liquid Glass / HarmonyOS）
                    // 去除逐帧离屏 .blur(radius: 1.0)，改用柔和透明度描边减少 GPU 离屏合成。
                    if config.dispersion && style != .hyperOsFloating {
                        shape
                            .strokeBorder(
                                AngularGradient(
                                    colors: [
                                        Color(red: 0.35, green: 0.76, blue: 1.0).opacity(0.28 * refStrength),
                                        Color.white.opacity(0.36 * hi),
                                        Color(red: 1.0, green: 0.56, blue: 0.82).opacity(0.24 * refStrength),
                                        Color.white.opacity(0.18 * hi),
                                        Color(red: 0.35, green: 0.76, blue: 1.0).opacity(0.28 * refStrength)
                                    ],
                                    center: .center
                                ),
                                lineWidth: thick * 1.25
                            )
                    }
                }
            }
            .overlay {
                // 3. Apple Specular Rim 双角镜面高光描边 + 浅色背景下微暗描边保证轮廓清晰
                ZStack {
                    shape.strokeBorder(Color.black.opacity(0.08), lineWidth: 0.6)
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(0.92 * hi),
                                Color.white.opacity(0.30 * hi),
                                Color.white.opacity(0.10 * hi),
                                Color.white.opacity(0.50 * hi)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: style == .liquidGlass ? max(1.1, thick * 0.95) : 0.75
                    )
                }
            }
            .shadow(color: Color.black.opacity(style == .liquidGlass ? 0.16 : 0.11), radius: shadowRadius, x: 0, y: 6)
    }
}

/// 兼容简写液态玻璃修饰器
struct ClioGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    var shadowRadius: CGFloat = 14
    var tintOpacity: Double = 0.10

    func body(content: Content) -> some View {
        var cfg = NavMaterialConfig.liquidGlassDefault
        cfg.surfaceAlpha = tintOpacity
        return content.modifier(
            ClioLiquidGlassModifier(
                shape: shape,
                config: cfg,
                style: .liquidGlass,
                disableAdvancedMaterial: false,
                shadowRadius: shadowRadius
            )
        )
    }
}

struct ClioGlassContainer<Content: View>: View {
    var spacing: CGFloat = 12
    @ViewBuilder let content: () -> Content

    var body: some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, macCatalyst 26.0, *) {
            GlassEffectContainer(spacing: spacing) {
                content()
            }
        } else {
            content()
        }
        #else
        content()
        #endif
    }
}

extension View {
    func clioGlass<S: InsettableShape>(_ shape: S, shadowRadius: CGFloat = 14, tintOpacity: Double = 0.10) -> some View {
        modifier(ClioGlassModifier(shape: shape, shadowRadius: shadowRadius, tintOpacity: tintOpacity))
    }

    func clioLiquidGlass<S: InsettableShape>(
        _ shape: S,
        config: NavMaterialConfig,
        style: NavigationBarStyle = .liquidGlass,
        disableAdvancedMaterial: Bool = false,
        shadowRadius: CGFloat = 14,
        isPressed: Bool = false
    ) -> some View {
        modifier(
            ClioLiquidGlassModifier(
                shape: shape,
                config: config,
                style: style,
                disableAdvancedMaterial: disableAdvancedMaterial,
                shadowRadius: shadowRadius,
                isPressed: isPressed
            )
        )
    }
}

/// 从封面提取柔和的三色流体调色板（异步降采样，零主线程卡顿）
actor ArtworkPaletteCache {
    static let shared = ArtworkPaletteCache()
    private var cache: [String: [Color]] = [:]
    private var luminanceCache: [String: Double] = [:]

    /// 封面平均相对亮度（0...1）：供迷你播放条按背景自适应前景对比度。
    func artworkLuminance(for urlString: String) async -> Double? {
        guard !urlString.isEmpty else { return nil }
        if let cached = luminanceCache[urlString] { return cached }
        let image: UIImage?
        if let cached = ClioImageCache.shared.bestCachedImage(for: urlString, preferredTier: .thumb) {
            image = cached
        } else {
            image = await ClioImageCache.shared.load(urlString, tier: .thumb)
        }
        guard let cgImage = image?.cgImage else { return nil }

        var pixel = [UInt8](repeating: 0, count: 4)
        guard let ctx = CGContext(
            data: &pixel,
            width: 1,
            height: 1,
            bitsPerComponent: 8,
            bytesPerRow: 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }
        ctx.interpolationQuality = .medium
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: 1, height: 1))

        func linear(_ v: Double) -> Double {
            v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
        }
        let r = linear(Double(pixel[0]) / 255.0)
        let g = linear(Double(pixel[1]) / 255.0)
        let b = linear(Double(pixel[2]) / 255.0)
        let luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        luminanceCache[urlString] = luminance
        return luminance
    }

    func palette(for urlString: String) async -> [Color] {
        if let cached = cache[urlString] { return cached }
        guard !urlString.isEmpty else {
            return Self.defaultPalette
        }
        // 优先复用图片缓存中已降采样的缩略图，避免重复网络请求与整张原图解码。
        if let cachedImg = ClioImageCache.shared.bestCachedImage(for: urlString, preferredTier: .thumb),
           let cgImage = cachedImg.cgImage {
            let colors = extractColors(from: cgImage)
            cache[urlString] = colors
            return colors
        }
        if let loaded = await ClioImageCache.shared.load(urlString, tier: .thumb),
           let cgImage = loaded.cgImage {
            let colors = extractColors(from: cgImage)
            cache[urlString] = colors
            return colors
        }
        return Self.defaultPalette
    }

    private func extractColors(from cgImage: CGImage) -> [Color] {
        let size = 12
        var pixels = [UInt8](repeating: 0, count: size * size * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: &pixels,
            width: size,
            height: size,
            bitsPerComponent: 8,
            bytesPerRow: size * 4,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return Self.defaultPalette }
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: size, height: size))

        func sample(x: Int, y: Int) -> Color {
            let idx = (y * size + x) * 4
            let r = Double(pixels[idx]) / 255.0
            let g = Double(pixels[idx + 1]) / 255.0
            let b = Double(pixels[idx + 2]) / 255.0
            return Color(red: r, green: g, blue: b)
        }

        let c1 = sample(x: 2, y: 2)
        let c2 = sample(x: 9, y: 5)
        let c3 = sample(x: 5, y: 9)
        return [c1, c2, c3]
    }

    static let defaultPalette: [Color] = [
        Color(red: 0.25, green: 0.36, blue: 0.54),
        Color(red: 0.42, green: 0.30, blue: 0.50),
        Color(red: 0.14, green: 0.18, blue: 0.28)
    ]
}

/// 1:1 复原 Android PlayerBackground.kt 的 3 球 12 秒极光轨道流光背景（支持纯流光与流光模糊两种模式）。
/// 性能优化：
/// 1) 12 秒慢速轨道极光以 24fps 驱动（视觉完全等价 120fps，GPU 填充开销立降 80%）；
/// 2) 底层模糊封面改用后台预渲染低分高斯模糊缓存 `ClioBlurredImageView`，彻底消除 72pt 实时离屏模糊与 AsyncImage 闪动。
struct FluidArtworkBackground: View {
    let artworkURL: String
    var blurScale: Double = 1.0
    var showArtworkBlurBase: Bool = false
    var isPaused: Bool = false
    @State private var palette: [Color] = ArtworkPaletteCache.defaultPalette

    var body: some View {
        ZStack {
            // 深色莫奈基底
            palette[2]

            // 流光模糊模式：底层叠加后台预计算柔化封面纹理（0 实时模糊开销，0 闪烁）
            if showArtworkBlurBase, !artworkURL.isEmpty {
                ClioBlurredImageView(
                    urlString: artworkURL,
                    blurRadius: 18 * max(0.5, blurScale),
                    saturation: 1.30
                )
                .scaleEffect(1.18)
                .opacity(0.68)
                .ignoresSafeArea()
            }

            // 3 球 12 秒圆周轨道极光（24fps 节流驱动，暂停时自动冻结零 GPU 消耗）
            TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: isPaused)) { timeline in
                Canvas { ctx, size in
                    let t = timeline.date.timeIntervalSinceReferenceDate
                    let phase = (t * (2.0 * .pi / 12.0)).truncatingRemainder(dividingBy: 2.0 * .pi)
                    let radius = max(size.width * 0.85, size.height * 0.55) * max(0.75, min(1.35, blurScale))

                    let c0 = CGPoint(
                        x: size.width * (0.22 + 0.25 * sin(phase)),
                        y: size.height * (0.25 + 0.18 * cos(phase))
                    )
                    let c1 = CGPoint(
                        x: size.width * (0.78 + 0.20 * cos(phase)),
                        y: size.height * (0.50 + 0.30 * sin(phase))
                    )
                    let c2 = CGPoint(
                        x: size.width * (0.38 + 0.28 * cos(phase)),
                        y: size.height * (0.85 + 0.18 * sin(phase))
                    )

                    let orbAlpha: Double = showArtworkBlurBase ? 0.58 : 0.72
                    let orbs: [(CGPoint, Color)] = [
                        (c0, palette[0]),
                        (c1, palette[1]),
                        (c2, palette[2].opacity(0.9))
                    ]
                    for (center, color) in orbs {
                        let grad = Gradient(stops: [
                            .init(color: color.opacity(orbAlpha), location: 0.0),
                            .init(color: color.opacity(orbAlpha * 0.69), location: 0.35),
                            .init(color: color.opacity(orbAlpha * 0.22), location: 0.70),
                            .init(color: .clear, location: 1.0)
                        ])
                        ctx.fill(
                            Path(ellipseIn: CGRect(
                                x: center.x - radius,
                                y: center.y - radius,
                                width: radius * 2,
                                height: radius * 2
                            )),
                            with: .radialGradient(grad, center: center, startRadius: 0, endRadius: radius)
                        )
                    }
                }
            }
            .ignoresSafeArea()

            // 细腻暗角遮罩，保证白色歌词与控件高对比度可读
            LinearGradient(
                colors: [
                    Color.black.opacity(0.14),
                    Color.black.opacity(0.24),
                    Color.black.opacity(0.46)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()
        }
        .ignoresSafeArea()
        .animation(.easeInOut(duration: 1.0), value: palette)
        .task(id: artworkURL) {
            let next = await ArtworkPaletteCache.shared.palette(for: artworkURL)
            await MainActor.run {
                palette = next
            }
        }
    }
}

/// Miuix / Material / One UI 自适应分组卡片
struct ClioSettingsGroup<Content: View>: View {
    @EnvironmentObject private var appState: AppState
    @Environment(\.colorScheme) private var colorScheme
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        let metrics = ClioStyleMetrics.forStyle(appState.settings.interfaceStyle)
        let accent = appState.readableAccentColor(for: colorScheme)

        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.system(size: metrics.groupTitleSize, weight: .semibold))
                .foregroundStyle(metrics.usesTintedSurface ? accent : .secondary)
                .padding(.horizontal, 14)

            VStack(spacing: 0) {
                content
            }
            .background {
                RoundedRectangle(cornerRadius: metrics.cardCorner, style: .continuous)
                    .fill(Color(.secondarySystemGroupedBackground))
                    .overlay {
                        if metrics.usesTintedSurface {
                            RoundedRectangle(cornerRadius: metrics.cardCorner, style: .continuous)
                                .fill(accent.opacity(0.05))
                        } else if metrics.cardStrokeOpacity > 0 {
                            RoundedRectangle(cornerRadius: metrics.cardCorner, style: .continuous)
                                .strokeBorder(Color.primary.opacity(metrics.cardStrokeOpacity * 0.5), lineWidth: 0.5)
                        }
                    }
            }
        }
    }
}

struct ClioSettingsRow: View {
    let title: String
    var summary: String? = nil
    var trailingText: String? = nil
    var showChevron: Bool = true
    var action: (() -> Void)? = nil

    var body: some View {
        Group {
            if let action {
                Button(action: action) { rowContent }
                    .buttonStyle(.plain)
            } else {
                rowContent
            }
        }
    }

    private var rowContent: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .font(.body)
                    .foregroundStyle(.primary)
                if let summary, !summary.isEmpty {
                    Text(summary)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }
            Spacer()
            if let trailingText, !trailingText.isEmpty {
                Text(trailingText)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            if showChevron {
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }
}

/// 缩放按压动效按钮样式（干脆回弹 + 柔和按压反馈）
struct ClioPressScaleButtonStyle: ButtonStyle {
    var scale: CGFloat = 0.94

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? scale : 1.0)
            .opacity(configuration.isPressed ? 0.86 : 1.0)
            .animation(.spring(response: 0.20, dampingFraction: 0.76), value: configuration.isPressed)
    }
}

extension Color {
    init?(hexString: String) {
        let hex = hexString.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
        var int: UInt64 = 0
        guard Scanner(string: hex).scanHexInt64(&int), hex.count == 6 else { return nil }
        let r = Double((int >> 16) & 0xFF) / 255.0
        let g = Double((int >> 8) & 0xFF) / 255.0
        let b = Double(int & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b)
    }

    func toHexString() -> String {
        let ui = UIColor(self)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        ui.getRed(&r, green: &g, blue: &b, alpha: &a)
        return String(format: "#%02X%02X%02X", Int(r * 255), Int(g * 255), Int(b * 255))
    }

    /// 在指定配色模式下解析 sRGB 分量（范围 0...1）。
    func clioResolvedRGB(in colorScheme: ColorScheme) -> (r: Double, g: Double, b: Double) {
        let style: UIUserInterfaceStyle = colorScheme == .dark ? .dark : .light
        let trait = UITraitCollection(userInterfaceStyle: style)
        let resolved = UIColor(self).resolvedColor(with: trait)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        if resolved.getRed(&r, green: &g, blue: &b, alpha: &a) {
            return (
                max(0, min(1, Double(r))),
                max(0, min(1, Double(g))),
                max(0, min(1, Double(b)))
            )
        }
        var white: CGFloat = 0
        if resolved.getWhite(&white, alpha: &a) {
            let w = max(0, min(1, Double(white)))
            return (w, w, w)
        }
        return (0.16, 0.47, 0.98)
    }

    /// WCAG 2.1 相对亮度（0 = 纯黑，1 = 纯白）。
    func clioRelativeLuminance(in colorScheme: ColorScheme) -> Double {
        let rgb = clioResolvedRGB(in: colorScheme)
        return ClioContrast.relativeLuminance(r: rgb.r, g: rgb.g, b: rgb.b)
    }

    /// 实心填充背景（如主按钮、色板圆点）上的高对比前景色（纯白或纯黑，保证最高对比度 ≥ 4.5:1）。
    func clioOnFilledColor(in colorScheme: ColorScheme = .light) -> Color {
        let lum = clioRelativeLuminance(in: colorScheme)
        let contrastWithWhite = ClioContrast.contrastRatio(1.0, lum)
        let contrastWithBlack = ClioContrast.contrastRatio(lum, 0.0)
        return contrastWithWhite >= contrastWithBlack ? .white : .black
    }

    /// 当实心主题色按钮与当前容器背景过于接近时，补充极细轮廓描边以保持清晰边界。
    func clioFilledBorderColor(in colorScheme: ColorScheme) -> Color {
        let bg = ClioContrast.defaultSurfaceLuminance(for: colorScheme)
        let fill = clioRelativeLuminance(in: colorScheme)
        let ratio = ClioContrast.contrastRatio(fill, bg)
        if ratio < 1.65 {
            return colorScheme == .dark ? Color.white.opacity(0.24) : Color.black.opacity(0.16)
        }
        return .clear
    }

    /// 按 WCAG 2.1 对比度规则推导在指定背景上的可读前景色（默认 ≥ 4.5:1）。
    /// - 保留用户自定义主题色本身：若对比度已达标则原样返回；
    /// - 若对比度不足（如纯黑 `#000000` 处于深色背景或纯白 `#FFFFFF` 处于浅色背景），
    ///   沿目标方向平滑提升或压暗亮度直至达到目标对比度，尽量保留原色相。
    func clioReadableForeground(
        on background: Color? = nil,
        in colorScheme: ColorScheme,
        minContrast: Double = 4.5
    ) -> Color {
        let bgLum = background?.clioRelativeLuminance(in: colorScheme)
            ?? ClioContrast.defaultSurfaceLuminance(for: colorScheme)
        let rgb = clioResolvedRGB(in: colorScheme)
        let fgLum = ClioContrast.relativeLuminance(r: rgb.r, g: rgb.g, b: rgb.b)
        if ClioContrast.contrastRatio(fgLum, bgLum) >= minContrast {
            return self
        }

        // 决定调整方向：背景较暗则向白色提亮，背景较亮则向黑色压暗。
        let lighten = ClioContrast.contrastRatio(1.0, bgLum) >= ClioContrast.contrastRatio(0.0, bgLum)
        let target: (Double, Double, Double) = lighten ? (1.0, 1.0, 1.0) : (0.0, 0.0, 0.0)

        var lo = 0.0
        var hi = 1.0
        for _ in 0..<18 {
            let mid = (lo + hi) * 0.5
            let r = rgb.r + (target.0 - rgb.r) * mid
            let g = rgb.g + (target.1 - rgb.g) * mid
            let b = rgb.b + (target.2 - rgb.b) * mid
            let lum = ClioContrast.relativeLuminance(r: r, g: g, b: b)
            if ClioContrast.contrastRatio(lum, bgLum) >= minContrast {
                hi = mid
            } else {
                lo = mid
            }
        }

        // 略微增加一点余量，确保在半透明毛玻璃或次级卡片底色上依然清晰。
        let t = min(1.0, hi + 0.04)
        let outR = rgb.r + (target.0 - rgb.r) * t
        let outG = rgb.g + (target.1 - rgb.g) * t
        let outB = rgb.b + (target.2 - rgb.b) * t
        return Color(red: outR, green: outG, blue: outB)
    }

    /// 用于深/浅色背景上的标签胶囊、当前高亮行底色，避免纯黑叠加在深灰底上不可见。
    func clioReadableTintBackground(in colorScheme: ColorScheme, opacity: Double = 0.16) -> Color {
        clioReadableForeground(in: colorScheme).opacity(opacity)
    }
}

/// WCAG 2.1 对比度计算工具
enum ClioContrast {
    static func linearize(_ channel: Double) -> Double {
        channel <= 0.03928 ? channel / 12.92 : pow((channel + 0.055) / 1.055, 2.4)
    }

    static func relativeLuminance(r: Double, g: Double, b: Double) -> Double {
        0.2126 * linearize(r) + 0.7152 * linearize(g) + 0.0722 * linearize(b)
    }

    static func contrastRatio(_ l1: Double, _ l2: Double) -> Double {
        let hi = max(l1, l2)
        let lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    /// 常见卡片底色亮度：深色模式使用 secondarySystemGroupedBackground (~#1C1C1E)，浅色模式使用纯白。
    static func defaultSurfaceLuminance(for colorScheme: ColorScheme) -> Double {
        if colorScheme == .dark {
            return relativeLuminance(r: 0.11, g: 0.11, b: 0.12)
        }
        return 1.0
    }
}

/// 在 `.preferredColorScheme` 内层读取生效的 `colorScheme`，自动提供对比度 ≥ 4.5:1 的全局 `.tint`。
struct ClioAdaptiveTintModifier: ViewModifier {
    @EnvironmentObject private var appState: AppState
    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        content.tint(appState.readableAccentColor(for: colorScheme))
    }
}

extension View {
    func clioAdaptiveTint() -> some View {
        modifier(ClioAdaptiveTintModifier())
    }
}

/// 歌单 / 榜单 / 喜欢列表统一双按钮操作栏：
/// 1) 保留用户自定义主题色作为主按钮填充，同时自动推导高对比前景色（文字与 play.fill 图标均清晰可读）；
/// 2) 固定等高 44pt、单行自动缩放，3 位数及以上曲目数（如 `播放全部 (100)`）永不折行错位。
struct ClioCollectionActionBar: View {
    @EnvironmentObject private var appState: AppState
    @Environment(\.colorScheme) private var colorScheme

    let playTitle: String
    let count: Int
    let onPlayAll: () -> Void
    let onShuffle: () -> Void

    var body: some View {
        let fillColor = appState.effectiveAccentColor
        let onFill = fillColor.clioOnFilledColor(in: colorScheme)
        let fillBorder = fillColor.clioFilledBorderColor(in: colorScheme)
        let secondaryBg = colorScheme == .dark ? Color.white.opacity(0.12) : Color.black.opacity(0.08)

        HStack(spacing: 12) {
            Button {
                ClioHaptics.light()
                onPlayAll()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "play.fill")
                        .font(.system(size: 13, weight: .semibold))
                    Text("\(playTitle) (\(count))")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
                .foregroundStyle(onFill)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .padding(.horizontal, 12)
                .background(Capsule().fill(fillColor))
                .overlay(Capsule().strokeBorder(fillBorder, lineWidth: 0.8))
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))

            Button {
                ClioHaptics.light()
                onShuffle()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "shuffle")
                        .font(.system(size: 13, weight: .semibold))
                    Text("随机播放")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                }
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .padding(.horizontal, 12)
                .background(Capsule().fill(secondaryBg))
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
        }
    }
}
