import CoreImage
import SwiftUI
import UIKit
import WidgetKit

// MARK: - Entry

/// 一个 entry 在生成阶段就把渲染需要的一切算好：色板、字体、配色后的逐字
/// AttributedString、翻译/下一行文本、进度与封面图。View 的 body 只做拼接，
/// 不再在每一帧里重算 CoreText / AttributedString / 读磁盘。
struct ClioWidgetRenderData {
    let palette: ClioWidgetPalette
    let hasContent: Bool
    let title: String
    let artist: String
    let isPlaying: Bool
    let progress: Double
    let elapsedText: String
    let durationText: String
    let translation: String?
    let followingText: String?
    let karaoke: AttributedString
    let cover: UIImage?
    /// 时间线级别只算一次的高斯模糊封面。所有 entry 共用同一张已模糊的图，
    /// 渲染时不再对每个 entry 执行 `.blur(radius:)`，避免 WidgetRenderer
    /// 在播放窗口内持续做昂贵的离屏模糊。
    let blurredCover: UIImage?

    let titleFont: Font
    let artistFont: Font
    let lyricFont: Font
    let translationFont: Font
    let followingFont: Font

    static func make(
        snapshot: ClioWidgetSnapshot,
        playheadMs: Int64,
        family: WidgetFamily,
        cover: UIImage?,
        blurredCover: UIImage?
    ) -> ClioWidgetRenderData {
        let compact = family == .systemSmall
        let palette = ClioWidgetPalette.palette(for: snapshot.themeRaw, accentHex: snapshot.accentHex)
        let design = fontDesign(for: palette.typeFace)
        let activeIndex = snapshot.activeLineIndex(at: playheadMs)
        let activeLine: ClioWidgetLyricLine? = activeIndex.flatMap {
            snapshot.lines.indices.contains($0) ? snapshot.lines[$0] : nil
        }
        let followingText: String? = {
            guard let idx = activeIndex, snapshot.lines.indices.contains(idx + 1) else { return nil }
            let text = snapshot.lines[idx + 1].text
            return text.isEmpty ? nil : text
        }()

        let karaoke: AttributedString
        if let activeLine {
            karaoke = ClioKaraokeText.build(line: activeLine, timeMs: playheadMs, palette: palette)
        } else {
            var fallback = AttributedString("♪")
            fallback.foregroundColor = Color(hex: palette.secondaryAccent)
            karaoke = fallback
        }

        let translation = activeLine?.translation.flatMap { $0.isEmpty ? nil : $0 }
        let duration = max(0, snapshot.durationMs)
        let progress: Double = duration > 0
            ? max(0, min(1, Double(playheadMs) / Double(duration)))
            : 0

        return ClioWidgetRenderData(
            palette: palette,
            hasContent: !snapshot.isEmpty || !snapshot.lines.isEmpty,
            title: snapshot.title,
            artist: snapshot.artist,
            isPlaying: snapshot.isPlaying,
            progress: progress,
            elapsedText: timeText(playheadMs),
            durationText: timeText(duration),
            translation: translation,
            followingText: followingText,
            karaoke: karaoke,
            cover: cover,
            blurredCover: blurredCover,
            titleFont: .system(size: compact ? 12.5 : 13.5, weight: .semibold),
            artistFont: .system(size: compact ? 9.5 : 10, weight: .medium),
            lyricFont: .system(size: compact ? 17.5 : 18.5,
                              weight: palette.heavy ? .heavy : .semibold,
                              design: design),
            translationFont: {
                let base = Font.system(size: compact ? 9 : 9.5, weight: .medium, design: design)
                return palette.italicSub ? base.italic() : base
            }(),
            followingFont: .system(size: 9.5, weight: .medium, design: design)
        )
    }

    private static func fontDesign(for typeFace: ClioWidgetPalette.TypeFace) -> Font.Design {
        switch typeFace {
        case .serif: return .serif
        case .rounded: return .rounded
        case .monospaced: return .monospaced
        case .standard: return .default
        }
    }

