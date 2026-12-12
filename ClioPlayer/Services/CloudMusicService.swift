import Foundation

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

    func fetchPlaylistSongs(playlist: CloudPlaylist, cookie: String) async -> [Song] {
        guard playlist.provider == .netease else { return [] }
        let rawId = playlist.id.replacingOccurrences(of: "netease:", with: "")
        guard let url = URL(string: "https://music.163.com/api/v6/playlist/detail?id=\(rawId)&n=100") else { return [] }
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
            async let ne = enabledSources.netease ? searchNetease(query: trimmed, cookie: cookieNetease, limit: 8) : []
            async let qq = enabledSources.qq ? searchQq(query: trimmed, cookie: cookieQq, limit: 8) : []
            async let kw = enabledSources.kuwo ? searchKuwo(query: trimmed, limit: 8) : []
            async let kg = enabledSources.kugou ? searchKugou(query: trimmed, limit: 8) : []
            let results = await [ne, qq, kw, kg]
            return results.flatMap { $0 }
        }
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
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://mobilesearch.kugou.com/api/v3/search/song?keyword=\(encoded)&page=1&pagesize=\(limit)&showtype=1") else { return [] }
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
            let creator = (item["creator"] as? [String: Any])?["nickname"] as? String ?? "网易云歌单"
            return CloudPlaylist(
                id: "netease:\(id)",
                title: name,
                subtitle: "\(count) 首 · \(creator)",
                artworkURL: pic,
                provider: .netease,
                trackCount: count
            )
        }
    }

    func fetchNeteaseChartsWithPreview(baseCharts: [CloudPlaylist], cookie: String) async -> [CloudPlaylist] {
        await withTaskGroup(of: (Int, CloudPlaylist).self) { group in
            for (idx, chart) in baseCharts.enumerated() {
                group.addTask {
                    let tracks = await self.fetchPlaylistSongs(playlist: chart, cookie: cookie)
                    var enriched = chart
                    enriched.previewTracks = Array(tracks.prefix(3))
                    if enriched.artworkURL.isEmpty, let firstArt = tracks.first?.artworkURL, !firstArt.isEmpty {
                        enriched = CloudPlaylist(
                            id: enriched.id,
                            title: enriched.title,
                            subtitle: enriched.subtitle,
                            artworkURL: firstArt,
                            provider: enriched.provider,
                            trackCount: tracks.count,
                            previewTracks: Array(tracks.prefix(3))
                        )
                    }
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

    func fetchQqHome(cookie: String) async -> (songs: [Song], newSongs: [Song]) {
        async let hot = searchQq(query: "热歌榜", cookie: cookie, limit: 15)
        async let fresh = searchQq(query: "新歌", cookie: cookie, limit: 12)
        return await (hot, fresh)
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
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
