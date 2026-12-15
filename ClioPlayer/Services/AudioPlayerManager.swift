import AVFoundation
import Combine
import Foundation
import MediaPlayer

struct AudioTrackDetails {
    let formatName: String
    let sampleRateHz: Int
    let channels: Int
    let bitrateKbps: Int
    let fileSizeText: String
}

/// 独立的 10Hz 播放位置时钟。
/// 逐字歌词与进度条只订阅此对象，避免 `currentTimeMs` 周期变化时
/// 让整棵 PlayerContentStage 重型视图树（封面轮播、背景、工具栏…）跟着重建；
/// 逐字歌词扫光则由 60fps TimelineView 直接采样 `livePlaybackTimeMs()`。
@MainActor
final class PlaybackClock: ObservableObject {
    @Published var timeMs: Int64 = 0
}

@MainActor
final class AudioPlayerManager: ObservableObject {
    @Published var isPlaying: Bool = false
    /// 高频位置不再走 @Published：改由 `clock` 单独广播，避免整页刷新。
    private(set) var currentTimeMs: Int64 = 0
    @Published var durationMs: Int64 = 0
    /// 当前 `durationMs` 归属于哪一首歌。切歌瞬间播放器仍持有上一首 item 的时长，
    /// 小组件快照据此判断 `durationMs` 是否可采信，避免把上一首总时长带到新歌进度条。
    private(set) var durationSongId: String = ""
    @Published var volume: Float = 1.0
    @Published var activeQuality: StreamQuality = .lossless
    @Published var currentTrackDetails: AudioTrackDetails?

    /// 供进度条 / 逐字歌词高频订阅的独立位置时钟。
    let clock = PlaybackClock()

    private let player = AVPlayer()
    private var playbackRate: Float = 1.0
    private var timeObserver: Any?
    private var endObserver: Any?
    private var failedObserver: Any?
    private var timeControlObserver: NSKeyValueObservation?
    private var itemStatusObserver: NSKeyValueObservation?
    private var desiredPlayState: Bool = false
    private var fadeTask: Task<Void, Never>?
    private var stallWatchdogTask: Task<Void, Never>?
    private var activeURL: URL?
    /// 当前 AVPlayerItem 对应的歌曲 id，用于给播放器观测到的真实时长标注归属。
    private var activeSongId: String = ""

    // 音频设置同步参数
    var fadeEnabled: Bool = true
    var fadeMs: Double = 260
    var auraMixAutoCrossfade: Bool = false
    var mixWithOthers: Bool = false
    var clippingProtection: Bool = true
    var eqPreset: EqPreset = .off
    var soundStyle: String = "均衡"
    var customEqBands: [Double] = Array(repeating: 0, count: 10)

    var onTrackEnded: (() -> Void)?
    var onNextCommand: (() -> Void)?
    var onPreviousCommand: (() -> Void)?
    var onPlaybackFailed: ((URL, String) -> Void)?

    init() {
        configureAudioSession()
        configureRemoteCommands()
        observePlayer()
    }

    deinit {
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        if let failedObserver { NotificationCenter.default.removeObserver(failedObserver) }
        timeControlObserver?.invalidate()
        itemStatusObserver?.invalidate()
    }

    func applyAudioSettings(_ settings: AuraSettings) {
        fadeEnabled = settings.fadeEnabled
        fadeMs = settings.fadeMs
        auraMixAutoCrossfade = settings.auraMixAutoCrossfade
        clippingProtection = settings.clippingProtection
        eqPreset = settings.eqPreset
        soundStyle = settings.soundOverallStyle
        customEqBands = settings.customEqBands

        if mixWithOthers != settings.audioMixAlwaysPlay {
            mixWithOthers = settings.audioMixAlwaysPlay
            configureAudioSession()
        }
        applyEffectiveVolume()
    }

