// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.playback

import android.content.SharedPreferences
import androidx.media3.common.Player
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 单条可持久化的播放队列快照。
 * 字段与旧版 aura.playback.queue 中的 item.$index JSON 保持完全一致。
 */
internal data class PersistedQueueItem(
    val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val artistId: Long,
    val sourceId: Long,
    val artists: String,
    val duration: Long,
    val artwork: String,
) {
    fun toJsonString(): String = JSONObject().apply {
        put("id", id)
        put("uri", uri)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("albumId", albumId)
        put("artistId", artistId)
        put("sourceId", sourceId)
        put("artists", artists)
        put("duration", duration)
        put("artwork", artwork)
    }.toString()

    companion object {
        fun fromJsonString(raw: String): PersistedQueueItem? = runCatching {
            val item = JSONObject(raw)
            val uri = item.optString("uri").takeIf(String::isNotBlank) ?: return null
            PersistedQueueItem(
                id = item.optString("id"),
                uri = uri,
                title = item.optString("title"),
                artist = item.optString("artist"),
                album = item.optString("album"),
                albumId = item.optLong("albumId"),
                artistId = item.optLong("artistId"),
                sourceId = item.optLong("sourceId"),
                artists = item.optString("artists", "[]"),
                duration = item.optLong("duration", 0L),
                artwork = item.optString("artwork"),
            )
        }.getOrNull()
    }
}

/**
 * 轻量播放检查点，仅记录不改变队列内容的运行时播放状态。
 */
internal data class PlaybackCheckpoint(
    val index: Int,
    val position: Long,
    val playing: Boolean,
    val repeatMode: Int,
    val shuffle: Boolean,
)

/**
 * 从持久化偏好恢复出的队列与检查点。
 */
internal data class RestoredPlaybackQueue(
    val items: List<PersistedQueueItem>,
    val index: Int,
    val position: Long,
    val repeatMode: Int,
    val shuffle: Boolean,
)

internal interface QueuePreferenceEditor {
    fun putInt(key: String, value: Int)
    fun putLong(key: String, value: Long)
    fun putBoolean(key: String, value: Boolean)
    fun putString(key: String, value: String)
    fun remove(key: String)
}

internal interface QueuePreferenceStorage {
    fun getInt(key: String, defaultValue: Int): Int
    fun getLong(key: String, defaultValue: Long): Long
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun getString(key: String, defaultValue: String?): String?
    fun edit(synchronous: Boolean = false, block: QueuePreferenceEditor.() -> Unit)
}

internal class SharedPrefsQueueStorage(
    private val prefs: SharedPreferences,
) : QueuePreferenceStorage {
    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long): Long = prefs.getLong(key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = prefs.getBoolean(key, defaultValue)
    override fun getString(key: String, defaultValue: String?): String? = prefs.getString(key, defaultValue)

    override fun edit(synchronous: Boolean, block: QueuePreferenceEditor.() -> Unit) {
        val editor = prefs.edit()
        object : QueuePreferenceEditor {
            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }

            override fun putLong(key: String, value: Long) {
                editor.putLong(key, value)
            }

            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }

            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }

            override fun remove(key: String) {
                editor.remove(key)
            }
        }.block()
        if (synchronous) {
            editor.commit()
        } else {
            editor.apply()
        }
    }
}

/**
 * 仅针对 aura:// 协议剔除临时手动音质标记参数 manual，保留其余参数顺序与编码。
 */
internal fun stripAuraManualQueryParameter(rawUri: String): String {
    if (!rawUri.startsWith("aura:")) return rawUri
    val queryStart = rawUri.indexOf('?')
    if (queryStart < 0) return rawUri
    val fragmentStart = rawUri.indexOf('#', queryStart + 1)
    val queryEnd = if (fragmentStart >= 0) fragmentStart else rawUri.length
    val query = rawUri.substring(queryStart + 1, queryEnd)
    if (query.isEmpty()) return rawUri
    val parts = query.split('&')
    var removedAny = false
    val kept = ArrayList<String>(parts.size)
    for (part in parts) {
        val eq = part.indexOf('=')
        val name = if (eq >= 0) part.substring(0, eq) else part
        if (name == "manual") {
            removedAny = true
        } else {
            kept.add(part)
        }
    }
    if (!removedAny) return rawUri
    val prefix = rawUri.substring(0, queryStart)
    val suffix = if (fragmentStart >= 0) rawUri.substring(fragmentStart) else ""
    return if (kept.isEmpty()) {
        prefix + suffix
    } else {
        buildString(rawUri.length) {
            append(prefix)
            append('?')
            kept.joinTo(this, separator = "&")
            append(suffix)
        }
    }
}

