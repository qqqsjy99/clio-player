import CoreImage
import SwiftUI
import UIKit
import WidgetKit

// MARK: - Entry

/// 一个 entry 在生成阶段就把渲染需要的一切算好：色板、字体、预断行与节奏分段的
/// 逐字扫光布局、翻译/下一行文本、实时进度区间与封面图。
/// 播放态下每个 entry 对应一整行歌词，行内逐字推进由系统级原生
/// `ProgressView(timerInterval:countsDown:)` 连续驱动，彻底突破 WidgetKit
/// 静态 TimelineEntry 的亚秒级节流限制，同时把单条时间线 entry 数压低一个数量级。
struct ClioWidgetRenderData {
    let palette: ClioWidgetPalette
    let hasContent: Bool
    let title: String
    let artist: String
    let isPlaying: Bool
    let progress: Double
    let songInterval: ClosedRange<Date>?
    let liveElapsedInterval: ClosedRange<Date>?
    let showsHours: Bool
    let elapsedText: String
    let durationText: String
    let translation: String?
    let followingText: String?
    let karaokeLayout: ClioKaraokeLayout
    let cover: UIImage?
    /// 时间线级别只算一次的高斯模糊封面。所有 entry 共用同一张已模糊的图，
    /// 渲染时不再对每个 entry 执行 `.blur(radius:)`，避免 WidgetRenderer
    /// 在播放窗口内持续做昂贵的离屏模糊。
    let blurredCover: UIImage?

    let titleFont: Font
    let artistFont: Font
    let translationFont: Font
    let followingFont: Font

    static func make(
        snapshot: ClioWidgetSnapshot,
        playheadMs: Int64,
        entryDate: Date,
        now: Date,
        family: WidgetFamily,
        displaySize: CGSize,
        cover: UIImage?,
        blurredCover: UIImage?
    ) -> ClioWidgetRenderData {
        let compact = family == .systemSmall
        let large = family == .systemLarge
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

        let availableWidth = Self.lyricAvailableWidth(family: family, displaySize: displaySize)
        let baseFontSize: CGFloat = compact ? 17.5 : (large ? 21 : 18.5)
        let minScale: CGFloat = compact ? 0.68 : (large ? 0.72 : 0.70)
        let maxLines = compact ? 3 : (large ? 5 : 2)

        let karaokeLayout: ClioKaraokeLayout
        if let activeLine {
            karaokeLayout = ClioKaraokeLayout.build(
                line: activeLine,
                snapshot: snapshot,
                playheadMs: snapshot.lyricTime(atPlayheadMs: playheadMs),
                entryDate: entryDate,
                now: now,
                isPlaying: snapshot.isPlaying,
                availableWidth: availableWidth,
                maxLines: maxLines,
                baseFontSize: baseFontSize,
                minScaleFactor: minScale,
                heavy: palette.heavy,
                typeFace: palette.typeFace
            )
        } else {
            karaokeLayout = ClioKaraokeLayout.fallback(
                fontSize: baseFontSize,
                heavy: palette.heavy,
                typeFace: palette.typeFace
            )
        }

        let translation = activeLine?.translation.flatMap { $0.isEmpty ? nil : $0 }
        let duration = max(0, snapshot.durationMs)
        let progress: Double = duration > 0
            ? max(0, min(1, Double(playheadMs) / Double(duration)))
            : 0

        let songInterval: ClosedRange<Date>?
        let liveElapsedInterval: ClosedRange<Date>?
        if snapshot.isPlaying && duration > 0 {
            let startDate = ClioWidgetTimeline.wallDate(forPlayheadMs: 0, snapshot: snapshot, now: now)
            let endDate = ClioWidgetTimeline.wallDate(forPlayheadMs: duration, snapshot: snapshot, now: now)
            if endDate > startDate {
                songInterval = startDate...endDate
                // 仅在 1x 正常倍速下启用系统原生秒表文本，非 1x 倍速回退静态文本避免时钟漂移。
                if abs(snapshot.playbackRate - 1.0) < 0.01 {
                    liveElapsedInterval = startDate...endDate
                } else {
                    liveElapsedInterval = nil
                }
            } else {
                songInterval = nil
                liveElapsedInterval = nil
            }
        } else {
            songInterval = nil
            liveElapsedInterval = nil
        }

        return ClioWidgetRenderData(
            palette: palette,
            hasContent: !snapshot.isEmpty || !snapshot.lines.isEmpty,
            title: snapshot.title,
            artist: snapshot.artist,
            isPlaying: snapshot.isPlaying,
            progress: progress,
            songInterval: songInterval,
            liveElapsedInterval: liveElapsedInterval,
            showsHours: duration >= 3_600_000,
            elapsedText: timeText(playheadMs),
            durationText: timeText(duration),
            translation: translation,
            followingText: followingText,
            karaokeLayout: karaokeLayout,
            cover: cover,
            blurredCover: blurredCover,
            titleFont: .system(size: compact ? 12.5 : (large ? 16 : 13.5), weight: .semibold),
            artistFont: .system(size: compact ? 9.5 : (large ? 11.5 : 10), weight: .medium),
            translationFont: {
                let base = Font.system(size: compact ? 9 : (large ? 11 : 9.5), weight: .medium, design: design)
                return palette.italicSub ? base.italic() : base
            }(),
            followingFont: .system(size: large ? 11 : 9.5, weight: .medium, design: design)
        )
    }

    static func lyricAvailableWidth(family: WidgetFamily, displaySize: CGSize) -> CGFloat {
        let fallbackWidth: CGFloat = family == .systemSmall ? 158 : 338
        let widgetWidth = displaySize.width > 1 ? displaySize.width : fallbackWidth
        // iOS 17+ containerBackground 默认左右系统边距共约 32pt；额外留出少量安全余量避免意外二次折行。
        let systemHorizontalMargins: CGFloat = 32
        switch family {
        case .systemSmall:
            return max(84, widgetWidth - systemHorizontalMargins - 4)
        case .systemLarge:
            // 4x4 头部封面只有 56pt，歌词区与整块内容同宽。
            return max(140, widgetWidth - systemHorizontalMargins - 4)
        default:
            // 4x2 左侧封面 88pt + HStack 间距 13pt
            return max(120, widgetWidth - systemHorizontalMargins - 88 - 13)
        }
    }

