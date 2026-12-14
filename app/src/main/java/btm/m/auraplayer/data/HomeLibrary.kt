// SPDX-License-Identifier: GPL-3.0-or-later
// Home data ordering ported from Retro Music Repository, LastAddedRepository and TopPlayedRepository.
package btm.m.auraplayer.data

/**
 * 主页聚合的静态曲库分组快照：
 * 按曲库版本一次性完成全库专辑分组（含按 track 排序）和艺人分组，
 * 后续播放历史或收藏变更时直接复用，不再重复全库 groupBy 和专辑内排序。
 */
internal class HomeLibraryIndex private constructor(
    val songs: List<Song>,
    val allAlbumsSorted: Map<String, List<Song>>,
    val allArtists: Map<String, List<Song>>,
) {
    companion object {
        internal fun albumKeyOf(song: Song): String = "${song.volume}:${song.albumId}"
        internal fun artistKeyOf(song: Song): String = "${song.volume}:${song.artistId}"

        fun build(songs: List<Song>): HomeLibraryIndex {
            val rawAlbums = LinkedHashMap<String, MutableList<Song>>()
            val artists = LinkedHashMap<String, MutableList<Song>>()
            for (song in songs) {
                rawAlbums.getOrPut(albumKeyOf(song)) { ArrayList() }.add(song)
                artists.getOrPut(artistKeyOf(song)) { ArrayList() }.add(song)
            }
            val sortedAlbums = HashMap<String, List<Song>>(rawAlbums.size)
            for ((key, tracks) in rawAlbums) {
                sortedAlbums[key] = if (tracks.size > 1) tracks.sortedBy { it.track } else tracks
            }
            return HomeLibraryIndex(songs, sortedAlbums, artists)
        }
    }
}

/**
 * 线程安全的主页静态库分组缓存：按 songs 引用复用，同时在 addedCutoffSeconds 未变时复用最近添加切片。
 */
internal class HomeLibraryCache {
    private val lock = Any()
    private var cachedSongsRef: List<Song>? = null
    private var cachedSize: Int = -1
    private var cachedFirst: Song? = null
    private var cachedLast: Song? = null
    private var cachedIndex: HomeLibraryIndex? = null

    /** 记录静态分组索引重建次数，供单测和基准核验。 */
    @Volatile
    var buildCount: Int = 0
        private set

    fun getOrBuild(songs: List<Song>): HomeLibraryIndex {
        val first = songs.firstOrNull()
        val last = songs.lastOrNull()
        synchronized(lock) {
            val existing = cachedIndex
            if (existing != null &&
                cachedSongsRef === songs &&
                cachedSize == songs.size &&
                cachedFirst === first &&
                cachedLast === last
            ) {
                return existing
            }
        }
        val built = HomeLibraryIndex.build(songs)
        synchronized(lock) {
            cachedSongsRef = songs
            cachedSize = songs.size
            cachedFirst = first
            cachedLast = last
            cachedIndex = built
            buildCount++
        }
        return built
    }

    fun clear() {
        synchronized(lock) {
            cachedSongsRef = null
            cachedSize = -1
            cachedFirst = null
            cachedLast = null
            cachedIndex = null
        }
    }
}

private val defaultHomeLibraryCache = HomeLibraryCache()

/** All section membership comes from the visible MediaStore library and actual playback history. */
data class HomeLibrary(
    val history: List<Song> = emptyList(),
    val added: List<Song> = emptyList(),
    val mostPlayed: List<Song> = emptyList(),
    val favorites: List<Song> = emptyList(),
    val suggestionPool: List<Song> = emptyList(),
    val topArtists: List<MusicCollection> = emptyList(),
    val topAlbums: List<MusicCollection> = emptyList(),
    val recentArtists: List<MusicCollection> = emptyList(),
    val recentAlbums: List<MusicCollection> = emptyList(),
) {
    companion object {
        fun from(
            songs: List<Song>,
            favorites: Set<String>,
            lastPlayed: Map<String, Long>,
            counts: Map<String, Int>,
            addedCutoffSeconds: Long,
            playedCutoffMillis: Long,
        ): HomeLibrary = from(
            index = defaultHomeLibraryCache.getOrBuild(songs),
            favorites = favorites,
            lastPlayed = lastPlayed,
            counts = counts,
            addedCutoffSeconds = addedCutoffSeconds,
            playedCutoffMillis = playedCutoffMillis,
        )

        internal fun from(
            index: HomeLibraryIndex,
            favorites: Set<String>,
            lastPlayed: Map<String, Long>,
            counts: Map<String, Int>,
            addedCutoffSeconds: Long,
            playedCutoffMillis: Long,
        ): HomeLibrary {
            val songs = index.songs
            val recent = ArrayList<Song>()
            val added = ArrayList<Song>()
            val mostCandidates = ArrayList<Song>()
            val favoriteSongs = ArrayList<Song>()
            val pool = ArrayList<Song>()

            // 单次遍历提取全部曲目维度切片，严格保持原始 songs 顺序，确保后续稳定排序同分顺序完全一致。
            for (song in songs) {
                val key = song.key
                val playedAt = lastPlayed[key] ?: 0L
                if (playedAt > 0L) recent.add(song)
                if (playedAt < playedCutoffMillis) pool.add(song)
                if (song.added > addedCutoffSeconds) added.add(song)
                if ((counts[key] ?: 0) > 0) mostCandidates.add(song)
                if (key in favorites) favoriteSongs.add(song)
            }

            recent.sortByDescending { lastPlayed[it.key] }
            added.sortByDescending { it.added }
            mostCandidates.sortByDescending { counts[it.key] }
            val most = if (mostCandidates.size > 100) mostCandidates.subList(0, 100).toList() else mostCandidates

            fun albums(rankedSongs: List<Song>): List<MusicCollection> {
                if (rankedSongs.isEmpty()) return emptyList()
                val seen = HashSet<String>()
                val out = ArrayList<MusicCollection>()
                for (song in rankedSongs) {
                    val key = HomeLibraryIndex.albumKeyOf(song)
                    if (seen.add(key)) {
                        val fullAlbum = index.allAlbumsSorted.getValue(key)
                        out.add(MusicCollection("album:$key", song.album, song.artist, fullAlbum, song.artwork))
                    }
                }
                return out
            }

            fun artists(rankedSongs: List<Song>): List<MusicCollection> {
                if (rankedSongs.isEmpty()) return emptyList()
                val seen = HashSet<String>()
                val out = ArrayList<MusicCollection>()
                for (song in rankedSongs) {
                    val key = HomeLibraryIndex.artistKeyOf(song)
                    if (seen.add(key)) {
                        out.add(MusicCollection("artist:$key", song.artist, "", index.allArtists.getValue(key), song.artwork))
                    }
                }
                return out
            }

            return HomeLibrary(
                history = recent,
                added = added,
                mostPlayed = most,
                favorites = favoriteSongs,
                suggestionPool = pool,
                topArtists = artists(most),
                topAlbums = albums(most),
                recentArtists = artists(added),
                recentAlbums = albums(added),
            )
        }
    }
}
