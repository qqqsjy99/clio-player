package btm.m.auraplayer.data

/**
 * 本地全局搜索的静态库快照：
 * 预构建不随查询变化的歌曲匹配文本、专辑分组（首曲目）与艺人分组（首曲目），
 * 按库版本复用，避免每次键入重新全量 groupBy 和拼接字段。
 */
internal class LocalMusicSearchIndex private constructor(
    val songEntries: List<SongEntry>,
    val albumEntries: List<AlbumEntry>,
    val artistEntries: List<ArtistEntry>,
) {
    data class SongEntry(
        val haystack: String,
        val hit: MusicSearchHit,
    )

    data class AlbumEntry(
        val album: String,
        val hit: MusicSearchHit,
    )

    data class ArtistEntry(
        val artist: String,
        val hit: MusicSearchHit,
    )

    fun search(request: MusicSearchRequest): CloudPage<MusicSearchHit> {
        val query = request.query
        val hits = ArrayList<MusicSearchHit>()
        val category = request.category
        if (category == SearchCategory.ALL || category == SearchCategory.SONG) {
            for (entry in songEntries) {
                if (entry.haystack.contains(query, ignoreCase = true)) {
                    hits.add(entry.hit)
                }
            }
        }
        if (category == SearchCategory.ALL || category == SearchCategory.ALBUM) {
            for (entry in albumEntries) {
                if (entry.album.contains(query, ignoreCase = true)) {
                    hits.add(entry.hit)
                }
            }
        }
        if (category == SearchCategory.ALL || category == SearchCategory.ARTIST) {
            for (entry in artistEntries) {
                if (entry.artist.contains(query, ignoreCase = true)) {
                    hits.add(entry.hit)
                }
            }
        }
        return CloudPage(hits, hits.size, false)
    }

    companion object {
        fun build(songs: List<Song>): LocalMusicSearchIndex {
            val songEntries = ArrayList<SongEntry>(songs.size)
            val seenAlbums = HashSet<String>()
            val albumEntries = ArrayList<AlbumEntry>()
            val seenArtists = HashSet<String>()
            val artistEntries = ArrayList<ArtistEntry>()
            for (song in songs) {
                songEntries.add(
                    SongEntry(
                        haystack = "${song.title} ${song.artist} ${song.album}",
                        hit = MusicSearchHit(
                            id = song.id,
                            kind = SearchCategory.SONG,
                            title = song.title,
                            subtitle = "${song.artist} · ${song.album}",
                            artwork = song.artwork,
                            song = song,
                            cloud = false,
                        ),
                    ),
                )
                val albumKey = "${song.volume}:${song.albumId}:${song.album}"
                if (seenAlbums.add(albumKey)) {
                    albumEntries.add(
                        AlbumEntry(
                            album = song.album,
                            hit = MusicSearchHit(
                                id = song.albumId,
                                kind = SearchCategory.ALBUM,
                                title = song.album,
                                subtitle = song.artist,
                                artwork = song.artwork,
                                song = song,
                                cloud = false,
                            ),
                        ),
                    )
                }
                val artistKey = "${song.volume}:${song.artistId}:${song.artist}"
                if (seenArtists.add(artistKey)) {
                    artistEntries.add(
                        ArtistEntry(
                            artist = song.artist,
                            hit = MusicSearchHit(
                                id = song.artistId,
                                kind = SearchCategory.ARTIST,
                                title = song.artist,
                                subtitle = "",
                                artwork = song.artwork,
                                song = song,
                                cloud = false,
                            ),
                        ),
                    )
                }
            }
            return LocalMusicSearchIndex(songEntries, albumEntries, artistEntries)
        }
    }
}

/**
 * 线程安全的本地搜索索引缓存：当曲目列表引用与起止元素一致时直接复用静态分组。
 */
internal class LocalMusicSearchCache {
    private val lock = Any()
    private var cachedSongsRef: List<Song>? = null
    private var cachedSize: Int = -1
    private var cachedFirst: Song? = null
    private var cachedLast: Song? = null
    private var cachedIndex: LocalMusicSearchIndex? = null

    /** 记录静态索引构建次数，供单测和基准验证缓存命中。 */
    @Volatile
    var buildCount: Int = 0
        private set

    fun getOrBuild(songs: List<Song>): LocalMusicSearchIndex {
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
        val built = LocalMusicSearchIndex.build(songs)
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

private val defaultLocalMusicSearchCache = LocalMusicSearchCache()

internal fun localMusicSearch(songs: List<Song>, request: MusicSearchRequest): CloudPage<MusicSearchHit> =
    defaultLocalMusicSearchCache.getOrBuild(songs).search(request)

internal fun localMusicSearch(index: LocalMusicSearchIndex, request: MusicSearchRequest): CloudPage<MusicSearchHit> =
    index.search(request)
