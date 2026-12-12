package btm.m.auraplayer.playback

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.lyrics.LyricLine
import btm.m.auraplayer.lyrics.LyricsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 后台独立的媒体通道实时歌词桥接器：
 * 在息屏 / 锁屏 / 后台自动切歌时仍可持续解析歌词，
 * 并在精准行切换时间点唤醒更新平台 MediaSession 元数据（零轮询耗电，不影响队列与播放 UI）。
 */
@UnstableApi
internal class MediaChannelLyricBridge(
    private val app: AuraApplication,
    private val player: Player,
    private val scope: CoroutineScope,
    private val publisher: SystemLyricPublisher,
) : Player.Listener {
    private companion object {
        const val TAG = "ClioMediaLyric"
        const val MIN_STEP_DELAY_MS = 120L
        const val MAX_STEP_DELAY_MS = 12_000L
    }

    private val preferences = PlaybackPreferences(app)
    private val sharedPreferences = app.getSharedPreferences("aura.playback", Context.MODE_PRIVATE)
    private val repository = LyricsRepository(
        context = app,
        llmConfigProvider = { app.llmTranslation.current },
        llmApiKeyProvider = { app.llmTranslation.apiKeyFor() },
        persistCloudResults = false,
    )

    private var enabled = preferences.mediaCardLiveLyric
    private var projecting = false
    private var currentMediaId: String? = null
    private var currentSong: Song? = null
    private var lines: List<LyricLine> = emptyList()
    private var sessionGeneration: Long = 0L
    private var lookupJob: Job? = null
    private var tickerJob: Job? = null
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PlaybackPreferences.KEY_MEDIA_CARD_LIVE_LYRIC) {
            enabled = preferences.mediaCardLiveLyric
            if (!enabled) restoreTrackMetadata()
            syncTrackAndTicker()
        }
    }

    init {
        player.addListener(this)
        sharedPreferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        syncTrackAndTicker()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) {
            syncTrackAndTicker()
        }
    }

    fun release() {
        player.removeListener(this)
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        lookupJob?.cancel()
        tickerJob?.cancel()
        restoreTrackMetadata()
    }

    private fun syncTrackAndTicker() {
        if (!enabled) {
            restoreTrackMetadata()
            return
        }
        val item = player.currentMediaItem
        val itemId = item?.mediaId
        if (itemId != currentMediaId) {
            lookupJob?.cancel()
            tickerJob?.cancel()
            currentMediaId = itemId
            currentSong = item?.toPlaybackSong()
            lines = emptyList()
            sessionGeneration++
            val song = currentSong
            if (song != null) {
                publisher.publishLiveLine(song.key, song.title, song.artist, null)
                projecting = false
                loadLyrics(song)
            }
            return
        }
        restartTicker()
    }

    private fun loadLyrics(song: Song) {
        lookupJob = scope.launch {
            try {
                repository.resolveLyrics(song).collect { resolved ->
                    if (currentSong?.key != song.key) return@collect
                    val selected = resolved.select(preferences.translationSource)
                    lines = selected
                    val lyricInfo = ColorOsLyrics.buildLyricInfo(
                        song = song,
                        lines = selected,
                        showTranslation = preferences.translation,
                        sessionGeneration = sessionGeneration,
                    )
                    publisher.publish(song.key, lyricInfo)
                    restartTicker()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Media channel lyrics lookup failed for ${song.title}", error)
            }
        }
    }

    private fun restartTicker() {
        tickerJob?.cancel()
        if (!enabled) {
            restoreTrackMetadata()
            return
        }
        val song = currentSong ?: return
        val currentLines = lines
        if (!player.isPlaying || currentLines.isEmpty()) {
            // 暂停或无歌词时立刻恢复原始歌名与歌手
            publisher.publishLiveLine(song.key, song.title, song.artist, null)
            projecting = false
            return
        }
        tickerJob = scope.launch {
            while (isActive && player.isPlaying && currentSong?.key == song.key) {
                if (!enabled) {
                    restoreTrackMetadata()
                    break
                }
                val posMs = player.currentPosition.coerceAtLeast(0L)
                val activeIdx = findActiveIndex(currentLines, posMs)
                val activeLine = currentLines.getOrNull(activeIdx)
                val activeText = activeLine?.text?.trim()?.takeIf { it.isNotEmpty() }
                val translation = if (preferences.translation) {
                    activeLine?.translation?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                publisher.publishLiveLine(song.key, song.title, song.artist, activeText, translation)
                projecting = activeText != null

                val nextStartMs = currentLines.getOrNull(activeIdx + 1)?.start?.toLong()
                if (nextStartMs == null) {
                    break
                }
                val speed = player.playbackParameters.speed.coerceIn(0.5f, 2.0f)
                val rawWait = ((nextStartMs - posMs) / speed).toLong()
                val sleepMs = rawWait.coerceIn(MIN_STEP_DELAY_MS, MAX_STEP_DELAY_MS)
                delay(sleepMs)
            }
        }
    }

    /** Restores the normal media-card title/subtitle without dropping the published lyricInfo. */
    private fun restoreTrackMetadata() {
        if (!projecting) return
        projecting = false
        val song = currentSong ?: return
        publisher.publishLiveLine(song.key, song.title, song.artist, null)
    }

    private fun findActiveIndex(lines: List<LyricLine>, posMs: Long): Int {
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].start.toLong() <= posMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}
