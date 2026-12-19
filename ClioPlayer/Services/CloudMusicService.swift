import CommonCrypto
import CryptoKit
import Foundation

/// 一次拉齐 QQ 音乐首页所需的全部真实数据，避免 AppState 里堆叠大量请求。
struct QqHomePayload {
    var banners: [CloudBanner] = []
    var recommendedPlaylists: [CloudPlaylist] = []
    var hotPlaylists: [CloudPlaylist] = []
    var recommendedSongs: [Song] = []
    var newSongs: [Song] = []
    var newAlbums: [CloudAlbum] = []
    var charts: [CloudPlaylist] = []
}

struct QqUserPlaylistSections {
    var liked: [CloudPlaylist]? = nil
    var created: [CloudPlaylist]? = nil
    var collected: [CloudPlaylist]? = nil

    var allFailed: Bool { liked == nil && created == nil && collected == nil }

    mutating func merge(_ latest: Self) {
        liked = latest.liked ?? liked
        created = latest.created ?? created
        collected = latest.collected ?? collected
    }

    var playlists: [CloudPlaylist] {
        var seen = Set<String>()
        let ordered = (liked ?? []) + (created ?? []) + (collected ?? [])
        return ordered.filter { seen.insert($0.id).inserted }
    }
}

/// 一条网易云歌曲评论（只读展示，不含发评论）。
struct SongComment: Identifiable, Hashable {
    let id: String
    let nickname: String
    let avatarURL: String
    let content: String
    let likedCount: Int
    let timeMs: Int64
    /// 被回复的楼层摘要（如「回复 @xxx：...」），普通评论为 nil。
    let replyTo: String?
    let isHot: Bool
}

/// 一页评论：热门评论只在第一页返回。
struct SongCommentsPage {
    let hot: [SongComment]
    let comments: [SongComment]
    let total: Int
    let hasMore: Bool
}

/// 云端「通用」分栏的服务端真实数据（喜欢 / 收藏专辑 / 关注艺人）。
struct NeteaseCloudLibraryPayload {
    var likedSongs: [Song] = []
    var likedIds: Set<String> = []
    var likedCount: Int = 0
    var likedSongsLoaded: Bool = false
    var likedIdsLoaded: Bool = false
    var albums: [CloudAlbum] = []
    var artists: [CloudArtist] = []
}

final class CloudMusicService {
    static let shared = CloudMusicService()