    private static func timeText(_ ms: Int64) -> String {
        let total = max(0, Int(ms / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

struct ClioWidgetEntry: TimelineEntry {
    let date: Date
    let playheadMs: Int64
    let render: ClioWidgetRenderData
}

/// WidgetKit 会把 entry 里的图片一并归档，systemSmall 的上限约 1073×976 px。
/// 历史版本写入的封面可能是 1080px，这里统一在 widget 侧再兜底缩小，
/// 避免整条 timeline 因 imageTooLarge 归档失败而停留在旧空态。
enum ClioWidgetImage {
    static let maxPixel: CGFloat = 600

    /// 把封面压到 ≤160px 后做一次高斯模糊。模糊结果在整条时间线里复用，
    /// 每个 entry 只做缩放绘制，不再重复跑 `.blur(radius: 32)`。
    /// 该函数只在 provider 生成时间线时调用，开销与 entry 数量无关；
    /// 分辨率刻意压得很低，避免同一条时间线的归档体积被每 entry 的底图撑大。
    static func blurredCover(_ image: UIImage, radius: CGFloat = 14) -> UIImage? {
        // CIImage(cgImage:) 不读取 UIImage.imageOrientation，先归一化，
        // 避免带旋转信息的封面在背景里被放倒。
        var source = image
        if image.imageOrientation != .up {
            let format = UIGraphicsImageRendererFormat.default()
            format.scale = 1
            let renderer = UIGraphicsImageRenderer(size: image.size, format: format)
            source = renderer.image { _ in
                image.draw(in: CGRect(origin: .zero, size: image.size))
            }
        }
        guard let cgImage = source.cgImage else { return nil }
        var ciImage = CIImage(cgImage: cgImage)
        let longest = max(ciImage.extent.width, ciImage.extent.height)
        guard longest > 0 else { return nil }

        let scale = min(1, 160 / longest)
        if scale < 1 {
            ciImage = ciImage.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        }
        let extent = ciImage.extent
        let blurred = ciImage
            .clampedToExtent()
            .applyingFilter("CIGaussianBlur", parameters: [kCIInputRadiusKey: radius])
            .cropped(to: extent)

        let context = CIContext(options: [.useSoftwareRenderer: false])
        guard let output = context.createCGImage(blurred, from: extent) else { return nil }
        return UIImage(cgImage: output)
    }

    static func cover(from data: Data?) -> UIImage? {
        guard let data, let image = UIImage(data: data) else { return nil }
        let pixelW = max(1, image.size.width * image.scale)
        let pixelH = max(1, image.size.height * image.scale)
        let longest = max(pixelW, pixelH)
        guard longest > maxPixel else { return image }

        let ratio = maxPixel / longest
        let target = CGSize(width: max(1, (pixelW * ratio).rounded()),
                            height: max(1, (pixelH * ratio).rounded()))
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: target, format: format)
        return renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: target))
        }
    }
}

enum ClioWidgetTimeline {
    /// WidgetKit 对 `.after` 重载有刷新预算，因此时间线要自带足够长的逐字窗口；
    /// 但逐字 entry 比逐词密得多，一条时间线也不能无限增长（归档体积与系统限制）。
    /// 折中：每次生成未来 150 秒的逐字 entry，硬上限 720 条，窗口用尽前安排一次
    /// 兜底重载滚动到下个窗口。即使重载被系统拒绝，150 秒窗口本身也足以覆盖
    /// 连续 2 分钟以上的播放，不会像旧版 20 秒窗口那样很快停更。
    static let maxEntries = 720
    static let horizonMs: Int64 = 150_000
    static let reloadLeadMs: Int64 = 15_000