    /// 切歌时立刻停止旧声音并重置进度，避免解析新直链期间还响着上一首歌。
    /// 时长与归属必须先于 `isPlaying = false` 写入：该 @Published 会同步触发
    /// 小组件快照写入，若晚一步会读到上一首的 `durationMs` 并留下错误总时长。
    func prepareForNewTrack(durationMs: Int64, songId: String) {
        fadeTask?.cancel()
        stallWatchdogTask?.cancel()
        itemStatusObserver?.invalidate()
        itemStatusObserver = nil
        activeURL = nil
        activeSongId = songId
        durationSongId = songId
        self.durationMs = max(0, durationMs)
        player.pause()
        isPlaying = false
        currentTimeMs = 0
        clock.timeMs = 0
    }

    func playURL(_ url: URL, song: Song, quality: StreamQuality, seekMs: Int64 = 0, autoPlay: Bool = true) {
        stallWatchdogTask?.cancel()
        itemStatusObserver?.invalidate()
        itemStatusObserver = nil
        activeURL = url
        activeQuality = quality
        activeSongId = song.id
        if durationSongId != song.id {
            // 极端情况下（如直接 playURL 未经过 prepare）先丢弃上一首时长归属，改等新 item 真实时长。
            durationSongId = song.id
            durationMs = max(0, song.durationMs)
        }
        currentTrackDetails = nil

        // 仅对本地文件启用 PreferPreciseDurationAndTimingKey；在线流媒体绝不开启，
        // 否则 AVFoundation 会强制预扫整首 MP3/FLAC 导致起播极慢甚至彻底卡住不播放！
        let assetOptions: [String: Any]? = url.isFileURL
            ? [AVURLAssetPreferPreciseDurationAndTimingKey: true]
            : ["AVURLAssetHTTPHeaderFieldsKey": [
                "User-Agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15"
            ]]
        let asset = AVURLAsset(url: url, options: assetOptions)
        let item = AVPlayerItem(asset: asset)
        // 快速起播缓冲策略：仅需 1.2 秒前向缓冲即立刻出声，大幅缩短在线起播等待
        item.preferredForwardBufferDuration = 1.2
        player.automaticallyWaitsToMinimizeStalling = true

        // 监听当前播放项加载失败，防止死链/格式错误导致静默卡死
        itemStatusObserver = item.observe(\.status, options: [.new]) { [weak self] observedItem, _ in
            Task { @MainActor [weak self] in
                guard let self, self.activeURL == url else { return }
                switch observedItem.status {
                case .readyToPlay:
                    self.stallWatchdogTask?.cancel()
                    Task {
                        let details = await Self.inspectAudioAsset(asset, url: url)
                        await MainActor.run {
                            if self.activeURL == url {
                                self.currentTrackDetails = details
                            }
                        }
                    }
                case .failed:
                    self.stallWatchdogTask?.cancel()
                    let msg = observedItem.error?.localizedDescription ?? "音频流加载失败"
                    self.onPlaybackFailed?(url, msg)
                default:
                    break
                }
            }
        }

        player.replaceCurrentItem(with: item)

        if seekMs > 0 {
            let target = CMTime(value: seekMs, timescale: 1000)
            player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
        }

        desiredPlayState = autoPlay
        if autoPlay {
            if fadeEnabled {
                player.volume = 0.02
                player.play()
                player.rate = playbackRate
                isPlaying = true
                runFade(to: effectiveTargetVolume(), durationMs: effectiveFadeDurationMs(isAuto: auraMixAutoCrossfade))
            } else {
                applyEffectiveVolume()
                player.play()
                player.rate = playbackRate
                isPlaying = true
            }
            // 7 秒起播看门狗：若在线流长时间卡在 0ms 且未进入播放态，主动触发自动降级/换源重试
            if !url.isFileURL {
                let startSeek = seekMs
                stallWatchdogTask = Task { [weak self] in
                    try? await Task.sleep(nanoseconds: 7_000_000_000)
                    guard !Task.isCancelled else { return }
                    await MainActor.run {
                        guard let self, self.activeURL == url, self.desiredPlayState else { return }
                        let progressed = self.livePlaybackTimeMs() > startSeek + 300
                        if !progressed && self.player.timeControlStatus != .playing {
                            self.onPlaybackFailed?(url, "音频流缓冲超时，正在切换备用音源")
                        }
                    }
                }
            }
        } else {
            player.pause()
            isPlaying = false
        }
        updateNowPlayingInfo(song: song)
    }