/**
 * 判断 ViewModel 的 onEvents 是否需要重新从 Player 映射整条队列。
 */
internal fun shouldRemapPlaybackQueue(
    syncedOnce: Boolean,
    timelineOrMetadataChanged: Boolean,
    playerItemCount: Int,
    currentQueueSize: Int,
    currentIndex: Int,
    currentSong: Any?,
    cachedSongAtIndex: Any?,
): Boolean {
    if (!syncedOnce || timelineOrMetadataChanged) return true
    if (playerItemCount != currentQueueSize) return true
    if (currentIndex in 0 until playerItemCount && currentSong != cachedSongAtIndex) return true
    return false
}

/**
 * 将播放队列内容持久化与轻量播放检查点持久化分离：
 * - 队列内容未变化（暂停、seek、切歌、缓冲/READY、循环/随机）仅写轻量检查点，不清空编辑器也不重建 JSON；
 * - 队列内容变化时使用不可变快照在单线程有序后台序列化，仅增量写出变更项并清理收缩后的旧尾项；
 * - 提交前校验最终版本并合并最新检查点，避免旧任务覆盖新状态或出现 index >= count 的不一致窗口。
 */
internal class PlaybackQueueStore(
    private val storage: QueuePreferenceStorage,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "clio-queue-persist").apply { isDaemon = true }
    },
    private val ownsExecutor: Boolean = true,
) {
    private val lock = Any()
    private var baselineEstablished = false
    private var lastEnqueuedItems: List<PersistedQueueItem> = emptyList()
    private var persistedItems: List<PersistedQueueItem> = emptyList()
    private var persistedCount: Int = 0
    private var contentVersion: Long = 0L
    private var committedContentVersion: Long = 0L
    private var latestCheckpoint: PlaybackCheckpoint? = null
    private var lastWrittenCheckpoint: PlaybackCheckpoint? = null
    private var lastFuture: Future<*>? = null

    /** 从旧偏好恢复队列并建立内存基线，冷启动后首次暂停/切歌不会误触发整条队列重写。 */
    fun restore(): RestoredPlaybackQueue? {
        val count = storage.getInt("count", 0)
        if (count <= 0) return null
        val items = buildList {
            repeat(count) { index ->
                val raw = storage.getString("item.$index", null) ?: return@repeat
                PersistedQueueItem.fromJsonString(raw)?.let(::add)
            }
        }
        if (items.isEmpty()) return null
        val index = storage.getInt("index", 0).coerceIn(items.indices)
        val position = storage.getLong("position", 0L).coerceAtLeast(0L)
        val repeatMode = storage.getInt("repeatMode", Player.REPEAT_MODE_ALL)
            .coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
        val shuffle = storage.getBoolean("shuffle", false)
        val playing = storage.getBoolean("playing", false)
        synchronized(lock) {
            baselineEstablished = true
            lastEnqueuedItems = items
            // 若旧偏好中存在损坏/缺失项导致有效数量小于 count，不复用按索引对齐的磁盘快照，
            // 下次队列内容变更时会完整覆写所有槽位并清理多余尾项。
            persistedItems = if (items.size == count) items else emptyList()
            persistedCount = count
            val restoredCheckpoint = PlaybackCheckpoint(
                index = index,
                position = position,
                playing = playing,
                repeatMode = repeatMode,
                shuffle = shuffle,
            )
            latestCheckpoint = restoredCheckpoint
            lastWrittenCheckpoint = restoredCheckpoint
        }
        return RestoredPlaybackQueue(
            items = items,
            index = index,
            position = position,
            repeatMode = repeatMode,
            shuffle = shuffle,
        )
    }

    /** 检查当前队列长度和当前曲目是否仍与已建立的队列基线一致（O(1) 校验）。 */
    fun matchesBaselineQuickCheck(
        mediaItemCount: Int,
        currentIndex: Int,
        currentItem: PersistedQueueItem?,
    ): Boolean = synchronized(lock) {
        if (!baselineEstablished || lastEnqueuedItems.size != mediaItemCount) return false
        if (currentItem == null) return true
        if (currentIndex !in lastEnqueuedItems.indices) return false
        lastEnqueuedItems[currentIndex] == currentItem
    }

    /**
     * 空队列保护：冷启动尚未恢复前绝不 clear()，仅把 playing 置为 false。
     */
    fun recordEmptyQueue(synchronous: Boolean = false) {
        synchronized(lock) {
            latestCheckpoint = latestCheckpoint?.copy(playing = false)
            if (lastWrittenCheckpoint?.playing == false && !synchronous) return
            storage.edit(synchronous) {
                putBoolean("playing", false)
            }
            lastWrittenCheckpoint = lastWrittenCheckpoint?.copy(playing = false)
        }
    }

    /** 仅保存播放进度（供 500ms 定时检查点使用），同步更新内存最新检查点以防后台队列提交回盖。 */
    fun savePositionOnly(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        synchronized(lock) {
            latestCheckpoint = latestCheckpoint?.copy(position = clamped)
            if (lastWrittenCheckpoint?.position == clamped) return
            storage.edit(synchronous = false) {
                putLong("position", clamped)
            }
            lastWrittenCheckpoint = lastWrittenCheckpoint?.copy(position = clamped)
        }
    }

    /** 队列内容未变化时，仅更新轻量检查点。 */
    fun saveCheckpoint(checkpoint: PlaybackCheckpoint, synchronous: Boolean = false) {
        val normalized = checkpoint.copy(position = checkpoint.position.coerceAtLeast(0L))
        val pendingTask = synchronized(lock) {
            latestCheckpoint = normalized
            val hasPendingContent = contentVersion != committedContentVersion
            if (hasPendingContent) {
                if (!synchronous) {
                    // 若索引仍在已落盘队列范围内，可立即轻量写检查点；否则等待队列提交时一并原子写入。
                    if (persistedCount > 0 && normalized.index in 0 until persistedCount) {
                        writeCheckpointDiffLocked(normalized, synchronous = false)
                    }
                    return
                }
                lastFuture
            } else {
                writeCheckpointDiffLocked(normalized, synchronous = synchronous)
                return
            }
        }
        // synchronous == true 且有在途队列内容写入：等它完成后再确保最新检查点同步落盘。
        awaitFuture(pendingTask)
        synchronized(lock) {
            if (contentVersion != committedContentVersion) {
                commitContentSnapshotSync(contentVersion, lastEnqueuedItems, synchronous = true)
            } else {
                writeCheckpointDiffLocked(latestCheckpoint ?: normalized, synchronous = true)
            }
        }
    }

    /**
     * 当事件可能改变队列内容时调用：
     * 先对比不可变快照；若内容未变则自动退化为轻量检查点写入，否则有序提交后台增量持久化。
     */
    fun saveQueueContentAndCheckpoint(
        items: List<PersistedQueueItem>,
        checkpoint: PlaybackCheckpoint,
        synchronous: Boolean = false,
    ) {
        if (items.isEmpty()) {
            recordEmptyQueue(synchronous)
            return
        }
        val normalizedCheckpoint = checkpoint.copy(
            index = checkpoint.index.coerceIn(items.indices),
            position = checkpoint.position.coerceAtLeast(0L),
        )
        val snapshot = items.toList()
        val targetVersion: Long
        synchronized(lock) {
            latestCheckpoint = normalizedCheckpoint
            if (baselineEstablished && snapshot == lastEnqueuedItems) {
                // 内容完全一致，直接走轻量检查点路径。
                if (contentVersion == committedContentVersion) {
                    writeCheckpointDiffLocked(normalizedCheckpoint, synchronous = synchronous)
                    return
                }
                if (!synchronous) {
                    if (persistedCount > 0 && normalizedCheckpoint.index in 0 until persistedCount) {
                        writeCheckpointDiffLocked(normalizedCheckpoint, synchronous = false)
                    }
                    return
                }
                targetVersion = contentVersion
            } else {
                if (!baselineEstablished && persistedCount == 0) {
                    persistedCount = storage.getInt("count", 0).coerceAtLeast(0)
                }
                baselineEstablished = true
                lastEnqueuedItems = snapshot
                targetVersion = ++contentVersion
                if (!synchronous) {
                    lastFuture = executor.submit {
                        persistContentVersionAsync(targetVersion, snapshot)
                    }
                    return
                }
            }
        }
        // synchronous == true：确保在途任务不再覆盖，随后立即同步提交最新快照。
        val pending = synchronized(lock) { lastFuture }
        awaitFuture(pending)
        commitContentSnapshotSync(targetVersion, snapshot, synchronous = true)
    }

    /** 等待所有已提交的后台序列化任务落盘（用于 onTaskRemoved / onDestroy 或测试断言）。 */
    fun flushSync() {
        val pending = synchronized(lock) { lastFuture }
        awaitFuture(pending)
        val needSync = synchronized(lock) {
            if (contentVersion != committedContentVersion && baselineEstablished) {
                contentVersion to lastEnqueuedItems
            } else {
                null
            }
        }
        if (needSync != null) {
            commitContentSnapshotSync(needSync.first, needSync.second, synchronous = true)
        }
    }

    fun shutdown() {
        flushSync()
        if (ownsExecutor) {
            executor.shutdown()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
        }
    }

    private fun persistContentVersionAsync(targetVersion: Long, snapshot: List<PersistedQueueItem>) {
        val (prevPersisted, prevCount) = synchronized(lock) {
            if (targetVersion != contentVersion) return
            persistedItems to persistedCount
        }
        val encodedDiffs = encodeChangedItems(prevPersisted, snapshot)
        synchronized(lock) {
            if (targetVersion != contentVersion) return
            val finalCheckpoint = (latestCheckpoint ?: PlaybackCheckpoint(0, 0L, false, Player.REPEAT_MODE_ALL, false))
                .let { cp -> cp.copy(index = cp.index.coerceIn(snapshot.indices), position = cp.position.coerceAtLeast(0L)) }
            applyContentCommitLocked(
                targetVersion = targetVersion,
                snapshot = snapshot,
                encodedDiffs = encodedDiffs,
                prevCount = prevCount,
                checkpoint = finalCheckpoint,
                synchronous = false,
            )
        }
    }

    private fun commitContentSnapshotSync(
        targetVersion: Long,
        snapshot: List<PersistedQueueItem>,
        synchronous: Boolean,
    ) {
        val (prevPersisted, prevCount) = synchronized(lock) {
            if (targetVersion < committedContentVersion) return
            if (targetVersion != contentVersion) return
            persistedItems to persistedCount
        }
        val encodedDiffs = encodeChangedItems(prevPersisted, snapshot)
        synchronized(lock) {
            if (targetVersion != contentVersion) return
            val finalCheckpoint = (latestCheckpoint ?: PlaybackCheckpoint(0, 0L, false, Player.REPEAT_MODE_ALL, false))
                .let { cp -> cp.copy(index = cp.index.coerceIn(snapshot.indices), position = cp.position.coerceAtLeast(0L)) }
            applyContentCommitLocked(
                targetVersion = targetVersion,
                snapshot = snapshot,
                encodedDiffs = encodedDiffs,
                prevCount = prevCount,
                checkpoint = finalCheckpoint,
                synchronous = synchronous,
            )
        }
    }

    private fun encodeChangedItems(
        previous: List<PersistedQueueItem>,
        current: List<PersistedQueueItem>,
    ): List<Pair<Int, String>> {
        val diffs = ArrayList<Pair<Int, String>>()
        for (index in current.indices) {
            val item = current[index]
            if (index >= previous.size || previous[index] != item) {
                diffs.add(index to item.toJsonString())
            }
        }
        return diffs
    }

    private fun applyContentCommitLocked(
        targetVersion: Long,
        snapshot: List<PersistedQueueItem>,
        encodedDiffs: List<Pair<Int, String>>,
        prevCount: Int,
        checkpoint: PlaybackCheckpoint,
        synchronous: Boolean,
    ) {
        storage.edit(synchronous) {
            putInt("count", snapshot.size)
            for ((index, json) in encodedDiffs) {
                putString("item.$index", json)
            }
            for (stale in snapshot.size until prevCount) {
                remove("item.$stale")
            }
            putInt("index", checkpoint.index)
            putLong("position", checkpoint.position)
            putBoolean("playing", checkpoint.playing)
            putInt("repeatMode", checkpoint.repeatMode)
            putBoolean("shuffle", checkpoint.shuffle)
        }
        persistedItems = snapshot
        persistedCount = snapshot.size
        committedContentVersion = targetVersion
        lastWrittenCheckpoint = checkpoint
    }

    private fun writeCheckpointDiffLocked(checkpoint: PlaybackCheckpoint, synchronous: Boolean) {
        val prev = lastWrittenCheckpoint
        if (!synchronous && prev == checkpoint) return
        storage.edit(synchronous) {
            if (prev == null || prev.index != checkpoint.index) putInt("index", checkpoint.index)
            if (prev == null || prev.position != checkpoint.position) putLong("position", checkpoint.position)
            if (prev == null || prev.playing != checkpoint.playing) putBoolean("playing", checkpoint.playing)
            if (prev == null || prev.repeatMode != checkpoint.repeatMode) putInt("repeatMode", checkpoint.repeatMode)
            if (prev == null || prev.shuffle != checkpoint.shuffle) putBoolean("shuffle", checkpoint.shuffle)
        }
        lastWrittenCheckpoint = checkpoint
    }

    private fun awaitFuture(future: Future<*>?) {
        if (future == null) return
        runCatching { future.get(5, TimeUnit.SECONDS) }
    }
}
