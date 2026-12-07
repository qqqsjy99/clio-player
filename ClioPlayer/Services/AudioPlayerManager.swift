import AVFoundation
import Combine
import Foundation
import MediaPlayer

@MainActor
final class AudioPlayerManager: ObservableObject {
    @Published var isPlaying: Bool = false
    @Published var currentTimeMs: Int64 = 0
    @Published var durationMs: Int64 = 0
    @Published var volume: Float = 1.0
    @Published var activeQuality: StreamQuality = .lossless

    private let player = AVPlayer()
    private var playbackRate: Float = 1.0
    private var timeObserver: Any?
    private var endObserver: Any?
    private var timeControlObserver: NSKeyValueObservation?
    private var desiredPlayState: Bool = false

    var onTrackEnded: (() -> Void)?
    var onNextCommand: (() -> Void)?
    var onPreviousCommand: (() -> Void)?

    init() {
        configureAudioSession()
        configureRemoteCommands()
        observePlayer()
    }

    deinit {
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        timeControlObserver?.invalidate()
    }

    func playURL(_ url: URL, song: Song, quality: StreamQuality, seekMs: Int64 = 0, autoPlay: Bool = true) {
        activeQuality = quality
        let item = AVPlayerItem(url: url)
        player.replaceCurrentItem(with: item)
        player.volume = volume
        if seekMs > 0 {
            let target = CMTime(value: seekMs, timescale: 1000)
            player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
        }
        desiredPlayState = autoPlay
        if autoPlay {
            player.play()
            player.rate = playbackRate
            isPlaying = true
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
        player.volume = volume
    }

    func togglePlayPause() {
        let shouldPlay = !(isPlaying || desiredPlayState)
        desiredPlayState = shouldPlay
        if shouldPlay {
            player.play()
            player.rate = playbackRate
            isPlaying = true
        } else {
            player.pause()
            isPlaying = false
        }
        updatePlaybackRateInNowPlaying()
    }

    func seek(toMs ms: Int64) {
        let clamped = max(0, ms)
        currentTimeMs = clamped
        let target = CMTime(value: clamped, timescale: 1000)
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor in
                self?.updatePlaybackRateInNowPlaying()
            }
        }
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

        if let url = URL(string: song.artworkURL), !song.artworkURL.isEmpty {
            Task.detached {
                if let (data, _) = try? await URLSession.shared.data(from: url),
                   let image = UIImage(data: data) {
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
        try? session.setCategory(.playback, mode: .default)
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
        // 50ms 高频采样，保证逐字卡拉OK歌词和进度条丝滑推进
        let interval = CMTime(seconds: 0.05, preferredTimescale: 1000)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            guard let self else { return }
            Task { @MainActor in
                let ms = Int64(max(0, time.seconds * 1000))
                self.currentTimeMs = ms
                if let dur = self.player.currentItem?.duration.seconds, dur.isFinite, dur > 0 {
                    self.durationMs = Int64(dur * 1000)
                }
            }
        }

        // KVO 同步真实的 AVPlayer 播放/暂停/缓冲状态，防止按钮卡死
        timeControlObserver = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                switch player.timeControlStatus {
                case .playing:
                    self.isPlaying = true
                    self.desiredPlayState = true
                case .paused:
                    self.isPlaying = false
                    self.desiredPlayState = false
                case .waitingToPlayAtSpecifiedRate:
                    self.isPlaying = self.desiredPlayState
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
    }
}