    func setPlaybackRate(_ rate: Float) {
        playbackRate = max(0.5, min(2.0, rate))
        if isPlaying {
            player.rate = playbackRate
        }
        updatePlaybackRateInNowPlaying()
    }

    func setVolume(_ newVolume: Float) {
        volume = max(0.0, min(1.0, newVolume))
        applyEffectiveVolume()
    }

    /// 供 60/120fps 逐字歌词 TimelineView 实时采样，零 50ms 定时器延迟
    func livePlaybackTimeMs() -> Int64 {
        let sec = player.currentTime().seconds
        if sec.isFinite && sec >= 0 {
            return Int64(sec * 1000.0)
        }
        return currentTimeMs
    }

    func togglePlayPause() {
        let shouldPlay = !(isPlaying || desiredPlayState)
        desiredPlayState = shouldPlay
        if shouldPlay {
            if fadeEnabled {
                player.volume = 0.02
                player.play()
                player.rate = playbackRate
                isPlaying = true
                runFade(to: effectiveTargetVolume(), durationMs: min(fadeMs, 420))
            } else {
                applyEffectiveVolume()
                player.play()
                player.rate = playbackRate
                isPlaying = true
            }
        } else {
            if fadeEnabled && fadeMs >= 100 {
                isPlaying = false
                runFade(to: 0.0, durationMs: min(fadeMs, 320)) { [weak self] in
                    self?.player.pause()
                    self?.applyEffectiveVolume()
                }
            } else {
                player.pause()
                isPlaying = false
            }
        }
        updatePlaybackRateInNowPlaying()
    }