    static func fontDesign(for typeFace: ClioWidgetPalette.TypeFace) -> Font.Design {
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

    /// 把封面压到 `maxDimension` 后做一次高斯模糊。模糊结果在整条时间线里复用，
    /// 每个 entry 只做缩放绘制，不再重复跑 `.blur(radius: 32)`。
    /// 该函数只在 provider 生成时间线时调用，开销与 entry 数量无关；
    /// 分辨率刻意压得很低，避免同一条时间线的归档体积被每 entry 的底图撑大。
    /// systemSmall 的归档预算更紧，传更小的 96px，进一步降低小尺寸时间线体积。
    static func blurredCover(_ image: UIImage, radius: CGFloat = 14, maxDimension: CGFloat = 160) -> UIImage? {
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

        let scale = min(1, maxDimension / longest)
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

    /// 封面按目标尺寸档位降采样，避免把同一张 360px 原图塞进每次时间线归档。
    /// 4x2 封面约 88pt@3x、4x4 缩略图约 56pt@3x，均无需 360px。
    static func cover(from data: Data?, maxPixel limit: CGFloat = ClioWidgetImage.maxPixel) -> UIImage? {
        guard let data, let image = UIImage(data: data) else { return nil }
        let pixelW = max(1, image.size.width * image.scale)
        let pixelH = max(1, image.size.height * image.scale)
        let longest = max(pixelW, pixelH)
        guard longest > limit else { return image }

        let ratio = limit / longest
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
    /// 播放态下，行内逐字扫光交由系统原生 `ProgressView(timerInterval:countsDown:)`
    /// 在 Render Server 侧连续插值，不再为每个字拆静态 entry；因此时间线只需在
    /// 歌词切行时生成 1 条 entry：
    /// - 相邻 entry 间隔自然落在 2~5 秒，彻底避开 WidgetKit / chronod 对亚秒级静态 entry 的节流跳字；
    /// - 单条时间线 entry 数量从 ~720 条压降到 ~40~80 条，归档耗时与内存开销同步大幅降低；
    /// - 300 秒窗口 + 180 条上限可一次性覆盖绝大多数完整歌曲。
    static let maxEntries = 180
    static let horizonMs: Int64 = 300_000
    static let reloadLeadMs: Int64 = 15_000

    /// systemSmall 的时间线归档预算明显小于 4x2/4x4。历史上封面尺寸超限曾导致
    /// 2x2 整条 timeline 归档失败、一直停留在旧快照；PR #8 把窗口扩到 300 秒 /
    /// 180 条后归档体积进一步变大。2x2 使用 PR #7 已验证的 150 秒窗口 + 60 条上限，
    /// 与 App 每 120 秒主动续期配合，既保持逐字扫光连续，又不触发小尺寸归档上限。
    static func windowMs(for family: WidgetFamily) -> Int64 {
        family == .systemSmall ? 150_000 : horizonMs
    }

    static func entryCap(for family: WidgetFamily) -> Int {
        family == .systemSmall ? 60 : maxEntries
    }

    /// 将歌曲时间轴上的毫秒位置精确映射为墙钟 Date（允许返回早于 now 的过去时刻，
    /// 供 `ProgressView(timerInterval:)` 在词段或歌曲中途准确衔接当前百分比）。
    static func wallDate(forPlayheadMs targetMs: Int64, snapshot: ClioWidgetSnapshot, now: Date) -> Date {
        let rate = max(0.01, snapshot.playbackRate)
        let current = snapshot.playheadMs(at: now)
        let delta = Double(targetMs - current) / 1000.0 / rate
        return now.addingTimeInterval(delta)
    }

    static func entries(
        snapshot: ClioWidgetSnapshot,
        now: Date,
        family: WidgetFamily,
        displaySize: CGSize,
        cover: UIImage?,
        blurredCover: UIImage?
    ) -> [ClioWidgetEntry] {
        let songEnd = snapshot.timelineEndMs
        var playhead = max(0, snapshot.playheadMs(at: now))
        if songEnd > 0 { playhead = min(playhead, songEnd) }

        func renderData(_ target: Int64, entryDate: Date) -> ClioWidgetRenderData {
            ClioWidgetRenderData.make(snapshot: snapshot,
                                      playheadMs: target,
                                      entryDate: entryDate,
                                      now: now,
                                      family: family,
                                      displaySize: displaySize,
                                      cover: cover,
                                      blurredCover: blurredCover)
        }

        // 暂停 / 无歌词：只给当前这一刻（静态定格在当前精确进度）。
        guard snapshot.isPlaying, !snapshot.lines.isEmpty else {
            return [ClioWidgetEntry(date: now, playheadMs: playhead, render: renderData(playhead, entryDate: now))]
        }

        // 最多覆盖未来一个窗口（small 150s / 其他 300s）；歌曲剩余不足时排到歌曲结束。
        let window = windowMs(for: family)
        let horizon: Int64 = {
            let end = songEnd > playhead ? songEnd : playhead + window
            return min(end, playhead + window)
        }()

        var candidates: [Int64] = [playhead]
        for line in snapshot.lines {
            let lineStart = snapshot.playheadTime(forLyricMs: line.timeMs)
            if lineStart <= playhead { continue }
            if lineStart > horizon { break }
            candidates.append(lineStart)
        }
        if songEnd > playhead && songEnd <= horizon {
            candidates.append(songEnd)
        }

        // 去重排序，同时过滤掉同一时刻/同一活跃行的冗余切点（保留起点与曲末终态）。
        let ordered = Array(Set(candidates)).sorted()
        var targets: [Int64] = []
        var lastLineIndex: Int?
        for target in ordered {
            let lineIndex = snapshot.activeLineIndex(at: target)
            let isBoundary = target == playhead || (songEnd > playhead && target == songEnd)
            if isBoundary || lineIndex != lastLineIndex {
                targets.append(target)
                lastLineIndex = lineIndex
            }
        }

        let capped = targets.prefix(entryCap(for: family))
        var lastDate = now
        return capped.map { target in
            var date = snapshot.date(forPlayheadMs: target, from: now)
            if date < lastDate { date = lastDate }
            lastDate = date
            return ClioWidgetEntry(
                date: date,
                playheadMs: target,
                render: renderData(target, entryDate: date)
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
            render: .make(snapshot: .demo, playheadMs: 1200, entryDate: now, now: now,
                          family: context.family, displaySize: context.displaySize,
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
        let small = context.family == .systemSmall
        let coverLimit: CGFloat = small ? 160 : (context.family == .systemLarge ? 220 : 320)
        let fullCover = snapshot.hasCover
            ? ClioWidgetImage.cover(from: ClioWidgetStore.loadCoverData(), maxPixel: coverLimit)
            : nil
        let blurredCover = fullCover.flatMap {
            ClioWidgetImage.blurredCover($0, maxDimension: small ? 96 : 160)
        }
        // 2x2 不展示清晰的方形封面，只把模糊封面当背景；不把 360px 原图塞进
        // systemSmall 时间线归档，避免归档体积触顶后系统一直沿用旧时间线。
        let cover = small ? nil : fullCover
        let playhead = max(0, snapshot.playheadMs(at: now))
        completion(ClioWidgetEntry(
            date: now,
            playheadMs: playhead,
            render: .make(snapshot: snapshot, playheadMs: playhead, entryDate: now, now: now,
                          family: context.family, displaySize: context.displaySize,
                          cover: cover, blurredCover: blurredCover)
        ))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ClioWidgetEntry>) -> Void) {
        loadTimeline(context: context, now: Date(), attempt: 0, completion: completion)
    }

    /// 读取只在 getTimeline 里做。扩展进程刚被拉起时 App Group 容器可能尚未挂载，
    /// 首次读取会失败；这里用一组短间隔快速重试（而不是一次 1.2s 长等待），
    /// 让回桌面后的首屏尽快拿到真实快照，减少 0:00 / 暂停 / 占位图停留时间。
    private static let loadRetryDelays: [TimeInterval] = [0.05, 0.1, 0.2, 0.35]

    private func loadTimeline(
        context: Context,
        now: Date,
        attempt: Int,
        completion: @escaping (Timeline<ClioWidgetEntry>) -> Void
    ) {
        if let snapshot = ClioWidgetStore.load(), !snapshot.isEmpty || !snapshot.lines.isEmpty {
            let small = context.family == .systemSmall
            let coverLimit: CGFloat = small ? 160 : (context.family == .systemLarge ? 220 : 320)
            let fullCover = snapshot.hasCover
                ? ClioWidgetImage.cover(from: ClioWidgetStore.loadCoverData(), maxPixel: coverLimit)
                : nil
            // 模糊封面只算这一次，整条时间线共享；每个 entry 只重绘文字层。
            let blurredCover = fullCover.flatMap {
                ClioWidgetImage.blurredCover($0, maxDimension: small ? 96 : 160)
            }
            let cover = small ? nil : fullCover
            completion(Self.timeline(for: snapshot, now: Date(),
                                     family: context.family, displaySize: context.displaySize,
                                     cover: cover, blurredCover: blurredCover))
            return
        }

        if attempt < Self.loadRetryDelays.count {
            DispatchQueue.main.asyncAfter(deadline: .now() + Self.loadRetryDelays[attempt]) {
                self.loadTimeline(context: context, now: now, attempt: attempt + 1, completion: completion)
            }
            return
        }

        let render = ClioWidgetRenderData.make(
            snapshot: .empty,
            playheadMs: 0,
            entryDate: now,
            now: now,
            family: context.family,
            displaySize: context.displaySize,
            cover: nil,
            blurredCover: nil
        )
        completion(Timeline(entries: [
            ClioWidgetEntry(date: now, playheadMs: 0, render: render)
        ], policy: .after(now.addingTimeInterval(1))))
    }

    private static func timeline(
        for snapshot: ClioWidgetSnapshot,
        now: Date,
        family: WidgetFamily,
        displaySize: CGSize,
        cover: UIImage?,
        blurredCover: UIImage?
    ) -> Timeline<ClioWidgetEntry> {
        let entries = ClioWidgetTimeline.entries(snapshot: snapshot, now: now,
                                                 family: family, displaySize: displaySize,
                                                 cover: cover, blurredCover: blurredCover)
        let last = entries.last?.date ?? now
        let finished = snapshot.durationMs > 0 && snapshot.playheadMs(at: now) >= snapshot.durationMs - 500
        let policy: TimelineReloadPolicy
        if snapshot.isPlaying && !finished {
            // 时间线覆盖到歌曲结束就无需重载；否则（超长歌曲窗口用完或行数触顶）
            // 在窗口结束前 15 秒请求一次兜底重载滚动到下一段。
            let window = ClioWidgetTimeline.windowMs(for: family)
            let songEnd = snapshot.timelineEndMs
            let playhead = snapshot.playheadMs(at: now)
            let horizonEnd = min(songEnd > playhead ? songEnd : playhead + window,
                                 playhead + window)
            let lastPlayhead = entries.last?.playheadMs ?? playhead
            let reachedHorizon = lastPlayhead >= horizonEnd - 1_500
            let coversRestOfSong = songEnd > playhead && reachedHorizon && horizonEnd >= songEnd
            // 未来没有切行变化（间奏、尾奏或无歌词）时不必频繁重载，交给 App 状态变化触发即可。
            let hasFutureChanges = lastPlayhead > playhead + 500
            if snapshot.lines.isEmpty {
                // 切歌瞬间常见「歌曲元数据先到、歌词后到」：若回桌面时先采用了这版无歌词时间线，
                // 而歌词落盘后的重载又被 WidgetKit 节流/合并掉，默认 300 秒才会再请求时间线，
                // 桌面会长时间停在占位音符。歌曲开始 10 秒内用短周期兜底重试，歌词到达后立即刷新；
                // 超过 10 秒仍无歌词（纯音乐等）则回到 300 秒，避免持续消耗刷新预算。
                policy = .after(now.addingTimeInterval(playhead < 10_000 ? 1.5 : 300))
            } else if coversRestOfSong || !hasFutureChanges {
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

struct ClioLargeLyricWidget: Widget {
    let kind = "ClioLyricLarge"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: ClioLyricProvider()) { entry in
            ClioLargeWidgetView(entry: entry)
        }
        .configurationDisplayName("逐字歌词 · 4×4")
        .description("大尺寸完整展示封面、歌曲信息、逐字高亮歌词与播放进度。")
        .supportedFamilies([.systemLarge])
    }
}

@main
struct ClioWidgets: WidgetBundle {
    var body: some Widget {
        ClioSmallLyricWidget()
        ClioMediumLyricWidget()
        ClioLargeLyricWidget()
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

                ClioKaraokeView(layout: render.karaokeLayout,
                                palette: palette,
                                compact: true)

                if let translation = render.translation {
                    Text(translation)
                        .font(render.translationFont)
                        .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.55))
                        .lineLimit(1)
                        .contentTransition(.identity)
                        .padding(.top, 3)
                }

                Spacer(minLength: 5)

                ClioWidgetProgressBar(progress: render.progress,
                                      songInterval: render.songInterval,
                                      liveElapsedInterval: render.liveElapsedInterval,
                                      showsHours: render.showsHours,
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

                        ClioKaraokeView(layout: render.karaokeLayout,
                                        palette: palette,
                                        compact: false)

                        if let translation = render.translation {
                            Text(translation)
                                .font(render.translationFont)
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.58))
                                .lineLimit(1)
                                .contentTransition(.identity)
                                .padding(.top, 3)
                        } else if let following = render.followingText {
                            Text(following)
                                .font(render.followingFont)
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.42))
                                .lineLimit(1)
                                .contentTransition(.identity)
                                .padding(.top, 3)
                        }

                        Spacer(minLength: 5)

                        ClioWidgetProgressBar(progress: render.progress,
                                              songInterval: render.songInterval,
                                              liveElapsedInterval: render.liveElapsedInterval,
                                              showsHours: render.showsHours,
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

// MARK: - 4x4

private struct ClioLargeWidgetView: View {
    let entry: ClioWidgetEntry

    private var render: ClioWidgetRenderData { entry.render }
    private var palette: ClioWidgetPalette { entry.render.palette }

    var body: some View {
        Group {
            if !render.hasContent {
                emptyState
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 11) {
                        cover
                        VStack(alignment: .leading, spacing: 2) {
                            Text(render.title)
                                .font(render.titleFont)
                                .foregroundStyle(Color(hex: palette.ink))
                                .lineLimit(1)
                            Text(render.artist)
                                .font(render.artistFont)
                                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.68))
                                .lineLimit(1)
                        }
                        Spacer(minLength: 6)
                        ClioWidgetControls(isPlaying: render.isPlaying,
                                           palette: palette,
                                           compact: false)
                    }

                    Spacer(minLength: 10)

                    ClioKaraokeView(layout: render.karaokeLayout,
                                    palette: palette,
                                    compact: false)

                    if let translation = render.translation {
                        Text(translation)
                            .font(render.translationFont)
                            .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.58))
                            .lineLimit(1)
                            .contentTransition(.identity)
                            .padding(.top, 5)
                    } else if let following = render.followingText {
                        Text(following)
                            .font(render.followingFont)
                            .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.42))
                            .lineLimit(1)
                            .contentTransition(.identity)
                            .padding(.top, 5)
                    }

                    Spacer(minLength: 8)

                    ClioWidgetProgressBar(progress: render.progress,
                                          songInterval: render.songInterval,
                                          liveElapsedInterval: render.liveElapsedInterval,
                                          showsHours: render.showsHours,
                                          elapsedText: render.elapsedText,
                                          durationText: render.durationText,
                                          palette: palette,
                                          compact: false)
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
                        .font(.system(size: 20, weight: .light))
                        .foregroundStyle(Color(hex: palette.ink).opacity(0.72))
                }
            }
        }
        .frame(width: 56, height: 56)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Color.white.opacity(0.16), lineWidth: 0.7)
        )
        .shadow(color: Color(hex: palette.glow).opacity(0.26), radius: 8, x: 0, y: 3)
    }

    private var emptyState: some View {
        VStack(alignment: .leading, spacing: 10) {
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(Color(hex: palette.accent).opacity(0.14))
                .frame(width: 72, height: 72)
                .overlay(
                    Image(systemName: "music.note.list")
                        .font(.system(size: 28, weight: .light))
                        .foregroundStyle(Color(hex: palette.accent))
                )
            Text("Clio Player")
                .font(.system(size: 18, weight: .bold))
                .foregroundStyle(Color(hex: palette.ink))
            Text("播放歌曲后，这里会同步封面、逐字歌词与播放进度。")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(Color(hex: palette.secondaryInk).opacity(0.65))
                .lineLimit(3)
            Spacer(minLength: 0)
        }
    }
}

