import SwiftUI
import UIKit

enum ClioSpring {
    static let snappy = Animation.spring(response: 0.32, dampingFraction: 0.80)
    static let bouncy = Animation.spring(response: 0.40, dampingFraction: 0.72)
    static let liquid = Animation.interactiveSpring(response: 0.36, dampingFraction: 0.76, blendDuration: 0.25)
    static let playerExpand = Animation.spring(response: 0.44, dampingFraction: 0.84)
    static let fluidOrb = Animation.easeInOut(duration: 9.0).repeatForever(autoreverses: true)
}

enum ClioHaptics {
    static func light() {
        #if !targetEnvironment(macCatalyst)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        #endif
    }

    static func medium() {
        #if !targetEnvironment(macCatalyst)
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        #endif
    }

    static func selection() {
        #if !targetEnvironment(macCatalyst)
        UISelectionFeedbackGenerator().selectionChanged()
        #endif
    }
}

/// 苹果原生 Liquid Glass 风格材质修饰器：
/// - 在 iOS 26+ / macCatalyst 26+ SDK 自动启用苹果原生 `.glassEffect()`
/// - 在 iOS 16–18 / macOS 15 通过多层光学毛玻璃 + 双角镜面高光 + 边缘折射厚边 + 色散棱镜微光，
///   让所有导航栏材质参数（模糊度/透明度/折射/厚度/高光/色散）全部真实生效。
struct ClioLiquidGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    let config: NavMaterialConfig
    let style: NavigationBarStyle
    let disableAdvancedMaterial: Bool
    var shadowRadius: CGFloat = 16
    var isPressed: Bool = false

    func body(content: Content) -> some View {
        if disableAdvancedMaterial {
            content
                .background {
                    shape
                        .fill(Color(.secondarySystemGroupedBackground))
                        .shadow(color: Color.black.opacity(0.12), radius: shadowRadius * 0.7, x: 0, y: 4)
                }
        } else {
            #if compiler(>=6.2)
            if #available(iOS 26.0, macCatalyst 26.0, *), style == .liquidGlass {
                content
                    .glassEffect(.regular.interactive(), in: shape)
            } else {
                layeredAppleGlass(content: content)
            }
            #else
            layeredAppleGlass(content: content)
            #endif
        }
    }

    @ViewBuilder
    private func layeredAppleGlass(content: Content) -> some View {
        let boost = isPressed ? (1.0 + config.pressBoost * 0.5) : 1.0
        let hi = min(1.0, config.highlightAlpha * boost)
        let refStrength = max(0.0, min(2.0, config.refraction / 100.0))
        let thick = max(0.5, min(2.4, config.thickness / 60.0))
        let tintOpacity = style == .hyperOsFloating
            ? min(0.72, config.surfaceAlpha * 1.45)
            : min(0.55, config.surfaceAlpha)

        content
            .background {
                ZStack {
                    // 1. 光学模糊基底（跟随 blurStrength 切换材质密度）
                    if config.blurStrength >= 1.7 {
                        shape.fill(.regularMaterial)
                    } else if config.blurStrength >= 0.9 {
                        shape.fill(.thinMaterial)
                    } else {
                        shape.fill(.ultraThinMaterial)
                    }

                    // 2. 表面通透微罩层（surfaceAlpha）
                    shape.fill(Color(.systemBackground).opacity(tintOpacity))

                    // 3. Apple Liquid Glass 内部折射光晕（refraction + thickness）
                    if style != .hyperOsFloating && refStrength > 0.05 {
                        shape.fill(
                            LinearGradient(
                                colors: [
                                    Color.white.opacity(0.22 * refStrength * boost),
                                    Color.clear,
                                    Color.white.opacity(0.08 * refStrength)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }

                    // 4. 色散棱镜边缘微光（dispersion）
                    if config.dispersion && style != .hyperOsFloating {
                        shape
                            .strokeBorder(
                                AngularGradient(
                                    colors: [
                                        Color(red: 0.42, green: 0.78, blue: 1.0).opacity(0.26 * refStrength),
                                        Color.white.opacity(0.32 * hi),
                                        Color(red: 1.0, green: 0.62, blue: 0.82).opacity(0.22 * refStrength),
                                        Color.white.opacity(0.14 * hi),
                                        Color(red: 0.42, green: 0.78, blue: 1.0).opacity(0.26 * refStrength)
                                    ],
                                    center: .center
                                ),
                                lineWidth: thick * 1.35
                            )
                            .blur(radius: 1.2)
                    }
                }
            }
            .overlay {
                // 5. 苹果液态玻璃双角镜面高光描边（Specular Rim）
                shape.strokeBorder(
                    LinearGradient(
                        colors: [
                            Color.white.opacity(0.78 * hi),
                            Color.white.opacity(0.22 * hi),
                            Color.white.opacity(0.06 * hi),
                            Color.white.opacity(0.34 * hi)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: style == .liquidGlass ? max(0.85, thick * 0.85) : 0.7
                )
            }
            .shadow(color: Color.black.opacity(style == .liquidGlass ? 0.14 : 0.12), radius: shadowRadius, x: 0, y: 6)
            .shadow(color: Color.white.opacity(0.08 * hi), radius: 2, x: 0, y: -1)
    }
}

/// 兼容简写液态玻璃修饰器
struct ClioGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    var shadowRadius: CGFloat = 14
    var tintOpacity: Double = 0.12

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

extension View {
    func clioGlass<S: InsettableShape>(_ shape: S, shadowRadius: CGFloat = 14, tintOpacity: Double = 0.12) -> some View {
        modifier(ClioGlassModifier(shape: shape, shadowRadius: shadowRadius, tintOpacity: tintOpacity))
    }

    func clioLiquidGlass<S: InsettableShape>(
        _ shape: S,
        config: NavMaterialConfig,
        style: NavigationBarStyle = .liquidGlass,
        disableAdvancedMaterial: Bool = false,
        shadowRadius: CGFloat = 16,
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

    func palette(for urlString: String) async -> [Color] {
        if let cached = cache[urlString] { return cached }
        guard let url = URL(string: urlString), !urlString.isEmpty else {
            return Self.defaultPalette
        }
        guard let (data, _) = try? await URLSession.shared.data(from: url),
              let image = UIImage(data: data),
              let cgImage = image.cgImage else {
            return Self.defaultPalette
        }
        let colors = extractColors(from: cgImage)
        cache[urlString] = colors
        return colors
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

/// 播放器全屏流体光晕背景
struct FluidArtworkBackground: View {
    let artworkURL: String
    var blurScale: Double = 1.0
    @State private var palette: [Color] = ArtworkPaletteCache.defaultPalette
    @State private var drift = false

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black
                palette[2].opacity(0.85)

                Circle()
                    .fill(palette[0].opacity(0.82))
                    .frame(width: geo.size.width * 1.15, height: geo.size.width * 1.15)
                    .blur(radius: 90 * max(0.4, blurScale))
                    .offset(
                        x: drift ? -geo.size.width * 0.22 : geo.size.width * 0.18,
                        y: drift ? -geo.size.height * 0.18 : -geo.size.height * 0.04
                    )

                Circle()
                    .fill(palette[1].opacity(0.75))
                    .frame(width: geo.size.width * 1.05, height: geo.size.width * 1.05)
                    .blur(radius: 100 * max(0.4, blurScale))
                    .offset(
                        x: drift ? geo.size.width * 0.24 : -geo.size.width * 0.20,
                        y: drift ? geo.size.height * 0.22 : geo.size.height * 0.06
                    )

                // 轻柔暗角，保证前景白色歌词与按钮高可读性
                LinearGradient(
                    colors: [
                        Color.black.opacity(0.18),
                        Color.black.opacity(0.32),
                        Color.black.opacity(0.55)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .animation(.easeInOut(duration: 0.9), value: palette)
        }
        .ignoresSafeArea()
        .onAppear {
            withAnimation(ClioSpring.fluidOrb) {
                drift = true
            }
        }
        .task(id: artworkURL) {
            let next = await ArtworkPaletteCache.shared.palette(for: artworkURL)
            await MainActor.run {
                palette = next
            }
        }
    }
}

/// Miuix 风格圆角分组卡片
struct ClioSettingsGroup<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.footnote.weight(.medium))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 14)

            VStack(spacing: 0) {
                content
            }
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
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

/// 缩放按压动效按钮样式（带苹果果冻弹性反馈）
struct ClioPressScaleButtonStyle: ButtonStyle {
    var scale: CGFloat = 0.94

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? scale : 1.0)
            .animation(.spring(response: 0.22, dampingFraction: 0.70), value: configuration.isPressed)
    }
}
