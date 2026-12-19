import Combine
import Foundation
import SwiftUI
import UIKit
import WidgetKit

/// 把当前歌曲、播放进度与逐字歌词同步到 App Group，供 2x2 / 4x2 / 4x4 桌面小组件读取。
/// 在切歌、歌词到达、播放/暂停、拖动进度、主题/倍速变化与前后台切换时触发时间线重载；
/// 持续播放中每约 120 秒主动续期一次时间线，防止 300 秒窗口用尽后因 WidgetKit 预算推迟 `.after` 而停更。
/// 合并极短时间内的多次时间线重载请求：切歌瞬间歌词、时长、封面、播控可能连续
/// 触发 3~4 次 `reloadAllTimelines()`，WidgetKit 会按预算节流甚至延迟数秒才刷新。
/// 这里在后台串行队列上做 40ms 合并，只让最后一次快照落盘后发出一次重载，
/// 且不经过繁忙的主线程；同时不改变持续播放的 120s 周期续期逻辑。
private final class ClioWidgetReloadCoalescer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "clio.widget.bridge.reload", qos: .userInitiated)
    private var generation: UInt64 = 0

    func schedule(after delay: TimeInterval = 0.04) {
        queue.async {
            self.generation &+= 1
            let target = self.generation
            self.queue.asyncAfter(deadline: .now() + delay) {
                guard self.generation == target else { return }
                WidgetCenter.shared.reloadAllTimelines()
            }
        }
    }
}

@MainActor
final class ClioWidgetBridge {
    static let shared = ClioWidgetBridge()

    private weak var appState: AppState?
    private var cancellables: Set<AnyCancellable> = []
    private var started = false

    /// 锚点静默刷新间隔（秒），仅更新磁盘快照中的播放进度锚点，不触发 WidgetKit 重载。
    private static let anchorWriteInterval: TimeInterval = 20
    /// 持续播放时主动续期小组件时间线的周期（秒）。
    /// 小组件单条时间线覆盖未来 150 秒；WidgetKit 对扩展 `.after` 兜底重载有预算节流，
    /// 由主 App 在持续播放满约 120 秒时提前触发一次强制重载，无缝滚动到下一段窗口。
    private static let periodicReloadInterval: TimeInterval = 120

    private var lastSongId = ""
    private var lastLyricsSignature = 0
    private var lastIsPlaying = false
    private var lastAnchorDate = Date.distantPast
    private var lastAnchorTime: Int64 = 0
    private var lastRate: Double = 1
    private var lastWriteDate = Date.distantPast
    private var lastReloadDate = Date.distantPast
    /// 最近一次写入快照的总时长与归属，用于在播放器真实时长晚到时只补一次重载。
    private var lastSnapshotSongId = ""
    private var lastSnapshotDurationMs: Int64 = 0
    private var coverSongId = ""
    private var coverTaskSongId = ""
    private let reloadCoalescer = ClioWidgetReloadCoalescer()
    private let ioQueue = DispatchQueue(label: "clio.widget.bridge.io", qos: .utility)

    private init() {}

    func start(appState: AppState) {
        guard !started else { return }
        started = true
        self.appState = appState

        // @Published 在 willSet 阶段同步派发：若在 sink 内立刻读取 appState 的属性，
        // 读到的还是旧值（切歌瞬间甚至拿到空的 currentSong / 旧歌词 / 旧时长 / 旧播放态），
        // 会把空快照或错歌快照落盘并触发一次空占位重载。统一切到主队列下一轮执行，
        // 保证读取到的都是赋值完成后的稳定状态。
        appState.$lyrics
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.handleLyricsChanged() }
            .store(in: &cancellables)