    static func entries(
        snapshot: ClioWidgetSnapshot,
        now: Date,
        family: WidgetFamily,
        cover: UIImage?,
        blurredCover: UIImage?
    ) -> [ClioWidgetEntry] {
        let songEnd = max(snapshot.durationMs, snapshot.lines.last?.endTimeMs ?? 0)
        var playhead = max(0, snapshot.playheadMs(at: now))
        if songEnd > 0 { playhead = min(playhead, songEnd) }

        func renderData(_ target: Int64) -> ClioWidgetRenderData {
            ClioWidgetRenderData.make(snapshot: snapshot, playheadMs: target,
                                      family: family, cover: cover, blurredCover: blurredCover)
        }

        // 暂停 / 无歌词：只给当前这一刻。
        guard snapshot.isPlaying, !snapshot.lines.isEmpty else {
            return [ClioWidgetEntry(date: now, playheadMs: playhead, render: renderData(playhead))]
        }

        // 最多看未来 150 秒；歌曲剩余不足 150 秒时只排到歌曲结束。
        let horizon: Int64 = {
            let end = songEnd > playhead ? songEnd : playhead + horizonMs
            return min(end, playhead + horizonMs)
        }()
        var candidates: [Int64] = [playhead]

        // 逐字边界：把每个 word 的 duration 按字符数均分，第 i 个字在
        // startMs + i * duration / chars.count 点亮。这样渲染侧每个 entry
        // 最多只会多亮一个字，不会出现 2~3 个字一起跳的情况。
        // 只有 LRC（words 为空）的行按整行 duration 均分到字符。
        func addCharacters(startMs: Int64, durationMs: Int64, text: String) {
            let count = text.count
            guard count > 1 else { return }
            let duration = max(1, durationMs)
            for i in 1..<count {
                // 向上取整，保证 entry 时间点与 filledCount 的整数判定完全一致：
                // 若用整数除法截断，边界点可能比真正点亮时刻早 1ms，最后一个字
                // 会等不到 entry 而拖到下一个词才亮。
                let numerator = duration * Int64(i) + Int64(count) - 1
                let t = startMs + numerator / Int64(count)
                if t > playhead && t <= horizon { candidates.append(t) }
            }
        }

        for line in snapshot.lines {
            if line.endTimeMs <= playhead { continue }
            if line.timeMs > horizon { break }

            if line.timeMs > playhead { candidates.append(line.timeMs) }
            let lineEnd = line.endTimeMs
            if lineEnd > playhead && lineEnd <= horizon { candidates.append(lineEnd) }

            if line.words.isEmpty {
                addCharacters(startMs: line.timeMs,
                              durationMs: line.endTimeMs - line.timeMs,
                              text: line.text)
                continue
            }

            for word in line.words {
                let start = word.startMs
                if start > playhead && start <= horizon { candidates.append(start) }
                addCharacters(startMs: start, durationMs: word.durationMs, text: word.text)
            }
        }

        // 去掉“渲染结果看起来完全没变”的时间点（例如只多点亮了一个空格）。
        // 既能压缩 entry 数量，也不会牺牲任何可见的逐字推进。
        let ordered = Array(Set(candidates)).sorted()
        var targets: [Int64] = []
        var lastState: [Int]?
        for target in ordered {
            let state = ClioKaraokeText.visibleState(snapshot: snapshot, timeMs: target)
            if state != lastState {
                targets.append(target)
                lastState = state
            }
        }

        let capped = targets.prefix(maxEntries)
        var lastDate = now
        return capped.map { target in
            var date = snapshot.date(forPlayheadMs: target, from: now)
            if date < lastDate { date = lastDate }
            lastDate = date
            return ClioWidgetEntry(
                date: date,
                playheadMs: target,
                render: renderData(target)
            )
        }
    }
}

struct ClioLyricProvider: TimelineProvider {
    func placeholder(in context: Context) -> ClioWidgetEntry {
        let now = Date()
        return ClioWidgetEntry(
            date: now,
            playheadMs: 1200,
            render: .make(snapshot: .demo, playheadMs: 1200, family: context.family,
                          cover: nil, blurredCover: nil)
        )
    }

