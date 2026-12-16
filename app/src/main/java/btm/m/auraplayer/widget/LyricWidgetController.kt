// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.widget

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.lyrics.LyricOffsetPreferences
import btm.m.auraplayer.lyrics.LyricsRepository
import btm.m.auraplayer.lyrics.lyricClockMs
import btm.m.auraplayer.playback.toPlaybackSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 组件存在性只在首次同步、组件增删广播或兜底复核时查询；
 * 普通播放事件命中已确认的缓存值，不再在主线程发起 AppWidgetManager binder。
 */
internal fun shouldReuseCachedLyricWidgetPresence(
    forceFull: Boolean,
    presenceQueried: Boolean,
    cachedPresent: Boolean?,
): Boolean = !forceFull && presenceQueried && cachedPresent != null

/**
 * 桌面逐字歌词小组件的播放侧驱动：
 * - 只在存在歌词小组件实例时解析歌词并启动时间轴；
 * - 跟随播放事件（切歌/暂停/恢复/seek/倍速）立即刷新；
 * - 按真实字词/行边界唤醒，不做逐帧轮询；
 * - 无实例时取消任务并清空缓存，进程侧不保留常驻资源。
 */
internal class LyricWidgetController(
    private val app: AuraApplication,
    private val player: Player,
    private val scope: CoroutineScope,
) {
    private companion object {
        const val TAG = "ClioLyricWidget"
    }

    private val context = app.applicationContext
    private val repository = LyricsRepository(
        context = context,
        llmConfigProvider = { app.llmTranslation.current },
        llmApiKeyProvider = { app.llmTranslation.apiKeyFor() },
        // 桌面小组件只读取已有歌词，不把在线结果另写一份磁盘缓存。
        persistCloudResults = false,
    )
    private val offsetPreferences = LyricOffsetPreferences(context)

    private var currentSong: Song? = null
    private var currentMediaId: String? = null
    private var offsetMs = 0
    private var timeline = LyricWidgetTimeline.Empty
    private var loading = false
    private var generation = 0L
    private var lookupJob: Job? = null
    private var tickerJob: Job? = null
    /** 组件存在性缓存；播放事件只读缓存，首次/宿组件增删时才回到 IO 线程查询 binder。 */
    @Volatile private var widgetsPresent = false
    private var presenceQueried = false
    private var presenceJob: Job? = null
    private var pendingForceFull = false

    private val offsetListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val song = currentSong ?: return@OnSharedPreferenceChangeListener
        if (!offsetPreferences.isOffsetKeyFor(key, song.key)) return@OnSharedPreferenceChangeListener
        offsetMs = offsetPreferences.effectiveMs(song.key)
        requestUpdate(full = false)
        restartTicker()
    }

    init {
        offsetPreferences.observe(offsetListener)
    }

    /** 组件新增/删除/尺寸变化时由桌面广播或协调器调用。 */
    fun onWidgetsChanged() = sync(forceFull = true)

    fun onPlayerEvents(events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) {
            sync()
        }
    }

    fun sync(forceFull: Boolean = false) {
        val cached = WidgetUpdateCoordinator.cachedLyricWidgets()
        if (shouldReuseCachedLyricWidgetPresence(forceFull, presenceQueried, cached)) {
            applyPresence(cached!!, forceFull = false)
            return
        }
        if (forceFull) pendingForceFull = true
        if (presenceJob?.isActive == true) return
        presenceJob = scope.launch {
            try {
                val present = withContext(Dispatchers.IO) {
                    // 歌词偏移 prefs 首次加载也可能读磁盘，放到 IO 后再回到主线程应用。
                    offsetPreferences.effectiveMs(null)
                    runCatching { WidgetUpdateCoordinator.hasLyricWidgets(context) }.getOrDefault(false)
                }
                val full = pendingForceFull
                pendingForceFull = false
                presenceJob = null
                presenceQueried = true
                applyPresence(present, full)
            } finally {
                if (presenceJob === coroutineContext[Job]) presenceJob = null
            }
        }
    }

    private fun applyPresence(present: Boolean, forceFull: Boolean) {
        widgetsPresent = present
        if (!present) {
            stopAll()
            return
        }
        val item = player.currentMediaItem
        val itemId = item?.mediaId
        if (itemId != currentMediaId) {
            lookupJob?.cancel()
            tickerJob?.cancel()
            lookupJob = null
            tickerJob = null
            currentMediaId = itemId
            currentSong = item?.toPlaybackSong()
            offsetMs = offsetPreferences.effectiveMs(currentSong?.key)
            timeline = LyricWidgetTimeline.Empty
            loading = currentSong != null
            generation++
            LyricWidgetState.publish(currentSong?.key, timeline, loading)
            requestUpdate(full = true)
            currentSong?.let(::loadLyrics)
        } else if (forceFull) {
            offsetMs = offsetPreferences.effectiveMs(currentSong?.key)
            requestUpdate(full = true)
        }
        restartTicker()
    }

    fun release() {
        offsetPreferences.unobserve(offsetListener)
        presenceJob?.cancel()
        presenceJob = null
        pendingForceFull = false
        stopAll()
    }

    private fun loadLyrics(song: Song) {
        val loadGeneration = generation
        lookupJob = scope.launch {
            try {
                repository.resolveLyrics(song).collect { resolved ->
                    if (generation != loadGeneration || currentSong?.key != song.key) return@collect
                    val resolvedLines = resolved.primaryLines
                    if (resolvedLines.isNotEmpty()) {
                        val firstLyrics = timeline.isEmpty()
                        timeline = LyricWidgetTimeline(resolvedLines)
                        loading = false
                        LyricWidgetState.publish(song.key, timeline, false)
                        // 第一份歌词到达时补全标题/背景；后续来源替换只走文本局部刷新。
                        requestUpdate(full = firstLyrics)
                        restartTicker()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "widget lyric lookup failed", error)
            } finally {
                if (generation == loadGeneration && currentSong?.key == song.key) {
                    loading = false
                    if (timeline.isEmpty()) {
                        LyricWidgetState.publish(song.key, timeline, false)
                        requestUpdate(full = true)
                    }
                    restartTicker()
                }
            }
        }
    }

    private fun restartTicker() {
        tickerJob?.cancel()
        tickerJob = null
        if (!widgetsPresent) {
            stopAll()
            return
        }
        if (!player.isPlaying || timeline.isEmpty()) {
            // 暂停/无歌词时只刷新一次静态画面，不保留循环。
            requestUpdate(full = false)
            return
        }
        val song = currentSong ?: return
        val tickGeneration = generation
        tickerJob = scope.launch {
            var lastPresenceCheck = SystemClock.elapsedRealtime()
            while (isActive &&
                generation == tickGeneration &&
                currentSong?.key == song.key &&
                player.isPlaying
            ) {
                // 10 秒兜底复核一次；新增/删除组件本来就会经广播立即触发 onWidgetsChanged。
                val now = SystemClock.elapsedRealtime()
                if (now - lastPresenceCheck >= 10_000L) {
                    widgetsPresent = withContext(Dispatchers.IO) {
                        runCatching { WidgetUpdateCoordinator.hasLyricWidgets(context) }.getOrDefault(false)
                    }
                    lastPresenceCheck = now
                }
                if (!widgetsPresent) {
                    stopAll()
                    break
                }
                requestUpdate(full = false)
                val clock = lyricClockMs(player.currentPosition.coerceAtLeast(0L), offsetMs)
                    .coerceAtMost(Int.MAX_VALUE.toLong())
                    .toInt()
                val nextDelay = timeline.nextUpdateDelayMs(
                    clockMs = clock,
                    speed = player.playbackParameters.speed,
                ) ?: break
                delay(nextDelay)
            }
        }
    }

    private fun requestUpdate(full: Boolean) {
        WidgetUpdateCoordinator.requestLyricUpdate(context, full = full)
    }

    private fun stopAll() {
        lookupJob?.cancel()
        tickerJob?.cancel()
        lookupJob = null
        tickerJob = null
        currentSong = null
        currentMediaId = null
        offsetMs = 0
        timeline = LyricWidgetTimeline.Empty
        loading = false
        widgetsPresent = false
        generation++
        LyricWidgetState.clear()
        WidgetUpdateCoordinator.releaseLyricResources()
    }
}