// MARK: - Karaoke Continuous Sweep Engine

/// 视觉行内的一个连续扫光段：包含纯文本与对应的点亮状态。
/// 在播放态下，由 `ProgressView(timerInterval:countsDown:)` 驱动该段的水平遮罩宽度
/// 随系统时钟连续推进，彻底突破 WidgetKit 静态 TimelineEntry 的刷新频率上限。
struct ClioKaraokeSegment: Identifiable {
    enum SweepState {
        case unlit
        case lit
        case fallbackAccent
        case staticPartial(CGFloat)
        case sweeping(ClosedRange<Date>)
    }

    let id: String
    let text: String
    let state: SweepState
}

struct ClioKaraokeVisualLine: Identifiable {
    let id: String
    let segments: [ClioKaraokeSegment]
}

struct ClioKaraokeLayout {
    let lineKey: String
    let font: Font
    let lines: [ClioKaraokeVisualLine]

    private struct TimedToken {
        let text: String
        let startMs: Int64
        let endMs: Int64
        let isWhitespace: Bool
    }

    private struct MeasuredToken {
        let token: TimedToken
        let width: CGFloat
    }

    /// 单个扫光段内允许的最大线性节奏偏差（毫秒）；超出则自然拆段以贴合拖长音或变速。
    private static let maxLinearErrorMs: Double = 100
    /// 相邻 token 间超过该停顿阈值时断开，避免在休止符期间误滑。
    private static let maxGapMs: Int64 = 120
    /// 每条视觉行最多分段数，兼顾逐字节奏精度与 WidgetKit 归档轻量度。
    private static let maxSegmentsPerLine = 8
    /// 每个扫光段的最小墙钟时长（秒），防止 ClosedRange 零长度或极短区间异常。
    private static let minSweepDurationSec: TimeInterval = 0.08

