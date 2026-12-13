import CoreFoundation
import Foundation

#if canImport(AppIntents)
import AppIntents

/// 桌面小组件上的播放控制命令。
enum ClioWidgetPlaybackCommand: String, Codable {
    case togglePlayPause
    case next
    case previous
}

/// App 进程内的命令处理器。`AudioPlaybackIntent` 由系统在 App 进程执行时，
/// 这里能直接把命令交给正在运行的播放器；若在扩展进程执行则走 Darwin 通知兜底。
final class ClioPlaybackRuntime {
    static let shared = ClioPlaybackRuntime()

    var handler: ((ClioWidgetPlaybackCommand) -> Void)?

    @discardableResult
    func handle(_ command: ClioWidgetPlaybackCommand) -> Bool {
        guard let handler else { return false }
        handler(command)
        return true
    }
}

enum ClioPlaybackCommands {
    static let notificationName = "btm.m.auraplayer.ios.playback.command"
    static let pendingKey = "clio.playback.pendingCommand"
    static let pendingAtKey = "clio.playback.pendingCommand.at"

    static func post(_ command: ClioWidgetPlaybackCommand) {
        // App 正在运行时直接执行，避免同时再发一遍通知导致双触发。
        if ClioPlaybackRuntime.shared.handle(command) { return }

        let defaults = ClioWidgetShared.defaults()
        defaults?.set(command.rawValue, forKey: pendingKey)
        defaults?.set(Date().timeIntervalSince1970, forKey: pendingAtKey)
        CFNotificationCenterPostNotification(
            CFNotificationCenterGetDarwinNotifyCenter(),
            CFNotificationName(notificationName as CFString),
            nil, nil, true
        )
    }

    static func consumePending() -> ClioWidgetPlaybackCommand? {
        guard let defaults = ClioWidgetShared.defaults(),
              let raw = defaults.string(forKey: pendingKey),
              let command = ClioWidgetPlaybackCommand(rawValue: raw) else { return nil }
        defaults.removeObject(forKey: pendingKey)
        return command
    }
}

@available(iOS 17.0, *)
struct ClioTogglePlaybackIntent: AudioPlaybackIntent {
    static var title: LocalizedStringResource = "播放 / 暂停"
    static var openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult {
        ClioPlaybackCommands.post(.togglePlayPause)
        return .result()
    }
}

@available(iOS 17.0, *)
struct ClioNextTrackIntent: AudioPlaybackIntent {
    static var title: LocalizedStringResource = "下一首"
    static var openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult {
        ClioPlaybackCommands.post(.next)
        return .result()
    }
}

@available(iOS 17.0, *)
struct ClioPreviousTrackIntent: AudioPlaybackIntent {
    static var title: LocalizedStringResource = "上一首"
    static var openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult {
        ClioPlaybackCommands.post(.previous)
        return .result()
    }
}
#endif
