import SwiftUI
import UIKit

enum ClioSpring {
    static let snappy = Animation.spring(response: 0.34, dampingFraction: 0.82)
    static let bouncy = Animation.spring(response: 0.42, dampingFraction: 0.74)
    static let playerExpand = Animation.spring(response: 0.46, dampingFraction: 0.86)
    static let fluidOrb = Animation.easeInOut(duration: 9.0).repeatForever(autoreverses: true)
}

/// 液态玻璃质感修饰器（贴合 Clio HyperOS / Liquid Glass 风格）
struct ClioGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    var shadowRadius: CGFloat = 14
    var tintOpacity: Double = 0.08

    func body(content: Content) -> some View {
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(Color.white.opacity(tintOpacity))
                }
            }
            .overlay {
                shape.strokeBorder(
                    LinearGradient(
                        colors: [
                            Color.white.opacity(0.55),
                            Color.white.opacity(0.18),
                            Color.white.opacity(0.06)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 0.8
                )
            }
            .shadow(color: Color.black.opacity(0.12), radius: shadowRadius, x: 0, y: 6)
    }
}

extension View {
    func clioGlass<S: InsettableShape>(_ shape: S, shadowRadius: CGFloat = 14, tintOpacity: Double = 0.08) -> some View {
        modifier(ClioGlassModifier(shape: shape, shadowRadius: shadowRadius, tintOpacity: tintOpacity))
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
                    .blur(radius: 90)
                    .offset(
                        x: drift ? -geo.size.width * 0.22 : geo.size.width * 0.18,
                        y: drift ? -geo.size.height * 0.18 : -geo.size.height * 0.04
                    )

                Circle()
                    .fill(palette[1].opacity(0.75))
                    .frame(width: geo.size.width * 1.05, height: geo.size.width * 1.05)
                    .blur(radius: 100)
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

/// 缩放按压动效按钮样式
struct ClioPressScaleButtonStyle: ButtonStyle {
    var scale: CGFloat = 0.94

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? scale : 1.0)
            .animation(.spring(response: 0.22, dampingFraction: 0.72), value: configuration.isPressed)
    }
}
