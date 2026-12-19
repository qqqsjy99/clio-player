import Combine
import Foundation
import Network
import SwiftUI

private struct HomeSnapshot: Codable {
    let playlists: [CloudPlaylist]
    let songs: [Song]
}

/// 独立搜索状态：避免每次键入字符或搜索结果更新时触发根 AppState 全量重绘。
@MainActor
final class SearchState: ObservableObject {
    private static let historyKey = "clio.search.history"
    private static let historyLimit = 10

    @Published var query: String = ""
    @Published var isCloud: Bool = true
    @Published var scope: SearchScope = .all
    @Published var results: [Song] = []
    @Published var isSearching: Bool = false
    /// 云端输入联想建议（QQ Smartbox + 网易云 suggest 合并）。
    @Published var suggestions: [SearchSuggestion] = []
    /// 本地最近搜索记录（最多 10 条，可清除）。
    @Published var history: [String] = UserDefaults.standard.stringArray(forKey: "clio.search.history") ?? []

    /// 记录一次有效搜索。相同关键词去重后置顶，最多保留 10 条。
    func recordHistory(_ raw: String) {
        let keyword = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !keyword.isEmpty else { return }
        var next = history.filter { $0.caseInsensitiveCompare(keyword) != .orderedSame }
        next.insert(keyword, at: 0)
        history = Array(next.prefix(Self.historyLimit))
        UserDefaults.standard.set(history, forKey: Self.historyKey)
    }

    func clearHistory() {
        history = []
        UserDefaults.standard.removeObject(forKey: Self.historyKey)
    }
}

/// 独立定时关闭倒计时状态：避免每秒倒计时触发首页 / 列表 / 底栏 / 播放页整棵视图树重建。
@MainActor
final class SleepTimerState: ObservableObject {
    @Published var remainingSeconds: Int = 0
}

@MainActor
final class AppState: ObservableObject {
    let audio = AudioPlayerManager()
    let search = SearchState()
    let sleepTimer = SleepTimerState()
    @Published var settings: AuraSettings = AuraSettings.load()
    @Published private(set) var lyricTiming = LyricTimingPreferences.load()

    func updateLyricTiming(_ change: (inout LyricTimingPreferences) -> Void) {
        var updated = lyricTiming
        change(&updated)
        guard updated != lyricTiming else { return }
        updated.save()
        lyricTiming = updated
    }
    @Published var dynamicAccentColor: Color = AccentThemeColor.ocean.color
    @Published var isCellularNetwork: Bool = false
    private var sleepTimerTask: Task<Void, Never>?
    private var settingsSaveWorkItem: DispatchWorkItem?
    private let pathMonitor = NWPathMonitor()
    private let persistenceQueue = DispatchQueue(label: "clio.persistence", qos: .utility)
    private var downloadedSongKeys: Set<String> = []
    private var downloadedTitles: Set<String> = []

    var effectiveAccentColor: Color {
        if settings.accentColor == .cover && settings.colorExtractionMode != .off {
            return dynamicAccentColor
        }
        if settings.accentColor == .custom {
            return Color(hexString: settings.customAccentHex) ?? AccentThemeColor.ocean.color
        }
        return settings.accentColor.color
    }

    /// 按当前配色模式推导可读前景色（保留用户自定义主题色本身；
    /// 仅当与背景对比度不足 4.5:1 时沿亮度方向自适应提升/压暗）。
    func readableAccentColor(for colorScheme: ColorScheme) -> Color {
        effectiveAccentColor.clioReadableForeground(in: colorScheme)
    }

    func allKnownSongs() -> [Song] {
        var seen = Set<String>()
        var out: [Song] = []
        for s in (localSongs + favoriteSongs + neteaseLikedSongs + recentSongs + recommendedSongs + qqRecommendedSongs + queue) {
            if seen.insert(s.id).inserted { out.append(s) }
        }
        return out
    }

    func songsInAlbum(_ album: String) -> [Song] {
        guard !album.isEmpty else { return [] }
        return allKnownSongs().filter { $0.album.localizedCaseInsensitiveCompare(album) == .orderedSame }
    }

    func songsByArtist(_ artist: String) -> [Song] {
        guard !artist.isEmpty else { return [] }
        return allKnownSongs().filter { $0.artist.localizedCaseInsensitiveContains(artist) }
    }

    func updateLocalSongMetadata(song: Song, title: String, artist: String, album: String) {
        guard song.isLocal, let idx = localSongs.firstIndex(where: { $0.id == song.id }) else { return }
        let updated = Song(
            id: song.id,
            trackId: song.trackId,
            title: title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? song.title : title,
            artist: artist.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? song.artist : artist,
            album: album.trimmingCharacters(in: .whitespacesAndNewlines),
            durationMs: song.durationMs,
            artworkURL: song.artworkURL,
            provider: song.provider,
            localFileName: song.localFileName,
            isVip: song.isVip,
            trackNumber: song.trackNumber
        )
        localSongs[idx] = updated
        rebuildDownloadedIndex()
        let snapshot = localSongs
        persistenceQueue.async {
            LocalLibraryManager.shared.saveSongs(snapshot)
        }
        if let qIdx = queue.firstIndex(where: { $0.id == song.id }) {
            queue[qIdx] = updated
        }
    }

    // Home & Cloud
    @Published var homeBanners: [CloudBanner] = []
    @Published var recommendedPlaylists: [CloudPlaylist] = []
    @Published var recommendedSongs: [Song] = []
    /// 首页「发现专辑」真实网易云专辑（替代旧版由推荐单曲切片伪造的卡片）。
    @Published var discoverAlbums: [CloudAlbum] = []
    @Published var recentSongs: [Song] = []
    @Published var qqRecommendedSongs: [Song] = []
    @Published var qqNewSongs: [Song] = []
    @Published var qqBanners: [CloudBanner] = []
    @Published var qqUserPlaylists: [CloudPlaylist] = []
    @Published private(set) var qqUserPlaylistsLoading = false
    @Published private(set) var qqUserPlaylistsFailed = false
    private var qqUserPlaylistSections = QqUserPlaylistSections()
    private var qqUserPlaylistRefresh: Task<Void, Never>?
    @Published var qqRecommendedPlaylists: [CloudPlaylist] = []
    @Published var qqHotPlaylists: [CloudPlaylist] = []
    @Published var qqNewAlbums: [CloudAlbum] = []
    @Published var qqCharts: [CloudPlaylist] = []
    @Published var neteaseProfile: CloudUserProfile?
    @Published var neteaseUserPlaylists: [CloudPlaylist] = []
    // 云端「通用」服务端真实数据
    @Published var neteaseLikedSongs: [Song] = []
    @Published var neteaseLikedIds: Set<String> = []
    @Published var neteaseLikedIdsReady: Bool = false
    @Published var neteaseLikedCount: Int = 0
    @Published var neteaseSubscribedAlbums: [CloudAlbum] = []
    @Published var neteaseFollowedArtists: [CloudArtist] = []
    /// 网易云官方听歌排行（/api/v1/play/record），独立于本地最近播放记录。
    @Published var neteaseListeningRank: [ListeningRankItem] = []
    @Published var neteaseListeningRankWeek: Bool = false
    @Published var neteaseListeningRankLoading: Bool = false
    @Published var neteaseListeningRankError: String?
    @Published var userPlaylists: [UserPlaylist] = []
    @Published var blockedSongIds: Set<String> = []
    @Published var cloudCharts: [CloudPlaylist] = [
        CloudPlaylist(id: "netease:19723756", title: "飙升榜", subtitle: "每天更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:3779629", title: "新歌榜", subtitle: "每天更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:2884035", title: "原创榜", subtitle: "每周四更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:3778678", title: "热歌榜", subtitle: "每周四更新", artworkURL: "", provider: .netease, trackCount: 200)
    ]
    @Published var isLoadingHome: Bool = false

