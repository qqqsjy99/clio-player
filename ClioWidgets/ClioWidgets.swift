import SwiftUI
import UIKit
import WidgetKit

// MARK: - Timeline

struct ClioWidgetEntry: TimelineEntry {
    let date: Date
    let snapshot: ClioWidgetSnapshot
    let playheadMs: Int64
}

enum ClioWidgetTimeline {
    static let maxEntries = 420

    static func entries(snapshot: ClioWidgetSnapshot, now: Date) -> [ClioWidgetEntry] {
        let maxPlayhead = max(snapshot.durationMs, snapshot.lines.last?.endTimeMs ?? 0)
        var playhead = max(0, snapshot.playheadMs(at: now))
        if maxPlayhead > 0 { playhead = min(playhead, maxPlayhead) }

        guard snapshot.isPlaying else {
            return [ClioWidgetEntry(date: now, snapshot: snapshot, playheadMs: playhead)]
        }

        var times: Set<Int64> = [playhead]
        guard let active = snapshot.activeLineIndex(at: playhead) else {
            return [ClioWidgetEntry(date: now, snapshot: snapshot, playheadMs: playhead)]
        }

        // 从当前行开始预生成到未来约 4~6 分钟：逐字时间戳 + 250ms 补帧。
        // WidgetKit 会按每个 entry 的日期切换画面，因此 2x2/4x2 都能逐字/逐段高亮。
        let visibleEnd = min(snapshot.lines.count, active + 90)
        var idx = active
        while idx < visibleEnd && times.count < maxEntries {
            let line = snapshot.lines[idx]
            if line.timeMs > playhead { times.insert(line.timeMs) }
            if line.words.isEmpty {
                var t = max(line.timeMs, playhead)
                while t < line.endTimeMs && times.count < maxEntries {
                    times.insert(t)
                    t += 250
                }
            } else {
                for word in line.words {
                    if word.startMs > playhead { times.insert(word.startMs) }
                    if word.durationMs > 500 {
                        var t = max(word.startMs, playhead) + 250
                        let end = word.startMs + word.durationMs
                        while t < end && times.count < maxEntries {
                            times.insert(t)
                            t += 250
                        }
                    }
                }
            }
            idx += 1
        }

        let sorted = times.sorted().prefix(maxEntries)
        var lastDate = now
        return sorted.map { target in
            var date = snapshot.date(forPlayheadMs: target, from: now)
            if date < lastDate { date = lastDate }
            lastDate = date
            return ClioWidgetEntry(date: date, snapshot: snapshot, playheadMs: target)
        }
    }
}

struct ClioLyricProvider: TimelineProvider {
    func placeholder(in context: Context) -> ClioWidgetEntry {
        ClioWidgetEntry(date: Date(), snapshot: .demo, playheadMs: 1200)
    }

    func getSnapshot(in context: Context, completion: @escaping (ClioWidgetEntry) -> Void) {
        let now = Date()
        let snapshot = ClioWidgetStore.load() ?? .demo
        let playhead = max(0, snapshot.playheadMs(at: now))
        completion(ClioWidgetEntry(date: now, snapshot: snapshot, playheadMs: playhead))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ClioWidgetEntry>) -> Void) {
        let now = Date()
        if let snapshot = ClioWidgetStore.load(), !snapshot.isEmpty {
            completion(Self.timeline(for: snapshot, now: now))
            return
        }
        // 扩展进程刚被拉起时，App Group 容器可能尚未完成挂载，第一次读取会失败。
        // 延迟重试一次，避免整个 2x2/4x2 小组件在空态停留到下一次刷新。
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
            if let snapshot = ClioWidgetStore.load(), !snapshot.isEmpty {
                completion(Self.timeline(for: snapshot, now: Date()))
            } else {
                completion(Timeline(entries: [
                    ClioWidgetEntry(date: now, snapshot: .empty, playheadMs: 0)
                ], policy: .after(now.addingTimeInterval(60))))
            }
        }
    }

    private static func timeline(for snapshot: ClioWidgetSnapshot, now: Date) -> Timeline<ClioWidgetEntry> {
        let entries = ClioWidgetTimeline.entries(snapshot: snapshot, now: now)
        let last = entries.last?.date ?? now
        let finished = snapshot.durationMs > 0 && snapshot.playheadMs(at: now) >= snapshot.durationMs - 500
        let policy: TimelineReloadPolicy = finished ? .after(now.addingTimeInterval(300))
            : .after(last.addingTimeInterval(0.8))
        return Timeline(entries: entries, policy: policy)
    }
}

