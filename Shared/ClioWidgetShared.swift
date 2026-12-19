import Foundation

/// App 与 Widget 扩展共享的逐字歌词快照。
/// 两端各自编译同一份源码，因此不需要跨模块 import。
enum ClioWidgetShared {
    static let appGroupID = "group.btm.m.auraplayer.ios"
    static let snapshotFileName = "clio_widget_lyrics.json"
    static let coverFileName = "clio_widget_cover.jpg"
    static let schemaVersion = 1

    static func defaults() -> UserDefaults? {
        UserDefaults(suiteName: appGroupID)
    }

    static func containerURL() -> URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroupID)
    }

    static func snapshotFileURL() -> URL? {
        containerURL()?.appendingPathComponent(snapshotFileName)
    }

    static func coverFileURL() -> URL? {
        containerURL()?.appendingPathComponent(coverFileName)
    }
}

struct ClioWidgetSnapshot: Codable, Equatable {
    var schemaVersion: Int = ClioWidgetShared.schemaVersion
    var songId: String = ""
    var title: String = ""
    var artist: String = ""
    var album: String = ""
    var durationMs: Int64 = 0
    /// 写快照时的绝对时间与播放进度，Widget 用它们推算任意时间点的歌词位置。
    var anchorDate: Date = Date()
    var anchorTimeMs: Int64 = 0
    var isPlaying: Bool = false
    var playbackRate: Double = 1
    var themeRaw: String = "模糊"
    var accentHex: String = "4FA8FF"
    var hasCover: Bool = false
    var lines: [ClioWidgetLyricLine] = []
    var lyricOffsetMs: Int64?
    var updatedAt: Date = Date()

    static let empty = ClioWidgetSnapshot()

    var isEmpty: Bool {
        songId.isEmpty && title.isEmpty
    }

    func playheadMs(at date: Date) -> Int64 {
        guard isPlaying, playbackRate > 0.01 else { return anchorTimeMs }
        let elapsed = max(0, date.timeIntervalSince(anchorDate))
        return anchorTimeMs + Int64(elapsed * 1000.0 * playbackRate)
    }

    func lyricTime(atPlayheadMs timeMs: Int64) -> Int64 {
        max(0, timeMs + (lyricOffsetMs ?? 0))
    }

    func playheadTime(forLyricMs timeMs: Int64) -> Int64 {
        timeMs - (lyricOffsetMs ?? 0)
    }

    var timelineEndMs: Int64 {
        max(durationMs, playheadTime(forLyricMs: lines.last?.endTimeMs ?? 0))
    }