    // Local Library & Favorites
    @Published var localSongs: [Song] = [] {
        didSet { rebuildDownloadedIndex() }
    }
    @Published var favoriteIds: Set<String> = []
    @Published var favoriteSongs: [Song] = []

    // Playback Queue
    @Published var queue: [Song] = []
    @Published var currentIndex: Int = -1
    @Published var repeatMode: RepeatMode = .all
    @Published var preferredQuality: StreamQuality = .lossless
    @Published var lyrics: [LyricLine] = []
    @Published var isResolvingStream: Bool = false
    @Published var activeSourceLabel: String = ""
    @Published var playbackError: String?

    // Accounts & LX Source
    @Published var neteaseCookie: String = ""
    @Published var qqCookie: String = ""
    @Published var lxScriptName: String = ""
    @Published var lxScriptIsBuiltin: Bool = false
    @Published var downloadingSongIds: Set<String> = []

    private var playTask: Task<Void, Never>?
    private var searchTask: Task<Void, Never>?
    private var searchSuggestionTask: Task<Void, Never>?
    private var fallbackRetrySongId: String?
    /// 启动磁盘加载完成前记录用户的红心增删，避免 bootstrap() 回写旧磁盘快照冲掉刚点的喜欢。
    private var favoritesBootstrapped = false
    private var preBootstrapAddedFavorites: [Song] = []
    private var preBootstrapRemovedFavoriteIds: Set<String> = []
    /// 进行中的网易云红心目标态（key = song.id），避免并发刷新时发生红心状态回弹。
    private var pendingNeteaseLikeTargets: [String: Bool] = [:]
    private var pendingNeteaseLikeSongs: [String: Song] = [:]
    private var neteaseSyncGeneration: Int = 0

    var currentSong: Song? {
        guard queue.indices.contains(currentIndex) else { return nil }
        return queue[currentIndex]
    }

    init() {
        let savedNeteaseCookie = UserDefaults.standard.string(forKey: "clio.netease.cookie") ?? ""
        let cleanNeteaseCookie = ClioCookieUtil.deduplicated(savedNeteaseCookie)
        neteaseCookie = cleanNeteaseCookie
        if cleanNeteaseCookie != savedNeteaseCookie {
            UserDefaults.standard.set(cleanNeteaseCookie, forKey: "clio.netease.cookie")
        }
        let savedQqCookie = UserDefaults.standard.string(forKey: "clio.qq.cookie") ?? ""
        let cleanQqCookie = ClioCookieUtil.deduplicated(savedQqCookie)
        qqCookie = cleanQqCookie
        if cleanQqCookie != savedQqCookie {
            UserDefaults.standard.set(cleanQqCookie, forKey: "clio.qq.cookie")
        }
        if let rawQ = UserDefaults.standard.string(forKey: "clio.preferredQuality"),
           let q = StreamQuality(rawValue: rawQ) {
            preferredQuality = q
        }
        let favs = UserDefaults.standard.stringArray(forKey: "clio.favorites") ?? []
        favoriteIds = Set(favs)
        if let scope = SearchScope(rawValue: settings.cloudDefaultSearchScope) {
            search.scope = scope
        }
        audio.setPlaybackRate(Float(settings.playbackSpeed))
        audio.applyAudioSettings(settings)

        pathMonitor.pathUpdateHandler = { [weak self] path in
            let cellular = path.usesInterfaceType(.cellular)
            Task { @MainActor in
                guard let self, self.isCellularNetwork != cellular else { return }
                self.isCellularNetwork = cellular
            }
        }
        pathMonitor.start(queue: DispatchQueue(label: "clio.network.monitor"))

        // 不再向 AppState 转发 audio.$isPlaying / audio.$activeQuality：
        // 需要响应播放态或音质的叶子视图（ClioPlayPauseButton / PlayerContentStage / AudioInfoSheet）
        // 直接订阅 audio，避免点击播放/暂停或切歌时引发首页 / 列表 / 底栏整棵视图树全量重建。

        audio.onTrackEnded = { [weak self] in
            self?.handleTrackEnded()
        }
        audio.onNextCommand = { [weak self] in
            self?.playNext()
        }
        audio.onPreviousCommand = { [weak self] in
            self?.playPrevious()
        }
        audio.onPlaybackFailed = { [weak self] failedURL, reason in
            self?.handlePlaybackFailure(failedURL: failedURL, reason: reason)
        }

        ClioWidgetBridge.shared.start(appState: self)
    }

    func updateSettings(_ mutate: (inout AuraSettings) -> Void) {
        var next = settings
        mutate(&next)
        guard next != settings else { return }
        let speedChanged = abs(next.playbackSpeed - settings.playbackSpeed) > 0.001
        let audioChanged = next.fadeEnabled != settings.fadeEnabled
            || next.fadeMs != settings.fadeMs
            || next.auraMixAutoCrossfade != settings.auraMixAutoCrossfade
            || next.clippingProtection != settings.clippingProtection
            || next.eqPreset != settings.eqPreset
            || next.soundOverallStyle != settings.soundOverallStyle
            || next.customEqBands != settings.customEqBands
            || next.audioMixAlwaysPlay != settings.audioMixAlwaysPlay
        let scopeChanged = next.cloudDefaultSearchScope != settings.cloudDefaultSearchScope
        settings = next
        scheduleSaveSettings(next)
        if speedChanged {
            audio.setPlaybackRate(Float(next.playbackSpeed))
        }
        if audioChanged {
            audio.applyAudioSettings(next)
        }
        if scopeChanged, let scope = SearchScope(rawValue: next.cloudDefaultSearchScope) {
            search.scope = scope
        }
    }

    private func scheduleSaveSettings(_ snapshot: AuraSettings) {
        settingsSaveWorkItem?.cancel()
        let work = DispatchWorkItem {
            snapshot.save()
        }
        settingsSaveWorkItem = work
        persistenceQueue.asyncAfter(deadline: .now() + 0.25, execute: work)
    }