extension ClioWidgetSnapshot {
    static let demo: ClioWidgetSnapshot = {
        var snap = ClioWidgetSnapshot()
        snap.songId = "demo"
        snap.title = "星云漫游"
        snap.artist = "Clio Player"
        snap.album = "逐字歌词小组件"
        snap.durationMs = 214_000
        snap.isPlaying = true
        snap.anchorDate = Date()
        snap.anchorTimeMs = 0
        snap.themeRaw = "深潜星海"
        snap.lines = [
            ClioWidgetLyricLine(timeMs: 0, durationMs: 4200, text: "把星光写进这一行歌词", translation: "Write the starlight into this line", words: [
                ClioWidgetLyricWord(startMs: 0, durationMs: 500, text: "把"),
                ClioWidgetLyricWord(startMs: 500, durationMs: 500, text: "星"),
                ClioWidgetLyricWord(startMs: 1000, durationMs: 500, text: "光"),
                ClioWidgetLyricWord(startMs: 1500, durationMs: 500, text: "写"),
                ClioWidgetLyricWord(startMs: 2000, durationMs: 500, text: "进"),
                ClioWidgetLyricWord(startMs: 2500, durationMs: 500, text: "这"),
                ClioWidgetLyricWord(startMs: 3000, durationMs: 500, text: "一"),
                ClioWidgetLyricWord(startMs: 3500, durationMs: 500, text: "行")
            ])
        ]
        return snap
    }()
}

// MARK: - Widgets

struct ClioSmallLyricWidget: Widget {
    let kind = "ClioLyricSmall"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: ClioLyricProvider()) { entry in
            ClioSmallWidgetView(entry: entry)
        }
        .configurationDisplayName("逐字歌词 · 2×2")
        .description("小尺寸显示当前歌曲与逐字高亮歌词。")
        .supportedFamilies([.systemSmall])
    }
}

struct ClioMediumLyricWidget: Widget {
    let kind = "ClioLyricMedium"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: ClioLyricProvider()) { entry in
            ClioMediumWidgetView(entry: entry)
        }
        .configurationDisplayName("逐字歌词 · 4×2")
        .description("横向显示封面、歌曲信息与逐字高亮歌词。")
        .supportedFamilies([.systemMedium])
    }
}

@main
struct ClioWidgets: WidgetBundle {
    var body: some Widget {
        ClioSmallLyricWidget()
        ClioMediumLyricWidget()
    }
}

// MARK: - 2x2

private struct ClioSmallWidgetView: View {
    let entry: ClioWidgetEntry

    private var palette: ClioWidgetPalette {
        ClioWidgetPalette.palette(for: entry.snapshot.themeRaw, accentHex: entry.snapshot.accentHex)
    }