    static func fallback(
        fontSize: CGFloat,
        heavy: Bool,
        typeFace: ClioWidgetPalette.TypeFace
    ) -> ClioKaraokeLayout {
        let font = Font.system(size: fontSize,
                               weight: heavy ? .heavy : .semibold,
                               design: ClioWidgetRenderData.fontDesign(for: typeFace))
        return ClioKaraokeLayout(
            lineKey: "fallback",
            font: font,
            lines: [
                ClioKaraokeVisualLine(
                    id: "fallback_L0",
                    segments: [ClioKaraokeSegment(id: "fallback_L0_S0", text: "♪", state: .fallbackAccent)]
                )
            ]
        )
    }

    static func build(
        line: ClioWidgetLyricLine,
        snapshot: ClioWidgetSnapshot,
        playheadMs: Int64,
        entryDate: Date,
        now: Date,
        isPlaying: Bool,
        availableWidth: CGFloat,
        maxLines: Int,
        baseFontSize: CGFloat,
        minScaleFactor: CGFloat,
        heavy: Bool,
        typeFace: ClioWidgetPalette.TypeFace
    ) -> ClioKaraokeLayout {
        let tokens = tokenize(line: line)
        guard !tokens.isEmpty else {
            return fallback(fontSize: baseFontSize, heavy: heavy, typeFace: typeFace)
        }

        // 从原字号开始尝试预断行；若超过最大视觉行数则逐级缩小字号，
        // 让同一句歌词所有视觉行保持一致字号且尽量完整呈现。
        let maxWidth = max(60, availableWidth - 4)
        let candidateScales: [CGFloat] = [1.0, 0.92, 0.85, 0.78, 0.72, minScaleFactor]
            .filter { $0 >= minScaleFactor - 0.001 }
        var chosenFontSize = baseFontSize * minScaleFactor
        var chosenFont = uiFont(size: chosenFontSize, heavy: heavy, typeFace: typeFace)
        var wrappedLines: [[MeasuredToken]] = []

        for scale in candidateScales {
            let size = (baseFontSize * scale * 2).rounded() / 2
            let font = uiFont(size: size, heavy: heavy, typeFace: typeFace)
            let wrapped = wrap(tokens: tokens, font: font, maxWidth: maxWidth)
            chosenFontSize = size
            chosenFont = font
            wrappedLines = wrapped
            if wrapped.count <= maxLines {
                break
            }
        }

        if wrappedLines.count > maxLines {
            wrappedLines = truncate(lines: wrappedLines, maxLines: maxLines, font: chosenFont, maxWidth: maxWidth)
        }

        let swiftFont = Font.system(size: chosenFontSize,
                                    weight: heavy ? .heavy : .semibold,
                                    design: ClioWidgetRenderData.fontDesign(for: typeFace))
        // 每句歌词赋予唯一身份，避免切行时 SwiftUI 复用上一行已 100% 满格的
        // ProgressView 状态，导致新行未唱视觉行出现 100% -> 0% 的短暂回缩闪亮。
        let lineKey = "\(snapshot.songId)_\(line.timeMs)_\(line.text.count)"

        let visualLines: [ClioKaraokeVisualLine] = wrappedLines.enumerated().compactMap { lineIdx, lineTokens in
            let lineId = "\(lineKey)_L\(lineIdx)"
            let segments = buildSegments(
                from: lineTokens,
                lineId: lineId,
                font: chosenFont,
                snapshot: snapshot,
                playheadMs: playheadMs,
                entryDate: entryDate,
                now: now,
                isPlaying: isPlaying
            )
            guard !segments.isEmpty else { return nil }
            return ClioKaraokeVisualLine(id: lineId, segments: segments)
        }

        guard !visualLines.isEmpty else {
            return fallback(fontSize: baseFontSize, heavy: heavy, typeFace: typeFace)
        }
        return ClioKaraokeLayout(lineKey: lineKey, font: swiftFont, lines: visualLines)
    }

