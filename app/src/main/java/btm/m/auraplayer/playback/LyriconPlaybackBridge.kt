package btm.m.auraplayer.playback

import android.content.SharedPreferences
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.lyrics.LyricOffsetPreferences
import btm.m.auraplayer.lyrics.LyricsRepository
import btm.m.auraplayer.lyrics.ResolvedLyrics
import btm.m.auraplayer.lyrics.lyriconTimeline
import io.github.proify.lyricon.lyric.model.Song as LyriconSong
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import io.github.proify.lyricon.provider.service.addConnectionListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@UnstableApi
internal class LyriconPlaybackBridge(
    private val app: AuraApplication,
    private val player: Player,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val preferences = PlaybackPreferences(app)
    private val repository = LyricsRepository(
        context = app,
        llmConfigProvider = { app.llmTranslation.current },
        llmApiKeyProvider = { app.llmTranslation.apiKeyFor() },
        persistCloudResults = false,
    )
    private var config = app.statusLyric.state.value
    private var provider: LyriconProvider? = null
    private var mediaId: String? = null
    private var track: Song? = null
    private var resolved: ResolvedLyrics? = null
    private var timeline: LyriconSong? = null
    private var published: LyriconSong? = null
    private var publishedTranslation: Boolean? = null
    private var lookup: Job? = null
    private var retry: Job? = null
    private val offsetPreferences = LyricOffsetPreferences(app)
    private var offsetMs = 0
    private val offsetListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val song = track ?: return@OnSharedPreferenceChangeListener
        if (!offsetPreferences.isOffsetKeyFor(key, song.key)) return@OnSharedPreferenceChangeListener
        offsetMs = offsetPreferences.effectiveMs(song.key)
        refreshTranslation()
    }
    private val settingsJob = scope.launch {
        app.statusLyric.state.collect { settings ->
            config = settings
            if (settings.enabled) sync() else disconnect()
        }
    }

    init {
        player.addListener(this)
        offsetPreferences.observe(offsetListener)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (config.enabled && events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) sync()
    }

    fun refreshTranslation() {
        val song = track ?: return
        timeline = lyriconTimeline(
            song = song,
            lines = resolved?.select(preferences.translationSource).orEmpty(),
            offsetMs = offsetMs,
        )
        push()
    }

    private fun sync(force: Boolean = false) {
        val item = player.currentMediaItem
        if (item?.mediaId != mediaId) {
            lookup?.cancel()
            lookup = null
            mediaId = item?.mediaId
            track = item?.toPlaybackSong()
            offsetMs = offsetPreferences.effectiveMs(track?.key)
            resolved = null
            timeline = null
            push()
        }
        if (item == null) {
            push()
            return
        }
        withProvider {
            if (provider == null) connect()
            val bridge = provider ?: return@withProvider
            if (bridge.player.isActive) {
                if (lookup == null) track?.let(::loadLyrics)
            } else if (retry?.isActive != true) {
                register(bridge)
            }
        }
        push(force)
    }

    private fun loadLyrics(song: Song) {
        lookup = scope.launch {
            try {
                repository.resolveLyrics(song).collect {
                    resolved = it
                    refreshTranslation()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Lyrics lookup failed", error)
            }
        }
    }

    private fun register(bridge: LyriconProvider) {
        if (bridge.register()) app.statusLyric.updateConnection(LyriconConnection.CONNECTING)
    }

    private fun connect() {
        val bridge = LyriconFactory.createProvider(app).apply { autoSync = false }
        provider = bridge
        bridge.service.addConnectionListener {
            onConnected(::connected)
            onReconnected(::connected)
            onDisconnected(::scheduleRetry)
            onConnectTimeout(::scheduleRetry)
        }
    }

    private fun connected(bridge: LyriconProvider) {
        scope.launch {
            if (bridge !== provider) return@launch
            retry?.cancel()
            app.statusLyric.updateConnection(LyriconConnection.CONNECTED)
            Log.i(TAG, "Connected to Lyricon SystemUI")
            sync(force = true)
        }
    }

    private fun scheduleRetry(bridge: LyriconProvider) {
        scope.launch {
            if (bridge !== provider) return@launch
            retry?.cancel()
            app.statusLyric.updateConnection(LyriconConnection.UNAVAILABLE)
            if (player.currentMediaItem == null || !player.playWhenReady) return@launch
            retry = scope.launch {
                delay(20_000L)
                if (bridge === provider && player.playWhenReady) withProvider { register(bridge) }
            }
        }
    }

    private fun push(force: Boolean = false) = withProvider {
        val remote = provider?.player?.takeIf { it.isActive } ?: return@withProvider
        val isPlaying = player.isPlaying
        val song = timeline.takeIf { !config.onlyWhenPlaying || isPlaying }
        if (force || config.showTranslation != publishedTranslation) {
            if (remote.setDisplayTranslation(config.showTranslation)) publishedTranslation = config.showTranslation
        }
        val state = when {
            isPlaying -> PlaybackState.STATE_PLAYING
            player.currentMediaItem == null -> PlaybackState.STATE_NONE
            player.playbackState == Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
            else -> PlaybackState.STATE_PAUSED
        }
        if (force || song != published) {
            if (remote.setSong(song)) {
                published = song
                if (song != null) Log.i(TAG, "Published ${song.lyrics?.size ?: 0} timed lines")
            }
        }
        remote.setPlaybackState(
            PlaybackState.Builder().setState(
                state,
                player.currentPosition.coerceAtLeast(0L),
                if (isPlaying) player.playbackParameters.speed else 0f,
                SystemClock.elapsedRealtime(),
            ).build(),
        )
    }

    private fun disconnect() {
        lookup?.cancel()
        lookup = null
        retry?.cancel()
        mediaId = null
        track = null
        resolved = null
        timeline = null
        published = null
        publishedTranslation = null
        app.statusLyric.updateConnection(LyriconConnection.IDLE)
        val bridge = provider ?: return
        provider = null
        withProvider { if (bridge.player.isActive) bridge.player.setSong(null) }
        withProvider { bridge.destroy() }
    }

    fun close() {
        player.removeListener(this)
        offsetPreferences.unobserve(offsetListener)
        settingsJob.cancel()
        disconnect()
    }

    private inline fun withProvider(action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            Log.w(TAG, "Lyricon bridge unavailable", error)
        } catch (error: LinkageError) {
            app.statusLyric.updateConnection(LyriconConnection.UNAVAILABLE)
            Log.w(TAG, "Lyricon bridge incompatible", error)
        }
    }

    private companion object {
        const val TAG = "ClioLyricon"
    }
}
