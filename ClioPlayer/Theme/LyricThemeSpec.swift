import SwiftUI

/// iOS 端歌词主题规格。颜色、字体、发光、倾斜、字距与 PV 特效均对齐 Android `lyricThemeSpec`。
enum LyricPVEffect {
    case none
    case causticWave
    case waterMirror
    case prismSlash
    case spaceWarp
    case cyberGlitch
    case verticalCalligraphy
    case constellation
    case popSticker
    case painterlyBloom
    case cinemaGate
    case tokyo
}

enum LyricTypeFace {
    case standard, serif, rounded, monospaced

    var design: Font.Design {
        switch self {
        case .standard: return .default
        case .serif: return .serif
        case .rounded: return .rounded
        case .monospaced: return .monospaced
        }
    }
}

struct LyricThemeSpec {
    let theme: LyricThemeStyle
    let backgroundTop: Color
    let backgroundBottom: Color
    let ink: Color
    let secondaryInk: Color
    let accent: Color
    let secondaryAccent: Color
    let glow: Color
    let glowRadius: CGFloat
    let wordGlowBoost: CGFloat
    let typeFace: LyricTypeFace
    let italicMain: Bool
    let italicSub: Bool
    let mainWeight: Font.Weight
    let subWeight: Font.Weight
    let letterSpacing: CGFloat
    let effect: LyricPVEffect
    let heroScale: CGFloat
    let watermark: String
    let watermarkAlpha: Double
    let staggerPattern: [Double]
    let tiltPattern: [Double]

    var fontDesign: Font.Design { typeFace.design }

    static func spec(for theme: LyricThemeStyle) -> LyricThemeSpec {
        switch theme {
        case .blur:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x0A0A0C), backgroundBottom: Color(argb: 0x15151A),
                ink: .white, secondaryInk: .white.opacity(0.8), accent: .white,
                secondaryAccent: .white, glow: .clear, glowRadius: 0, wordGlowBoost: 1,
                typeFace: .standard, italicMain: false, italicSub: false,
                mainWeight: .bold, subWeight: .medium, letterSpacing: 0,
                effect: .none, heroScale: 1.0, watermark: "", watermarkAlpha: 0,
                staggerPattern: [0], tiltPattern: [0])