    private var activeLine: ClioWidgetLyricLine? {
        entry.snapshot.activeLineIndex(at: entry.playheadMs).flatMap {
            entry.snapshot.lines.indices.contains($0) ? entry.snapshot.lines[$0] : nil
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if entry.snapshot.isEmpty {
                emptyState
            } else {
                HStack(spacing: 5) {
                    Text(entry.snapshot.title)
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(Color(hex: palette.ink))
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    ClioWidgetControls(isPlaying: entry.snapshot.isPlaying,
                                       palette: palette,
                                       compact: true)
                }
                Text(entry.snapshot.artist)
                    .font(.system(size: 9.5, weight: .medium))
                    .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.7))
                    .lineLimit(1)
                    .padding(.top, 1)

                Spacer(minLength: 6)

                Text(karaokeLine)
                    .font(lyricFont(size: 17.5))
                    .lineLimit(3)
                    .minimumScaleFactor(0.68)
                    .multilineTextAlignment(.leading)
                    .shadow(color: Color(hex: palette.glow).opacity(0.28), radius: 6)
                    .frame(maxWidth: .infinity, alignment: .leading)

                if let translation = activeLine?.translation, !translation.isEmpty {
                    Text(translation)
                        .font(translationFont(size: 9))
                        .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.55))
                        .lineLimit(1)
                        .padding(.top, 3)
                }

                Spacer(minLength: 5)

                ClioWidgetProgressBar(playheadMs: entry.playheadMs,
                                      durationMs: entry.snapshot.durationMs,
                                      palette: palette,
                                      compact: true)
            }
        }
        .padding(.horizontal, 2)
        .padding(.vertical, 1)
        .modifier(ClioWidgetChrome(palette: palette))
    }

    private var emptyState: some View {
        VStack(alignment: .leading, spacing: 7) {
            Image(systemName: "music.note.list")
                .font(.system(size: 22, weight: .light))
                .foregroundStyle(Color(hex: palette.accent))
            Text("Clio Player")
                .font(.system(size: 17, weight: .bold))
                .foregroundStyle(Color(hex: palette.ink))
            Text("在 App 中播放歌曲后，这里会同步逐字歌词。")
                .font(.system(size: 10.5, weight: .medium))
                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.65))
                .lineLimit(3)
            Spacer(minLength: 0)
        }
    }

    private var karaokeLine: AttributedString {
        guard let line = activeLine else {
            return AttributedString("♪")
        }
        return ClioKaraokeText.build(line: line, timeMs: entry.playheadMs, palette: palette)
    }

    private var design: Font.Design {
        switch palette.typeFace {
        case .serif: return .serif
        case .rounded: return .rounded
        case .monospaced: return .monospaced
        case .standard: return .default
        }
    }

    private func lyricFont(size: CGFloat) -> Font {
        .system(size: size, weight: palette.heavy ? .heavy : .semibold, design: design)
    }

    private func translationFont(size: CGFloat) -> Font {
        let base = Font.system(size: size, weight: .medium, design: design)
        return palette.italicSub ? base.italic() : base
    }
}

// MARK: - 4x2

private struct ClioMediumWidgetView: View {
    let entry: ClioWidgetEntry

    private var palette: ClioWidgetPalette {
        ClioWidgetPalette.palette(for: entry.snapshot.themeRaw, accentHex: entry.snapshot.accentHex)
    }

    private var activeLine: ClioWidgetLyricLine? {
        entry.snapshot.activeLineIndex(at: entry.playheadMs).flatMap {
            entry.snapshot.lines.indices.contains($0) ? entry.snapshot.lines[$0] : nil
        }
    }

    private var nextLine: ClioWidgetLyricLine? {
        guard let idx = entry.snapshot.activeLineIndex(at: entry.playheadMs),
              entry.snapshot.lines.indices.contains(idx + 1) else { return nil }
        return entry.snapshot.lines[idx + 1]
    }