        // 同时监听队列与索引：搜索/播放列表替换可能保持 currentIndex 不变，
        // 只订阅 `$currentIndex` 会漏掉歌曲身份变化，桌面停留旧歌直到时长/封面晚到。
        appState.$queue
            .combineLatest(appState.$currentIndex)
            .map { pair -> String in
                let queue = pair.0
                let index = pair.1
                guard queue.indices.contains(index) else { return "" }
                return queue[index].id
            }
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.handleTrackChanged() }
            .store(in: &cancellables)

        appState.audio.$isPlaying
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.handlePlayStateChanged() }
            .store(in: &cancellables)

        // 在线流的总时长往往晚于歌曲元数据到达；等真实时长落定后补一次重载，
        // 避免 4x2/4x4 进度条右侧长时间停在 0:00 或上一首的旧时长。
        appState.audio.$durationMs
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.handleDurationChanged() }
            .store(in: &cancellables)

        // 逐字歌词性能分支把高频进度迁移到了独立的 PlaybackClock，
        // 小组件锚点校准同样只订阅这个 20Hz 时钟。
        appState.audio.clock.$timeMs
            .throttle(for: .seconds(2), scheduler: RunLoop.main, latest: true)
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.handleTick() }
            .store(in: &cancellables)

        appState.$settings
            .map(\.lyricTheme)
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.writeSnapshot(reload: true) }
            .store(in: &cancellables)

        appState.$settings
            .map(\.playbackSpeed)
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.writeSnapshot(reload: true) }
            .store(in: &cancellables)

        appState.$lyricTiming
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.writeSnapshot(reload: true) }
            .store(in: &cancellables)

        // 上滑回桌面前先补一次重载：`didEnterBackground` 往往在桌面首帧之后才触发，
        // 提前在 `willResignActive` 写入并请求刷新，缩短首帧停留在旧快照 / 0:00 的时间。
        NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)
            .sink { [weak self] _ in self?.writeSnapshot(reload: true) }
            .store(in: &cancellables)

        // 退到桌面/进入后台时补一次重载：WidgetKit 对后台扩展的时间线刷新有预算，
        // 若不在这一刻滚一次窗口，用户回到桌面看到的会是上一次播放时留下的旧片段。
        NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)
            .sink { [weak self] _ in self?.writeSnapshot(reload: true) }
            .store(in: &cancellables)

        NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)
            .sink { [weak self] _ in self?.writeSnapshot(reload: true) }
            .store(in: &cancellables)

        // 首次启动时先把已有状态推给桌面，哪怕还没开始播放。
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in
            self?.writeSnapshot(reload: true)
        }
    }

    private func handleTrackChanged() {
        guard let appState else { return }
        let songId = appState.currentSong?.id ?? ""
        guard songId != lastSongId else { return }
        lastSongId = songId
        lastLyricsSignature = lyricsSignature(appState.lyrics)
        if let song = appState.currentSong {
            updateCoverIfNeeded(for: song)
        } else {
            coverSongId = ""
            ioQueue.async { ClioWidgetStore.saveCover(nil) }
        }
        writeSnapshot(reload: true)
    }

    private func handleLyricsChanged() {
        guard let appState else { return }
        let signature = lyricsSignature(appState.lyrics)
        guard signature != lastLyricsSignature else { return }
        lastLyricsSignature = signature
        writeSnapshot(reload: true)
    }

    private func handlePlayStateChanged() {
        writeSnapshot(reload: true)
    }

    private func handleDurationChanged() {
        guard let appState, let song = appState.currentSong else { return }
        let known = max(song.durationMs,
                        appState.audio.durationSongId == song.id ? appState.audio.durationMs : 0)
        guard known > 0 else { return }
        // 只有当前快照里的总时长确实变了（且变化可见）才重载，避免播放器抖动触发刷新风暴。
        if lastSnapshotSongId == song.id && abs(known - lastSnapshotDurationMs) <= 500 { return }
        writeSnapshot(reload: true)
    }

    private func handleTick() {
        guard let appState, let song = appState.currentSong else { return }
        let now = Date()
        let actual = appState.audio.livePlaybackTimeMs()
        let expected: Int64
        if lastIsPlaying {
            let elapsed = now.timeIntervalSince(lastAnchorDate)
            expected = lastAnchorTime + Int64(max(0, elapsed) * 1000.0 * lastRate)
        } else {
            expected = lastAnchorTime
        }

        if abs(actual - expected) > 2_000 {
            writeSnapshot(reload: true)
            return
        }

        // 持续播放达到周期时主动续期时间线，仅在播放态下计数；
        // 切歌、seek、播放/暂停、前后台切换等强刷都会重置 lastReloadDate，避免重复刷新。
        if now < lastReloadDate {
            lastReloadDate = now
        } else if Self.shouldTriggerPeriodicReload(
            isPlaying: appState.audio.isPlaying,
            lastIsPlaying: lastIsPlaying,
            now: now,
            lastReloadDate: lastReloadDate,
            playbackRate: lastRate,
            playheadMs: actual,
            durationMs: max(song.durationMs, appState.audio.durationMs)
        ) {
            writeSnapshot(reload: true)
            return
        }

        if now.timeIntervalSince(lastWriteDate) > Self.anchorWriteInterval {
            // 只刷新锚点，不强制重载时间线；系统下次请求时间线时会拿到更贴近当前位置的歌词窗口。
            writeSnapshot(reload: false)
        }
    }

    /// 判断持续播放状态下是否需要提前续期小组件时间线。
    /// - 仅在播放态下计满周期触发，暂停或临近曲末时不浪费 WidgetKit 刷新预算；
    /// - 倍速 > 1x 时按倍速等比缩短墙钟周期，保证在 150 秒歌曲窗口耗尽前完成续期。
    static func shouldTriggerPeriodicReload(
        isPlaying: Bool,
        lastIsPlaying: Bool,
        now: Date,
        lastReloadDate: Date,
        playbackRate: Double,
        playheadMs: Int64,
        durationMs: Int64
    ) -> Bool {
        guard isPlaying, lastIsPlaying else { return false }
        if durationMs > 0 && playheadMs >= durationMs - 1_500 { return false }
        let elapsed = now.timeIntervalSince(lastReloadDate)
        guard elapsed >= 0 else { return false }
        let effectiveInterval = periodicReloadInterval / max(1.0, playbackRate)
        return elapsed >= effectiveInterval
    }

    private func writeSnapshot(reload: Bool) {
        guard let appState else { return }
        let now = Date()
        guard let song = appState.currentSong else {
            let empty = ClioWidgetSnapshot.empty
            lastIsPlaying = false
            lastWriteDate = now
            lastSnapshotSongId = ""
            lastSnapshotDurationMs = 0
            if reload {
                lastReloadDate = now
            }
            let coalescer = reloadCoalescer
            ioQueue.async {
                ClioWidgetStore.save(empty)
                if reload {
                    coalescer.schedule()
                }
            }
            return
        }

        let playhead = max(0, appState.audio.livePlaybackTimeMs())
        let lyricOffset = appState.lyricTiming.offset(for: song.id)
        let snapshotLines = makeLines(from: appState.lyrics, playheadMs: max(0, playhead + lyricOffset))

        // 切歌瞬间 AVPlayer 仍持有上一首 item，`audio.durationMs` 可能还是上一首总时长；
        // 只有归属当前歌曲的播放器时长才可采信，否则仅用当前歌曲元数据，避免旧时长残留。
        let audioDuration = appState.audio.durationSongId == song.id ? appState.audio.durationMs : 0
        let resolvedDuration = max(song.durationMs, audioDuration)

        var snapshot = ClioWidgetSnapshot()
        snapshot.songId = song.id
        snapshot.title = song.title
        snapshot.artist = song.artist
        snapshot.album = song.album
        snapshot.durationMs = resolvedDuration
        snapshot.anchorDate = now
        snapshot.anchorTimeMs = playhead
        snapshot.isPlaying = appState.audio.isPlaying
        snapshot.playbackRate = appState.settings.playbackSpeed
        snapshot.themeRaw = appState.settings.lyricTheme.rawValue
        snapshot.accentHex = hexString(from: appState.effectiveAccentColor)
        snapshot.hasCover = appState.currentSong?.id == coverSongId
        snapshot.lines = snapshotLines
        snapshot.lyricOffsetMs = lyricOffset == 0 ? nil : lyricOffset
        snapshot.updatedAt = now

        // 后台播放时封面下载可能被系统挂起，这里持续兜底重试，避免 4x2 一直停在占位图。
        if !snapshot.hasCover {
            updateCoverIfNeeded(for: song)
        }

        // 快照 JSON 编码与落盘移至后台串行队列，避免切歌 / 播控 / 锚点写入卡顿主线程。
        let snapshotCopy = snapshot
        lastAnchorDate = now
        lastAnchorTime = playhead
        lastIsPlaying = appState.audio.isPlaying
        lastRate = max(0.5, min(2.0, appState.settings.playbackSpeed))
        lastWriteDate = now
        lastSnapshotSongId = song.id
        lastSnapshotDurationMs = resolvedDuration
        if reload {
            lastReloadDate = now
        }

        // 三种尺寸各为独立 kind，一次 `reloadAllTimelines()` 已覆盖全部 kind。
        // 落盘成功后经 coalescer 合并为单次后台重载，避免切歌瞬间多次请求被
        // WidgetKit 节流；重载不再绕主线程 Task，缩短回桌面后的可见延迟。
        let coalescer = reloadCoalescer
        ioQueue.async {
            ClioWidgetStore.save(snapshotCopy)
            if reload {
                coalescer.schedule()
            }
        }
    }

    /// 只把当前行附近到后面的歌词带给 Widget，最多少量历史行。
    /// 逐字时间戳是绝对毫秒，因此裁剪前文不会影响当前行定位。
    private func makeLines(from lyrics: [LyricLine], playheadMs: Int64) -> [ClioWidgetLyricLine] {
        guard !lyrics.isEmpty else { return [] }
        var start = 0
        if let active = lyrics.lastIndex(where: { $0.timeMs <= playheadMs }) {
            start = max(0, active - 2)
        }
        let end = min(lyrics.count, start + 180)
        return lyrics[start..<end].map { line in
            ClioWidgetLyricLine(
                timeMs: line.timeMs,
                durationMs: line.durationMs,
                text: line.text,
                translation: line.translation,
                words: line.words.map {
                    ClioWidgetLyricWord(startMs: $0.startMs, durationMs: $0.durationMs, text: $0.text)
                }
            )
        }
    }

    private func lyricsSignature(_ lyrics: [LyricLine]) -> Int {
        var hasher = Hasher()
        hasher.combine(lyrics.count)
        if let first = lyrics.first { hasher.combine(first.timeMs); hasher.combine(first.text) }
        if let last = lyrics.last { hasher.combine(last.timeMs); hasher.combine(last.text) }
        hasher.combine(lyrics.reduce(0) { $0 &+ $1.words.count })
        return hasher.finalize()
    }

    private func updateCoverIfNeeded(for song: Song) {
        guard song.id != coverSongId, song.id != coverTaskSongId else { return }
        guard !song.artworkURL.isEmpty else {
            ioQueue.async { ClioWidgetStore.saveCover(nil) }
            return
        }
        let artworkURL = song.artworkURL
        let songId = song.id
        // 命中内存缓存时也在后台线程完成缩放 + JPEG 压缩 + 落盘，彻底避免主线程切歌卡顿。
        if let cached = ClioImageCache.shared.bestCachedImage(for: artworkURL, preferredTier: .card) {
            coverTaskSongId = songId
            ioQueue.async {
                let data = Self.widgetCoverJPEG(from: cached)
                if let data {
                    ClioWidgetStore.saveCover(data)
                }
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    if self.coverTaskSongId == songId { self.coverTaskSongId = "" }
                    guard data != nil else { return }
                    self.coverSongId = songId
                    guard self.lastSongId == songId else { return }
                    self.writeSnapshot(reload: true)
                }
            }
            return
        }
        coverTaskSongId = songId
        Task.detached(priority: .utility) { [weak self] in
            let image = await ClioImageCache.shared.load(artworkURL, tier: .card)
            let data = image.flatMap(Self.widgetCoverJPEG)
            if let data {
                ClioWidgetStore.saveCover(data)
            }
            await MainActor.run {
                guard let self else { return }
                if self.coverTaskSongId == songId { self.coverTaskSongId = "" }
                guard data != nil else { return } // 失败后允许下一次快照写入继续重试。
                self.coverSongId = songId
                guard self.lastSongId == songId else { return }
                self.writeSnapshot(reload: true)
            }
        }
    }

    private nonisolated static func widgetCoverJPEG(from image: UIImage) -> Data? {
        // 按像素而非 point 计算：UIGraphicsImageRenderer 默认使用屏幕 scale(3x)，
        // 360pt 的图会落成 1080px，超出 WidgetKit systemSmall 的归档上限
        // (约 1073×976)，导致 2x2 timeline 归档失败并停留在旧空态。
        let maxPixel: CGFloat = 360
        let pixelW = max(1, image.size.width * image.scale)
        let pixelH = max(1, image.size.height * image.scale)
        let scale = min(1, maxPixel / max(pixelW, pixelH))
        let pixelSize = CGSize(width: max(1, (pixelW * scale).rounded()),
                               height: max(1, (pixelH * scale).rounded()))
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: pixelSize, format: format)
        let resized = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: pixelSize))
        }
        return resized.jpegData(compressionQuality: 0.82)
    }

    private func hexString(from color: Color) -> String {
        let ui = UIColor(color)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard ui.getRed(&r, green: &g, blue: &b, alpha: &a) else { return "4FA8FF" }
        return String(format: "%02X%02X%02X",
                      Int((r * 255).rounded()),
                      Int((g * 255).rounded()),
                      Int((b * 255).rounded()))
    }
}
