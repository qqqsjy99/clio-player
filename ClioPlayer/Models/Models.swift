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
    case jyeffect
    case sky
    case jymaster

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .standard: return "标准"
        case .higher: return "较高"
        case .exhigh: return "极高"
        case .lossless: return "无损"
        case .hires: return "Hi-Res"
        case .jyeffect: return "高清臻音"
        case .sky: return "沉浸环绕声"
        case .jymaster: return "超清母带"
        }
    }

    var badgeText: String {
        switch self {
        case .standard: return "128k"
        case .higher: return "192k"
        case .exhigh: return "320k HQ"
        case .lossless: return "FLAC SQ"
        case .hires: return "Hi-Res 24bit"
        case .jyeffect: return "高清臻音"
        case .sky: return "全景环绕"
        case .jymaster: return "超清母带"
        }
    }

    /// 去除与 displayName 重复词后的规格副标，供音质切换/下载菜单展示。
    var specSubtitle: String? {
        switch self {
        case .standard: return "128k"
        case .higher: return "192k"
        case .exhigh: return "320k HQ"
        case .lossless: return "FLAC SQ"
        case .hires: return "24bit"
        case .jyeffect: return nil
        case .sky: return "全景环绕"
        case .jymaster: return nil
        }
    }

    /// 菜单标题（中点分隔，避免「超清母带 · 超清母带」类重复文案）。
    var menuTitle: String {
        guard let spec = specSubtitle, !spec.isEmpty, spec != displayName else {
            return displayName
        }
        return "\(displayName) · \(spec)"
    }

    /// 括号规格标题（避免「超清母带 (超清母带)」「高清臻音 (高清臻音)」类重复文案）。
    var parenthesizedTitle: String {
        guard let spec = specSubtitle, !spec.isEmpty, spec != displayName else {
            return displayName
        }
        return "\(displayName) (\(spec))"
    }

    var lxQuality: String {
        switch self {
        case .standard: return "128k"
        case .higher: return "192k"
        case .exhigh: return "320k"
        case .lossless: return "flac"
        case .hires, .jyeffect, .sky, .jymaster: return "flac24bit"
        }
    }

    static func fallbackLadder(from requested: StreamQuality) -> [StreamQuality] {
        let all: [StreamQuality] = [.jymaster, .sky, .jyeffect, .hires, .lossless, .exhigh, .higher, .standard]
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
    var isVip: Bool = false
    var addedAt: Date? = nil
    /// 曲目在专辑中的序号（用于下载时写入音频标签），未知为 0。
    var trackNumber: Int = 0

    enum CodingKeys: String, CodingKey {
        case id, trackId, title, artist, album, durationMs, artworkURL, provider, localFileName, isVip, addedAt, trackNumber
    }

    init(
        id: String,
        trackId: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Int64,
        artworkURL: String,
        provider: MusicProviderKind,
        localFileName: String?,
        isVip: Bool = false,
        addedAt: Date? = nil,
        trackNumber: Int = 0
    ) {
        self.id = id
        self.trackId = trackId
        self.title = title
        self.artist = artist
        self.album = album
        self.durationMs = durationMs
        self.artworkURL = artworkURL
        self.provider = provider
        self.localFileName = localFileName
        self.isVip = isVip
        self.addedAt = addedAt
        self.trackNumber = trackNumber
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        trackId = try c.decode(String.self, forKey: .trackId)
        title = try c.decode(String.self, forKey: .title)
        artist = try c.decode(String.self, forKey: .artist)
        album = try c.decode(String.self, forKey: .album)
        durationMs = try c.decode(Int64.self, forKey: .durationMs)
        artworkURL = try c.decode(String.self, forKey: .artworkURL)
        provider = try c.decode(MusicProviderKind.self, forKey: .provider)
        localFileName = try c.decodeIfPresent(String.self, forKey: .localFileName)
        isVip = (try? c.decode(Bool.self, forKey: .isVip)) ?? false
        addedAt = try? c.decodeIfPresent(Date.self, forKey: .addedAt)
        trackNumber = (try? c.decodeIfPresent(Int.self, forKey: .trackNumber)) ?? 0
    }

    var isLocal: Bool { provider == .local }

    var durationText: String {
        let total = max(0, Int(durationMs / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

struct CloudBanner: Identifiable, Codable, Hashable {
    let id: String
    let imageURL: String
    let typeTitle: String
    let targetId: String
    let targetType: Int
    let urlString: String
}

struct CloudPlaylist: Identifiable, Codable, Hashable {
    let id: String
    let title: String
    let subtitle: String
    let artworkURL: String
    let provider: MusicProviderKind
    let trackCount: Int
    var previewTracks: [Song] = []
    /// 网易云歌单类型（5 = 我喜欢的音乐），与 Android CloudPlaylist.specialType 对齐。
    var specialType: Int = 0
    /// 网易云歌单创建者 ID，用于识别当前账号的「我喜欢的音乐」。
    var creatorId: String = ""

    enum CodingKeys: String, CodingKey {
        case id, title, subtitle, artworkURL, provider, trackCount, previewTracks, specialType, creatorId
    }

    init(
        id: String,
        title: String,
        subtitle: String,
        artworkURL: String,
        provider: MusicProviderKind,
        trackCount: Int,
        previewTracks: [Song] = [],
        specialType: Int = 0,
        creatorId: String = ""
    ) {
        self.id = id
        self.title = title
        self.subtitle = subtitle
        self.artworkURL = artworkURL
        self.provider = provider
        self.trackCount = trackCount
        self.previewTracks = previewTracks
        self.specialType = specialType
        self.creatorId = creatorId
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decode(String.self, forKey: .title)
        subtitle = try c.decode(String.self, forKey: .subtitle)
        artworkURL = try c.decode(String.self, forKey: .artworkURL)
        provider = try c.decode(MusicProviderKind.self, forKey: .provider)
        trackCount = try c.decode(Int.self, forKey: .trackCount)
        previewTracks = (try? c.decode([Song].self, forKey: .previewTracks)) ?? []
        specialType = (try? c.decode(Int.self, forKey: .specialType)) ?? 0
        creatorId = (try? c.decode(String.self, forKey: .creatorId)) ?? ""
    }
}

/// 云端专辑（网易云收藏专辑 / QQ 新碟上架），字段与 Android CatalogAlbum 对齐。
struct CloudAlbum: Identifiable, Codable, Hashable {
    let id: String
    let title: String
    let artist: String
    let artworkURL: String
    let provider: MusicProviderKind
    let trackCount: Int

    init(
        id: String,
        title: String,
        artist: String,
        artworkURL: String,
        provider: MusicProviderKind,
        trackCount: Int = 0
    ) {
        self.id = id
        self.title = title
        self.artist = artist
        self.artworkURL = artworkURL
        self.provider = provider
        self.trackCount = trackCount
    }
}

/// 云端关注艺人（网易云 artist/sublist），字段与 Android CloudArtist 对齐。
struct CloudArtist: Identifiable, Codable, Hashable {
    let id: String
    let name: String
    let artworkURL: String
    let provider: MusicProviderKind

    init(id: String, name: String, artworkURL: String, provider: MusicProviderKind) {
        self.id = id
        self.name = name
        self.artworkURL = artworkURL
        self.provider = provider
    }
}

struct CloudUserProfile: Codable, Equatable {
    let userId: String
    let nickname: String
    let signature: String
    let avatarURL: String
    let provider: MusicProviderKind
}

/// 网易云官方听歌排行条目（/api/v1/play/record 返回的歌曲与播放次数）。
struct ListeningRankItem: Identifiable, Codable, Hashable {
    let song: Song
    let playCount: Int
    var id: String { song.id }
}

struct UserPlaylist: Identifiable, Codable, Hashable {
    let id: String
    var name: String
    var songIds: [String]
    var createdAt: Date = Date()
}

struct LyricWord: Hashable {
    let startMs: Int64
    let durationMs: Int64
    let text: String
}

struct LyricLine: Identifiable, Hashable {
    let id = UUID()
    let timeMs: Int64
    let durationMs: Int64
    let text: String
    let translation: String?
    let words: [LyricWord]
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

    var title: String {
        switch self {
        case .all: return "列表循环"
        case .one: return "单曲循环"
        case .shuffle: return "随机播放"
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

/// 搜索输入联想建议条目（历史 / 单曲 / 歌手 / 专辑）。
struct SearchSuggestion: Identifiable, Hashable {
    enum Kind: String, Hashable {
        case history
        case song
        case artist
        case album

        var iconName: String {
            switch self {
            case .history: return "clock.arrow.circlepath"
            case .song: return "music.note"
            case .artist: return "person.fill"
            case .album: return "square.stack.fill"
            }
        }
    }

    let id: String
    /// 点击后写入搜索框并执行的关键词。
    let keyword: String
    /// 主展示文案。
    let title: String
    /// 次级说明（如歌手名或类型标签）。
    let subtitle: String
    let kind: Kind
}

/// Cookie 字符串去重合并工具：
/// 按 Cookie 键去重（保留最后一条非空值并维持首次出现顺序），
/// 避免 WebView 多域 Cookie 重复拼接导致 UserDefaults / plist 中
/// `MUSIC_A_T`、`MUSIC_R_T` 等键膨胀十余次；已登录 `MUSIC_U` 时剔除匿名 `MUSIC_A`。
enum ClioCookieUtil {
    static func deduplicated(_ cookie: String) -> String {
        var order: [String] = []
        var values: [String: String] = [:]
        for part in cookie.split(separator: ";", omittingEmptySubsequences: true) {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let eq = trimmed.firstIndex(of: "=") else { continue }
            let key = trimmed[..<eq].trimmingCharacters(in: .whitespacesAndNewlines)
            let val = trimmed[trimmed.index(after: eq)...].trimmingCharacters(in: .whitespacesAndNewlines)
            guard !key.isEmpty, !val.isEmpty else { continue }
            if values[key] == nil {
                order.append(key)
            }
            values[key] = val
        }
        let hasSession = !(values["MUSIC_U"] ?? "").isEmpty
        var keptKeys: [String] = []
        for key in order {
            if hasSession && key == "MUSIC_A" { continue }
            if values[key] != nil { keptKeys.append(key) }
        }
        return keptKeys.map { "\($0)=\(values[$0] ?? "")" }.joined(separator: "; ")
    }

    static func map(_ cookie: String) -> [String: String] {
        var out: [String: String] = [:]
        for part in deduplicated(cookie).split(separator: ";", omittingEmptySubsequences: true) {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let eq = trimmed.firstIndex(of: "=") else { continue }
            let key = trimmed[..<eq].trimmingCharacters(in: .whitespacesAndNewlines)
            let val = trimmed[trimmed.index(after: eq)...].trimmingCharacters(in: .whitespacesAndNewlines)
            if !key.isEmpty, !val.isEmpty { out[key] = val }
        }
        return out
    }
}
