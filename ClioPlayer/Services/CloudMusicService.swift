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

    // MARK: - Home Data

    func fetchNeteaseHome(cookie: String) async -> (playlists: [CloudPlaylist], newSongs: [Song]) {
        async let playlistsTask = fetchNeteaseRecommendedPlaylists(cookie: cookie)
        async let songsTask = fetchNeteaseNewSongs(cookie: cookie)
        return await (playlistsTask, songsTask)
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
                isVip: fee == 1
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
                localFileName: nil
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
                isVip: isVip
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
                localFileName: nil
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
                                localFileName: nil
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
                localFileName: nil
            )
        }
    }

    // MARK: - Stream Resolution with Fast Auto-Fallback

    func resolvePlayableStream(
        for song: Song,
        requestedQuality: StreamQuality,
        neteaseCookie: String
    ) async -> (url: URL, actualQuality: StreamQuality, sourceLabel: String)? {
        if song.isLocal {
            if let fileURL = LocalLibraryManager.shared.localFileURL(for: song) {
                return (fileURL, .lossless, "本地文件")
            }
            return nil
        }

        let ladder = StreamQuality.fallbackLadder(from: requestedQuality)

        // 1. 优先走已导入的自定义 LX 音源（按 lxQuality 严格去重，最多试 3 档，秒级返回不额外阻塞探活）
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

            for q in tryList {
                if let lxUrl = await LxSourceEngine.shared.resolveStreamURL(song: song, quality: q),
                   let parsed = URL(string: lxUrl.httpsURL) {
                    return (parsed, q, "LX 音源")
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
                   let parsed = URL(string: neUrl) {
                    LxSourceEngine.shared.appendLog("网易云直连成功 [\(q.displayName)] \(song.title)")
                    return (parsed, q, "网易云直连")
                }
            }
        }

        if song.provider == .kuwo,
           let kwUrl = await resolveKuwoPublic(rid: song.trackId),
           let parsed = URL(string: kwUrl) {
            LxSourceEngine.shared.appendLog("酷我公开源成功 \(song.title)")
            return (parsed, .standard, "酷我公开源")
        }

        // 3. 并发跨平台快速兜底（同时搜其他平台，不再串行干等）
        let fallbackProviders: [SearchScope] = [.netease, .qq, .kuwo].filter { $0.rawValue != song.provider.rawValue }
        let query = "\(song.title) \(song.artist)"
        let crossCandidates: [Song] = await withTaskGroup(of: Song?.self) { group in
            for scope in fallbackProviders {
                group.addTask {
                    let hits = await self.search(query: query, scope: scope, cookieNetease: neteaseCookie, cookieQq: "")
                    return hits.first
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
               let parsed = URL(string: lxUrl.httpsURL) {
                return (parsed, .exhigh, "LX 跨平台")
            }
            if match.provider == .netease,
               let neUrl = await resolveNeteaseDirect(trackId: match.trackId, quality: .exhigh, cookie: neteaseCookie),
               let parsed = URL(string: neUrl) {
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
        return streamUrl.httpsURL
    }

    private func resolveKuwoPublic(rid: String) async -> String? {
        let clean = rid.hasPrefix("MUSIC_") ? rid : "MUSIC_\(rid)"
        guard let url = URL(string: "https://antiserver.kuwo.cn/anti.s?type=convert_url&format=mp3&response=url&rid=\(clean)") else { return nil }
        var req = URLRequest(url: url)
        req.setValue("https://www.kuwo.cn/", forHTTPHeaderField: "Referer")
        guard let (data, _) = try? await session.data(for: req),
              let body = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
              body.hasPrefix("http") else { return nil }
        return body.httpsURL
    }

    // MARK: - Lyrics (全平台：网易云 YRC 逐字 + QQ 音乐原生歌词 + 跨平台同名精准兜底)

    func fetchLyrics(for song: Song) async -> [LyricLine] {
        // 1. 网易云音乐：直接按 trackId 拉取 YRC 逐字 + LRC + 翻译
        if song.provider == .netease {
            let lines = await fetchNeteaseLyrics(trackId: song.trackId)
            if !lines.isEmpty { return lines }
        }

        // 2. QQ 音乐：优先调用 QQ 官方歌词接口，失败时自动跨平台匹配网易云逐字歌词
        if song.provider == .qq {
            let qqLines = await fetchQqLyrics(songMid: song.trackId)
            if !qqLines.isEmpty { return qqLines }
        }

        // 3. 跨平台精准匹配兜底（QQ 音乐无歌词或本地/第三方音源曲目）
        let keyword = [song.title, song.artist]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        guard !keyword.isEmpty else { return [] }
        let candidates = await searchNetease(query: keyword, cookie: "", limit: 8)
        if let best = bestLyricMatch(for: song, in: candidates) {
            return await fetchNeteaseLyrics(trackId: best.trackId)
        }
        return []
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
            let timeMs = (min * 60 + sec) * 1000 + ms
            let text = ns.substring(with: match.range(at: 4)).trimmingCharacters(in: .whitespaces)
            if !text.isEmpty {
                rawLines.append((timeMs, text, closestTranslation(for: timeMs, in: transMap)))
            }
        }
        rawLines.sort { $0.0 < $1.0 }
        return rawLines.enumerated().map { idx, item in
            let nextTime = idx + 1 < rawLines.count ? rawLines[idx + 1].0 : (item.0 + 4000)
            let dur = max(600, nextTime - item.0)
            let synthesizedWords = synthesizeWords(for: item.1, startMs: item.0, durationMs: dur)
            return LyricLine(timeMs: item.0, durationMs: dur, text: item.1, translation: item.2, words: synthesizedWords)
        }
    }

    /// 为仅含 LRC 行时间戳的歌词按字/词权重合成流畅的逐字卡拉 OK 时间轴
    private func synthesizeWords(for text: String, startMs: Int64, durationMs: Int64) -> [LyricWord] {
        guard !text.isEmpty else { return [] }
        // 拆分为中文单字或英文词组（保留空格与标点）
        var tokens: [String] = []
        var buffer = ""
        for ch in text {
            if ch.isASCII && (ch.isLetter || ch.isNumber || ch == "'") {
                buffer.append(ch)
            } else {
                if !buffer.isEmpty {
                    tokens.append(buffer)
                    buffer = ""
                }
                tokens.append(String(ch))
            }
        }
        if !buffer.isEmpty { tokens.append(buffer) }
        guard !tokens.isEmpty else { return [] }

        // 有效演唱时长占行间隔的 86%（上限 6.5 秒，避免间奏把单字拉太慢）
        let effectiveDur = min(max(600, Int64(Double(durationMs) * 0.86)), 6500)
        let weights: [Double] = tokens.map { token in
            if token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return 0.25 }
            if token.count > 1 { return max(1.0, Double(token.count) * 0.45) }
            if let scalar = token.unicodeScalars.first, CharacterSet.punctuationCharacters.contains(scalar) {
                return 0.35
            }
            return 1.0
        }
        let totalWeight = max(0.1, weights.reduce(0, +))

        var words: [LyricWord] = []
        var cursor: Double = Double(startMs)
        for (i, token) in tokens.enumerated() {
            let wDur = max(60.0, Double(effectiveDur) * (weights[i] / totalWeight))
            words.append(LyricWord(startMs: Int64(cursor), durationMs: Int64(wDur), text: token))
            cursor += wDur
        }
        return words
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
            isVip: fee == 1
        )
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