    // MARK: Tokenization

    private static func tokenize(line: ClioWidgetLyricLine) -> [TimedToken] {
        var raw: [TimedToken] = []
        if line.words.isEmpty {
            let lineDuration = max(200, line.endTimeMs - line.timeMs)
            raw = splitText(line.text, startMs: line.timeMs, durationMs: lineDuration)
        } else {
            for word in line.words {
                guard !word.text.isEmpty else { continue }
                raw.append(contentsOf: splitText(word.text,
                                                 startMs: word.startMs,
                                                 durationMs: max(40, word.durationMs)))
            }
            if raw.isEmpty {
                let lineDuration = max(200, line.endTimeMs - line.timeMs)
                raw = splitText(line.text, startMs: line.timeMs, durationMs: lineDuration)
            }
        }

        // 去掉首尾纯空白 token，避免视觉行起点偏位。
        while raw.first?.isWhitespace == true { raw.removeFirst() }
        while raw.last?.isWhitespace == true { raw.removeLast() }

        // 单调化清洗：保证每个 token 都有正时长，防止脏时间戳导致范围倒置。
        var sanitized: [TimedToken] = []
        sanitized.reserveCapacity(raw.count)
        var lastStart: Int64 = 0
        for item in raw {
            let start = max(lastStart, max(0, item.startMs))
            let end = max(start + 60, item.endMs)
            sanitized.append(TimedToken(text: item.text,
                                        startMs: start,
                                        endMs: end,
                                        isWhitespace: item.isWhitespace))
            lastStart = start
        }
        return sanitized
    }