    func seek(toMs ms: Int64) {
        let clamped = max(0, ms)
        currentTimeMs = clamped
        clock.timeMs = clamped
        let target = CMTime(value: clamped, timescale: 1000)
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor in
                self?.updatePlaybackRateInNowPlaying()
            }
        }
    }

    private func effectiveTargetVolume() -> Float {
        let maxBoost = Self.eqBands(for: eqPreset, custom: customEqBands).max() ?? 0
        let styleHeadroom: Float = (soundStyle == "经典") ? 0.96 : 1.0
        let clipFactor: Float = (clippingProtection && maxBoost > 2.0) ? max(0.75, 1.0 - Float(maxBoost) * 0.025) : 1.0
        return max(0.0, min(1.0, volume * styleHeadroom * clipFactor))
    }

    private func applyEffectiveVolume() {
        fadeTask?.cancel()
        player.volume = effectiveTargetVolume()
    }

    private func effectiveFadeDurationMs(isAuto: Bool) -> Double {
        if isAuto {
            return max(400, min(1800, fadeMs * 1.4))
        }
        return max(100, min(3000, fadeMs))
    }

    private func runFade(to target: Float, durationMs: Double, completion: (() -> Void)? = nil) {
        fadeTask?.cancel()
        let startVol = player.volume
        let steps = max(6, Int(durationMs / 25.0))
        let stepNs = UInt64(max(12_000_000, (durationMs / Double(steps)) * 1_000_000))
        fadeTask = Task { [weak self] in
            for i in 1...steps {
                if Task.isCancelled { return }
                let t = Float(i) / Float(steps)
                let eased = t * t * (3 - 2 * t)
                self?.player.volume = startVol + (target - startVol) * eased
                try? await Task.sleep(nanoseconds: stepNs)
            }
            if !Task.isCancelled {
                self?.player.volume = target
                completion?()
            }
        }
    }

    static func eqBands(for preset: EqPreset, custom: [Double]) -> [Double] {
        switch preset {
        case .off: return [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
        case .pure: return [0, 0.5, 0.5, 0, 0, 0.5, 1, 1, 0.5, 0]
        case .warm: return [2, 3, 2.5, 1, 0, -0.5, -1, -1, 0, 0.5]
        case .clear: return [-1, -0.5, 0, 1, 2, 2.5, 3, 3.5, 2.5, 2]
        case .deepBass: return [6, 5, 3.5, 1.5, 0, 0, 0.5, 1, 1.5, 1]
        case .wideStage: return [1.5, 1, 0, -1, -1, 0.5, 2, 3, 3.5, 2.5]
        case .jpop: return [2, 2.5, 1, 0, 1.5, 2.5, 3, 2, 2.5, 3]
        case .vocaloid: return [1, 1.5, 0, -1, 1, 3, 4, 3.5, 2.5, 2]
        case .anime: return [2.5, 2, 1, 0.5, 1.5, 2.5, 3, 2.5, 2, 2.5]
        case .edm: return [5, 4.5, 2.5, 0, -1, 0.5, 2, 3.5, 4.5, 4]
        case .rock: return [4, 3, 1.5, -0.5, -1, 1, 2.5, 3.5, 4, 3.5]
        case .acoustic: return [1, 1.5, 1, 0.5, 1, 1.5, 2, 2, 1.5, 1]
        case .classical: return [2, 1.5, 0, 0, 0, 0, 1, 2, 2.5, 3]
        case .jazz: return [2.5, 2, 1, 1.5, 2, 1, 1, 1.5, 2, 2.5]
        case .piano: return [1, 1.5, 2, 2.5, 1.5, 1, 1.5, 2, 2, 1.5]
        case .live: return [3, 2, 0.5, 0, 1, 2, 3, 3.5, 3, 2]
        case .drum: return [5.5, 4, 1.5, -0.5, 0, 1, 2.5, 3.5, 2, 1]
        case .bass: return [6.5, 5.5, 4, 2, 0, -1, -1, 0, 0.5, 0.5]
        case .guitar: return [0, 1, 2, 2.5, 2, 2.5, 3, 2.5, 1.5, 1]
        case .electricGuitar: return [2, 1.5, 1, 2, 3.5, 4, 3, 2, 1, 0.5]
        case .smart: return custom.count == 10 ? custom : [1.5, 1.5, 0.5, 0, 0.5, 1, 1.5, 2, 1.5, 1]
        }
    }

    private static func inspectAudioAsset(_ asset: AVURLAsset, url: URL) async -> AudioTrackDetails {
        var format = url.pathExtension.uppercased()
        if format.isEmpty { format = "STREAM" }
        var sampleRate = 44100
        var channels = 2
        var bitrate = 320

        if let tracks = try? await asset.load(.tracks),
           let audioTrack = tracks.first(where: { $0.mediaType == .audio }) {
            if let rate = try? await audioTrack.load(.estimatedDataRate), rate > 0 {
                bitrate = Int(rate / 1000)
            }
            if let descs = try? await audioTrack.load(.formatDescriptions),
               let first = descs.first,
               let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(first)?.pointee {
                sampleRate = Int(asbd.mSampleRate)
                channels = Int(asbd.mChannelsPerFrame)
                let subType = CMFormatDescriptionGetMediaSubType(first)
                switch subType {
                case kAudioFormatFLAC: format = "FLAC"
                case kAudioFormatAppleLossless: format = "ALAC"
                case kAudioFormatMPEGLayer3: format = "MP3"
                case kAudioFormatMPEG4AAC: format = "AAC"
                case kAudioFormatLinearPCM: format = "PCM/WAV"
                default: break
                }
            }
        }

        var sizeText = "在线流媒体"
        if url.isFileURL,
           let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
           let bytes = attrs[.size] as? Int64 {
            sizeText = String(format: "%.1f MB", Double(bytes) / (1024.0 * 1024.0))
        }

        return AudioTrackDetails(
            formatName: format,
            sampleRateHz: sampleRate,
            channels: channels,
            bitrateKbps: bitrate,
            fileSizeText: sizeText
        )
    }

    func updateNowPlayingInfo(song: Song) {
        let info: [String: Any] = [
            MPMediaItemPropertyTitle: song.title,
            MPMediaItemPropertyArtist: song.artist,
            MPMediaItemPropertyAlbumTitle: song.album,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(currentTimeMs) / 1000.0,
            MPMediaItemPropertyPlaybackDuration: Double(max(durationMs, song.durationMs)) / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? Double(playbackRate) : 0.0
        ]
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info

        if !song.artworkURL.isEmpty {
            let artURL = song.artworkURL
            Task.detached(priority: .utility) {
                if let image = await ClioImageCache.shared.load(artURL, tier: .card) {
                    let artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                    await MainActor.run {
                        var current = MPNowPlayingInfoCenter.default().nowPlayingInfo ?? info
                        current[MPMediaItemPropertyArtwork] = artwork
                        MPNowPlayingInfoCenter.default().nowPlayingInfo = current
                    }
                }
            }
        }
    }

    private func updatePlaybackRateInNowPlaying() {
        guard var info = MPNowPlayingInfoCenter.default().nowPlayingInfo else { return }
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = Double(currentTimeMs) / 1000.0
        info[MPNowPlayingInfoPropertyPlaybackRate] = isPlaying ? Double(playbackRate) : 0.0
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func configureAudioSession() {
        #if !targetEnvironment(macCatalyst)
        let session = AVAudioSession.sharedInstance()
        let options: AVAudioSession.CategoryOptions = mixWithOthers ? [.mixWithOthers] : []
        try? session.setCategory(.playback, mode: .default, options: options)
        try? session.setActive(true)
        #endif
    }

    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in
                if self?.isPlaying == false { self?.togglePlayPause() }
            }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in
                if self?.isPlaying == true { self?.togglePlayPause() }
            }
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onNextCommand?() }
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onPreviousCommand?() }
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor in
                self?.seek(toMs: Int64(posEvent.positionTime * 1000))
            }
            return .success
        }
    }

    private func observePlayer() {
        // 10Hz 周期采样：足够驱动进度条与歌词切行；逐字歌词 60fps 由 TimelineView 直接采样 AVPlayer。
        // 仅在毫秒位置实际变化时广播，暂停状态下 0 广播、0 重绘。
        let interval = CMTime(seconds: 0.10, preferredTimescale: 1000)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            MainActor.assumeIsolated {
                guard let self else { return }
                // 切歌解析直链期间 prepareForNewTrack 已清空 activeURL，但播放器里仍是上一首 item；
                // 忽略空窗期内旧 item 的位置/时长回调，避免把上一首总时长/进度归属到新歌。
                let hasActiveItem = self.activeURL != nil
                let ms = Int64(max(0, time.seconds * 1000))
                if hasActiveItem && ms != self.currentTimeMs {
                    self.currentTimeMs = ms
                    // 高频位置走独立 clock，避免触发 AudioPlayerManager 全量 objectWillChange
                    self.clock.timeMs = ms
                }
                if hasActiveItem,
                   let dur = self.player.currentItem?.duration.seconds, dur.isFinite, dur > 0 {
                    let durMs = Int64(dur * 1000)
                    // 仅在时长真正变化时写入 @Published，避免无谓刷新整页。
                    // 播放器真实时长可能晚于元数据到达，归属标记保证它不会被算到别的歌上。
                    if durMs != self.durationMs {
                        if !self.activeSongId.isEmpty {
                            self.durationSongId = self.activeSongId
                        }
                        self.durationMs = durMs
                    }
                }
            }
        }

        timeControlObserver = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                switch player.timeControlStatus {
                case .playing:
                    if !self.isPlaying { self.isPlaying = true }
                    self.desiredPlayState = true
                case .paused:
                    if self.isPlaying { self.isPlaying = false }
                    self.desiredPlayState = false
                case .waitingToPlayAtSpecifiedRate:
                    if self.isPlaying != self.desiredPlayState {
                        self.isPlaying = self.desiredPlayState
                    }
                @unknown default:
                    break
                }
            }
        }

        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.onTrackEnded?()
            }
        }

        failedObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemFailedToPlayToEndTime,
            object: nil,
            queue: .main
        ) { [weak self] notif in
            Task { @MainActor in
                guard let self, let url = self.activeURL else { return }
                let err = (notif.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error)?.localizedDescription ?? "流媒体播放中断"
                self.onPlaybackFailed?(url, err)
            }
        }
    }
}