    func getSnapshot(in context: Context, completion: @escaping (ClioWidgetEntry) -> Void) {
        let now = Date()
        // 整个 provider 生命周期里只读一次快照与一次封面。
        let loaded = ClioWidgetStore.load()
        let snapshot: ClioWidgetSnapshot
        if let loaded, !loaded.isEmpty || !loaded.lines.isEmpty {
            snapshot = loaded
        } else {
            snapshot = .demo
        }
        let cover = snapshot.hasCover
            ? ClioWidgetImage.cover(from: ClioWidgetStore.loadCoverData())
            : nil
        let blurredCover = cover.flatMap { ClioWidgetImage.blurredCover($0) }
        let playhead = max(0, snapshot.playheadMs(at: now))
        completion(ClioWidgetEntry(
            date: now,
            playheadMs: playhead,
            render: .make(snapshot: snapshot, playheadMs: playhead, family: context.family,
                          cover: cover, blurredCover: blurredCover)
        ))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ClioWidgetEntry>) -> Void) {
        loadTimeline(context: context, now: Date(), attempt: 0, completion: completion)
    }

    /// 读取只在 getTimeline 里做。扩展进程刚被拉起时 App Group 容器可能尚未挂载，
    /// 首次读取会失败，保留一次 1.2s 延迟重试；仍失败则 5s 后让系统再试，避免空态停留过久。
    private func loadTimeline(
        context: Context,
        now: Date,
        attempt: Int,
        completion: @escaping (Timeline<ClioWidgetEntry>) -> Void
    ) {
        if let snapshot = ClioWidgetStore.load(), !snapshot.isEmpty || !snapshot.lines.isEmpty {
            let cover = snapshot.hasCover
                ? ClioWidgetImage.cover(from: ClioWidgetStore.loadCoverData())
                : nil
            // 模糊封面只算这一次，整条时间线共享；每个 entry 只重绘文字层。
            let blurredCover = cover.flatMap { ClioWidgetImage.blurredCover($0) }
            completion(Self.timeline(for: snapshot, now: Date(), family: context.family,
                                     cover: cover, blurredCover: blurredCover))
            return
        }

        if attempt == 0 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
                self.loadTimeline(context: context, now: now, attempt: 1, completion: completion)
            }
            return
        }

        let render = ClioWidgetRenderData.make(
            snapshot: .empty,
            playheadMs: 0,
            family: context.family,
            cover: nil,
            blurredCover: nil
        )
        completion(Timeline(entries: [
            ClioWidgetEntry(date: now, playheadMs: 0, render: render)
        ], policy: .after(now.addingTimeInterval(5))))
    }

    private static func timeline(
        for snapshot: ClioWidgetSnapshot,
        now: Date,
        family: WidgetFamily,
        cover: UIImage?,
        blurredCover: UIImage?
    ) -> Timeline<ClioWidgetEntry> {
        let entries = ClioWidgetTimeline.entries(snapshot: snapshot, now: now, family: family,
                                                 cover: cover, blurredCover: blurredCover)
        let last = entries.last?.date ?? now
        let finished = snapshot.durationMs > 0 && snapshot.playheadMs(at: now) >= snapshot.durationMs - 500
        let policy: TimelineReloadPolicy
        if snapshot.isPlaying && !finished {
            // 时间线覆盖到歌曲结束就无需重载；否则（150 秒窗口用完或 720 条触顶）
            // 在窗口结束前 15 秒请求一次兜底重载，把逐字窗口滚到下一段。
            let songEnd = max(snapshot.durationMs, snapshot.lines.last?.endTimeMs ?? 0)
            let playhead = snapshot.playheadMs(at: now)
            let horizonEnd = min(songEnd > playhead ? songEnd : playhead + ClioWidgetTimeline.horizonMs,
                                 playhead + ClioWidgetTimeline.horizonMs)
            let lastPlayhead = entries.last?.playheadMs ?? playhead
            let reachedHorizon = lastPlayhead >= horizonEnd - 1_500
            let coversRestOfSong = songEnd > playhead && reachedHorizon && horizonEnd >= songEnd
            // 未来没有逐字变化（间奏、尾奏或无歌词）时不必频繁重载，交给 App 的
            // 状态变化触发即可。
            let hasFutureChanges = lastPlayhead > playhead + 500
            if coversRestOfSong || !hasFutureChanges {
                // 已排到歌曲结束 / 未来无变化；后续切歌、暂停会由 App 主动触发重载。
                policy = .after(now.addingTimeInterval(300))
            } else {
                let refresh = max(now.addingTimeInterval(30),
                                  last.addingTimeInterval(-Double(ClioWidgetTimeline.reloadLeadMs) / 1000))
                policy = .after(refresh)
            }
        } else {
            // 暂停 / 已播完：画面静止，交给 App 的状态变化触发重载即可。
            policy = .after(now.addingTimeInterval(300))
        }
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

    private var render: ClioWidgetRenderData { entry.render }
    private var palette: ClioWidgetPalette { entry.render.palette }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !render.hasContent {
                emptyState
            } else {
                HStack(spacing: 5) {
                    Text(render.title)
                        .font(render.titleFont)
                        .foregroundStyle(Color(hex: palette.ink))
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    ClioWidgetControls(isPlaying: render.isPlaying,
                                       palette: palette,
                                       compact: true)
                }
                Text(render.artist)
                    .font(render.artistFont)
                    .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.7))
                    .lineLimit(1)
                    .padding(.top, 1)

                Spacer(minLength: 6)

                Text(render.karaoke)
                    .font(render.lyricFont)
                    .lineLimit(3)
                    .minimumScaleFactor(0.68)
                    .multilineTextAlignment(.leading)
                    .shadow(color: Color(hex: palette.glow).opacity(0.28), radius: 6)
                    .frame(maxWidth: .infinity, alignment: .leading)

                if let translation = render.translation {
                    Text(translation)
                        .font(render.translationFont)
                        .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.55))
                        .lineLimit(1)
                        .padding(.top, 3)
                }

                Spacer(minLength: 5)

                ClioWidgetProgressBar(progress: render.progress,
                                      elapsedText: render.elapsedText,
                                      durationText: render.durationText,
                                      palette: palette,
                                      compact: true)
            }
        }
        .padding(.horizontal, 2)
        .padding(.vertical, 1)
        .modifier(ClioWidgetChrome(palette: palette,
                                   cover: render.cover,
                                   blurredCover: render.blurredCover))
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
}