    /// 把词或整行拆成原子排版单元：连续 ASCII 单词保持完整（不在英文词中间断行），
    /// CJK 字符按单字拆分并按字符长度占比均分时长。
    private static func splitText(_ text: String, startMs: Int64, durationMs: Int64) -> [TimedToken] {
        let chars = Array(text)
        guard !chars.isEmpty else { return [] }
        let totalChars = chars.count
        let safeDuration = max(60, durationMs)

        // 先按字符类别分原子组：空白 / ASCII 词 / 单字
        var groups: [(text: String, charCount: Int, isWhitespace: Bool)] = []
        var i = 0
        while i < totalChars {
            let ch = chars[i]
            if ch.isWhitespace {
                var j = i + 1
                while j < totalChars && chars[j].isWhitespace { j += 1 }
                groups.append((String(chars[i..<j]), j - i, true))
                i = j
            } else if isASCIIWordChar(ch) {
                var j = i + 1
                while j < totalChars && isASCIIWordChar(chars[j]) { j += 1 }
                groups.append((String(chars[i..<j]), j - i, false))
                i = j
            } else {
                groups.append((String(ch), 1, false))
                i += 1
            }
        }

        var tokens: [TimedToken] = []
        tokens.reserveCapacity(groups.count)
        var cursor = 0
        for group in groups {
            let segStart = startMs + (safeDuration * Int64(cursor)) / Int64(totalChars)
            cursor += group.charCount
            let segEnd = startMs + (safeDuration * Int64(cursor)) / Int64(totalChars)
            tokens.append(TimedToken(text: group.text,
                                     startMs: segStart,
                                     endMs: max(segStart + 40, segEnd),
                                     isWhitespace: group.isWhitespace))
        }
        return tokens
    }

    private static func isASCIIWordChar(_ ch: Character) -> Bool {
        guard ch.isASCII else { return false }
        return ch.isLetter || ch.isNumber || ch == "'" || ch == "-"
    }

    // MARK: Wrapping

    private static func uiFont(size: CGFloat, heavy: Bool, typeFace: ClioWidgetPalette.TypeFace) -> UIFont {
        let weight: UIFont.Weight = heavy ? .heavy : .semibold
        let base = UIFont.systemFont(ofSize: size, weight: weight)
        let design: UIFontDescriptor.SystemDesign
        switch typeFace {
        case .standard: design = .default
        case .serif: design = .serif
        case .rounded: design = .rounded
        case .monospaced: design = .monospaced
        }
        if let descriptor = base.fontDescriptor.withDesign(design) {
            return UIFont(descriptor: descriptor, size: size)
        }
        return base
    }

    private static func measureWidth(_ text: String, font: UIFont) -> CGFloat {
        guard !text.isEmpty else { return 0 }
        return ceil((text as NSString).size(withAttributes: [.font: font]).width)
    }

    private static func wrap(tokens: [TimedToken], font: UIFont, maxWidth: CGFloat) -> [[MeasuredToken]] {
        var result: [[MeasuredToken]] = []
        var current: [MeasuredToken] = []
        var currentText = ""

        for token in tokens {
            if current.isEmpty && token.isWhitespace {
                continue
            }
            let candidateText = currentText + token.text
            let candidateWidth = measureWidth(candidateText, font: font)
            if !current.isEmpty && candidateWidth > maxWidth {
                while current.last?.token.isWhitespace == true { current.removeLast() }
                if !current.isEmpty { result.append(current) }
                current = []
                currentText = ""
                if token.isWhitespace { continue }
            }
            let w = measureWidth(token.text, font: font)
            current.append(MeasuredToken(token: token, width: max(1, w)))
            currentText += token.text
        }
        while current.last?.token.isWhitespace == true { current.removeLast() }
        if !current.isEmpty { result.append(current) }
        return result
    }

    private static func truncate(
        lines: [[MeasuredToken]],
        maxLines: Int,
        font: UIFont,
        maxWidth: CGFloat
    ) -> [[MeasuredToken]] {
        guard lines.count > maxLines, maxLines > 0 else { return lines }
        var kept = Array(lines.prefix(maxLines))
        let ellipsisWidth = measureWidth("…", font: font)
        var lastLine = kept[maxLines - 1]
        let tailEndMs = lines.last?.last?.token.endMs ?? lastLine.last?.token.endMs ?? 0
        while lastLine.count > 1 {
            let text = lastLine.map(\.token.text).joined()
            if measureWidth(text, font: font) + ellipsisWidth <= maxWidth {
                break
            }
            lastLine.removeLast()
        }
        let ellipsisStartMs = lastLine.last?.token.endMs ?? 0
        let ellipsisToken = TimedToken(
            text: "…",
            startMs: ellipsisStartMs,
            endMs: max(ellipsisStartMs + 60, tailEndMs),
            isWhitespace: false
        )
        lastLine.append(MeasuredToken(token: ellipsisToken, width: max(1, ellipsisWidth)))
        kept[maxLines - 1] = lastLine
        return kept
    }

    // MARK: Piecewise-Linear Segment Merging

