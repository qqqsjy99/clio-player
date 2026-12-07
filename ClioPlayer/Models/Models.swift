import Foundation

enum MusicProviderKind: String, Codable, CaseIterable, Identifiable {
    case local
    case netease
    case qq
    case kuwo
    case kugou

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .local: return "本地"
        case .netease: return "网易云"
        case .qq: return "QQ音乐"
        case .kuwo: return "酷我音乐"
        case .kugou: return "酷狗音乐"
        }
    }

    var lxSourceKey: String {
        switch self {
        case .local: return ""
        case .netease: return "wy"
        case .qq: return "tx"
        case .kuwo: return "kw"
        case .kugou: return "kg"
        }
    }
}

enum StreamQuality: String, Codable, CaseIterable, Identifiable {
    case standard
    case higher
    case exhigh
    case lossless
    case hires

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .standard: return "标准"
        case .higher: return "较高"
        case .exhigh: return "极高"
        case .lossless: return "无损"
        case .hires: return "Hi-Res"
        }
    }

    var lxQuality: String {
        switch self {
        case .standard: return "128k"
        case .higher: return "192k"
        case .exhigh: return "320k"
        case .lossless: return "flac"
        case .hires: return "flac24bit"
        }
    }

    static func fallbackLadder(from requested: StreamQuality) -> [StreamQuality] {
        let all: [StreamQuality] = [.hires, .lossless, .exhigh, .higher, .standard]
        guard let idx = all.firstIndex(of: requested) else {
            return [.lossless, .exhigh, .higher, .standard]
        }
        return Array(all[idx...])
    }
}

struct Song: Identifiable, Codable, Hashable {
    let id: String
    let trackId: String
    let title: String
    let artist: String
    let album: String
    let durationMs: Int64
    let artworkURL: String
    let provider: MusicProviderKind
    let localFileName: String?

    var isLocal: Bool { provider == .local }

    var durationText: String {
        let total = max(0, Int(durationMs / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

struct CloudPlaylist: Identifiable, Codable, Hashable {
    let id: String
    let title: String
    let subtitle: String
    let artworkURL: String
    let provider: MusicProviderKind
    let trackCount: Int
}

struct CloudAccount: Codable {
    let userId: String
    let nickname: String
    let avatarURL: String
    let cookie: String
}

struct LyricLine: Identifiable, Hashable {
    let id = UUID()
    let timeMs: Int64
    let text: String
    let translation: String?
}

enum RepeatMode: Int, Codable {
    case all = 0
    case one = 1
    case shuffle = 2

    var iconName: String {
        switch self {
        case .all: return "repeat"
        case .one: return "repeat.1"
        case .shuffle: return "shuffle"
        }
    }

    mutating func cycle() {
        self = RepeatMode(rawValue: (rawValue + 1) % 3) ?? .all
    }
}

enum SearchScope: String, CaseIterable, Identifiable {
    case all
    case netease
    case qq
    case kuwo
    case kugou

    var id: String { rawValue }

    var title: String {
        switch self {
        case .all: return "全部平台"
        case .netease: return "网易云"
        case .qq: return "QQ音乐"
        case .kuwo: return "酷我音乐"
        case .kugou: return "酷狗音乐"
        }
    }
}