// MARK: - 4x2

private struct ClioMediumWidgetView: View {
    let entry: ClioWidgetEntry

    private var render: ClioWidgetRenderData { entry.render }
    private var palette: ClioWidgetPalette { entry.render.palette }

    var body: some View {
        Group {
            if !render.hasContent {
                emptyState
            } else {
                HStack(spacing: 13) {
                    cover
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 6) {
                            Text(render.title)
                                .font(render.titleFont)
                                .foregroundStyle(Color(hex: palette.ink))
                                .lineLimit(1)
                            Spacer(minLength: 2)
                            ClioWidgetControls(isPlaying: render.isPlaying,
                                               palette: palette,
                                               compact: false)
                        }
                        Text(render.artist)
                            .font(render.artistFont)
                            .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.68))
                            .lineLimit(1)
                            .padding(.top, 1)

                        Spacer(minLength: 6)

                        Text(render.karaoke)
                            .font(render.lyricFont)
                            .lineLimit(2)
                            .minimumScaleFactor(0.7)
                            .multilineTextAlignment(.leading)
                            .shadow(color: Color(hex: palette.glow).opacity(0.30), radius: 7)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        if let translation = render.translation {
                            Text(translation)
                                .font(render.translationFont)
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.58))
                                .lineLimit(1)
                                .padding(.top, 3)
                        } else if let following = render.followingText {
                            Text(following)
                                .font(render.followingFont)
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.42))
                                .lineLimit(1)
                                .padding(.top, 3)
                        }

                        Spacer(minLength: 5)

                        ClioWidgetProgressBar(progress: render.progress,
                                              elapsedText: render.elapsedText,
                                              durationText: render.durationText,
                                              palette: palette,
                                              compact: false)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .modifier(ClioWidgetChrome(palette: palette,
                                   cover: render.cover,
                                   blurredCover: render.blurredCover))
    }

    private var cover: some View {
        Group {
            if let image = render.cover {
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
}

// MARK: - Karaoke

enum ClioKaraokeText {
    static func build(line: ClioWidgetLyricLine, timeMs: Int64, palette: ClioWidgetPalette) -> AttributedString {
        let ink = Color(hex: palette.ink).opacity(0.40)
        let sung = Color(hex: palette.accent)
        let secondary = Color(hex: palette.secondaryAccent)

        func colored(_ text: String, filled: Int) -> AttributedString {
            let chars = Array(text)
            guard !chars.isEmpty else { return AttributedString() }
            let count = max(0, min(chars.count, filled))
            var out = AttributedString()
            if count > 0 {
                var part = AttributedString(String(chars[0..<count]))
                part.foregroundColor = sung
                out += part
            }
            if count < chars.count {
                var part = AttributedString(String(chars[count..<chars.count]))
                part.foregroundColor = ink
                out += part
            }
            return out
        }

        var result = AttributedString()
        if line.words.isEmpty {
            // 只有整行 LRC 时，按整行 duration 把字均分开。
            let filled = filledCount(charCount: line.text.count,
                                     startMs: line.timeMs,
                                     durationMs: line.endTimeMs - line.timeMs,
                                     timeMs: timeMs)
            result = colored(line.text, filled: filled)
        } else {
            for word in line.words {
                let filled = filledCount(charCount: word.text.count,
                                         startMs: word.startMs,
                                         durationMs: word.durationMs,
                                         timeMs: timeMs)
                result += colored(word.text, filled: filled)
            }
            // 极少数歌词的 words 拼接与整行文本略有差异时，用整行文本兜底。
            if result.characters.isEmpty {
                result = colored(line.text, filled: 0)
            }
        }
        if result.characters.isEmpty {
            var fallback = AttributedString("♪")
            fallback.foregroundColor = secondary
            result = fallback
        }
        return result
    }

    /// 与渲染完全一致的字级进度：第 i 个字在 `startMs + i * duration / charCount`
    /// 点亮，因此 t == startMs 时第一个字已经点亮，t 到达 duration 时整词点亮。
    static func filledCount(charCount: Int, startMs: Int64, durationMs: Int64, timeMs: Int64) -> Int {
        guard charCount > 0 else { return 0 }
        let elapsed = timeMs - startMs
        guard elapsed >= 0 else { return 0 }
        let duration = max(1, durationMs)
        let index = Int((elapsed * Int64(charCount)) / duration)
        return min(charCount, max(0, index) + 1)
    }

    /// 时间线去重用的“可见状态”：只看当前行每个 word 已经点亮的非空白字数。
    /// 只点亮空格/标点空白不会改变画面，因此可以跳过对应的 entry。
    /// 用数组而不是哈希，避免理论上极低概率的哈希碰撞吞掉一个逐字推进。
    static func visibleState(snapshot: ClioWidgetSnapshot, timeMs: Int64) -> [Int] {
        guard let index = snapshot.activeLineIndex(at: timeMs),
              snapshot.lines.indices.contains(index) else {
            return [-1]
        }
        var state = [index]
        let line = snapshot.lines[index]
        if line.words.isEmpty {
            let filled = filledCount(charCount: line.text.count,
                                     startMs: line.timeMs,
                                     durationMs: line.endTimeMs - line.timeMs,
                                     timeMs: timeMs)
            state.append(visibleCount(text: line.text, filled: filled))
        } else {
            state.reserveCapacity(line.words.count + 1)
            for word in line.words {
                let filled = filledCount(charCount: word.text.count,
                                         startMs: word.startMs,
                                         durationMs: word.durationMs,
                                         timeMs: timeMs)
                state.append(visibleCount(text: word.text, filled: filled))
            }
        }
        return state
    }

    private static func visibleCount(text: String, filled: Int) -> Int {
        let chars = Array(text)
        let count = max(0, min(chars.count, filled))
        var visible = 0
        for char in chars[0..<count] where !char.isWhitespace { visible += 1 }
        return visible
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
    let progress: Double
    let elapsedText: String
    let durationText: String
    let palette: ClioWidgetPalette
    let compact: Bool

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
                    Text(elapsedText)
                    Spacer()
                    Text(durationText)
                }
                .font(.system(size: 8.5, weight: .medium, design: .monospaced))
                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.55))
            }
        }
    }
}