    private static func buildSegments(
        from lineTokens: [MeasuredToken],
        lineId: String,
        font: UIFont,
        snapshot: ClioWidgetSnapshot,
        playheadMs: Int64,
        entryDate: Date,
        now: Date,
        isPlaying: Bool
    ) -> [ClioKaraokeSegment] {
        guard !lineTokens.isEmpty else { return [] }

        // 先用严格误差阈值合并；若单行段数过多（极端长句），逐步放宽阈值控制总段数。
        var groups = mergeGroups(lineTokens, maxErrorMs: maxLinearErrorMs, maxGapMs: maxGapMs)
        if groups.count > maxSegmentsPerLine {
            groups = mergeGroups(lineTokens, maxErrorMs: 220, maxGapMs: 260)
        }
        if groups.count > maxSegmentsPerLine {
            groups = mergeToCap(groups, cap: maxSegmentsPerLine)
        }

        return groups.enumerated().map { idx, group in
            let text = group.map(\.token.text).joined()
            let segStartMs = group.first?.token.startMs ?? playheadMs
            let segEndMs = max(segStartMs + 60, group.last?.token.endMs ?? (segStartMs + 60))

            let state: ClioKaraokeSegment.SweepState
            if !isPlaying {
                // 暂停态：静态精确停在当前百分比，不会继续往前走。
                if playheadMs <= segStartMs {
                    state = .unlit
                } else if playheadMs >= segEndMs {
                    state = .lit
                } else {
                    let frac = CGFloat(playheadMs - segStartMs) / CGFloat(max(1, segEndMs - segStartMs))
                    state = .staticPartial(min(1, max(0, frac)))
                }
            } else {
                // 播放态：已唱完的段直接纯高亮渲染（零 ProgressView 开销）；
                // 正在唱或尚未唱到的段交由系统级 ProgressView(timerInterval:) 连续扫光。
                let startDate = ClioWidgetTimeline.wallDate(forPlayheadMs: snapshot.playheadTime(forLyricMs: segStartMs), snapshot: snapshot, now: now)
                let rawEndDate = ClioWidgetTimeline.wallDate(forPlayheadMs: snapshot.playheadTime(forLyricMs: segEndMs), snapshot: snapshot, now: now)
                let endDate = max(rawEndDate, startDate.addingTimeInterval(minSweepDurationSec))
                if endDate <= entryDate {
                    state = .lit
                } else {
                    state = .sweeping(startDate...endDate)
                }
            }

            return ClioKaraokeSegment(id: "\(lineId)_S\(idx)", text: text, state: state)
        }
    }

    private static func mergeGroups(
        _ tokens: [MeasuredToken],
        maxErrorMs: Double,
        maxGapMs: Int64
    ) -> [[MeasuredToken]] {
        var groups: [[MeasuredToken]] = []
        var current: [MeasuredToken] = []

        for item in tokens {
            if current.isEmpty {
                current = [item]
                continue
            }
            let candidate = current + [item]
            if canMerge(candidate, maxErrorMs: maxErrorMs, maxGapMs: maxGapMs) {
                current = candidate
            } else {
                groups.append(current)
                current = [item]
            }
        }
        if !current.isEmpty {
            groups.append(current)
        }
        return groups
    }

    private static func canMerge(
        _ candidate: [MeasuredToken],
        maxErrorMs: Double,
        maxGapMs: Int64
    ) -> Bool {
        guard candidate.count > 1 else { return true }
        // 检查相邻非空白 token 之间是否有明显停顿 gap。
        for i in 1..<candidate.count {
            let prev = candidate[i - 1].token
            let curr = candidate[i].token
            if !prev.isWhitespace && !curr.isWhitespace {
                if curr.startMs - prev.endMs > maxGapMs {
                    return false
                }
            }
        }

        let totalWidth = candidate.reduce(CGFloat(0)) { $0 + $1.width }
        guard totalWidth > 0 else { return true }
        let segStart = Double(candidate.first!.token.startMs)
        let segEnd = Double(max(candidate.first!.token.startMs + 60, candidate.last!.token.endMs))
        let segSpan = max(1, segEnd - segStart)

        var x: CGFloat = 0
        for item in candidate {
            let xStart = x
            let xEnd = x + item.width
            x = xEnd
            if item.token.isWhitespace { continue }

            let predStart = segStart + segSpan * Double(xStart / totalWidth)
            let predEnd = segStart + segSpan * Double(xEnd / totalWidth)
            if abs(predStart - Double(item.token.startMs)) > maxErrorMs { return false }
            if abs(predEnd - Double(item.token.endMs)) > maxErrorMs { return false }
        }
        return true
    }

    private static func mergeToCap(_ groups: [[MeasuredToken]], cap: Int) -> [[MeasuredToken]] {
        guard groups.count > cap, cap > 0 else { return groups }
        var out = groups
        while out.count > cap {
            // 优先合并总时长最短的相邻两段，尽量保留长音/慢词的独立扫光区间。
            var bestIdx = 0
            var bestSpan = Int64.max
            for i in 0..<(out.count - 1) {
                let start = out[i].first?.token.startMs ?? 0
                let end = out[i + 1].last?.token.endMs ?? start
                let span = end - start
                if span < bestSpan {
                    bestSpan = span
                    bestIdx = i
                }
            }
            out[bestIdx].append(contentsOf: out[bestIdx + 1])
            out.remove(at: bestIdx + 1)
        }
        return out
    }
}

/// 利用系统原生 `ProgressView(timerInterval:countsDown:)` 生成纯 Alpha 水平扫光遮罩。
/// 底层黑板 + dark colorScheme + 白色 tint + 亮度/对比度二值化 + luminanceToAlpha，
/// 将原生线性进度条的半透明灰色 track 彻底清零为 alpha=0，已填充区保持 alpha=1，
/// 且完全保留 WidgetKit Render Server 侧的时间连续插值能力。
private struct ClioTimerSweepMask: View {
    let interval: ClosedRange<Date>

    var body: some View {
        ZStack {
            Color.black
            ProgressView(
                timerInterval: interval,
                countsDown: false,
                label: { EmptyView() },
                currentValueLabel: { EmptyView() }
            )
            .progressViewStyle(.linear)
            .labelsHidden()
            .tint(.white)
            .frame(maxWidth: .infinity)
            // 原生线性 ProgressView 高度仅约 4pt，纵向拉伸覆盖整行歌词高度，
            // 同时由于仅截取胶囊中心极窄纵带，左右扫光边缘近乎垂直（误差 < 0.1pt）。
            .scaleEffect(x: 1, y: 20, anchor: .center)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipped()
        .colorScheme(.dark)
        .compositingGroup()
        .brightness(-0.35)
        .contrast(16)
        .luminanceToAlpha()
    }
}

/// 逐字文本统一 `contentTransition(.identity)`：timeline entry 在切行点切换时，
/// 系统默认会对 Text 内容做淡入淡出，上一行与下一行同处 leading 时会短暂叠字
/// （实测首字与下一行首字重影）。关闭内容过渡后换行是瞬时替换，
/// 不影响 `ProgressView(timerInterval:)` 的连续扫光。
private struct ClioKaraokeSegmentView: View {
    let segment: ClioKaraokeSegment
    let font: Font
    let unlitColor: Color
    let litColor: Color
    let fallbackColor: Color