    var body: some View {
        Group {
            if entry.snapshot.isEmpty {
                emptyState
            } else {
                HStack(spacing: 13) {
                    cover
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 6) {
                            Text(entry.snapshot.title)
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(Color(hex: palette.ink))
                                .lineLimit(1)
                            Spacer(minLength: 2)
                            ClioWidgetControls(isPlaying: entry.snapshot.isPlaying,
                                               palette: palette,
                                               compact: false)
                        }
                        Text(entry.snapshot.artist)
                            .font(.system(size: 10, weight: .medium))
                            .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.68))
                            .lineLimit(1)
                            .padding(.top, 1)

                        Spacer(minLength: 6)

                        Text(karaokeLine)
                            .font(lyricFont(size: 18.5))
                            .lineLimit(2)
                            .minimumScaleFactor(0.7)
                            .multilineTextAlignment(.leading)
                            .shadow(color: Color(hex: palette.glow).opacity(0.30), radius: 7)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        if let translation = activeLine?.translation, !translation.isEmpty {
                            Text(translation)
                                .font(translationFont(size: 9.5))
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.58))
                                .lineLimit(1)
                                .padding(.top, 3)
                        } else if let next = nextLine, !next.text.isEmpty {
                            Text(next.text)
                                .font(.system(size: 9.5, weight: .medium, design: design))
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.42))
                                .lineLimit(1)
                                .padding(.top, 3)
                        }

                        Spacer(minLength: 5)

                        ClioWidgetProgressBar(playheadMs: entry.playheadMs,
                                              durationMs: entry.snapshot.durationMs,
                                              palette: palette,
                                              compact: false)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .modifier(ClioWidgetChrome(palette: palette))
    }

    private var cover: some View {
        Group {
            if let data = ClioWidgetStore.loadCoverData(), let image = UIImage(data: data) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                ZStack {
                    LinearGradient(colors: [
                        Color(hex: palette.accent).opacity(0.30),
                        Color(hex: palette.secondaryAccent).opacity(0.18)
                    ], startPoint: .topLeading, endPoint: .bottomTrailing)
                    Image(systemName: "music.note")
                        .font(.system(size: 26, weight: .light))
                        .foregroundStyle(Color(hex: palette.ink).opacity(0.72))
                }
            }
        }
        .frame(width: 88, height: 88)
        .clipShape(RoundedRectangle(cornerRadius: 15, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .strokeBorder(Color.white.opacity(0.16), lineWidth: 0.7)
        )
        .shadow(color: Color(hex: palette.glow).opacity(0.28), radius: 10, x: 0, y: 4)
    }

    private var emptyState: some View {
        HStack(spacing: 13) {
            ZStack {
                RoundedRectangle(cornerRadius: 15, style: .continuous)
                    .fill(Color(hex: palette.accent).opacity(0.14))
                Image(systemName: "music.note.list")
                    .font(.system(size: 27, weight: .light))
                    .foregroundStyle(Color(hex: palette.accent))
            }
            .frame(width: 88, height: 88)
            VStack(alignment: .leading, spacing: 5) {
                Text("Clio Player")
                    .font(.system(size: 17, weight: .bold))
                    .foregroundStyle(Color(hex: palette.ink))
                Text("播放歌曲后，小组件会同步逐字歌词。")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.65))
                    .lineLimit(2)
            }
            Spacer(minLength: 0)
        }
    }

    private var karaokeLine: AttributedString {
        guard let line = activeLine else {
            return AttributedString("♪")
        }
        return ClioKaraokeText.build(line: line, timeMs: entry.playheadMs, palette: palette)
    }

    private var design: Font.Design {
        switch palette.typeFace {
        case .serif: return .serif
        case .rounded: return .rounded
        case .monospaced: return .monospaced
        case .standard: return .default
        }
    }

    private func lyricFont(size: CGFloat) -> Font {
        .system(size: size, weight: palette.heavy ? .heavy : .semibold, design: design)
    }

    private func translationFont(size: CGFloat) -> Font {
        let base = Font.system(size: size, weight: .medium, design: design)
        return palette.italicSub ? base.italic() : base
    }
}

// MARK: - Karaoke