        case .deepStar:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x041529), backgroundBottom: Color(argb: 0x030B18),
                ink: Color(argb: 0xE0F7FF), secondaryInk: Color(argb: 0x9AD9EE),
                accent: Color(argb: 0x64E8FF), secondaryAccent: Color(argb: 0x3E92FF),
                glow: Color(argb: 0x34D4FF), glowRadius: 10, wordGlowBoost: 1.35,
                typeFace: .standard, italicMain: false, italicSub: false,
                mainWeight: .semibold, subWeight: .regular, letterSpacing: 0.035,
                effect: .causticWave, heroScale: 1.09, watermark: "深海", watermarkAlpha: 0.09,
                staggerPattern: [0.04, 0.58, 0.24, 0.72], tiltPattern: [-2.2, 2.6, -1.4, 1.8])

        case .afterglow:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x2A1210), backgroundBottom: Color(argb: 0x140A18),
                ink: Color(argb: 0xFFF1E0), secondaryInk: Color(argb: 0xFFC9A8),
                accent: Color(argb: 0xFFAF68), secondaryAccent: Color(argb: 0xFF6D82),
                glow: Color(argb: 0xFF7E5F), glowRadius: 9, wordGlowBoost: 1.25,
                typeFace: .serif, italicMain: false, italicSub: true,
                mainWeight: .semibold, subWeight: .regular, letterSpacing: 0.025,
                effect: .waterMirror, heroScale: 1.08, watermark: "余晖", watermarkAlpha: 0.07,
                staggerPattern: [0.05, 0.68, 0.34], tiltPattern: [-1.6, 1.9, 0])

        case .fluidShard:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x0B1026), backgroundBottom: Color(argb: 0x160F2E),
                ink: Color(argb: 0xF6F9FF), secondaryInk: Color(argb: 0xC0D4FF),
                accent: Color(argb: 0x9DE6FF), secondaryAccent: Color(argb: 0xD49BFF),
                glow: Color(argb: 0xB49EFF), glowRadius: 10, wordGlowBoost: 1.4,
                typeFace: .rounded, italicMain: false, italicSub: false,
                mainWeight: .heavy, subWeight: .medium, letterSpacing: 0.02,
                effect: .prismSlash, heroScale: 1.13, watermark: "流光", watermarkAlpha: 0.10,
                staggerPattern: [0, 0.82, 0.38, 0.65, 0.14], tiltPattern: [-3.8, 4.2, -2.1, 3.0, -1.5])

        case .lightYear:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x050816), backgroundBottom: Color(argb: 0x0B1230),
                ink: Color(argb: 0xECEFFF), secondaryInk: Color(argb: 0xA7B7F5),
                accent: Color(argb: 0x8FB4FF), secondaryAccent: Color(argb: 0xC59BFF),
                glow: Color(argb: 0x6B8BFF), glowRadius: 11, wordGlowBoost: 1.35,
                typeFace: .standard, italicMain: false, italicSub: false,
                mainWeight: .medium, subWeight: .light, letterSpacing: 0.06,
                effect: .spaceWarp, heroScale: 1.15, watermark: "光年", watermarkAlpha: 0.08,
                staggerPattern: [0.45, 0.08, 0.78, 0.28], tiltPattern: [0, -2.8, 2.8, -1.2])

        case .neonCity:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x0B0616), backgroundBottom: Color(argb: 0x03101F),
                ink: Color(argb: 0xF5FAFF), secondaryInk: Color(argb: 0x7BE9FF),
                accent: Color(argb: 0xFF52DC), secondaryAccent: Color(argb: 0x00F0FF),
                glow: Color(argb: 0x00E5FF), glowRadius: 12, wordGlowBoost: 1.55,
                typeFace: .monospaced, italicMain: false, italicSub: false,
                mainWeight: .heavy, subWeight: .medium, letterSpacing: 0.03,
                effect: .cyberGlitch, heroScale: 1.12, watermark: "霓虹", watermarkAlpha: 0.09,
                staggerPattern: [0.02, 0.76, 0.26, 0.58], tiltPattern: [-4.5, 4.2, -2.5, 3.6])

        case .windLetter:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x1B130D), backgroundBottom: Color(argb: 0x2A1B12),
                ink: Color(argb: 0xFDF3E3), secondaryInk: Color(argb: 0xE7CEAE),
                accent: Color(argb: 0xFFD8A8), secondaryAccent: Color(argb: 0xE56B55),
                glow: Color(argb: 0xD49B6A), glowRadius: 6, wordGlowBoost: 1.15,
                typeFace: .serif, italicMain: true, italicSub: true,
                mainWeight: .semibold, subWeight: .regular, letterSpacing: 0.025,
                effect: .verticalCalligraphy, heroScale: 1.09, watermark: "風", watermarkAlpha: 0.14,
                staggerPattern: [0.03, 0.36, 0.12, 0.48], tiltPattern: [-1.8, 2.2, -1.0, 1.5])

        case .starMoon:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x070B1A), backgroundBottom: Color(argb: 0x0D1230),
                ink: Color(argb: 0xFAF5E4), secondaryInk: Color(argb: 0xD5D7F2),
                accent: Color(argb: 0xFFE58F), secondaryAccent: Color(argb: 0x9DB8FF),
                glow: Color(argb: 0xFFD875), glowRadius: 10, wordGlowBoost: 1.32,
                typeFace: .serif, italicMain: false, italicSub: false,
                mainWeight: .semibold, subWeight: .regular, letterSpacing: 0.035,
                effect: .constellation, heroScale: 1.10, watermark: "月", watermarkAlpha: 0.07,
                staggerPattern: [0.14, 0.62, 0.34, 0.76], tiltPattern: [-2.0, 2.4, 0, 1.6])

        case .limeSoda:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x06180F), backgroundBottom: Color(argb: 0x0A2418),
                ink: Color(argb: 0xF3FFE6), secondaryInk: Color(argb: 0xBCEFA8),
                accent: Color(argb: 0xB8FF4F), secondaryAccent: Color(argb: 0x28F0B4),
                glow: Color(argb: 0x7DFF6B), glowRadius: 8, wordGlowBoost: 1.35,
                typeFace: .rounded, italicMain: false, italicSub: false,
                mainWeight: .heavy, subWeight: .medium, letterSpacing: 0.015,
                effect: .popSticker, heroScale: 1.14, watermark: "青柠", watermarkAlpha: 0.08,
                staggerPattern: [0.06, 0.78, 0.24, 0.64, 0.40], tiltPattern: [-4.2, 4.8, -3.0, 3.6, -2.0])

        case .monetGarden:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x12101C), backgroundBottom: Color(argb: 0x1A1426),
                ink: Color(argb: 0xFCF7FF), secondaryInk: Color(argb: 0xE3D5F5),
                accent: Color(argb: 0xF2C6FF), secondaryAccent: Color(argb: 0x9EE8C8),
                glow: Color(argb: 0xC8B6FF), glowRadius: 9, wordGlowBoost: 1.25,
                typeFace: .serif, italicMain: false, italicSub: true,
                mainWeight: .medium, subWeight: .regular, letterSpacing: 0.03,
                effect: .painterlyBloom, heroScale: 1.09, watermark: "花园", watermarkAlpha: 0.08,
                staggerPattern: [0.08, 0.56, 0.26, 0.70], tiltPattern: [-2.2, 2.0, -1.2, 2.4])

        case .fadedFilm:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x14100A), backgroundBottom: Color(argb: 0x211A10),
                ink: Color(argb: 0xF3E5C6), secondaryInk: Color(argb: 0xCDBB96),
                accent: Color(argb: 0xF7CE8B), secondaryAccent: Color(argb: 0xD98468),
                glow: Color(argb: 0xC79F5E), glowRadius: 5, wordGlowBoost: 1.15,
                typeFace: .serif, italicMain: false, italicSub: false,
                mainWeight: .bold, subWeight: .medium, letterSpacing: 0.03,
                effect: .cinemaGate, heroScale: 1.08, watermark: "胶片", watermarkAlpha: 0.09,
                staggerPattern: [0.42, 0.08, 0.68, 0.28], tiltPattern: [0, -1.6, 1.8, 0])

        case .tokyo3d:
            return LyricThemeSpec(theme: theme,
                backgroundTop: Color(argb: 0x030B18), backgroundBottom: Color(argb: 0x0D0620),
                ink: Color(argb: 0xF6FAFF), secondaryInk: Color(argb: 0xC3D7F4),
                accent: Color(argb: 0xFF8844), secondaryAccent: Color(argb: 0x4CD8FF),
                glow: Color(argb: 0xFF7D45), glowRadius: 10, wordGlowBoost: 1.38,
                typeFace: .standard, italicMain: false, italicSub: false,
                mainWeight: .bold, subWeight: .medium, letterSpacing: 0.03,
                effect: .tokyo, heroScale: 1.13, watermark: "東京", watermarkAlpha: 0.07,
                staggerPattern: [0.04, 0.70, 0.12, 0.78, 0.28], tiltPattern: [-2.4, 2.6, -1.6, 2.0, -1.8])
        }
    }
}