    private var baseColor: Color {
        switch segment.state {
        case .lit:
            return litColor
        case .fallbackAccent:
            return fallbackColor
        case .unlit, .staticPartial, .sweeping:
            return unlitColor
        }
    }

    private var showsSweepOverlay: Bool {
        switch segment.state {
        case .staticPartial, .sweeping:
            return true
        case .unlit, .lit, .fallbackAccent:
            return false
        }
    }

    var body: some View {
        // 两个 Text 在任何状态下都保持同一个视图身份：只原地更新文本、颜色与遮罩，
        // 不再用 switch 切换不同的 Text 分支。否则切行/逐字状态变化时，SwiftUI 会把
        // 旧分支的 Text 移除、新分支的 Text 插入，WidgetKit 的默认透明度过渡会让
        // 上一行整行文字淡出、下一行淡入，产生叠字/重影。
        ZStack(alignment: .leading) {
            Text(segment.text)
                .font(font)
                .foregroundStyle(baseColor)
                .lineLimit(1)
                .contentTransition(.identity)

            Text(segment.text)
                .font(font)
                .foregroundStyle(litColor)
                .lineLimit(1)
                .contentTransition(.identity)
                .opacity(showsSweepOverlay ? 1 : 0)
                .mask(alignment: .leading) {
                    sweepMask
                }
        }
        .transition(.identity)
    }

    @ViewBuilder
    private var sweepMask: some View {
        switch segment.state {
        case .staticPartial(let fraction):
            GeometryReader { geo in
                HStack(spacing: 0) {
                    Rectangle()
                        .frame(width: geo.size.width * fraction)
                    Spacer(minLength: 0)
                }
            }
        case .sweeping(let interval):
            ClioTimerSweepMask(interval: interval)
                .id(segment.id)
                .transition(.identity)
        case .unlit, .lit, .fallbackAccent:
            Color.clear
        }
    }
}

private struct ClioKaraokeView: View {
    let layout: ClioKaraokeLayout
    let palette: ClioWidgetPalette
    let compact: Bool

    var body: some View {
        let unlit = Color(hex: palette.ink).opacity(0.40)
        let lit = Color(hex: palette.accent)
        let fallback = Color(hex: palette.secondaryAccent)

        VStack(alignment: .leading, spacing: compact ? 2 : 3) {
            // 行 / 段使用稳定的位置身份：切行时原地更新文本（配合
            // `contentTransition(.identity)` 与下方禁用动画），避免旧行视图被移除、
            // 新行视图插入时发生淡入淡出叠字（首字重影）。
            // 扫光遮罩自身的 `.id(segment.id)` 仍带行级唯一键，确保切行后
            // ProgressView 重新创建，不会复用上一行 100% 满格状态。
            ForEach(Array(layout.lines.enumerated()), id: \.offset) { linePair in
                let line = linePair.element
                HStack(spacing: 0) {
                    ForEach(Array(line.segments.enumerated()), id: \.offset) { segmentPair in
                        ClioKaraokeSegmentView(
                            segment: segmentPair.element,
                            font: layout.font,
                            unlitColor: unlit,
                            litColor: lit,
                            fallbackColor: fallback
                        )
                    }
                }
                .lineLimit(1)
                .minimumScaleFactor(0.82)
                .transition(.identity)
            }
        }
        .shadow(color: Color(hex: palette.glow).opacity(compact ? 0.28 : 0.30),
                radius: compact ? 6 : 7)
        .frame(maxWidth: .infinity, alignment: .leading)
        .transaction { transaction in
            transaction.animation = nil
            transaction.disablesAnimations = true
        }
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
    let songInterval: ClosedRange<Date>?
    let liveElapsedInterval: ClosedRange<Date>?
    let showsHours: Bool
    let elapsedText: String
    let durationText: String
    let palette: ClioWidgetPalette
    let compact: Bool

    var body: some View {
        VStack(spacing: compact ? 3 : 4) {
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Color(hex: palette.ink).opacity(0.16))

                if let songInterval {
                    Capsule()
                        .fill(LinearGradient(colors: [
                            Color(hex: palette.accent),
                            Color(hex: palette.secondaryAccent)
                        ], startPoint: .leading, endPoint: .trailing))
                        .mask(alignment: .leading) {
                            ClioTimerSweepMask(interval: songInterval)
                        }
                } else {
                    GeometryReader { geo in
                        Capsule()
                            .fill(LinearGradient(colors: [
                                Color(hex: palette.accent),
                                Color(hex: palette.secondaryAccent)
                            ], startPoint: .leading, endPoint: .trailing))
                            .frame(width: max(2, geo.size.width * progress))
                    }
                }
            }
            .frame(height: compact ? 2.5 : 3)
            if !compact {
                HStack {
                    if let liveElapsedInterval {
                        Text(timerInterval: liveElapsedInterval,
                             pauseTime: nil,
                             countsDown: false,
                             showsHours: showsHours)
                            .monospacedDigit()
                            .lineLimit(1)
                            .multilineTextAlignment(.leading)
                    } else {
                        Text(elapsedText)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    Text(durationText)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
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
        Group {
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
        // 小组件时间线 entry 切换必须是瞬时替换：禁用隐式动画，避免旧行/旧歌曲
        // 与新内容交叉淡入产生重影；扫光由 ProgressView(timerInterval:) 在
        // Render Server 侧连续插值，不依赖 SwiftUI 动画事务。
        .transaction { transaction in
            transaction.animation = nil
            transaction.disablesAnimations = true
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