private struct ClioWidgetChrome: ViewModifier {
    let palette: ClioWidgetPalette
    let cover: UIImage?
    let blurredCover: UIImage?

    func body(content: Content) -> some View {
        if #available(iOS 17.0, *) {
            content
                .containerBackground(for: .widget) {
                    ClioWidgetThemeBackground(palette: palette, cover: cover, blurredCover: blurredCover)
                }
        } else {
            content
                .padding(12)
                .background(ClioWidgetThemeBackground(palette: palette, cover: cover, blurredCover: blurredCover))
        }
    }
}

// MARK: - Background

struct ClioWidgetThemeBackground: View {
    let palette: ClioWidgetPalette
    let cover: UIImage?
    let blurredCover: UIImage?

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if let blurredCover {
                    // 时间线级别已算好的模糊封面：每个 entry 只做缩放绘制，
                    // 不再重复执行 `.blur(radius:)`。
                    Image(uiImage: blurredCover)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                    coverOverlay
                } else if let coverImage = cover {
                    // 兜底：未预计算模糊图时仍按旧方式渲染。
                    Image(uiImage: coverImage)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                        .blur(radius: 32)
                    coverOverlay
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

    private var coverOverlay: some View {
        LinearGradient(colors: [
            Color.black.opacity(0.30),
            Color.black.opacity(0.56)
        ], startPoint: .top, endPoint: .bottom)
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