enum ClioKaraokeText {
    static func build(line: ClioWidgetLyricLine, timeMs: Int64, palette: ClioWidgetPalette) -> AttributedString {
        let ink = Color(hex: palette.ink).opacity(0.40)
        let sung = Color(hex: palette.accent)
        let secondary = Color(hex: palette.secondaryAccent)

        func colored(_ text: String, sungFraction: Double) -> AttributedString {
            let chars = Array(text)
            guard !chars.isEmpty else { return AttributedString() }
            let filled = max(0, min(chars.count, Int((Double(chars.count) * sungFraction).rounded())))
            var out = AttributedString()
            if filled > 0 {
                var part = AttributedString(String(chars[0..<filled]))
                part.foregroundColor = sung
                out += part
            }
            if filled < chars.count {
                var part = AttributedString(String(chars[filled..<chars.count]))
                part.foregroundColor = ink
                out += part
            }
            return out
        }

        var result = AttributedString()
        if line.words.isEmpty {
            let duration = max(1, line.endTimeMs - line.timeMs)
            let fraction = max(0, min(1, Double(timeMs - line.timeMs) / Double(duration)))
            result = colored(line.text, sungFraction: fraction)
        } else {
            for word in line.words {
                let duration = max(1, word.durationMs)
                let fraction = max(0, min(1, Double(timeMs - word.startMs) / Double(duration)))
                result += colored(word.text, sungFraction: fraction)
            }
            // 极少数歌词的 words 拼接与整行文本略有差异时，用整行文本兜底。
            if result.characters.isEmpty {
                result = colored(line.text, sungFraction: 0)
            }
        }
        if result.characters.isEmpty {
            var fallback = AttributedString("♪")
            fallback.foregroundColor = secondary
            result = fallback
        }
        return result
    }
}

// MARK: - Chrome

/// 桌面小组件上的播放控制。iOS 17+ 用 AppIntent 按钮直接控制 App 播放；
/// iOS 16 只展示状态图标。
private struct ClioWidgetControls: View {
    let isPlaying: Bool
    let palette: ClioWidgetPalette
    var compact: Bool = false

    private var iconSize: CGFloat { compact ? 9.5 : 10.5 }
    private var buttonSize: CGFloat { compact ? 21 : 24 }
    private var spacing: CGFloat { compact ? 5 : 6 }

    var body: some View {
        HStack(spacing: spacing) {
            if #available(iOS 17.0, *) {
                if !compact {
                    Button(intent: ClioPreviousTrackIntent()) {
                        button("backward.end.fill")
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("上一首")
                }
                Button(intent: ClioTogglePlaybackIntent()) {
                    button(isPlaying ? "pause.fill" : "play.fill")
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isPlaying ? "暂停" : "播放")
                Button(intent: ClioNextTrackIntent()) {
                    button("forward.end.fill")
                }
                .buttonStyle(.plain)
                .accessibilityLabel("下一首")
            } else {
                Image(systemName: isPlaying ? "waveform" : "pause.fill")
                    .font(.system(size: iconSize, weight: .bold))
                    .foregroundStyle(Color(hex: palette.accent).opacity(0.9))
            }
        }
    }

    private func button(_ name: String) -> some View {
        Image(systemName: name)
            .font(.system(size: iconSize, weight: .bold))
            .foregroundStyle(Color(hex: palette.ink).opacity(0.92))
            .frame(width: buttonSize, height: buttonSize)
            .background(Color.white.opacity(0.14), in: Circle())
            .overlay(Circle().strokeBorder(Color.white.opacity(0.18), lineWidth: 0.5))
    }
}

private struct ClioWidgetProgressBar: View {
    let playheadMs: Int64
    let durationMs: Int64
    let palette: ClioWidgetPalette
    let compact: Bool

    private var progress: Double {
        guard durationMs > 0 else { return 0 }
        return max(0, min(1, Double(playheadMs) / Double(durationMs)))
    }