    func activeLineIndex(at playheadMs: Int64) -> Int? {
        guard !lines.isEmpty else { return nil }
        let timeMs = lyricTime(atPlayheadMs: playheadMs)
        if timeMs < lines[0].timeMs { return 0 }
        var low = 0
        var high = lines.count - 1
        var result = 0
        while low <= high {
            let mid = (low + high) / 2
            if lines[mid].timeMs <= timeMs {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    func date(forPlayheadMs targetMs: Int64, from now: Date) -> Date {
        guard isPlaying, playbackRate > 0.01 else { return now }
        let current = playheadMs(at: now)
        let delta = Double(targetMs - current) / 1000.0 / playbackRate
        return now.addingTimeInterval(max(0, delta))
    }
}

struct ClioWidgetLyricLine: Codable, Equatable, Hashable {
    var timeMs: Int64
    var durationMs: Int64
    var text: String
    var translation: String?
    var words: [ClioWidgetLyricWord]

    var endTimeMs: Int64 {
        if durationMs > 0 { return timeMs + durationMs }
        if let last = words.last { return last.startMs + last.durationMs }
        return timeMs + 4000
    }
}

struct ClioWidgetLyricWord: Codable, Equatable, Hashable {
    var startMs: Int64
    var durationMs: Int64
    var text: String
}

/// Widget 端使用的轻量主题色板，数值与 Android `lyricThemeSpec` 对齐。
struct ClioWidgetPalette {
    enum Effect: Int {
        case none, causticWave, waterMirror, prismSlash, spaceWarp, cyberGlitch
        case verticalCalligraphy, constellation, popSticker, painterlyBloom, cinemaGate, tokyo
    }

    enum TypeFace: Int {
        case standard, serif, rounded, monospaced
    }

    let backgroundTop: UInt32
    let backgroundBottom: UInt32
    let ink: UInt32
    let secondaryInk: UInt32
    let accent: UInt32
    let secondaryAccent: UInt32
    let glow: UInt32
    let effect: Effect
    let typeFace: TypeFace
    let italicSub: Bool
    let heavy: Bool
    let watermark: String

    static func palette(for raw: String, accentHex: String? = nil) -> ClioWidgetPalette {
        // 「模糊」主题在 App 内的歌词强调色恒为白色（LyricThemeSpec.blur.accent = .white）。
        // 小组件此前误用了 App 全局强调色（默认蓝主题即 #007AFF），导致扫光与进度条变刺眼系统蓝。
        if raw == "模糊" {
            return ClioWidgetPalette(backgroundTop: 0x101318, backgroundBottom: 0x05060B,
                                     ink: 0xFFFFFF, secondaryInk: 0xD8DEE9, accent: 0xFFFFFF,
                                     secondaryAccent: 0xFFFFFF, glow: 0xFFFFFF, effect: .none,
                                     typeFace: .standard, italicSub: false, heavy: true, watermark: "")
        }
        switch raw {
        case "深潜星海":
            return ClioWidgetPalette(backgroundTop: 0x041529, backgroundBottom: 0x030B18,
                                     ink: 0xE0F7FF, secondaryInk: 0x9AD9EE, accent: 0x64E8FF,
                                     secondaryAccent: 0x3E92FF, glow: 0x34D4FF, effect: .causticWave,
                                     typeFace: .standard, italicSub: false, heavy: false, watermark: "深海")
        case "余晖漫岸":
            return ClioWidgetPalette(backgroundTop: 0x2A1210, backgroundBottom: 0x140A18,
                                     ink: 0xFFF1E0, secondaryInk: 0xFFC9A8, accent: 0xFFAF68,
                                     secondaryAccent: 0xFF6D82, glow: 0xFF7E5F, effect: .waterMirror,
                                     typeFace: .serif, italicSub: true, heavy: false, watermark: "余晖")
        case "流光碎影":
            return ClioWidgetPalette(backgroundTop: 0x0B1026, backgroundBottom: 0x160F2E,
                                     ink: 0xF6F9FF, secondaryInk: 0xC0D4FF, accent: 0x9DE6FF,
                                     secondaryAccent: 0xD49BFF, glow: 0xB49EFF, effect: .prismSlash,
                                     typeFace: .rounded, italicSub: false, heavy: true, watermark: "流光")
        case "光年漫溯":
            return ClioWidgetPalette(backgroundTop: 0x050816, backgroundBottom: 0x0B1230,
                                     ink: 0xECEFFF, secondaryInk: 0xA7B7F5, accent: 0x8FB4FF,
                                     secondaryAccent: 0xC59BFF, glow: 0x6B8BFF, effect: .spaceWarp,
                                     typeFace: .standard, italicSub: false, heavy: false, watermark: "光年")
        case "霓虹城市":
            return ClioWidgetPalette(backgroundTop: 0x0B0616, backgroundBottom: 0x03101F,
                                     ink: 0xF5FAFF, secondaryInk: 0x7BE9FF, accent: 0xFF52DC,
                                     secondaryAccent: 0x00F0FF, glow: 0x00E5FF, effect: .cyberGlitch,
                                     typeFace: .monospaced, italicSub: false, heavy: true, watermark: "霓虹")
        case "风起信笺":
            return ClioWidgetPalette(backgroundTop: 0x1B130D, backgroundBottom: 0x2A1B12,
                                     ink: 0xFDF3E3, secondaryInk: 0xE7CEAE, accent: 0xFFD8A8,
                                     secondaryAccent: 0xE56B55, glow: 0xD49B6A, effect: .verticalCalligraphy,
                                     typeFace: .serif, italicSub: true, heavy: false, watermark: "風")
        case "碎星揽月":
            return ClioWidgetPalette(backgroundTop: 0x070B1A, backgroundBottom: 0x0D1230,
                                     ink: 0xFAF5E4, secondaryInk: 0xD5D7F2, accent: 0xFFE58F,
                                     secondaryAccent: 0x9DB8FF, glow: 0xFFD875, effect: .constellation,
                                     typeFace: .serif, italicSub: false, heavy: false, watermark: "月")
        case "青柠苏打":
            return ClioWidgetPalette(backgroundTop: 0x06180F, backgroundBottom: 0x0A2418,
                                     ink: 0xF3FFE6, secondaryInk: 0xBCEFA8, accent: 0xB8FF4F,
                                     secondaryAccent: 0x28F0B4, glow: 0x7DFF6B, effect: .popSticker,
                                     typeFace: .rounded, italicSub: false, heavy: true, watermark: "青柠")
        case "莫奈花园":
            return ClioWidgetPalette(backgroundTop: 0x12101C, backgroundBottom: 0x1A1426,
                                     ink: 0xFCF7FF, secondaryInk: 0xE3D5F5, accent: 0xF2C6FF,
                                     secondaryAccent: 0x9EE8C8, glow: 0xC8B6FF, effect: .painterlyBloom,
                                     typeFace: .serif, italicSub: true, heavy: false, watermark: "花园")
        case "褪色胶片":
            return ClioWidgetPalette(backgroundTop: 0x14100A, backgroundBottom: 0x211A10,
                                     ink: 0xF3E5C6, secondaryInk: 0xCDBB96, accent: 0xF7CE8B,
                                     secondaryAccent: 0xD98468, glow: 0xC79F5E, effect: .cinemaGate,
                                     typeFace: .serif, italicSub: false, heavy: true, watermark: "胶片")
        case "3D 东京":
            return ClioWidgetPalette(backgroundTop: 0x030B18, backgroundBottom: 0x0D0620,
                                     ink: 0xF6FAFF, secondaryInk: 0xC3D7F4, accent: 0xFF8844,
                                     secondaryAccent: 0x4CD8FF, glow: 0xFF7D45, effect: .tokyo,
                                     typeFace: .standard, italicSub: false, heavy: true, watermark: "東京")
        default:
            return ClioWidgetPalette(backgroundTop: 0x0A0A0C, backgroundBottom: 0x15151A,
                                     ink: 0xFFFFFF, secondaryInk: 0xFFFFFF, accent: 0xFFFFFF,
                                     secondaryAccent: 0xFFFFFF, glow: 0xFFFFFF, effect: .none,
                                     typeFace: .standard, italicSub: false, heavy: true, watermark: "")
        }
    }
}

enum ClioWidgetStore {
    static func save(_ snapshot: ClioWidgetSnapshot) {
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        if let url = ClioWidgetShared.snapshotFileURL() {
            try? data.write(to: url, options: .atomic)
            return
        }
        // 少数测试环境没有 App Group entitlement，退化到 suite 默认存储；
        // 真机正常签名时永远走上面的共享容器。
        ClioWidgetShared.defaults()?.set(data, forKey: "clio.widget.snapshot")
    }

    static func load() -> ClioWidgetSnapshot? {
        if let url = ClioWidgetShared.snapshotFileURL(),
           let data = try? Data(contentsOf: url),
           let snapshot = try? JSONDecoder().decode(ClioWidgetSnapshot.self, from: data) {
            return snapshot
        }
        if let data = ClioWidgetShared.defaults()?.data(forKey: "clio.widget.snapshot"),
           let snapshot = try? JSONDecoder().decode(ClioWidgetSnapshot.self, from: data) {
            return snapshot
        }
        return nil
    }

    static func saveCover(_ data: Data?) {
        guard let url = ClioWidgetShared.coverFileURL() else { return }
        if let data {
            try? data.write(to: url, options: .atomic)
        } else {
            try? FileManager.default.removeItem(at: url)
        }
    }

    static func loadCoverData() -> Data? {
        guard let url = ClioWidgetShared.coverFileURL() else { return nil }
        return try? Data(contentsOf: url)
    }
}
