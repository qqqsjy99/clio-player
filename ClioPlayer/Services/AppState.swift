import Foundation
import SwiftUI

@MainActor
final class AppState: ObservableObject {
    @Published var audio = AudioPlayerManager()
    @Published var settings: AuraSettings = AuraSettings.load()
    @Published var sleepRemainingSeconds: Int = 0
    private var sleepTimerTask: Task<Void, Never>?

    // Home & Cloud
    @Published var recommendedPlaylists: [CloudPlaylist] = []
    @Published var recommendedSongs: [Song] = []
    @Published var recentSongs: [Song] = []
    @Published var cloudCharts: [CloudPlaylist] = [
        CloudPlaylist(id: "netease:19723756", title: "飙升榜", subtitle: "每天更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:3779629", title: "新歌榜", subtitle: "每天更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:2884035", title: "原创榜", subtitle: "每周四更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:3778678", title: "热歌榜", subtitle: "每周四更新", artworkURL: "", provider: .netease, trackCount: 200)
    ]
    @Published var isLoadingHome: Bool = false

    // Local Library & Favorites
    @Published var localSongs: [Song] = []
    @Published var favoriteIds: Set<String> = []
    @Published var favoriteSongs: [Song] = []

    // Search
    @Published var searchQuery: String = ""
    @Published var searchIsCloud: Bool = true
    @Published var searchScope: SearchScope = .all
    @Published var searchResults: [Song] = []
    @Published var isSearching: Bool = false

    // Playback Queue
    @Published var queue: [Song] = []
    @Published var currentIndex: Int = -1
    @Published var repeatMode: RepeatMode = .all
    @Published var preferredQuality: StreamQuality = .lossless
    @Published var lyrics: [LyricLine] = []
    @Published var isResolvingStream: Bool = false
    @Published var playbackError: String?

    // Accounts & LX Source
    @Published var neteaseCookie: String = ""
    @Published var qqCookie: String = ""
    @Published var lxScriptName: String = ""

    private var playTask: Task<Void, Never>?
    private var searchTask: Task<Void, Never>?

    var currentSong: Song? {
        guard queue.indices.contains(currentIndex) else { return nil }
        return queue[currentIndex]
    }

    init() {
        neteaseCookie = UserDefaults.standard.string(forKey: "clio.netease.cookie") ?? ""
        qqCookie = UserDefaults.standard.string(forKey: "clio.qq.cookie") ?? ""
        if let rawQ = UserDefaults.standard.string(forKey: "clio.preferredQuality"),
           let q = StreamQuality(rawValue: rawQ) {
            preferredQuality = q
        }
        let favs = UserDefaults.standard.stringArray(forKey: "clio.favorites") ?? []
        favoriteIds = Set(favs)
        if let scope = SearchScope(rawValue: settings.cloudDefaultSearchScope) {
            searchScope = scope
        }
        audio.setPlaybackRate(Float(settings.playbackSpeed))

        audio.onTrackEnded = { [weak self] in
            self?.handleTrackEnded()
        }
        audio.onNextCommand = { [weak self] in
            self?.playNext()
        }
        audio.onPreviousCommand = { [weak self] in
            self?.playPrevious()
        }
    }

    func updateSettings(_ mutate: (inout AuraSettings) -> Void) {
        var next = settings
        mutate(&next)
        settings = next
        next.save()
        audio.setPlaybackRate(Float(next.playbackSpeed))
        if let scope = SearchScope(rawValue: next.cloudDefaultSearchScope) {
            searchScope = scope
        }
    }