    var body: some View {
        VStack(spacing: compact ? 3 : 4) {
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color(hex: palette.ink).opacity(0.16))
                    Capsule()
                        .fill(LinearGradient(colors: [
                            Color(hex: palette.accent),
                            Color(hex: palette.secondaryAccent)
                        ], startPoint: .leading, endPoint: .trailing))
                        .frame(width: max(2, geo.size.width * progress))
                }
            }
            .frame(height: compact ? 2.5 : 3)
            if !compact {
                HStack {
                    Text(timeText(playheadMs))
                    Spacer()
                    Text(timeText(durationMs))
                }
                .font(.system(size: 8.5, weight: .medium, design: .monospaced))
                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.55))
            }
        }
    }

    private func timeText(_ ms: Int64) -> String {
        let total = max(0, Int(ms / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

private struct ClioWidgetChrome: ViewModifier {
    let palette: ClioWidgetPalette

    func body(content: Content) -> some View {
        if #available(iOS 17.0, *) {
            content
                .containerBackground(for: .widget) {
                    ClioWidgetThemeBackground(palette: palette)
                }
        } else {
            content
                .padding(12)
                .background(ClioWidgetThemeBackground(palette: palette))
        }
    }
}

// MARK: - Background

struct ClioWidgetThemeBackground: View {
    let palette: ClioWidgetPalette

    var body: some View {
        GeometryReader { geo in
            let coverImage = ClioWidgetStore.loadCoverData().flatMap { UIImage(data: $0) }
            ZStack {
                if let coverImage {
                    // 与 App 播放器一致：封面高斯模糊铺底，歌词主题只决定文字与高亮色。
                    Image(uiImage: coverImage)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                        .blur(radius: 32)
                    LinearGradient(colors: [
                        Color.black.opacity(0.30),
                        Color.black.opacity(0.56)
                    ], startPoint: .top, endPoint: .bottom)
                } else {
                    LinearGradient(colors: [
                        Color(hex: palette.backgroundTop),
                        Color(hex: palette.backgroundBottom)
                    ], startPoint: .topLeading, endPoint: .bottomTrailing)

                    Canvas { context, size in
                        drawEffect(context: &context, size: size)
                    }

                    if !palette.watermark.isEmpty {
                        Text(palette.watermark)
                            .font(.system(size: min(geo.size.width, geo.size.height) * 0.52,
                                          weight: .black, design: .serif))
                            .foregroundStyle(Color(hex: palette.ink).opacity(0.055))
                            .rotationEffect(.degrees(-8))
                            .offset(x: geo.size.width * 0.18, y: geo.size.height * 0.24)
                            .clipped()
                    }
                }

                RadialGradient(colors: [.clear, Color.black.opacity(0.34)],
                               center: .center, startRadius: 18, endRadius: max(geo.size.width, geo.size.height) * 0.78)
                    .blendMode(.multiply)
            }
        }
    }

    private func drawEffect(context: inout GraphicsContext, size: CGSize) {
        let accent = Color(hex: palette.accent)
        let secondary = Color(hex: palette.secondaryAccent)
        switch palette.effect {
        case .none:
            break

        case .causticWave:
            for band in 0..<3 {
                var path = Path()
                let yBase = size.height * (0.26 + Double(band) * 0.22)
                path.move(to: CGPoint(x: 0, y: yBase))
                var x: CGFloat = 0
                while x <= size.width {
                    let y = yBase + sin((x / size.width) * .pi * 2 + Double(band)) * size.height * 0.045
                    path.addLine(to: CGPoint(x: x, y: y))
                    x += 8
                }
                context.stroke(path, with: .color((band == 1 ? secondary : accent).opacity(0.10)),
                               lineWidth: 1.2)
            }
            for i in 0..<10 {
                let x = size.width * CGFloat((Double(i) * 0.37).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((Double(i) * 0.61).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(2 + (i % 4) * 2)
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: r, height: r)),
                             with: .color(accent.opacity(0.18)))
            }

        case .waterMirror:
            context.fill(Path(CGRect(x: 0, y: size.height * 0.46, width: size.width, height: size.height * 0.54)),
                         with: .linearGradient(Gradient(colors: [secondary.opacity(0.14), .clear]),
                                               startPoint: CGPoint(x: size.width / 2, y: size.height * 0.46),
                                               endPoint: CGPoint(x: size.width / 2, y: size.height)))
            for i in 0..<7 {
                let y = size.height * (0.54 + Double(i) * 0.055)
                let inset = CGFloat(i) * 8
                var path = Path()
                path.move(to: CGPoint(x: inset, y: y))
                path.addLine(to: CGPoint(x: size.width - inset, y: y))
                context.stroke(path, with: .color(accent.opacity(0.10)), lineWidth: 1)
            }

        case .prismSlash:
            for i in 0..<5 {
                let x = size.width * (0.10 + Double(i) * 0.19)
                var path = Path()
                path.move(to: CGPoint(x: x, y: -size.height * 0.2))
                path.addLine(to: CGPoint(x: x + size.width * 0.10, y: -size.height * 0.2))
                path.addLine(to: CGPoint(x: x + size.width * 0.35, y: size.height * 1.2))
                path.addLine(to: CGPoint(x: x + size.width * 0.25, y: size.height * 1.2))
                path.closeSubpath()
                let color = i % 2 == 0 ? accent : secondary
                context.fill(path, with: .color(color.opacity(0.07)))
                context.stroke(path, with: .color(color.opacity(0.12)), lineWidth: 0.8)
            }

        case .spaceWarp:
            let center = CGPoint(x: size.width * 0.68, y: size.height * 0.42)
            for i in 0..<22 {
                let angle = Double(i) / 22.0 * .pi * 2
                let inner = CGFloat(12 + (i % 5) * 5)
                let outer = max(size.width, size.height) * CGFloat(0.55 + Double(i % 3) * 0.16)
                let c = CGFloat(cos(angle))
                let s = CGFloat(sin(angle))
                var path = Path()
                path.move(to: CGPoint(x: center.x + c * inner,
                                      y: center.y + s * inner))
                path.addLine(to: CGPoint(x: center.x + c * outer,
                                         y: center.y + s * outer))
                context.stroke(path, with: .color(accent.opacity(0.07 + Double(i % 4) * 0.02)),
                               lineWidth: 0.8)
            }

        case .cyberGlitch:
            for i in 0..<8 {
                let y = size.height * (0.12 + Double(i) * 0.11)
                let w = size.width * CGFloat(0.18 + Double((i * 7) % 5) * 0.12)
                let x = size.width * CGFloat(Double((i * 13) % 7) / 9.0)
                context.fill(Path(CGRect(x: x, y: y, width: w, height: 1.5)),
                             with: .color((i % 2 == 0 ? accent : secondary).opacity(0.18)))
            }
            var grid = Path()
            for i in 0..<6 {
                let x = size.width * CGFloat(i) / 5
                grid.move(to: CGPoint(x: x, y: 0))
                grid.addLine(to: CGPoint(x: x, y: size.height))
            }
            context.stroke(grid, with: .color(secondary.opacity(0.06)), lineWidth: 0.7)

        case .verticalCalligraphy:
            for i in 0..<6 {
                let x = size.width * (0.14 + Double(i) * 0.15)
                let h = size.height * CGFloat(0.28 + Double((i * 3) % 5) * 0.09)
                let y = size.height * CGFloat(Double((i * 5) % 4) * 0.12)
                let rect = CGRect(x: x, y: y, width: 2.4 + CGFloat(i % 2), height: h)
                context.fill(Path(roundedRect: rect, cornerRadius: 2),
                             with: .color(accent.opacity(0.12)))
            }

        case .constellation:
            let points: [CGPoint] = (0..<11).map { i in
                CGPoint(x: size.width * CGFloat((Double(i) * 0.37 + 0.08).truncatingRemainder(dividingBy: 1)),
                        y: size.height * CGFloat((Double(i) * 0.53 + 0.12).truncatingRemainder(dividingBy: 1)))
            }
            var links = Path()
            for i in points.indices {
                let p = points[i]
                context.fill(Path(ellipseIn: CGRect(x: p.x - 1.4, y: p.y - 1.4, width: 2.8, height: 2.8)),
                             with: .color(accent.opacity(0.55)))
                if i > 0 {
                    links.move(to: points[i - 1])
                    links.addLine(to: p)
                }
            }
            context.stroke(links, with: .color(secondary.opacity(0.14)), lineWidth: 0.7)
            context.fill(Path(ellipseIn: CGRect(x: size.width * 0.70, y: size.height * 0.10,
                                                width: size.width * 0.28, height: size.width * 0.28)),
                         with: .radialGradient(Gradient(colors: [accent.opacity(0.20), .clear]),
                                               center: CGPoint(x: size.width * 0.84, y: size.height * 0.24),
                                               startRadius: 2, endRadius: size.width * 0.18))

        case .popSticker:
            for i in 0..<7 {
                let x = size.width * CGFloat((Double(i) * 0.31 + 0.12).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((Double(i) * 0.47 + 0.18).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(8 + (i % 3) * 7)
                let color = i % 2 == 0 ? accent : secondary
                context.stroke(Path(ellipseIn: CGRect(x: x, y: y, width: r, height: r)),
                               with: .color(color.opacity(0.16)), lineWidth: 1.2)
                context.fill(Path(ellipseIn: CGRect(x: x + r * 0.35, y: y + r * 0.35,
                                                    width: r * 0.3, height: r * 0.3)),
                             with: .color(color.opacity(0.24)))
            }

        case .painterlyBloom:
            for i in 0..<8 {
                let x = size.width * CGFloat((Double(i) * 0.43 + 0.10).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((Double(i) * 0.59 + 0.16).truncatingRemainder(dividingBy: 1))
                let r = CGFloat(18 + (i % 4) * 10)
                let color = i % 2 == 0 ? accent : secondary
                context.fill(Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2)),
                             with: .radialGradient(Gradient(colors: [color.opacity(0.13), .clear]),
                                                   center: CGPoint(x: x, y: y),
                                                   startRadius: 0, endRadius: r))
            }

        case .cinemaGate:
            context.fill(Path(CGRect(x: 0, y: 0, width: size.width, height: size.height * 0.08)),
                         with: .color(.black.opacity(0.42)))
            context.fill(Path(CGRect(x: 0, y: size.height * 0.92, width: size.width, height: size.height * 0.08)),
                         with: .color(.black.opacity(0.42)))
            for i in 0..<16 {
                let x = size.width * CGFloat((Double(i) * 0.29).truncatingRemainder(dividingBy: 1))
                let y = size.height * CGFloat((Double(i) * 0.67).truncatingRemainder(dividingBy: 1))
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 1, height: 1)),
                             with: .color(accent.opacity(0.35)))
            }

        case .tokyo:
            let heights: [CGFloat] = [0.16, 0.28, 0.20, 0.38, 0.24, 0.44, 0.18, 0.32, 0.22, 0.36, 0.19, 0.30]
            let w = size.width / CGFloat(heights.count)
            for (i, hRatio) in heights.enumerated() {
                let h = size.height * hRatio
                let rect = CGRect(x: CGFloat(i) * w + 1, y: size.height - h, width: w - 2, height: h)
                context.fill(Path(rect), with: .color(.black.opacity(0.34)))
                if i % 2 == 0 {
                    context.fill(Path(CGRect(x: rect.minX + w * 0.28, y: rect.minY + h * 0.18,
                                             width: 1.4, height: 1.4)),
                                 with: .color(accent.opacity(0.65)))
                }
            }
            context.fill(Path(ellipseIn: CGRect(x: size.width * 0.60, y: size.height * 0.12,
                                                width: size.width * 0.22, height: size.width * 0.22)),
                         with: .radialGradient(Gradient(colors: [accent.opacity(0.20), .clear]),
                                               center: CGPoint(x: size.width * 0.71, y: size.height * 0.23),
                                               startRadius: 1, endRadius: size.width * 0.14))
        }
    }
}

// MARK: - Color hex

extension Color {
    init(hex: UInt32, alpha: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255.0,
            green: Double((hex >> 8) & 0xFF) / 255.0,
            blue: Double(hex & 0xFF) / 255.0,
            opacity: alpha
        )
    }
}
