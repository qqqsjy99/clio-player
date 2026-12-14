package btm.m.auraplayer.data

import btm.m.auraplayer.ui.filterPlaylistSongs
import btm.m.auraplayer.ui.filterPlaylistSongsCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class P1SearchAndHomeOptimizationTest {

    private fun syntheticLibrary(count: Int): List<Song> = List(count) { i ->
        val albumId = (i / 10).toLong() + 1L
        val artistId = (i / 40).toLong() + 1L
        val volume = if (i % 7 == 0) "sd-card" else "external_primary"
        Song(
            id = i.toLong() + 1L,
            title = "Synthetic Track $i ${if (i % 25 == 0) "Café" else "Echo"}",
            artist = "Artist $artistId",
            album = "Album $albumId",
            albumId = albumId,
            artistId = artistId,
            duration = 180_000L + (i % 90) * 1_000L,
            uri = "content://media/$volume/audio/media/$i",
            artwork = "aura-art://$i",
            added = 1_700_000_000L + (i % 500) * 10L,
            track = (i % 10) + 1,
            volume = volume,
            albumArtist = "AlbumArtist ${artistId % 20}",
        )
    }

    /** 基线版本的全局本地搜索逻辑（用于等价性对照与基准测试）。 */
    private fun legacyLocalMusicSearch(songs: List<Song>, request: MusicSearchRequest): CloudPage<MusicSearchHit> {
        val query = request.query
        val hits = mutableListOf<MusicSearchHit>()
        if (request.category in listOf(SearchCategory.ALL, SearchCategory.SONG)) hits += songs.filter {
            "${it.title} ${it.artist} ${it.album}".contains(query, true)
        }.map { MusicSearchHit(it.id, SearchCategory.SONG, it.title, "${it.artist} · ${it.album}", it.artwork, it, cloud = false) }
        if (request.category in listOf(SearchCategory.ALL, SearchCategory.ALBUM)) hits += songs.groupBy { "${it.volume}:${it.albumId}:${it.album}" }.values
            .filter { it.first().album.contains(query, true) }.map {
                val song = it.first()
                MusicSearchHit(song.albumId, SearchCategory.ALBUM, song.album, song.artist, song.artwork, song, cloud = false)
            }
        if (request.category in listOf(SearchCategory.ALL, SearchCategory.ARTIST)) hits += songs.groupBy { "${it.volume}:${it.artistId}:${it.artist}" }.values
            .filter { it.first().artist.contains(query, true) }.map {
                val song = it.first()
                MusicSearchHit(song.artistId, SearchCategory.ARTIST, song.artist, "", song.artwork, song, cloud = false)
            }
        return CloudPage(hits, hits.size, false)
    }

    /** 基线版本的主页聚合逻辑（用于等价性对照与基准测试）。 */
    private fun legacyHomeLibraryFrom(
        songs: List<Song>,
        favorites: Set<String>,
        lastPlayed: Map<String, Long>,
        counts: Map<String, Int>,
        addedCutoffSeconds: Long,
        playedCutoffMillis: Long,
    ): HomeLibrary {
        val recent = songs.filter { (lastPlayed[it.key] ?: 0L) > 0L }.sortedByDescending { lastPlayed[it.key] }
        val added = songs.filter { it.added > addedCutoffSeconds }.sortedByDescending { it.added }
        val most = songs.filter { (counts[it.key] ?: 0) > 0 }.sortedByDescending { counts[it.key] }.take(100)
        val allAlbums = songs.groupBy { "${it.volume}:${it.albumId}" }
        val allArtists = songs.groupBy { "${it.volume}:${it.artistId}" }
        fun albums(rankedSongs: List<Song>) = rankedSongs.groupBy { "${it.volume}:${it.albumId}" }.map { (key, tracks) ->
            val fullAlbum = allAlbums.getValue(key)
            MusicCollection("album:$key", tracks.first().album, tracks.first().artist, fullAlbum.sortedBy { it.track }, tracks.first().artwork)
        }
        fun artists(rankedSongs: List<Song>) = rankedSongs.groupBy { "${it.volume}:${it.artistId}" }.map { (key, tracks) ->
            MusicCollection("artist:$key", tracks.first().artist, "", allArtists.getValue(key), tracks.first().artwork)
        }
        val pool = songs.filter { (lastPlayed[it.key] ?: 0L) < playedCutoffMillis }
        return HomeLibrary(recent, added, most, songs.filter { it.key in favorites }, pool, artists(most), albums(most), artists(added), albums(added))
    }

    @Test
    fun cancellablePlaylistFilterMatchesSyncFilterAndHandlesUnicodeAndEmptyQuery() = runBlocking {
        val songs = listOf(
            Song(1L, "Café Résumé", "Björk", "Homogenic", albumArtist = "BJÖRK", uri = "local://1"),
            Song(2L, "晴天", "周杰伦", "叶惠美", uri = "local://2"),
            Song(3L, "晴天", "周杰伦", "叶惠美", uri = "local://2"), // 重复键保留顺序
            Song(4L, "Über Alles", "Straße", "München", uri = "local://4"),
        )
        assertSame(songs, filterPlaylistSongs(songs, ""))
        assertSame(songs, filterPlaylistSongsCancellable(songs, "   \t  "))

        val queries = listOf("café", "CAFÉ björk", "晴天", "周杰伦 叶惠美", "über münchen", "not-found")
        for (q in queries) {
            assertEquals(
                "Query mismatch for '$q'",
                filterPlaylistSongs(songs, q),
                filterPlaylistSongsCancellable(songs, q, Dispatchers.Default),
            )
        }

        // 验证取消不会泄露异常以外的状态
        val bigList = syntheticLibrary(10_000)
        val job = async(Dispatchers.Default) {
            filterPlaylistSongsCancellable(bigList, "Synthetic Album", Dispatchers.Default)
        }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }

    @Test
    fun localMusicSearchCacheMatchesLegacyAcrossAllCategoriesAndReusesIndex() {
        val songs = syntheticLibrary(600)
        val cache = LocalMusicSearchCache()
        val queries = listOf("Album 1", "Artist 3", "CAFÉ", "Track 42", "NonExistent")
        val categories = listOf(SearchCategory.ALL, SearchCategory.SONG, SearchCategory.ALBUM, SearchCategory.ARTIST, SearchCategory.LYRICS)

        for (query in queries) {
            for (category in categories) {
                val request = MusicSearchRequest(query = query, cloud = false, category = category)
                val expected = legacyLocalMusicSearch(songs, request)
                val actual = localMusicSearch(cache.getOrBuild(songs), request)
                assertEquals("Mismatch for query=$query category=$category", expected, actual)
            }
        }
        assertEquals(1, cache.buildCount)

        // 库更新为新版本时应自动失效并重建一次
        val updatedSongs = songs + songs.first().copy(id = 99_999L, title = "Brand New Track", uri = "content://media/new/99999")
        val foundNew = localMusicSearch(cache.getOrBuild(updatedSongs), MusicSearchRequest("Brand New", false, SearchCategory.SONG))
        assertEquals(1, foundNew.items.size)
        assertEquals(2, cache.buildCount)
    }

    @Test
    fun homeLibraryCacheMatchesLegacyExactlyIncludingTiesAndVolumes() {
        val songs = syntheticLibrary(500)
        val favorites = songs.filterIndexed { i, _ -> i % 13 == 0 }.mapTo(hashSetOf()) { it.key }
        val lastPlayed = songs.withIndex().filter { it.index % 5 == 0 }
            .associate { (i, song) -> song.key to (1_700_000_000_000L + (i % 7) * 1_000L) }
        val counts = songs.withIndex().filter { it.index % 3 == 0 }
            .associate { (i, song) -> song.key to ((i % 9) + 1) }

        val cache = HomeLibraryCache()
        val expected = legacyHomeLibraryFrom(songs, favorites, lastPlayed, counts, 1_700_002_000L, 1_700_000_003_000L)
        val actual1 = HomeLibrary.from(cache.getOrBuild(songs), favorites, lastPlayed, counts, 1_700_002_000L, 1_700_000_003_000L)
        assertEquals(expected, actual1)
        assertEquals(1, cache.buildCount)

        // 模拟播放一首歌导致历史变化，但库本身不变：静态分组索引应被复用
        val updatedCounts = counts + (songs[0].key to 99)
        val updatedRecent = lastPlayed + (songs[0].key to 1_800_000_000_000L)
        val expected2 = legacyHomeLibraryFrom(songs, favorites, updatedRecent, updatedCounts, 1_700_002_000L, 1_700_000_003_000L)
        val actual2 = HomeLibrary.from(cache.getOrBuild(songs), favorites, updatedRecent, updatedCounts, 1_700_002_000L, 1_700_000_003_000L)
        assertEquals(expected2, actual2)
        assertEquals(1, cache.buildCount)
    }

    @Test
    fun decodeLibraryPlaybackStatsParsesBatchSnapshotCorrectly() {
        val raw = mapOf<String, Any>(
            "recent.local:1" to 123456L,
            "recent.local:zero" to 0L,
            "count.local:1" to 7,
            "count.local:zero" to 0,
            "playlists" to "[]",
            "favorites" to setOf("local:1"),
        )
        val (recent, counts) = decodeLibraryPlaybackStats(raw)
        assertEquals(mapOf("local:1" to 123456L), recent)
        assertEquals(mapOf("local:1" to 7), counts)
    }

    @Test
    fun benchmarkTenThousandTracksGlobalSearchAndHomeRefresh() {
        val songs = syntheticLibrary(10_000)
        val queries = listOf("Album 1", "Album 12", "Artist 5", "Track 99", "Café", "Echo", "Artist 20", "Album 50")

        // 1. 全局本地搜索 A/B（10,000 首 × 24 次输入查询）
        val searchCache = LocalMusicSearchCache()
        // 首次冷建索引计入优化总耗时，随后连续查询直接复用
        val legacySearchStart = System.nanoTime()
        var legacyHits = 0
        repeat(3) {
            for (q in queries) {
                legacyHits += legacyLocalMusicSearch(songs, MusicSearchRequest(q, false, SearchCategory.ALL)).items.size
            }
        }
        val legacySearchMs = (System.nanoTime() - legacySearchStart) / 1_000_000.0

        val optSearchStart = System.nanoTime()
        var optHits = 0
        repeat(3) {
            for (q in queries) {
                optHits += localMusicSearch(searchCache.getOrBuild(songs), MusicSearchRequest(q, false, SearchCategory.ALL)).items.size
            }
        }
        val optSearchMs = (System.nanoTime() - optSearchStart) / 1_000_000.0
        assertEquals(legacyHits, optHits)
        assertEquals(1, searchCache.buildCount)

        // 2. 主页聚合 A/B（10,000 首 × 10 次切歌刷新主页）
        val favorites = songs.take(200).mapTo(hashSetOf()) { it.key }
        val baseRecent = songs.take(300).associate { it.key to 1_700_000_000_000L }
        val baseCounts = songs.take(300).associate { it.key to 5 }

        val legacyHomeStart = System.nanoTime()
        repeat(10) { step ->
            val r = baseRecent + (songs[step].key to (1_700_000_001_000L + step))
            val c = baseCounts + (songs[step].key to (6 + step))
            legacyHomeLibraryFrom(songs, favorites, r, c, 1_700_002_000L, 1_700_000_000_500L)
        }
        val legacyHomeMs = (System.nanoTime() - legacyHomeStart) / 1_000_000.0

        val homeCache = HomeLibraryCache()
        val optHomeStart = System.nanoTime()
        repeat(10) { step ->
            val r = baseRecent + (songs[step].key to (1_700_000_001_000L + step))
            val c = baseCounts + (songs[step].key to (6 + step))
            HomeLibrary.from(homeCache.getOrBuild(songs), favorites, r, c, 1_700_002_000L, 1_700_000_000_500L)
        }
        val optHomeMs = (System.nanoTime() - optHomeStart) / 1_000_000.0
        assertEquals(1, homeCache.buildCount)

        println(
            "BENCH_SEARCH_HOME_10000: searchLegacyMs=${"%.2f".format(legacySearchMs)} searchOptMs=${"%.2f".format(optSearchMs)} indexBuilds=${searchCache.buildCount} | " +
                "homeLegacyMs=${"%.2f".format(legacyHomeMs)} homeOptMs=${"%.2f".format(optHomeMs)} homeIndexBuilds=${homeCache.buildCount}",
        )
    }
}