    func setSleepTimer(minutes: Int) {
        sleepTimerTask?.cancel()
        if minutes <= 0 {
            sleepTimer.remainingSeconds = 0
            return
        }
        sleepTimer.remainingSeconds = minutes * 60
        sleepTimerTask = Task {
            while sleepTimer.remainingSeconds > 0 && !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { return }
                sleepTimer.remainingSeconds -= 1
            }
            if !Task.isCancelled && sleepTimer.remainingSeconds == 0 && audio.isPlaying {
                audio.togglePlayPause()
            }
        }
    }

    func clearHomeCache() {
        let url = snapshotURL()
        persistenceQueue.async {
            try? FileManager.default.removeItem(at: url)
        }
        URLCache.shared.removeAllCachedResponses()
    }

    func bootstrap() async {
        let rURL = recentFileURL()
        let fURL = favoritesFileURL()
        let pURL = userPlaylistsURL()
        let sURL = snapshotURL()

        // 将本地磁盘读取与 JSON 解码全部下沉至后台线程，避免首帧启动卡顿。
        let loaded = await Task.detached(priority: .userInitiated) { () -> (
            local: [Song],
            recent: [Song]?,
            favorites: [Song]?,
            playlists: [UserPlaylist]?,
            snapshot: HomeSnapshot?
        ) in
            let local = LocalLibraryManager.shared.loadSongs()
            let recent = (try? Data(contentsOf: rURL)).flatMap { try? JSONDecoder().decode([Song].self, from: $0) }
            let favorites = (try? Data(contentsOf: fURL)).flatMap { try? JSONDecoder().decode([Song].self, from: $0) }
            let playlists = (try? Data(contentsOf: pURL)).flatMap { try? JSONDecoder().decode([UserPlaylist].self, from: $0) }
            let snap = (try? Data(contentsOf: sURL)).flatMap { try? JSONDecoder().decode(HomeSnapshot.self, from: $0) }
            return (local, recent, favorites, playlists, snap)
        }.value

        LxSourceEngine.shared.loadSavedScriptIfPresent()
        lxScriptName = LxSourceEngine.shared.scriptName
        lxScriptIsBuiltin = LxSourceEngine.shared.isBuiltinSource
        localSongs = loaded.local
        if let r = loaded.recent { recentSongs = r }
        mergeLoadedFavorites(loaded.favorites)
        if let pl = loaded.playlists { userPlaylists = pl }
        blockedSongIds = Set(UserDefaults.standard.stringArray(forKey: "clio.blockedSongs") ?? [])
        if let snap = loaded.snapshot {
            if recommendedPlaylists.isEmpty { recommendedPlaylists = snap.playlists }
            if recommendedSongs.isEmpty { recommendedSongs = snap.songs }
        }
        await refreshHome()
    }

    func adjacentSong(forward: Bool) -> Song? {
        guard queue.count > 1, currentIndex >= 0 else { return nil }
        let idx = forward
            ? (currentIndex + 1) % queue.count
            : (currentIndex - 1 + queue.count) % queue.count
        return queue[idx]
    }

    private func recentFileURL() -> URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("recent_songs.json")
    }

    private func favoritesFileURL() -> URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("favorite_songs.json")
    }

    private func loadRecentAndFavorites() {
        if let data = try? Data(contentsOf: recentFileURL()),
           let list = try? JSONDecoder().decode([Song].self, from: data) {
            recentSongs = list
        }
        if let data = try? Data(contentsOf: favoritesFileURL()),
           let list = try? JSONDecoder().decode([Song].self, from: data) {
            favoriteSongs = list
            favoriteIds = Set(list.map(\.id))
        }
    }

    private func recordRecent(_ song: Song) {
        var next = recentSongs.filter { $0.id != song.id }
        next.insert(song, at: 0)
        if next.count > 30 { next = Array(next.prefix(30)) }
        recentSongs = next
        let url = recentFileURL()
        persistenceQueue.async {
            if let data = try? JSONEncoder().encode(next) {
                try? data.write(to: url, options: .atomic)
            }
        }
    }

    // MARK: - Home Snapshot + Refresh

    private func snapshotURL() -> URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("cloud_home_snapshot.json")
    }

    private func loadHomeSnapshot() {
        guard let data = try? Data(contentsOf: snapshotURL()),
              let snap = try? JSONDecoder().decode(HomeSnapshot.self, from: data) else { return }
        if recommendedPlaylists.isEmpty { recommendedPlaylists = snap.playlists }
        if recommendedSongs.isEmpty { recommendedSongs = snap.songs }
    }

    func refreshHome() async {
        isLoadingHome = true
        async let neteaseTask = CloudMusicService.shared.fetchNeteaseHome(cookie: neteaseCookie)
        async let bannersTask = CloudMusicService.shared.fetchNeteaseBanners(cookie: neteaseCookie)
        async let chartsTask = CloudMusicService.shared.fetchNeteaseChartsWithPreview(baseCharts: cloudCharts, cookie: neteaseCookie)
        async let albumsTask = CloudMusicService.shared.fetchNeteaseDiscoverAlbums(limit: 24, offset: 0, cookie: neteaseCookie)
        async let qqTask: Void = refreshQqHome()
        async let profileTask = CloudMusicService.shared.fetchNeteaseUserProfile(cookie: neteaseCookie)

        let banners = await bannersTask
        if !banners.isEmpty { homeBanners = banners }
        let result = await neteaseTask
        if !result.playlists.isEmpty { recommendedPlaylists = result.playlists }
        if !result.newSongs.isEmpty { recommendedSongs = result.newSongs }
        cloudCharts = await chartsTask
        let albums = await albumsTask
        if !albums.isEmpty { discoverAlbums = albums }
        await qqTask
        if let profile = await profileTask {
            neteaseProfile = profile
            let playlists = await CloudMusicService.shared.fetchNeteaseUserPlaylists(uid: profile.userId, cookie: neteaseCookie)
            if !playlists.isEmpty { neteaseUserPlaylists = playlists }
            let likedPlaylist = playlists.first { $0.specialType == 5 && $0.creatorId == profile.userId }
                ?? neteaseUserPlaylists.first { $0.specialType == 5 && $0.creatorId == profile.userId }
            let library = await CloudMusicService.shared.fetchNeteaseCloudLibrary(
                uid: profile.userId,
                likedPlaylist: likedPlaylist,
                cookie: neteaseCookie
            )
            applyNeteaseLibrary(library)
        }
        isLoadingHome = false
        if !neteaseCookie.isEmpty, !(neteaseProfile?.userId.isEmpty ?? true) {
            Task { [weak self] in
                await self?.refreshNeteaseListeningRank()
            }
        }
        if !recommendedPlaylists.isEmpty || !recommendedSongs.isEmpty {
            let snap = HomeSnapshot(playlists: recommendedPlaylists, songs: recommendedSongs)
            let url = snapshotURL()
            persistenceQueue.async {
                if let data = try? JSONEncoder().encode(snap) {
                    try? data.write(to: url, options: .atomic)
                }
            }
        }
    }

    private func applyQqPayload(_ payload: QqHomePayload) {
        if !payload.banners.isEmpty { qqBanners = payload.banners }
        if !payload.recommendedPlaylists.isEmpty { qqRecommendedPlaylists = payload.recommendedPlaylists }
        if !payload.hotPlaylists.isEmpty { qqHotPlaylists = payload.hotPlaylists }
        if !payload.recommendedSongs.isEmpty { qqRecommendedSongs = payload.recommendedSongs }
        if !payload.newSongs.isEmpty { qqNewSongs = payload.newSongs }
        if !payload.newAlbums.isEmpty { qqNewAlbums = payload.newAlbums }
        if !payload.charts.isEmpty { qqCharts = payload.charts }
    }

    private func mergeLoadedFavorites(_ diskFavorites: [Song]?) {
        let baseDisk = diskFavorites ?? []
        var merged: [Song] = []
        var seen = Set<String>()

        // 先放冷启动期间新点喜欢的歌曲（保持最新置顶）
        for song in preBootstrapAddedFavorites where !preBootstrapRemovedFavoriteIds.contains(song.id) {
            if seen.insert(song.id).inserted {
                merged.append(song)
            }
        }
        // 再合并磁盘已持久化的歌曲（过滤掉冷启动期间刚取消喜欢的歌曲）
        for song in baseDisk where !preBootstrapRemovedFavoriteIds.contains(song.id) {
            if seen.insert(song.id).inserted {
                merged.append(song)
            }
        }
        // 若历史版本仅存了 clio.favorites IDs 而无 favorite_songs.json，则尽力从已知曲库恢复
        if diskFavorites == nil && !favoriteIds.isEmpty {
            let known = songsMapById()
            for id in favoriteIds where !preBootstrapRemovedFavoriteIds.contains(id) {
                if let song = known[id], seen.insert(song.id).inserted {
                    merged.append(song)
                }
            }
        }

        let hadPreBootstrapMutations = !preBootstrapAddedFavorites.isEmpty || !preBootstrapRemovedFavoriteIds.isEmpty
        favoritesBootstrapped = true
        preBootstrapAddedFavorites.removeAll()
        preBootstrapRemovedFavoriteIds.removeAll()

        favoriteSongs = merged
        favoriteIds = Set(merged.map(\.id))

        if hadPreBootstrapMutations || (diskFavorites == nil && !merged.isEmpty) {
            persistFavoritesSnapshot()
        }
    }

    private func persistFavoritesSnapshot() {
        let idsSnapshot = Array(favoriteIds)
        let songsSnapshot = favoriteSongs
        let url = favoritesFileURL()
        UserDefaults.standard.set(idsSnapshot, forKey: "clio.favorites")
        persistenceQueue.async {
            if let data = try? JSONEncoder().encode(songsSnapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
    }

    private func applyNeteaseLibrary(_ library: NeteaseCloudLibraryPayload) {
        if library.likedIdsLoaded {
            var nextIds = library.likedIds
            for (songId, target) in pendingNeteaseLikeTargets {
                if target {
                    nextIds.insert(songId)
                } else {
                    nextIds.remove(songId)
                }
            }
            neteaseLikedIds = nextIds
            neteaseLikedIdsReady = true
        } else if library.likedSongsLoaded {
            var nextIds = Set(library.likedSongs.map(\.id))
            for (songId, target) in pendingNeteaseLikeTargets {
                if target {
                    nextIds.insert(songId)
                } else {
                    nextIds.remove(songId)
                }
            }
            neteaseLikedIds = nextIds
        }

        if library.likedSongsLoaded {
            var nextSongs = library.likedSongs
            for (songId, target) in pendingNeteaseLikeTargets {
                if target {
                    if let song = pendingNeteaseLikeSongs[songId] {
                        nextSongs.removeAll { $0.id == songId }
                        nextSongs.insert(song, at: 0)
                    }
                } else {
                    nextSongs.removeAll { $0.id == songId }
                }
            }
            neteaseLikedSongs = nextSongs
        }

        if library.likedSongsLoaded || library.likedIdsLoaded {
            let baseCount = max(
                library.likedCount,
                neteaseLikedSongs.count,
                neteaseLikedIdsReady ? neteaseLikedIds.count : 0
            )
            neteaseLikedCount = baseCount
        }
        if !library.albums.isEmpty { neteaseSubscribedAlbums = library.albums }
        if !library.artists.isEmpty { neteaseFollowedArtists = library.artists }
    }

    /// 首页板块刷新：推荐单曲 / 推荐歌单（服务端重新拉取）。
    func refreshRecommendedSingles() async {
        let songs = await CloudMusicService.shared.fetchNeteaseNewSongs(cookie: neteaseCookie)
        if !songs.isEmpty { recommendedSongs = songs }
    }

    func refreshRecommendedPlaylists() async {
        let playlists = await CloudMusicService.shared.fetchNeteaseRecommendedPlaylists(cookie: neteaseCookie)
        if !playlists.isEmpty { recommendedPlaylists = playlists }
    }

    /// 「发现专辑 → 换一批」：按分页 offset 拉取下一批真实网易云新碟。
    func refreshDiscoverAlbums(offset: Int) async {
        let albums = await CloudMusicService.shared.fetchNeteaseDiscoverAlbums(
            limit: 12,
            offset: max(0, offset),
            cookie: neteaseCookie
        )
        if !albums.isEmpty { discoverAlbums = albums }
    }

    /// QQ 首页板块刷新：海报 / 歌单 / 推荐 / 新歌 / 新碟 / 榜单一次拉齐。
    /// 未登录时同样拉取公开内容（对齐 Android QqHomePage），仅个人歌单依赖登录态。
    func refreshQqHome() async {
        let cookie = qqCookie
        async let playlists: Void = refreshQqUserPlaylists()
        let payload = await CloudMusicService.shared.fetchQqHome(cookie: cookie)
        if cookie == qqCookie, !Task.isCancelled { applyQqPayload(payload) }
        await playlists
    }

    func refreshQqUserPlaylists() async {
        let cookie = qqCookie
        guard !cookie.isEmpty, !settings.cloudDisabled else { return }
        if let qqUserPlaylistRefresh {
            await qqUserPlaylistRefresh.value
            return
        }

        qqUserPlaylistsLoading = true
        let refresh = Task { [weak self] in
            let sections = await CloudMusicService.shared.fetchQqUserPlaylists(cookie: cookie)
            guard let self, !Task.isCancelled, self.qqCookie == cookie else { return }
            self.qqUserPlaylistSections.merge(sections)
            self.qqUserPlaylists = self.qqUserPlaylistSections.playlists
            self.qqUserPlaylistsFailed = sections.allFailed
            self.qqUserPlaylistsLoading = false
            self.qqUserPlaylistRefresh = nil
        }
        qqUserPlaylistRefresh = refresh
        await refresh.value
    }

    /// 云端「通用」下拉刷新：喜欢 / 收藏专辑 / 关注艺人。
    func refreshCloudLibrary() async {
        guard !neteaseCookie.isEmpty else { return }
        if let profile = neteaseProfile {
            let playlists = await CloudMusicService.shared.fetchNeteaseUserPlaylists(uid: profile.userId, cookie: neteaseCookie)
            if !playlists.isEmpty { neteaseUserPlaylists = playlists }
            let likedPlaylist = playlists.first { $0.specialType == 5 && $0.creatorId == profile.userId }
                ?? neteaseUserPlaylists.first { $0.specialType == 5 && $0.creatorId == profile.userId }
            let library = await CloudMusicService.shared.fetchNeteaseCloudLibrary(
                uid: profile.userId,
                likedPlaylist: likedPlaylist,
                cookie: neteaseCookie
            )
            applyNeteaseLibrary(library)
        } else if let profile = await CloudMusicService.shared.fetchNeteaseUserProfile(cookie: neteaseCookie) {
            neteaseProfile = profile
            await refreshCloudLibrary()
        }
    }

    // MARK: - Queue & Playlist Management

    func playNext(song: Song) {
        if queue.isEmpty || currentIndex < 0 {
            play(songs: [song], startIndex: 0)
            return
        }
        let insertIdx = min(currentIndex + 1, queue.count)
        queue.insert(song, at: insertIdx)
    }

    func addToQueue(song: Song) {
        if queue.isEmpty {
            play(songs: [song], startIndex: 0)
        } else {
            queue.append(song)
        }
    }

    func removeFromQueue(at index: Int) {
        guard queue.indices.contains(index) else { return }
        queue.remove(at: index)
        if queue.isEmpty {
            currentIndex = -1
        } else if index < currentIndex {
            currentIndex -= 1
        } else if index == currentIndex {
            currentIndex = min(currentIndex, queue.count - 1)
            playAt(index: currentIndex)
        }
    }

    func clearQueue() {
        queue = []
        currentIndex = -1
    }

    func clearRecentSongs() {
        recentSongs = []
        try? FileManager.default.removeItem(at: recentFileURL())
    }

    func smartSwitchSource(for song: Song) async -> Bool {
        guard let alt = await CloudMusicService.shared.smartMatchAlternateSource(
            song: song,
            cookieNetease: neteaseCookie,
            cookieQq: qqCookie
        ) else {
            playbackError = "未在其他平台找到更优匹配音源"
            return false
        }
        if let idx = queue.firstIndex(where: { $0.id == song.id }) {
            queue[idx] = alt
            if idx == currentIndex {
                playAt(index: idx, seekMs: audio.currentTimeMs, autoPlay: true)
            }
        } else {
            play(songs: [alt], startIndex: 0)
        }
        return true
    }

    func createUserPlaylist(name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        userPlaylists.insert(UserPlaylist(id: UUID().uuidString, name: trimmed, songIds: []), at: 0)
        saveUserPlaylists()
    }

    func renameUserPlaylist(id: String, newName: String) {
        let trimmed = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let idx = userPlaylists.firstIndex(where: { $0.id == id }) else { return }
        userPlaylists[idx].name = trimmed
        saveUserPlaylists()
    }

    func deleteUserPlaylist(id: String) {
        userPlaylists.removeAll { $0.id == id }
        saveUserPlaylists()
    }

    func addSong(_ song: Song, toPlaylist id: String) {
        guard let idx = userPlaylists.firstIndex(where: { $0.id == id }) else { return }
        if !userPlaylists[idx].songIds.contains(song.id) {
            userPlaylists[idx].songIds.append(song.id)
            saveUserPlaylists()
        }
    }

    func songsMapById() -> [String: Song] {
        let all = localSongs + favoriteSongs + neteaseLikedSongs + recentSongs + recommendedSongs + qqRecommendedSongs + queue
        return Dictionary(all.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
    }

    func songs(forPlaylist playlist: UserPlaylist, map: [String: Song]? = nil) -> [Song] {
        let lookup = map ?? songsMapById()
        return playlist.songIds.compactMap { lookup[$0] }
    }

    func toggleBlockSong(_ song: Song) {
        if blockedSongIds.contains(song.id) {
            blockedSongIds.remove(song.id)
        } else {
            blockedSongIds.insert(song.id)
        }
        UserDefaults.standard.set(Array(blockedSongIds), forKey: "clio.blockedSongs")
    }

    private func userPlaylistsURL() -> URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("user_playlists.json")
    }

    private func saveUserPlaylists() {
        let snapshot = userPlaylists
        let url = userPlaylistsURL()
        persistenceQueue.async {
            if let data = try? JSONEncoder().encode(snapshot) {
                try? data.write(to: url, options: .atomic)
            }
        }
    }

    func loadUserPlaylistsAndBlocked() {
        if let data = try? Data(contentsOf: userPlaylistsURL()),
           let list = try? JSONDecoder().decode([UserPlaylist].self, from: data) {
            userPlaylists = list
        }
        blockedSongIds = Set(UserDefaults.standard.stringArray(forKey: "clio.blockedSongs") ?? [])
    }

    // MARK: - Search

    func performSearch() {
        searchTask?.cancel()
        let query = search.query.trimmingCharacters(in: .whitespacesAndNewlines)
        refreshSearchSuggestions(for: query)
        if query.isEmpty {
            if !search.results.isEmpty { search.results = [] }
            if search.isSearching { search.isSearching = false }
            return
        }
        if !search.isCloud {
            let lower = query.lowercased()
            search.results = localSongs.filter {
                $0.title.lowercased().contains(lower) ||
                $0.artist.lowercased().contains(lower) ||
                $0.album.lowercased().contains(lower)
            }
            if search.isSearching { search.isSearching = false }
            return
        }
        search.isSearching = true
        let sources = (
            netease: settings.enableNeteaseSource,
            qq: settings.enableQqSource,
            kuwo: settings.enableKuwoSource,
            kugou: settings.enableKugouSource
        )
        let scope = search.scope
        searchTask = Task {
            try? await Task.sleep(nanoseconds: 280_000_000)
            guard !Task.isCancelled else { return }
            let hits = await CloudMusicService.shared.search(
                query: query,
                scope: scope,
                cookieNetease: neteaseCookie,
                cookieQq: qqCookie,
                enabledSources: sources
            )
            guard !Task.isCancelled else { return }
            search.results = hits.filter { !blockedSongIds.contains($0.id) }
            search.isSearching = false
        }
    }

    /// 输入联想建议：180ms 防抖 + 取消旧请求，避免逐字符键入时堆积网络任务。
    /// 仅云端搜索需要远端建议；本地搜索直接清空，历史关键词由 SearchState 独立维护。
    private func refreshSearchSuggestions(for query: String) {
        searchSuggestionTask?.cancel()
        guard search.isCloud, !query.isEmpty else {
            if !search.suggestions.isEmpty { search.suggestions = [] }
            return
        }
        let scope = search.scope
        searchSuggestionTask = Task {
            try? await Task.sleep(nanoseconds: 180_000_000)
            guard !Task.isCancelled else { return }
            let list = await CloudMusicService.shared.fetchSearchSuggestions(
                query: query,
                scope: scope,
                cookieNetease: neteaseCookie,
                cookieQq: qqCookie
            )
            guard !Task.isCancelled,
                  search.query.trimmingCharacters(in: .whitespacesAndNewlines) == query,
                  search.scope == scope,
                  search.isCloud else { return }
            if search.suggestions != list {
                search.suggestions = list
            }
        }
    }

    // MARK: - Playback

    func play(songs: [Song], startIndex: Int = 0) {
        guard !songs.isEmpty else { return }
        queue = songs
        let clamped = max(0, min(startIndex, songs.count - 1))
        playAt(index: clamped, seekMs: 0, autoPlay: true)
    }

    func playAt(index: Int, seekMs: Int64 = 0, autoPlay: Bool = true) {
        guard queue.indices.contains(index) else { return }
        currentIndex = index
        let song = queue[index]
        fallbackRetrySongId = nil
        lyrics = []
        playbackError = nil
        playTask?.cancel()
        isResolvingStream = true
        if seekMs == 0 {
            audio.prepareForNewTrack(durationMs: song.durationMs, songId: song.id)
        }

        let requestedQ: StreamQuality = {
            if isCellularNetwork && !settings.cellularFollowDefault {
                return settings.cellularQuality
            }
            return song.provider == .qq ? settings.qqQuality : preferredQuality
        }()

        playTask = Task {
            // 后台提前预热高清 Hero 封面与背景预模糊纹理，确保用户点开播放页第 0 帧即刻渲染、零延迟弹出。
            if !song.artworkURL.isEmpty {
                let artURL = song.artworkURL
                let bgStyle = settings.playerBackground
                let blurAmt = settings.playerBlurAmount
                let warmImmersiveBlur = settings.immersiveCover && bgStyle != .fullscreen
                Task.detached(priority: .utility) {
                    _ = await ClioImageCache.shared.load(artURL, tier: .hero)
                    if bgStyle == .blur || bgStyle == .fluidBlur {
                        _ = await ClioImageCache.shared.loadBlurred(artURL, radius: 18 * max(0.4, blurAmt), saturation: 1.30)
                    }
                    if warmImmersiveBlur {
                        _ = await ClioImageCache.shared.loadBlurred(artURL, radius: 6, saturation: 1.16)
                        _ = await ClioImageCache.shared.loadBlurred(artURL, radius: 12, saturation: 1.18)
                    }
                }
            }
            async let lyricTask = CloudMusicService.shared.fetchLyrics(for: song)
            async let paletteTask = ArtworkPaletteCache.shared.palette(for: song.artworkURL)
            let resolved = await CloudMusicService.shared.resolvePlayableStream(
                for: song,
                requestedQuality: requestedQ,
                neteaseCookie: neteaseCookie
            )
            guard !Task.isCancelled else { return }
            isResolvingStream = false
            if let resolved {
                activeSourceLabel = resolved.sourceLabel
                audio.playURL(resolved.url, song: song, quality: resolved.actualQuality, seekMs: seekMs, autoPlay: autoPlay)
                recordRecent(song)
                // 后台静默预解析队列下一首直链到内存缓存，切歌 0ms 秒播！
                if let nextSong = adjacentSong(forward: true), nextSong.id != song.id, !nextSong.isLocal {
                    let nextQ = nextSong.provider == .qq ? settings.qqQuality : preferredQuality
                    let cookie = neteaseCookie
                    Task.detached(priority: .utility) {
                        try? await Task.sleep(nanoseconds: 1_500_000_000)
                        _ = await CloudMusicService.shared.resolvePlayableStream(
                            for: nextSong,
                            requestedQuality: nextQ,
                            neteaseCookie: cookie
                        )
                    }
                }
            } else {
                activeSourceLabel = ""
                playbackError = "暂无可用音源，请在「设置 → 音源管理」查看诊断日志或测试音源"
            }
            let palette = await paletteTask
            if let primary = palette.first, currentSong?.id == song.id {
                dynamicAccentColor = primary
            }
            var fetchedLyrics = await lyricTask
            if settings.llmEnabled && !settings.llmApiKey.isEmpty && !fetchedLyrics.isEmpty {
                fetchedLyrics = await LlmTranslator.shared.translateLyrics(fetchedLyrics, songId: song.id, settings: settings)
            }
            if !Task.isCancelled, currentSong?.id == song.id {
                lyrics = fetchedLyrics
            }
        }
    }

    private func handlePlaybackFailure(failedURL: URL, reason: String) {
        guard let song = currentSong, !song.isLocal else {
            playbackError = reason
            return
        }
        CloudMusicService.shared.invalidateStreamCache(for: song.id)
        LxSourceEngine.shared.appendLog("播放失败自动换源: \(song.title) (\(reason))")

        // 每首歌最多自动降级换源重试一次，避免死循环；彻底杜绝卡住不播放！
        guard fallbackRetrySongId != song.id else {
            playbackError = "播放失败（\(reason)），请切歌或切换音质重试"
            return
        }
        fallbackRetrySongId = song.id
        isResolvingStream = true
        playTask?.cancel()
        playTask = Task {
            let resolved = await CloudMusicService.shared.resolvePlayableStream(
                for: song,
                requestedQuality: .standard,
                neteaseCookie: neteaseCookie,
                bypassCache: true,
                excludeURL: failedURL
            )
            guard !Task.isCancelled, currentSong?.id == song.id else { return }
            isResolvingStream = false
            if let resolved {
                activeSourceLabel = resolved.sourceLabel + " · 备用"
                audio.playURL(resolved.url, song: song, quality: resolved.actualQuality, seekMs: 0, autoPlay: true)
            } else {
                playbackError = "当前音轨无法播放（\(reason)），已尝试备用音源仍不可用"
            }
        }
    }

    func switchQuality(_ quality: StreamQuality) {
        preferredQuality = quality
        UserDefaults.standard.set(quality.rawValue, forKey: "clio.preferredQuality")
        guard currentIndex >= 0 else { return }
        let pos = audio.currentTimeMs
        let wasPlaying = audio.isPlaying
        playAt(index: currentIndex, seekMs: pos, autoPlay: wasPlaying)
    }

    func playNext() {
        guard !queue.isEmpty else { return }
        if repeatMode == .shuffle, queue.count > 1 {
            let next = Int.random(in: 0..<queue.count)
            playAt(index: next)
        } else {
            let next = (currentIndex + 1) % queue.count
            playAt(index: next)
        }
    }

    func playPrevious() {
        guard !queue.isEmpty else { return }
        if settings.nativePreviousBehavior && audio.currentTimeMs > 3000 {
            audio.seek(toMs: 0)
            return
        }
        let prev = (currentIndex - 1 + queue.count) % queue.count
        playAt(index: prev)
    }

    private func handleTrackEnded() {
        if settings.scrobbleNetease, let song = currentSong, song.provider == .netease {
            let cookie = neteaseCookie
            Task { await CloudMusicService.shared.scrobbleNeteasePlay(song: song, cookie: cookie) }
        }
        if repeatMode == .one {
            audio.seek(toMs: 0)
            audio.togglePlayPause()
            if !audio.isPlaying { audio.togglePlayPause() }
        } else {
            playNext()
        }
    }

    func translateCurrentLyricsWithLlm() async {
        guard let song = currentSong, !lyrics.isEmpty else { return }
        var temp = settings
        temp.llmEnabled = true
        let translated = await LlmTranslator.shared.translateLyrics(lyrics, songId: song.id, settings: temp)
        if currentSong?.id == song.id {
            lyrics = translated
        }
    }

    // MARK: - Favorites & Local

    /// 本地「歌单 -> 我的喜欢」：只包含本地音频文件收藏，不混入历史点击过的在线/云端曲目。
    var localFavoriteSongs: [Song] {
        favoriteSongs.filter(\.isLocal)
    }

    /// 云端「通用 -> 喜欢的歌曲」合并列表（对齐 Android AuraViewModel.cloudLibraryFavorites）：
    /// 本机收藏的在线歌曲 + 已登录网易云服务端的红心曲目（按 song.id 去重，最新点喜欢的排在最前）。
    var cloudFavoriteSongs: [Song] {
        var seen = Set<String>()
        var out: [Song] = []
        for song in favoriteSongs where !song.isLocal {
            if seen.insert(song.id).inserted {
                out.append(song)
            }
        }
        if !neteaseCookie.isEmpty {
            for song in neteaseLikedSongs {
                if neteaseLikedIdsReady && !neteaseLikedIds.contains(song.id) { continue }
                if seen.insert(song.id).inserted {
                    out.append(song)
                }
            }
        }
        return out
    }

    /// 云端「通用 -> 喜欢的歌曲」展示总数（兼顾服务端红心数超过单页上限与非网易云在线收藏）。
    var cloudFavoriteCount: Int {
        let merged = cloudFavoriteSongs
        guard !neteaseCookie.isEmpty else { return merged.count }
        let localOtherProviders = favoriteSongs.filter { !$0.isLocal && $0.provider != .netease }.count
        let remoteTotal = max(
            neteaseLikedCount,
            neteaseLikedIdsReady ? neteaseLikedIds.count : neteaseLikedSongs.count
        )
        return max(merged.count, remoteTotal + localOtherProviders)
    }

    /// 全量收藏统计（本地歌曲收藏 + 云端喜欢总数）。
    var totalFavoriteCount: Int {
        localFavoriteSongs.count + cloudFavoriteCount
    }

    /// 判断歌单是否为当前已登录网易云账号的「我喜欢的音乐」。
    func isNeteaseLikedPlaylist(_ playlist: CloudPlaylist) -> Bool {
        guard !neteaseCookie.isEmpty, playlist.provider == .netease, playlist.specialType == 5 else {
            return false
        }
        if let uid = neteaseProfile?.userId, !uid.isEmpty, !playlist.creatorId.isEmpty {
            return playlist.creatorId == uid
        }
        return true
    }

    func isFavorite(_ song: Song) -> Bool {
        if let pending = pendingNeteaseLikeTargets[song.id] {
            return pending
        }
        if !neteaseCookie.isEmpty && song.provider == .netease {
            if neteaseLikedIdsReady {
                return neteaseLikedIds.contains(song.id)
            }
            if neteaseLikedIds.contains(song.id) {
                return true
            }
        }
        return favoriteIds.contains(song.id)
    }

    func toggleFavorite(_ song: Song) {
        let targetFavorite = !isFavorite(song)

        if !favoritesBootstrapped {
            if targetFavorite {
                preBootstrapRemovedFavoriteIds.remove(song.id)
                preBootstrapAddedFavorites.removeAll { $0.id == song.id }
                preBootstrapAddedFavorites.insert(song, at: 0)
            } else {
                preBootstrapAddedFavorites.removeAll { $0.id == song.id }
                preBootstrapRemovedFavoriteIds.insert(song.id)
            }
        }

        if targetFavorite {
            favoriteIds.insert(song.id)
            favoriteSongs.removeAll { $0.id == song.id }
            favoriteSongs.insert(song, at: 0)
        } else {
            favoriteIds.remove(song.id)
            favoriteSongs.removeAll { $0.id == song.id }
        }
        persistFavoritesSnapshot()

        // 已登录网易云且为网易云曲目：立即乐观同步内存红心列表，并异步同步至网易云服务端。
        if !neteaseCookie.isEmpty && song.provider == .netease {
            let wasInNetease = neteaseLikedIds.contains(song.id)
                || neteaseLikedSongs.contains(where: { $0.id == song.id })
            if targetFavorite {
                neteaseLikedIds.insert(song.id)
                neteaseLikedSongs.removeAll { $0.id == song.id }
                neteaseLikedSongs.insert(song, at: 0)
                if !wasInNetease {
                    neteaseLikedCount = max(neteaseLikedCount + 1, neteaseLikedSongs.count)
                    adjustNeteaseLikedPlaylistTrackCount(delta: 1)
                }
            } else {
                neteaseLikedIds.remove(song.id)
                neteaseLikedSongs.removeAll { $0.id == song.id }
                if wasInNetease {
                    neteaseLikedCount = max(0, neteaseLikedCount - 1)
                    adjustNeteaseLikedPlaylistTrackCount(delta: -1)
                }
            }

            pendingNeteaseLikeTargets[song.id] = targetFavorite
            if targetFavorite {
                pendingNeteaseLikeSongs[song.id] = song
            } else {
                pendingNeteaseLikeSongs.removeValue(forKey: song.id)
            }
            let cookieSnapshot = neteaseCookie
            let generation = neteaseSyncGeneration
            Task { [weak self] in
                _ = await CloudMusicService.shared.setNeteaseSongLiked(
                    trackId: song.trackId,
                    like: targetFavorite,
                    cookie: cookieSnapshot
                )
                guard let self, self.neteaseSyncGeneration == generation else { return }
                if self.pendingNeteaseLikeTargets[song.id] == targetFavorite {
                    self.pendingNeteaseLikeTargets.removeValue(forKey: song.id)
                    self.pendingNeteaseLikeSongs.removeValue(forKey: song.id)
                }
            }
        }
    }

    private func adjustNeteaseLikedPlaylistTrackCount(delta: Int) {
        guard delta != 0,
              let idx = neteaseUserPlaylists.firstIndex(where: { isNeteaseLikedPlaylist($0) }) else {
            return
        }
        let old = neteaseUserPlaylists[idx]
        let newCount = max(0, old.trackCount + delta)
        let newSubtitle: String = {
            if let range = old.subtitle.range(of: " 首 · ") {
                let creator = old.subtitle[range.upperBound...]
                return "\(newCount) 首 · \(creator)"
            }
            return old.subtitle
        }()
        neteaseUserPlaylists[idx] = CloudPlaylist(
            id: old.id,
            title: old.title,
            subtitle: newSubtitle,
            artworkURL: old.artworkURL,
            provider: old.provider,
            trackCount: newCount,
            previewTracks: old.previewTracks,
            specialType: old.specialType,
            creatorId: old.creatorId
        )
    }

    func importLocalAudio(urls: [URL]) {
        Task { await importLocalFiles(urls) }
    }

    func importLocalFiles(_ urls: [URL]) async {
        let added = await LocalLibraryManager.shared.importFiles(urls)
        let existingIds = Set(localSongs.map(\.id))
        let merged = localSongs + added.filter { !existingIds.contains($0.id) }
        localSongs = merged
        persistenceQueue.async {
            LocalLibraryManager.shared.saveSongs(merged)
        }
    }

    func deleteLocalSong(_ song: Song) {
        localSongs.removeAll { $0.id == song.id }
        if favoriteIds.contains(song.id) || favoriteSongs.contains(where: { $0.id == song.id }) {
            favoriteIds.remove(song.id)
            favoriteSongs.removeAll { $0.id == song.id }
            persistFavoritesSnapshot()
        }
        let snapshot = localSongs
        persistenceQueue.async {
            LocalLibraryManager.shared.deleteSong(song)
            LocalLibraryManager.shared.saveSongs(snapshot)
        }
    }

    // MARK: - Accounts & LX

    private func rebuildDownloadedIndex() {
        var keys = Set<String>()
        var titles = Set<String>()
        keys.reserveCapacity(localSongs.count)
        titles.reserveCapacity(localSongs.count)
        for local in localSongs {
            let t = local.title.lowercased()
            let a = local.artist.lowercased()
            titles.insert(t)
            keys.insert("\(t)\u{0}\(a)")
        }
        downloadedSongKeys = keys
        downloadedTitles = titles
    }

    func isSongDownloaded(_ song: Song) -> Bool {
        if song.isLocal { return true }
        let t = song.title.lowercased()
        let a = song.artist.lowercased()
        if a.isEmpty {
            return downloadedTitles.contains(t)
        }
        return downloadedSongKeys.contains("\(t)\u{0}\(a)")
    }

    func downloadSong(_ song: Song, quality: StreamQuality? = nil) async -> (success: Bool, message: String) {
        if song.isLocal {
            return (true, "该歌曲已在本地音乐库中")
        }
        guard !downloadingSongIds.contains(song.id) else {
            return (false, "正在下载中，请稍候…")
        }
        downloadingSongIds.insert(song.id)
        defer { downloadingSongIds.remove(song.id) }

        let targetQ = quality ?? (song.provider == .qq ? settings.qqQuality : preferredQuality)
        guard let resolved = await CloudMusicService.shared.resolvePlayableStream(
            for: song,
            requestedQuality: targetQ,
            neteaseCookie: neteaseCookie
        ) else {
            return (false, "未能解析到可下载的音频地址")
        }

        do {
            var req = URLRequest(url: resolved.url, timeoutInterval: 60)
            req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
            async let artworkTask = fetchArtworkData(for: song)
            let (tempURL, response) = try await URLSession.shared.download(for: req)
            let mime = (response as? HTTPURLResponse)?.mimeType?.lowercased() ?? ""
            let urlExt = resolved.url.pathExtension.lowercased()
            let ext: String = {
                if ["flac", "mp3", "m4a", "aac", "wav", "ogg"].contains(urlExt) { return urlExt }
                if mime.contains("flac") { return "flac" }
                if mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") { return "m4a" }
                if mime.contains("wav") { return "wav" }
                return (resolved.actualQuality == .lossless || resolved.actualQuality == .hires) ? "flac" : "mp3"
            }()
            let artworkData = await artworkTask

            let saved = try await LocalLibraryManager.shared.saveDownloadedTrack(
                from: tempURL,
                song: song,
                quality: resolved.actualQuality,
                fileExtension: ext,
                artworkData: artworkData
            )
            if let fileName = saved.localFileName {
                let downloadedLyrics = await CloudMusicService.shared.fetchLyrics(for: song)
                if !downloadedLyrics.isEmpty {
                    LocalLibraryManager.shared.saveLyrics(downloadedLyrics, for: fileName)
                }
            }
            localSongs.removeAll { $0.id == saved.id }
            localSongs.insert(saved, at: 0)
            let snapshot = localSongs
            persistenceQueue.async {
                LocalLibraryManager.shared.saveSongs(snapshot)
            }
            return (true, "已下载到本地（\(resolved.actualQuality.displayName) · .\(ext)），可在「本地」或系统「文件」App 中查看")
        } catch {
            return (false, "下载失败：\(error.localizedDescription)")
        }
    }

    private func fetchArtworkData(for song: Song) async -> Data? {
        guard !song.artworkURL.isEmpty, let url = URL(string: song.artworkURL) else { return nil }
        if url.isFileURL {
            return try? Data(contentsOf: url)
        }
        var req = URLRequest(url: url, timeoutInterval: 20)
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              let http = response as? HTTPURLResponse,
              (200..<400).contains(http.statusCode),
              !data.isEmpty else {
            return nil
        }
        return data
    }

    func saveNeteaseCookie(_ cookie: String) {
        // 按 Cookie 键去重合并，避免多域同名 Cookie 重复拼接导致 plist 膨胀。
        let normalized = ClioCookieUtil.deduplicated(cookie)
        let previousCookie = neteaseCookie
        let changed = (previousCookie != normalized)
        let shouldClearResidual = normalized.isEmpty || (!previousCookie.isEmpty && changed)
        neteaseCookie = normalized
        UserDefaults.standard.set(normalized, forKey: "clio.netease.cookie")
        if normalized.isEmpty || changed {
            neteaseSyncGeneration += 1
            neteaseProfile = nil
            neteaseUserPlaylists = []
            neteaseLikedSongs = []
            neteaseLikedIds = []
            neteaseLikedIdsReady = false
            neteaseLikedCount = 0
            neteaseSubscribedAlbums = []
            neteaseFollowedArtists = []
            neteaseListeningRank = []
            neteaseListeningRankError = nil
            neteaseListeningRankLoading = false
            pendingNeteaseLikeTargets.removeAll()
            pendingNeteaseLikeSongs.removeAll()
        }
        if shouldClearResidual {
            // 账号登出/切换后清除云端通用里残留在前账号的网易云在线收藏；
            // 本地音频文件收藏（isLocal）与其他平台在线收藏保留。
            clearProviderResidualCloudData(provider: .netease)
        }
        Task { await refreshHome() }
    }

    /// 清除本机收藏中属于前账号的在线曲目，防止登出/切换账号后云端「通用 -> 喜欢的歌曲」残留。
    private func clearProviderResidualCloudData(provider: MusicProviderKind) {
        let before = favoriteSongs
        favoriteSongs.removeAll { $0.provider == provider && !$0.isLocal }
        preBootstrapAddedFavorites.removeAll { $0.provider == provider && !$0.isLocal }
        if favoriteSongs.count != before.count {
            favoriteIds = Set(favoriteSongs.map(\.id))
            persistFavoritesSnapshot()
        }
    }

    func saveQqCookie(_ cookie: String) {
        let normalized = ClioCookieUtil.deduplicated(cookie)
        let previousCookie = qqCookie
        let changed = (previousCookie != normalized)
        let shouldClearResidual = normalized.isEmpty || (!previousCookie.isEmpty && changed)
        qqCookie = normalized
        UserDefaults.standard.set(normalized, forKey: "clio.qq.cookie")
        if normalized.isEmpty || changed {
            qqUserPlaylistRefresh?.cancel()
            qqUserPlaylistRefresh = nil
            qqUserPlaylistSections = QqUserPlaylistSections()
            qqUserPlaylistsFailed = false
            qqUserPlaylistsLoading = false
            qqUserPlaylists = []
            qqRecommendedPlaylists = []
            qqHotPlaylists = []
            qqNewSongs = []
            qqNewAlbums = []
            qqCharts = []
            qqBanners = []
            if shouldClearResidual {
                clearProviderResidualCloudData(provider: .qq)
            }
        }
        Task { await refreshHome() }
    }

    func logoutNetease() {
        saveNeteaseCookie("")
        ClioWebCookieCleaner.clear(platform: .netease)
    }

    func logoutQq() {
        saveQqCookie("")
        ClioWebCookieCleaner.clear(platform: .qq)
    }

    /// 刷新网易云官方听歌排行（type: 0 累计 / 1 最近一周）。
    func refreshNeteaseListeningRank(week: Bool? = nil) async {
        if let week { neteaseListeningRankWeek = week }
        let cookie = neteaseCookie
        guard !cookie.isEmpty else {
            neteaseListeningRank = []
            neteaseListeningRankError = nil
            neteaseListeningRankLoading = false
            return
        }
        if neteaseProfile?.userId.isEmpty ?? true,
           let profile = await CloudMusicService.shared.fetchNeteaseUserProfile(cookie: cookie),
           neteaseCookie == cookie {
            neteaseProfile = profile
        }
        guard let uid = neteaseProfile?.userId, !uid.isEmpty, neteaseCookie == cookie else {
            neteaseListeningRank = []
            neteaseListeningRankError = "登录状态已失效，请重新登录网易云音乐"
            neteaseListeningRankLoading = false
            return
        }
        let weekFlag = neteaseListeningRankWeek
        neteaseListeningRankLoading = true
        neteaseListeningRankError = nil
        let result = await CloudMusicService.shared.fetchNeteaseListeningRank(
            uid: uid,
            week: weekFlag,
            cookie: cookie
        )
        guard neteaseCookie == cookie,
              neteaseProfile?.userId == uid,
              neteaseListeningRankWeek == weekFlag else { return }
        neteaseListeningRankLoading = false
        if let result {
            neteaseListeningRank = result
        } else {
            neteaseListeningRank = []
            neteaseListeningRankError = "拉取网易云听歌排行失败，请稍后重试"
        }
    }

    func importLxScript(from url: URL) -> Bool {
        let accessing = url.startAccessingSecurityScopedResource()
        defer { if accessing { url.stopAccessingSecurityScopedResource() } }

        var readData: Data?
        var coordError: NSError?
        let coordinator = NSFileCoordinator()
        coordinator.coordinate(readingItemAt: url, options: [], error: &coordError) { coordURL in
            readData = try? Data(contentsOf: coordURL)
        }
        if readData == nil {
            readData = try? Data(contentsOf: url)
        }
        guard let data = readData, !data.isEmpty else {
            let reason = coordError?.localizedDescription ?? "无法读取所选文件（请确认文件已下载到本机而非仅在云端）"
            LxSourceEngine.shared.recordImportError(reason)
            return false
        }

        let gb18030 = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
        let code = String(data: data, encoding: .utf8)
            ?? String(data: data, encoding: .utf16)
            ?? String(data: data, encoding: gb18030)
            ?? String(decoding: data, as: UTF8.self)

        let cleaned = code.hasPrefix("\u{FEFF}") ? String(code.dropFirst()) : code
        let ok = LxSourceEngine.shared.loadScript(code: cleaned, name: url.lastPathComponent)
        lxScriptName = LxSourceEngine.shared.scriptName
        lxScriptIsBuiltin = LxSourceEngine.shared.isBuiltinSource
        return ok
    }

    /// 重新启用随 App 打包的内置音源（清除用户此前「主动移除」的标记）。
    @discardableResult
    func restoreBuiltinLxSource() -> Bool {
        let ok = LxSourceEngine.shared.restoreBuiltinScript()
        lxScriptName = LxSourceEngine.shared.scriptName
        lxScriptIsBuiltin = LxSourceEngine.shared.isBuiltinSource
        return ok
    }

    /// 移除当前音源脚本；持久记录用户选择，避免内置音源在下次启动时自动恢复。
    func removeCurrentLxSource() {
        LxSourceEngine.shared.clearScript()
        lxScriptName = ""
        lxScriptIsBuiltin = false
    }
}
