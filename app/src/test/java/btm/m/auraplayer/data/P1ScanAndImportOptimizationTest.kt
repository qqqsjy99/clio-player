package btm.m.auraplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class P1ScanAndImportOptimizationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun synthSongs(count: Int): List<Song> = List(count) { i ->
        Song(
            id = i.toLong() + 1L,
            title = "Local Track $i",
            artist = "Artist ${i % 100}",
            album = "Album ${i % 50}",
            albumId = (i % 50).toLong(),
            artistId = (i % 100).toLong(),
            duration = 200_000L + i,
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Ftrack_$i.flac",
            artwork = "aura-art://local/$i",
            relativePath = "Music/Folder${i % 20}/",
            added = 1_700_000_000L + i,
            track = (i % 12) + 1,
            volume = "external_primary",
            year = 2024,
            modified = 1_700_000_000L + i,
            fileName = "track_$i.flac",
            size = 20_000_000L + i,
        )
    }

    @Test
    fun manualImportAddAllAndLoadEliminatesSecondReadAndMatchesLoad() {
        var rawPrefs: String? = null
        var readCount = 0
        var writeCount = 0
        val readableUris = hashSetOf("content://audio/1", "content://audio/2", "content://audio/3")
        val repo = ManualImportRepository(
            readRaw = { readCount++; rawPrefs },
            writeRaw = { writeCount++; rawPrefs = it },
            isReadableUri = { it in readableUris },
            clockMs = { 1_700_000_000_000L },
        )

        val batch1 = listOf(
            ManualAudioDraft("content://audio/1", "a.wav", "Song A", "Art", "Alb", 10_000L, ""),
            ManualAudioDraft("content://audio/dead", "dead.wav", "Dead", "Art", "Alb", 10_000L, ""),
        )
        val res1 = repo.addAllAndLoad(batch1)
        assertEquals(2, res1.addedCount)
        assertEquals(1, res1.songs.size)
        assertEquals("Song A", res1.songs.single().title)
        assertEquals(1, readCount)
        assertEquals(1, writeCount)

        readCount = 0
        writeCount = 0
        val batch2 = listOf(
            ManualAudioDraft("content://audio/2", "b.wav", "", "Art2", "Alb2", 20_000L, ""),
            ManualAudioDraft("content://audio/3", "c.wav", "Song C", "Art3", "Alb3", 30_000L, ""),
        )
        val res2 = repo.addAllAndLoad(batch2)
        assertEquals(2, res2.addedCount)
        assertEquals(1, readCount) // 相比旧版 addAll()+load() 省掉 1 次完整回读与反序列化
        assertEquals(1, writeCount)
        assertEquals(listOf("Song A", "b", "Song C"), res2.songs.map { it.title })
        assertEquals(res2.songs, repo.load())
    }

    @Test
    fun localLibraryCacheSkipsBigJsonRewriteWhenSongsUnchangedAndPreservesEmptyFirstSuccess() {
        val dir = tempFolder.newFolder("cache-test")
        val cache = LocalLibraryCache(dir)
        val folders = listOf("content://tree/music1", "content://tree/music2")

        // 1. 空目录首次扫描成功：应落盘并保留 scannedAt > 0
        val emptyOutcome = cache.saveIfLatest(1L, emptyList(), folders, scannedAt = 1000L)
        assertEquals(LocalLibraryCache.SaveOutcome.FULL_WRITE, emptyOutcome)
        assertEquals(1, cache.songsFileWriteCount)
        assertEquals(1, cache.metaFileWriteCount)

        val reloadedEmpty = LocalLibraryCache(dir).loadSnapshot()
        assertTrue(reloadedEmpty.songs.isEmpty())
        assertEquals(folders.toSet(), reloadedEmpty.folderUris)
        assertEquals(1000L, reloadedEmpty.scannedAt)

        // 2. 写入曲目集合
        val songs = synthSongs(20)
        assertEquals(
            LocalLibraryCache.SaveOutcome.FULL_WRITE,
            cache.saveIfLatest(2L, songs, folders, scannedAt = 2000L),
        )
        assertEquals(2, cache.songsFileWriteCount)

        // 3. 无变化重扫：必须跳过大曲目文件重写，仅更新轻量扫描标记
        val songsFile = File(dir, "local-library-cache.json")
        val beforeMtime = songsFile.lastModified()
        val unchangedOutcome = cache.saveIfLatest(3L, songs, folders + "content://tree/music3", scannedAt = 3000L)
        assertEquals(LocalLibraryCache.SaveOutcome.META_ONLY, unchangedOutcome)
        assertEquals(2, cache.songsFileWriteCount)
        assertEquals(3, cache.metaFileWriteCount)
        assertEquals(beforeMtime, songsFile.lastModified())

        // 重启后应恢复完整曲目 + 最新 folders + 最新 scannedAt
        val reloaded = LocalLibraryCache(dir).loadSnapshot()
        assertEquals(songs, reloaded.songs)
        assertEquals((folders + "content://tree/music3").toSet(), reloaded.folderUris)
        assertEquals(3000L, reloaded.scannedAt)

        // 4. 过期任务竞态保护：代次 2 晚于代次 3 到达时不得覆盖新快照
        val staleOutcome = cache.saveIfLatest(2L, songs.take(1), listOf("content://tree/old"), scannedAt = 1500L)
        assertEquals(LocalLibraryCache.SaveOutcome.SKIPPED_STALE, staleOutcome)
        assertEquals(2, cache.songsFileWriteCount)
        val stillFresh = LocalLibraryCache(dir).loadSnapshot()
        assertEquals(songs, stillFresh.songs)
        assertEquals(3000L, stillFresh.scannedAt)

        // 5. 标签变化（曲目字段改动）应正确触发全量写盘
        val edited = songs.toMutableList().apply { this[0] = this[0].copy(title = "Retagged Title") }
        assertEquals(
            LocalLibraryCache.SaveOutcome.FULL_WRITE,
            cache.saveIfLatest(4L, edited, folders, scannedAt = 4000L),
        )
        assertEquals(3, cache.songsFileWriteCount)
        assertEquals("Retagged Title", LocalLibraryCache(dir).loadSnapshot().songs[0].title)
    }

    @Test
    fun localLibraryCacheRemainsBackwardCompatibleWithLegacyFormats() {
        val dir = tempFolder.newFolder("legacy-cache")
        val song = synthSongs(1).single()
        val legacyFile = File(dir, "local-library-cache.json")
        // 旧版 v1 纯 JSONArray
        val array = JSONArray().put(
            JSONObject()
                .put("id", song.id)
                .put("title", song.title)
                .put("artist", song.artist)
                .put("album", song.album)
                .put("uri", song.uri),
        )
        legacyFile.writeText(array.toString(), Charsets.UTF_8)
        val snap1 = LocalLibraryCache(dir).loadSnapshot()
        assertEquals(1, snap1.songs.size)
        assertEquals(song.title, snap1.songs[0].title)

        // 旧版 v2 单文件 JSONObject（无 meta 文件）
        val v2 = JSONObject()
            .put("version", 2)
            .put("scannedAt", 9999L)
            .put("folders", JSONArray(listOf("content://tree/legacy")))
            .put("songs", array)
        legacyFile.writeText(v2.toString(), Charsets.UTF_8)
        val snap2 = LocalLibraryCache(dir).loadSnapshot()
        assertEquals(1, snap2.songs.size)
        assertEquals(setOf("content://tree/legacy"), snap2.folderUris)
        assertEquals(9999L, snap2.scannedAt)
    }

    @Test
    fun benchmarkTwentyFoldersIndexSharingAndTenThousandUnchangedRescanWrite() {
        val songs = synthSongs(10_000)
        val settings = Appearance()
        val folders = List(20) { "content://tree/folder_$it" }

        // A/B 1: 20 目录共享单次 previousByUri + filenameMatcher vs 每目录重建
        val legacyIndexStart = System.nanoTime()
        var legacyLookups = 0
        repeat(20) {
            val matcher = settings.filenameBlockRules.compile()
            val byUri = songs.associateBy { it.uri }
            if (!matcher.blocks(songs[it].fileName) && byUri[songs[it].uri] != null) legacyLookups++
        }
        val legacyIndexMs = (System.nanoTime() - legacyIndexStart) / 1_000_000.0

        val optIndexStart = System.nanoTime()
        var optLookups = 0
        val sharedContext = MediaLibrary.ScanContext(
            settings = settings,
            previousByUri = songs.associateBy { it.uri },
        )
        repeat(20) {
            if (!sharedContext.filenameMatcher.blocks(songs[it].fileName) && sharedContext.previousByUri[songs[it].uri] != null) optLookups++
        }
        val optIndexMs = (System.nanoTime() - optIndexStart) / 1_000_000.0
        assertEquals(legacyLookups, optLookups)

        // A/B 2: 10,000 首无变化重扫写盘（整库重写 vs 仅写轻量 meta）
        val legacyDir = tempFolder.newFolder("bench-legacy")
        val optDir = tempFolder.newFolder("bench-opt")
        val optCache = LocalLibraryCache(optDir)
        optCache.saveIfLatest(1L, songs, folders, scannedAt = 1000L)
        val fullJsonBytes = File(optDir, "local-library-cache.json").length()

        val legacyWriteStart = System.nanoTime()
        repeat(5) { step ->
            // 每次新建 LocalLibraryCache 实例且不 loadSnapshot，模拟旧版无条件整库 JSON 写盘
            LocalLibraryCache(legacyDir).save(songs, folders, scannedAt = 2000L + step)
        }
        val legacyWriteMs = (System.nanoTime() - legacyWriteStart) / 1_000_000.0

        val optWriteStart = System.nanoTime()
        repeat(5) { step ->
            val outcome = optCache.saveIfLatest(2L + step, songs, folders, scannedAt = 2000L + step)
            assertEquals(LocalLibraryCache.SaveOutcome.META_ONLY, outcome)
        }
        val optWriteMs = (System.nanoTime() - optWriteStart) / 1_000_000.0
        val metaBytes = File(optDir, "local-library-meta.json").length()

        println(
            "BENCH_SCAN_10000x20: indexLegacyMs=${"%.2f".format(legacyIndexMs)} indexOptMs=${"%.2f".format(optIndexMs)} | " +
                "write5xLegacyMs=${"%.2f".format(legacyWriteMs)} bytesPerWrite=$fullJsonBytes | " +
                "write5xOptMs=${"%.2f".format(optWriteMs)} metaBytesPerWrite=$metaBytes songsFileWrites=${optCache.songsFileWriteCount}",
        )
        assertEquals(1, optCache.songsFileWriteCount)
        assertTrue(metaBytes < fullJsonBytes / 100)
    }
}