    private let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 10
        config.timeoutIntervalForResource = 20
        return URLSession(configuration: config)
    }()

    private let probeSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 2.5
        config.timeoutIntervalForResource = 3.0
        return URLSession(configuration: config)
    }()

    // 音频直链内存缓存（5 分钟内切回或重播 0ms 秒开）
    private var streamCache: [String: (url: URL, quality: StreamQuality, label: String, expiry: Date)] = [:]
    private let cacheLock = NSLock()

    // MARK: - Home Data

    func fetchNeteaseHome(cookie: String) async -> (playlists: [CloudPlaylist], newSongs: [Song]) {
        async let playlistsTask = fetchNeteaseRecommendedPlaylists(cookie: cookie)
        async let songsTask = fetchNeteaseNewSongs(cookie: cookie)
        return await (playlistsTask, songsTask)
    }

    func fetchNeteaseBanners(cookie: String) async -> [CloudBanner] {
        guard let url = URL(string: "https://music.163.com/api/v2/banner/get?clientType=iphone") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["banners"] as? [[String: Any]] else { return [] }
        return list.enumerated().compactMap { idx, item in
            let pic = ((item["pic"] as? String) ?? (item["imageUrl"] as? String) ?? "").httpsURL
            guard !pic.isEmpty else { return nil }
            let targetId = item["targetId"] as? Int64 ?? Int64(item["targetId"] as? Int ?? 0)
            let targetType = item["targetType"] as? Int ?? 0
            let typeTitle = item["typeTitle"] as? String ?? "推荐"
            let link = item["url"] as? String ?? ""
            return CloudBanner(
                id: "banner:\(idx):\(targetId):\(pic.hashValue)",
                imageURL: pic,
                typeTitle: typeTitle,
                targetId: targetId > 0 ? "\(targetId)" : "",
                targetType: targetType,
                urlString: link
            )
        }
    }

    func fetchNeteaseRecommendedPlaylists(cookie: String) async -> [CloudPlaylist] {
        // 动态轮换精选分类 + 随机分页偏移，确保每次刷新都有全新高质量歌单
        let categories = ["全部", "华语", "流行", "欧美", "日语", "电子", "说唱", "民谣", "轻音乐", "摇滚", "治愈", "夜晚"]
        let chosenCat = categories.randomElement() ?? "全部"
        let randomOffset = [0, 12, 24, 36, 48, 60].randomElement() ?? 0
        let encodedCat = chosenCat.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "%E5%85%A8%E9%83%A8"

        async let catTask = fetchNeteaseCategoryPlaylists(cat: encodedCat, offset: randomOffset, limit: 16, cookie: cookie)
        async let personalTask = fetchNeteasePersonalizedPlaylists(limit: 24, cookie: cookie)
        let (catList, personalList) = await (catTask, personalTask)

        var seen = Set<String>()
        var merged: [CloudPlaylist] = []
        for item in (catList.shuffled() + personalList.shuffled()) {
            if seen.insert(item.id).inserted {
                merged.append(item)
            }
            if merged.count >= 12 { break }
        }
        return merged
    }

    private func fetchNeteaseCategoryPlaylists(cat: String, offset: Int, limit: Int, cookie: String) async -> [CloudPlaylist] {
        guard let url = URL(string: "https://music.163.com/api/playlist/list?cat=\(cat)&order=hot&limit=\(limit)&offset=\(offset)") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["playlists"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            guard let id = item["id"] as? Int64 ?? (item["id"] as? Int).map(Int64.init),
                  let name = item["name"] as? String else { return nil }
            let pic = (item["coverImgUrl"] as? String ?? "").httpsURL
            let count = item["trackCount"] as? Int ?? 0
            let creator = (item["creator"] as? [String: Any])?["nickname"] as? String ?? "网易云精选"
            return CloudPlaylist(
                id: "netease:\(id)",
                title: name,
                subtitle: creator,
                artworkURL: pic,
                provider: .netease,
                trackCount: count
            )
        }
    }

    private func fetchNeteasePersonalizedPlaylists(limit: Int, cookie: String) async -> [CloudPlaylist] {
        guard let url = URL(string: "https://music.163.com/api/personalized/playlist?limit=\(limit)") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["result"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            guard let id = item["id"] as? Int64 ?? (item["id"] as? Int).map(Int64.init),
                  let name = item["name"] as? String else { return nil }
            let pic = (item["picUrl"] as? String ?? "").httpsURL
            let count = item["trackCount"] as? Int ?? 0
            return CloudPlaylist(
                id: "netease:\(id)",
                title: name,
                subtitle: item["copywriter"] as? String ?? "网易云歌单",
                artworkURL: pic,
                provider: .netease,
                trackCount: count
            )
        }
    }

    func fetchNeteaseNewSongs(cookie: String) async -> [Song] {
        // 从网易云新歌速递（全部/华语/欧美/日本/韩国，每池最多 100 首）动态抽样 + 推荐新歌混合洗牌
        let areaType = [0, 7, 96, 8, 16].randomElement() ?? 0
        async let discoveryTask = fetchNeteaseDiscoveryNewSongs(type: areaType, cookie: cookie)
        async let personalTask = fetchNeteasePersonalizedNewSongs(cookie: cookie)
        let (discovery, personal) = await (discoveryTask, personalTask)

        var seen = Set<String>()
        var result: [Song] = []
        for s in (discovery.shuffled() + personal.shuffled()) {
            if seen.insert(s.id).inserted {
                result.append(s)
            }
            if result.count >= 16 { break }
        }
        return result
    }

    private func fetchNeteaseDiscoveryNewSongs(type: Int, cookie: String) async -> [Song] {
        guard let url = URL(string: "https://music.163.com/api/v1/discovery/new/songs?type=\(type)") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            guard let id = item["id"] as? Int64 ?? (item["id"] as? Int).map(Int64.init),
                  let name = item["name"] as? String else { return nil }
            let artists = (item["artists"] as? [[String: Any]] ?? [])
                .compactMap { $0["name"] as? String }.joined(separator: " / ")
            let albumObj = item["album"] as? [String: Any]
            let album = albumObj?["name"] as? String ?? ""
            let pic = (albumObj?["picUrl"] as? String ?? albumObj?["blurPicUrl"] as? String ?? "").httpsURL
            let dur = item["duration"] as? Int64 ?? Int64(item["duration"] as? Int ?? 0)
            let fee = item["fee"] as? Int ?? 0
            return Song(
                id: "netease:\(id)",
                trackId: "\(id)",
                title: name,
                artist: artists,
                album: album,
                durationMs: dur,
                artworkURL: pic,
                provider: .netease,
                localFileName: nil,
                isVip: fee == 1,
                trackNumber: numericInt(item["no"])
            )
        }
    }

    private func fetchNeteasePersonalizedNewSongs(cookie: String) async -> [Song] {
        guard let url = URL(string: "https://music.163.com/api/personalized/newsong?limit=20") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["result"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            guard let song = item["song"] as? [String: Any],
                  let id = song["id"] as? Int64 ?? (song["id"] as? Int).map(Int64.init),
                  let name = song["name"] as? String else { return nil }
            let artists = (song["artists"] as? [[String: Any]] ?? [])
                .compactMap { $0["name"] as? String }.joined(separator: " / ")
            let albumObj = song["album"] as? [String: Any]
            let album = albumObj?["name"] as? String ?? ""
            let pic = (item["picUrl"] as? String ?? albumObj?["picUrl"] as? String ?? "").httpsURL
            let dur = song["duration"] as? Int64 ?? Int64(song["duration"] as? Int ?? 0)
            return Song(
                id: "netease:\(id)",
                trackId: "\(id)",
                title: name,
                artist: artists,
                album: album,
                durationMs: dur,
                artworkURL: pic,
                provider: .netease,
                localFileName: nil,
                trackNumber: numericInt(song["no"])
            )
        }
    }

    func fetchPlaylistSongs(playlist: CloudPlaylist, cookie: String, qqCookie: String = "", limit: Int = 100) async -> [Song] {
        switch playlist.provider {
        case .netease:
            let rawId = playlist.id.replacingOccurrences(of: "netease:", with: "")
            return await fetchNeteasePlaylistSongs(rawId: rawId, cookie: cookie, limit: limit)
        case .qq:
            if playlist.id.hasPrefix("qqchart:") {
                let topId = Int(playlist.id.replacingOccurrences(of: "qqchart:", with: "")) ?? 0
                return await fetchQqChartSongs(topId: topId, cookie: qqCookie)
            }
            if playlist.id.hasPrefix("qqalbum:") {
                let key = playlist.id.replacingOccurrences(of: "qqalbum:", with: "")
                return await fetchQqAlbumSongs(albumKey: key, cookie: qqCookie)
            }
            let rawId = playlist.id.replacingOccurrences(of: "qq:", with: "")
            return await fetchQqPlaylistSongs(id: rawId, cookie: qqCookie)
        default:
            return []
        }
    }

    private func fetchNeteasePlaylistSongs(rawId: String, cookie: String, limit: Int) async -> [Song] {
        guard let url = URL(string: "https://music.163.com/api/v6/playlist/detail?id=\(rawId)&n=\(limit)") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let pl = json["playlist"] as? [String: Any],
              let tracks = pl["tracks"] as? [[String: Any]] else { return [] }
        return tracks.compactMap(parseNeteaseTrack)
    }

    // MARK: - Search

    func search(
        query: String,
        scope: SearchScope,
        cookieNetease: String,
        cookieQq: String,
        enabledSources: (netease: Bool, qq: Bool, kuwo: Bool, kugou: Bool) = (true, true, true, true)
    ) async -> [Song] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }

        switch scope {
        case .netease:
            return enabledSources.netease ? await searchNetease(query: trimmed, cookie: cookieNetease, limit: 25) : []
        case .qq:
            return enabledSources.qq ? await searchQq(query: trimmed, cookie: cookieQq, limit: 25) : []
        case .kuwo:
            return enabledSources.kuwo ? await searchKuwo(query: trimmed, limit: 25) : []
        case .kugou:
            return enabledSources.kugou ? await searchKugou(query: trimmed, limit: 25) : []
        case .all:
            async let ne: [Song] = enabledSources.netease ? searchNetease(query: trimmed, cookie: cookieNetease, limit: 12) : []
            async let qq: [Song] = enabledSources.qq ? searchQq(query: trimmed, cookie: cookieQq, limit: 12) : []
            async let kw: [Song] = enabledSources.kuwo ? searchKuwo(query: trimmed, limit: 12) : []
            async let kg: [Song] = enabledSources.kugou ? searchKugou(query: trimmed, limit: 12) : []
            let platformResults = await [ne, qq, kw, kg]
            return Self.mergeAllPlatformSearchResults(query: trimmed, platformResults: platformResults)
        }
    }

    /// 跨平台搜索结果融合排序：
    /// 1) 规范化「歌名 + 歌手」合并跨平台重复条目，保留元数据更完整且排名更靠前的代表音源；
    /// 2) 多平台共同命中的曲目获得显著共识加分（避免某单一平台缺版权导致翻唱刷屏）；
    /// 3) 按关键词匹配度、原唱/翻唱版本信号、各平台相对名次与时长完整度综合打分。
    static func mergeAllPlatformSearchResults(query: String, platformResults: [[Song]]) -> [Song] {
        let normalizedQuery = normalizeSearchToken(query)
        let queryTokens = query
            .lowercased()
            .split { $0.isWhitespace || $0 == "-" || $0 == "—" || $0 == "/" }
            .map { normalizeSearchToken(String($0)) }
            .filter { !$0.isEmpty }
        let queryLower = query.lowercased()

        let strongDerivativeMarkers = [
            "翻唱", "女声版", "男声版", "钢琴版", "钢琴曲", "吉他版", "唢呐", "二胡", "古筝",
            "伴奏", "纯音乐", "原唱", "cover", "piano", "instrumental", "karaoke",
            "dj", "remix", "变速", "加速", "降调", "慢摇", "夜店", "铃声", "片段", "完整版翻唱"
        ]
        let mildDerivativeMarkers = ["live", "mv版", "现场版", "演唱会", "demo", "ver.", "version"]
        let queryAsksDerivative = (strongDerivativeMarkers + mildDerivativeMarkers).contains { queryLower.contains($0) }

        struct CandidateGroup {
            var bestSong: Song
            var bestSongQuality: Int
            var bestRank: Int
            var bestSingleScore: Int
            var providers: Set<MusicProviderKind>
            var firstOrder: Int
        }

        func providerPreference(_ provider: MusicProviderKind) -> Int {
            switch provider {
            case .qq: return 4
            case .netease: return 3
            case .kugou: return 2
            case .kuwo: return 1
            case .local: return 0
            }
        }

        func metadataQuality(_ song: Song) -> Int {
            var q = providerPreference(song.provider) * 2
            if !song.artworkURL.isEmpty { q += 6 }
            if !song.album.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { q += 4 }
            if song.durationMs >= 60_000 { q += 4 }
            return q
        }

        func singleScore(song: Song, rank: Int) -> Int {
            var score = max(0, 30 - rank * 3)
            let rawTitle = song.title.lowercased()
            let rawAlbum = song.album.lowercased()
            let cleanTitle = normalizeSearchToken(song.title)
            let baseTitle = normalizeBaseTitle(song.title)
            let cleanArtist = normalizeSearchToken(song.artist)
            let cleanAlbum = normalizeSearchToken(song.album)

            if !normalizedQuery.isEmpty {
                if cleanTitle == normalizedQuery {
                    score += 64
                } else if baseTitle == normalizedQuery {
                    score += 46
                } else if cleanTitle.hasPrefix(normalizedQuery) {
                    score += 36
                } else if cleanTitle.contains(normalizedQuery) {
                    score += 22
                }

                if cleanArtist == normalizedQuery {
                    score += 54
                } else if cleanArtist.contains(normalizedQuery) {
                    score += 26
                }

                if cleanAlbum == normalizedQuery {
                    score += 10
                }

                if queryTokens.count >= 2 {
                    let combined = "\(cleanTitle) \(cleanArtist)"
                    let matchedTokens = queryTokens.filter { combined.contains($0) }.count
                    if matchedTokens == queryTokens.count {
                        score += 42
                    } else if matchedTokens > 0 {
                        score += matchedTokens * 12
                    }
                }
            }

            if !queryAsksDerivative {
                let haystack = rawTitle + " " + rawAlbum
                if strongDerivativeMarkers.contains(where: { haystack.contains($0) }) {
                    score -= 36
                } else if mildDerivativeMarkers.contains(where: { haystack.contains($0) }) {
                    score -= 18
                }
            }

            if !song.artworkURL.isEmpty { score += 4 }
            if !cleanAlbum.isEmpty { score += 3 }
            if song.durationMs >= 60_000 {
                score += 5
            } else if song.durationMs > 0 && song.durationMs < 45_000 {
                score -= 15
            }
            return score
        }

        var groups: [String: CandidateGroup] = [:]
        var orderCounter = 0

        for list in platformResults {
            for (rank, song) in list.enumerated() {
                let key = canonicalSongDedupKey(song)
                let score = singleScore(song: song, rank: rank)
                let quality = metadataQuality(song)
                if var existing = groups[key] {
                    let isBetterRank = rank < existing.bestRank
                    existing.providers.insert(song.provider)
                    if score > existing.bestSingleScore { existing.bestSingleScore = score }
                    if quality > existing.bestSongQuality || (quality == existing.bestSongQuality && isBetterRank) {
                        existing.bestSong = song
                        existing.bestSongQuality = quality
                    }
                    if isBetterRank { existing.bestRank = rank }
                    groups[key] = existing
                } else {
                    groups[key] = CandidateGroup(
                        bestSong: song,
                        bestSongQuality: quality,
                        bestRank: rank,
                        bestSingleScore: score,
                        providers: [song.provider],
                        firstOrder: orderCounter
                    )
                    orderCounter += 1
                }
            }
        }

        let ranked = groups.values.sorted { lhs, rhs in
            // 跨平台共识加分：同一首原曲在多个独立平台均命中时显著优先
            let lhsTotal = lhs.bestSingleScore + max(0, lhs.providers.count - 1) * 45
            let rhsTotal = rhs.bestSingleScore + max(0, rhs.providers.count - 1) * 45
            if lhsTotal != rhsTotal { return lhsTotal > rhsTotal }
            if lhs.bestRank != rhs.bestRank { return lhs.bestRank < rhs.bestRank }
            if lhs.bestSongQuality != rhs.bestSongQuality { return lhs.bestSongQuality > rhs.bestSongQuality }
            return lhs.firstOrder < rhs.firstOrder
        }

        return ranked.map(\.bestSong)
    }

    private static func normalizeSearchToken(_ raw: String) -> String {
        let lower = raw.lowercased()
            .replacingOccurrences(of: "（", with: "(")
            .replacingOccurrences(of: "）", with: ")")
            .replacingOccurrences(of: "【", with: "[")
            .replacingOccurrences(of: "】", with: "]")
        let filtered = lower.unicodeScalars.filter { scalar in
            CharacterSet.alphanumerics.contains(scalar)
                || (scalar.value >= 0x4E00 && scalar.value <= 0x9FFF)
                || scalar == "(" || scalar == ")" || scalar == "[" || scalar == "]"
        }
        return String(String.UnicodeScalarView(filtered))
    }

    private static func normalizeBaseTitle(_ raw: String) -> String {
        let stripped = raw.replacingOccurrences(
            of: #"[\(（\[【][^\)）\]】]*[\)）\]】]"#,
            with: "",
            options: .regularExpression
        )
        return normalizeSearchToken(stripped)
    }

    private static func canonicalSongDedupKey(_ song: Song) -> String {
        let titleKey = normalizeSearchToken(song.title)
        let primaryArtist = song.artist
            .components(separatedBy: CharacterSet(charactersIn: "/,&、"))
            .first?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? song.artist
        let artistKey = normalizeSearchToken(primaryArtist)
        return "\(titleKey)|\(artistKey)"
    }

    // MARK: - Search Suggestions

    /// 拉取云端输入联想建议（并发结合 QQ Smartbox 与网易云 Web 建议，未登录可用）。
    func fetchSearchSuggestions(
        query: String,
        scope: SearchScope,
        cookieNetease: String,
        cookieQq: String
    ) async -> [SearchSuggestion] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }

        async let qqTask: [SearchSuggestion] = (scope == .netease)
            ? []
            : fetchQqSearchSuggestions(query: trimmed, cookie: cookieQq)
        async let neTask: [SearchSuggestion] = (scope == .qq)
            ? []
            : fetchNeteaseSearchSuggestions(query: trimmed, cookie: cookieNetease)

        let (qqList, neList) = await (qqTask, neTask)
        let combined = (scope == .netease) ? (neList + qqList) : (qqList + neList)
        var seen = Set<String>()
        var out: [SearchSuggestion] = []
        for item in combined {
            let dedupKey = "\(item.keyword.lowercased())|\(item.kind.rawValue)"
            if seen.insert(dedupKey).inserted {
                out.append(item)
            }
            if out.count >= 8 { break }
        }
        return out
    }

    private func fetchQqSearchSuggestions(query: String, cookie: String) async -> [SearchSuggestion] {
        let allowed = CharacterSet.urlQueryAllowed.subtracting(CharacterSet(charactersIn: "&+=?#"))
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: allowed),
              let url = URL(string: "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?key=\(encoded)&format=json") else {
            return []
        }
        var req = URLRequest(url: url)
        req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15", forHTTPHeaderField: "User-Agent")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = json["data"] as? [String: Any] else {
            return []
        }

        var out: [SearchSuggestion] = []
        if let singers = (d["singer"] as? [String: Any])?["itemlist"] as? [[String: Any]] {
            for item in singers.prefix(2) {
                let name = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { continue }
                out.append(SearchSuggestion(
                    id: "qq:artist:\(name)",
                    keyword: name,
                    title: name,
                    subtitle: "歌手",
                    kind: .artist
                ))
            }
        }
        if let songs = (d["song"] as? [String: Any])?["itemlist"] as? [[String: Any]] {
            for item in songs.prefix(4) {
                let name = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let singer = (item["singer"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { continue }
                let kw = singer.isEmpty ? name : "\(name) \(singer)"
                out.append(SearchSuggestion(
                    id: "qq:song:\(kw)",
                    keyword: kw,
                    title: name,
                    subtitle: singer.isEmpty ? "单曲" : singer,
                    kind: .song
                ))
            }
        }
        if let albums = (d["album"] as? [String: Any])?["itemlist"] as? [[String: Any]] {
            for item in albums.prefix(2) {
                let name = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let singer = (item["singer"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { continue }
                out.append(SearchSuggestion(
                    id: "qq:album:\(name):\(singer)",
                    keyword: singer.isEmpty ? name : "\(name) \(singer)",
                    title: name,
                    subtitle: singer.isEmpty ? "专辑" : "专辑 · \(singer)",
                    kind: .album
                ))
            }
        }
        return out
    }

    private func fetchNeteaseSearchSuggestions(query: String, cookie: String) async -> [SearchSuggestion] {
        let allowed = CharacterSet.urlQueryAllowed.subtracting(CharacterSet(charactersIn: "&+=?#"))
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: allowed),
              let url = URL(string: "https://music.163.com/api/search/suggest/web?s=\(encoded)") else {
            return []
        }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15", forHTTPHeaderField: "User-Agent")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let res = json["result"] as? [String: Any] else {
            return []
        }

        var out: [SearchSuggestion] = []
        if let artists = res["artists"] as? [[String: Any]] {
            for item in artists.prefix(2) {
                let name = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { continue }
                out.append(SearchSuggestion(
                    id: "ne:artist:\(name)",
                    keyword: name,
                    title: name,
                    subtitle: "歌手",
                    kind: .artist
                ))
            }
        }
        if let songs = res["songs"] as? [[String: Any]] {
            for item in songs.prefix(4) {
                let name = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let artists = (item["artists"] as? [[String: Any]] ?? [])
                    .compactMap { $0["name"] as? String }
                    .joined(separator: " / ")
                guard !name.isEmpty else { continue }
                let kw = artists.isEmpty ? name : "\(name) \(artists)"
                out.append(SearchSuggestion(
                    id: "ne:song:\(kw)",
                    keyword: kw,
                    title: name,
                    subtitle: artists.isEmpty ? "单曲" : artists,
                    kind: .song
                ))
            }
        }
        if let albums = res["albums"] as? [[String: Any]] {
            for item in albums.prefix(2) {
                let name = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let artist = ((item["artist"] as? [String: Any])?["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { continue }
                out.append(SearchSuggestion(
                    id: "ne:album:\(name):\(artist)",
                    keyword: artist.isEmpty ? name : "\(name) \(artist)",
                    title: name,
                    subtitle: artist.isEmpty ? "专辑" : "专辑 · \(artist)",
                    kind: .album
                ))
            }
        }
        return out
    }

    func searchNetease(query: String, cookie: String, limit: Int = 20) async -> [Song] {
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://music.163.com/api/cloudsearch/pc?s=\(encoded)&type=1&offset=0&limit=\(limit)") else { return [] }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let res = json["result"] as? [String: Any],
              let songs = res["songs"] as? [[String: Any]] else { return [] }
        return songs.compactMap(parseNeteaseTrack)
    }

    func searchQq(query: String, cookie: String, limit: Int = 20) async -> [Song] {
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=\(limit)&w=\(encoded)&format=json&cr=1&g_tk=5381") else {
            return []
        }
        var req = URLRequest(url: url)
        req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15", forHTTPHeaderField: "User-Agent")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }

        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = json["data"] as? [String: Any],
              let songObj = d["song"] as? [String: Any],
              let list = songObj["list"] as? [[String: Any]] else { return [] }

        return list.compactMap { item in
            let mid = (item["songmid"] as? String) ?? (item["mid"] as? String) ?? ""
            let title = (item["songname"] as? String) ?? (item["name"] as? String) ?? (item["title"] as? String) ?? ""
            guard !mid.isEmpty, !title.isEmpty else { return nil }
            let singers = (item["singer"] as? [[String: Any]] ?? [])
                .compactMap { $0["name"] as? String }.joined(separator: " / ")
            let album = (item["albumname"] as? String)
                ?? ((item["album"] as? [String: Any])?["name"] as? String)
                ?? ""
            let albumMid = (item["albummid"] as? String)
                ?? ((item["album"] as? [String: Any])?["mid"] as? String)
                ?? ""
            let pic = albumMid.isEmpty ? "" : "https://y.qq.com/music/photo_new/T002R500x500M000\(albumMid).jpg"
            let interval = Int64(item["interval"] as? Int ?? 0) * 1000
            let pay = item["pay"] as? [String: Any]
            let isVip = (pay?["payplay"] as? Int ?? 0) == 1
            return Song(
                id: "qq:\(mid)",
                trackId: mid,
                title: title,
                artist: singers,
                album: album,
                durationMs: interval,
                artworkURL: pic,
                provider: .qq,
                localFileName: nil,
                isVip: isVip,
                trackNumber: numericInt(item["cdIdx"])
            )
        }
    }

    func searchKuwo(query: String, limit: Int = 20) async -> [Song] {
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://search.kuwo.cn/r.s?all=\(encoded)&ft=music&itemset=web_2013&client=kt&pn=0&rn=\(limit)&rformat=json&encoding=utf8") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://www.kuwo.cn/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")

        guard let (data, _) = try? await session.data(for: req),
              let rawStr = String(data: data, encoding: .utf8) else { return [] }
        // Kuwo r.s often uses single quotes; normalize carefully if needed, or try JSONSerialization
        let jsonData = rawStr.data(using: .utf8) ?? data
        var parsed = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any]
        if parsed == nil {
            let fixed = rawStr.replacingOccurrences(of: "'", with: "\"")
            if let d = fixed.data(using: .utf8) {
                parsed = try? JSONSerialization.jsonObject(with: d) as? [String: Any]
            }
        }
        guard let abslist = parsed?["abslist"] as? [[String: Any]] else { return [] }

        var rawTracks: [(Song, String, String)] = []
        for item in abslist {
            guard let rid = item["MUSICRID"] as? String, !rid.isEmpty,
                  let name = (item["NAME"] as? String ?? item["SONGNAME"] as? String)?.kuwoDecoded, !name.isEmpty else { continue }
            let numericId = rid.components(separatedBy: "_").last ?? rid
            let artist = (item["ARTIST"] as? String ?? "").kuwoDecoded.replacingOccurrences(of: "&amp;", with: "&")
            let album = (item["ALBUM"] as? String ?? "").kuwoDecoded
            let dur = Int64(Int(item["DURATION"] as? String ?? "0") ?? (item["DURATION"] as? Int ?? 0)) * 1000
            let albumCover = normalizeKuwoArtwork(item["web_albumpic_short"] as? String ?? "", prefix: "https://img2.kuwo.cn/star/albumcover/")
            let artistCover = normalizeKuwoArtwork(item["web_artistpic_short"] as? String ?? "", prefix: "https://img1.kuwo.cn/star/starheads/")
            let mvCover = (item["hts_MVPIC"] as? String ?? "").httpsURL
            let initialArt = !albumCover.isEmpty ? albumCover : (!artistCover.isEmpty ? artistCover : mvCover)
            let song = Song(
                id: "kuwo:\(numericId)",
                trackId: numericId,
                title: name,
                artist: artist,
                album: album,
                durationMs: dur,
                artworkURL: initialArt,
                provider: .kuwo,
                localFileName: nil,
                trackNumber: numericInt(item["TRACK"])
            )
            rawTracks.append((song, artistCover, mvCover))
        }

        return await withTaskGroup(of: (Int, Song).self) { group in
            for (idx, entry) in rawTracks.enumerated() {
                group.addTask {
                    let (song, artistCover, mvCover) = entry
                    let candidates = [song.artworkURL, artistCover, mvCover].filter { !$0.isEmpty }
                    if candidates.count <= 1 { return (idx, song) }
                    for urlStr in candidates {
                        if await self.isURLReachable(urlStr) {
                            let updated = Song(
                                id: song.id,
                                trackId: song.trackId,
                                title: song.title,
                                artist: song.artist,
                                album: song.album,
                                durationMs: song.durationMs,
                                artworkURL: urlStr,
                                provider: song.provider,
                                localFileName: nil,
                                trackNumber: song.trackNumber
                            )
                            return (idx, updated)
                        }
                    }
                    return (idx, song)
                }
            }
            var result = Array(repeating: rawTracks[0].0, count: rawTracks.count)
            for await (idx, song) in group {
                result[idx] = song
            }
            return result
        }
    }

    func searchKugou(query: String, limit: Int = 20) async -> [Song] {
        let allowed = CharacterSet.urlQueryAllowed.subtracting(CharacterSet(charactersIn: "&+=?#"))
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: allowed) else { return [] }
        // 新版网页搜索接口可用性更好；旧移动接口在部分网络下 TLS 失败，仅作兜底。
        if let songs = await searchKugouV2(encoded: encoded, limit: limit) {
            return songs
        }
        return await searchKugouLegacy(encoded: encoded, limit: limit)
    }

    private func searchKugouV2(encoded: String, limit: Int) async -> [Song]? {
        guard let url = URL(string: "https://songsearch.kugou.com/song_search_v2?keyword=\(encoded)&page=1&pagesize=\(limit)&platform=WebFilter&userid=0&clientver=&tag=em&filter=2&iscorrection=1&privilege_filter=0") else { return nil }
        guard let (data, _) = try? await session.data(from: url),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = json["data"] as? [String: Any],
              let lists = d["lists"] as? [[String: Any]] else { return nil }

        return lists.compactMap { item -> Song? in
            guard let hash = item["FileHash"] as? String, !hash.isEmpty else { return nil }
            let title = kugouCleanText(item["SongName"] as? String ?? "")
            guard !title.isEmpty else { return nil }
            let artist = kugouCleanText(item["SingerName"] as? String ?? "")
            let album = kugouCleanText(item["AlbumName"] as? String ?? "")
            let dur = Int64(item["Duration"] as? Int ?? 0) * 1000
            let rawArt = (item["Image"] as? String ?? item["AlbumImage"] as? String ?? "")
                .replacingOccurrences(of: "{size}", with: "400").httpsURL
            return Song(
                id: "kugou:\(hash)",
                trackId: hash,
                title: title,
                artist: artist,
                album: album,
                durationMs: dur,
                artworkURL: rawArt,
                provider: .kugou,
                localFileName: nil,
                trackNumber: 0
            )
        }
    }

    private func searchKugouLegacy(encoded: String, limit: Int) async -> [Song] {
        guard let url = URL(string: "https://mobilesearch.kugou.com/api/v3/search/song?keyword=\(encoded)&page=1&pagesize=\(limit)&showtype=1") else { return [] }
        guard let (data, _) = try? await session.data(from: url),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = json["data"] as? [String: Any],
              let info = d["info"] as? [[String: Any]] else { return [] }

        return info.compactMap { item -> Song? in
            guard let hash = item["hash"] as? String, !hash.isEmpty,
                  let title = item["songname"] as? String, !title.isEmpty else { return nil }
            let artist = item["singername"] as? String ?? ""
            let album = item["album_name"] as? String ?? ""
            let dur = Int64(item["duration"] as? Int ?? 0) * 1000
            let rawArt = (item["album_img"] as? String ?? item["img"] as? String ?? "")
                .replacingOccurrences(of: "{size}", with: "400").httpsURL
            return Song(
                id: "kugou:\(hash)",
                trackId: hash,
                title: title,
                artist: artist,
                album: album,
                durationMs: dur,
                artworkURL: rawArt,
                provider: .kugou,
                localFileName: nil,
                trackNumber: numericInt(item["track"])
            )
        }
    }

    private func kugouCleanText(_ raw: String) -> String {
        var text = raw.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        let entities = [
            ("&amp;", "&"), ("&quot;", "\""), ("&#39;", "'"),
            ("&lt;", "<"), ("&gt;", ">"), ("&nbsp;", " ")
        ]
        for (from, to) in entities {
            text = text.replacingOccurrences(of: from, with: to)
        }
        return text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - Stream Resolution with Fast Auto-Fallback

    func invalidateStreamCache(for songId: String) {
        cacheLock.lock()
        let prefix = "\(songId):"
        streamCache = streamCache.filter { !$0.key.hasPrefix(prefix) }
        cacheLock.unlock()
    }

    func resolvePlayableStream(
        for song: Song,
        requestedQuality: StreamQuality,
        neteaseCookie: String,
        bypassCache: Bool = false,
        excludeURL: URL? = nil
    ) async -> (url: URL, actualQuality: StreamQuality, sourceLabel: String)? {
        if song.isLocal {
            if let fileURL = LocalLibraryManager.shared.localFileURL(for: song) {
                return (fileURL, .lossless, "本地文件")
            }
            return nil
        }

        let cacheKey = "\(song.id):\(requestedQuality.rawValue)"
        if !bypassCache {
            cacheLock.lock()
            if let hit = streamCache[cacheKey], hit.expiry > Date(), hit.url != excludeURL {
                cacheLock.unlock()
                return (hit.url, hit.quality, hit.label)
            }
            cacheLock.unlock()
        }

        func cacheAndReturn(_ url: URL, _ q: StreamQuality, _ label: String) -> (URL, StreamQuality, String) {
            cacheLock.lock()
            streamCache[cacheKey] = (url, q, label, Date().addingTimeInterval(300))
            cacheLock.unlock()
            return (url, q, label)
        }

        let ladder = StreamQuality.fallbackLadder(from: requestedQuality)

        // 1. 优先走已导入的自定义 LX 音源（前 2 档并发竞速，保留原始 http/https 协议，绝不强改导致 CDN TLS 失败！）
        if LxSourceEngine.shared.supports(provider: song.provider) {
            let declared = Set(LxSourceEngine.shared.supportedLxQualities(for: song.provider))
            var seenLx = Set<String>()
            var tryList: [StreamQuality] = []
            for q in ladder {
                let key = q.lxQuality
                if seenLx.contains(key) { continue }
                if !declared.isEmpty && !declared.contains(key) { continue }
                seenLx.insert(key)
                tryList.append(q)
                if tryList.count >= 3 { break }
            }
            if tryList.isEmpty { tryList = [.lossless, .exhigh, .standard] }

            let racePair = Array(tryList.prefix(2))
            let raced: (StreamQuality, URL)? = await withTaskGroup(of: (Int, StreamQuality, URL)?.self) { group in
                for (idx, q) in racePair.enumerated() {
                    group.addTask {
                        if let lxUrl = await LxSourceEngine.shared.resolveStreamURL(song: song, quality: q),
                           let parsed = URL(string: lxUrl),
                           parsed != excludeURL {
                            return (idx, q, parsed)
                        }
                        return nil
                    }
                }
                // 极速首包策略：任一档位成功立即采用并取消其余慢请求，绝不为了高音质超时干等数秒！
                for await item in group {
                    if let item {
                        group.cancelAll()
                        return (item.1, item.2)
                    }
                }
                return nil
            }
            if let raced {
                return cacheAndReturn(raced.1, raced.0, "LX 音源")
            }
            if tryList.count > 2 {
                let q = tryList[2]
                if let lxUrl = await LxSourceEngine.shared.resolveStreamURL(song: song, quality: q),
                   let parsed = URL(string: lxUrl),
                   parsed != excludeURL {
                    return cacheAndReturn(parsed, q, "LX 音源")
                }
            }
        }

        // 2. 原平台直连兜底（只试 2 个关键档位，避免 8 次串行拖慢）
        if song.provider == .netease {
            let directTries: [StreamQuality] = requestedQuality == .standard ? [.standard] : [requestedQuality, .exhigh, .standard]
            var seenBr = Set<Int>()
            for q in directTries {
                let brKey = (q == .standard) ? 128 : (q == .exhigh ? 320 : 999)
                if !seenBr.insert(brKey).inserted { continue }
                if let neUrl = await resolveNeteaseDirect(trackId: song.trackId, quality: q, cookie: neteaseCookie),
                   let parsed = URL(string: neUrl),
                   parsed != excludeURL {
                    LxSourceEngine.shared.appendLog("网易云直连成功 [\(q.displayName)] \(song.title)")
                    return cacheAndReturn(parsed, q, "网易云直连")
                }
            }
        }

        if song.provider == .kuwo,
           let kwUrl = await resolveKuwoPublic(rid: song.trackId),
           let parsed = URL(string: kwUrl),
           parsed != excludeURL {
            LxSourceEngine.shared.appendLog("酷我公开源成功 \(song.title)")
            return cacheAndReturn(parsed, .standard, "酷我公开源")
        }

        // 3. 并发跨平台快速兜底（严格按标题+歌手+时长差打分，拒绝 Live/伴奏错配导致词曲不同步！）
        let fallbackProviders: [SearchScope] = [.netease, .qq, .kuwo].filter { $0.rawValue != song.provider.rawValue }
        let query = "\(song.title) \(song.artist)"
        let targetTitle = song.title.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        let targetArtist = song.artist.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        let targetAlbum = song.album.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)

        let crossCandidates: [Song] = await withTaskGroup(of: Song?.self) { group in
            for scope in fallbackProviders {
                group.addTask {
                    let hits = await self.search(query: query, scope: scope, cookieNetease: neteaseCookie, cookieQq: "")
                    return hits.max { a, b in
                        let sa = self.qrcMatchScore(title: a.title, artist: a.artist, album: a.album, duration: a.durationMs, targetTitle: targetTitle, targetArtist: targetArtist, targetAlbum: targetAlbum, targetDuration: song.durationMs)
                        let sb = self.qrcMatchScore(title: b.title, artist: b.artist, album: b.album, duration: b.durationMs, targetTitle: targetTitle, targetArtist: targetArtist, targetAlbum: targetAlbum, targetDuration: song.durationMs)
                        return sa < sb
                    }
                }
            }
            var found: [Song] = []
            for await item in group {
                if let item { found.append(item) }
            }
            return found
        }

        for match in crossCandidates {
            if LxSourceEngine.shared.supports(provider: match.provider),
               let lxUrl = await LxSourceEngine.shared.resolveStreamURL(song: match, quality: .exhigh),
               let parsed = URL(string: lxUrl),
               parsed != excludeURL {
                return (parsed, .exhigh, "LX 跨平台")
            }
            if match.provider == .netease,
               let neUrl = await resolveNeteaseDirect(trackId: match.trackId, quality: .exhigh, cookie: neteaseCookie),
               let parsed = URL(string: neUrl),
               parsed != excludeURL {
                LxSourceEngine.shared.appendLog("跨平台直连成功 \(match.title)")
                return (parsed, .exhigh, "跨平台直连")
            }
            if match.provider == .kuwo,
               let kwUrl = await resolveKuwoPublic(rid: match.trackId),
               let parsed = URL(string: kwUrl) {
                return (parsed, .standard, "跨平台酷我")
            }
        }

        LxSourceEngine.shared.appendLog("全部音源解析失败: \(song.title)")
        return nil
    }

    private func resolveNeteaseDirect(trackId: String, quality: StreamQuality, cookie: String) async -> String? {
        let br: Int
        switch quality {
        case .standard: br = 128000
        case .higher: br = 192000
        case .exhigh: br = 320000
        case .lossless, .hires, .jyeffect, .sky, .jymaster: br = 999000
        }
        guard let url = URL(string: "https://music.163.com/api/song/enhance/player/url?ids=[\(trackId)]&br=\(br)") else { return nil }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["data"] as? [[String: Any]],
              let first = list.first,
              let streamUrl = first["url"] as? String,
              streamUrl.hasPrefix("http") else { return nil }
        if first["freeTrialInfo"] != nil && !(first["freeTrialInfo"] is NSNull) {
            return nil
        }
        return streamUrl
    }

    private func resolveKuwoPublic(rid: String) async -> String? {
        let clean = rid.hasPrefix("MUSIC_") ? rid : "MUSIC_\(rid)"
        guard let url = URL(string: "https://antiserver.kuwo.cn/anti.s?type=convert_url&format=mp3&response=url&rid=\(clean)") else { return nil }
        var req = URLRequest(url: url)
        req.setValue("https://www.kuwo.cn/", forHTTPHeaderField: "Referer")
        guard let (data, _) = try? await session.data(for: req),
              let body = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
              body.hasPrefix("http") else { return nil }
        return body
    }

    // MARK: - Lyrics (全平台：网易云 YRC 逐字 + QQ 音乐原生歌词 + 跨平台同名精准兜底)

    func fetchLyrics(for song: Song) async -> [LyricLine] {
        var fallbackLrc: [LyricLine] = []

        // 1. QQ 音乐曲目：1:1 复刻原版 OnlineLyrics.java，优先拉取 QQ 音乐真 QRC 逐字歌词
        if song.provider == .qq {
            let qrcLines = await fetchQqQrcLyrics(for: song)
            if qrcLines.contains(where: { !$0.words.isEmpty }) {
                return qrcLines
            }
            if !qrcLines.isEmpty { fallbackLrc = qrcLines }
            let qqLrc = await fetchQqLyrics(songMid: song.trackId)
            if fallbackLrc.isEmpty && !qqLrc.isEmpty { fallbackLrc = qqLrc }
        }

        // 2. 网易云曲目：先按 trackId 拉取网易云真 YRC；若网易云只有 LRC，自动回退 QQ 音乐真 QRC 逐字
        if song.provider == .netease {
            let ncmLines = await fetchNeteaseLyrics(trackId: song.trackId)
            if ncmLines.contains(where: { !$0.words.isEmpty }) {
                return ncmLines
            }
            if !ncmLines.isEmpty { fallbackLrc = ncmLines }

            let qrcLines = await fetchQqQrcLyrics(for: song)
            if qrcLines.contains(where: { !$0.words.isEmpty }) {
                return qrcLines
            }
            if !fallbackLrc.isEmpty { return fallbackLrc }
        }

        // 3. 本地或其他平台曲目：优先 QQ 音乐真 QRC，再查网易云 YRC/LRC
        if song.provider != .qq && song.provider != .netease {
            let qrcLines = await fetchQqQrcLyrics(for: song)
            if qrcLines.contains(where: { !$0.words.isEmpty }) {
                return qrcLines
            }
            if !qrcLines.isEmpty { fallbackLrc = qrcLines }
        }

        // 4. 跨平台网易云精准匹配兜底
        let keyword = [song.title, song.artist]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        if !keyword.isEmpty {
            let candidates = await searchNetease(query: keyword, cookie: "", limit: 8)
            if let best = bestLyricMatch(for: song, in: candidates) {
                let matched = await fetchNeteaseLyrics(trackId: best.trackId)
                if matched.contains(where: { !$0.words.isEmpty }) {
                    return matched
                }
                if fallbackLrc.isEmpty && !matched.isEmpty {
                    fallbackLrc = matched
                }
            }
        }
        return fallbackLrc
    }

    // MARK: - 1:1 复刻 Android QqLyrics.java（QQ 音乐加密 QRC 逐字歌词 + 翻译）

    private func fetchQqQrcLyrics(for song: Song) async -> [LyricLine] {
        let keyword = [song.title, song.artist]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        guard !keyword.isEmpty else { return [] }

        // 第一步：通过 DoSearchForQQMusicLite（或 client_search_cp）拿到 QQ 音乐数字 songID
        guard let candidate = await searchQqLiteForLyric(song: song, keyword: keyword) else {
            return []
        }

        // 第二步：调用 GetPlayLyricInfo 拉取加密 QRC 十六进制密文并解密
        let b64Title = Data(candidate.title.utf8).base64EncodedString()
        let b64Album = Data(candidate.album.utf8).base64EncodedString()
        let b64Artist = Data(candidate.artist.utf8).base64EncodedString()
        let param: [String: Any] = [
            "songID": candidate.songId,
            "songName": b64Title,
            "albumName": b64Album,
            "singerName": b64Artist,
            "crypt": 1,
            "qrc": 1,
            "trans": 1,
            "roma": 1,
            "cv": 2111,
            "ct": 19,
            "lrc_t": 0,
            "qrc_t": 0,
            "roma_t": 0,
            "trans_t": 0,
            "type": 0,
            "interval": candidate.durationMs / 1000
        ]
        guard let resp = await postQqLite(method: "GetPlayLyricInfo", module: "music.musichallSong.PlayLyricInfo", param: param),
              let req0 = resp["req_0"] as? [String: Any],
              let data = req0["data"] as? [String: Any] else {
            return []
        }
        let encryptedLyric = data["lyric"] as? String ?? ""
        let encryptedTrans = data["trans"] as? String ?? ""
        let decryptedLyric = QrcCrypt.decrypt(encryptedLyric)
        guard !decryptedLyric.isEmpty else { return [] }
        let decryptedTrans = QrcCrypt.decrypt(encryptedTrans)

        let qrcLines = parseQRC(decryptedLyric, translation: decryptedTrans)
        if !qrcLines.isEmpty { return qrcLines }
        return parseLRC(decryptedLyric, translation: decryptedTrans)
    }

    private func searchQqLiteForLyric(
        song: Song,
        keyword: String
    ) async -> (songId: Int64, title: String, artist: String, album: String, durationMs: Int64)? {
        // 先试 Android QqLyrics.java 同款 DoSearchForQQMusicLite
        let searchId = String(Int64.random(in: 10_000_000_000_000_000...89_999_999_999_999_999))
        let param: [String: Any] = [
            "search_id": searchId,
            "remoteplace": "search.android.keyboard",
            "query": keyword,
            "search_type": 0,
            "num_per_page": 15,
            "page_num": 1,
            "highlight": 0,
            "nqc_flag": 0,
            "page_id": 1,
            "grp": 1
        ]
        var candidates: [(songId: Int64, mid: String, title: String, artist: String, album: String, durationMs: Int64)] = []
        if let resp = await postQqLite(method: "DoSearchForQQMusicLite", module: "music.search.SearchCgiService", param: param),
           let req0 = resp["req_0"] as? [String: Any],
           let data = req0["data"] as? [String: Any],
           let body = data["body"] as? [String: Any],
           let list = body["item_song"] as? [[String: Any]] {
            for item in list {
                let id = item["id"] as? Int64 ?? Int64(item["id"] as? Int ?? 0)
                let mid = item["mid"] as? String ?? ""
                let title = item["name"] as? String ?? item["title"] as? String ?? ""
                guard id > 0, !title.isEmpty else { continue }
                let singers = (item["singer"] as? [[String: Any]] ?? []).compactMap { $0["name"] as? String }.joined(separator: "/")
                let album = (item["album"] as? [String: Any])?["name"] as? String ?? ""
                let dur = Int64(item["interval"] as? Int ?? 0) * 1000
                candidates.append((id, mid, title, singers, album, dur))
            }
        }

        // 回退 client_search_cp（带 songid 数字字段）
        if candidates.isEmpty,
           let encoded = keyword.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
           let url = URL(string: "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=10&w=\(encoded)&format=json&cr=1&g_tk=5381") {
            var req = URLRequest(url: url)
            req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
            req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
            if let (data, _) = try? await session.data(for: req),
               let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let d = json["data"] as? [String: Any],
               let songObj = d["song"] as? [String: Any],
               let list = songObj["list"] as? [[String: Any]] {
                for item in list {
                    let id = item["songid"] as? Int64 ?? Int64(item["songid"] as? Int ?? 0)
                    let mid = item["songmid"] as? String ?? ""
                    let title = item["songname"] as? String ?? ""
                    guard id > 0, !title.isEmpty else { continue }
                    let singers = (item["singer"] as? [[String: Any]] ?? []).compactMap { $0["name"] as? String }.joined(separator: "/")
                    let album = item["albumname"] as? String ?? ""
                    let dur = Int64(item["interval"] as? Int ?? 0) * 1000
                    candidates.append((id, mid, title, singers, album, dur))
                }
            }
        }

        guard !candidates.isEmpty else { return nil }
        // 若是 QQ 音乐曲目，优先精确匹配 songmid
        if song.provider == .qq, let exact = candidates.first(where: { $0.mid == song.trackId }) {
            return (exact.songId, exact.title, exact.artist, exact.album, exact.durationMs)
        }
        let targetTitle = song.title.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        let targetArtist = song.artist.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        let targetAlbum = song.album.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        var best: (songId: Int64, mid: String, title: String, artist: String, album: String, durationMs: Int64)?
        var bestScore = Int.min
        for c in candidates {
            let s = qrcMatchScore(
                title: c.title,
                artist: c.artist,
                album: c.album,
                duration: c.durationMs,
                targetTitle: targetTitle,
                targetArtist: targetArtist,
                targetAlbum: targetAlbum,
                targetDuration: song.durationMs
            )
            if s > bestScore {
                bestScore = s
                best = c
            }
        }
        // 1:1 对齐 Android LyricMatch.PASS_SCORE = 85：版本/时长差 > 5s 的错配候选一律拒绝！
        guard let picked = best, bestScore >= 85 else { return nil }
        return (picked.songId, picked.title, picked.artist, picked.album, picked.durationMs)
    }

    private func qrcMatchScore(
        title: String,
        artist: String,
        album: String,
        duration: Int64,
        targetTitle: String,
        targetArtist: String,
        targetAlbum: String,
        targetDuration: Int64
    ) -> Int {
        var score = 0
        if targetDuration > 0 && duration > 0 {
            let diff = abs(targetDuration - duration)
            if diff > 5000 { score -= 30 }
            else if diff < 1500 { score += 15 }
            else { score += 10 }
        }
        let t = title.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        if !targetTitle.isEmpty && !t.isEmpty && (t == targetTitle || t.contains(targetTitle) || targetTitle.contains(t)) {
            score += 50
        }
        let a = artist.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        if !targetArtist.isEmpty && !a.isEmpty && (a == targetArtist || a.contains(targetArtist) || targetArtist.contains(a)) {
            score += 30
        }
        let al = album.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        if !targetAlbum.isEmpty && !al.isEmpty && (al == targetAlbum || al.contains(targetAlbum) || targetAlbum.contains(al)) {
            score += 10
        }
        return score
    }

    private func postQqLite(method: String, module: String, param: [String: Any]) async -> [String: Any]? {
        guard let url = URL(string: "https://u.y.qq.com/cgi-bin/musicu.fcg") else { return nil }
        let body: [String: Any] = [
            "comm": [
                "ct": "11",
                "cv": "1003006",
                "v": "1003006",
                "os_ver": "15",
                "phonetype": "24122RKC7C",
                "tmeAppID": "qqmusiclight",
                "nettype": "NETWORK_WIFI"
            ],
            "req_0": [
                "method": method,
                "module": module,
                "param": param
            ]
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: body) else { return nil }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = data
        req.setValue("okhttp/3.14.9", forHTTPHeaderField: "User-Agent")
        req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        guard let (respData, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: respData) as? [String: Any] else { return nil }
        return json
    }

    private func parseQRC(_ doc: String, translation: String) -> [LyricLine] {
        var content = doc
        if let xmlRegex = try? NSRegularExpression(pattern: #"LyricContent="(.*?)"\s*/>"#, options: [.dotMatchesLineSeparators]),
           let match = xmlRegex.firstMatch(in: doc, range: NSRange(location: 0, length: (doc as NSString).length)) {
            let extracted = (doc as NSString).substring(with: match.range(at: 1))
            content = extracted
                .replacingOccurrences(of: "&quot;", with: "\"")
                .replacingOccurrences(of: "&apos;", with: "'")
                .replacingOccurrences(of: "&lt;", with: "<")
                .replacingOccurrences(of: "&gt;", with: ">")
                .replacingOccurrences(of: "&amp;", with: "&")
        }

        let offsetMs = extractLyricOffsetMs(content)
        let transMap = parseLRCMap(translation)
        let lineRegex = try? NSRegularExpression(pattern: #"^\[(\d+),(\d+)\](.*)$"#)
        let wordRegex = try? NSRegularExpression(pattern: #"(.*?)\((\d+),(\d+)\)"#)

        var lines: [LyricLine] = []
        for raw in content.components(separatedBy: .newlines) {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            let ns = trimmed as NSString
            guard let m = lineRegex?.firstMatch(in: trimmed, range: NSRange(location: 0, length: ns.length)) else { continue }
            let startMs = max(0, (Int64(ns.substring(with: m.range(at: 1))) ?? 0) + offsetMs)
            let durMs = max(200, Int64(ns.substring(with: m.range(at: 2))) ?? 2000)
            let body = ns.substring(with: m.range(at: 3))
            let bodyNs = body as NSString

            var words: [LyricWord] = []
            var fullText = ""
            if let matches = wordRegex?.matches(in: body, range: NSRange(location: 0, length: bodyNs.length)) {
                for wm in matches {
                    let wText = bodyNs.substring(with: wm.range(at: 1))
                    guard !wText.isEmpty else { continue }
                    let wStart = max(0, (Int64(bodyNs.substring(with: wm.range(at: 2))) ?? startMs) + offsetMs)
                    let wDur = max(40, Int64(bodyNs.substring(with: wm.range(at: 3))) ?? 180)
                    words.append(LyricWord(startMs: wStart, durationMs: wDur, text: wText))
                    fullText += wText
                }
            }
            let cleaned = fullText.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !cleaned.isEmpty, !words.isEmpty else { continue }
            let trans = closestTranslation(for: startMs, in: transMap)
            lines.append(LyricLine(timeMs: startMs, durationMs: durMs, text: cleaned, translation: trans, words: words))
        }
        return lines.sorted { $0.timeMs < $1.timeMs }
    }

    private func extractLyricOffsetMs(_ raw: String) -> Int64 {
        guard let regex = try? NSRegularExpression(pattern: #"\[offset:([+-]?\d+)\]"#, options: [.caseInsensitive]),
              let match = regex.firstMatch(in: raw, range: NSRange(location: 0, length: min(2000, (raw as NSString).length))) else {
            return 0
        }
        return Int64((raw as NSString).substring(with: match.range(at: 1))) ?? 0
    }

    private func fetchNeteaseLyrics(trackId: String) async -> [LyricLine] {
        guard !trackId.isEmpty,
              let url = URL(string: "https://music.163.com/api/song/lyric/v1?id=\(trackId)&cp=false&lv=0&kv=0&tv=0&rv=0&yv=0&ytv=0&yrv=0") else {
            return []
        }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        let lrcText = (json["lrc"] as? [String: Any])?["lyric"] as? String ?? ""
        let tlyricText = (json["tlyric"] as? [String: Any])?["lyric"] as? String ?? ""
        let yrcText = (json["yrc"] as? [String: Any])?["lyric"] as? String ?? ""
        if !yrcText.isEmpty {
            let yrcLines = parseYRC(yrcText, translation: tlyricText)
            if !yrcLines.isEmpty { return yrcLines }
        }
        return parseLRC(lrcText, translation: tlyricText)
    }

    private func fetchQqLyrics(songMid: String) async -> [LyricLine] {
        let mid = songMid.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !mid.isEmpty,
              let encodedMid = mid.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=\(encodedMid)&format=json&nobase64=1&g_tk=5381") else {
            return []
        }
        var req = URLRequest(url: url)
        req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15", forHTTPHeaderField: "User-Agent")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return []
        }
        let rawLrc = decodeQqLyricField(json["lyric"] as? String ?? "")
        let rawTrans = decodeQqLyricField(json["trans"] as? String ?? "")
        guard !rawLrc.isEmpty else { return [] }
        return parseLRC(rawLrc, translation: rawTrans)
    }

    private func decodeQqLyricField(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let decoded: String
        if trimmed.contains("[0") || trimmed.contains("[ti:") || trimmed.contains("[ar:") {
            decoded = trimmed
        } else if let b64Data = Data(base64Encoded: trimmed),
                  let str = String(data: b64Data, encoding: .utf8) {
            decoded = str
        } else {
            decoded = trimmed
        }
        return decoded
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&#10;", with: "\n")
            .replacingOccurrences(of: "&#13;", with: "")
    }

    private func bestLyricMatch(for song: Song, in candidates: [Song]) -> Song? {
        let targetTitle = song.title.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        let targetArtist = song.artist.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        return candidates.max { a, b in
            lyricMatchScore(a, targetTitle: targetTitle, targetArtist: targetArtist, targetDuration: song.durationMs)
                < lyricMatchScore(b, targetTitle: targetTitle, targetArtist: targetArtist, targetDuration: song.durationMs)
        }
    }

    private func lyricMatchScore(_ candidate: Song, targetTitle: String, targetArtist: String, targetDuration: Int64) -> Int {
        var score = 0
        let cTitle = candidate.title.lowercased()
        let cArtist = candidate.artist.lowercased()
        if cTitle == targetTitle { score += 50 }
        else if cTitle.contains(targetTitle) || targetTitle.contains(cTitle) { score += 25 }
        if !targetArtist.isEmpty {
            if cArtist == targetArtist { score += 40 }
            else if cArtist.contains(targetArtist) || targetArtist.contains(cArtist) { score += 20 }
        }
        if targetDuration > 0 && candidate.durationMs > 0 {
            let diff = abs(targetDuration - candidate.durationMs)
            if diff <= 3000 { score += 20 }
            else if diff <= 8000 { score += 10 }
        }
        return score
    }

    private func parseYRC(_ yrc: String, translation: String) -> [LyricLine] {
        let transMap = parseLRCMap(translation)
        var lines: [LyricLine] = []
        let lineRegex = try? NSRegularExpression(pattern: #"^\[(\d+),(\d+)\](.*)$"#)
        let wordRegex = try? NSRegularExpression(pattern: #"\((\d+),(\d+),\d+\)([^(\r\n]*)"#)

        for rawLine in yrc.components(separatedBy: .newlines) {
            let ns = rawLine as NSString
            guard let m = lineRegex?.firstMatch(in: rawLine, range: NSRange(location: 0, length: ns.length)) else { continue }
            let startMs = Int64(ns.substring(with: m.range(at: 1))) ?? 0
            let durMs = Int64(ns.substring(with: m.range(at: 2))) ?? 0
            let body = ns.substring(with: m.range(at: 3))
            let bodyNs = body as NSString

            var words: [LyricWord] = []
            var fullText = ""
            if let matches = wordRegex?.matches(in: body, range: NSRange(location: 0, length: bodyNs.length)) {
                for wm in matches {
                    let wStart = Int64(bodyNs.substring(with: wm.range(at: 1))) ?? startMs
                    let wDur = max(40, Int64(bodyNs.substring(with: wm.range(at: 2))) ?? 200)
                    let wText = bodyNs.substring(with: wm.range(at: 3))
                    words.append(LyricWord(startMs: wStart, durationMs: wDur, text: wText))
                    fullText += wText
                }
            }
            let cleaned = fullText.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !cleaned.isEmpty else { continue }
            let trans = closestTranslation(for: startMs, in: transMap)
            lines.append(LyricLine(timeMs: startMs, durationMs: durMs, text: cleaned, translation: trans, words: words))
        }
        return lines.sorted { $0.timeMs < $1.timeMs }
    }

    private func closestTranslation(for timeMs: Int64, in map: [Int64: String]) -> String? {
        if let exact = map[timeMs] { return exact }
        return map.min(by: { abs($0.key - timeMs) < abs($1.key - timeMs) })
            .flatMap { abs($0.key - timeMs) <= 450 ? $0.value : nil }
    }

    private func parseLRC(_ lrc: String, translation: String) -> [LyricLine] {
        let offsetMs = extractLyricOffsetMs(lrc)
        let transMap = parseLRCMap(translation)
        var rawLines: [(Int64, String, String?)] = []
        let pattern = #"\[(\d{2}):(\d{2})(?:\.(\d{2,3}))?\](.*)"#
        let regex = try? NSRegularExpression(pattern: pattern)
        for rawLine in lrc.components(separatedBy: .newlines) {
            let ns = rawLine as NSString
            guard let match = regex?.firstMatch(in: rawLine, range: NSRange(location: 0, length: ns.length)) else { continue }
            let min = Int64(ns.substring(with: match.range(at: 1))) ?? 0
            let sec = Int64(ns.substring(with: match.range(at: 2))) ?? 0
            let msStr = match.range(at: 3).location != NSNotFound ? ns.substring(with: match.range(at: 3)) : "0"
            let msVal = Int64(msStr) ?? 0
            let ms = msStr.count == 2 ? msVal * 10 : msVal
            let timeMs = max(0, (min * 60 + sec) * 1000 + ms + offsetMs)
            let text = ns.substring(with: match.range(at: 4)).trimmingCharacters(in: .whitespaces)
            if !text.isEmpty {
                rawLines.append((timeMs, text, closestTranslation(for: timeMs, in: transMap)))
            }
        }
        rawLines.sort { $0.0 < $1.0 }
        return rawLines.enumerated().map { idx, item in
            let nextTime = idx + 1 < rawLines.count ? rawLines[idx + 1].0 : (item.0 + 4000)
            let dur = max(600, nextTime - item.0)
            return LyricLine(timeMs: item.0, durationMs: dur, text: item.1, translation: item.2, words: [])
        }
    }

    private func parseLRCMap(_ lrc: String) -> [Int64: String] {
        var map: [Int64: String] = [:]
        let pattern = #"\[(\d{2}):(\d{2})(?:\.(\d{2,3}))?\](.*)"#
        let regex = try? NSRegularExpression(pattern: pattern)
        for rawLine in lrc.components(separatedBy: .newlines) {
            let ns = rawLine as NSString
            guard let match = regex?.firstMatch(in: rawLine, range: NSRange(location: 0, length: ns.length)) else { continue }
            let min = Int64(ns.substring(with: match.range(at: 1))) ?? 0
            let sec = Int64(ns.substring(with: match.range(at: 2))) ?? 0
            let msStr = match.range(at: 3).location != NSNotFound ? ns.substring(with: match.range(at: 3)) : "0"
            let msVal = Int64(msStr) ?? 0
            let ms = msStr.count == 2 ? msVal * 10 : msVal
            let timeMs = (min * 60 + sec) * 1000 + ms
            let text = ns.substring(with: match.range(at: 4)).trimmingCharacters(in: .whitespaces)
            if !text.isEmpty { map[timeMs] = text }
        }
        return map
    }

    // MARK: - Helpers

    private struct QqCookieInfo {
        var uin = ""
        var gtk = 5381
        var modernGtk = 5381
        var guid = "1234567890"
    }

    /// 从网页登录 Cookie 提取 uin / g_tk（与 Android QqSession 一致）。
    private func qqCookieInfo(from cookie: String) -> QqCookieInfo {
        var map: [String: String] = [:]
        for part in cookie.split(separator: ";") {
            let kv = part.split(separator: "=", maxSplits: 1)
            guard kv.count == 2 else { continue }
            let key = kv[0].trimmingCharacters(in: .whitespaces)
            let value = kv[1].trimmingCharacters(in: .whitespaces)
            if !key.isEmpty, !value.isEmpty, map[key] == nil {
                map[key] = value
            }
        }

        func normalizeUin(_ raw: String) -> String {
            var value = raw.trimmingCharacters(in: .whitespaces)
            if value.hasPrefix("o") { value.removeFirst() }
            guard !value.isEmpty, value.allSatisfy({ $0.isNumber }) else { return "" }
            while value.count > 1 && value.hasPrefix("0") { value.removeFirst() }
            return value
        }

        func gtk(_ keys: [String]) -> Int {
            guard let key = keys.compactMap({ map[$0] }).first(where: { !$0.isEmpty }) else { return 5381 }
            var hash = 5381
            for scalar in key.unicodeScalars {
                hash = (hash &<< 5) &+ hash &+ Int(scalar.value)
            }
            return hash & 0x7fffffff
        }

        var info = QqCookieInfo()
        let wechat = map["login_type"] == "2" || !(map["wxopenid"] ?? "").isEmpty
        let uinKeys = wechat
            ? ["wxuin", "uin", "p_uin", "qqmusic_uin"]
            : ["uin", "p_uin", "qqmusic_uin", "wxuin"]
        info.uin = uinKeys.compactMap { normalizeUin(map[$0] ?? "") }.first(where: { !$0.isEmpty }) ?? ""
        info.gtk = gtk(["skey", "qqmusic_key", "qm_keyst"])
        info.modernGtk = gtk(["qqmusic_key", "qm_keyst", "p_skey", "skey", "p_lskey", "lskey"])
        info.guid = map["pgv_pvid"] ?? "1234567890"
        return info
    }

    /// musicu.fcg 统一 POST（对齐 Android OfficialQqClient.musicu）。
    private func postQqMusicu(blocks: [String: [String: Any]], cookie: String, authenticated: Bool) async -> [String: Any]? {
        let info = qqCookieInfo(from: authenticated ? cookie : "")
        var body: [String: Any] = blocks
        body["comm"] = [
            "ct": 24,
            "cv": 0,
            "format": "json",
            "uin": (authenticated && !info.uin.isEmpty) ? info.uin : "0",
            "g_tk": info.gtk,
            "g_tk_new_20200303": info.modernGtk
        ]
        guard let payload = try? JSONSerialization.data(withJSONObject: body),
              let url = URL(string: "https://u.y.qq.com/cgi-bin/musicu.fcg") else { return nil }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = payload
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
        req.setValue("https://y.qq.com", forHTTPHeaderField: "Origin")
        req.setValue("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36", forHTTPHeaderField: "User-Agent")
        if authenticated && !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        if jsonInt(json["code"]) != 0 { return nil }
        return json
    }

    /// c.y.qq.com GET，自动补 uin / g_tk 参数并剥离 callback(...) 包装。
    private func qqGetJson(_ urlString: String, cookie: String) async -> [String: Any]? {
        guard var components = URLComponents(string: urlString) else { return nil }
        let info = qqCookieInfo(from: cookie)
        var items = components.queryItems ?? []
        items.append(URLQueryItem(name: "uin", value: info.uin.isEmpty ? "0" : info.uin))
        items.append(URLQueryItem(name: "g_tk", value: "\(info.gtk)"))
        items.append(URLQueryItem(name: "g_tk_new_20200303", value: "\(info.modernGtk)"))
        components.queryItems = items
        guard let url = components.url else { return nil }
        var req = URLRequest(url: url)
        req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36", forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req) else { return nil }
        var raw = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if raw.hasPrefix("callback("), raw.hasSuffix(")") {
            raw = String(raw.dropFirst("callback(".count).dropLast())
        }
        guard !raw.isEmpty, let cleaned = raw.data(using: .utf8) else { return nil }
        return (try? JSONSerialization.jsonObject(with: cleaned)) as? [String: Any]
    }

    private func parseQqPlaylist(_ item: [String: Any], specialType: Int = 0) -> CloudPlaylist? {
        let id = jsonInt64(item["dissid"] ?? item["tid"] ?? item["content_id"])
        guard id > 0 else { return nil }
        let name = (item["dissname"] as? String)
            ?? (item["diss_name"] as? String)
            ?? (item["title"] as? String)
            ?? ""
        guard !name.isEmpty else { return nil }
        let count = jsonInt(item["songnum"] ?? item["song_cnt"] ?? item["song_count"] ?? item["num0"])
        let art = ((item["imgurl"] as? String)
            ?? (item["diss_cover"] as? String)
            ?? (item["cover"] as? String)
            ?? (item["logo"] as? String)
            ?? (item["picurl"] as? String)
            ?? "").httpsURL
        return CloudPlaylist(
            id: "qq:\(id)",
            title: name,
            subtitle: count > 0 ? "\(count) 首歌曲" : "QQ音乐歌单",
            artworkURL: art,
            provider: .qq,
            trackCount: count,
            specialType: specialType
        )
    }

    private func parseQqAlbum(_ item: [String: Any]) -> CloudAlbum? {
        let mid = (item["albumMid"] as? String)
            ?? (item["albummid"] as? String)
            ?? (item["album_mid"] as? String)
            ?? (item["mid"] as? String)
            ?? ""
        let rawId = jsonInt64(item["albumID"] ?? item["albumid"] ?? item["albumId"] ?? item["id"])
        let title = (item["albumName"] as? String)
            ?? (item["albumname"] as? String)
            ?? (item["album_name"] as? String)
            ?? (item["name"] as? String)
            ?? ""
        guard !title.isEmpty else { return nil }
        let singer = (item["singer"] as? [[String: Any]])?.first
            ?? (item["singers"] as? [[String: Any]])?.first
            ?? (item["singer"] as? [String: Any])
        let artist = (item["singerName"] as? String)
            ?? (item["singername"] as? String)
            ?? (singer?["name"] as? String)
            ?? ""
        var art = ((item["albumPic"] as? String) ?? (item["picUrl"] as? String) ?? (item["pic"] as? String) ?? "").httpsURL
        if art.isEmpty {
            let photoMid = (item["photo"] as? [String: Any])?["pic_mid"] as? String ?? ""
            let m = photoMid.isEmpty ? mid : photoMid
            if !m.isEmpty { art = "https://y.qq.com/music/photo_new/T002R500x500M000\(m).jpg" }
        }
        let key = !mid.isEmpty ? mid : (rawId > 0 ? "\(rawId)" : "")
        guard !key.isEmpty else { return nil }
        return CloudAlbum(
            id: "qq:album:\(key)",
            title: title,
            artist: artist,
            artworkURL: art,
            provider: .qq,
            trackCount: jsonInt(item["totalNum"] ?? item["song_count"] ?? item["songCount"] ?? item["cur_song_num"] ?? item["size"])
        )
    }

    private func parseQqTrack(_ item: [String: Any]) -> Song? {
        let object = (item["songInfo"] as? [String: Any]) ?? item
        let mid = (object["songmid"] as? String) ?? (object["mid"] as? String) ?? ""
        guard !mid.isEmpty else { return nil }
        let title = (object["songname"] as? String)
            ?? (object["name"] as? String)
            ?? (object["title"] as? String)
            ?? ""
        guard !title.isEmpty else { return nil }
        let artists = (object["singer"] as? [[String: Any]] ?? [])
            .compactMap { $0["name"] as? String }
            .joined(separator: " / ")
        let albumObj = object["album"] as? [String: Any]
        let albumMid = (object["albummid"] as? String) ?? (albumObj?["mid"] as? String) ?? ""
        let album = (object["albumname"] as? String) ?? (albumObj?["name"] as? String) ?? ""
        let pic = albumMid.isEmpty ? "" : "https://y.qq.com/music/photo_new/T002R500x500M000\(albumMid).jpg"
        let interval = Int64(jsonInt(object["interval"])) * 1000
        let pay = object["pay"] as? [String: Any]
        let isVip = jsonInt(pay?["payplay"] ?? pay?["pay_play"]) == 1 || jsonInt(object["isvip"]) == 1
        return Song(
            id: "qq:\(mid)",
            trackId: mid,
            title: title,
            artist: artists,
            album: album,
            durationMs: interval,
            artworkURL: pic,
            provider: .qq,
            localFileName: nil,
            isVip: isVip
        )
    }

    private func jsonInt64(_ value: Any?) -> Int64 {
        if let v = value as? Int64 { return v }
        if let v = value as? Int { return Int64(v) }
        if let v = value as? Double { return Int64(v) }
        if let v = value as? NSNumber { return v.int64Value }
        if let v = value as? String { return Int64(v) ?? 0 }
        return 0
    }

    private func jsonInt(_ value: Any?) -> Int { Int(jsonInt64(value)) }

    private func parseNeteaseTrack(_ item: [String: Any]) -> Song? {
        guard let id = item["id"] as? Int64 ?? (item["id"] as? Int).map(Int64.init),
              let name = item["name"] as? String else { return nil }
        let artists = ((item["ar"] ?? item["artists"]) as? [[String: Any]] ?? [])
            .compactMap { $0["name"] as? String }.joined(separator: " / ")
        let albumObj = (item["al"] ?? item["album"]) as? [String: Any]
        let album = albumObj?["name"] as? String ?? ""
        let pic = (albumObj?["picUrl"] as? String ?? "").httpsURL
        let dur = item["dt"] as? Int64 ?? Int64(item["dt"] as? Int ?? item["duration"] as? Int ?? 0)
        let fee = item["fee"] as? Int ?? 0
        return Song(
            id: "netease:\(id)",
            trackId: "\(id)",
            title: name,
            artist: artists,
            album: album,
            durationMs: dur,
            artworkURL: pic,
            provider: .netease,
            localFileName: nil,
            isVip: fee == 1,
            trackNumber: numericInt(item["no"])
        )
    }

    private func numericInt(_ value: Any?) -> Int {
        if let int = value as? Int { return int }
        if let int64 = value as? Int64 { return Int(int64) }
        if let string = value as? String { return Int(string) ?? 0 }
        if let number = value as? NSNumber { return number.intValue }
        return 0
    }

    private func normalizeKuwoArtwork(_ raw: String, prefix: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
            return trimmed.httpsURL
        }
        var clean = trimmed.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if clean.hasPrefix("120/") {
            clean = "500/" + clean.dropFirst(4)
        }
        return prefix + clean
    }

    private func isURLReachable(_ urlString: String) async -> Bool {
        guard let url = URL(string: urlString) else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "HEAD"
        guard let (_, resp) = try? await probeSession.data(for: req),
              let http = resp as? HTTPURLResponse else { return false }
        return (200...299).contains(http.statusCode)
    }

    // MARK: - User Profile, Charts Preview, QQ Home & Smart Source Match

    func fetchNeteaseUserProfile(cookie: String) async -> CloudUserProfile? {
        guard !cookie.isEmpty,
              let url = URL(string: "https://music.163.com/api/nuser/account/get") else { return nil }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let profile = json["profile"] as? [String: Any],
              let uid = profile["userId"] as? Int64 ?? (profile["userId"] as? Int).map(Int64.init),
              let nick = profile["nickname"] as? String else { return nil }
        let avatar = (profile["avatarUrl"] as? String ?? "").httpsURL
        let sig = profile["signature"] as? String ?? ""
        return CloudUserProfile(
            userId: "\(uid)",
            nickname: nick,
            signature: sig,
            avatarURL: avatar,
            provider: .netease
        )
    }

    func fetchNeteaseUserPlaylists(uid: String, cookie: String) async -> [CloudPlaylist] {
        guard !uid.isEmpty,
              let url = URL(string: "https://music.163.com/api/user/playlist?uid=\(uid)&limit=30&offset=0") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["playlist"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            guard let id = item["id"] as? Int64 ?? (item["id"] as? Int).map(Int64.init),
                  let name = item["name"] as? String else { return nil }
            let pic = (item["coverImgUrl"] as? String ?? "").httpsURL
            let count = item["trackCount"] as? Int ?? 0
            let creatorObj = item["creator"] as? [String: Any]
            let creator = creatorObj?["nickname"] as? String ?? "网易云歌单"
            let creatorId = (creatorObj?["userId"] as? Int64).map(String.init)
                ?? (creatorObj?["userId"] as? Int).map(String.init)
                ?? ""
            return CloudPlaylist(
                id: "netease:\(id)",
                title: name,
                subtitle: "\(count) 首 · \(creator)",
                artworkURL: pic,
                provider: .netease,
                trackCount: count,
                specialType: item["specialType"] as? Int ?? 0,
                creatorId: creatorId
            )
        }
    }

    /// 拉取网易云全量榜单元数据（官方封面 + 更新频率），覆盖精选榜与曲风/全球榜。
    func fetchNeteaseToplistMetadata(cookie: String) async -> [String: (artworkURL: String, updateFrequency: String, trackCount: Int)] {
        let endpoints = [
            "https://music.163.com/api/toplist/detail",
            "https://music.163.com/api/toplist"
        ]
        for endpoint in endpoints {
            guard let url = URL(string: endpoint) else { continue }
            var req = URLRequest(url: url)
            req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
            if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
            guard let (data, _) = try? await session.data(for: req),
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let list = json["list"] as? [[String: Any]], !list.isEmpty else { continue }

            var map: [String: (artworkURL: String, updateFrequency: String, trackCount: Int)] = [:]
            for item in list {
                let id = jsonInt64(item["id"])
                guard id > 0 else { continue }
                let art = ((item["coverImgUrl"] as? String) ?? (item["coverUrl"] as? String) ?? "").httpsURL
                let freq = (item["updateFrequency"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let count = jsonInt(item["trackCount"])
                map["netease:\(id)"] = (art, freq, count)
            }
            if !map.isEmpty { return map }
        }
        return [:]
    }

    /// 补齐网易云榜单（含曲风与全球榜）官方封面与更新频率；若官方榜单目录未命中，回退取首曲封面。
    func enrichNeteaseChartCovers(baseCharts: [CloudPlaylist], cookie: String) async -> [CloudPlaylist] {
        let meta = await fetchNeteaseToplistMetadata(cookie: cookie)
        return await withTaskGroup(of: (Int, CloudPlaylist).self) { group in
            for (idx, chart) in baseCharts.enumerated() {
                group.addTask {
                    if let m = meta[chart.id], !m.artworkURL.isEmpty {
                        let subtitle = m.updateFrequency.isEmpty ? chart.subtitle : m.updateFrequency
                        let count = m.trackCount > 0 ? m.trackCount : chart.trackCount
                        return (idx, CloudPlaylist(
                            id: chart.id,
                            title: chart.title,
                            subtitle: subtitle,
                            artworkURL: m.artworkURL,
                            provider: chart.provider,
                            trackCount: count,
                            previewTracks: chart.previewTracks
                        ))
                    }
                    if !chart.artworkURL.isEmpty {
                        return (idx, chart)
                    }
                    let tracks = await self.fetchPlaylistSongs(playlist: chart, cookie: cookie, limit: 3)
                    let fallbackArt = tracks.first(where: { !$0.artworkURL.isEmpty })?.artworkURL ?? ""
                    return (idx, CloudPlaylist(
                        id: chart.id,
                        title: chart.title,
                        subtitle: chart.subtitle,
                        artworkURL: fallbackArt,
                        provider: chart.provider,
                        trackCount: tracks.isEmpty ? chart.trackCount : tracks.count,
                        previewTracks: Array(tracks.prefix(3))
                    ))
                }
            }
            var out = baseCharts
            for await (idx, updated) in group where out.indices.contains(idx) {
                out[idx] = updated
            }
            return out
        }
    }

    func fetchNeteaseChartsWithPreview(baseCharts: [CloudPlaylist], cookie: String) async -> [CloudPlaylist] {
        let meta = await fetchNeteaseToplistMetadata(cookie: cookie)
        return await withTaskGroup(of: (Int, CloudPlaylist).self) { group in
            for (idx, chart) in baseCharts.enumerated() {
                group.addTask {
                    let tracks = await self.fetchPlaylistSongs(playlist: chart, cookie: cookie)
                    let officialMeta = meta[chart.id]
                    let art: String = {
                        if let mArt = officialMeta?.artworkURL, !mArt.isEmpty { return mArt }
                        if !chart.artworkURL.isEmpty { return chart.artworkURL }
                        return tracks.first(where: { !$0.artworkURL.isEmpty })?.artworkURL ?? ""
                    }()
                    let subtitle: String = {
                        if let freq = officialMeta?.updateFrequency, !freq.isEmpty { return freq }
                        return chart.subtitle
                    }()
                    let enriched = CloudPlaylist(
                        id: chart.id,
                        title: chart.title,
                        subtitle: subtitle,
                        artworkURL: art,
                        provider: chart.provider,
                        trackCount: tracks.isEmpty ? chart.trackCount : tracks.count,
                        previewTracks: Array(tracks.prefix(3))
                    )
                    return (idx, enriched)
                }
            }
            var out = baseCharts
            for await (idx, enriched) in group {
                if out.indices.contains(idx) {
                    out[idx] = enriched
                }
            }
            return out
        }
    }

    /// 网易云首页「发现专辑」真实专辑数据（对齐 Android NeteaseApi.discoverAlbums：最新专辑 + 全部新碟分页）。
    func fetchNeteaseDiscoverAlbums(limit: Int = 24, offset: Int = 0, cookie: String) async -> [CloudAlbum] {
        func parseAlbumList(_ rawList: [[String: Any]]) -> [CloudAlbum] {
            rawList.compactMap { item in
                let albumId = jsonInt64(item["id"])
                let title = (item["name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard albumId > 0, !title.isEmpty else { return nil }
                let artist = (item["artist"] as? [String: Any])?["name"] as? String
                    ?? ((item["artists"] as? [[String: Any]])?.compactMap { $0["name"] as? String }.joined(separator: " / "))
                    ?? ""
                let art = ((item["picUrl"] as? String) ?? (item["blurPicUrl"] as? String) ?? "").httpsURL
                guard !art.isEmpty else { return nil }
                return CloudAlbum(
                    id: "netease:\(albumId)",
                    title: title,
                    artist: artist,
                    artworkURL: art,
                    provider: .netease,
                    trackCount: jsonInt(item["size"])
                )
            }
        }

        func fetchAlbumsEndpoint(_ urlString: String) async -> [CloudAlbum] {
            guard let url = URL(string: urlString) else { return [] }
            var req = URLRequest(url: url)
            req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
            if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
            guard let (data, _) = try? await session.data(for: req),
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
            let rows = (json["albums"] as? [[String: Any]])
                ?? (json["monthData"] as? [[String: Any]])
                ?? (json["weekData"] as? [[String: Any]])
                ?? []
            return parseAlbumList(rows)
        }

        async let pagedTask = fetchAlbumsEndpoint("https://music.163.com/api/album/new?area=ALL&limit=\(limit)&offset=\(offset)")
        let newest: [CloudAlbum]
        if offset == 0 {
            newest = await fetchAlbumsEndpoint("https://music.163.com/api/discovery/newAlbum")
        } else {
            newest = []
        }
        let paged = await pagedTask

        var seen = Set<String>()
        var merged: [CloudAlbum] = []
        for album in (newest + paged) {
            if seen.insert(album.id).inserted {
                merged.append(album)
            }
            if merged.count >= limit { break }
        }
        return merged
    }

    // MARK: - QQ 音乐官方接口（1:1 对齐 Android OfficialQqClient / QqMusicApi）

    /// 拉齐 QQ 音乐首页内容：未登录态也会正常拉取公开海报/新歌/热门歌单/新碟/排行榜/推荐歌单，
    /// 仅个人歌单依赖登录态 cookie。
    func fetchQqHome(cookie: String) async -> QqHomePayload {
        async let bannersTask = fetchQqBanners(cookie: cookie)
        async let recommendedTask = fetchQqRecommendedPlaylists(cookie: cookie)
        async let hotTask = fetchQqHotPlaylists(cookie: cookie)
        async let newSongsTask = fetchQqNewSongs(cookie: cookie)
        async let newAlbumsTask = fetchQqNewAlbums(cookie: cookie)
        async let chartsTask = fetchQqCharts(cookie: cookie)

        let recommended = await recommendedTask
        let hot = await hotTask
        let songSeedPlaylists = !recommended.isEmpty ? recommended : hot
        async let recommendedSongsTask = fetchQqRecommendedSongs(playlists: songSeedPlaylists, cookie: cookie)
        var payload = QqHomePayload()
        payload.banners = await bannersTask
        payload.recommendedPlaylists = recommended
        payload.hotPlaylists = hot
        payload.newSongs = await newSongsTask
        payload.newAlbums = await newAlbumsTask
        payload.charts = await chartsTask
        payload.recommendedSongs = await recommendedSongsTask
        return payload
    }

    /// QQ 音乐首页海报（musicu GetFocus，与 Android OfficialQqClient.publicBanners 一致）。
    func fetchQqBanners(cookie: String) async -> [CloudBanner] {
        let resp = await postQqMusicu(
            blocks: ["focus": [
                "module": "music.musicHall.MusicHallPlatform",
                "method": "GetFocus",
                "param": [String: Any]()
            ]],
            cookie: cookie,
            authenticated: false
        )
        guard let focus = resp?["focus"] as? [String: Any],
              let data = focus["data"] as? [String: Any],
              let shelf = data["shelf"] as? [String: Any],
              let niches = shelf["v_niche"] as? [[String: Any]] else { return [] }

        var seen = Set<String>()
        var out: [CloudBanner] = []
        for niche in niches {
            let cards = niche["v_card"] as? [[String: Any]] ?? []
            for card in cards {
                let cover = ((card["cover"] as? String) ?? "").httpsURL
                guard cover.hasPrefix("https://") else { continue }
                let title = (card["title"] as? String) ?? "QQ 音乐"
                let rawTarget = card["id"] as? String ?? "\(jsonInt64(card["id"]))"
                let jumpType = jsonInt(card["jumptype"])
                let albumId = Int64(rawTarget) ?? 0
                let meta = card["miscellany"] as? [String: Any]
                let tag = (meta?["tag"] as? String) ?? ""
                let focusId = jsonInt64(meta?["focusid"])

                var targetId = ""
                var targetType = 0
                var urlString = ""
                if jumpType == 10002, albumId > 0 {
                    targetType = 10002
                    targetId = "\(albumId)"
                } else if jumpType == 3001,
                          let url = URL(string: rawTarget),
                          url.scheme == "https",
                          url.host == "qq.com" || (url.host?.hasSuffix(".qq.com") ?? false) {
                    targetType = 3001
                    urlString = rawTarget
                } else {
                    continue
                }
                guard seen.insert(cover).inserted else { continue }
                out.append(CloudBanner(
                    id: "qqbanner:\(focusId > 0 ? "\(focusId)" : "\(out.count)")",
                    imageURL: cover,
                    typeTitle: tag.isEmpty ? title : tag,
                    targetId: targetId,
                    targetType: targetType,
                    urlString: urlString
                ))
                if out.count >= 12 { return out }
            }
        }
        return out
    }

    /// QQ 音乐个人歌单：我喜欢 + 创建的歌单 + 收藏的歌单（与 Android OfficialQqClient.playlists 一致）。
    func fetchQqUserPlaylists(cookie: String) async -> QqUserPlaylistSections {
        let info = qqCookieInfo(from: cookie)
        guard !info.uin.isEmpty else { return QqUserPlaylistSections() }

        let profileURL = "https://c.y.qq.com/rsc/fcgi-bin/fcg_get_profile_homepage.fcg?cid=205360838&ct=24&cv=4747474&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&userid=0&reqfrom=1&reqtype=0&hostUin=0&loginUin=\(info.uin)"
        let createdURL = "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss?hostuin=\(info.uin)&sin=0&size=200&r=\(Int(Date().timeIntervalSince1970 * 1000))&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0"
        let collectedURL = "https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg?ct=24&cv=4747474&cid=205360956&userid=\(info.uin)&reqtype=3&sin=0&ein=50&format=json"
        async let profile = qqGetJson(profileURL, cookie: cookie)
        async let created = qqGetJson(createdURL, cookie: cookie)
        async let collected = qqGetJson(collectedURL, cookie: cookie)
        var result = QqUserPlaylistSections()

        if let json = await profile,
           let myMusic = qqUserPlaylistItems(in: json, key: "mymusic") {
            result.liked = myMusic.compactMap { item in
                let id = jsonInt64(item["id"])
                guard id > 0 else { return nil }
                let title = (item["title"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "我喜欢的音乐"
                let count = jsonInt(item["num0"])
                return CloudPlaylist(
                    id: "qq:\(id)",
                    title: title,
                    subtitle: "\(count) 首歌曲",
                    artworkURL: ((item["picurl"] as? String) ?? "").httpsURL,
                    provider: .qq,
                    trackCount: count,
                    specialType: 5
                )
            }
        }

        if let json = await created,
           let list = qqUserPlaylistItems(in: json, key: "disslist") {
            result.created = list.compactMap { item in
                let special = jsonInt(item["dirid"]) == 201 ? 5 : 0
                return parseQqPlaylist(item, specialType: special)
            }
        }

        if let json = await collected,
           let list = qqUserPlaylistItems(in: json, key: "cdlist") {
            result.collected = list.compactMap { parseQqPlaylist($0) }
        }

        return result
    }

    private func qqUserPlaylistItems(in json: [String: Any], key: String) -> [[String: Any]]? {
        guard jsonInt(json["code"]) == 0,
              let data = json["data"] as? [String: Any] else { return nil }
        return data[key] as? [[String: Any]]
    }

    /// QQ 音乐推荐歌单（fcg_get_diss_by_tag，与 Android OfficialQqClient.recommendedPlaylists 一致）。
    func fetchQqRecommendedPlaylists(cookie: String) async -> [CloudPlaylist] {
        let url = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg?picmid=1&rnd=\(Int(Date().timeIntervalSince1970 * 1000))&g_tk=5381&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&categoryId=10000000&sortId=5&sin=0&ein=29"
        guard let json = await qqGetJson(url, cookie: cookie),
              jsonInt(json["code"]) == 0,
              let data = json["data"] as? [String: Any],
              let list = data["list"] as? [[String: Any]] else { return [] }
        return list.compactMap { parseQqPlaylist($0) }
    }

    /// QQ 音乐精选热门歌单（musicu get_hot_recommend）。
    func fetchQqHotPlaylists(cookie: String) async -> [CloudPlaylist] {
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "playlist.HotRecommendServer",
                "method": "get_hot_recommend",
                "param": ["cmd": 2, "sin": 0, "num": 12]
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        let data = ((resp?["req_0"] as? [String: Any])?["data"] as? [String: Any])
            ?? ((resp?["recomPlaylist"] as? [String: Any])?["data"] as? [String: Any])
        guard let list = data?["v_hot"] as? [[String: Any]] else { return [] }
        var seen = Set<String>()
        return list.compactMap { item in
            guard let playlist = parseQqPlaylist(item) else { return nil }
            return seen.insert(playlist.id).inserted ? playlist : nil
        }
    }

    /// QQ 音乐新歌速递（musicu newsong.NewSongServer）。
    func fetchQqNewSongs(cookie: String) async -> [Song] {
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "newsong.NewSongServer",
                "method": "get_new_song_info",
                "param": ["type": 5, "num": 30]
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        guard let data = (resp?["req_0"] as? [String: Any])?["data"] as? [String: Any] else { return [] }
        let list = (data["songlist"] as? [[String: Any]]) ?? (data["songList"] as? [[String: Any]]) ?? []
        var seen = Set<String>()
        return list.compactMap { item in
            guard let song = parseQqTrack(item) else { return nil }
            return seen.insert(song.id).inserted ? song : nil
        }
    }

    /// QQ 音乐新碟上架（musicu newalbum.NewAlbumServer）。
    func fetchQqNewAlbums(cookie: String) async -> [CloudAlbum] {
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "newalbum.NewAlbumServer",
                "method": "get_new_album_info",
                "param": ["area": 1, "sin": 0, "num": 12]
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        guard let data = (resp?["req_0"] as? [String: Any])?["data"] as? [String: Any] else { return [] }
        let list = (data["albums"] as? [[String: Any]]) ?? (data["albumlist"] as? [[String: Any]]) ?? []
        var seen = Set<String>()
        return list.compactMap { item in
            guard let album = parseQqAlbum(item) else { return nil }
            return seen.insert(album.id).inserted ? album : nil
        }
    }

    /// QQ 音乐排行榜目录（musicu ToplistInfoServer.GetAll）。
    func fetchQqCharts(cookie: String) async -> [CloudPlaylist] {
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "musicToplist.ToplistInfoServer",
                "method": "GetAll",
                "param": [String: Any]()
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        let data = ((resp?["req_0"] as? [String: Any])?["data"] as? [String: Any])
            ?? ((resp?["topList"] as? [String: Any])?["data"] as? [String: Any])
        guard let groups = data?["group"] as? [[String: Any]] else { return [] }

        var seen = Set<String>()
        var out: [CloudPlaylist] = []
        for group in groups {
            let toplist = group["toplist"] as? [[String: Any]] ?? []
            for item in toplist {
                let topId = jsonInt(item["topId"] ?? item["topIdNew"])
                let title = (item["title"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                    ?? (item["musichallTitle"] as? String)
                    ?? ""
                guard topId > 0, !title.isEmpty else { continue }
                let art = ((item["frontPicUrl"] as? String)
                    ?? (item["mbFrontPicUrl"] as? String)
                    ?? (item["mbHeadPicUrl"] as? String)
                    ?? (item["headPicUrl"] as? String)
                    ?? "").httpsURL
                let subtitle = (item["updateTips"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                    ?? (item["titleDetail"] as? String)
                    ?? "QQ音乐排行榜"
                let id = "qqchart:\(topId)"
                guard seen.insert(id).inserted else { continue }
                out.append(CloudPlaylist(id: id, title: title, subtitle: subtitle, artworkURL: art, provider: .qq, trackCount: 100))
                if out.count >= 10 { return out }
            }
        }
        return out
    }

    /// QQ 音乐榜单曲目（musicu ToplistInfoServer.GetDetail）。
    func fetchQqChartSongs(topId: Int, cookie: String) async -> [Song] {
        guard topId > 0 else { return [] }
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "musicToplist.ToplistInfoServer",
                "method": "GetDetail",
                "param": ["topId": topId, "offset": 0, "num": 100, "period": ""]
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        guard let data = (resp?["req_0"] as? [String: Any])?["data"] as? [String: Any] else { return [] }
        let list = (data["songInfoList"] as? [[String: Any]])
            ?? ((data["data"] as? [String: Any])?["song"] as? [[String: Any]])
            ?? (data["songlist"] as? [[String: Any]])
            ?? []
        var seen = Set<String>()
        return list.compactMap { item in
            guard let song = parseQqTrack(item) else { return nil }
            return seen.insert(song.id).inserted ? song : nil
        }
    }

    /// QQ 音乐歌单曲目：优先 musicu uniform_get_Dissinfo，失败回退 fcg_ucc_getcdinfo_byids_cp。
    func fetchQqPlaylistSongs(id: String, cookie: String) async -> [Song] {
        guard let numeric = Int64(id), numeric > 0 else { return [] }
        let info = qqCookieInfo(from: cookie)
        let effUin = Int64(info.uin) ?? 0
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "music.srfDissInfo.aiDissInfo",
                "method": "uniform_get_Dissinfo",
                "param": [
                    "disstid": numeric,
                    "login_uin": effUin,
                    "tag": 1,
                    "userinfo": 1,
                    "song_begin": 0,
                    "song_num": 100
                ]
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        if let data = (resp?["req_0"] as? [String: Any])?["data"] as? [String: Any],
           let list = data["songlist"] as? [[String: Any]], !list.isEmpty {
            var seen = Set<String>()
            let songs = list.compactMap { item -> Song? in
                guard let song = parseQqTrack(item) else { return nil }
                return seen.insert(song.id).inserted ? song : nil
            }
            if !songs.isEmpty { return songs }
        }

        let url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&new_format=1&disstid=\(numeric)&format=json&inCharset=utf8&outCharset=utf-8&platform=yqq.json&needNewCode=0"
        guard let json = await qqGetJson(url, cookie: cookie),
              let cd = (json["cdlist"] as? [[String: Any]])?.first,
              let list = cd["songlist"] as? [[String: Any]] else { return [] }
        var seen = Set<String>()
        return list.compactMap { item in
            guard let song = parseQqTrack(item) else { return nil }
            return seen.insert(song.id).inserted ? song : nil
        }
    }

    /// QQ 音乐专辑曲目（musicu AlbumSongList.GetAlbumSongList）。
    func fetchQqAlbumSongs(albumKey: String, cookie: String) async -> [Song] {
        guard !albumKey.isEmpty else { return [] }
        var param: [String: Any] = ["begin": 0, "num": 100, "order": 2]
        if let id = Int64(albumKey), id > 0 {
            param["albumId"] = id
        } else {
            param["albumMid"] = albumKey
        }
        let resp = await postQqMusicu(
            blocks: ["req_0": [
                "module": "music.musichallAlbum.AlbumSongList",
                "method": "GetAlbumSongList",
                "param": param
            ]],
            cookie: cookie,
            authenticated: !cookie.isEmpty
        )
        guard let data = (resp?["req_0"] as? [String: Any])?["data"] as? [String: Any] else { return [] }
        let list = (data["songList"] as? [[String: Any]])
            ?? (data["songlist"] as? [[String: Any]])
            ?? (data["list"] as? [[String: Any]])
            ?? []
        var seen = Set<String>()
        return list.compactMap { item in
            guard let song = parseQqTrack(item) else { return nil }
            return seen.insert(song.id).inserted ? song : nil
        }
    }

    /// 与 Android QqHomePage 一致：取推荐歌单前 3 个的曲目拼成推荐单曲。
    private func fetchQqRecommendedSongs(playlists: [CloudPlaylist], cookie: String) async -> [Song] {
        guard !playlists.isEmpty else { return [] }
        let chosen = Array(playlists.shuffled().prefix(3))
        return await withTaskGroup(of: [Song].self) { group in
            for playlist in chosen {
                let rawId = playlist.id.replacingOccurrences(of: "qq:", with: "")
                group.addTask { await self.fetchQqPlaylistSongs(id: rawId, cookie: cookie) }
            }
            var seen = Set<String>()
            var out: [Song] = []
            for await songs in group {
                for song in songs where seen.insert(song.id).inserted {
                    out.append(song)
                    if out.count >= 18 { break }
                }
                if out.count >= 18 { break }
            }
            return out
        }
    }

    // MARK: - 云端「通用」服务端真实数据（对齐 Android NeteaseApi）

    func fetchNeteaseCloudLibrary(uid: String, likedPlaylist: CloudPlaylist?, cookie: String) async -> NeteaseCloudLibraryPayload {
        guard !cookie.isEmpty else { return NeteaseCloudLibraryPayload() }
        async let albumsTask = fetchNeteaseSubscribedAlbums(cookie: cookie)
        async let artistsTask = fetchNeteaseFollowedArtists(cookie: cookie)
        async let likedIdsTask = fetchNeteaseLikedSongIds(uid: uid, cookie: cookie)

        var payload = NeteaseCloudLibraryPayload()
        if let likedPlaylist {
            let songs = await fetchNeteaseLikedSongs(playlist: likedPlaylist, cookie: cookie)
            if !songs.isEmpty || likedPlaylist.trackCount == 0 {
                payload.likedSongs = songs
                payload.likedSongsLoaded = true
            }
            payload.likedCount = likedPlaylist.trackCount > 0 ? likedPlaylist.trackCount : songs.count
        }
        let likedIdsRes = await likedIdsTask
        if likedIdsRes.loaded {
            payload.likedIds = likedIdsRes.ids
            payload.likedIdsLoaded = true
            if payload.likedCount == 0 {
                payload.likedCount = likedIdsRes.ids.count
            }
        } else if payload.likedSongsLoaded {
            payload.likedIds = Set(payload.likedSongs.map(\.id))
        }
        payload.albums = await albumsTask
        payload.artists = await artistsTask
        return payload
    }

    /// 网易云「我喜欢的音乐」全部曲目（playlist/detail，n=1000）。
    func fetchNeteaseLikedSongs(playlist: CloudPlaylist, cookie: String) async -> [Song] {
        let rawId = playlist.id.replacingOccurrences(of: "netease:", with: "")
        return await fetchNeteasePlaylistSongs(rawId: rawId, cookie: cookie, limit: 1000)
    }

    /// 网易云当前账号红心歌曲 ID 全量列表（与 Android OfficialNeteaseClient likelist 对齐）。
    func fetchNeteaseLikedSongIds(uid: String, cookie: String) async -> (ids: Set<String>, loaded: Bool) {
        guard !uid.isEmpty, !cookie.isEmpty else { return ([], false) }
        if let json = await postNeteaseEapi(
            path: "/api/song/like/get",
            payload: ["uid": uid],
            cookie: cookie
        ), let rawIds = json["ids"] as? [Any] {
            let parsed = Set(rawIds.compactMap { item -> String? in
                let id = jsonInt64(item)
                return id > 0 ? "netease:\(id)" : nil
            })
            return (parsed, true)
        }
        // 降级直连 /api/song/like/get
        guard let url = URL(string: "https://music.163.com/api/song/like/get?uid=\(uid)") else {
            return ([], false)
        }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(sanitizedNeteaseCookie(cookie), forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (json["code"] as? Int ?? 200) == 200,
              let rawIds = json["ids"] as? [Any] else {
            return ([], false)
        }
        let parsed = Set(rawIds.compactMap { item -> String? in
            let id = jsonInt64(item)
            return id > 0 ? "netease:\(id)" : nil
        })
        return (parsed, true)
    }

    /// 网易云官方红心/取消红心同步接口（与 Android OfficialNeteaseClient like 对齐）。
    @discardableResult
    func setNeteaseSongLiked(trackId: String, like: Bool, cookie: String) async -> Bool {
        guard !trackId.isEmpty, !cookie.isEmpty else { return false }
        let payload: [String: Any] = [
            "trackId": trackId,
            "like": like,
            "alg": "itembased",
            "time": "3"
        ]
        if let json = await postNeteaseEapi(
            path: "/api/radio/like",
            payload: payload,
            cookie: cookie
        ), (json["code"] as? Int ?? -1) == 200 {
            return true
        }
        // 降级直连 /api/radio/like
        guard let url = URL(string: "https://music.163.com/api/radio/like?trackId=\(trackId)&like=\(like ? "true" : "false")&alg=itembased&time=3") else {
            return false
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(sanitizedNeteaseCookie(cookie), forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return false
        }
        return (json["code"] as? Int ?? -1) == 200
    }

    /// 网易云官方听歌排行（/api/v1/play/record，对齐 Android OfficialNeteaseClient user/record）。
    /// - Parameters:
    ///   - week: true 返回最近一周（weekData），false 返回累计（allData）。
    ///   - Returns: 失败返回 nil；成功即使无记录也返回数组（以区分网络失败与空排行）。
    func fetchNeteaseListeningRank(uid: String, week: Bool, cookie: String) async -> [ListeningRankItem]? {
        guard !uid.isEmpty, !cookie.isEmpty else { return nil }
        let type = week ? 1 : 0
        if let json = await postNeteaseEapi(
            path: "/api/v1/play/record",
            payload: ["uid": uid, "type": type],
            cookie: cookie
        ), let parsed = parseNeteaseListeningRank(json, week: week) {
            return parsed
        }
        // 降级直连 /api/v1/play/record
        guard let url = URL(string: "https://music.163.com/api/v1/play/record") else { return nil }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = "uid=\(uid)&type=\(type)".data(using: .utf8)
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(sanitizedNeteaseCookie(cookie), forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (json["code"] as? Int ?? 200) == 200 else {
            return nil
        }
        return parseNeteaseListeningRank(json, week: week)
    }

    private func parseNeteaseListeningRank(_ json: [String: Any], week: Bool) -> [ListeningRankItem]? {
        let key = week ? "weekData" : "allData"
        let rows: [[String: Any]]
        if let direct = json[key] as? [[String: Any]] {
            rows = direct
        } else if let dataObj = json["data"] as? [String: Any], let nested = dataObj[key] as? [[String: Any]] {
            rows = nested
        } else if json[key] != nil {
            rows = []
        } else {
            return nil
        }
        var seen = Set<String>()
        var out: [ListeningRankItem] = []
        for row in rows {
            guard let songObj = row["song"] as? [String: Any],
                  let song = parseNeteaseTrack(songObj) else { continue }
            let count = max(0, jsonInt(row["playCount"]) > 0 ? jsonInt(row["playCount"]) : jsonInt(row["playedCount"]))
            if seen.insert(song.id).inserted {
                out.append(ListeningRankItem(song: song, playCount: count))
            }
        }
        return out
    }

    // MARK: - 网易云 EAPI 请求辅助

    private func parseCookieMap(_ cookie: String) -> [String: String] {
        var map: [String: String] = [:]
        for part in cookie.split(separator: ";") {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let eq = trimmed.firstIndex(of: "=") else { continue }
            let key = String(trimmed[..<eq]).trimmingCharacters(in: .whitespaces)
            let val = String(trimmed[trimmed.index(after: eq)...]).trimmingCharacters(in: .whitespaces)
            if !key.isEmpty && !val.isEmpty {
                map[key] = val
            }
        }
        // 已登录 MUSIC_U 会话不混发匿名 MUSIC_A（对齐 Android OfficialNeteaseClient）。
        if let musicU = map["MUSIC_U"], !musicU.isEmpty {
            map.removeValue(forKey: "MUSIC_A")
        }
        return map
    }

    private func sanitizedNeteaseCookie(_ cookie: String) -> String {
        let map = parseCookieMap(cookie)
        guard !map.isEmpty else { return cookie }
        return map.map { "\($0.key)=\($0.value)" }.joined(separator: "; ")
    }

    private func postNeteaseEapi(path: String, payload: [String: Any], cookie: String) async -> [String: Any]? {
        var cookies = parseCookieMap(cookie)
        let csrf = cookies["__csrf"] ?? ""
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let reqCounter = Int.random(in: 1000...9999)
        var header: [String: Any] = [
            "osver": "Microsoft-Windows-10-Professional-build-19045-64bit",
            "deviceId": "CLIOIOSDEVICE0000000000000000000",
            "os": "pc",
            "appver": "3.1.17.204416",
            "versioncode": "140",
            "buildver": "\(nowMs / 1000)",
            "resolution": "1920x1080",
            "__csrf": csrf,
            "channel": "netease",
            "requestId": "\(nowMs)_\(reqCounter)"
        ]
        if let musicU = cookies["MUSIC_U"] { header["MUSIC_U"] = musicU }
        if let nmtid = cookies["NMTID"] { header["NMTID"] = nmtid }

        var bodyObj = payload
        bodyObj["csrf_token"] = csrf
        bodyObj["e_r"] = false
        bodyObj["header"] = header

        guard let jsonData = try? JSONSerialization.data(withJSONObject: bodyObj),
              let jsonText = String(data: jsonData, encoding: .utf8),
              let encryptedHex = encryptNeteaseEapi(path: path, text: jsonText) else {
            return nil
        }

        let eapiPath = path.replacingOccurrences(of: "/api/", with: "/eapi/")
        guard let url = URL(string: "https://interfacepc.music.163.com\(eapiPath)") else { return nil }

        cookies["__remember_me"] = "true"
        cookies["os"] = "pc"
        cookies["appver"] = "3.1.17.204416"
        cookies["channel"] = "netease"

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = "params=\(encryptedHex)".data(using: .utf8)
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Safari/537.36 Chrome/91.0.4472.164 NeteaseMusicDesktop/3.1.29.205117", forHTTPHeaderField: "User-Agent")
        req.setValue(cookies.map { "\($0.key)=\($0.value)" }.joined(separator: "; "), forHTTPHeaderField: "Cookie")

        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse,
              (200...299).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (json["code"] as? Int ?? 200) == 200 else {
            return nil
        }
        return json
    }

    private func encryptNeteaseEapi(path: String, text: String) -> String? {
        let digestInput = Data("nobody\(path)use\(text)md5forencrypt".utf8)
        let md5Hex = Insecure.MD5.hash(data: digestInput).map { String(format: "%02x", $0) }.joined()
        let plain = Data("\(path)-36cd479b6b5-\(text)-36cd479b6b5-\(md5Hex)".utf8)
        let key = Data("e82ckenh8dichen8".utf8)

        let outCapacity = plain.count + kCCBlockSizeAES128
        var outBytes = [UInt8](repeating: 0, count: outCapacity)
        var outLength: Int = 0
        let status: CCCryptorStatus = key.withUnsafeBytes { keyBuf in
            plain.withUnsafeBytes { dataBuf in
                CCCrypt(
                    CCOperation(kCCEncrypt),
                    CCAlgorithm(kCCAlgorithmAES),
                    CCOptions(kCCOptionPKCS7Padding | kCCOptionECBMode),
                    keyBuf.baseAddress,
                    key.count,
                    nil,
                    dataBuf.baseAddress,
                    plain.count,
                    &outBytes,
                    outCapacity,
                    &outLength
                )
            }
        }
        guard status == kCCSuccess else { return nil }
        return outBytes.prefix(outLength).map { String(format: "%02X", $0) }.joined()
    }

    /// 网易云收藏专辑（album/sublist，limit=50）。
    func fetchNeteaseSubscribedAlbums(cookie: String) async -> [CloudAlbum] {
        guard !cookie.isEmpty,
              let url = URL(string: "https://music.163.com/api/album/sublist?limit=50&offset=0&total=true") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            let albumId = jsonInt64(item["id"])
            let title = (item["name"] as? String) ?? ""
            guard albumId > 0, !title.isEmpty else { return nil }
            let artist = (item["artist"] as? [String: Any])?["name"] as? String
                ?? ((item["artists"] as? [[String: Any]])?.first?["name"] as? String)
                ?? ""
            let art = ((item["picUrl"] as? String) ?? "").httpsURL
            return CloudAlbum(
                id: "netease:\(albumId)",
                title: title,
                artist: artist,
                artworkURL: art,
                provider: .netease,
                trackCount: jsonInt(item["size"])
            )
        }
    }

    /// 网易云关注艺人（artist/sublist，limit=100）。
    func fetchNeteaseFollowedArtists(cookie: String) async -> [CloudArtist] {
        guard !cookie.isEmpty,
              let url = URL(string: "https://music.163.com/api/artist/sublist?limit=100&offset=0") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { item in
            let artistId = jsonInt64(item["id"])
            let name = (item["name"] as? String) ?? ""
            guard artistId > 0, !name.isEmpty else { return nil }
            return CloudArtist(
                id: "netease:\(artistId)",
                name: name,
                artworkURL: ((item["picUrl"] as? String) ?? "").httpsURL,
                provider: .netease
            )
        }
    }

    func fetchNeteaseAlbumSongs(albumId: String, cookie: String) async -> [Song] {
        guard !albumId.isEmpty,
              let url = URL(string: "https://music.163.com/api/v1/album/\(albumId)") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let songs = json["songs"] as? [[String: Any]] else { return [] }
        let albumObj = json["album"] as? [String: Any]
        let fallbackArt = ((albumObj?["picUrl"] as? String) ?? (albumObj?["blurPicUrl"] as? String) ?? "").httpsURL
        let fallbackAlbumName = albumObj?["name"] as? String ?? ""
        return songs.compactMap { raw in
            guard let track = parseNeteaseTrack(raw) else { return nil }
            if !track.artworkURL.isEmpty && !track.album.isEmpty {
                return track
            }
            return Song(
                id: track.id,
                trackId: track.trackId,
                title: track.title,
                artist: track.artist,
                album: track.album.isEmpty ? fallbackAlbumName : track.album,
                durationMs: track.durationMs,
                artworkURL: track.artworkURL.isEmpty ? fallbackArt : track.artworkURL,
                provider: track.provider,
                localFileName: track.localFileName,
                isVip: track.isVip,
                addedAt: track.addedAt,
                trackNumber: track.trackNumber
            )
        }
    }

    func fetchNeteaseArtistSongs(artistId: String, cookie: String) async -> [Song] {
        guard !artistId.isEmpty,
              let url = URL(string: "https://music.163.com/api/v1/artist/songs?id=\(artistId)&limit=100&offset=0&order=hot") else { return [] }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let songs = json["songs"] as? [[String: Any]] else { return [] }
        return songs.compactMap(parseNeteaseTrack)
    }

    /// 统一专辑曲目入口：按 provider 走对应平台接口。
    func fetchAlbumSongs(album: CloudAlbum, cookieNetease: String, cookieQq: String) async -> [Song] {
        switch album.provider {
        case .netease:
            return await fetchNeteaseAlbumSongs(albumId: album.id.replacingOccurrences(of: "netease:", with: ""), cookie: cookieNetease)
        case .qq:
            return await fetchQqAlbumSongs(albumKey: album.id.replacingOccurrences(of: "qq:album:", with: ""), cookie: cookieQq)
        default:
            return []
        }
    }

    func fetchArtistSongs(artist: CloudArtist, cookieNetease: String) async -> [Song] {
        guard artist.provider == .netease else { return [] }
        return await fetchNeteaseArtistSongs(artistId: artist.id.replacingOccurrences(of: "netease:", with: ""), cookie: cookieNetease)
    }

    func smartMatchAlternateSource(song: Song, cookieNetease: String, cookieQq: String) async -> Song? {
        let query = "\(song.title) \(song.artist)"
        let candidates: [MusicProviderKind] = [.netease, .qq, .kuwo, .kugou].filter { $0 != song.provider }
        for provider in candidates {
            let scope: SearchScope
            switch provider {
            case .netease: scope = .netease
            case .qq: scope = .qq
            case .kuwo: scope = .kuwo
            case .kugou: scope = .kugou
            case .local: continue
            }
            let hits = await search(query: query, scope: scope, cookieNetease: cookieNetease, cookieQq: cookieQq)
            if let match = hits.first(where: { $0.title.localizedCaseInsensitiveContains(song.title) }) ?? hits.first {
                return match
            }
        }
        return nil
    }

    func scrobbleNeteasePlay(song: Song, cookie: String) async {
        guard song.provider == .netease, !cookie.isEmpty,
              let url = URL(string: "https://music.163.com/api/feedback/weblog") else { return }
        let logs: [[String: Any]] = [[
            "action": "play",
            "json": [
                "type": "song",
                "wifi": 0,
                "download": 0,
                "id": Int64(song.trackId) ?? 0,
                "time": max(1, Int(song.durationMs / 1000)),
                "end": "playend"
            ]
        ]]
        guard let logData = try? JSONSerialization.data(withJSONObject: logs),
              let logStr = String(data: logData, encoding: .utf8),
              let encodedLogs = logStr.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) else { return }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.httpBody = "logs=\(encodedLogs)".data(using: .utf8)
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        _ = try? await session.data(for: req)
    }

    // MARK: - 歌曲评论（只读列表 + 分页）

    /// 拉取网易云歌曲评论。`offset = 0` 时同时返回热门评论。
    func fetchNeteaseComments(songId: String, offset: Int, limit: Int = 20) async -> SongCommentsPage? {
        guard !songId.isEmpty,
              let url = URL(string: "https://music.163.com/api/v1/resource/comments/R_SO_4_\(songId)?limit=\(limit)&offset=\(max(0, offset))") else {
            return nil
        }
        var req = URLRequest(url: url)
        req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15", forHTTPHeaderField: "User-Agent")
        guard let (data, _) = try? await session.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }

        let hotRaw = offset == 0 ? (json["hotComments"] as? [[String: Any]] ?? []) : []
        let hot = hotRaw.compactMap { parseComment($0, isHot: true) }
        let comments = (json["comments"] as? [[String: Any]] ?? []).compactMap { parseComment($0, isHot: false) }
        let total = json["total"] as? Int ?? 0
        let more = (json["more"] as? Bool) ?? (offset + comments.count < total)
        return SongCommentsPage(hot: hot, comments: comments, total: total, hasMore: more)
    }

    /// 把任意平台曲目解析到网易云歌曲 id：网易云直接用 trackId，其他平台用「歌名 + 歌手」搜索匹配。
    func resolveNeteaseSongId(for song: Song, cookie: String = "") async -> String? {
        if song.provider == .netease, !song.trackId.isEmpty {
            return song.trackId
        }
        let results = await searchNetease(
            query: "\(song.title) \(song.artist)",
            cookie: cookie,
            limit: 8
        )
        guard !results.isEmpty else { return nil }
        let normalized: (String) -> String = { value in
            value.lowercased().replacingOccurrences(of: " ", with: "")
        }
        let title = normalized(song.title)
        let exact = results.first { normalized($0.title) == title }
        return (exact ?? results.first)?.trackId
    }

    private func parseComment(_ item: [String: Any], isHot: Bool) -> SongComment? {
        guard let commentId = item["commentId"] as? Int64 ?? (item["commentId"] as? Int).map(Int64.init) else {
            return nil
        }
        let content = (item["content"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !content.isEmpty else { return nil }
        let user = item["user"] as? [String: Any]
        let nickname = user?["nickname"] as? String ?? "网易云用户"
        let avatar = (user?["avatarUrl"] as? String ?? "").httpsURL
        let liked = item["likedCount"] as? Int ?? 0
        let time = item["time"] as? Int64 ?? (item["time"] as? Int).map(Int64.init) ?? 0

        var replyTo: String?
        if let replies = item["beReplied"] as? [[String: Any]], let first = replies.first {
            let replyUser = (first["user"] as? [String: Any])?["nickname"] as? String ?? "用户"
            let replyContent = (first["content"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if !replyContent.isEmpty {
                replyTo = "回复 @\(replyUser)：\(replyContent)"
            }
        }
        return SongComment(
            id: "\(commentId)",
            nickname: nickname,
            avatarURL: avatar,
            content: content,
            likedCount: liked,
            timeMs: time,
            replyTo: replyTo,
            isHot: isHot
        )
    }

    private func isPlayableAudioURL(_ urlString: String) async -> Bool {
        guard let url = URL(string: urlString) else { return false }
        var req = URLRequest(url: url)
        req.setValue("bytes=0-0", forHTTPHeaderField: "Range")
        guard let (_, resp) = try? await probeSession.data(for: req),
              let http = resp as? HTTPURLResponse,
              (200...299).contains(http.statusCode) else { return false }
        let ct = (http.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased()
        return !ct.hasPrefix("text/html") && !ct.hasPrefix("application/json") && !ct.hasPrefix("text/plain")
    }
}

private extension String {
    var httpsURL: String {
        hasPrefix("http://") ? "https://" + dropFirst(7) : self
    }

    var kuwoDecoded: String {
        let plusFixed = replacingOccurrences(of: "+", with: "%2B")
        let decoded = plusFixed.removingPercentEncoding ?? self
        return decoded
            .decodingLiteralUnicodeEscapes
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            // 酷我用 ### 分隔多位艺人，直接展示会出现难看的井号。
            .replacingOccurrences(of: "###", with: " / ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 酷我接口偶尔返回双重转义的字面量 `&`（而非 JSON 已解码的 &）。
    /// 这里统一解码所有 `\uXXXX`，兼容一层或多层反斜杠。
    var decodingLiteralUnicodeEscapes: String {
        guard contains("\\u") else { return self }
        let pattern = #"\\+u([0-9a-fA-F]{4})"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return self }
        let ns = self as NSString
        let matches = regex.matches(in: self, range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return self }
        var result = self
        for match in matches.reversed() {
            guard let code = UInt32(ns.substring(with: match.range(at: 1)), radix: 16),
                  let scalar = Unicode.Scalar(code),
                  let range = Range(match.range, in: result) else { continue }
            result.replaceSubrange(range, with: String(Character(scalar)))
        }
        return result
    }
}