/// 全屏歌词主题背景：渐变 + 每个主题独立的 Canvas PV 特效 + 低透明度水印。
struct ClioLyricThemeBackdrop: View {
    let theme: LyricThemeStyle
    let isPlaying: Bool

    private var spec: LyricThemeSpec { LyricThemeSpec.spec(for: theme) }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                LinearGradient(colors: [spec.backgroundTop, spec.backgroundBottom],
                               startPoint: .topLeading, endPoint: .bottomTrailing)

                if spec.effect != .none {
                    TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: !isPlaying)) { timeline in
                        Canvas { context, size in
                            draw(effect: spec.effect,
                                 context: &context,
                                 size: size,
                                 phase: timeline.date.timeIntervalSinceReferenceDate)
                        }
                    }
                    .opacity(isPlaying ? 1 : 0.92)
                }

                if !spec.watermark.isEmpty {
                    Text(spec.watermark)
                        .font(.system(size: min(geo.size.width, geo.size.height) * 0.42,
                                      weight: .black, design: .serif))
                        .foregroundStyle(spec.ink.opacity(spec.watermarkAlpha))
                        .rotationEffect(.degrees(-9))
                        .offset(x: geo.size.width * 0.16, y: geo.size.height * 0.18)
                        .allowsHitTesting(false)
                }

                RadialGradient(colors: [.clear, Color.black.opacity(0.28)],
                               center: .center,
                               startRadius: 40,
                               endRadius: max(geo.size.width, geo.size.height) * 0.82)
                    .allowsHitTesting(false)
            }
        }
        .ignoresSafeArea()
    }

    private func draw(effect: LyricPVEffect, context: inout GraphicsContext, size: CGSize, phase: Double) {
        let accent = spec.accent
        let secondary = spec.secondaryAccent
        let t = phase

        switch effect {
        case .none:
            break

        case .causticWave:
            for band in 0..<4 {
                var path = Path()
                let yBase = size.height * (0.18 + Double(band) * 0.18)
                path.move(to: CGPoint(x: 0, y: yBase))
                var x: CGFloat = 0
                while x <= size.width {
                    let y = yBase
                        + sin((x / size.width) * .pi * 2 + t * 0.55 + Double(band)) * size.height * 0.045
                        + cos((x / size.width) * .pi * 3 - t * 0.32) * size.height * 0.018
                    path.addLine(to: CGPoint(x: x, y: y))
                    x += 9
                }
                context.stroke(path,
                               with: .color((band % 2 == 0 ? accent : secondary).opacity(0.115)),
                               lineWidth: band == 1 ? 1.6 : 1.0)
            }
            for i in 0..<22 {
                let seed = Double(i) * 1.917
                let x = size.width * CGFloat((seed * 0.37 + t * 0.012).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.61 + t * 0.008).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(1.5 + Double(i % 4) * 1.6)
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: r, height: r)),
                             with: .color((i % 3 == 0 ? secondary : accent).opacity(0.20)))
            }

        case .waterMirror:
            let horizon = size.height * 0.46
            context.fill(Path(CGRect(x: 0, y: horizon, width: size.width, height: size.height - horizon)),
                         with: .linearGradient(Gradient(colors: [secondary.opacity(0.18), .clear]),
                                               startPoint: CGPoint(x: size.width / 2, y: horizon),
                                               endPoint: CGPoint(x: size.width / 2, y: size.height)))
            context.fill(Path(ellipseIn: CGRect(x: size.width * 0.18, y: horizon - size.width * 0.22,
                                                width: size.width * 0.64, height: size.width * 0.44)),
                         with: .radialGradient(Gradient(colors: [accent.opacity(0.24), .clear]),
                                               center: CGPoint(x: size.width * 0.5, y: horizon),
                                               startRadius: 2, endRadius: size.width * 0.34))
            for i in 0..<10 {
                let y = horizon + size.height * (0.035 + Double(i) * 0.05)
                let inset = CGFloat(i) * 7 + sin(t * 0.7 + Double(i)) * 5
                var path = Path()
                path.move(to: CGPoint(x: inset, y: y))
                path.addLine(to: CGPoint(x: size.width - inset, y: y))
                context.stroke(path, with: .color((i % 2 == 0 ? accent : secondary).opacity(0.12)),
                               lineWidth: 1)
            }

        case .prismSlash:
            for i in 0..<7 {
                let drift = sin(t * 0.18 + Double(i)) * 12
                let x = size.width * (0.04 + Double(i) * 0.15) + drift
                var path = Path()
                path.move(to: CGPoint(x: x, y: -size.height * 0.15))
                path.addLine(to: CGPoint(x: x + size.width * 0.075, y: -size.height * 0.15))
                path.addLine(to: CGPoint(x: x + size.width * 0.34, y: size.height * 1.15))
                path.addLine(to: CGPoint(x: x + size.width * 0.25, y: size.height * 1.15))
                path.closeSubpath()
                let color = i % 2 == 0 ? accent : secondary
                context.fill(path, with: .color(color.opacity(0.055)))
                context.stroke(path, with: .color(color.opacity(0.14)), lineWidth: 0.9)
            }
            for i in 0..<12 {
                let x = size.width * CGFloat((Double(i) * 0.41).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((Double(i) * 0.63).truncatingRemainder(dividingBy: 1))
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 1.6, height: 1.6)),
                             with: .color(accent.opacity(0.28)))
            }

        case .spaceWarp:
            let cx = size.width * 0.56
            let cy = size.height * 0.44
            for i in 0..<36 {
                let angle = Double(i) / 36.0 * .pi * 2 + t * 0.025
                let inner = CGFloat(10 + (i % 7) * 4)
                let outer = max(size.width, size.height) * CGFloat(0.58 + Double(i % 4) * 0.13)
                var path = Path()
                path.move(to: CGPoint(x: cx + cos(angle) * inner, y: cy + sin(angle) * inner))
                path.addLine(to: CGPoint(x: cx + cos(angle) * outer, y: cy + sin(angle) * outer))
                context.stroke(path,
                               with: .color((i % 3 == 0 ? secondary : accent).opacity(0.07 + Double(i % 3) * 0.02)),
                               lineWidth: 0.8)
            }
            for i in 0..<16 {
                let seed = Double(i) * 2.713
                let x = size.width * CGFloat((seed * 0.29 + t * 0.004).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.47).truncatingRemainder(dividingBy: 1))
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 1.5, height: 1.5)),
                             with: .color(.white.opacity(0.35)))
            }

        case .cyberGlitch:
            let scanY = size.height * CGFloat((t * 0.06).truncatingRemainder(dividingBy: 1))
            context.fill(Path(CGRect(x: 0, y: scanY, width: size.width, height: 1.4)),
                         with: .color(secondary.opacity(0.30)))
            for i in 0..<12 {
                let y = size.height * (0.08 + Double(i) * 0.078)
                let w = size.width * CGFloat(0.14 + Double((i * 7) % 5) * 0.12)
                let x = size.width * CGFloat(Double((i * 13) % 9) / 10.0)
                context.fill(Path(CGRect(x: x, y: y, width: w, height: 1.4)),
                             with: .color((i % 2 == 0 ? accent : secondary).opacity(0.16)))
            }
            var grid = Path()
            for i in 0...7 {
                let x = size.width * CGFloat(i) / 7
                grid.move(to: CGPoint(x: x, y: 0))
                grid.addLine(to: CGPoint(x: x, y: size.height))
            }
            for i in 0...10 {
                let y = size.height * CGFloat(i) / 10
                grid.move(to: CGPoint(x: 0, y: y))
                grid.addLine(to: CGPoint(x: size.width, y: y))
            }
            context.stroke(grid, with: .color(secondary.opacity(0.055)), lineWidth: 0.6)

        case .verticalCalligraphy:
            for i in 0..<9 {
                let drift = sin(t * 0.25 + Double(i)) * 5
                let x = size.width * (0.10 + Double(i) * 0.10) + drift
                let h = size.height * CGFloat(0.20 + Double((i * 3) % 5) * 0.08)
                let y = size.height * CGFloat(Double((i * 5) % 4) * 0.14)
                let rect = CGRect(x: x, y: y, width: 2.2 + CGFloat(i % 2), height: h)
                context.fill(Path(roundedRect: rect, cornerRadius: 2),
                             with: .color((i % 2 == 0 ? accent : secondary).opacity(0.13)))
            }
            for i in 0..<18 {
                let seed = Double(i) * 1.331
                let x = size.width * CGFloat((seed * 0.43 + t * 0.01).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.57 + t * 0.02).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(1.2 + Double(i % 3))
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: r, height: r * 1.8)),
                             with: .color(secondary.opacity(0.22)))
            }

        case .constellation:
            var points: [CGPoint] = []
            for i in 0..<16 {
                let seed = Double(i) * 2.117
                let x = size.width * CGFloat((seed * 0.37 + 0.04).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.53 + 0.05).truncatingRemainder(dividingBy: 1))
                points.append(CGPoint(x: x, y: y))
            }
            var links = Path()
            for i in points.indices {
                let p = points[i]
                let twinkle = 0.4 + 0.6 * abs(sin(t * 1.2 + Double(i)))
                context.fill(Path(ellipseIn: CGRect(x: p.x - 1.6, y: p.y - 1.6, width: 3.2, height: 3.2)),
                             with: .color((i % 3 == 0 ? secondary : accent).opacity(0.55 * twinkle)))
                if i > 0 && i % 2 == 0 {
                    links.move(to: points[i - 1])
                    links.addLine(to: p)
                }
            }
            context.stroke(links, with: .color(secondary.opacity(0.16)), lineWidth: 0.7)
            context.fill(Path(ellipseIn: CGRect(x: size.width * 0.68, y: size.height * 0.08,
                                                width: size.width * 0.24, height: size.width * 0.24)),
                         with: .radialGradient(Gradient(colors: [accent.opacity(0.22), .clear]),
                                               center: CGPoint(x: size.width * 0.80, y: size.height * 0.20),
                                               startRadius: 2, endRadius: size.width * 0.17))

        case .popSticker:
            for i in 0..<12 {
                let seed = Double(i) * 1.573
                let x = size.width * CGFloat((seed * 0.31 + 0.10 + t * 0.006).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.47 + 0.12).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(7 + (i % 4) * 8)
                let color = i % 2 == 0 ? accent : secondary
                context.stroke(Path(ellipseIn: CGRect(x: x, y: y, width: r, height: r)),
                               with: .color(color.opacity(0.17)), lineWidth: 1.2)
                context.fill(Path(ellipseIn: CGRect(x: x + r * 0.32, y: y + r * 0.32,
                                                    width: r * 0.36, height: r * 0.36)),
                             with: .color(color.opacity(0.25)))
            }

        case .painterlyBloom:
            for i in 0..<11 {
                let seed = Double(i) * 1.871
                let x = size.width * CGFloat((seed * 0.43 + 0.06 + sin(t * 0.1 + seed) * 0.01).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.59 + 0.10).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(20 + (i % 5) * 13)
                let color = i % 2 == 0 ? accent : secondary
                context.fill(Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2)),
                             with: .radialGradient(Gradient(colors: [color.opacity(0.14), .clear]),
                                                   center: CGPoint(x: x, y: y),
                                                   startRadius: 0, endRadius: r))
            }

        case .cinemaGate:
            context.fill(Path(CGRect(x: 0, y: 0, width: size.width, height: size.height * 0.075)),
                         with: .color(.black.opacity(0.44)))
            context.fill(Path(CGRect(x: 0, y: size.height * 0.925, width: size.width, height: size.height * 0.075)),
                         with: .color(.black.opacity(0.44)))
            for i in 0..<30 {
                let seed = Double(i) * 1.217
                let x = size.width * CGFloat((seed * 0.47).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((seed * 0.71).truncatingRemainder(dividingBy: 1))
                let flicker = 0.12 + 0.24 * abs(sin(t * 0.9 + seed * 4))
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 1.1, height: 1.1)),
                             with: .color(accent.opacity(flicker)))
            }
            context.fill(Path(ellipseIn: CGRect(x: size.width * 0.08, y: size.height * 0.16,
                                                width: size.width * 0.84, height: size.height * 0.68)),
                         with: .radialGradient(Gradient(colors: [.clear, .black.opacity(0.22)]),
                                               center: CGPoint(x: size.width / 2, y: size.height / 2),
                                               startRadius: size.width * 0.18, endRadius: size.width * 0.52))

        case .tokyo:
            let heights: [CGFloat] = [0.15, 0.27, 0.19, 0.36, 0.23, 0.42, 0.17, 0.31, 0.21, 0.35, 0.18, 0.29, 0.16]
            let w = size.width / CGFloat(heights.count)
            for (i, ratio) in heights.enumerated() {
                let h = size.height * ratio
                let rect = CGRect(x: CGFloat(i) * w + 1, y: size.height - h, width: w - 2, height: h)
                context.fill(Path(rect), with: .color(.black.opacity(0.36)))
                if i % 2 == 0 {
                    for j in 0..<3 {
                        let wx = rect.minX + rect.width * (0.25 + Double(j) * 0.25)
                        let wy = rect.minY + rect.height * (0.18 + Double(j) * 0.22)
                        context.fill(Path(CGRect(x: wx, y: wy, width: 1.4, height: 1.4)),
                                     with: .color(accent.opacity(0.55)))
                    }
                }
            }
            context.fill(Path(ellipseIn: CGRect(x: size.width * 0.58, y: size.height * 0.10,
                                                width: size.width * 0.24, height: size.width * 0.24)),
                         with: .radialGradient(Gradient(colors: [accent.opacity(0.22), .clear]),
                                               center: CGPoint(x: size.width * 0.70, y: size.height * 0.22),
                                               startRadius: 1, endRadius: size.width * 0.16))
            for i in 0..<9 {
                let x = size.width * CGFloat(Double(i) / 8.0)
                var path = Path()
                path.move(to: CGPoint(x: x, y: size.height * 0.52))
                path.addLine(to: CGPoint(x: size.width * 0.5, y: size.height))
                context.stroke(path, with: .color(secondary.opacity(0.045)), lineWidth: 0.8)
            }
        }
    }
}

extension Color {
    init(argb: UInt32, alpha: Double = 1) {
        self.init(
            .sRGB,
            red: Double((argb >> 16) & 0xFF) / 255.0,
            green: Double((argb >> 8) & 0xFF) / 255.0,
            blue: Double(argb & 0xFF) / 255.0,
            opacity: alpha
        )
    }
}
