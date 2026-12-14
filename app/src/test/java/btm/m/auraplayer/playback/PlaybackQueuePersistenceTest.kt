package btm.m.auraplayer.playback

import androidx.media3.common.Player
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PlaybackQueuePersistenceTest {

    private class InMemoryQueueStorage : QueuePreferenceStorage {
        private val data = linkedMapOf<String, Any>()
        var editCommitCount = 0
        var totalKeyWrites = 0
        var itemKeyWrites = 0
        var clearCount = 0

        @Synchronized
        fun seedRaw(key: String, value: Any) {
            data[key] = value
        }

        @Synchronized
        fun resetMetrics() {
            editCommitCount = 0
            totalKeyWrites = 0
            itemKeyWrites = 0
            clearCount = 0
        }

        @Synchronized
        fun hasKey(key: String): Boolean = key in data

        @Synchronized
        override fun getInt(key: String, defaultValue: Int): Int = (data[key] as? Int) ?: defaultValue

        @Synchronized
        override fun getLong(key: String, defaultValue: Long): Long = (data[key] as? Long) ?: defaultValue

        @Synchronized
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = (data[key] as? Boolean) ?: defaultValue

        @Synchronized
        override fun getString(key: String, defaultValue: String?): String? = (data[key] as? String) ?: defaultValue

        @Synchronized
        override fun edit(synchronous: Boolean, block: QueuePreferenceEditor.() -> Unit) {
            editCommitCount++
            object : QueuePreferenceEditor {
                override fun putInt(key: String, value: Int) {
                    data[key] = value
                    totalKeyWrites++
                }

                override fun putLong(key: String, value: Long) {
                    data[key] = value
                    totalKeyWrites++
                }

                override fun putBoolean(key: String, value: Boolean) {
                    data[key] = value
                    totalKeyWrites++
                }

                override fun putString(key: String, value: String) {
                    data[key] = value
                    totalKeyWrites++
                    if (key.startsWith("item.")) itemKeyWrites++
                }

                override fun remove(key: String) {
                    data.remove(key)
                    totalKeyWrites++
                }
            }.block()
        }

        /** 用于 A/B 对照的旧版全量清空+整条队列重写实现。 */
        @Synchronized
        fun legacySaveFullQueue(items: List<PersistedQueueItem>, checkpoint: PlaybackCheckpoint) {
            editCommitCount++
            clearCount++
            data.clear()
            data["count"] = items.size; totalKeyWrites++
            data["index"] = checkpoint.index; totalKeyWrites++
            data["position"] = checkpoint.position; totalKeyWrites++
            data["playing"] = checkpoint.playing; totalKeyWrites++
            data["repeatMode"] = checkpoint.repeatMode; totalKeyWrites++
            data["shuffle"] = checkpoint.shuffle; totalKeyWrites++
            for (index in items.indices) {
                data["item.$index"] = items[index].toJsonString()
                totalKeyWrites++
                itemKeyWrites++
            }
        }
    }

    private fun synthItem(
        i: Int,
        id: String = "local:track-$i",
        uri: String = "content://media/external_primary/audio/media/$i",
        title: String = "Track $i",
        artist: String = "Artist ${i % 50}",
    ) = PersistedQueueItem(
        id = id,
        uri = uri,
        title = title,
        artist = artist,
        album = "Album ${i % 20}",
        albumId = (i % 20).toLong(),
        artistId = (i % 50).toLong(),
        sourceId = 100L + i,
        artists = "[]",
        duration = 210_000L + i,
        artwork = "aura-art://track/$i",
    )

    @Test
    fun stripAuraManualQueryParameterRemovesOnlyManualOnAuraScheme() {
        assertEquals(
            "aura://netease/123?quality=lossless&title=Hello%20World",
            stripAuraManualQueryParameter("aura://netease/123?quality=lossless&manual=1&title=Hello%20World"),
        )
        assertEquals(
            "aura://netease/123",
            stripAuraManualQueryParameter("aura://netease/123?manual=1"),
        )
        assertEquals(
            "aura://netease/123#frag",
            stripAuraManualQueryParameter("aura://netease/123?manual=1#frag"),
        )
        assertEquals(
            "aura://qqmusic/abc?quality=hires&sourceSwitch=k1",
            stripAuraManualQueryParameter("aura://qqmusic/abc?manual=1&quality=hires&sourceSwitch=k1"),
        )
        assertEquals(
            "aura://netease/123?manual_flag=1&quality=standard",
            stripAuraManualQueryParameter("aura://netease/123?manual_flag=1&quality=standard"),
        )
        assertEquals(
            "content://media/external/audio/1?manual=1",
            stripAuraManualQueryParameter("content://media/external/audio/1?manual=1"),
        )
    }

    @Test
    fun emptyQueueNeverClearsPersistedQueueAndOnlySetsPlayingFalse() {
        val storage = InMemoryQueueStorage()
        val store = PlaybackQueueStore(storage)
        val items = List(3) { synthItem(it) }
        store.saveQueueContentAndCheckpoint(
            items,
            PlaybackCheckpoint(index = 1, position = 42_000L, playing = true, repeatMode = Player.REPEAT_MODE_ALL, shuffle = false),
            synchronous = true,
        )
        storage.resetMetrics()

        store.recordEmptyQueue(synchronous = true)
        assertEquals(0, storage.clearCount)
        assertEquals(0, storage.itemKeyWrites)
        assertFalse(storage.getBoolean("playing", true))
        assertEquals(3, storage.getInt("count", 0))

        val restored = PlaybackQueueStore(storage).restore()
        assertNotNull(restored)
        assertEquals(items, restored!!.items)
        assertEquals(1, restored.index)
        assertEquals(42_000L, restored.position)
        store.shutdown()
    }

    @Test
    fun checkpointOnlyEventsDoNotSerializeOrWriteQueueItems() {
        val storage = InMemoryQueueStorage()
        val store = PlaybackQueueStore(storage)
        val items = List(50) { synthItem(it) }
        store.saveQueueContentAndCheckpoint(
            items,
            PlaybackCheckpoint(index = 0, position = 0L, playing = true, repeatMode = Player.REPEAT_MODE_ALL, shuffle = false),
            synchronous = true,
        )
        storage.resetMetrics()

        // 模拟暂停、seek、切歌、缓冲/READY、循环和随机切换
        store.saveCheckpoint(PlaybackCheckpoint(0, 15_000L, false, Player.REPEAT_MODE_ALL, false), synchronous = true)
        store.saveCheckpoint(PlaybackCheckpoint(0, 30_000L, true, Player.REPEAT_MODE_ALL, false), synchronous = true)
        store.saveCheckpoint(PlaybackCheckpoint(5, 0L, true, Player.REPEAT_MODE_ONE, true), synchronous = true)
        // 即便误传了相同内容列表，也应退化为仅检查点写入
        store.saveQueueContentAndCheckpoint(
            items,
            PlaybackCheckpoint(5, 12_345L, false, Player.REPEAT_MODE_ONE, true),
            synchronous = true,
        )

        assertEquals(0, storage.itemKeyWrites)
        assertEquals(0, storage.clearCount)

        val restored = PlaybackQueueStore(storage).restore()
        assertNotNull(restored)
        assertEquals(items, restored!!.items)
        assertEquals(5, restored.index)
        assertEquals(12_345L, restored.position)
        assertEquals(Player.REPEAT_MODE_ONE, restored.repeatMode)
        assertTrue(restored.shuffle)
        store.shutdown()
    }

    @Test
    fun sameIdSourceSwitchAndSameUriTagEditTriggerIncrementalPersistenceAndRestore() {
        val storage = InMemoryQueueStorage()
        val store = PlaybackQueueStore(storage)
        val base = listOf(
            synthItem(0, id = "cloud:1001", uri = "aura://netease/1001?quality=lossless"),
            synthItem(1, id = "local:2", uri = "content://media/external_primary/audio/media/2", title = "Old Title"),
            synthItem(2, id = "local:3", uri = "content://media/external_primary/audio/media/3"),
        )
        store.saveQueueContentAndCheckpoint(
            base,
            PlaybackCheckpoint(0, 10_000L, true, Player.REPEAT_MODE_ALL, false),
            synchronous = true,
        )
        storage.resetMetrics()

        // 1. 同 ID 换源（URI 变化）
        val sourceSwitched = listOf(
            base[0].copy(uri = "aura://netease/1001?quality=lossless&sourceSwitch=alt-1"),
            base[1],
            base[2],
        )
        assertFalse(store.matchesBaselineQuickCheck(3, 0, sourceSwitched[0]))
        store.saveQueueContentAndCheckpoint(
            sourceSwitched,
            PlaybackCheckpoint(0, 10_000L, true, Player.REPEAT_MODE_ALL, false),
            synchronous = true,
        )
        assertEquals(1, storage.itemKeyWrites) // 仅序列化写入变更的第 0 项

        // 2. 同 URI 标签更新（title 变化）
        storage.resetMetrics()
        val tagUpdated = listOf(
            sourceSwitched[0],
            sourceSwitched[1].copy(title = "Edited Title", artist = "Edited Artist"),
            sourceSwitched[2],
        )
        store.saveQueueContentAndCheckpoint(
            tagUpdated,
            PlaybackCheckpoint(1, 22_000L, true, Player.REPEAT_MODE_ALL, false),
            synchronous = true,
        )
        assertEquals(1, storage.itemKeyWrites) // 仅序列化写入变更的第 1 项

        // 3. 队列收缩应清理旧尾项
        storage.resetMetrics()
        val shrunk = listOf(tagUpdated[0], tagUpdated[1])
        store.saveQueueContentAndCheckpoint(
            shrunk,
            PlaybackCheckpoint(1, 25_000L, false, Player.REPEAT_MODE_ALL, false),
            synchronous = true,
        )
        assertEquals(0, storage.itemKeyWrites)
        assertFalse(storage.hasKey("item.2"))

        val restored = PlaybackQueueStore(storage).restore()
        assertNotNull(restored)
        assertEquals(shrunk, restored!!.items)
        assertEquals("Edited Title", restored.items[1].title)
        assertEquals("aura://netease/1001?quality=lossless&sourceSwitch=alt-1", restored.items[0].uri)
        assertEquals(1, restored.index)
        assertEquals(25_000L, restored.position)
        store.shutdown()
    }

    @Test
    fun legacyCorruptSlotRestoreAndAsyncOrderedCommitPreserveFinalState() {
        val storage = InMemoryQueueStorage()
        // 模拟旧版本写入且 item.1 损坏的偏好
        storage.seedRaw("count", 3)
        storage.seedRaw("index", 2)
        storage.seedRaw("position", 9_000L)
        storage.seedRaw("repeatMode", Player.REPEAT_MODE_ALL)
        storage.seedRaw("shuffle", false)
        storage.seedRaw("item.0", synthItem(0).toJsonString())
        storage.seedRaw("item.1", "{invalid-json")
        storage.seedRaw("item.2", synthItem(2).toJsonString())

        val executor = Executors.newSingleThreadExecutor()
        val store = PlaybackQueueStore(storage, executor = executor, ownsExecutor = true)
        val restored = store.restore()
        assertNotNull(restored)
        assertEquals(2, restored!!.items.size)
        assertEquals(1, restored.index) // coerceIn(0..1)

        // 连续并发异步更新多个队列版本 + 进度检查点，最终 flush 后磁盘应严格匹配最后版本与最后检查点
        val v1 = List(10) { synthItem(it) }
        val v2 = List(6) { synthItem(100 + it) }
        store.saveQueueContentAndCheckpoint(v1, PlaybackCheckpoint(2, 1_000L, true, Player.REPEAT_MODE_ALL, false))
        store.savePositionOnly(5_000L)
        store.saveQueueContentAndCheckpoint(v2, PlaybackCheckpoint(4, 7_777L, true, Player.REPEAT_MODE_ONE, true))
        store.savePositionOnly(8_888L)
        store.flushSync()

        val afterRestart = PlaybackQueueStore(storage).restore()
        assertNotNull(afterRestart)
        assertEquals(v2, afterRestart!!.items)
        assertEquals(4, afterRestart.index)
        assertEquals(8_888L, afterRestart.position)
        assertEquals(Player.REPEAT_MODE_ONE, afterRestart.repeatMode)
        assertTrue(afterRestart.shuffle)
        assertNull(storage.getString("item.6", null))
        store.shutdown()
    }

    @Test
    fun viewModelQueueRemapPredicateSkipsNonContentEvents() {
        assertTrue(shouldRemapPlaybackQueue(false, false, 10, 10, 0, "a", "a"))
        assertTrue(shouldRemapPlaybackQueue(true, true, 10, 10, 0, "a", "a"))
        assertTrue(shouldRemapPlaybackQueue(true, false, 11, 10, 0, "a", "a"))
        assertTrue(shouldRemapPlaybackQueue(true, false, 10, 10, 3, "updated", "old"))
        // 暂停、seek、切歌、缓冲/READY、循环/随机变更：均不应重映射整条队列
        assertFalse(shouldRemapPlaybackQueue(true, false, 5_000, 5_000, 123, "song123", "song123"))
    }

    @Test
    fun benchmarkFiveThousandQueueCheckpointVsLegacyFullRewrite() {
        val queue = List(5_000) { synthItem(it) }
        val legacyStorage = InMemoryQueueStorage()
        val optimizedStorage = InMemoryQueueStorage()
        val optimizedStore = PlaybackQueueStore(optimizedStorage)

        // 首次写入 5,000 首队列建立基线
        val initialCp = PlaybackCheckpoint(0, 0L, true, Player.REPEAT_MODE_ALL, false)
        legacyStorage.legacySaveFullQueue(queue, initialCp)
        optimizedStore.saveQueueContentAndCheckpoint(queue, initialCp, synchronous = true)
        legacyStorage.resetMetrics()
        optimizedStorage.resetMetrics()

        // 模拟 20 次高频播放事件（暂停/恢复/seek/切歌/循环切换）
        val events = List(20) { step ->
            PlaybackCheckpoint(
                index = (step * 7) % queue.size,
                position = step * 3_500L,
                playing = step % 2 == 0,
                repeatMode = if (step % 3 == 0) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL,
                shuffle = step % 4 == 0,
            )
        }

        val legacyStartNs = System.nanoTime()
        for (cp in events) {
            legacyStorage.legacySaveFullQueue(queue, cp)
        }
        val legacyMs = (System.nanoTime() - legacyStartNs) / 1_000_000.0

        val optStartNs = System.nanoTime()
        for (cp in events) {
            optimizedStore.saveCheckpoint(cp, synchronous = true)
        }
        val optMs = (System.nanoTime() - optStartNs) / 1_000_000.0

        println(
            "BENCH_QUEUE_5000: legacyMs=${"%.2f".format(legacyMs)} itemWrites=${legacyStorage.itemKeyWrites} totalWrites=${legacyStorage.totalKeyWrites} | " +
                "optimizedMs=${"%.2f".format(optMs)} itemWrites=${optimizedStorage.itemKeyWrites} totalWrites=${optimizedStorage.totalKeyWrites}",
        )

        assertEquals(100_000, legacyStorage.itemKeyWrites)
        assertEquals(0, optimizedStorage.itemKeyWrites)
        assertTrue(optimizedStorage.totalKeyWrites < 120)
        optimizedStore.shutdown()
    }
}
