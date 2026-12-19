package btm.m.auraplayer.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.MainActivity
import btm.m.auraplayer.R
import btm.m.auraplayer.auramix.AuraMixManager
import btm.m.auraplayer.data.LocalAudioArtwork
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.widget.LyricWidgetController
import btm.m.auraplayer.widget.WidgetActionReceiver
import btm.m.auraplayer.widget.WidgetPlaybackSnapshot
import btm.m.auraplayer.widget.WidgetPlaybackState
import btm.m.auraplayer.widget.WidgetUpdateCoordinator
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import okhttp3.OkHttpClient
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

@UnstableApi
class PlaybackService : MediaSessionService() {
    companion object {
        @Volatile
        internal var activeInstance: PlaybackService? = null
            private set
        private const val WIDGET_FALLBACK_CHANNEL_ID = "aura.widget.fallback"
        private const val WIDGET_FALLBACK_NOTIFICATION_ID = 9001
    }

    private var session: MediaSession? = null
    private var playerInstance: ExoPlayer? = null
    private var transportInstance: btm.m.auraplayer.audio.FadingPlayer? = null
    private val systemLyricPublisher by lazy { SystemLyricPublisher { session } }
    private val lyricNotificationProvider by lazy { LyricMediaNotificationProvider(this) }
    private var lyriconBridge: LyriconPlaybackBridge? = null
    private var mediaChannelLyricBridge: MediaChannelLyricBridge? = null
    private var lyricWidgetController: LyricWidgetController? = null
    private var usbAudioSink: btm.m.auraplayer.audio.usb.UsbExclusiveAudioSink? = null
    private var usbReceiver: BroadcastReceiver? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private val serviceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    private val state by lazy { getSharedPreferences("aura.playback.queue", MODE_PRIVATE) }
    private val queueStore by lazy { PlaybackQueueStore(SharedPrefsQueueStorage(state)) }
    private var auraMix: AuraMixManager? = null
    private var neteaseScrobble: NeteaseScrobbleTracker? = null
    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        val app = application as AuraApplication
        val http = OkHttpDataSource.Factory(btm.m.auraplayer.data.CloudHttpClient.media)
            .setDefaultRequestProperties(mapOf("Referer" to "https://music.163.com/"))
        val audioCache = PlaybackAudioCache.get(this)
        val resolving = ResolvingDataSource.Factory(http) { spec ->
            if (spec.uri.scheme == "aura" && spec.uri.host == "netease") {
                val id = spec.uri.lastPathSegment?.toLongOrNull() ?: throw java.io.IOException("INVALID_SONG")
                val level = spec.uri.getQueryParameter("quality") ?: PlaybackPreferences(this).defaultQualityFor(isQq = false).level
                val hint = spec.uri.playbackHint()
                val (resolvedLevel, resolvedUrl, resolvedInfo) = resolvePlatformStreamWithFallback(
                    app = app,
                    providerId = PROVIDER_NETEASE,
                    trackKeyPrefix = "netease",
                    trackId = id.toString(),
                    requestedLevel = level,
                    hint = hint,
                    resolveNative = { tryLevel -> runCatching { app.api.resolveBlocking(id, tryLevel) }.getOrNull() },
                    getRecord = { PlaybackStreams.records[id] },
                    putRecord = { info -> PlaybackStreams.records[id] = info },
                )
                val cacheKey = playbackAudioCacheKey("netease", "$id", resolvedLevel, app.neteaseAudioCacheScope())
                if (cacheKey != null) {
                    if (resolvedInfo?.isTrial == true) {
                        PlaybackAudioCache.markTrialKey(cacheKey)
                        PlaybackAudioCache.removeStreamInfo(this, cacheKey)
                    } else {
                        PlaybackAudioCache.clearTrialKey(cacheKey)
                        if (resolvedInfo != null) {
                            PlaybackAudioCache.saveStreamInfo(this, cacheKey, resolvedInfo)
                        }
                    }
                }
                spec.withUri(Uri.parse(resolvedUrl))
            } else if (spec.uri.scheme == "aura" && spec.uri.host == "qqmusic") {
                val mid = spec.uri.lastPathSegment ?: throw java.io.IOException("INVALID_SONG")
                val level = spec.uri.getQueryParameter("quality") ?: PlaybackPreferences(this).defaultQualityFor(isQq = true).level
                val hint = spec.uri.playbackHint()
                val (resolvedLevel, resolvedUrl, resolvedInfo) = resolvePlatformStreamWithFallback(
                    app = app,
                    providerId = PROVIDER_QQ,
                    trackKeyPrefix = "qqmusic",
                    trackId = mid,
                    requestedLevel = level,
                    hint = hint,
                    resolveNative = { tryLevel -> runCatching { app.qq.resolveBlocking(mid, tryLevel) }.getOrNull() },
                    getRecord = { PlaybackStreams.qqRecords[mid] },
                    putRecord = { info -> PlaybackStreams.qqRecords[mid] = info },
                )
                val cacheKey = playbackAudioCacheKey("qqmusic", mid, resolvedLevel, app.qqAudioCacheScope())
                if (cacheKey != null && resolvedInfo != null) {
                    PlaybackAudioCache.saveStreamInfo(this, cacheKey, resolvedInfo)
                }
                spec.withUri(Uri.parse(resolvedUrl))
            } else if (spec.uri.scheme == "aura" && app.providers.supports(spec.uri.host.orEmpty())) {
                val provider = spec.uri.host.orEmpty()
                val trackId = spec.uri.lastPathSegment ?: throw java.io.IOException("INVALID_SONG")
                val level = spec.uri.getQueryParameter("quality")
                    ?: PlaybackPreferences(this).defaultQualityFor(isQq = false).level
                var resolvedLevel = level
                val activeStream = fallbackQualityLevels(level).firstNotNullOfOrNull { tryLevel ->
                    app.providers.streamBlocking(provider, trackId, tryLevel)?.takeIf { stream ->
                        isPlayableMediaUrl(stream.url, stream.requestHeaders)
                    }?.also {
                        resolvedLevel = tryLevel
                    }
                } ?: throw java.io.IOException("NO_PLAYABLE_STREAM")
                PlaybackStreams.providerRecords["$provider:$trackId"] = StreamInfo(
                    level = resolvedLevel,
                    codec = "",
                    bitrate = 0,
                    sampleRate = 0,
                )
                val cacheKey = playbackAudioCacheKey(provider, trackId, resolvedLevel, "public")
                val resolvedSpec = if (cacheKey != null) {
                    spec.buildUpon()
                        .setUri(Uri.parse(activeStream.url))
                        .setKey(cacheKey)
                        .setFlags(playbackAudioCacheFlags(spec.flags))
                        .build()
                } else {
                    spec.withUri(Uri.parse(activeStream.url))
                }
                if (activeStream.requestHeaders.isEmpty()) resolvedSpec
                else resolvedSpec.withRequestHeaders(activeStream.requestHeaders)
            } else spec
        }
        val cacheSource = androidx.media3.datasource.cache.CacheDataSource.Factory()
            .setCache(audioCache)
            .setUpstreamDataSourceFactory(resolving)
            .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val cloudSource = ResolvingDataSource.Factory(cacheSource) { spec ->
            val uri = spec.uri
            if (uri.scheme == "aura") {
                uri.getQueryParameter("sourceSwitch")?.let(app.providers::selectedPlaybackStream)?.let { stream ->
                    return@Factory spec.withUri(Uri.parse(stream.url))
                        .withRequestHeaders(spec.httpRequestHeaders + stream.requestHeaders)
                }
                val host = uri.host.orEmpty()
                val trackId = uri.lastPathSegment
                if (trackId != null && (host == "netease" || host == "qqmusic")) {
                    val prefs = PlaybackPreferences(this)
                    val requestedLevel = uri.getQueryParameter("quality") ?: prefs.defaultQualityFor(host == "qqmusic").level
                    val manualOverride = uri.getQueryParameter("manual") == "1"
                    val requestedQuality = StreamQuality.entries.firstOrNull { it.level == requestedLevel } ?: StreamQuality.STANDARD
                    val metered = !manualOverride && btm.m.auraplayer.data.NetworkTrafficPolicy.isMetered(this)
                    val targetQuality = prefs.effectiveQuality(requestedQuality, metered)
                    val scope = if (host == "netease") app.neteaseAudioCacheScope() else app.qqAudioCacheScope()
                    val effectiveLevel = if (metered && targetQuality != requestedQuality) {
                        val cached = if (host == "netease") {
                            trackId.toLongOrNull()?.let { songId ->
                                PlaybackAudioCache.findCachedQuality(this, songId, requestedQuality, targetQuality)
                            }
                        } else {
                            PlaybackAudioCache.findCachedQqQuality(this, trackId, requestedQuality, targetQuality)
                        }
                        (cached ?: targetQuality).level
                    } else {
                        targetQuality.level
                    }
                    val key = playbackAudioCacheKey(host, trackId, effectiveLevel, scope)
                    if (key != null && PlaybackAudioCache.isTrialKey(key)) {
                        runCatching { audioCache.removeResource(key) }
                    }
                    if (key != null && PlaybackAudioCache.isFullyCached(this, key)) {
                        val restored = PlaybackAudioCache.readStreamInfo(this, key)
                            ?: StreamInfo(level = effectiveLevel, codec = "", bitrate = 0, sampleRate = 0)
                        if (host == "netease") {
                            trackId.toLongOrNull()?.let { songId -> PlaybackStreams.records[songId] = restored }
                        } else {
                            PlaybackStreams.qqRecords[trackId] = restored
                        }
                    }
                    val effectiveUri = if (effectiveLevel != uri.getQueryParameter("quality") || manualOverride) {
                        uri.buildUpon().clearQuery().apply {
                            uri.queryParameterNames.filterNot { it == "quality" || it == "manual" }.forEach { name ->
                                uri.getQueryParameters(name).forEach { appendQueryParameter(name, it) }
                            }
                            appendQueryParameter("quality", effectiveLevel)
                        }.build()
                    } else {
                        uri
                    }
                    if (key != null) {
                        spec.buildUpon().setUri(effectiveUri).setKey(key).setFlags(playbackAudioCacheFlags(spec.flags)).build()
                    } else {
                        spec.withUri(effectiveUri)
                    }
                } else {
                    spec
                }
            } else {
                spec
            }
        }
        val source = DefaultDataSource.Factory(this, cloudSource)
        val mediaSourceFactory = DefaultMediaSourceFactory(source, AuraExtractorsFactory())
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 1_500, 3_000)
            .setBackBuffer(0, false)
            .build()
        val renderersFactory = btm.m.auraplayer.audio.EffectsRenderersFactory(
            context = this,
            store = app.effects,
            auraSing = app.auraSing,
            onUsbSinkCreated = { usbAudioSink = it },
        )
        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), !app.effects.state.value.alwaysPlay)
            setHandleAudioBecomingNoisy(true)
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
            setPlaybackSpeed(PlaybackPreferences(this@PlaybackService).speed)
        }
        restoreState(player)
        app.effects.notifyTrackChanged(trackKey(player.currentMediaItem))
        notifyAuraSingTrack(app, player)
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioSessionId: Int) {
                app.effects.audioSessionId = audioSessionId
            }
        })
        player.repeatMode = state.getInt("repeatMode", androidx.media3.common.Player.REPEAT_MODE_ALL)
            .coerceIn(androidx.media3.common.Player.REPEAT_MODE_OFF, androidx.media3.common.Player.REPEAT_MODE_ALL)
        player.shuffleModeEnabled = state.getBoolean("shuffle", false)
        auraMix = AuraMixManager(this, player, mediaSourceFactory, app.effects, app.auraMix, serviceScope)
        val scrobbleTracker = NeteaseScrobbleTracker(app).also {
            neteaseScrobble = it
            it.syncInitial(player)
        }
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: androidx.media3.common.Player.PositionInfo,
                newPosition: androidx.media3.common.Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == androidx.media3.common.Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    scrobbleTracker.onAutoTransition(player)
                } else {
                    app.auraSing.notifyPositionDiscontinuity(newPosition.positionMs.coerceAtLeast(0L))
                }
            }

            override fun onEvents(player: androidx.media3.common.Player, events: androidx.media3.common.Player.Events) {
                if (events.contains(androidx.media3.common.Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    app.effects.notifyTrackChanged(trackKey(player.currentMediaItem))
                    notifyAuraSingTrack(app, player)
                    scrobbleTracker.onMediaItemTransition(player)
                }
                if (events.containsAny(
                        androidx.media3.common.Player.EVENT_MEDIA_METADATA_CHANGED,
                        androidx.media3.common.Player.EVENT_MEDIA_ITEM_TRANSITION,
                        androidx.media3.common.Player.EVENT_PLAYBACK_STATE_CHANGED,
                        androidx.media3.common.Player.EVENT_IS_PLAYING_CHANGED,
                        androidx.media3.common.Player.EVENT_POSITION_DISCONTINUITY,
                    )) {
                    // Media3 rewrites the platform metadata on state/seek changes and drops
                    // extras; SystemUI (ColorOS 媒体空间 / 锁屏) then loses lyricInfo.
                    if (!BuildConfig.CLIO_CAR_EDITION) {
                        systemLyricPublisher.reapplyIfMissing(trackKey(player.currentMediaItem))
                    }
                }
                if (events.containsAny(
                        androidx.media3.common.Player.EVENT_PLAYBACK_STATE_CHANGED,
                        androidx.media3.common.Player.EVENT_IS_PLAYING_CHANGED,
                    )) {
                    scrobbleTracker.onPlaybackStateChanged(player)
                }
                // 音量渐变等高频事件不触发持久化；仅当队列时间线或元数据可能变化时才比对队列内容，
                // 其余暂停、seek、切歌、缓冲/READY、循环/随机切换仅更新轻量播放检查点。
                val maybeQueueContentChanged = events.containsAny(
                    androidx.media3.common.Player.EVENT_TIMELINE_CHANGED,
                    androidx.media3.common.Player.EVENT_MEDIA_METADATA_CHANGED,
                )
                if (maybeQueueContentChanged || events.containsAny(
                        androidx.media3.common.Player.EVENT_MEDIA_ITEM_TRANSITION,
                        androidx.media3.common.Player.EVENT_POSITION_DISCONTINUITY,
                        androidx.media3.common.Player.EVENT_PLAYBACK_STATE_CHANGED,
                        androidx.media3.common.Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        androidx.media3.common.Player.EVENT_REPEAT_MODE_CHANGED,
                        androidx.media3.common.Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    )) {
                    saveState(player, checkQueueContent = maybeQueueContentChanged)
                    if (!BuildConfig.CLIO_CAR_EDITION) {
                        WidgetUpdateCoordinator.requestUpdate(this@PlaybackService)
                        app.cutoutRingController.notifyPlaybackChanged()
                    }
                }
                if (!BuildConfig.CLIO_CAR_EDITION) {
                    // 逐字歌词组件只在实例存在时工作；这里只做事件分发，没有组件时控制器立即退出。
                    lyricWidgetController?.onPlayerEvents(events)
                }
            }
        })
        val activity = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_MEDIA_PLAYER)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val transport = btm.m.auraplayer.audio.FadingPlayer(player, app.effects, serviceScope)
        playerInstance = player
        transportInstance = transport
        val bitmapLoader = CacheBitmapLoader(AuraMediaBitmapLoader(this, DataSourceBitmapLoader(this)))
        if (!BuildConfig.CLIO_CAR_EDITION) {
            setMediaNotificationProvider(lyricNotificationProvider)
        }
        session = MediaSession.Builder(this, transport)
            .setSessionActivity(activity)
            .setBitmapLoader(bitmapLoader)
            .build()
        if (!BuildConfig.CLIO_CAR_EDITION) {
            lyriconBridge = LyriconPlaybackBridge(app, player, serviceScope)
            mediaChannelLyricBridge = MediaChannelLyricBridge(
                app = app,
                player = player,
                scope = serviceScope,
                publisher = systemLyricPublisher,
                notificationProvider = lyricNotificationProvider,
                requestNotificationUpdate = ::triggerNotificationUpdate,
            )
            lyricWidgetController = LyricWidgetController(app, player, serviceScope).also { it.sync() }
            WidgetUpdateCoordinator.requestUpdate(this)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        if (app.effects.usbExclusiveEnabled) {
                            val usbDev = btm.m.auraplayer.audio.usb.UsbAudioDevice.getInstance(this@PlaybackService)
                            val audioDev = usbDev.findUsbAudioDevice()
                            if (audioDev != null && !usbDev.hasPermission(audioDev)) {
                                usbDev.requestPermission(audioDev) {
                                    usbAudioSink?.onUsbAttached() ?: app.effects.refreshUsbStatus()
                                }
                            } else {
                                usbAudioSink?.onUsbAttached() ?: app.effects.refreshUsbStatus()
                            }
                        }
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        val detached = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        usbAudioSink?.onUsbDetached(detached) ?: app.effects.refreshUsbStatus()
                    }
                }
            }
        }
        usbReceiver = receiver
        registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            },
            Context.RECEIVER_EXPORTED,
        )
        val audioManager = getSystemService(AudioManager::class.java)
        val deviceCb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                val hasUsb = addedDevices.any {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                if (hasUsb && app.effects.usbExclusiveEnabled) {
                    val usbDev = btm.m.auraplayer.audio.usb.UsbAudioDevice.getInstance(this@PlaybackService)
                    val audioDev = usbDev.findUsbAudioDevice()
                    if (audioDev != null && !usbDev.hasPermission(audioDev)) {
                        usbDev.requestPermission(audioDev) {
                            usbAudioSink?.onUsbAttached() ?: app.effects.refreshUsbStatus()
                        }
                    } else {
                        usbAudioSink?.onUsbAttached() ?: app.effects.refreshUsbStatus()
                    }
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                val hasUsb = removedDevices.any {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                if (hasUsb && btm.m.auraplayer.audio.usb.UsbAudioDevice.getInstance(this@PlaybackService).findUsbAudioDevice() == null) {
                    // Only treat as physical removal when UsbManager also reports no USB audio device.
                    usbAudioSink?.onUsbDetached(null) ?: app.effects.refreshUsbStatus()
                }
            }
        }
        audioDeviceCallback = deviceCb
        audioManager?.registerAudioDeviceCallback(deviceCb, android.os.Handler(android.os.Looper.getMainLooper()))
        serviceScope.launch {
            var previousAlways = app.effects.state.value.alwaysPlay
            var previousUsbExclusive = app.effects.state.value.usbExclusive
            var previousUsbBufferMs = app.effects.state.value.usbBufferMs
            var previousUsbLockFixed = app.effects.state.value.usbLockFixedFormat
            var previousUsbVolume = app.effects.state.value.usbVolume
            app.effects.state.collect { settings ->
                if (settings.alwaysPlay != previousAlways) {
                    previousAlways = settings.alwaysPlay
                    player.setAudioAttributes(player.audioAttributes, !settings.alwaysPlay)
                }
                if (settings.usbExclusive != previousUsbExclusive) {
                    previousUsbExclusive = settings.usbExclusive
                    usbAudioSink?.onExclusiveToggled(settings.usbExclusive)
                }
                if (settings.usbBufferMs != previousUsbBufferMs || settings.usbLockFixedFormat != previousUsbLockFixed) {
                    previousUsbBufferMs = settings.usbBufferMs
                    previousUsbLockFixed = settings.usbLockFixedFormat
                    usbAudioSink?.onUsbTuningChanged()
                }
                if (settings.usbVolume != previousUsbVolume) {
                    previousUsbVolume = settings.usbVolume
                    usbAudioSink?.onUsbVolumeChanged(settings.usbVolume)
                }
            }
        }
        serviceScope.launch {
            val prefs = PlaybackPreferences(this@PlaybackService)
            var lastSavedPosition = -1L
            var elapsedTicks = 0
            while (true) {
                val deadline = prefs.sleepDeadline
                if (deadline > 0 && android.os.SystemClock.elapsedRealtime() >= deadline) {
                    prefs.sleepDeadline = 0L
                    transport.pause()
                }
                scrobbleTracker.onTick(player)
                elapsedTicks++
                if (elapsedTicks >= 4 && player.isPlaying) {
                    elapsedTicks = 0
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    if (kotlin.math.abs(pos - lastSavedPosition) >= 1500L) {
                        lastSavedPosition = pos
                        queueStore.savePositionOnly(pos)
                    }
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        val action = intent?.action
        if (!BuildConfig.CLIO_CAR_EDITION && action in WidgetActionReceiver.SUPPORTED_ACTIONS) {
            if ((playerInstance?.mediaItemCount ?: 0) <= 0) {
                ensureFallbackForegroundAndStop()
            } else {
                handleWidgetAction(intent, forcePlayOnColdStart = true)
            }
        }
        return result
    }

    internal fun currentWidgetSnapshot(): WidgetPlaybackSnapshot? {
        val player = playerInstance ?: return null
        val playRequested = transportInstance?.isPlayRequested ?: player.playWhenReady
        return WidgetPlaybackState.fromLivePlayer(player, playRequested)
    }

    /** 桌面歌词组件新增/删除/尺寸变化时由广播转交给控制器。 */
    internal fun onLyricWidgetsChanged() {
        if (!BuildConfig.CLIO_CAR_EDITION) lyricWidgetController?.onWidgetsChanged()
    }

    internal fun currentPlaybackRequest(): Boolean? = transportInstance?.isPlayRequested

    internal fun currentCutoutRingPlayback(): btm.m.auraplayer.ui.CutoutRingPlaybackSnapshot? {
        val player = playerInstance ?: return null
        val item = player.currentMediaItem ?: return null
        val playRequested = transportInstance?.isPlayRequested ?: player.playWhenReady
        return btm.m.auraplayer.ui.CutoutRingPlaybackSnapshot(
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.takeIf { it > 0L } ?: 0L,
            isPlaying = player.isPlaying || (playRequested && player.playbackState == androidx.media3.common.Player.STATE_BUFFERING),
            playbackSpeed = player.playbackParameters.speed,
            artworkUri = item.mediaMetadata.artworkUri?.toString(),
        )
    }

    internal fun handleWidgetAction(intent: Intent?, forcePlayOnColdStart: Boolean = false) {
        val player = playerInstance ?: return
        val transport = transportInstance ?: return
        when (intent?.action) {
            WidgetActionReceiver.ACTION_PLAY_PAUSE -> {
                if (!forcePlayOnColdStart && transport.isPlayRequested) {
                    transport.pause()
                } else {
                    if (player.playbackState == androidx.media3.common.Player.STATE_IDLE) {
                        player.prepare()
                    }
                    transport.play()
                }
            }
            WidgetActionReceiver.ACTION_NEXT -> {
                if (player.playbackState == androidx.media3.common.Player.STATE_IDLE) {
                    player.prepare()
                }
                transport.seekToNextMediaItem()
                if (forcePlayOnColdStart) transport.play()
            }
            WidgetActionReceiver.ACTION_PREV -> {
                if (player.playbackState == androidx.media3.common.Player.STATE_IDLE) {
                    player.prepare()
                }
                transport.seekToPrevious()
                if (forcePlayOnColdStart) transport.play()
            }
            WidgetActionReceiver.ACTION_PLAY_QUEUE_INDEX -> {
                val index = intent.getIntExtra(WidgetActionReceiver.EXTRA_QUEUE_INDEX, -1)
                if (index in 0 until player.mediaItemCount) {
                    player.seekToDefaultPosition(index)
                    player.prepare()
                    transport.play()
                }
            }
        }
        if (!BuildConfig.CLIO_CAR_EDITION) WidgetUpdateCoordinator.requestUpdate(this)
    }

    private fun ensureFallbackForegroundAndStop() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null && nm.getNotificationChannel(WIDGET_FALLBACK_CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    WIDGET_FALLBACK_CHANNEL_ID,
                    "Clio Player Playback",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, WIDGET_FALLBACK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_clio)
            .setContentTitle("Clio Player")
            .setSilent(true)
            .build()
        startForeground(WIDGET_FALLBACK_NOTIFICATION_ID, notification)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onTaskRemoved(rootIntent: Intent?) {
        session?.player?.let { saveState(it, checkQueueContent = true, synchronous = true) }
        if (session?.player?.playWhenReady != true) {
            neteaseScrobble?.flushOnStop()
            stopSelf()
        }
    }
    override fun onDestroy() {
        neteaseScrobble?.flushOnStop()
        neteaseScrobble = null
        if (activeInstance === this) activeInstance = null
        usbReceiver?.let { runCatching { unregisterReceiver(it) } }
        usbReceiver = null
        audioDeviceCallback?.let { cb ->
            runCatching { getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(cb) }
        }
        audioDeviceCallback = null
        if (!BuildConfig.CLIO_CAR_EDITION) {
            lyriconBridge?.close()
            lyriconBridge = null
            mediaChannelLyricBridge?.release()
            mediaChannelLyricBridge = null
            lyricWidgetController?.release()
            lyricWidgetController = null
        }
        serviceScope.cancel()
        auraMix?.close(); auraMix = null
        (application as AuraApplication).effects.audioSessionId = 0
        playerInstance = null
        transportInstance = null
        session?.run {
            saveState(player, checkQueueContent = true, synchronous = true)
            player.release()
            release()
        }
        queueStore.shutdown()
        session = null
        if (!BuildConfig.CLIO_CAR_EDITION) {
            (application as AuraApplication).cutoutRingController.notifyPlaybackChanged()
            WidgetUpdateCoordinator.requestUpdate(this)
        }
        super.onDestroy()
    }

    private fun trackKey(item: MediaItem?): String =
        item?.let { it.mediaId.ifBlank { it.localConfiguration?.uri?.toString().orEmpty() } }.orEmpty()

    /** Updates ColorOS lyric metadata without touching the player's playlist or current item. */
    internal fun publishSystemLyric(trackKey: String, lyricInfo: String?) {
        if (BuildConfig.CLIO_CAR_EDITION) return
        systemLyricPublisher.publish(trackKey, lyricInfo)
    }

    internal fun refreshLyricon() {
        if (BuildConfig.CLIO_CAR_EDITION) return
        lyriconBridge?.refreshTranslation()
    }

    private fun notifyAuraSingTrack(app: AuraApplication, player: androidx.media3.common.Player) {
        val item = player.currentMediaItem
        val key = trackKey(item)
        val uri = item?.localConfiguration?.uri?.toString().orEmpty()
        val md = item?.mediaMetadata
        app.auraSing.notifyTrackChanged(
            songKey = key,
            uriString = uri,
            title = md?.title?.toString().orEmpty(),
            artist = md?.artist?.toString().orEmpty(),
            album = md?.albumTitle?.toString().orEmpty(),
            positionMs = player.currentPosition.coerceAtLeast(0L),
        )
    }

    private fun restoreState(player: androidx.media3.exoplayer.ExoPlayer) {
        val restored = queueStore.restore() ?: return
        val items = restored.items.map { item ->
            MediaItem.Builder().setMediaId(item.id)
                .setUri(item.uri)
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(item.title)
                    .setArtist(item.artist)
                    .setAlbumTitle(item.album)
                    .setExtras(android.os.Bundle().apply {
                        putLong("albumId", item.albumId)
                        putLong("artistId", item.artistId)
                        putLong("sourceId", item.sourceId)
                        putString("artists", item.artists)
                    })
                    .setDurationMs(item.duration)
                    .setArtworkUri(item.artwork.takeIf(String::isNotBlank)?.let(Uri::parse))
                    .build())
                .build()
        }
        if (items.isEmpty()) return
        val index = restored.index.coerceIn(items.indices)
        val position = restored.position.coerceAtLeast(0L)
        player.setMediaItems(items, index, position)
        // Avoid eagerly buffering cloud streams on cold start until the user explicitly resumes playback.
        val restoredScheme = items[index].localConfiguration?.uri?.scheme
        if (!restoredScheme.equals("aura", ignoreCase = true)) {
            player.prepare()
        }
        // Never resume auto-play on cold relaunch after exiting while playing; keep restored track and progress.
        player.playWhenReady = false
    }

    private fun saveState(
        player: androidx.media3.common.Player,
        checkQueueContent: Boolean = true,
        synchronous: Boolean = false,
    ) {
        val count = player.mediaItemCount
        if (count == 0) {
            // 空队列绝不能 clear()：冷启动时播放器还没恢复队列就调到这里，
            // 一清空就把「上次播到哪」抹掉了，桌面小组件会退回「暂无播放」。
            // 只把播放状态置为暂停，队列与当前曲目原样保留。
            queueStore.recordEmptyQueue(synchronous)
            return
        }
        val currentIndex = player.currentMediaItemIndex
        val checkpoint = PlaybackCheckpoint(
            index = currentIndex,
            position = player.currentPosition.coerceAtLeast(0L),
            playing = player.playWhenReady && player.playbackState != androidx.media3.common.Player.STATE_ENDED,
            repeatMode = player.repeatMode,
            shuffle = player.shuffleModeEnabled,
        )
        if (!checkQueueContent &&
            queueStore.matchesBaselineQuickCheck(
                mediaItemCount = count,
                currentIndex = currentIndex,
                currentItem = player.currentMediaItem?.toPersistedQueueItem(),
            )
        ) {
            queueStore.saveCheckpoint(checkpoint, synchronous)
            return
        }
        val snapshot = List(count) { index ->
            player.getMediaItemAt(index).toPersistedQueueItem()
        }
        queueStore.saveQueueContentAndCheckpoint(snapshot, checkpoint, synchronous)
    }

    private fun MediaItem.toPersistedQueueItem(): PersistedQueueItem {
        val md = mediaMetadata
        val rawUri = localConfiguration?.uri?.toString().orEmpty()
        return PersistedQueueItem(
            id = mediaId,
            uri = stripAuraManualQueryParameter(rawUri),
            title = md.title?.toString().orEmpty(),
            artist = md.artist?.toString().orEmpty(),
            album = md.albumTitle?.toString().orEmpty(),
            albumId = md.extras?.getLong("albumId") ?: 0L,
            artistId = md.extras?.getLong("artistId") ?: 0L,
            sourceId = md.extras?.getLong("sourceId") ?: 0L,
            artists = md.extras?.getString("artists") ?: "[]",
            duration = md.durationMs ?: 0L,
            artwork = md.artworkUri?.toString().orEmpty(),
        )
    }

    private inner class AuraMediaBitmapLoader(
        private val context: android.content.Context,
        private val fallback: DataSourceBitmapLoader,
    ) : BitmapLoader {
        override fun supportsMimeType(mimeType: String): Boolean = fallback.supportsMimeType(mimeType)

        override fun decodeBitmap(data: ByteArray): ListenableFuture<android.graphics.Bitmap> =
            fallback.decodeBitmap(data)

        override fun loadBitmap(uri: Uri): ListenableFuture<android.graphics.Bitmap> {
            val scheme = uri.scheme?.lowercase()
            if (scheme == LocalAudioArtwork.SCHEME || scheme == "http" || scheme == "https") {
                val future = SettableFuture.create<android.graphics.Bitmap>()
                serviceScope.launch(Dispatchers.IO) {
                    val targetSize = if (scheme == LocalAudioArtwork.SCHEME) 1024 else 640
                    val bitmap = runCatching {
                        val result = SingletonImageLoader.get(context).execute(
                            ImageRequest.Builder(context)
                                .data(uri.toString())
                                .size(targetSize)
                                .allowHardware(false)
                                .build(),
                        ) as? SuccessResult
                        result?.image?.toBitmap()
                    }.getOrNull()
                    if (bitmap != null) {
                        future.set(bitmap)
                    } else {
                        val fallbackUri = if (scheme == LocalAudioArtwork.SCHEME) {
                            LocalAudioArtwork.parse(uri.toString())?.albumArtUri
                                ?.takeIf { it.isNotBlank() }
                                ?.let(Uri::parse)
                        } else {
                            uri
                        }
                        if (fallbackUri != null) {
                            runCatching { fallback.loadBitmap(fallbackUri).get() }
                                .onSuccess(future::set)
                                .onFailure(future::setException)
                        } else {
                            future.setException(java.io.IOException("ARTWORK_UNAVAILABLE"))
                        }
                    }
                }
                return future
            }
            return fallback.loadBitmap(uri)
        }
    }
}

private val QUALITY_FALLBACK_LADDER = listOf("jymaster", "hires", "lossless", "exhigh", "higher", "standard")

private fun fallbackQualityLevels(requested: String): List<String> = buildList {
    add(requested)
    val start = QUALITY_FALLBACK_LADDER.indexOf(requested)
    val tail = if (start >= 0) QUALITY_FALLBACK_LADDER.drop(start + 1) else listOf("lossless", "exhigh", "higher", "standard")
    for (level in tail) {
        if (level != requested) add(level)
    }
}

private data class ResolvedPlatformStream(
    val level: String,
    val url: String,
    val info: StreamInfo?,
)

private fun PlaybackService.resolvePlatformStreamWithFallback(
    app: AuraApplication,
    providerId: String,
    trackKeyPrefix: String,
    trackId: String,
    requestedLevel: String,
    hint: PlaybackHint,
    resolveNative: (String) -> String?,
    getRecord: () -> StreamInfo?,
    putRecord: (StreamInfo) -> Unit,
): ResolvedPlatformStream {
    val preferLx = app.providers.lxAvailable(providerId)
    var firstTrialUrl: String? = null
    var firstTrialLevel = requestedLevel
    var firstTrialInfo: StreamInfo? = null

    for (tryLevel in fallbackQualityLevels(requestedLevel)) {
        val nativeUrl = resolveNative(tryLevel)
        var resolvedInfo = getRecord()
        if (nativeUrl != null && !preferLx && resolvedInfo?.isTrial != true) {
            val finalInfo = resolvedInfo?.copy(level = tryLevel)
                ?: StreamInfo(level = tryLevel, codec = "", bitrate = 0, sampleRate = 0)
            putRecord(finalInfo)
            return ResolvedPlatformStream(tryLevel, nativeUrl, finalInfo)
        }
        if (nativeUrl != null && resolvedInfo?.isTrial == true && firstTrialUrl == null) {
            firstTrialUrl = nativeUrl
            firstTrialLevel = tryLevel
            firstTrialInfo = resolvedInfo
        }
        val lxUrl = app.providers.resolveLxBlocking(
            providerId,
            trackId,
            tryLevel,
            hint.title,
            hint.artists,
            hint.album,
            hint.durationMs,
        )?.url?.takeIf { url -> isPlayableMediaUrl(url) }
        if (lxUrl != null) {
            val finalInfo = (resolvedInfo?.copy(level = tryLevel, isTrial = false))
                ?: StreamInfo(level = tryLevel, codec = "", bitrate = 0, sampleRate = 0)
            putRecord(finalInfo)
            val fallbackNote = if (tryLevel != requestedLevel) " (由 $requestedLevel 自动回退)" else ""
            btm.m.auraplayer.provider.ProviderDiagnostics.log(
                this,
                "PLAY",
                "$trackKeyPrefix $trackId 使用 LX 完整音源 q=$tryLevel$fallbackNote",
            )
            return ResolvedPlatformStream(tryLevel, lxUrl, finalInfo)
        }
        if (nativeUrl != null && resolvedInfo?.isTrial != true && isPlayableMediaUrl(nativeUrl)) {
            val finalInfo = resolvedInfo?.copy(level = tryLevel)
                ?: StreamInfo(level = tryLevel, codec = "", bitrate = 0, sampleRate = 0)
            putRecord(finalInfo)
            return ResolvedPlatformStream(tryLevel, nativeUrl, finalInfo)
        }
    }

    if (hint.title.isNotBlank()) {
        for (tryLevel in listOf(requestedLevel, "lossless", "standard").distinct()) {
            val resolution = runBlocking {
                app.providers.resolveByMetadata(
                    title = hint.title,
                    artists = hint.artists,
                    album = hint.album,
                    durationMs = hint.durationMs,
                    qualityLevel = tryLevel,
                    excludedTrackKeys = setOf("$trackKeyPrefix:$trackId"),
                )
            }
            if (resolution != null && !resolution.stream.isTrial &&
                isPlayableMediaUrl(resolution.stream.url, resolution.stream.requestHeaders)
            ) {
                val finalInfo = StreamInfo(level = tryLevel, codec = "", bitrate = 0, sampleRate = 0, isTrial = false)
                putRecord(finalInfo)
                btm.m.auraplayer.provider.ProviderDiagnostics.log(
                    this,
                    "PLAY",
                    "$trackKeyPrefix $trackId 跨平台匹配 ${resolution.track.providerId}:${resolution.track.trackId} q=$tryLevel",
                )
                return ResolvedPlatformStream(tryLevel, resolution.stream.url, finalInfo)
            }
        }
    }

    if (firstTrialUrl != null) {
        return ResolvedPlatformStream(firstTrialLevel, firstTrialUrl, firstTrialInfo)
    }
    throw java.io.IOException("NO_PLAYABLE_STREAM")
}

private val mediaProbeClient by lazy {
    btm.m.auraplayer.data.CloudHttpClient.media.newBuilder()
        .connectTimeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()
}

private fun isPlayableMediaUrl(url: String, headers: Map<String, String> = emptyMap()): Boolean {
    if (url.isBlank()) return false
    return runCatching {
        val builder = okhttp3.Request.Builder()
            .url(url)
            .header("Range", "bytes=0-0")
        for ((k, v) in headers) {
            if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v)
        }
        mediaProbeClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use false
            val ct = resp.header("Content-Type")?.lowercase().orEmpty()
            !ct.startsWith("text/html") && !ct.startsWith("application/json") && !ct.startsWith("text/plain")
        }
    }.getOrDefault(false)
}

private data class PlaybackHint(
    val title: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val durationMs: Long = 0L,
)

private fun Uri.playbackHint(): PlaybackHint {
    val title = getQueryParameter("title").orEmpty()
    val artistLine = getQueryParameter("artist").orEmpty()
    return PlaybackHint(
        title = title,
        artists = artistLine.split('/', '&', '、').map(String::trim).filter(String::isNotBlank),
        album = getQueryParameter("album").orEmpty(),
        durationMs = getQueryParameter("duration")?.toLongOrNull() ?: 0L,
    )
}