    func setSleepTimer(minutes: Int) {
        sleepTimerTask?.cancel()
        if minutes <= 0 {
            sleepRemainingSeconds = 0
            return
        }
        sleepRemainingSeconds = minutes * 60
        sleepTimerTask = Task {
            while sleepRemainingSeconds > 0 && !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { return }
                sleepRemainingSeconds -= 1
            }
            if !Task.isCancelled && sleepRemainingSeconds == 0 && audio.isPlaying {
                audio.togglePlayPause()
            }
        }
    }

    func clearHomeCache() {
        try? FileManager.default.removeItem(at: snapshotURL())
        URLCache.shared.removeAllCachedResponses()
    }

    func bootstrap() async {
        LxSourceEngine.shared.loadSavedScriptIfPresent()
        lxScriptName = LxSourceEngine.shared.scriptName
        localSongs = LocalLibraryManager.shared.loadSongs()
        loadRecentAndFavorites()
        loadHomeSnapshot()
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
        if let data = try? JSONEncoder().encode(next) {
            try? data.write(to: recentFileURL(), options: .atomic)
        }
    }

    // MARK: - Home Snapshot + Refresh

    private func snapshotURL() -> URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("cloud_home_snapshot.json")
    }

    private struct HomeSnapshot: Codable {
        let playlists: [CloudPlaylist]
        let songs: [Song]
    }

    private func loadHomeSnapshot() {
        guard let data = try? Data(contentsOf: snapshotURL()),
              let snap = try? JSONDecoder().decode(HomeSnapshot.self, from: data) else { return }
        if recommendedPlaylists.isEmpty { recommendedPlaylists = snap.playlists }
        if recommendedSongs.isEmpty { recommendedSongs = snap.songs }
    }

    func refreshHome() async {
        isLoadingHome = true
        let result = await CloudMusicService.shared.fetchNeteaseHome(cookie: neteaseCookie)
        if !result.playlists.isEmpty { recommendedPlaylists = result.playlists }
        if !result.newSongs.isEmpty { recommendedSongs = result.newSongs }
        isLoadingHome = false
        if !recommendedPlaylists.isEmpty || !recommendedSongs.isEmpty {
            let snap = HomeSnapshot(playlists: recommendedPlaylists, songs: recommendedSongs)
            if let data = try? JSONEncoder().encode(snap) {
                try? data.write(to: snapshotURL(), options: .atomic)
            }
        }
    }

    // MARK: - Search

    func performSearch() {
        searchTask?.cancel()
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        if query.isEmpty {
            searchResults = []
            isSearching = false
            return
        }
        if !searchIsCloud {
            let lower = query.lowercased()
            searchResults = localSongs.filter {
                $0.title.lowercased().contains(lower) ||
                $0.artist.lowercased().contains(lower) ||
                $0.album.lowercased().contains(lower)
            }
            isSearching = false
            return
        }
        isSearching = true
        searchTask = Task {
            try? await Task.sleep(nanoseconds: 280_000_000)
            guard !Task.isCancelled else { return }
            let hits = await CloudMusicService.shared.search(
                query: query,
                scope: searchScope,
                cookieNetease: neteaseCookie,
                cookieQq: qqCookie
            )
            guard !Task.isCancelled else { return }
            searchResults = hits
            isSearching = false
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
        lyrics = []
        playbackError = nil
        playTask?.cancel()
        isResolvingStream = true

        playTask = Task {
            async let lyricTask = CloudMusicService.shared.fetchLyrics(for: song)
            let resolved = await CloudMusicService.shared.resolvePlayableStream(
                for: song,
                requestedQuality: preferredQuality,
                neteaseCookie: neteaseCookie
            )
            guard !Task.isCancelled else { return }
            isResolvingStream = false
            if let resolved {
                audio.playURL(resolved.url, song: song, quality: resolved.actualQuality, seekMs: seekMs, autoPlay: autoPlay)
                recordRecent(song)
            } else {
                playbackError = "暂无可用音源，请导入 LX 音源脚本或检查网络"
            }
            let fetchedLyrics = await lyricTask
            if !Task.isCancelled, currentSong?.id == song.id {
                lyrics = fetchedLyrics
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
        if repeatMode == .one {
            audio.seek(toMs: 0)
            audio.togglePlayPause()
            if !audio.isPlaying { audio.togglePlayPause() }
        } else {
            playNext()
        }
    }

    // MARK: - Favorites & Local

    func isFavorite(_ song: Song) -> Bool {
        favoriteIds.contains(song.id)
    }

    func toggleFavorite(_ song: Song) {
        if favoriteIds.contains(song.id) {
            favoriteIds.remove(song.id)
            favoriteSongs.removeAll { $0.id == song.id }
        } else {
            favoriteIds.insert(song.id)
            favoriteSongs.insert(song, at: 0)
        }
        UserDefaults.standard.set(Array(favoriteIds), forKey: "clio.favorites")
        if let data = try? JSONEncoder().encode(favoriteSongs) {
            try? data.write(to: favoritesFileURL(), options: .atomic)
        }
    }

    func importLocalFiles(_ urls: [URL]) async {
        let added = await LocalLibraryManager.shared.importFiles(urls)
        let existingIds = Set(localSongs.map(\.id))
        let merged = localSongs + added.filter { !existingIds.contains($0.id) }
        localSongs = merged
        LocalLibraryManager.shared.saveSongs(merged)
    }

    func deleteLocalSong(_ song: Song) {
        LocalLibraryManager.shared.deleteSong(song)
        localSongs.removeAll { $0.id == song.id }
        LocalLibraryManager.shared.saveSongs(localSongs)
    }

    // MARK: - Accounts & LX

    func saveNeteaseCookie(_ cookie: String) {
        neteaseCookie = cookie
        UserDefaults.standard.set(cookie, forKey: "clio.netease.cookie")
        Task { await refreshHome() }
    }

    func saveQqCookie(_ cookie: String) {
        qqCookie = cookie
        UserDefaults.standard.set(cookie, forKey: "clio.qq.cookie")
    }

    func importLxScript(from url: URL) -> Bool {
        let accessing = url.startAccessingSecurityScopedResource()
        defer { if accessing { url.stopAccessingSecurityScopedResource() } }
        guard let code = try? String(contentsOf: url, encoding: .utf8) else { return false }
        let ok = LxSourceEngine.shared.loadScript(code: code, name: url.lastPathComponent)
        lxScriptName = LxSourceEngine.shared.scriptName
        return ok
    }
}
