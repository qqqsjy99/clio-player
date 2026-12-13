import CoreFoundation
import Foundation

/// 接收桌面小组件播放控制（播放/暂停、上一首、下一首）。
/// `AudioPlaybackIntent` 在 App 进程执行时走 `ClioPlaybackRuntime` 直接调用；
/// 其余情况监听 Darwin 通知，读取 App Group 中暂存的命令。
@MainActor
final class ClioPlaybackCommandListener {
    static let shared = ClioPlaybackCommandListener()

    private weak var appState: AppState?
    private var started = false

    private init() {}

    func start(appState: AppState) {
        self.appState = appState
        ClioPlaybackRuntime.shared.handler = { [weak self] command in
            Task { @MainActor in self?.perform(command) }
        }
        guard !started else { return }
        started = true

        let observer = Unmanaged.passUnretained(self).toOpaque()
        CFNotificationCenterAddObserver(
            CFNotificationCenterGetDarwinNotifyCenter(),
            observer,
            { _, _, _, _, _ in
                DispatchQueue.main.async {
                    guard let command = ClioPlaybackCommands.consumePending() else { return }
                    ClioPlaybackCommandListener.shared.perform(command)
                }
            },
            ClioPlaybackCommands.notificationName as CFString,
            nil,
            .deliverImmediately
        )

        if let pending = ClioPlaybackCommands.consumePending() {
            perform(pending)
        }
    }

    private func perform(_ command: ClioWidgetPlaybackCommand) {
        guard let appState else { return }
        switch command {
        case .togglePlayPause:
            appState.audio.togglePlayPause()
        case .next:
            appState.playNext()
        case .previous:
            appState.playPrevious()
        }
    }
}
