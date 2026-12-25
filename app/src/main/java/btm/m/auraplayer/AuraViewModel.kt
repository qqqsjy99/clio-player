package btm.m.auraplayer

import btm.m.auraplayer.playback.toPlaybackSong

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.compose.runtime.*
import btm.m.auraplayer.data.*
import btm.m.auraplayer.download.MusicDownloads
import btm.m.auraplayer.lyrics.LyricOffsetPreferences
import btm.m.auraplayer.lyrics.normalizeLyricOffsetMs
import btm.m.auraplayer.playback.PlaybackService
import btm.m.auraplayer.ui.tr
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import coil3.SingletonImageLoader
import coil3.request.ImageRequest

internal const val HEARTBEAT_PLAYBACK_MODE = 3
internal const val ROAMING_PLAYBACK_MODE = 4

class AuraViewModel(application: Application) : AndroidViewModel(application) {
    private data class HeartbeatQueue(
        val items: List<MediaItem>, val index: Int, val positionMs: Long, val content: CloudPlaylistContent?,
    )

    private companion object {
        var originalHeartbeatQueue: HeartbeatQueue? = null
        var roamingModeActive: Boolean = false
        var lastExitedRoamingAtMs: Long = 0L
    }

    val app = application as AuraApplication
    val settings get() = app.settings
    val history get() = app.history
    val cloudLibrary get() = app.cloudLibrary
    val songSort = SongSortSettings(application)
    val playlistSort = PlaylistSortSettings(application)
    var sortedSongs by mutableStateOf<List<Song>>(emptyList()); private set
    var roamingPreviewSong by mutableStateOf<Song?>(null); private set
    private var roamingBatch: List<Song> = emptyList()
    private var roamingRefreshJob: Job? = null
    private var roamingLoadMoreJob: Job? = null
    private var sortJob: Job? = null
    fun sortSongs(order: SongSort) { songSort.update(order); updateSortedSongs() }
    fun playlistSortOrder(collectionKey: String): SongSort = playlistSort.orderFor(collectionKey)
    fun setPlaylistSortOrder(collectionKey: String, order: SongSort) { playlistSort.update(collectionKey, order) }
    private fun updateSortedSongs() {
        sortJob?.cancel()
        val source = songs
        val order = songSort.order
        sortJob = viewModelScope.launch { sortedSongs = withContext(Dispatchers.Default) { order.apply(source) } }
    }
    var songs by mutableStateOf<List<Song>>(emptyList()); private set
    private val blockedSongsStore = BlockedSongsStore(application)
    var blockedSongs by mutableStateOf(blockedSongsStore.load()); private set
    var manualImportCount by mutableIntStateOf(ManualImportStore(application).count()); private set
    var scanning by mutableStateOf(false); private set
    var restoringLocalLibrary by mutableStateOf(true); private set
    private val selectedFolderStore = btm.m.auraplayer.folderscan.SelectedFolderStore(application)
    private val localCache = LocalLibraryCache(application)
    private val cloudHomeSnapshotStore = btm.m.auraplayer.data.CloudHomeSnapshotStore(application)
    private var scanGeneration = 0
    private var librarySnapshotVersion = 0L
    private val downloadsDuringScan = linkedMapOf<String, Song>()
    private val importsDuringScan = linkedMapOf<String, Song>()
    var selectedFolders by mutableStateOf(selectedFolderStore.list()); private set
    var hasPermission by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var account by mutableStateOf<CloudAccount?>(null); private set
    var savedAccounts by mutableStateOf<List<StoredCloudAccount>>(emptyList()); private set
    var cloudPlaylists by mutableStateOf<List<CloudPlaylist>>(emptyList()); private set
    var cloudPlaylistsLoading by mutableStateOf(false); private set
    var cloudPlaylistsFailed by mutableStateOf(false); private set
    var cloudPlaylistsHasMore by mutableStateOf(false); private set
    var cloudHomeItems by mutableStateOf<List<CloudHomeItem>>(emptyList()); private set
    var cloudDiscoverAlbums by mutableStateOf<List<CloudHomeItem>>(emptyList()); private set
    var cloudDiscoverAlbumsRefreshing by mutableStateOf(false); private set
    var cloudHomeCharts by mutableStateOf<List<NeteaseChartItem>>(NeteaseChartCatalog.defaultHomeItems()); private set
    var cloudChartsByGroup by mutableStateOf<Map<NeteaseChartGroup, List<NeteaseChartItem>>>(NeteaseChartCatalog.defaultGroupedItems()); private set
    var cloudChartsLoading by mutableStateOf(false); private set
    var cloudChartsFailed by mutableStateOf(false); private set
    var cloudRecommendedPlaylists by mutableStateOf<List<CloudHomeItem>>(emptyList()); private set
    var cloudFollowedAlbums by mutableStateOf<List<CloudHomeItem>>(emptyList()); private set
    var cloudHomeLoading by mutableStateOf(false); private set
    var cloudHomeFailed by mutableStateOf(false); private set
    var cloudRecentSongs by mutableStateOf<List<Song>>(emptyList()); private set
    var cloudFollowedArtists by mutableStateOf<List<CloudArtist>>(emptyList()); private set
    private var cloudFollowedArtistsJob: Job? = null
    var cloudRankPreviewSongs by mutableStateOf<List<Song>>(emptyList()); private set
    var cloudDailySongs by mutableStateOf<List<Song>>(emptyList()); private set
    var cloudPublicBanners by mutableStateOf<List<CloudHomeItem>>(emptyList()); private set
    var heartbeatLoading by mutableStateOf(false); private set
    var listeningRankWeek by mutableStateOf(false); private set
    private var cloudHomeJob: Job? = null
    private var cloudChartsJob: Job? = null
    private var cloudChartsHydrated = false
    private var cloudHomePlayJob: Job? = null
    private var dailySongsJob: Deferred<List<Song>?>? = null
    private var dailySongsUserId: Long? = null
    private var cloudHomeUserId: Long? = null
    private var cloudHomeLoadedAtMs: Long = 0L
    private var cloudRecommendedSinglesCache: List<Song> = emptyList()
    private var cloudRecommendedSinglesUserId: Long? = null
    private var rankPreviewJob: Job? = null
    private var heartbeatJob: Job? = null
    private var tasteProfile: NeteaseTasteProfile? = null
    private var tasteProfileJob: Deferred<NeteaseTasteProfile?>? = null
    private var tasteProfileKey: Pair<Int, Long>? = null
    private var tasteProfileStoreRevision: Int = -1
    private var discoverAlbumsJob: Job? = null
    private var cloudPlaylistOffset = 0
    private var cloudPlaylistRetryReset = false
    private var cloudPlaylistRetryRefresh = false
    private var cloudPlaylistJob: Job? = null
    var cloudCollection by mutableStateOf<CloudPlaylistContent?>(null); private set
    private val cloudContents = linkedMapOf<Long, CloudPlaylistContent>()
    private var cloudQueue: CloudPlaylistContent? = null
    var cloudBusy by mutableStateOf(false); private set
    var loginMessage by mutableStateOf(""); private set
    var smsRemaining by mutableIntStateOf(0); private set
    var current by mutableStateOf<Song?>(null); private set
    var playing by mutableStateOf(false); private set
    var playbackRequested by mutableStateOf(false); private set
    val playbackPreferences = btm.m.auraplayer.playback.PlaybackPreferences(application)
    var neteaseQuality by mutableStateOf(playbackPreferences.neteaseQuality); private set
    var qqQuality by mutableStateOf(playbackPreferences.qqQuality); private set
    val quality: btm.m.auraplayer.playback.StreamQuality
        get() = if (current?.isQq == true) qqQuality else neteaseQuality
    var cellularQuality by mutableStateOf(playbackPreferences.cellularQuality); private set
    var wifiOnlyMotionCover by mutableStateOf(playbackPreferences.wifiOnlyMotionCover); private set
    var audioCacheMaxMb by mutableIntStateOf(playbackPreferences.audioCacheMaxMb); private set
    var showTranslation by mutableStateOf(playbackPreferences.translation); private set
    var showPronunciation by mutableStateOf(playbackPreferences.pronunciation); private set
    var lyricTranslationSource by mutableStateOf(playbackPreferences.translationSource); private set
    var hasDualTranslationSources by mutableStateOf(false); private set
    private var resolvedLyricsVariant: btm.m.auraplayer.lyrics.ResolvedLyrics? = null
    private val lyricPreferences = btm.m.auraplayer.lyrics.LyricPreferences(application)
    var lyricSize by mutableStateOf(lyricPreferences.size); private set
    fun changeLyricSize(value: btm.m.auraplayer.lyrics.LyricSize) {
        lyricSize = value; lyricPreferences.size = value
    }

    private val lyricOffsetPreferences = LyricOffsetPreferences(application)

    /** Effective offset for the current song, or for [previewLyricOffsetMs] while a slider is dragged. */
    var lyricOffsetMs by mutableIntStateOf(lyricOffsetPreferences.effectiveMs(null)); private set
    var globalLyricOffsetMs by mutableIntStateOf(lyricOffsetPreferences.globalMs); private set
    var lyricOffsetOverridden by mutableStateOf(false); private set

    /**
     * In-memory preview while a slider is being dragged. Persisting on every 0.1 s step would
     * rebuild the media notification and Lyricon song dozens of times and make lock-screen text
     * flash; the store is written once when the drag ends.
     */
    var previewLyricOffsetMs by mutableStateOf<Int?>(null); private set
    var previewGlobalLyricOffsetMs by mutableStateOf<Int?>(null); private set
    val effectiveLyricOffsetMs: Int
        get() = previewLyricOffsetMs
            ?: if (!lyricOffsetOverridden) previewGlobalLyricOffsetMs ?: lyricOffsetMs else lyricOffsetMs

    /** The offset can only be calibrated when the current lyric has a real timeline. */
    val canAdjustLyricOffset: Boolean
        get() = lyrics.size >= 2 && lyrics.map { it.start }.distinct().size >= 2
    val lyricOffsetDisabledReason: String?
        get() = when {
            lyricsLoading -> tr("lyric_offset_loading", "歌词加载中，暂不能校准")
            lyrics.isEmpty() -> tr("lyric_offset_no_lyrics", "暂无歌词，暂不能校准")
            !canAdjustLyricOffset -> tr("lyric_offset_untimed", "当前歌词没有时间轴，无法校准")
            else -> null
        }

    private fun refreshLyricOffset() {
        val key = current?.key
        lyricOffsetMs = lyricOffsetPreferences.effectiveMs(key)
        globalLyricOffsetMs = lyricOffsetPreferences.globalMs
        lyricOffsetOverridden = key != null && lyricOffsetPreferences.songMs(key) != null
        previewLyricOffsetMs = null
        previewGlobalLyricOffsetMs = null
    }

    fun previewCurrentSongLyricOffset(ms: Int) {
        if (!canAdjustLyricOffset) return
        previewLyricOffsetMs = normalizeLyricOffsetMs(ms)
    }

    /** Drops an uncommitted drag preview without touching the stored value. */
    fun cancelLyricOffsetPreview() {
        previewLyricOffsetMs = null
    }

    fun commitCurrentSongLyricOffset(ms: Int) {
        val key = current?.key
        if (key != null) lyricOffsetPreferences.setSongMs(key, ms)
        lyricOffsetMs = lyricOffsetPreferences.effectiveMs(key)
        lyricOffsetOverridden = key != null && lyricOffsetPreferences.songMs(key) != null
        previewLyricOffsetMs = null
        syncSystemStatusLyric()
    }

    fun resetCurrentSongLyricOffset() {
        val key = current?.key ?: return
        lyricOffsetPreferences.clearSong(key)
        lyricOffsetMs = lyricOffsetPreferences.effectiveMs(key)
        lyricOffsetOverridden = false
        previewLyricOffsetMs = null
        syncSystemStatusLyric()
    }

    fun previewGlobalLyricOffset(ms: Int) {
        // The settings slider always tracks the finger; only an uncalibrated song follows it on
        // the playback page, while a per-song override keeps owning that song.
        previewGlobalLyricOffsetMs = normalizeLyricOffsetMs(ms)
    }

    fun cancelGlobalLyricOffsetPreview() {
        previewGlobalLyricOffsetMs = null
    }

    fun commitGlobalLyricOffset(ms: Int) {
        lyricOffsetPreferences.globalMs = ms
        globalLyricOffsetMs = lyricOffsetPreferences.globalMs
        if (!lyricOffsetOverridden) lyricOffsetMs = globalLyricOffsetMs
        previewGlobalLyricOffsetMs = null
        previewLyricOffsetMs = null
        syncSystemStatusLyric()
    }
    var position by mutableLongStateOf(0L); private set
    var duration by mutableLongStateOf(0L); private set
    var queue by mutableStateOf<List<Song>>(emptyList()); private set
    var queueIndex by mutableIntStateOf(-1); private set
    var playbackMode by mutableIntStateOf(0); private set
    var availableQualities by mutableStateOf<List<btm.m.auraplayer.playback.StreamQuality>>(emptyList()); private set
    var qualityLoading by mutableStateOf(false); private set
    var qualityError by mutableStateOf(false); private set
    var qualityDetails by mutableStateOf<List<btm.m.auraplayer.playback.CloudQuality>>(emptyList()); private set
    var playbackSpeed by mutableFloatStateOf(playbackPreferences.speed); private set
    var sleepRemaining by mutableLongStateOf(0L); private set
    var downloadBusy by mutableStateOf(false); private set
    var deletingDownload by mutableStateOf(false); private set
    var downloadedSongs by mutableStateOf<List<Song>>(emptyList()); private set
    private val downloadsPreferences = MusicDownloads.completedPreferences(application)
    private var seenDownloadUris = emptySet<String>()
    private val downloadsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshDownloadedSongs() }
    var streamInfo by mutableStateOf<btm.m.auraplayer.playback.StreamInfo?>(null); private set
    private var qualityJob: Job? = null
    private var qualitySongKey: String? = null
    var localAudioDetails by mutableStateOf<btm.m.auraplayer.playback.AudioDetails?>(null); private set
    private var localAudioBase: btm.m.auraplayer.playback.AudioDetails? = null
    private var audioJob: Job? = null
    var audioFormat by mutableStateOf<androidx.media3.common.Format?>(null); private set
    var lyrics by mutableStateOf<List<btm.m.auraplayer.lyrics.LyricLine>>(emptyList()); private set
    var lyricShareInitialIndex by mutableIntStateOf(-1); private set
    fun prepareLyricShare(index: Int) { lyricShareInitialIndex = index }
    var lyricsLoading by mutableStateOf(false); private set
    private val lyricRepository = btm.m.auraplayer.lyrics.LyricsRepository(
        context = application,
        llmConfigProvider = { app.llmTranslation.current },
        llmApiKeyProvider = { app.llmTranslation.apiKeyFor() },
    )
    private var lyricJob: Job? = null
    private var lyricPublishRetry: Job? = null
    private var lyricKey: String? = null
    private var lyricSessionGenerationKey: String? = null
    private var lyricSessionGeneration = 0L
    var buffering by mutableStateOf(false); private set
    var collection by mutableStateOf<MusicCollection?>(null); private set
    private val collectionDestinations = mutableStateMapOf<Long, CollectionDestination>()
    private var collectionSerial = 0L
    var activeCollectionId by mutableLongStateOf(0L); private set
    val collectionDestinationIds get() = collectionDestinations.keys.toSet()
    fun collectionDestination(id: Long) = collectionDestinations[id]
    var directory by mutableStateOf<MusicDirectory?>(null); private set
    private data class PendingSearchRequest(
        val request: MusicSearchRequest = MusicSearchRequest(),
        val immediate: Boolean = false,
    )
    var searchQuery by mutableStateOf(""); private set
    var searchResults by mutableStateOf<List<Song>>(emptyList()); private set
    var searching by mutableStateOf(false); private set
    var searchLoadingMore by mutableStateOf(false); private set
    var searchHasMore by mutableStateOf(false); private set
    var searchError by mutableStateOf<String?>(null); private set
    var searchHistory by mutableStateOf(app.searchHistory.read()); private set
    var sourceSwitching by mutableStateOf(false); private set
    var dlnaDevices by mutableStateOf<List<btm.m.auraplayer.cast.dlna.DlnaDevice>>(emptyList()); private set
    var dlnaDiscovering by mutableStateOf(false); private set
    var dlnaCasting by mutableStateOf(false); private set
    var dlnaStatus by mutableStateOf(""); private set
    private var cloudSearchOffset = 0
    private var searchJob: Job? = null
    private var cloudJob: Job? = null
    private var scanJob: Job? = null
    // The search page opens on cloud results by default. This is only an in-memory session
    // default: once the user switches to local, later searches keep their choice. Local-only
    // mode (cloud disabled) must still open on the local library.
    var searchCloud by mutableStateOf(!app.settings.value.cloudDisabled); private set
    var searchCategory by mutableStateOf(SearchCategory.ALL); private set
    var searchHits by mutableStateOf<List<MusicSearchHit>>(emptyList()); private set
    private val queries = MutableStateFlow(PendingSearchRequest())
    private var searchRevision = 0
    var cloudLikedIds by mutableStateOf<Set<Long>>(emptySet()); private set
    var cloudLikesReady by mutableStateOf(false); private set
    private var likesJob: Job? = null
    var unifiedLikedContent by mutableStateOf<CloudPlaylistContent?>(null); private set
    private val liking = mutableSetOf<Long>()
    var followedArtistStates by mutableStateOf<Map<Long, Boolean>>(emptyMap()); private set
    private val followingArtists = mutableSetOf<Long>()
    var subscribedAlbums by mutableStateOf<List<CatalogAlbum>>(emptyList()); private set
    var subscribedAlbumStates by mutableStateOf<Map<String, Boolean>>(emptyMap()); private set
    private val subscribingAlbums = mutableSetOf<String>()
    var subscribedAlbumsLoading by mutableStateOf(false); private set
    var subscribedAlbumsFailed by mutableStateOf(false); private set
    var subscribedAlbumsHasMore by mutableStateOf(false); private set
    private var subscribedAlbumOffset = 0
    private var subscribedAlbumJob: Job? = null
    private val albumTracksCache = object : LinkedHashMap<Long, List<Song>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Song>>?) = size > 256
    }
    private val attemptedAlbumTrackIds = mutableSetOf<Long>()
    private var cloudGeneration = 0
    val cloudEnabled get() = !settings.value.cloudDisabled
    var qqAccount by mutableStateOf<CloudAccount?>(null); private set
    var savedQqAccounts by mutableStateOf<List<StoredCloudAccount>>(emptyList()); private set
    var qqPlaylists by mutableStateOf<List<CloudPlaylist>>(emptyList()); private set
    var qqRecommended by mutableStateOf<List<CloudPlaylist>>(emptyList()); private set
    var qqPublicBanners by mutableStateOf<List<CloudHomeItem>>(emptyList()); private set
    var qqNewSongs by mutableStateOf<List<Song>>(emptyList()); private set
    var qqHotPlaylists by mutableStateOf<List<CloudPlaylist>>(emptyList()); private set
    var qqNewAlbums by mutableStateOf<List<CatalogAlbum>>(emptyList()); private set
    var qqCharts by mutableStateOf<List<QqChart>>(emptyList()); private set
    var qqLoading by mutableStateOf(false); private set
    var qqBusy by mutableStateOf(false); private set
    var qqFailed by mutableStateOf(false); private set
    /** True when loading the user's own QQ playlists failed; an empty list is then not authoritative. */
    var qqPlaylistsFailed by mutableStateOf(false); private set
    var qqMessage by mutableStateOf(""); private set
    private var qqJob: Job? = null
    private var qqAccountJob: Job? = null
    private var qqGeneration = 0
    fun refreshQq() {
        if (!cloudEnabled || qqLoading) return
        val generation = qqGeneration
        val api = qqApiSnapshot()
        qqLoading = true; qqFailed = false; qqPlaylistsFailed = false
        qqJob = viewModelScope.launch {
            try {
                launch {
                    val banners = cloudSection { api.publicBanners() }
                    ensureActive()
                    if (banners != null && generation == qqGeneration) qqPublicBanners = banners
                }
                val hasUser = qqAccount != null || app.qq.userUin().isNotBlank() || app.qqCookie.isNotBlank()
                // null means "not fetched / failed", never "this account has no playlists".
                val mine = async { if (hasUser) runCatching { api.playlists().items }.getOrNull() else null }
                val rec = async { runCatching { api.recommendedPlaylists() }.getOrNull() }
                val hot = async { runCatching { api.hotPlaylists() }.getOrNull() }
                val newSongs = async { runCatching { api.newSongs() }.getOrNull() }
                val newAlbums = async { runCatching { api.newAlbums() }.getOrNull() }
                val charts = async { runCatching { api.charts() }.getOrNull() }
                val mineList = mine.await(); val recList = rec.await()
                val hotList = hot.await(); val newSongList = newSongs.await()
                val newAlbumList = newAlbums.await(); val chartList = charts.await()
                ensureActive()
                if (generation != qqGeneration) return@launch
                if (mineList == null && recList == null && hotList == null && newSongList == null &&
                    newAlbumList == null && chartList == null) {
                    qqFailed = true
                    qqMessage = tr("qq_request_failed", "QQ音乐请求失败，请检查网络或服务地址")
                } else {
                    // Keep the last good list when the account playlist fetch failed; only an
                    // explicit successful (or genuinely empty) response may replace it.
                    qqPlaylistsFailed = hasUser && mineList == null
                    qqPlaylists = refreshQqPlaylistList(qqPlaylists, mineList, hasUser)
                    recList?.let { qqRecommended = it }
                    hotList?.let { qqHotPlaylists = it }
                    newSongList?.let { qqNewSongs = it }
                    newAlbumList?.let { qqNewAlbums = it }
                    chartList?.let { qqCharts = it }
                    val qqUserId = qqAccount?.userId ?: 0L
                    val snapRec = qqRecommended
                    val snapHot = qqHotPlaylists
                    val snapSongs = qqNewSongs
                    val snapAlbums = qqNewAlbums
                    val snapCharts = qqCharts
                    val snapBanners = qqPublicBanners
                    viewModelScope.launch(Dispatchers.IO) {
                        cloudHomeSnapshotStore.saveQq(
                            btm.m.auraplayer.data.QqHomeSnapshot(
                                userId = qqUserId,
                                recommended = snapRec,
                                hotPlaylists = snapHot,
                                newSongs = snapSongs,
                                newAlbums = snapAlbums,
                                charts = snapCharts,
                                publicBanners = snapBanners,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (generation == qqGeneration) {
                    qqFailed = true
                    qqPlaylistsFailed = qqAccount != null || app.qq.userUin().isNotBlank() || app.qqCookie.isNotBlank()
                }
            }
            finally { if (generation == qqGeneration) qqLoading = false }
        }
    }
    fun completeQqOfficialLogin(sessionCookie: String, onSuccess: () -> Unit = {}) {
        if (!cloudEnabled || qqBusy) return
        qqAccountJob?.cancel(); qqJob?.cancel(); qqLoading = false
        val generation = ++qqGeneration
        qqBusy = true
        qqAccountJob = viewModelScope.launch {
            try {
                val user = QqMusicApi({ "" }, { "" }, { sessionCookie }).account()
                ensureActive()
                if (generation != qqGeneration) return@launch
                clearQqAccountContent()
                if (app.qqEndpoint.isNotBlank()) app.useQqOfficialService()
                app.saveQqAccount(user, sessionCookie)
                syncSavedQqAccounts()
                qqAccount = user
                qqMessage = tr("login_success", "登录成功")
                refreshQq()
                onSuccess()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation != qqGeneration) return@launch
                qqMessage = if (e is CloudApiException && e.status == 301) tr("session_expired", "登录已过期，请重新登录")
                else tr("qq_login_failed", "QQ音乐登录验证失败，请重试")
            } finally { if (generation == qqGeneration) qqBusy = false }
        }
    }
    fun logoutQq() {
        resetQqAccountWork()
        app.clearQqSession()
        syncSavedQqAccounts()
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        qqAccount = null; qqPlaylists = emptyList(); qqRecommended = emptyList()
        qqNewSongs = emptyList(); qqHotPlaylists = emptyList(); qqNewAlbums = emptyList(); qqCharts = emptyList()
        qqMessage = ""
    }
    fun useQqOfficialService() {
        val changed = app.qqEndpoint.isNotBlank()
        if (changed) resetQqAccountWork()
        app.useQqOfficialService()
        syncSavedQqAccounts()
        if (changed) {
            qqAccount = null; qqPlaylists = emptyList(); qqRecommended = emptyList()
            qqNewSongs = emptyList(); qqHotPlaylists = emptyList(); qqNewAlbums = emptyList(); qqCharts = emptyList()
        }
        qqMessage = tr("qq_official_mode", "已切换为QQ音乐官方连接")
        refreshQq()
    }
    fun configureQq(endpoint: String, uin: String, cookie: String): Boolean = runCatching {
        val normalized = endpoint.trim().takeIf { it.isNotEmpty() }?.let { NeteaseApi.normalizeEndpoint(it) }.orEmpty()
        resetQqAccountWork()
        app.saveQq(normalized, uin, cookie)
        syncSavedQqAccounts()
        qqAccount = null
        qqMessage = tr("api_saved", "服务地址已保存")
        if (cookie.isNotBlank() || uin.isNotBlank()) validateQqAccount()
        refreshQq()
    }.onFailure { qqMessage = tr("invalid_api", "请输入 HTTPS 地址；自建局域网服务可使用 HTTP") }.isSuccess

    private fun syncSavedQqAccounts() { savedQqAccounts = app.savedQqAccounts() }

    private fun qqApiSnapshot(): QqMusicApi {
        val endpoint = app.qqEndpoint; val uin = app.qqUin; val cookie = app.qqCookie
        return QqMusicApi({ endpoint }, { uin }, { cookie })
    }

    private fun validateQqAccount() {
        if (!cloudEnabled) return
        qqAccountJob?.cancel()
        val generation = qqGeneration
        val cookie = app.qqCookie
        val api = qqApiSnapshot()
        qqAccountJob = viewModelScope.launch {
            try {
                val user = api.account()
                ensureActive()
                if (generation != qqGeneration) return@launch
                if (cookie.isNotBlank()) app.saveQqAccount(user, cookie)
                syncSavedQqAccounts()
                qqAccount = user
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == qqGeneration && e is CloudApiException && e.status == 301) {
                    resetQqAccountWork()
                    app.clearQqSession()
                    syncSavedQqAccounts()
                    qqAccount = null
                    qqMessage = tr("session_expired", "登录已过期，请重新登录")
                }
            }
        }
    }

    fun switchQqCloudAccount(userId: Long) {
        if (!cloudEnabled || savedQqAccounts.none { it.userId == userId } ||
            qqAccount?.userId == userId && app.qqCookie.isNotBlank()) return
        resetQqAccountWork()
        qqAccount = app.switchQqAccount(userId)?.toAccount()
        syncSavedQqAccounts()
        qqMessage = ""
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        refreshQq()
        validateQqAccount()
    }

    fun deleteQqCloudAccount(userId: Long) {
        val wasActive = app.activeStoredQqAccount()?.userId == userId
        if (wasActive) resetQqAccountWork()
        val next = app.removeQqAccount(userId)
        syncSavedQqAccounts()
        if (wasActive) {
            qqAccount = next?.toAccount()
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            qqMessage = if (next == null) tr("logged_out", "已退出登录") else ""
            refreshQq()
            if (next != null) validateQqAccount()
        }
    }

    private fun resetQqAccountWork() {
        qqGeneration++
        qqAccountJob?.cancel(); qqJob?.cancel()
        qqBusy = false; qqLoading = false; qqFailed = false; qqPlaylistsFailed = false
        clearQqAccountContent()
    }

    private fun clearQqAccountContent() {
        qqPlaylists = emptyList(); qqRecommended = emptyList()
        qqPlaylistsFailed = false
        qqNewSongs = emptyList(); qqHotPlaylists = emptyList(); qqNewAlbums = emptyList(); qqCharts = emptyList()
        val ids = collectionDestinations.filterValues { it.cloud?.playlist?.provider == PROVIDER_QQ }.keys.toSet()
        ids.forEach { collectionDestinations.remove(it)?.cloud?.job?.cancel() }
        cloudContents.filterValues { it.playlist.provider == PROVIDER_QQ }.keys.toList().forEach { cloudContents.remove(it)?.job?.cancel() }
        if (cloudQueue?.playlist?.provider == PROVIDER_QQ) { cloudQueue?.job?.cancel(); cloudQueue = null }
        if (activeCollectionId in ids) {
            val previous = collectionDestinations.maxByOrNull { it.key }?.value
            collection = previous?.collection; cloudCollection = previous?.cloud; activeCollectionId = previous?.id ?: 0L
        }
        controller?.let { player ->
            if (player.currentMediaItem?.mediaId?.startsWith("cloud:qq:") == true) player.pause()
            for (index in player.mediaItemCount - 1 downTo 0) {
                if (player.getMediaItemAt(index).mediaId.startsWith("cloud:qq:")) player.removeMediaItem(index)
            }
        }
        if (searchCloud && settings.value.cloudSearchSource == "qq") submitSearch()
    }
    /** Pure local mode: stop every cloud job, drop cloud queue entries and forget in-memory cloud state. */
    private fun shutdownCloud() {
        leaveHeartbeat()
        cloudGeneration++
        cloudJob?.cancel(); qqGeneration++; qqAccountJob?.cancel(); qqJob?.cancel(); qqLoading = false; qqBusy = false
        queries.value.request.takeIf { it.cloud }?.let { searchCloud = false; submitSearch(immediate = true) }
        controller?.let { player ->
            val keep = (0 until player.mediaItemCount).filter { !songFor(player.getMediaItemAt(it)).cloud }
            if (keep.size != player.mediaItemCount) {
                if (current?.cloud == true) player.stop()
                for (index in (0 until player.mediaItemCount).reversed()) if (index !in keep) player.removeMediaItem(index)
            }
        }
        resetCloudPaging()
        cloudPlaylists = emptyList(); qqPlaylists = emptyList(); qqRecommended = emptyList()
        qqPlaylistsFailed = false
        qqNewSongs = emptyList(); qqHotPlaylists = emptyList(); qqNewAlbums = emptyList(); qqCharts = emptyList()
        cloudBusy = false
    }
    private var controller: MediaController? = null
    private var transportOverride: Boolean? = null
    private var transportOverrideAt = 0L
    private var autoRecoverKey: String? = null
    private val knownSongs = mutableMapOf<String, Song>()
    private val artistArtworkCache = mutableStateMapOf<Long, String>()
    private val songArtistCache = mutableMapOf<String, List<SongArtist>>()
    private val cloudCreditsSongSeeds = mutableMapOf<Long, Song>()
    private val songCreditsCache = mutableMapOf<Long, SongCreditsData>()
    private val prefetchedArtists = mutableSetOf<Long>()
    private var lastCurrentKey: String? = null
    private var lastRecordedCloudKey: String? = null
    private var queueSyncedOnce = false
    private val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val mappedCurrent = player.currentMediaItem?.let(::songFor)
            current = mappedCurrent
            if (current?.key != lastCurrentKey) {
                lastCurrentKey = current?.key
                // 切歌后先把上一首的歌词撤下来，再等新歌词到达时补发。
                syncSystemStatusLyric()
                lastRecordedCloudKey = null
                qualityJob?.cancel()
                qualitySongKey = null
                qualityLoading = false
                qualityError = false
                availableQualities = emptyList()
                qualityDetails = emptyList()
                streamInfo = current?.let(btm.m.auraplayer.playback.PlaybackStreams::forSong)
            }
            val newQueueIndex = player.currentMediaItemIndex
            val needsQueueRemap = btm.m.auraplayer.playback.shouldRemapPlaybackQueue(
                syncedOnce = queueSyncedOnce,
                timelineOrMetadataChanged = events.size() == 0 || events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                ),
                playerItemCount = player.mediaItemCount,
                currentQueueSize = queue.size,
                currentIndex = newQueueIndex,
                currentSong = mappedCurrent,
                cachedSongAtIndex = queue.getOrNull(newQueueIndex),
            )
            if (needsQueueRemap) {
                val mappedQueue = List(player.mediaItemCount) { songFor(player.getMediaItemAt(it)) }
                if (mappedQueue != queue) {
                    queue = mappedQueue
                }
                queueSyncedOnce = true
            }
            queueIndex = newQueueIndex
            playbackMode = when {
                originalHeartbeatQueue != null -> HEARTBEAT_PLAYBACK_MODE
                roamingModeActive -> ROAMING_PLAYBACK_MODE
                player.repeatMode == Player.REPEAT_MODE_ONE -> 2
                player.shuffleModeEnabled -> 1
                else -> 0
            }
            duration = player.duration.takeIf { it > 0 } ?: current?.duration ?: 0
            position = player.currentPosition.coerceAtLeast(0)
            audioFormat = player.currentTracks.groups.firstOrNull { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO && it.isSelected }
                ?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
            loadLyrics(current)
            if (current?.cloud == false) localAudioDetails = (localAudioBase ?: btm.m.auraplayer.playback.AudioDetails()).withFormat(audioFormat)
            playing = player.isPlaying
            if (playing && current?.key != null) {
                autoRecoverKey = null
            }
            current?.takeIf { playing && it.cloud && it.key != lastRecordedCloudKey }?.let { song ->
                lastRecordedCloudKey = song.key
                cloudLibrary.recordRecent(song)
            }
            val requested = (PlaybackService.activeInstance?.currentPlaybackRequest() ?: player.playWhenReady) &&
                player.playbackState != Player.STATE_ENDED
            val override = transportOverride
            if (override != null && (requested == override ||
                    android.os.SystemClock.elapsedRealtime() - transportOverrideAt > 4_000L)) {
                transportOverride = null
                playbackRequested = requested
            } else {
                playbackRequested = override ?: requested
            }
            buffering = player.playbackState == Player.STATE_BUFFERING
            playbackSpeed = player.playbackParameters.speed
            cloudQueue?.takeIf { originalHeartbeatQueue == null && !roamingModeActive && !it.failed && player.currentMediaItemIndex >= player.mediaItemCount - 5 }
                ?.let { loadCloudSongs(it) }
            if (roamingModeActive && player.currentMediaItemIndex >= player.mediaItemCount - 2) {
                loadMoreRoamingSongs(player)
            }
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            knownSongs[mediaItem?.mediaId]?.let { song ->
                history.record(song)
            }
        }
        override fun onPlayerError(e: PlaybackException) {
            val failedSong = current?.takeIf { it.cloud && it.title.isNotBlank() }
            if (failedSong != null && autoRecoverKey != failedSong.key && !sourceSwitching) {
                autoRecoverKey = failedSong.key
                autoRecoverCloudPlayback(failedSong)
                return
            }
            error = tr("playback_error", "播放失败，请检查文件、网络或歌曲播放权限")
        }
    }

    private fun autoRecoverCloudPlayback(song: Song) {
        viewModelScope.launch {
            val recovered = runCatching {
                withTimeout(15_000L) {
                    app.providers.resolveSource(song, "lossless", preferAlternate = true)
                        ?: app.providers.resolveSource(song, "standard", preferAlternate = true)
                }
            }.getOrNull()
            val player = controller
            if (recovered != null && player != null && current?.key == song.key) {
                val sameTrack = recovered.track.providerId == providerIdOf(song) &&
                    recovered.track.trackId == providerTrackIdOf(song)
                val replacement = app.providers.playbackSong(
                    if (sameTrack) song else app.providers.toSong(recovered.track),
                    recovered.stream,
                )
                knownSongs[replacement.key] = replacement
                val index = player.currentMediaItemIndex
                if (index >= 0) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    player.stop()
                    player.replaceMediaItem(index, mediaItem(replacement))
                    if (pos > 0L) player.seekTo(index, pos)
                    player.prepare()
                    transportOverride = true
                    transportOverrideAt = android.os.SystemClock.elapsedRealtime()
                    playbackRequested = true
                    player.play()
                    return@launch
                }
            }
            if (current?.key == song.key) {
                error = tr("playback_error", "播放失败，请检查文件、网络或歌曲播放权限")
            }
        }
    }
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!scanning && selectedFolders.isNotEmpty()) refreshLibrary(debounce = true)
        }
    }
    init {
        // 冷启动时没人调 refreshLibrary()，hasPermission 会一直是 false，
        // 首页每次都弹「授权读取音乐」。这里先按系统真实状态初始化一次。
        refreshPermissionState()
        app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        future.addListener({
            runCatching { future.get() }.onSuccess { controller = it; it.addListener(listener); listener.onEvents(it, Player.Events(androidx.media3.common.FlagSet.Builder().build())) }
                .onFailure { error = tr("player_connect_error", "无法连接播放服务") }
        }, ContextCompat.getMainExecutor(app))
        viewModelScope.launch {
            while (isActive) {
                var activePoll = playing
                controller?.let { player ->
                    val nextStream = current?.let(btm.m.auraplayer.playback.PlaybackStreams::forSong)
                    if (streamInfo != nextStream) streamInfo = nextStream
                    val nextPos = player.currentPosition.coerceAtLeast(0)
                    if (position != nextPos) position = nextPos
                    val nextDur = player.duration.takeIf { it > 0 } ?: current?.duration ?: 0
                    if (duration != nextDur) duration = nextDur
                    val deadline = playbackPreferences.sleepDeadline
                    val nextSleep = if (deadline > 0L) (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L) else 0L
                    if (sleepRemaining != nextSleep) sleepRemaining = nextSleep
                    if (nextSleep > 0L) activePoll = true
                }
                delay(if (activePoll) 100 else 350)
            }
        }
        val initialFolders = selectedFolders.mapTo(linkedSetOf()) { it.uri }
        viewModelScope.launch {
            try {
                val (snapshot, cachedByKey) = withContext(Dispatchers.IO) {
                    val snapshot = localCache.loadSnapshot()
                    val blocked = blockedSongsStore.blockedUris()
                    snapshot to snapshot.songs.asSequence().filterNot { it.uri in blocked }.associateBy { it.key }
                }
                if (scanGeneration != 0 || songs.isNotEmpty() || selectedFolders.mapTo(linkedSetOf()) { it.uri } != initialFolders) return@launch
                if (snapshot.folderUris == initialFolders && (cachedByKey.isNotEmpty() || snapshot.scannedAt > 0L)) {
                    songs = cachedByKey.values.toList()
                    updateSortedSongs()
                    cachedByKey.forEach { (key, song) -> knownSongs.putIfAbsent(key, song) }
                } else {
                    refreshLibrary(preserveCachedOnEmpty = true)
                }
            } finally {
                restoringLocalLibrary = false
                if (isActive) refreshDownloadedSongs()
            }
        }
        restoreAccount()
        if (cloudEnabled) {
            viewModelScope.launch {
                val (neteaseSnap, qqSnap) = withContext(Dispatchers.IO) {
                    cloudHomeSnapshotStore.loadNetease() to cloudHomeSnapshotStore.loadQq()
                }
                if (neteaseSnap != null &&
                    cloudHomeItems.isEmpty() &&
                    cloudRecommendedPlaylists.isEmpty() &&
                    cloudHomeLoadedAtMs == 0L
                ) {
                    val activeId = account?.userId ?: 0L
                    if (neteaseSnap.userId == 0L || activeId == 0L || neteaseSnap.userId == activeId) {
                        cloudHomeItems = neteaseSnap.homeItems
                        if (neteaseSnap.discoverAlbums.isNotEmpty()) cloudDiscoverAlbums = neteaseSnap.discoverAlbums
                        cloudRecommendedPlaylists = neteaseSnap.recommendedPlaylists
                        cloudFollowedAlbums = neteaseSnap.followedAlbums
                        cloudPublicBanners = neteaseSnap.publicBanners
                        if (neteaseSnap.recentSongs.isNotEmpty()) {
                            cloudRecentSongs = neteaseSnap.recentSongs
                            knownSongs.putAll(neteaseSnap.recentSongs.associateBy { it.key })
                        }
                        if (neteaseSnap.dailySongs.isNotEmpty()) {
                            cloudDailySongs = neteaseSnap.dailySongs
                            knownSongs.putAll(neteaseSnap.dailySongs.associateBy { it.key })
                        }
                    }
                }
                if (qqSnap != null &&
                    qqRecommended.isEmpty() &&
                    qqHotPlaylists.isEmpty() &&
                    qqNewSongs.isEmpty() &&
                    qqCharts.isEmpty()
                ) {
                    val activeQqId = qqAccount?.userId ?: 0L
                    if (qqSnap.userId == 0L || activeQqId == 0L || qqSnap.userId == activeQqId) {
                        qqRecommended = qqSnap.recommended
                        qqHotPlaylists = qqSnap.hotPlaylists
                        qqNewSongs = qqSnap.newSongs
                        qqNewAlbums = qqSnap.newAlbums
                        qqCharts = qqSnap.charts
                        qqPublicBanners = qqSnap.publicBanners
                        if (qqSnap.newSongs.isNotEmpty()) {
                            knownSongs.putAll(qqSnap.newSongs.associateBy { it.key })
                        }
                    }
                }
            }
        }
        downloadsPreferences.registerOnSharedPreferenceChangeListener(downloadsListener)
        viewModelScope.launch {
            app.llmTranslation.revision.drop(1).collect {
                lyricRepository.clear()
                btm.m.auraplayer.lyrics.LlmTranslator.clearMemoryCache()
                current?.let { activeSong ->
                    lyricKey = null
                    loadLyrics(activeSong)
                }
            }
        }
        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            queries.debounce { pending ->
                when {
                    pending.immediate || pending.request.query.isBlank() -> 0L
                    !pending.request.cloud -> 60L
                    else -> 260L
                }
            }.collectLatest { pending ->
                val request = pending.request
                searchJob?.cancel()
                searchLoadingMore = false
                searchError = null
                searching = request.query.isNotBlank()
                try {
                    if (request.query.isBlank()) {
                        searchHits = emptyList()
                        searchResults = emptyList()
                        searchHasMore = false
                    } else {
                        val page = if (request.cloud) cloudSearch(request.query, request.category, 0, request.source) else localSearch(request)
                        ensureActive()
                        if (request != queries.value.request) return@collectLatest
                        searchHits = page.items
                        searchHasMore = page.hasMore
                        cloudSearchOffset = page.nextOffset
                        searchResults = page.items.filter { it.kind == SearchCategory.SONG || it.kind == SearchCategory.LYRICS }.mapNotNull { it.song }
                        knownSongs.putAll(searchResults.associateBy { it.key })
                        if (request.cloud && lastCloudError != null && loginMessage == lastCloudError) loginMessage = ""
                        if (request.cloud) lastCloudError = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (request == queries.value.request) {
                        searchError = tr("cloud_search_failed", "云端搜索失败，请重试")
                    }
                } finally {
                    if (queries.value.request == request) searching = false
                }
            }
        }
    }
    fun dismissError() { error = null }

    fun discoverDlnaDevices() {
        if (dlnaDiscovering) return
        if (android.os.Build.VERSION.SDK_INT >= 36 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_LOCAL_NETWORK) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            dlnaStatus = tr("dlna_local_network_required", "请先授予局域网访问权限，再搜索 DLNA 设备")
            return
        }
        dlnaDiscovering = true
        dlnaStatus = ""
        viewModelScope.launch {
            val wifi = app.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val multicastLock = wifi.createMulticastLock("aura:dlna-discovery").apply {
                setReferenceCounted(false)
                acquire()
            }
            try {
                val devices = withContext(Dispatchers.IO) {
                    btm.m.auraplayer.cast.dlna.SsdpDiscovery().discover()
                }
                dlnaDevices = devices
                dlnaStatus = if (devices.isEmpty()) {
                    tr("dlna_no_devices", "未发现 DLNA 设备，请确认手机与播放设备在同一局域网")
                } else {
                    tr("dlna_found_devices", "发现 %d 个 DLNA 设备").format(devices.size)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ClioDlna", "DLNA discovery failed", e)
                dlnaDevices = emptyList()
                dlnaStatus = tr("dlna_discovery_failed", "DLNA 搜索失败，请检查 Wi-Fi 与局域网权限")
            } finally {
                runCatching { if (multicastLock.isHeld) multicastLock.release() }
                dlnaDiscovering = false
            }
        }
    }

    fun castCurrentToDlna(device: btm.m.auraplayer.cast.dlna.DlnaDevice) {
        val song = current ?: run {
            dlnaStatus = tr("dlna_no_current_song", "请先播放一首歌曲")
            return
        }
        if (dlnaCasting) return
        dlnaCasting = true
        dlnaStatus = tr("dlna_casting", "正在连接 %s…").format(device.friendlyName)
        viewModelScope.launch {
            try {
                app.dlna.cast(device, song).fold(
                    onSuccess = {
                        dlnaStatus = tr("dlna_cast_success", "已投送到 %s").format(device.friendlyName)
                    },
                    onFailure = { failure ->
                        dlnaStatus = tr("dlna_cast_failed", "投送失败：%s")
                            .format(failure.message.orEmpty().ifBlank { "设备未响应" })
                    },
                )
            } finally {
                dlnaCasting = false
            }
        }
    }

    fun stopDlnaCasting() {
        app.dlna.stop()
        btm.m.auraplayer.cast.DlnaCastService.stop(app)
        dlnaStatus = tr("dlna_stopped", "已停止 DLNA 投送")
    }

    fun localSong(uri: String): Song = songs.firstOrNull { it.uri == uri }
        ?: queue.firstOrNull { !it.cloud && it.uri == uri }
        ?: current?.takeIf { !it.cloud && it.uri == uri }
        ?: Song(0, "", "", "", uri = uri)

    fun localTagsSaved(song: Song, tags: btm.m.auraplayer.tags.AudioTagDocument) {
        val freshVersion = System.currentTimeMillis()
        val updatedArtwork = if (!song.cloud) {
            LocalAudioArtwork.bumpVersion(song.artwork, song.uri, freshVersion)
        } else {
            song.artwork
        }
        val updated = song.copy(title = tags[btm.m.auraplayer.tags.AudioTagField.TITLE],
            artist = tags[btm.m.auraplayer.tags.AudioTagField.ARTIST], album = tags[btm.m.auraplayer.tags.AudioTagField.ALBUM],
            composer = tags[btm.m.auraplayer.tags.AudioTagField.COMPOSER], albumArtist = tags[btm.m.auraplayer.tags.AudioTagField.ALBUM_ARTIST],
            year = tags[btm.m.auraplayer.tags.AudioTagField.YEAR].take(4).toIntOrNull() ?: 0,
            track = tags[btm.m.auraplayer.tags.AudioTagField.TRACK].toIntOrNull() ?: 0,
            artwork = updatedArtwork,
            modified = freshVersion / 1000L,
            artists = emptyList())
        knownSongs[song.key] = updated
        songs = songs.map { if (it.key == song.key) updated else it }
        queue = queue.map { if (it.key == song.key) updated else it }
        searchResults = searchResults.map { if (it.key == song.key) updated else it }
        songArtistCache.remove(song.key)
        lyricRepository.invalidate(song.key)
        if (current?.key == song.key) { current = updated; lyricKey = null; loadLyrics(updated) }
        controller?.let { player ->
            val playingNow = player.isPlaying
            val positionNow = player.currentPosition.coerceAtLeast(0)
            val currentWasEdited = player.currentMediaItem?.mediaId == song.key
            val currentIndex = player.currentMediaItemIndex
            // Tag sizes can change the byte offsets of the current audio stream. Reopen it
            // after writing, retaining its position and playback intent.
            if (currentWasEdited) player.stop()
            for (index in 0 until player.mediaItemCount) if (player.getMediaItemAt(index).mediaId == song.key) {
                player.replaceMediaItem(index, mediaItem(updated))
            }
            if (currentWasEdited) {
                player.prepare()
                player.seekTo(currentIndex, positionNow)
                if (playingNow) player.play()
            }
        }
        updateSortedSongs()
        refreshLibrary()
    }
    fun updateSettings(transform: (Appearance) -> Appearance) {
        val before = settings.value
        settings.update(transform)
        val after = settings.value
        if (before.heartbeatEnabled && !after.heartbeatEnabled) leaveHeartbeat()
        if (!before.cloudDisabled && after.cloudDisabled) shutdownCloud()
        else if (before.cloudDisabled && !after.cloudDisabled) { restoreAccount(); refreshQq() }
        if (before.cloudSearchSource != after.cloudSearchSource && searchCloud) {
            if (after.cloudSearchSource in setOf("all", PROVIDER_QQ, PROVIDER_KUWO, PROVIDER_KUGOU) &&
                searchCategory !in listOf(SearchCategory.ALL, SearchCategory.SONG)
            ) searchCategory = SearchCategory.ALL
            submitSearch(immediate = true)
        }
        if (before.whitelist != after.whitelist || before.blacklist != after.blacklist || before.filenameBlockRules != after.filenameBlockRules ||
            before.durationFilter != after.durationFilter || before.minimumSeconds != after.minimumSeconds) refreshLibrary(debounce = true)
    }
    /// 只同步权限状态，不触发扫描。从系统设置返回、冷启动时调用。
    fun refreshPermissionState() {
        hasPermission = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    fun refreshLibrary(
        debounce: Boolean = false,
        preserveCachedOnEmpty: Boolean = false,
        onComplete: ((Int) -> Unit)? = null,
    ) {
        refreshPermissionState()
        scanJob?.cancel()
        val generation = ++scanGeneration
        downloadsDuringScan.clear()
        importsDuringScan.clear()
        scanning = true
        scanJob = viewModelScope.launch {
            try {
                if (debounce) delay(150)
                val summary = scanSelectedFolders()
                if (generation != scanGeneration) return@launch
                for ((uri, count) in summary.marks) {
                    selectedFolders = selectedFolderStore.markScanned(uri, count)
                }
                val manual = withContext(Dispatchers.IO) { ManualImportStore(app).load() }
                if (generation != scanGeneration) return@launch
                val combinedManual = if (importsDuringScan.isEmpty()) {
                    manual
                } else {
                    mergeSongLists(manual, importsDuringScan.values.toList())
                }
                manualImportCount = combinedManual.size
                val scanned = mergeSongLists(summary.songs, combinedManual)
                val pending = downloadsDuringScan.values.filter { it.uri !in summary.blockedUris }
                val preserve = scanned.isEmpty() && summary.failed > 0 && (preserveCachedOnEmpty || summary.succeeded == 0)
                val base = if (preserve) songs else scanned
                val effective = mergeSongLists(base.filterNot { old -> pending.any { sameLibraryFile(old, it) } }, pending)
                    .filterNot { it.uri in summary.blockedUris }
                if (songs != effective) {
                    songs = effective
                    updateSortedSongs()
                }
                val commitVersion = ++librarySnapshotVersion
                val folders = selectedFolders.map { it.uri }
                withContext(Dispatchers.IO) {
                    localCache.saveIfLatest(commitVersion, effective, folders)
                }
                error = folderScanError(summary) ?: if (preserve && effective.isNotEmpty()) {
                    tr("scan_keep_cached", "本次未读取到歌曲，已保留上次扫描结果")
                } else null
                knownSongs.putAll(effective.associateBy { it.key })
                onComplete?.invoke(effective.size)
            } catch (e: CancellationException) { throw e }
            catch (_: SecurityException) {
                hasPermission = false
                val blockedUris = withContext(Dispatchers.IO) { blockedSongsStore.blockedUris() }
                val manual = withContext(Dispatchers.IO) { ManualImportStore(app).load() }.filterNot { it.uri in blockedUris }
                manualImportCount = manual.size
                songs = if (manual.isEmpty()) {
                    songs.ifEmpty { localCache.load() }.filterNot { it.uri in blockedUris }
                } else {
                    manual
                }
                librarySnapshotVersion++
                updateSortedSongs()
                knownSongs.putAll(songs.associateBy { it.key })
                onComplete?.invoke(songs.size)
            }
            catch (e: Exception) { android.util.Log.e("ClioMediaLibrary", "Folder scan failed", e); error = tr("scan_error", "读取音乐失败，请重新扫描") }
            finally {
                if (generation == scanGeneration) {
                    scanning = false
                    downloadsDuringScan.clear()
                    importsDuringScan.clear()
                }
            }
        }
    }

    private data class FolderScanSummary(
        val songs: List<Song>,
        val blockedUris: Set<String>,
        val succeeded: Int,
        val failed: Int,
        val marks: List<Pair<String, Int>>,
    )

    /**
     * The local library is built exclusively from folders the user explicitly granted through SAF.
     * Nothing outside those trees is queried or added automatically.
     */
    private suspend fun scanSelectedFolders(): FolderScanSummary {
        val settingsSnapshot = settings.value
        val previous = songs
        val folders = selectedFolderStore.list()
        val scanContext = withContext(Dispatchers.IO) {
            val blockedUris = blockedSongsStore.blockedUris()
            val pendingAudio = MusicDownloads.pendingAudioUris(app)
            MediaLibrary.ScanContext(
                settings = settingsSnapshot,
                previousByUri = previous.associateBy { it.uri },
                blockedUris = blockedUris,
                pendingDownloads = pendingAudio,
            )
        }
        val mediaLibrary = MediaLibrary(app)
        val collected = mutableListOf<Song>()
        val marks = mutableListOf<Pair<String, Int>>()
        var succeeded = 0
        var failed = 0
        for (folder in folders) {
            try {
                val result = mediaLibrary.scanTree(
                    android.net.Uri.parse(folder.uri),
                    scanContext,
                )
                collected += result.folderSongs
                marks += folder.uri to result.folderSongs.size
                succeeded++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                android.util.Log.e("ClioMediaLibrary", "Selected folder scan failed: ${folder.uri}", e)
            }
        }
        return FolderScanSummary(
            songs = collected.distinctBy { it.key },
            blockedUris = scanContext.blockedUris,
            succeeded = succeeded,
            failed = failed,
            marks = marks,
        )
    }

    private fun folderScanError(summary: FolderScanSummary): String? = when {
        summary.succeeded == 0 && summary.failed > 0 -> tr("folder_scan_failed", "文件夹扫描失败，请检查访问权限后重试")
        summary.failed > 0 -> tr("folder_scan_partial_failed", "部分文件夹扫描失败，其余文件夹已更新")
        else -> null
    }

    fun importManualSongs(drafts: List<ManualAudioDraft>, onComplete: (Int) -> Unit = {}) {
        if (drafts.isEmpty()) {
            onComplete(0)
            return
        }
        viewModelScope.launch {
            val (importResult, blockedUris) = withContext(Dispatchers.IO) {
                val store = ManualImportStore(app)
                store.addAllAndLoad(drafts) to blockedSongsStore.blockedUris()
            }
            val addedCount = importResult.addedCount
            val manualSongs = importResult.songs
            manualImportCount = manualSongs.size
            val visibleManual = manualSongs.filterNot { it.uri in blockedUris }
            if (scanning) {
                visibleManual.forEach { importsDuringScan[it.uri] = it }
            }
            val merged = mergeSongLists(songs, visibleManual).filterNot { it.uri in blockedUris }
            songs = merged
            val commitVersion = ++librarySnapshotVersion
            val folders = selectedFolders.map { it.uri }
            updateSortedSongs()
            withContext(Dispatchers.IO) {
                localCache.saveIfLatest(commitVersion, merged, folders)
            }
            knownSongs.putAll(merged.associateBy { it.key })
            onComplete(addedCount)
        }
    }

    fun saveSelectedFolder(uri: android.net.Uri, displayName: String = "") {
        selectedFolders = selectedFolderStore.add(uri, displayName)
    }

    fun removeSelectedFolder(id: String, releasePermission: Boolean = false) {
        if (releasePermission) {
            runCatching {
                app.contentResolver.releasePersistableUriPermission(
                    android.net.Uri.parse(id),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        selectedFolders = selectedFolderStore.remove(id)
        scanSavedFolders()
    }

    fun scanSavedFolders(onComplete: (Int) -> Unit = {}) {
        scanFolders(selectedFolders.map { android.net.Uri.parse(it.uri) }, onComplete)
    }

    fun scanFolder(treeUri: android.net.Uri, onComplete: (Int) -> Unit = {}) {
        scanFolders(listOf(treeUri), onComplete)
    }

    fun scanFolders(treeUris: List<android.net.Uri>, onComplete: (Int) -> Unit = {}) {
        refreshLibrary(onComplete = onComplete)
    }

    fun blockSong(song: Song) {
        blockSongs(listOf(song))
    }

    fun blockSongs(tracks: List<Song>) {
        val targets = tracks.filter { !it.cloud && it.uri.isNotBlank() }.distinctBy { it.uri }
        if (targets.isEmpty()) return
        val targetUris = targets.mapTo(hashSetOf()) { it.uri }
        val targetKeys = targets.mapTo(hashSetOf()) { it.key }
        songs = songs.filterNot { it.uri in targetUris }
        val commitVersion = ++librarySnapshotVersion
        val songsSnapshot = songs
        val foldersSnapshot = selectedFolders.map { it.uri }
        updateSortedSongs()
        searchResults = searchResults.filterNot { !it.cloud && it.uri in targetUris }
        searchHits = searchHits.filterNot { !it.cloud && it.song?.uri in targetUris }
        controller?.let { player ->
            if (player.currentMediaItem?.mediaId in targetKeys) player.pause()
            for (index in player.mediaItemCount - 1 downTo 0) {
                if (player.getMediaItemAt(index).mediaId in targetKeys) player.removeMediaItem(index)
            }
        }
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                var latest: List<BlockedSong>? = null
                for (song in targets) {
                    val fileName = blockedSongsStore.resolveFileName(song)
                    latest = blockedSongsStore.add(song, fileName)
                }
                localCache.saveIfLatest(commitVersion, songsSnapshot, foldersSnapshot)
                latest
            }
            if (updated != null) blockedSongs = updated
        }
    }

    fun unblockSong(uri: String) {
        if (uri.isBlank()) return
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                blockedSongsStore.remove(uri)
            }
            blockedSongs = updated
            refreshLibrary(debounce = false)
        }
    }

    fun resolveBlockedSongFileName(uri: String) {
        if (uri.isBlank()) return
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                val resolved = blockedSongsStore.resolveFileNameFromUri(uri)
                if (resolved.isNotBlank()) blockedSongsStore.updateFileName(uri, resolved) else null
            }
            if (updated != null) blockedSongs = updated
        }
    }

    private fun mergeSongLists(primary: List<Song>, secondary: List<Song>): List<Song> {
        val byUri = linkedMapOf<String, Song>()
        for (song in primary) byUri[song.uri] = song
        for (song in secondary) byUri.putIfAbsent(song.uri, song)
        val collator = java.text.Collator.getInstance()
        return byUri.values.sortedWith { first, second -> collator.compare(first.title, second.title) }
    }
    fun play(queue: List<Song>, start: Int = 0, shuffle: Boolean = false, sourceId: Long = 0L) {
        if (queue.isEmpty()) return
        val player = controller ?: run { error = tr("player_connecting", "播放服务正在连接，请稍后重试"); return }
        cancelHeartbeat()
        originalHeartbeatQueue = null
        roamingModeActive = false
        lastExitedRoamingAtMs = 0L
        roamingRefreshJob?.cancel()
        roamingLoadMoreJob?.cancel()
        if (playbackMode == HEARTBEAT_PLAYBACK_MODE || playbackMode == ROAMING_PLAYBACK_MODE) playbackMode = 0
        cloudQueue = null
        knownSongs.putAll(queue.associateBy { it.key })
        val items = queue.map { mediaItem(it, sourceId) }
        val startIndex = if (shuffle) items.indices.random() else start.coerceIn(0, items.lastIndex)
        if (shuffle) {
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.shuffleModeEnabled = true
            playbackMode = 1
        } else {
            playbackMode = when {
                player.repeatMode == Player.REPEAT_MODE_ONE -> 2
                player.shuffleModeEnabled -> 1
                else -> 0
            }
        }
        player.setMediaItems(items, startIndex, 0)
        player.prepare()
        player.play()
    }
    private fun mediaItem(song: Song): MediaItem = mediaItem(song, 0L, false, null)
    private fun mediaItem(
        song: Song,
        sourceId: Long = 0L,
        manualQuality: Boolean = false,
        qualityOverride: btm.m.auraplayer.playback.StreamQuality? = null,
    ): MediaItem {
        val targetQuality = qualityOverride ?: if (song.isQq) qqQuality else neteaseQuality
        val uri = if (song.cloud) {
            val base = android.net.Uri.parse(song.uri)
            base.buildUpon().clearQuery().apply {
                for (name in base.queryParameterNames) {
                    if (name != "quality" && name != "manual") {
                        base.getQueryParameters(name).forEach { value -> appendQueryParameter(name, value) }
                    }
                }
                appendQueryParameter("quality", targetQuality.level)
                if (manualQuality) appendQueryParameter("manual", "1")
                if (base.getQueryParameter("title") == null) {
                    appendQueryParameter("title", song.title)
                    appendQueryParameter("artist", song.artist)
                    appendQueryParameter("album", song.album)
                    appendQueryParameter("duration", song.duration.toString())
                }
            }.build().toString()
        } else song.uri
        return MediaItem.Builder().setMediaId(song.key).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album)
            .setExtras(android.os.Bundle().apply {
                putLong("albumId", song.albumId); putLong("artistId", song.artistId)
                putLong("sourceId", if (sourceId > 0L) sourceId else song.albumId)
                putString("artists", encodeSongArtists(song.artists))
            })
            .setDurationMs(song.duration).setArtworkUri(song.artwork.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse)).build()).build()
    }

    /** Retro home suggestions queue immediately after the current song. */
    fun playNext(tracks: List<Song>) {
        if (tracks.isEmpty()) return
        val player = controller ?: run { error = tr("player_connecting", "播放服务正在连接，请稍后重试"); return }
        knownSongs.putAll(tracks.associateBy { it.key })
        if (player.mediaItemCount == 0) { play(tracks); return }
        val next = (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
        player.addMediaItems(next, tracks.map(::mediaItem))
        if (!player.isPlaying) {
            player.seekToDefaultPosition(next)
            player.prepare()
            player.play()
        }
    }
    private fun songFor(item: MediaItem): Song = knownSongs.getOrPut(item.mediaId, item::toPlaybackSong)
    private fun loadLyrics(song: Song?) {
        if (lyricKey == song?.key) return
        // Pick the new song's offset at the same moment its lyric is cleared, never carrying the
        // previous track's value across the gap before the new lyric arrives.
        refreshLyricOffset()
        audioJob?.cancel(); localAudioBase = null; localAudioDetails = null
        if (song != null && !song.cloud) audioJob = viewModelScope.launch {
            val detail = withContext(Dispatchers.IO) { btm.m.auraplayer.playback.AudioDetails.inspect(app, song) }
            if (current?.key == song.key) { localAudioBase = detail; localAudioDetails = detail.withFormat(audioFormat) }
        }
        lyricKey = song?.key; lyricJob?.cancel(); lyrics = emptyList(); resolvedLyricsVariant = null; hasDualTranslationSources = false; lyricsLoading = song != null
        if (song == null) return
        lyricJob = viewModelScope.launch {
            try {
                lyricRepository.resolveLyrics(song).collect { resolved ->
                    resolvedLyricsVariant = resolved
                    hasDualTranslationSources = resolved.hasDualTranslationSources
                    lyrics = resolved.select(lyricTranslationSource)
                    if (lyrics.isNotEmpty()) lyricsLoading = false
                    // 歌词一变就推给系统媒体会话；不依赖界面组合，锁屏/后台同样有效。
                    syncSystemStatusLyric()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("ClioLyrics", "Lyrics lookup failed", e) }
            finally { if (lyricKey == song.key) lyricsLoading = false }
        }
    }
    fun lyricsOptions(translation: Boolean, pronunciation: Boolean) {
        showTranslation = translation; showPronunciation = pronunciation
        playbackPreferences.translation = translation; playbackPreferences.pronunciation = pronunciation
        syncSystemStatusLyric()
    }
    fun changeLyricTranslationSource(source: btm.m.auraplayer.playback.LyricTranslationSource) {
        lyricTranslationSource = source
        playbackPreferences.translationSource = source
        resolvedLyricsVariant?.let { lyrics = it.select(source) }
        syncSystemStatusLyric()
        btm.m.auraplayer.playback.PlaybackService.activeInstance?.refreshLyricon()
    }

    fun syncSystemStatusLyric(
        config: btm.m.auraplayer.playback.StatusBarLyricConfig = app.statusLyric.state.value,
    ) {
        if (BuildConfig.CLIO_CAR_EDITION) return
        val song = current ?: return
        val service = btm.m.auraplayer.playback.PlaybackService.activeInstance
        if (service == null) {
            // 冷启动时歌词常常先到、播放服务还没创建；这里放弃就会永久丢歌词，重试几秒。
            if (lyricPublishRetry?.isActive != true) {
                lyricPublishRetry = viewModelScope.launch {
                    repeat(20) {
                        delay(250)
                        if (btm.m.auraplayer.playback.PlaybackService.activeInstance != null) {
                            syncSystemStatusLyric()
                            return@launch
                        }
                    }
                    android.util.Log.w("ClioSystemLyric", "playback service unavailable; lyricInfo skipped")
                }
            }
            return
        }
        if (lyricSessionGenerationKey != song.key) {
            lyricSessionGenerationKey = song.key
            lyricSessionGeneration++
        }
        // 系统媒体面板（通知栏 / 媒体空间 / 锁屏）的歌词来自 MediaSession 的 lyricInfo，
        // 与「状态栏歌词（词幕 / Lyricon）」是两条独立通路。媒体面板只要求有歌词就发布，
        // 不能挂在词幕开关上，否则开关默认关闭时媒体面板只剩歌名。
        val lyricInfo = if (lyrics.isNotEmpty()) {
            btm.m.auraplayer.playback.ColorOsLyrics.buildLyricInfo(
                song = song,
                lines = lyrics,
                showTranslation = showTranslation,
                sessionGeneration = lyricSessionGeneration,
                offsetMs = lyricOffsetMs,
            )
        } else {
            null
        }
        service.publishSystemLyric(song.key, lyricInfo)
    }
    fun notifyLlmTranslationCacheChanged(songKey: String? = null) {
        btm.m.auraplayer.lyrics.LlmTranslator.clearMemoryCache()
        if (songKey == null) lyricRepository.clear() else lyricRepository.invalidate(songKey)
        current?.let { activeSong ->
            if (songKey == null || activeSong.key == songKey) {
                lyricKey = null
                loadLyrics(activeSong)
            }
        }
    }
    fun seekTo(value: Long) { controller?.seekTo(value.coerceIn(0L, duration.coerceAtLeast(0))); position = value.coerceIn(0L, duration.coerceAtLeast(0)) }
    fun queueTo(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) { it.seekToDefaultPosition(index); it.play() } } }
    fun removeQueue(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) it.removeMediaItem(index) } }
    fun moveQueue(from: Int, to: Int) { controller?.let {
        if (from in 0 until it.mediaItemCount && to in 0 until it.mediaItemCount && from != to) it.moveMediaItem(from, to)
    } }
    fun cyclePlaybackMode() {
        val player = controller ?: return
        when {
            originalHeartbeatQueue != null -> leaveHeartbeat()
            heartbeatLoading -> cancelHeartbeat().also { setListRepeat(player) }
            roamingModeActive -> {
                roamingModeActive = false
                lastExitedRoamingAtMs = android.os.SystemClock.elapsedRealtime()
                playbackMode = 0
                setListRepeat(player)
            }
            playbackMode == 0 -> { player.repeatMode = Player.REPEAT_MODE_ALL; player.shuffleModeEnabled = true }
            playbackMode == 1 -> { player.shuffleModeEnabled = false; player.repeatMode = Player.REPEAT_MODE_ONE }
            lastExitedRoamingAtMs > 0L && android.os.SystemClock.elapsedRealtime() - lastExitedRoamingAtMs <= 10_000L -> {
                lastExitedRoamingAtMs = 0L
                roamingModeActive = true
                playbackMode = ROAMING_PLAYBACK_MODE
                setListRepeat(player)
            }
            cloudEnabled && settings.value.heartbeatEnabled && account != null && current?.netease == true -> {
                lastExitedRoamingAtMs = 0L
                enterHeartbeat(player)
            }
            else -> {
                lastExitedRoamingAtMs = 0L
                setListRepeat(player)
            }
        }
    }

    private fun setListRepeat(player: Player) {
        player.shuffleModeEnabled = false
        player.repeatMode = Player.REPEAT_MODE_ALL
    }
    fun refreshQualities() {
        val song = current?.takeIf { it.cloud } ?: return
        qualityJob?.cancel()
        val sameSong = qualitySongKey == song.key
        qualityJob = viewModelScope.launch {
            qualityLoading = true; qualityError = false
            if (!sameSong) {
                availableQualities = emptyList()
                qualityDetails = emptyList()
            }
            qualitySongKey = song.key
            val streamFallback = streamInfo?.let { stream ->
                btm.m.auraplayer.playback.StreamQuality.entries.firstOrNull { it.level == stream.level }?.let {
                    listOf(btm.m.auraplayer.playback.CloudQuality(it, btm.m.auraplayer.playback.AudioDetails(
                        codec = stream.codec, sampleRate = stream.sampleRate, bits = stream.bits, bitrate = stream.bitrate)))
                }
            }.orEmpty()
            try {
                val fetched = when {
                    song.isQq -> app.qq.qualityDetails(song.qqMid())
                    song.isAdditionalProvider -> listOf(
                        btm.m.auraplayer.playback.CloudQuality(btm.m.auraplayer.playback.StreamQuality.STANDARD, btm.m.auraplayer.playback.AudioDetails(codec = "mp3", sampleRate = 44_100, bitrate = 128_000)),
                        btm.m.auraplayer.playback.CloudQuality(btm.m.auraplayer.playback.StreamQuality.HIGHER, btm.m.auraplayer.playback.AudioDetails(codec = "mp3", sampleRate = 44_100, bitrate = 192_000)),
                        btm.m.auraplayer.playback.CloudQuality(btm.m.auraplayer.playback.StreamQuality.HIGH, btm.m.auraplayer.playback.AudioDetails(codec = "mp3", sampleRate = 44_100, bitrate = 320_000)),
                        btm.m.auraplayer.playback.CloudQuality(btm.m.auraplayer.playback.StreamQuality.LOSSLESS, btm.m.auraplayer.playback.AudioDetails(codec = "flac", sampleRate = 44_100, bitrate = 900_000)),
                        btm.m.auraplayer.playback.CloudQuality(btm.m.auraplayer.playback.StreamQuality.HIRES, btm.m.auraplayer.playback.AudioDetails(codec = "flac", sampleRate = 96_000, bitrate = 2_000_000)),
                    )
                    else -> app.api.qualityDetails(song.id)
                }
                // The stream endpoint can already have resolved a usable level while
                // detail returns no catalogue (this is common for guest/DRM tracks).
                val levels = if (fetched.isNotEmpty()) fetched else streamFallback
                if (current?.key == song.key) { qualityDetails = levels; availableQualities = levels.map { it.quality } }
            }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (current?.key == song.key) {
                    qualityError = true
                    if (qualityDetails.isEmpty() && streamFallback.isNotEmpty()) {
                        qualityDetails = streamFallback
                        availableQualities = streamFallback.map { it.quality }
                    }
                }
            }
            finally { if (current?.key == song.key) qualityLoading = false }
        }
    }
    fun selectQuality(value: btm.m.auraplayer.playback.StreamQuality) {
        val player = controller
        val activeSong = current
        val activeIsQq = activeSong?.isQq == true
        val activeDefault = if (activeIsQq) qqQuality else neteaseQuality
        val currentUriQuality = player?.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("quality")
        val actualLevel = streamInfo?.level
        val metered = btm.m.auraplayer.data.NetworkTrafficPolicy.isMetered(app)
        val cappedByCellular = metered && cellularQuality != null && value.ordinal > cellularQuality!!.ordinal
        val needsReload = activeDefault != value ||
            (activeSong?.cloud == true && (currentUriQuality != value.level || (actualLevel != null && actualLevel != value.level))) ||
            cappedByCellular
        if (!needsReload) return
        if (activeIsQq) {
            qqQuality = value
            playbackPreferences.qqQuality = value
        } else {
            neteaseQuality = value
            playbackPreferences.neteaseQuality = value
        }
        if (player == null) return
        activeSong?.let { active ->
            if (active.isQq) btm.m.auraplayer.playback.PlaybackStreams.qqRecords.remove(active.qqMid())
            else if (active.isAdditionalProvider) btm.m.auraplayer.playback.PlaybackStreams.providerRecords.remove("${active.provider}:${providerTrackIdOf(active)}")
            else if (active.netease) btm.m.auraplayer.playback.PlaybackStreams.records.remove(active.id)
            streamInfo = null
        }
        val index = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0L)
        val resume = player.playWhenReady || playbackRequested
        if (index in 0 until player.mediaItemCount) {
            // 先停止当前加载/解码，避免在同 mediaId 上带进度切源导致播放器卡在缓冲态
            player.stop()
            for (i in 0 until player.mediaItemCount) {
                val itemSong = songFor(player.getMediaItemAt(i))
                if (itemSong.isQq == activeIsQq) {
                    player.replaceMediaItem(
                        i,
                        mediaItem(itemSong, manualQuality = true, qualityOverride = value),
                    )
                }
            }
            if (pos > 0L) player.seekTo(index, pos)
            player.prepare()
            transportOverride = resume
            transportOverrideAt = android.os.SystemClock.elapsedRealtime()
            playbackRequested = resume
            if (resume) player.play() else player.pause()
        }
    }
    fun changeNeteaseQuality(value: btm.m.auraplayer.playback.StreamQuality) {
        if (neteaseQuality == value) return
        neteaseQuality = value
        playbackPreferences.neteaseQuality = value
        applyDefaultQualityToQueue(targetIsQq = false, value = value)
    }
    fun changeQqQuality(value: btm.m.auraplayer.playback.StreamQuality) {
        if (qqQuality == value) return
        qqQuality = value
        playbackPreferences.qqQuality = value
        applyDefaultQualityToQueue(targetIsQq = true, value = value)
    }
    private fun applyDefaultQualityToQueue(targetIsQq: Boolean, value: btm.m.auraplayer.playback.StreamQuality) {
        val player = controller ?: return
        if (player.mediaItemCount == 0) return
        val index = player.currentMediaItemIndex
        val currentSong = player.currentMediaItem?.let(::songFor)
        val currentMatches = currentSong?.cloud == true && currentSong.isQq == targetIsQq
        if (currentMatches) {
            currentSong?.let { active ->
                if (active.isQq) btm.m.auraplayer.playback.PlaybackStreams.qqRecords.remove(active.qqMid())
                else if (active.netease) btm.m.auraplayer.playback.PlaybackStreams.records.remove(active.id)
                streamInfo = null
            }
            val pos = player.currentPosition.coerceAtLeast(0L)
            val resume = player.playWhenReady || playbackRequested
            player.stop()
            for (i in 0 until player.mediaItemCount) {
                val itemSong = songFor(player.getMediaItemAt(i))
                if (itemSong.cloud && itemSong.isQq == targetIsQq) {
                    player.replaceMediaItem(i, mediaItem(itemSong, qualityOverride = value))
                }
            }
            if (pos > 0L) player.seekTo(index, pos)
            player.prepare()
            transportOverride = resume
            transportOverrideAt = android.os.SystemClock.elapsedRealtime()
            playbackRequested = resume
            if (resume) player.play() else player.pause()
        } else {
            for (i in 0 until player.mediaItemCount) {
                val itemSong = songFor(player.getMediaItemAt(i))
                if (itemSong.cloud && itemSong.isQq == targetIsQq) {
                    player.replaceMediaItem(i, mediaItem(itemSong, qualityOverride = value))
                }
            }
        }
    }
    fun changeCellularQuality(value: btm.m.auraplayer.playback.StreamQuality?) {
        cellularQuality = value
        playbackPreferences.cellularQuality = value
    }
    fun changeWifiOnlyMotionCover(enabled: Boolean) {
        wifiOnlyMotionCover = enabled
        playbackPreferences.wifiOnlyMotionCover = enabled
    }
    fun changeAudioCacheMaxMb(mb: Int) {
        val clamped = mb.coerceIn(512, 8192)
        audioCacheMaxMb = clamped
        playbackPreferences.audioCacheMaxMb = clamped
        viewModelScope.launch(Dispatchers.IO) {
            btm.m.auraplayer.playback.PlaybackAudioCache.trimToLimit(app, clamped * 1024L * 1024L)
        }
    }
    fun togglePlayback() {
        controller?.let { player ->
            val play = !playbackRequested
            transportOverride = play
            transportOverrideAt = android.os.SystemClock.elapsedRealtime()
            playbackRequested = play
            if (play) player.play() else player.pause()
        }
    }
    fun next() { controller?.seekToNextMediaItem() }
    fun previous() { controller?.seekToPrevious() }
    internal data class AdjacentPlaybackTrack(val index: Int, val song: Song)

    internal fun adjacentPlaybackTrack(forward: Boolean): AdjacentPlaybackTrack? {
        val player = controller ?: return null
        val command = if (forward) Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM else Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        if (!player.isCommandAvailable(command)) return null
        val index = if (forward) player.nextMediaItemIndex else player.previousMediaItemIndex
        if (index !in 0 until player.mediaItemCount || index == player.currentMediaItemIndex) return null
        return AdjacentPlaybackTrack(index, songFor(player.getMediaItemAt(index)))
    }

    internal fun skipToAdjacentPlaybackTrack(forward: Boolean, expected: AdjacentPlaybackTrack): Boolean {
        val player = controller ?: return false
        val target = adjacentPlaybackTrack(forward) ?: return false
        if (target.index != expected.index || target.song.key != expected.song.key) return false
        if (forward) player.seekToNextMediaItem() else player.seekToPreviousMediaItem()
        return true
    }
    fun enqueueNext(song: Song) {
        val player = controller ?: run { error = tr("player_connecting", "播放服务正在连接，请稍后重试"); return }
        if (player.mediaItemCount == 0) { play(listOf(song)); return }
        knownSongs[song.key] = song
        player.addMediaItem((player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount), mediaItem(song))
    }
    fun enqueue(song: Song) {
        val player = controller ?: run { error = tr("player_connecting", "播放服务正在连接，请稍后重试"); return }
        knownSongs[song.key] = song
        player.addMediaItem(mediaItem(song))
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }
    fun enqueueAll(tracks: List<Song>): Boolean {
        if (tracks.isEmpty()) return false
        val player = controller ?: run { error = tr("player_connecting", "播放服务正在连接，请稍后重试"); return false }
        knownSongs.putAll(tracks.associateBy { it.key })
        player.addMediaItems(tracks.map(::mediaItem))
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        return true
    }
    fun refreshDownloadedSongs() {
        if (restoringLocalLibrary) return
        val completed = MusicDownloads.downloadedSongs(app)
        downloadedSongs = completed
        val added = completed.filter { it.uri !in seenDownloadUris }
        seenDownloadUris = completed.mapTo(hashSetOf()) { it.uri }
        if (added.isEmpty()) return
        val trees = selectedFolders.mapTo(hashSetOf()) { it.uri }
        val indexedUris = songs.mapTo(hashSetOf()) { it.uri }
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) {
                added.filterNot { it.uri in indexedUris }.mapNotNull { app.readDownloadedLibrarySong(it, trees) }
            }
            val selected = selectedFolders.mapTo(hashSetOf()) { it.uri }
            val blocked = blockedSongs.mapTo(hashSetOf()) { it.uri }
            val appearance = settings.value
            val filenameMatcher = appearance.filenameBlockRules.compile()
            val accepted = files.filter {
                it.uri in seenDownloadUris && it.treeUri() in selected && it.uri !in blocked && !filenameMatcher.blocks(it.fileName) &&
                    acceptsFolderSong(it.relativePath, it.duration, it.volume, appearance)
            }.filterNot { downloaded -> songs.any { sameLibraryFile(it, downloaded) && it.uri in blocked } }
            if (accepted.isEmpty()) return@launch
            if (scanning) accepted.forEach { downloadsDuringScan[it.uri] = it }
            val updated = mergeSongLists(songs.filterNot { old -> accepted.any { sameLibraryFile(old, it) } }, accepted)
            if (updated != songs) {
                songs = updated
                librarySnapshotVersion++
                knownSongs.putAll(accepted.associateBy { it.key })
                updateSortedSongs()
            }
        }
    }
    fun deleteLocalSong(song: Song, complete: (Boolean) -> Unit) {
        if (song.cloud || deletingDownload || song.uri.isBlank()) {
            complete(false)
            return
        }
        deletingDownload = true
        viewModelScope.launch {
            val deleted = try {
                withContext(Dispatchers.IO) { MusicDownloads.deleteLocalAudio(app, song.uri) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("AuraDownload", "Unable to delete downloaded audio", error)
                false
            } finally {
                deletingDownload = false
            }
            if (deleted) {
                manualImportCount = withContext(Dispatchers.IO) { ManualImportStore(app).removeByUri(song.uri) }
                refreshDownloadedSongs()
                songs = songs.filterNot { it.uri == song.uri }
                updateSortedSongs()
                searchResults = searchResults.filterNot { it.uri == song.uri }
                searchHits = searchHits.filterNot { it.song?.uri == song.uri }
                knownSongs.remove(song.key)
                controller?.let { player ->
                    if (player.currentMediaItem?.mediaId == song.key) player.pause()
                    for (index in player.mediaItemCount - 1 downTo 0) {
                        if (player.getMediaItemAt(index).mediaId == song.key) player.removeMediaItem(index)
                    }
                }
                refreshLibrary()
            }
            complete(deleted)
        }
    }

    fun changePlaybackSpeed(value: Float) {
        if (value !in listOf(.5f, .75f, 1f, 1.5f, 2f, 3f)) return
        controller?.setPlaybackSpeed(value)
        playbackPreferences.speed = value; playbackSpeed = value
    }
    fun setSleepTimer(minutes: Int) {
        playbackPreferences.sleepMinutes = minutes
        playbackPreferences.sleepDeadline = if (minutes > 0) android.os.SystemClock.elapsedRealtime() + minutes * 60_000L else 0L
        sleepRemaining = if (minutes > 0) minutes * 60_000L else 0L
    }
    private fun providerIdOf(song: Song): String = when {
        song.isQq -> PROVIDER_QQ
        song.isAdditionalProvider -> song.provider
        else -> PROVIDER_NETEASE
    }

    private fun providerTrackIdOf(song: Song): String = when {
        song.isQq -> song.qqMid()
        song.netease -> song.id.toString()
        else -> song.uri.substringAfter("aura://${song.provider}/", "")
            .substringBefore('?').trim('/').ifBlank { song.id.toString() }
    }

    fun download(song: Song, quality: btm.m.auraplayer.playback.StreamQuality, complete: (Boolean) -> Unit) {
        if (!song.cloud || downloadBusy) { complete(false); return }
        downloadBusy = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { btm.m.auraplayer.download.MusicDownloads.enqueue(app, song, quality) }
                complete(true)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                btm.m.auraplayer.provider.ProviderDiagnostics.log(
                    app,
                    "DOWNLOAD",
                    "准备下载失败 ${song.title} / ${song.artist}: ${e::class.java.simpleName} ${e.message.orEmpty()}",
                )
                android.util.Log.w("AuraDownload", "Unable to prepare download for ${song.provider}:${song.id}", e)
                complete(false)
            }
            finally { downloadBusy = false }
        }
    }
    fun downloadSongs(
        tracks: List<Song>,
        quality: btm.m.auraplayer.playback.StreamQuality,
        complete: (succeeded: Int, failed: Int) -> Unit,
    ) {
        val targets = tracks.filter { it.cloud }.distinctBy { it.key }
        if (targets.isEmpty() || downloadBusy) {
            complete(0, if (targets.isEmpty()) tracks.size else 0)
            return
        }
        downloadBusy = true
        viewModelScope.launch {
            var succeeded = 0
            var failed = 0
            try {
                for (song in targets) {
                    try {
                        withContext(Dispatchers.IO) { btm.m.auraplayer.download.MusicDownloads.enqueue(app, song, quality) }
                        succeeded++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                    }
                }
                complete(succeeded, failed)
            } finally {
                downloadBusy = false
            }
        }
    }
    fun openSongAlbum(song: Song) {
        val qqAlbumMid = if (song.isQq) qqAlbumMidFromArtwork(song.artwork) else null
        if (qqAlbumMid != null) {
            val albumId = song.albumId.takeIf { it > 0L } ?: (qqAlbumMid.hashCode().toLong() and 0x7fffffffL)
            openQqAlbum(CatalogAlbum(albumId, song.album, song.artwork, song.artistId, song.artist))
        } else openSongCatalog(song, false)
    }
    fun openSongArtist(song: Song) = openSongCatalog(song, true)
    fun openSongArtist(song: Song, artist: SongArtist) {
        if (song.cloud && artist.artwork.isNotBlank()) artistArtworkCache[artist.id] = artist.artwork
        openSongArtist(song.copy(artist = artist.name, artistId = artist.id, artists = listOf(artist)))
    }
    fun rememberSongForCredits(song: Song) {
        if (song.cloud && song.id > 0L) cloudCreditsSongSeeds[song.id] = song
    }
    fun findCloudSongForCredits(songId: Long): Song? {
        if (songId <= 0L) return null
        return cloudCreditsSongSeeds[songId]
            ?: current?.takeIf { it.cloud && it.id == songId }
            ?: knownSongs["cloud:$songId"]
            ?: queue.firstOrNull { it.cloud && it.id == songId }
            ?: collection?.songs?.firstOrNull { it.cloud && it.id == songId }
            ?: cloudCollection?.songs?.firstOrNull { it.cloud && it.id == songId }
            ?: cloudRecentSongs.firstOrNull { it.cloud && it.id == songId }
            ?: cloudRankPreviewSongs.firstOrNull { it.cloud && it.id == songId }
    }
    suspend fun loadSongCredits(songId: Long, forceRefresh: Boolean = false): SongCreditsData {
        if (!forceRefresh) songCreditsCache[songId]?.let { return it }
        if (findCloudSongForCredits(songId)?.isQq == true) throw java.io.IOException("UNSUPPORTED")
        val data = app.api.songCredits(songId, findCloudSongForCredits(songId))
        songCreditsCache[songId] = data
        return data
    }
    suspend fun resolveSongArtists(song: Song): List<SongArtist> = coroutineScope {
        val credits = if (song.netease) songArtistCache[song.key] ?: song.artists.takeIf {
            it.isNotEmpty() && it.all { credit -> credit.id > 0L }
        } ?: run {
            try { app.api.songArtists(song.id) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        }.ifEmpty { song.creditedArtists() }.also { if (it.all { artist -> artist.id > 0 }) songArtistCache[song.key] = it }
        else song.creditedArtists()
        credits.map { artist -> async {
            if (!song.cloud) {
                val local = songs.firstOrNull { it.artist.equals(artist.name, ignoreCase = true) }
                artist.copy(id = local?.artistId ?: artist.id, artwork = local?.artwork.orEmpty())
            } else if (song.netease) {
                val cached = artistArtworkCache[artist.id]
                val artwork = cached ?: artist.artwork.takeIf(String::isNotBlank) ?: if (artist.id > 0) try {
                    app.api.artistArtwork(artist.id)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { "" } else ""
                if (artwork.isNotBlank()) {
                    artistArtworkCache[artist.id] = artwork
                    if (prefetchedArtists.add(artist.id)) SingletonImageLoader.get(app).enqueue(
                        ImageRequest.Builder(app).data(artwork).size(512).build())
                }
                artist.copy(artwork = artwork)
            } else artist
        } }.awaitAll()
    }
    private var catalogLookup: Job? = null

    private fun openSongCatalog(song: Song, artist: Boolean) {
        catalogLookup?.cancel()
        val id = if (artist) song.artistId else song.albumId
        if (!song.cloud || (song.netease && id > 0L)) {
            showSongCatalog(song, artist)
            return
        }
        catalogLookup = viewModelScope.launch {
            val catalogSong = try {
                if (song.netease) app.api.songDetail(song.id) else {
                    val matcher = btm.m.auraplayer.provider.core.TrackMatcher
                    val expectedArtists = matcher.splitArtists(song.artist)
                    val expectedTitle = matcher.normalizeTitle(song.title)
                    app.api.search("${song.title} ${song.artist}").firstOrNull { candidate ->
                        matcher.normalizeTitle(candidate.title) == expectedTitle &&
                            matcher.splitArtists(candidate.artist).any { it in expectedArtists } &&
                            (artist || matcher.clean(candidate.album) == matcher.clean(song.album)) &&
                            (song.duration <= 0L || candidate.duration <= 0L ||
                                kotlin.math.abs(candidate.duration - song.duration) <= 15_000L)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val selectedArtist = catalogSong?.creditedArtists()?.firstOrNull { it.name.equals(song.artist, true) }
            val target = if (artist && selectedArtist != null) {
                catalogSong.copy(artistId = selectedArtist.id, artist = selectedArtist.name)
            } else catalogSong
            if (target != null && (if (artist) target.artistId else target.albumId) > 0L) {
                showSongCatalog(target, artist)
            } else {
                error = tr("song_catalog_unavailable", "未找到这首歌的专辑或艺术家资料")
            }
        }
    }

    private fun showSongCatalog(song: Song, artist: Boolean) {
        val id = if (artist) song.artistId else song.albumId
        val title = if (artist) song.artist else song.album
        val nextKey = "${if (song.cloud) "cloud:" else ""}${if (artist) "artist" else "album"}:$id"
        if (collection?.key == nextKey || song.cloud && id <= 0) return
        if (!song.cloud) {
            val tracks = songs.filter { if (artist) if (id > 0) it.artistId == id else it.creditedArtists().any { credit -> credit.name.equals(title, true) }
                else if (id > 0) it.albumId == id else it.album == title }
            pushCollection(MusicCollection(nextKey, title, song.artist, tracks, song.artwork), null)
        } else if (id > 0) {
            val source = if (artist) "artist" else "album"
            val artwork = if (artist) artistArtworkCache[id].orEmpty() else song.artwork
            val provider = song.provider.takeIf(String::isNotBlank)
                ?: if (song.isQq) PROVIDER_QQ else PROVIDER_NETEASE
            val content = CloudPlaylistContent(CloudPlaylist(id, title, 0, artwork, provider = provider), source)
            pushCollection(MusicCollection(nextKey, title, song.artist, emptyList(), artwork), content)
            loadCloudSongs(content)
        }
    }
    private fun pushCollection(value: MusicCollection, content: CloudPlaylistContent?) {
        val id = ++collectionSerial
        collectionDestinations[id] = CollectionDestination(id, value, content)
        collection = value; cloudCollection = content; activeCollectionId = id
    }
    fun openCollection(value: MusicCollection) { pushCollection(value, null) }
    fun closeCollection(id: Long) {
        val removed = collectionDestinations.remove(id)
        val cloud = removed?.cloud
        if (cloud != null && collectionDestinations.values.none { it.cloud === cloud }) {
            cloud.albumsJob?.cancel()
            cloud.albumTracksJob?.cancel()
            if (cloud !== cloudQueue && cloud.source != "playlist") cloud.job?.cancel()
        }
        val previous = collectionDestinations.maxByOrNull { it.key }?.value
        collection = previous?.collection; cloudCollection = previous?.cloud; activeCollectionId = previous?.id ?: 0L
    }
    fun openDirectory(value: MusicDirectory) { directory = value }
    fun closeDirectory() { directory = null }
    private fun contentKey(playlist: CloudPlaylist) = if (playlist.provider == PROVIDER_QQ) -playlist.id else playlist.id
    fun openCloudPlaylist(playlist: CloudPlaylist) {
        if (!cloudEnabled) return
        val contentKey = contentKey(playlist)
        cloudContents[contentKey]?.let { old ->
            if (!old.loading && (old.playlist.count != playlist.count ||
                    old.loadedAt > 0 && System.currentTimeMillis() - old.loadedAt > CloudMetadataCache.FRESH_MS)) {
                cloudContents.remove(contentKey)
            }
        }
        val content = cloudContents.getOrPut(contentKey) { CloudPlaylistContent(playlist) }
        // Keep only a few visited playlists in RAM. Their pages remain in the disk cache.
        while (cloudContents.size > 8) {
            val old = cloudContents.entries.firstOrNull { it.value !== content && it.value !== cloudQueue } ?: break
            old.value.job?.cancel(); cloudContents.remove(old.key)
        }
        pushCollection(MusicCollection(if (playlist.provider == PROVIDER_QQ) "cloud:qq:${playlist.id}" else "cloud:${playlist.id}", playlist.name, "", content.songs, playlist.artwork), content)
        if (content.songs.isEmpty() && !content.failed) loadCloudSongs(content)
    }

    fun openQqAlbum(album: CatalogAlbum) {
        if (!cloudEnabled || album.id <= 0L) return
        val key = "cloud:qqalbum:${album.id}"
        if (collection?.key == key) return
        val content = CloudPlaylistContent(
            CloudPlaylist(album.id, album.title, album.count, album.artwork, provider = PROVIDER_QQ),
            source = "qqalbum",
        )
        pushCollection(MusicCollection(key, album.title, album.artist, emptyList(), album.artwork), content)
        loadCloudSongs(content)
    }

    fun openQqChart(chart: QqChart) {
        if (!cloudEnabled || chart.id <= 0) return
        val key = "cloud:qqchart:${chart.id}"
        if (collection?.key == key) return
        val content = CloudPlaylistContent(
            CloudPlaylist(chart.id.toLong(), chart.title, 0, chart.artwork, provider = PROVIDER_QQ),
            source = "qqchart",
        )
        pushCollection(MusicCollection(key, chart.title, chart.subtitle, emptyList(), chart.artwork), content)
        loadCloudSongs(content)
    }

    fun openCloudHomeItem(item: CloudHomeItem) {
        if (item.actionId <= 0L) return
        when (item.actionType.ifBlank { item.kind }) {
            "qq_album" -> openQqAlbum(CatalogAlbum(
                id = item.actionId,
                title = item.title,
                artwork = item.actionKey.takeIf { it.isNotBlank() }
                    ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" }.orEmpty(),
                artistId = 0L,
                artist = "",
                provider = PROVIDER_QQ,
            ))
            "playlist" -> openCloudPlaylist(CloudPlaylist(item.actionId, item.title, 0, item.artwork))
            "album" -> openSongAlbum(Song(item.actionId, "", "", item.title, albumId = item.actionId, uri = "", artwork = item.artwork, cloud = true))
            "artist" -> openSongArtist(Song(item.actionId, "", item.title, "", artistId = item.actionId, uri = "", artwork = item.artwork, cloud = true))
            "song" -> viewModelScope.launch { runCatching { app.api.songDetail(item.actionId) }.getOrNull()?.let { play(listOf(it)) } }
        }
    }
    fun playCloudHomeItem(item: CloudHomeItem) {
        if (!cloudEnabled) return
        when (item.actionType.ifBlank { item.kind }) {
            "playlist" -> {
                val playlist = CloudPlaylist(item.actionId, item.title, 0, item.artwork)
                val key = contentKey(playlist)
                val cached = cloudContents[key]?.takeIf {
                    it.songs.isNotEmpty() && !(it.loadedAt > 0 && System.currentTimeMillis() - it.loadedAt > CloudMetadataCache.FRESH_MS)
                }
                if (cached != null) {
                    playCollection(cached.songs, 0, cached)
                    return
                }
                val content = CloudPlaylistContent(playlist)
                cloudContents[key] = content
                val generation = cloudGeneration
                cloudHomePlayJob?.cancel()
                cloudHomePlayJob = viewModelScope.launch {
                    try {
                        val page = app.api.playlistSongs(playlist.id)
                        ensureActive()
                        if (generation != cloudGeneration) return@launch
                        content.songs = page.items
                        content.offset = page.nextOffset
                        content.loadedAt = System.currentTimeMillis()
                        content.hasMore = page.hasMore
                        page.total?.let { content.total = it }
                        if (page.total == null) content.total = maxOf(content.total, content.songs.size)
                        knownSongs.putAll(page.items.associateBy { it.key })
                        if (page.items.isNotEmpty()) playCollection(page.items, 0, content)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (generation == cloudGeneration) cloudFailure(e) }
                }
            }
            "album" -> {
                val generation = cloudGeneration
                cloudHomePlayJob?.cancel()
                cloudHomePlayJob = viewModelScope.launch {
                    try {
                        val catalog = app.api.albumPage(item.actionId)
                        ensureActive()
                        if (generation == cloudGeneration && catalog.page.items.isNotEmpty()) play(catalog.page.items, 0)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (generation == cloudGeneration) cloudFailure(e) }
                }
            }
            "song" -> {
                val generation = cloudGeneration
                cloudHomePlayJob?.cancel()
                cloudHomePlayJob = viewModelScope.launch {
                    runCatching { app.api.songDetail(item.actionId) }.getOrNull()?.let {
                        if (generation == cloudGeneration) play(listOf(it))
                    }
                }
            }
        }
    }
    fun openCloudChart(chart: NeteaseChartItem, title: String) {
        if (!cloudEnabled) return
        val resolvedTitle = title.ifBlank { chart.spec.defaultTitle }
        when (chart.spec.source) {
            NeteaseChartSource.PLAYLIST -> {
                openCloudPlaylist(CloudPlaylist(chart.spec.id, resolvedTitle, 0, chart.artwork))
            }
            NeteaseChartSource.STYLE_TAG -> {
                val playlist = CloudPlaylist(chart.spec.id, resolvedTitle, 0, chart.artwork)
                val cacheKey = -(1_000_000_000_000L + chart.spec.id)
                cloudContents[cacheKey]?.let { old ->
                    if (!old.loading && old.loadedAt > 0 && System.currentTimeMillis() - old.loadedAt > CloudMetadataCache.FRESH_MS) {
                        cloudContents.remove(cacheKey)
                    }
                }
                val content = cloudContents.getOrPut(cacheKey) { CloudPlaylistContent(playlist, source = "style_chart") }
                while (cloudContents.size > 8) {
                    val old = cloudContents.entries.firstOrNull { it.value !== content && it.value !== cloudQueue } ?: break
                    old.value.job?.cancel(); cloudContents.remove(old.key)
                }
                pushCollection(
                    MusicCollection("cloud:style:${chart.spec.id}", resolvedTitle, "", content.songs, chart.artwork),
                    content,
                )
                if (content.songs.isEmpty() && !content.failed) loadCloudSongs(content)
            }
        }
    }

    fun playCloudChart(chart: NeteaseChartItem, title: String) {
        if (!cloudEnabled) return
        val resolvedTitle = title.ifBlank { chart.spec.defaultTitle }
        when (chart.spec.source) {
            NeteaseChartSource.PLAYLIST -> {
                playCloudHomeItem(
                    CloudHomeItem(
                        id = chart.spec.id,
                        title = resolvedTitle,
                        artwork = chart.artwork,
                        kind = "playlist",
                        actionType = "playlist",
                        actionId = chart.spec.id,
                    ),
                )
            }
            NeteaseChartSource.STYLE_TAG -> {
                val playlist = CloudPlaylist(chart.spec.id, resolvedTitle, 0, chart.artwork)
                val cacheKey = -(1_000_000_000_000L + chart.spec.id)
                val cached = cloudContents[cacheKey]?.takeIf {
                    it.songs.isNotEmpty() && !(it.loadedAt > 0 && System.currentTimeMillis() - it.loadedAt > CloudMetadataCache.FRESH_MS)
                }
                if (cached != null) {
                    playCollection(cached.songs, 0, cached)
                    return
                }
                val content = CloudPlaylistContent(playlist, source = "style_chart")
                cloudContents[cacheKey] = content
                val generation = cloudGeneration
                cloudHomePlayJob?.cancel()
                cloudHomePlayJob = viewModelScope.launch {
                    try {
                        val page = app.api.styleChartSongs(chart.spec.id)
                        ensureActive()
                        if (generation != cloudGeneration) return@launch
                        content.songs = page.items
                        content.offset = page.nextOffset
                        content.loadedAt = System.currentTimeMillis()
                        content.hasMore = page.hasMore
                        page.total?.let { content.total = it }
                        if (page.total == null) content.total = maxOf(content.total, content.songs.size)
                        knownSongs.putAll(page.items.associateBy { it.key })
                        if (page.items.isNotEmpty()) playCollection(page.items, 0, content)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (generation == cloudGeneration) cloudFailure(e) }
                }
            }
        }
    }

    fun loadMoreCloudSongs() { cloudCollection?.let { loadCloudSongs(it) } }
    fun loadMoreCloudSongsFor(content: CloudPlaylistContent) { loadCloudSongs(content) }
    fun refreshCloudSongs() {
        val old = cloudCollection ?: return
        if (old.loading) return
        val content = CloudPlaylistContent(old.playlist, old.source)
        if (old.source == "playlist") cloudContents[contentKey(old.playlist)] = content
        else if (old.source == "style_chart") cloudContents[-(1_000_000_000_000L + old.playlist.id)] = content
        cloudCollection = content
        collectionDestinations[activeCollectionId]?.cloud = content
        loadCloudSongs(content, refresh = true)
    }
    private fun loadCloudSongs(content: CloudPlaylistContent, refresh: Boolean = false) {
        if (!cloudEnabled || content.loading || !content.hasMore) return
        val generation = cloudGeneration
        val rankType = if (listeningRankWeek) 1 else 0
        content.loading = true; content.failed = false
        content.job = viewModelScope.launch {
            try {
                val catalog = when (content.source) {
                    "album" -> app.api.albumPage(content.playlist.id)
                    "artist" -> app.api.artistPage(content.playlist.id, content.offset)
                    else -> null
                }
                val page = catalog?.page ?: when (content.source) {
                    "rank" -> app.api.listeningRank(content.playlist.id, rankType).let { CloudPage(it, it.size, false, it.size) }
                    "radio" -> app.api.radioPrograms(content.playlist.id, content.offset)
                    "style_chart" -> app.api.styleChartSongs(content.playlist.id, content.offset, refresh = refresh)
                    "qqalbum" -> app.qq.albumTracks(qqAlbumMidFromArtwork(content.playlist.artwork) ?: content.playlist.id.toString())
                        .let { CloudPage(it, it.size, false, it.size) }
                    "qqchart" -> app.qq.chartSongs(content.playlist.id.toInt(), content.offset, refresh = refresh)
                    else -> if (content.playlist.provider == PROVIDER_QQ) app.qq.playlistSongs(content.playlist.id, refresh = refresh)
                        else app.api.playlistSongs(content.playlist.id, content.offset, refresh = refresh)
                }
                ensureActive()
                if (generation != cloudGeneration) return@launch
                if (content.source == "rank" && rankType == 0) cloudRankPreviewSongs = page.items
                if (catalog != null) collectionDestinations.values.filter { it.cloud === content }.forEach { destination ->
                    destination.collection = destination.collection.copy(
                        title = catalog.title.ifBlank { destination.collection.title }, artwork = catalog.artwork.ifBlank { destination.collection.artwork })
                    if (destination.id == activeCollectionId) collection = destination.collection
                }
                catalog?.info?.let { content.catalog = it }
                val existing = content.songs.mapTo(hashSetOf()) { it.key }
                val newSongs = page.items.distinctBy { it.key }.filterNot { it.key in existing }
                content.songs = content.songs + newSongs
                content.offset = page.nextOffset
                content.loadedAt = System.currentTimeMillis()
                content.hasMore = page.hasMore
                page.total?.let { content.total = it }
                if (page.total == null) content.total = maxOf(content.total, content.songs.size)
                knownSongs.putAll(newSongs.associateBy { it.key })
                if (content.source == "album" && page.items.isNotEmpty()) {
                    albumTracksCache[content.playlist.id] = page.items
                    val update = mapOf(content.playlist.id to page.items)
                    collectionDestinations.values.mapNotNull { it.cloud }
                        .filter { it.source == "artist" }
                        .distinct()
                        .forEach { applyAlbumTracksBatch(it, update) }
                } else if (content.source == "artist" && catalog?.info != null) {
                    hydrateArtistAlbumTracks(content)
                }
                if (originalHeartbeatQueue == null && cloudQueue === content && newSongs.isNotEmpty()) {
                    val srcId = content.playlist.id.takeIf { content.source in setOf("playlist", "album") } ?: 0L
                    controller?.addMediaItems(newSongs.map { mediaItem(it, srcId) })
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == cloudGeneration) {
                    content.failed = true
                    if (content !== unifiedLikedContent) cloudFailure(e)
                }
            }
            finally { content.loading = false }
            // An unavailable slice can be empty despite further IDs being available.
            if (!content.failed && content.hasMore && (content.songs.isEmpty() ||
                    cloudQueue === content && queueIndex >= queue.size - 5)) loadCloudSongs(content)
        }
    }
    fun playCollection(
        tracks: List<Song>,
        index: Int = 0,
        content: CloudPlaylistContent? = cloudCollection,
        shuffle: Boolean = false,
    ) {
        val sourceId = content?.playlist?.id?.takeIf { content.source in setOf("playlist", "album") } ?: 0L
        play(tracks, index, shuffle = shuffle, sourceId = sourceId)
        if (controller != null && tracks.isNotEmpty() && content != null) {
            cloudQueue = content
            val activeIndex = controller?.currentMediaItemIndex ?: index
            if (shuffle || activeIndex >= tracks.size - 5) loadCloudSongs(content)
        }
    }
    /** Cloud search uses its own provider preference, independent of the Cloud tab's display. */
    private suspend fun cloudSearch(query: String, category: SearchCategory, offset: Int, source: String): CloudPage<MusicSearchHit> {
        if (!cloudEnabled) return CloudPage(emptyList(), 0, false)
        if (source == "all") {
            if (category != SearchCategory.ALL && category != SearchCategory.SONG) {
                return app.api.searchCategory(query, category, offset)
            }
            if (offset > 0) return CloudPage(emptyList(), 0, false)
            val batches = app.providers.searchAll(query, limitPerProvider = 8)
            val hits = batches.flatMap { batch ->
                batch.tracks.map { track ->
                    val song = app.providers.toSong(track)
                    MusicSearchHit(
                        id = song.id,
                        kind = SearchCategory.SONG,
                        title = song.title,
                        subtitle = listOf(song.artist, batch.providerName).filter(String::isNotBlank).joinToString(" · "),
                        artwork = song.artwork,
                        song = song,
                    )
                }
            }.distinctBy { it.key }
            return CloudPage(hits, 0, false, hits.size)
        }
        if (source == PROVIDER_KUWO || source == PROVIDER_KUGOU) {
            if (offset > 0 || (category != SearchCategory.ALL && category != SearchCategory.SONG)) {
                return CloudPage(emptyList(), 0, false)
            }
            val providerName = app.providers.providerName(source)
            val hits = app.providers.search(source, query, limit = 30).map { track ->
                val song = app.providers.toSong(track)
                MusicSearchHit(
                    id = song.id,
                    kind = SearchCategory.SONG,
                    title = song.title,
                    subtitle = listOf(song.artist, providerName).filter(String::isNotBlank).joinToString(" · "),
                    artwork = song.artwork,
                    song = song,
                )
            }
            return CloudPage(hits, hits.size, false, hits.size)
        }
        if (source != "qq") return app.api.searchCategory(query, category, offset)
        if (category != SearchCategory.ALL && category != SearchCategory.SONG) return CloudPage(emptyList(), 0, false)
        return qqApiSnapshot().search(query, offset).let { page ->
            CloudPage(page.items.map { MusicSearchHit(it.id, SearchCategory.SONG, it.title, it.artist, it.artwork, it) }, page.nextOffset, page.hasMore, page.total)
        }
    }
    private suspend fun localSearch(request: MusicSearchRequest): CloudPage<MusicSearchHit> = withContext(Dispatchers.Default) {
        localMusicSearch(songs, request)
    }

    fun search(query: String) {
        if (query != searchQuery) {
            searchQuery = query
            submitSearch(immediate = query.isBlank())
        }
    }

    /** 键盘提交、点击历史或点击联想词时立即执行搜索，并记录至本地搜索历史。 */
    fun submitSearchNow(query: String = searchQuery) {
        val normalized = query.trim()
        if (query != searchQuery) {
            searchQuery = query
        }
        if (normalized.isNotEmpty()) {
            recordSearchHistory(normalized)
        }
        submitSearch(immediate = true)
    }

    fun retrySearch() {
        if (searchQuery.isNotBlank()) {
            submitSearch(immediate = true)
        }
    }

    fun recordSearchHistory(query: String) {
        searchHistory = app.searchHistory.record(query)
    }

    fun removeSearchHistory(query: String) {
        searchHistory = app.searchHistory.remove(query)
    }

    fun clearSearchHistory() {
        searchHistory = app.searchHistory.clear()
    }

    fun changeSearchScope(cloud: Boolean) {
        searchCloud = cloud
        if (cloud && settings.value.cloudSearchSource in setOf("all", PROVIDER_QQ, PROVIDER_KUWO, PROVIDER_KUGOU) &&
            searchCategory !in listOf(SearchCategory.ALL, SearchCategory.SONG)
        ) searchCategory = SearchCategory.ALL
        if (!cloud && searchCategory.apiType > 100) searchCategory = SearchCategory.ALL
        submitSearch(immediate = true)
    }

    fun changeSearchCategory(category: SearchCategory) {
        searchCategory = category
        submitSearch(immediate = true)
    }

    private fun submitSearch(immediate: Boolean = false) {
        searchJob?.cancel()
        searchHits = emptyList()
        searchResults = emptyList()
        searchHasMore = false
        searchLoadingMore = false
        searchError = null
        searching = searchQuery.isNotBlank()
        queries.value = PendingSearchRequest(
            request = MusicSearchRequest(searchQuery, searchCloud, searchCategory, settings.value.cloudSearchSource, ++searchRevision),
            immediate = immediate,
        )
    }

    fun loadMoreSearch() {
        if (searching || searchLoadingMore || !searchHasMore || !searchCloud) return
        val request = queries.value.request
        searchJob = viewModelScope.launch {
            searchLoadingMore = true
            try {
                val page = cloudSearch(request.query, request.category, cloudSearchOffset, request.source)
                if (request == queries.value.request) {
                    cloudSearchOffset = page.nextOffset
                    searchHasMore = page.hasMore
                    searchHits = (searchHits + page.items).distinctBy { it.key }
                    searchResults = searchHits.filter { it.kind == SearchCategory.SONG || it.kind == SearchCategory.LYRICS }.mapNotNull { it.song }
                    knownSongs.putAll(searchResults.associateBy { it.key })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (request == queries.value.request) {
                    searchError = tr("cloud_search_failed", "云端搜索失败，请重试")
                }
            } finally {
                if (queries.value.request == request) searchLoadingMore = false
            }
        }
    }
    fun openSearchHit(hit: MusicSearchHit) {
        when (hit.kind) {
            SearchCategory.SONG, SearchCategory.LYRICS -> hit.song?.let { song -> play(searchResults, searchResults.indexOf(song)) }
            SearchCategory.ALBUM -> openSongAlbum(hit.song ?: Song(0, "", hit.subtitle, hit.title, hit.id, hit.artistId, uri = "", artwork = hit.artwork, cloud = hit.cloud))
            SearchCategory.ARTIST -> openSongArtist(hit.song ?: Song(0, "", hit.title, "", artistId = hit.id, uri = "", artwork = hit.artwork, cloud = hit.cloud))
            SearchCategory.VOICE -> viewModelScope.launch { try { app.api.voiceSong(hit.id)?.let { play(listOf(it)) } }
                catch (e: CancellationException) { throw e } catch (e: Exception) { cloudFailure(e) } }
            SearchCategory.BLOG -> {
                val content = CloudPlaylistContent(CloudPlaylist(hit.id, hit.title, 0, hit.artwork), "radio")
                pushCollection(MusicCollection("cloud:radio:${hit.id}", hit.title, hit.subtitle, emptyList(), hit.artwork), content)
                loadCloudSongs(content)
            }
            else -> Unit
        }
    }
    fun smartSwitchSource(song: Song, onResult: (String) -> Unit = {}) {
        if (sourceSwitching) {
            onResult(tr("smart_switch_busy", "正在匹配中，请稍候…"))
            return
        }
        if (song.title.isBlank()) {
            onResult(tr("smart_switch_failed", "没有找到可播放的匹配版本"))
            return
        }
        sourceSwitching = true
        viewModelScope.launch {
            try {
                val level = when {
                    song.isQq -> qqQuality.level
                    song.isAdditionalProvider -> "standard"
                    else -> neteaseQuality.level
                }
                btm.m.auraplayer.provider.ProviderDiagnostics.log(
                    app,
                    "PROVIDER",
                    "智能换源开始 ${song.title} / ${song.artist} level=$level",
                )
                val resolution = withTimeout(45_000L) { app.providers.resolveSource(song, level, preferAlternate = true) }
                if (resolution == null) {
                    btm.m.auraplayer.provider.ProviderDiagnostics.log(app, "PROVIDER", "智能换源无结果 ${song.title}")
                    onResult(tr("smart_switch_failed", "没有找到可播放的匹配版本"))
                    return@launch
                }
                val sameTrack = song.cloud && resolution.track.providerId == providerIdOf(song) &&
                    resolution.track.trackId == providerTrackIdOf(song)
                val replacement = app.providers.playbackSong(
                    if (sameTrack) song else app.providers.toSong(resolution.track),
                    resolution.stream,
                )
                knownSongs[replacement.key] = replacement
                val player = controller
                val currentKey = current?.key
                if (player != null && currentKey == song.key) {
                    val index = player.currentMediaItemIndex
                    if (index >= 0) {
                        val position = player.currentPosition.coerceAtLeast(0L)
                        val wasPlaying = player.isPlaying
                        player.replaceMediaItem(index, mediaItem(replacement))
                        player.prepare()
                        player.seekTo(index, position)
                        if (wasPlaying) player.play() else player.pause()
                    } else {
                        play(listOf(replacement))
                    }
                } else {
                    play(listOf(replacement))
                }
                val sourceName = if (song.cloud) {
                    app.providers.providerName(song.provider.ifBlank { PROVIDER_NETEASE })
                } else {
                    tr("local", "本地")
                }
                val targetName = app.providers.providerName(resolution.track.providerId)
                val sourceProvider = song.provider.ifBlank { PROVIDER_NETEASE }
                if (song.cloud && resolution.track.providerId == sourceProvider) {
                    onResult(tr("smart_switch_same_platform", "暂无可用的跨平台版本，已使用 %s 的完整音源").format(targetName))
                } else {
                    onResult(tr("smart_switch_success", "已从 %s 切换到 %s").format(sourceName, targetName))
                }
            } catch (e: TimeoutCancellationException) {
                btm.m.auraplayer.provider.ProviderDiagnostics.log(app, "PROVIDER", "智能换源超时 ${song.title}")
                onResult(tr("smart_switch_timeout", "音源响应超时，请检查音源或网络"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                btm.m.auraplayer.provider.ProviderDiagnostics.log(
                    app,
                    "PROVIDER",
                    "智能换源异常 ${song.title}: ${e::class.java.simpleName} ${e.message.orEmpty()}",
                )
                android.util.Log.w("AuraProvider", "Smart source switch failed", e)
                onResult(tr("smart_switch_failed", "没有找到可播放的匹配版本"))
            } finally {
                sourceSwitching = false
            }
        }
    }
    fun isFavorite(song: Song): Boolean = when {
        song.cloud -> (song.netease && song.id in cloudLikedIds) || cloudLibrary.isFavorite(song.key)
        else -> song.key in history.favorites()
    }

    fun cloudLibraryFavorites(): List<Song> = (cloudLibrary.favoriteSongs() +
        unifiedLikedContent?.songs.orEmpty().filter { !cloudLikesReady || it.id in cloudLikedIds }).distinctBy { it.key }

    fun cloudLibraryFavoriteCount(): Int {
        val local = cloudLibrary.favoriteSongs()
        val liked = cloudPlaylists.firstOrNull {
            it.specialType == 5 && it.creatorId == account?.userId
        }
        val remoteTotal = liked?.count?.takeIf { it > 0 }
            ?: if (cloudLikesReady) cloudLikedIds.size else 0
        val localOtherProviders = local.count { !it.netease }
        return maxOf(local.size, remoteTotal + localOtherProviders)
    }

    fun loadUnifiedLikedSongs(playlist: CloudPlaylist, loadMore: Boolean = false) {
        if (!cloudEnabled || playlist.creatorId != account?.userId || playlist.specialType != 5) return
        val content = unifiedLikedContent?.takeIf { it.playlist.id == playlist.id }
            ?: CloudPlaylistContent(playlist).also { unifiedLikedContent = it }
        if (loadMore || content.loadedAt == 0L && !content.failed) loadCloudSongs(content)
    }
    fun toggleFavorite(song: Song) {
        if (!song.cloud) { history.toggle(song); return }
        val wasFavorite = isFavorite(song)
        val user = account
        if (!song.netease || user == null) {
            cloudLibrary.setFavorite(song, !wasFavorite)
            if (!song.netease) history.toggle(song)
            return
        }
        if (!liking.add(song.id)) return
        cloudLibrary.setFavorite(song, !wasFavorite)
        val generation = cloudGeneration
        viewModelScope.launch {
            try {
                likesJob?.join()
                if (generation != cloudGeneration || account?.userId != user.userId) return@launch
                if (!cloudLikesReady) { cloudLikedIds = app.api.likedSongIds(user.userId); cloudLikesReady = true }
                if (generation != cloudGeneration || account?.userId != user.userId) return@launch
                val like = !wasFavorite
                val remoteChanged = (song.id in cloudLikedIds) != like
                if (remoteChanged) app.api.likeSong(song.id, like)
                if (generation != cloudGeneration || account?.userId != user.userId) return@launch
                cloudLikedIds = if (like) cloudLikedIds + song.id else cloudLikedIds - song.id
                cloudLibrary.setFavorite(song, like)
                unifiedLikedContent?.let { content ->
                    content.songs = if (like) (listOf(song) + content.songs).distinctBy { it.key }
                    else content.songs.filterNot { it.id == song.id }
                }
                val liked = cloudPlaylists.firstOrNull { it.specialType == 5 && it.creatorId == user.userId }
                if (liked != null && remoteChanged) {
                    cloudPlaylists = cloudPlaylists.map { if (it.id == liked.id) it.copy(count = (it.count + if (like) 1 else -1).coerceAtLeast(0)) else it }
                    cloudContents.remove(liked.id)
                    collectionDestinations.values.mapNotNull { it.cloud }.filter { it.source == "playlist" && it.playlist.id == liked.id }.distinct().forEach { content ->
                        content.songs = if (like) (listOf(song) + content.songs).distinctBy { it.key } else content.songs.filterNot { it.id == song.id }
                        content.total = (content.total + if (like) 1 else -1).coerceAtLeast(0)
                    }
                    withContext(Dispatchers.IO) { app.api.invalidatePlaylist(liked.id) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == cloudGeneration) {
                    cloudLibrary.setFavorite(song, wasFavorite)
                    cloudFailure(e)
                }
            }
            finally { liking.remove(song.id) }
        }
    }
    fun isArtistFollowed(artistId: Long): Boolean? = followedArtistStates[artistId]
    suspend fun refreshArtistFollowed(artistId: Long): Boolean? {
        val user = account ?: return null
        if (!cloudEnabled || artistId <= 0L) return null
        val generation = cloudGeneration
        return try {
            val followed = app.api.artistFollowed(artistId)
            if (generation == cloudGeneration && account?.userId == user.userId) {
                followedArtistStates = followedArtistStates + (artistId to followed)
                followed
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    fun toggleArtistFollow(
        artistId: Long,
        targetFollow: Boolean,
        artistName: String = "",
        artistArtwork: String = "",
        provider: String = PROVIDER_NETEASE,
        onResult: (Boolean) -> Unit = {},
    ) {
        val user = account ?: run { onResult(false); return }
        if (!cloudEnabled || artistId <= 0L) { onResult(false); return }
        if (!followingArtists.add(artistId)) return
        val generation = cloudGeneration
        viewModelScope.launch {
            try {
                app.api.followArtist(artistId, targetFollow)
                if (generation != cloudGeneration || account?.userId != user.userId) {
                    onResult(false)
                    return@launch
                }
                followedArtistStates = followedArtistStates + (artistId to targetFollow)
                cloudFollowedArtists = if (targetFollow) {
                    if (cloudFollowedArtists.any { it.id == artistId }) cloudFollowedArtists
                    else cloudFollowedArtists + CloudArtist(artistId, artistName, artistArtwork, provider)
                } else {
                    cloudFollowedArtists.filterNot { it.id == artistId }
                }
                app.cloudLibrary.setArtist(
                    CloudLibraryArtist(
                        key = "cloud:artist:$artistId",
                        artistId = artistId,
                        name = artistName,
                        artwork = artistArtwork,
                        provider = provider,
                    ),
                    targetFollow,
                )
                onResult(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == cloudGeneration) cloudFailure(e)
                onResult(false)
            } finally {
                followingArtists.remove(artistId)
            }
        }
    }
    fun setArtistFavorite(key: String, artistId: Long, name: String, artwork: String, provider: String, favorite: Boolean) {
        if (!key.startsWith("cloud:artist:")) return
        app.cloudLibrary.setArtist(
            CloudLibraryArtist(key = key, artistId = artistId, name = name, artwork = artwork, provider = provider),
            favorite,
        )
    }
    fun refreshCloudFollowedArtists(force: Boolean = false) {
        val user = account ?: run { cloudFollowedArtists = emptyList(); return }
        if (!force && cloudFollowedArtists.isNotEmpty()) return
        cloudFollowedArtistsJob?.cancel()
        cloudFollowedArtistsJob = viewModelScope.launch {
            try {
                val artists = withContext(Dispatchers.IO) { app.api.followedArtists() }
                if (account?.userId == user.userId) cloudFollowedArtists = artists
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last successful list; the library page still works offline.
            }
        }
    }
    fun cloudLibraryAlbums(): List<CloudLibraryAlbum> {
        val netease = subscribedAlbums.map { album ->
            CloudLibraryAlbum(
                key = "cloud:album:${album.id}",
                albumId = album.id,
                title = album.title,
                artist = album.artist,
                artwork = album.artwork,
                provider = PROVIDER_NETEASE,
            )
        }
        return (cloudLibrary.albums().filter { it.key.startsWith("cloud:") || it.key.startsWith("qqalbum:") } + netease)
            .distinctBy { it.provider to it.albumId }
    }
    fun cloudLibraryArtists(): List<CloudLibraryArtist> {
        val followed = cloudFollowedArtists.map { artist ->
            CloudLibraryArtist(
                key = "cloud:artist:${artist.id}",
                artistId = artist.id,
                name = artist.name,
                artwork = artist.artwork,
                provider = artist.provider,
            )
        }
        return (cloudLibrary.artists().filter { it.key.startsWith("cloud:artist:") } + followed).distinctBy {
            it.provider to (it.artistId.takeIf { id -> id > 0L }?.toString() ?: it.name.trim().lowercase())
        }
    }
    fun openCloudLibraryAlbum(album: CloudLibraryAlbum) {
        val catalog = CatalogAlbum(album.albumId, album.title, album.artwork, 0L, album.artist)
        if (album.provider == PROVIDER_QQ) openQqAlbum(catalog) else openCatalogAlbum(catalog)
    }

    private fun CloudLibraryPlaylist.toCollection() = MusicCollection(
        key = "cloudplaylist:$id",
        title = name,
        subtitle = "",
        songs = songs,
        artwork = songs.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty(),
    )

    fun openCloudLibraryPlaylist(playlist: CloudLibraryPlaylist) = openCollection(playlist.toCollection())

    fun createCloudLibraryPlaylist(name: String, tracks: List<Song> = emptyList()): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val id = java.util.UUID.randomUUID().toString()
        cloudLibrary.savePlaylists(
            listOf(CloudLibraryPlaylist(
                id = id,
                name = trimmed,
                songs = tracks.filter { it.cloud }.distinctBy { it.key },
                createdAt = System.currentTimeMillis(),
            )) + cloudLibrary.playlists(),
        )
        return id
    }
    fun addSongToCloudLibraryPlaylist(playlistId: String, song: Song) {
        addSongsToCloudLibraryPlaylist(playlistId, listOf(song))
    }
    fun addSongsToCloudLibraryPlaylist(playlistId: String, tracks: List<Song>): Int {
        var added = 0
        updateCloudLibraryPlaylist(playlistId) { playlist ->
            val songs = (playlist.songs + tracks.filter { it.cloud }).distinctBy { it.key }
            added = songs.size - playlist.songs.size
            playlist.copy(songs = songs)
        }
        return added
    }
    fun removeSongsFromCloudLibraryPlaylist(playlistId: String, keys: Set<String>) {
        updateCloudLibraryPlaylist(playlistId) { playlist -> playlist.copy(songs = playlist.songs.filterNot { it.key in keys }) }
    }
    fun reorderCloudLibraryPlaylist(playlistId: String, orderedKeys: List<String>) {
        updateCloudLibraryPlaylist(playlistId) { playlist ->
            val songsByKey = playlist.songs.associateBy { it.key }
            val ordered = orderedKeys.distinct().mapNotNull(songsByKey::get)
            val orderedSet = orderedKeys.toHashSet()
            playlist.copy(songs = ordered + playlist.songs.filterNot { it.key in orderedSet })
        }
    }
    fun deleteCloudLibraryPlaylist(playlistId: String) {
        cloudLibrary.savePlaylists(cloudLibrary.playlists().filterNot { it.id == playlistId })
    }
    fun renameCloudLibraryPlaylist(playlistId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        updateCloudLibraryPlaylist(playlistId) { it.copy(name = trimmed) }
    }
    private fun updateCloudLibraryPlaylist(playlistId: String, transform: (CloudLibraryPlaylist) -> CloudLibraryPlaylist) {
        val playlists = cloudLibrary.playlists()
        val playlist = playlists.firstOrNull { it.id == playlistId } ?: return
        val updated = transform(playlist)
        if (playlist == updated) return
        cloudLibrary.savePlaylists(playlists.map { if (it.id == playlistId) updated else it })
        val updatedCollection = updated.toCollection()
        collectionDestinations.values.filter { it.collection.key == updatedCollection.key }.forEach { destination ->
            destination.collection = updatedCollection
            if (destination.id == activeCollectionId) collection = updatedCollection
        }
    }
    fun openCloudLibraryArtist(artist: CloudLibraryArtist) {
        if (artist.provider == PROVIDER_NETEASE && artist.artistId > 0L) {
            if (artist.artwork.isNotBlank()) artistArtworkCache[artist.artistId] = artist.artwork
            openSongArtist(
                Song(
                    id = 0,
                    title = "",
                    artist = artist.name,
                    album = "",
                    artistId = artist.artistId,
                    uri = "",
                    artwork = artist.artwork,
                    cloud = true,
                    provider = artist.provider,
                ),
            )
            return
        }
        catalogLookup?.cancel()
        val matcher = btm.m.auraplayer.provider.core.TrackMatcher
        val name = matcher.normalizeArtist(artist.name)
        fun matches(song: Song) = song.provider.ifBlank { PROVIDER_NETEASE } == artist.provider &&
            (song.artists.any { matcher.normalizeArtist(it.name) == name } || name in matcher.splitArtists(song.artist))
        val saved = (cloudLibraryFavorites() + cloudLibrary.recentSongs() + cloudLibrary.playlists().flatMap { it.songs })
            .filter(::matches).distinctBy { it.key }
        fun openTracks(tracks: List<Song>) {
            if (tracks.isEmpty()) {
                error = tr("artist_catalog_unavailable", "未找到该艺人的资料")
                return
            }
            openCollection(MusicCollection("cloud_saved_artist:${artist.key}", artist.name, "", tracks, artist.artwork))
        }
        if (saved.isNotEmpty()) {
            openTracks(saved)
        } else {
            catalogLookup = viewModelScope.launch {
                val found = cloudSection { app.providers.search(artist.provider, artist.name).map(app.providers::toSong) }.orEmpty()
                openTracks(found.filter(::matches).distinctBy { it.key })
            }
        }
    }
    fun addSongToCloudPlaylist(playlist: CloudPlaylist, song: Song, complete: (Boolean) -> Unit = {}) {
        addSongsToCloudPlaylist(playlist, listOf(song), complete)
    }

    fun addSongsToCloudPlaylist(playlist: CloudPlaylist, tracks: List<Song>, complete: (Boolean) -> Unit = {}) {
        val user = account ?: run { complete(false); return }
        val neteaseSongs = tracks.filter { it.netease && it.id > 0L }.distinctBy { it.key }
        val songIds = neteaseSongs.map { it.id }.distinct()
        if (songIds.isEmpty() || playlist.creatorId != user.userId || playlist.specialType == 5) {
            complete(false)
            return
        }
        val generation = cloudGeneration
        viewModelScope.launch {
            try {
                app.api.addSongsToPlaylist(playlist.id, songIds)
                if (generation != cloudGeneration) { complete(false); return@launch }
                cloudContents.remove(contentKey(playlist))
                collectionDestinations.values.mapNotNull { it.cloud }
                    .filter { it.source == "playlist" && it.playlist.id == playlist.id }
                    .distinct()
                    .forEach { content ->
                        val existingKeys = content.songs.mapTo(hashSetOf()) { it.key }
                        val appended = neteaseSongs.filterNot { it.key in existingKeys }
                        if (appended.isNotEmpty()) {
                            content.songs = appended + content.songs
                            content.total += appended.size
                        }
                    }
                cloudPlaylists = cloudPlaylists.map { entry ->
                    if (entry.id == playlist.id) entry.copy(count = entry.count + songIds.size) else entry
                }
                complete(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                complete(false)
            }
        }
    }

    fun removeSongsFromCloudPlaylist(playlist: CloudPlaylist, tracks: List<Song>, complete: (Boolean) -> Unit = {}) {
        val user = account ?: run { complete(false); return }
        val ownerId = playlist.creatorId.takeIf { it > 0L }
            ?: cloudPlaylists.firstOrNull { it.id == playlist.id }?.creatorId
            ?: 0L
        val songIds = tracks.filter { it.netease && it.id > 0L }.map { it.id }.distinct()
        if (songIds.isEmpty() || ownerId != user.userId || playlist.provider == PROVIDER_QQ) {
            complete(false)
            return
        }
        val idSet = songIds.toHashSet()
        val generation = cloudGeneration
        viewModelScope.launch {
            try {
                app.api.removeSongsFromPlaylist(playlist.id, songIds)
                if (generation != cloudGeneration) { complete(false); return@launch }
                cloudContents.remove(contentKey(playlist))
                collectionDestinations.values.mapNotNull { it.cloud }
                    .filter { it.source == "playlist" && it.playlist.id == playlist.id }
                    .distinct()
                    .forEach { content ->
                        val before = content.songs.size
                        content.songs = content.songs.filterNot { it.id in idSet }
                        val removedCount = (before - content.songs.size).coerceAtLeast(songIds.size)
                        content.total = (content.total - removedCount).coerceAtLeast(content.songs.size)
                    }
                cloudPlaylists = cloudPlaylists.map { entry ->
                    if (entry.id == playlist.id) entry.copy(count = (entry.count - songIds.size).coerceAtLeast(0)) else entry
                }
                if (playlist.specialType == 5) {
                    cloudLikedIds = cloudLikedIds - idSet
                }
                complete(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                complete(false)
            }
        }
    }

    fun isOwnedNeteasePlaylist(content: CloudPlaylistContent?): Boolean {
        val user = account ?: return false
        if (content == null || content.source != "playlist" || content.playlist.provider == PROVIDER_QQ) return false
        val ownerId = content.playlist.creatorId.takeIf { it > 0L }
            ?: cloudPlaylists.firstOrNull { it.id == content.playlist.id }?.creatorId
            ?: 0L
        return ownerId == user.userId && ownerId > 0L
    }

    fun reorderCloudPlaylist(content: CloudPlaylistContent, orderedSongs: List<Song>) {
        val user = account ?: return
        if (content.source != "playlist" || content.playlist.provider == PROVIDER_QQ) return
        val ownerId = content.playlist.creatorId.takeIf { it > 0L }
            ?: cloudPlaylists.firstOrNull { it.id == content.playlist.id }?.creatorId
            ?: 0L
        if (ownerId != user.userId) return
        val uniqueOrdered = orderedSongs.distinctBy { it.key }
        val previousSongs = content.songs
        content.songs = uniqueOrdered
        cloudContents[contentKey(content.playlist)]?.let { cached ->
            if (cached !== content) cached.songs = uniqueOrdered
        }
        val generation = cloudGeneration
        viewModelScope.launch {
            try {
                val orderedIds = uniqueOrdered.map { it.id }.filter { it > 0L }
                val allIds = if (!content.hasMore) {
                    orderedIds
                } else {
                    val fullIds = app.api.playlistTrackIds(content.playlist.id)
                    if (fullIds.isEmpty()) orderedIds
                    else {
                        val orderedSet = orderedIds.toHashSet()
                        orderedIds + fullIds.filterNot { it in orderedSet }
                    }
                }
                app.api.updatePlaylistSongOrder(content.playlist.id, allIds)
                if (generation != cloudGeneration) return@launch
                cloudContents.remove(contentKey(content.playlist))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == cloudGeneration) {
                    content.songs = previousSongs
                    cloudFailure(e)
                }
            }
        }
    }

    fun addSongsToLocalPlaylist(playlistId: String, tracks: List<Song>) {
        val keys = tracks.filter { !it.cloud }.map { it.key }.distinct()
        if (keys.isEmpty()) return
        history.savePlaylists(history.playlists().map { playlist ->
            if (playlist.id == playlistId) playlist.copy(songKeys = (playlist.songKeys + keys).distinct()) else playlist
        })
    }

    fun createLocalPlaylistWithSongs(name: String, tracks: List<Song>) {
        val trimmed = name.trim()
        val keys = tracks.filter { !it.cloud }.map { it.key }.distinct()
        if (trimmed.isEmpty()) return
        history.savePlaylists(history.playlists() + LocalPlaylist(java.util.UUID.randomUUID().toString(), trimmed, keys))
    }

    fun removeSongsFromLocalPlaylist(playlistId: String, songKeys: Set<String>) {
        if (songKeys.isEmpty()) return
        history.savePlaylists(history.playlists().map { playlist ->
            if (playlist.id == playlistId) playlist.copy(songKeys = playlist.songKeys.filterNot { it in songKeys }) else playlist
        })
    }

    fun reorderLocalPlaylist(playlistId: String, orderedSongKeys: List<String>) {
        val orderedSet = orderedSongKeys.toSet()
        history.savePlaylists(history.playlists().map { playlist ->
            if (playlist.id == playlistId) {
                val hiddenKeys = playlist.songKeys.filterNot { it in orderedSet }
                playlist.copy(songKeys = orderedSongKeys + hiddenKeys)
            } else playlist
        })
    }

    suspend fun refreshCloudDailyCollectionNow() {
        if (!cloudEnabled || account == null) return
        val generation = cloudGeneration
        val tracks = fetchCloudDailySongs(refresh = true)
        if (generation != cloudGeneration) return
        val artwork = tracks.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
        collectionDestinations.values.filter { it.collection.key == "cloud:daily" }.forEach { destination ->
            destination.collection = destination.collection.copy(
                songs = tracks,
                artwork = artwork.ifBlank { destination.collection.artwork },
            )
            if (destination.id == activeCollectionId) collection = destination.collection
        }
    }

    fun refreshCloudDailyCollection() {
        viewModelScope.launch { refreshCloudDailyCollectionNow() }
    }
    fun openListeningRank() {
        val user = account ?: return
        listeningRankWeek = false
        val content = CloudPlaylistContent(CloudPlaylist(user.userId, tr("listening_rank", "听歌排行"), 0, ""), "rank")
        pushCollection(MusicCollection("cloud:rank:${user.userId}", content.playlist.name, "", emptyList(), content.playlist.artwork), content)
        loadCloudSongs(content)
    }
    fun changeListeningRankPeriod(week: Boolean) {
        if (listeningRankWeek == week) return
        val old = cloudCollection?.takeIf { it.source == "rank" } ?: return
        listeningRankWeek = week
        old.job?.cancel()
        val content = CloudPlaylistContent(old.playlist, old.source)
        cloudCollection = content
        collectionDestinations[activeCollectionId]?.cloud = content
        loadCloudSongs(content)
    }
    private fun cancelHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        heartbeatLoading = false
    }
    private fun enterHeartbeat(player: MediaController) {
        val user = account ?: return
        val startingItem = player.currentMediaItem ?: return
        val generation = cloudGeneration
        heartbeatLoading = true
        heartbeatJob = viewModelScope.launch {
            try {
                var liked = cloudPlaylists.firstOrNull { it.specialType == 5 && it.creatorId == user.userId }
                if (liked == null) liked = app.api.playlists(user.userId).items.firstOrNull { it.specialType == 5 && it.creatorId == user.userId }
                val likedIds = if (liked != null) app.api.likedSongIds(user.userId) else emptySet()
                val seed = current?.id?.takeIf { it in likedIds } ?: likedIds.randomOrNull()
                if (liked == null || seed == null) {
                    error = tr("heartbeat_needs_likes", "先收藏几首喜欢的音乐，再试试心动模式")
                    setListRepeat(player)
                    return@launch
                }
                val tracks = app.api.heartbeatSongs(liked.id, seed)
                ensureActive()
                if (generation != cloudGeneration || originalHeartbeatQueue != null || !settings.value.heartbeatEnabled ||
                    player.currentMediaItem != startingItem || player.repeatMode != Player.REPEAT_MODE_ONE) return@launch
                if (tracks.isEmpty()) {
                    error = tr("heartbeat_empty", "暂时没有心动推荐")
                    setListRepeat(player)
                    return@launch
                }
                originalHeartbeatQueue = HeartbeatQueue(List(player.mediaItemCount, player::getMediaItemAt),
                    player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0), cloudQueue)
                cloudQueue = null
                playbackMode = HEARTBEAT_PLAYBACK_MODE
                setListRepeat(player)
                knownSongs.putAll(tracks.associateBy { it.key })
                player.setMediaItems(tracks.map(::mediaItem), 0, 0L)
                player.prepare()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == cloudGeneration) { setListRepeat(player); cloudFailure(e) }
            }
            finally {
                if (generation == cloudGeneration && isActive) { heartbeatJob = null; heartbeatLoading = false }
            }
        }
    }
    private fun leaveHeartbeat() {
        cancelHeartbeat()
        val original = originalHeartbeatQueue ?: return
        val player = controller ?: return
        originalHeartbeatQueue = null
        val content = original.content ?: cloudQueue
        cloudQueue = content
        playbackMode = 0
        setListRepeat(player)
        val savedIds = original.items.mapTo(hashSetOf()) { it.mediaId }
        val loadedWhileAway = content?.songs.orEmpty().filter { it.key !in savedIds }.map(::mediaItem)
        player.setMediaItems(original.items + loadedWhileAway, original.index, original.positionMs)
        player.prepare()
    }
    fun refreshRoamingPreview() {
        if (!cloudEnabled || account == null) return
        val generation = cloudGeneration
        viewModelScope.launch {
            val songs = cloudSection { app.api.personalFmSongs() }.orEmpty()
            if (generation != cloudGeneration || songs.isEmpty()) return@launch
            roamingBatch = songs
            roamingPreviewSong = songs.firstOrNull()
        }
    }
    fun startRoamingMode() {
        val player = controller ?: run { error = tr("player_connecting", "播放服务正在连接，请稍后重试"); return }
        if (!cloudEnabled || account == null) return
        val generation = cloudGeneration
        roamingRefreshJob?.cancel()
        roamingLoadMoreJob?.cancel()
        viewModelScope.launch {
            val tracks = roamingBatch.ifEmpty { cloudSection { app.api.personalFmSongs() }.orEmpty() }
            if (generation != cloudGeneration) return@launch
            if (tracks.isEmpty()) {
                error = tr("roaming_empty", "暂时没有漫游推荐")
                return@launch
            }
            cancelHeartbeat()
            originalHeartbeatQueue = null
            cloudQueue = null
            roamingModeActive = true
            lastExitedRoamingAtMs = 0L
            playbackMode = ROAMING_PLAYBACK_MODE
            setListRepeat(player)
            knownSongs.putAll(tracks.associateBy { it.key })
            player.setMediaItems(tracks.map(::mediaItem), 0, 0L)
            player.prepare()
            player.play()
            roamingBatch = emptyList()
            roamingRefreshJob = viewModelScope.launch {
                delay(30_000L)
                if (generation == cloudGeneration) {
                    refreshRoamingPreview()
                }
            }
        }
    }
    private fun loadMoreRoamingSongs(player: Player) {
        if (roamingLoadMoreJob?.isActive == true || !cloudEnabled || account == null) return
        val generation = cloudGeneration
        roamingLoadMoreJob = viewModelScope.launch {
            try {
                val tracks = cloudSection { app.api.personalFmSongs() }.orEmpty()
                if (generation != cloudGeneration || !roamingModeActive || tracks.isEmpty()) return@launch
                val existingIds = (0 until player.mediaItemCount).mapTo(hashSetOf()) { player.getMediaItemAt(it).mediaId }
                val fresh = tracks.filter { it.key !in existingIds }
                if (fresh.isNotEmpty()) {
                    knownSongs.putAll(fresh.associateBy { it.key })
                    player.addMediaItems(fresh.map(::mediaItem))
                }
            } finally {
                if (generation == cloudGeneration) roamingLoadMoreJob = null
            }
        }
    }
    fun openCatalogAlbum(album: CatalogAlbum) = openSongAlbum(Song(0, "", album.artist, album.title, album.id, album.artistId, uri = "", artwork = album.artwork, cloud = true))
    fun loadMoreSubscribedAlbums(reset: Boolean = false) {
        if (subscribedAlbumsLoading || !reset && !subscribedAlbumsHasMore) return
        val user = account ?: return
        val generation = cloudGeneration
        subscribedAlbumsLoading = true; subscribedAlbumsFailed = false
        subscribedAlbumJob = viewModelScope.launch {
            try {
                val page = app.api.subscribedAlbums(if (reset) 0 else subscribedAlbumOffset)
                if (generation == cloudGeneration && user.userId == account?.userId) {
                    subscribedAlbums = ((if (reset) emptyList() else subscribedAlbums) + page.items).distinctBy { it.id }
                    subscribedAlbumOffset = page.nextOffset; subscribedAlbumsHasMore = page.hasMore
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (generation == cloudGeneration) { subscribedAlbumsFailed = true; cloudFailure(e) } }
            finally { if (generation == cloudGeneration) subscribedAlbumsLoading = false }
        }
    }
    fun isAlbumFavorite(collectionKey: String, albumId: Long, isQq: Boolean): Boolean {
        val rev = app.history.revision
        subscribedAlbumStates[collectionKey]?.let { return it }
        if (!isQq && albumId > 0L && subscribedAlbums.any { it.id == albumId }) return true
        return (rev >= 0 && collectionKey in app.history.favoriteAlbums()) || cloudLibrary.albums().any { it.key == collectionKey }
    }
    suspend fun refreshAlbumFavorite(collectionKey: String, albumId: Long, isQq: Boolean): Boolean? {
        if (isQq || albumId <= 0L || !cloudEnabled) return null
        val user = account ?: return null
        val generation = cloudGeneration
        return try {
            val subscribed = app.api.albumSubscribed(albumId)
            if (generation == cloudGeneration && account?.userId == user.userId) {
                subscribedAlbumStates = subscribedAlbumStates + (collectionKey to subscribed)
                app.history.setFavoriteAlbum(collectionKey, subscribed)
                subscribed
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    fun toggleAlbumFavorite(
        collection: MusicCollection,
        albumId: Long,
        isQq: Boolean,
        tracks: List<Song> = emptyList(),
        onResult: (Boolean) -> Unit = {},
    ) {
        val key = collection.key
        val target = !isAlbumFavorite(key, albumId, isQq)
        if (!key.startsWith("cloud:") && !isQq) {
            app.history.setFavoriteAlbum(key, target)
            onResult(true)
            return
        }
        val albumEntry = CloudLibraryAlbum(
            key = key,
            albumId = albumId,
            title = collection.title,
            artist = tracks.firstOrNull()?.artist?.takeIf(String::isNotBlank) ?: collection.subtitle,
            artwork = collection.artwork.ifBlank { tracks.firstOrNull()?.artwork.orEmpty() },
            provider = if (isQq) PROVIDER_QQ else PROVIDER_NETEASE,
        )
        if (!isQq && albumId > 0L && account != null && cloudEnabled) {
            if (!subscribingAlbums.add(key)) return
            val generation = cloudGeneration
            val user = account
            viewModelScope.launch {
                try {
                    app.api.subscribeAlbum(albumId, target)
                    if (generation == cloudGeneration && account?.userId == user?.userId) {
                        subscribedAlbumStates = subscribedAlbumStates + (key to target)
                        app.history.setFavoriteAlbum(key, target)
                        app.cloudLibrary.setAlbum(albumEntry, target)
                        subscribedAlbums = if (target) {
                            (listOf(CatalogAlbum(albumId, collection.title, collection.artwork, artistId = tracks.firstOrNull()?.artistId ?: 0L, artist = tracks.firstOrNull()?.artist.orEmpty())) + subscribedAlbums).distinctBy { it.id }
                        } else {
                            subscribedAlbums.filterNot { it.id == albumId }
                        }
                        onResult(true)
                    } else onResult(false)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (generation == cloudGeneration) cloudFailure(e); onResult(false) }
                finally { subscribingAlbums.remove(key) }
            }
            return
        }
        if (isQq && qqAccount != null && cloudEnabled) {
            val midOrId = qqAlbumMidFromArtwork(albumEntry.artwork)
                ?: albumId.takeIf { it > 0L }?.toString()
            if (midOrId != null) {
                if (!subscribingAlbums.add(key)) return
                viewModelScope.launch {
                    try {
                        app.qq.subscribeAlbum(midOrId, target)
                        subscribedAlbumStates = subscribedAlbumStates + (key to target)
                        app.history.setFavoriteAlbum(key, target)
                        app.cloudLibrary.setAlbum(albumEntry, target)
                        onResult(true)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { cloudFailure(e); onResult(false) }
                    finally { subscribingAlbums.remove(key) }
                }
                return
            }
        }
        app.history.setFavoriteAlbum(key, target)
        app.cloudLibrary.setAlbum(albumEntry, target)
        subscribedAlbumStates = subscribedAlbumStates + (key to target)
        onResult(true)
    }
    fun loadMoreArtistAlbums(content: CloudPlaylistContent) {
        if (content.albumsLoading || !content.albumsHasMore) return
        content.albumsLoading = true; content.albumsFailed = false
        content.albumsJob = viewModelScope.launch {
            try {
                val page = app.api.artistAlbums(content.playlist.id, content.albumsOffset)
                content.albums = applyCachedTracksToAlbums((content.albums + page.items).distinctBy { it.id })
                content.albumsOffset = page.nextOffset; content.albumsHasMore = page.hasMore
                hydrateArtistAlbumTracks(content)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { content.albumsFailed = true; cloudFailure(e) }
            finally { content.albumsLoading = false }
        }
    }

    private fun applyCachedTracksToAlbums(albums: List<CatalogAlbum>): List<CatalogAlbum> = albums.map { album ->
        if (album.tracks.isEmpty()) {
            albumTracksCache[album.id]?.let { tracks ->
                album.copy(tracks = tracks, count = album.count.takeIf { it > 0 } ?: tracks.size)
            } ?: album
        } else {
            album
        }
    }

    private fun applyAlbumTracksBatch(content: CloudPlaylistContent, batch: Map<Long, List<Song>>) {
        if (batch.isEmpty()) return
        fun enrich(albums: List<CatalogAlbum>): List<CatalogAlbum>? {
            var changed = false
            val updated = albums.map { album ->
                val tracks = batch[album.id]
                if (tracks != null && tracks.isNotEmpty() && album.tracks != tracks) {
                    changed = true
                    album.copy(tracks = tracks, count = album.count.takeIf { it > 0 } ?: tracks.size)
                } else {
                    album
                }
            }
            return if (changed) updated else null
        }
        content.catalog?.let { info -> enrich(info.albums)?.let { content.catalog = info.copy(albums = it) } }
        if (content.albums.isNotEmpty()) enrich(content.albums)?.let { content.albums = it }
    }

    private fun hydrateArtistAlbumTracks(content: CloudPlaylistContent) {
        if (!cloudEnabled || content.source != "artist") return
        content.catalog?.let { info ->
            val enriched = applyCachedTracksToAlbums(info.albums)
            if (enriched != info.albums) content.catalog = info.copy(albums = enriched)
        }
        if (content.albums.isNotEmpty()) {
            val enriched = applyCachedTracksToAlbums(content.albums)
            if (enriched != content.albums) content.albums = enriched
        }
        val combined = (content.albums + content.catalog?.albums.orEmpty()).distinctBy { it.id }
        val indexById = combined.withIndex().associate { it.value.id to it.index }
        val pending = combined.filter {
            it.id > 0L &&
                it.tracks.isEmpty() &&
                !albumTracksCache.containsKey(it.id) &&
                it.id !in attemptedAlbumTrackIds
        }
        if (pending.isEmpty()) return
        val prioritized = pending.sortedWith(
            compareBy<CatalogAlbum>(
                { it.count != 0 && it.count !in 1..12 },
                { indexById[it.id] ?: Int.MAX_VALUE },
            )
        ).take(12)
        content.albumTracksJob?.cancel()
        val generation = cloudGeneration
        content.albumTracksJob = viewModelScope.launch {
            for (chunk in prioritized.chunked(4)) {
                ensureActive()
                if (generation != cloudGeneration) return@launch
                val results = chunk.map { album ->
                    async(Dispatchers.IO) {
                        val fetched = try {
                            if (album.provider == PROVIDER_QQ) app.qq.albumTracks(album.id.toString())
                            else app.api.albumTracks(album.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                        album.id to fetched
                    }
                }.awaitAll()
                ensureActive()
                if (generation != cloudGeneration) return@launch
                val batch = mutableMapOf<Long, List<Song>>()
                for ((albumId, tracks) in results) {
                    attemptedAlbumTrackIds.add(albumId)
                    if (tracks.isNotEmpty()) {
                        albumTracksCache[albumId] = tracks
                        batch[albumId] = tracks
                    }
                }
                if (batch.isNotEmpty()) {
                    applyAlbumTracksBatch(content, batch)
                }
            }
        }
    }
    fun configureApi(value: String): Boolean = runCatching {
        cloudGeneration++
        cloudJob?.cancel()
        val changed = app.endpoint != NeteaseApi.normalizeEndpoint(value)
        if (changed) clearCloudQueue()
        app.saveEndpoint(value)
        syncSavedAccounts()
        if (changed) { account = null; cloudPlaylists = emptyList() }
        loginMessage = tr("api_saved", "服务地址已保存")
    }.onFailure { loginMessage = tr("invalid_api", "请输入 HTTPS 地址；自建局域网服务可使用 HTTP") }.isSuccess

    private var lastCloudError: String? = null
    private var cloudRestorePending = false
    private suspend fun <T> retryCloudTransient(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudApiException) {
                throw e
            } catch (e: Exception) {
                if (++attempt >= 3) throw e
                delay(600L * attempt)
            }
        }
    }
    private fun cloudAction(silent: Boolean = false, block: suspend () -> Unit) {
        cloudJob?.cancel()
        cloudJob = viewModelScope.launch {
            cloudBusy = true
            try {
                block()
                if (lastCloudError != null && loginMessage == lastCloudError) loginMessage = ""
                lastCloudError = null
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { cloudFailure(e, silent) }
            finally { cloudBusy = false }
        }
    }
    private fun cloudFailure(e: Exception, silent: Boolean = false) {
        if (e is CloudApiException && e.status == 301) {
            cloudGeneration++
            resetCloudPaging()
            app.clearCookie(); syncSavedAccounts(); account = null; cloudPlaylists = emptyList()
            cloudRestorePending = false
        }
        btm.m.auraplayer.provider.ProviderDiagnostics.log(
            app,
            "CLOUD",
            "${e::class.java.simpleName}: ${e.message.orEmpty()} ${e.stackTrace.firstOrNull()?.let { "at $it" }.orEmpty()}",
        )
        val message = when {
            e is CloudApiException && e.status == 301 -> tr("session_expired", "登录已过期，请重新登录")
            e is CloudApiException -> tr("cloud_request_failed", "网易云请求失败") + " (${e.status})"
            else -> tr("cloud_network_error", "连接失败，请检查网络后重试")
        }
        lastCloudError = message
        if (silent && e !is CloudApiException) return
        loginMessage = message; error = message
    }
    private fun resetCloudPaging() {
        likesJob?.cancel(); subscribedAlbumJob?.cancel()
        unifiedLikedContent?.job?.cancel()
        unifiedLikedContent = null
        cloudHomeJob?.cancel(); cloudChartsJob?.cancel(); cloudHomePlayJob?.cancel(); dailySongsJob?.cancel(); rankPreviewJob?.cancel(); tasteProfileJob?.cancel(); discoverAlbumsJob?.cancel(); leaveHeartbeat()
        dailySongsJob = null; dailySongsUserId = null
        cloudHomeLoadedAtMs = 0L
        cloudRecommendedSinglesCache = emptyList(); cloudRecommendedSinglesUserId = null
        tasteProfile = null; tasteProfileJob = null; tasteProfileKey = null; tasteProfileStoreRevision = -1
        cloudDiscoverAlbumsRefreshing = false
        cloudHomeLoading = false
        cloudChartsLoading = false; cloudChartsFailed = false; cloudChartsHydrated = false
        cloudLikedIds = emptySet(); cloudLikesReady = false; liking.clear()
        followedArtistStates = emptyMap(); followingArtists.clear()
        cloudHomeItems = emptyList(); cloudDiscoverAlbums = emptyList(); cloudHomeCharts = NeteaseChartCatalog.defaultHomeItems(); cloudChartsByGroup = NeteaseChartCatalog.defaultGroupedItems(); cloudRecommendedPlaylists = emptyList(); cloudFollowedAlbums = emptyList(); cloudRecentSongs = emptyList(); cloudFollowedArtists = emptyList(); cloudRankPreviewSongs = emptyList(); cloudDailySongs = emptyList(); cloudPublicBanners = emptyList(); cloudHomeFailed = false
        roamingPreviewSong = null; roamingBatch = emptyList(); roamingRefreshJob?.cancel(); roamingLoadMoreJob?.cancel()
        subscribedAlbums = emptyList(); subscribedAlbumOffset = 0; subscribedAlbumsLoading = false
        subscribedAlbumsHasMore = false; subscribedAlbumsFailed = false
        collectionDestinations.values.forEach {
            it.cloud?.albumsJob?.cancel()
            it.cloud?.albumTracksJob?.cancel()
        }
        albumTracksCache.clear()
        attemptedAlbumTrackIds.clear()
        cloudPlaylistJob?.cancel()
        cloudContents.values.forEach { it.job?.cancel() }
        val cloudIds = collectionDestinations.filterValues { it.cloud != null }.keys.toList()
        cloudIds.forEach { collectionDestinations[it]?.cloud?.job?.cancel(); collectionDestinations.remove(it) }
        cloudCollection?.job?.cancel()
        cloudQueue?.job?.cancel()
        cloudQueue = null; cloudCollection = null; cloudContents.clear()
        cloudPlaylistOffset = 0; cloudPlaylistsLoading = false
        cloudPlaylistRetryReset = false; cloudPlaylistRetryRefresh = false
        cloudPlaylistsFailed = false; cloudPlaylistsHasMore = false
        val previous = collectionDestinations.maxByOrNull { it.key }?.value
        collection = previous?.collection; cloudCollection = previous?.cloud; activeCollectionId = previous?.id ?: 0L
    }
    private fun syncSavedAccounts() {
        savedAccounts = app.savedAccounts()
    }
    private fun restoreAccount() {
        syncSavedAccounts()
        syncSavedQqAccounts()
        if (!cloudEnabled) return
        app.activeStoredAccount()?.let { account = it.toAccount() }
        if (app.cookie.isNotBlank()) {
            cloudRestorePending = true
            cloudAction(silent = true) {
                val generation = cloudGeneration
                val user = retryCloudTransient { app.api.account() }
                currentCoroutineContext().ensureActive()
                if (generation != cloudGeneration) return@cloudAction
                app.saveAccountSession(user, app.cookie)
                syncSavedAccounts()
                account = user
                cloudRestorePending = false
                loadCloudPlaylists(reset = true)
            }
        }
        qqAccount = app.savedQqAccount()
        if (app.qqCookie.isNotBlank() || (app.qqEndpoint.isNotBlank() && app.qqUin.isNotBlank())) {
            validateQqAccount()
        }
    }
    /** A cold start while the screen is locked can fail DNS resolution; retry once the app is visible. */
    fun retryCloudRestoreIfPending() {
        if (!cloudRestorePending || cloudBusy || !cloudEnabled || app.cookie.isBlank()) return
        cloudAction(silent = true) {
            val generation = cloudGeneration
            val user = retryCloudTransient { app.api.account() }
            currentCoroutineContext().ensureActive()
            if (generation != cloudGeneration) return@cloudAction
            app.saveAccountSession(user, app.cookie)
            syncSavedAccounts()
            account = user
            cloudRestorePending = false
            loadCloudPlaylists(reset = true)
        }
    }
    fun refreshCloud() {
        if (!cloudEnabled) return
        loadCloudPlaylists(reset = true, refresh = true); refreshQq()
    }
    private fun applyToplistMeta(
        specs: List<NeteaseChartSpec>,
        metaMap: Map<Long, NeteaseToplistMeta>,
        existing: Map<String, NeteaseChartItem> = emptyMap(),
    ): List<NeteaseChartItem> = specs.map { spec ->
        val key = "${spec.group.name}:${spec.source.name}:${spec.id}"
        val prev = existing[key]
        if (spec.source == NeteaseChartSource.PLAYLIST) {
            val meta = metaMap[spec.id]
            NeteaseChartItem(
                spec = spec,
                artwork = meta?.artwork?.takeIf { it.isNotBlank() } ?: prev?.artwork.orEmpty(),
                topSongArtwork = meta?.topSongArtwork?.takeIf { it.isNotBlank() } ?: prev?.topSongArtwork.orEmpty(),
                updateFrequency = meta?.updateFrequency?.takeIf { it.isNotBlank() }
                    ?: prev?.updateFrequency?.takeIf { it.isNotBlank() }
                    ?: spec.defaultFrequency,
                tracks = meta?.tracks?.takeIf { it.isNotEmpty() } ?: prev?.tracks.orEmpty(),
            )
        } else {
            prev ?: NeteaseChartItem(spec)
        }
    }

    private suspend fun fetchCloudTasteProfile(forceRefresh: Boolean = false): NeteaseTasteProfile? {
        val user = account ?: return null
        if (!cloudEnabled) return null
        val generation = cloudGeneration
        val key = generation to user.userId
        val storeRev = app.neteaseListenStore.revision
        val staleByRevision = tasteProfileStoreRevision != storeRev
        val cached = tasteProfile?.takeIf {
            !forceRefresh && !staleByRevision && tasteProfileKey == key &&
                System.currentTimeMillis() - it.loadedAtMs < 120_000L
        }
        if (cached != null) return cached
        val inFlight = if (!forceRefresh && !staleByRevision && tasteProfileKey == key) {
            tasteProfileJob?.takeIf { it.isActive }
        } else null
        if (inFlight != null) return inFlight.await()
        tasteProfileKey = key
        tasteProfileStoreRevision = storeRev
        val likedSnapshot = if (cloudLikesReady) cloudLikedIds else null
        val likedPid = cloudPlaylists.firstOrNull { it.specialType == 5 && it.creatorId == user.userId }?.id
        val recentSnapshot = if (!forceRefresh && !staleByRevision) cloudRecentSongs.takeIf { it.isNotEmpty() } else null
        val job = viewModelScope.async {
            cloudSection {
                NeteaseHomeRecommendations.loadTasteProfile(
                    api = app.api,
                    store = app.neteaseListenStore,
                    userId = user.userId,
                    cachedLikedIds = likedSnapshot,
                    cachedLikedPlaylistId = likedPid,
                    cachedRecentSongs = recentSnapshot,
                )
            }
        }
        tasteProfileJob = job
        val profile = job.await()
        if (generation == cloudGeneration && account?.userId == user.userId && profile != null) {
            tasteProfile = profile
        }
        return profile
    }

    suspend fun loadCloudRecommendedSingles(refresh: Boolean, previousKeys: Set<String> = emptySet()): List<Song> {
        if (!cloudEnabled) return emptyList()
        val user = account
        if (!refresh && cloudRecommendedSinglesUserId == user?.userId && cloudRecommendedSinglesCache.isNotEmpty()) {
            return cloudRecommendedSinglesCache
        }
        val profile = if (user != null) fetchCloudTasteProfile(forceRefresh = false) else null
        return NeteaseHomeRecommendations.loadRecommendedSingles(
            api = app.api,
            profile = profile,
            targetCount = 25,
            refresh = refresh,
            previousKeys = previousKeys,
            fallbackPlaylists = cloudRecommendedPlaylists.filter { it.section == "recommended" },
            dailySongsProvider = { force -> fetchCloudDailySongs(force) },
        ).also { loaded ->
            if (loaded.isNotEmpty()) {
                cloudRecommendedSinglesUserId = user?.userId
                cloudRecommendedSinglesCache = loaded
            }
        }
    }

    fun refreshCloudDiscoverAlbums() {
        if (!cloudEnabled || cloudDiscoverAlbumsRefreshing) return
        val user = account
        val generation = cloudGeneration
        val previousIds = cloudDiscoverAlbums.mapTo(hashSetOf()) { it.id }
        val homeAlbumItems = cloudHomeItems.filter { it.kind == "album" }
        cloudDiscoverAlbumsRefreshing = true
        discoverAlbumsJob?.cancel()
        discoverAlbumsJob = viewModelScope.launch {
            try {
                val profile = if (user != null) fetchCloudTasteProfile(forceRefresh = false) else null
                val albums = cloudSection {
                    NeteaseHomeRecommendations.loadDiscoverAlbums(
                        api = app.api,
                        profile = profile,
                        limit = 16,
                        refresh = true,
                        previousIds = previousIds,
                        homeAlbumItems = homeAlbumItems,
                    )
                }.orEmpty()
                ensureActive()
                if (generation == cloudGeneration && account?.userId == user?.userId && albums.isNotEmpty()) {
                    cloudDiscoverAlbums = albums
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (generation == cloudGeneration && isActive) {
                    cloudDiscoverAlbumsRefreshing = false
                }
            }
        }
    }

    fun refreshCloudHome(force: Boolean = false) {
        if (!cloudEnabled) return
        val user = account
        if (cloudHomeLoading && cloudHomeUserId == user?.userId) return
        if (!force && cloudHomeUserId == user?.userId &&
            (cloudHomeItems.isNotEmpty() || cloudRecommendedPlaylists.isNotEmpty()) &&
            System.currentTimeMillis() - cloudHomeLoadedAtMs < 10 * 60 * 1000L
        ) {
            return
        }
        cloudHomeUserId = user?.userId
        cloudHomeLoading = true; cloudHomeFailed = false
        val generation = cloudGeneration
        cloudHomeJob?.cancel()
        cloudHomeJob = viewModelScope.launch {
            try {
                if (force) withContext(Dispatchers.IO) { app.api.invalidateHomeCaches() }
                val home = async { cloudSection { app.api.homeItems() } }
                val recommended = async { cloudSection { app.api.recommendedPlaylists(personalized = user != null) } }
                val daily = async { if (user != null) fetchCloudDailySongs() else emptyList() }
                val followed = async { if (user != null) cloudSection { app.api.followedArtistAlbums() } else null }
                val banners = async { cloudSection { app.api.publicBanners() } }
                val toplistMetaDeferred = async { cloudSection { app.api.toplistMetaMap() } }
                val tasteProfileDeferred = async { if (user != null) fetchCloudTasteProfile() else null }
                val homeItems = home.await()
                val homeAlbumItems = homeItems.orEmpty().filter { it.kind == "album" }
                val profile = tasteProfileDeferred.await()
                val discoveredAlbums = cloudSection {
                    NeteaseHomeRecommendations.loadDiscoverAlbums(
                        api = app.api,
                        profile = profile,
                        limit = 16,
                        refresh = false,
                        homeAlbumItems = homeAlbumItems,
                    )
                }
                val recommendations = recommended.await()
                daily.await()
                val recentTracks = profile?.recentSongs
                val toplistMeta = toplistMetaDeferred.await().orEmpty()
                ensureActive()
                if (generation == cloudGeneration && account?.userId == user?.userId) {
                    cloudHomeItems = homeItems.orEmpty()
                    if (!discoveredAlbums.isNullOrEmpty()) cloudDiscoverAlbums = discoveredAlbums
                    if (toplistMeta.isNotEmpty()) {
                        val existingHome = cloudHomeCharts.associateBy { it.stableKey }
                        val existingAll = cloudChartsByGroup.values.flatten().associateBy { it.stableKey }
                        cloudHomeCharts = applyToplistMeta(NeteaseChartCatalog.homeSpecs, toplistMeta, existingHome)
                        cloudChartsByGroup = NeteaseChartCatalog.specsByGroup.mapValues { (_, specs) ->
                            applyToplistMeta(specs, toplistMeta, existingAll)
                        }
                    }
                    val playlists = (recommendations.orEmpty() + homeItems.orEmpty().filter { it.kind == "playlist" })
                        .sortedBy { it.section == "recommended" }.distinctBy { it.id }
                    cloudRecommendedPlaylists = playlists
                    if (user == null) cloudRecentSongs = emptyList()
                    else recentTracks?.let { cloudRecentSongs = it }
                    cloudPublicBanners = banners.await()
                        .orEmpty()
                    cloudFollowedAlbums = followed.await().orEmpty()
                    cloudHomeFailed = homeItems == null && recommendations == null && discoveredAlbums.isNullOrEmpty() && toplistMeta.isEmpty()
                    if (!cloudHomeFailed) cloudHomeLoadedAtMs = System.currentTimeMillis()
                    val covers = playlists.filter { it.section == "radar" }.take(6).map { radar ->
                        async { radar.id to cloudSection { app.api.playlistSongs(radar.id, limit = 1).items.firstOrNull()?.artwork } }
                    }.awaitAll().toMap()
                    val homeChartPreviews = cloudHomeCharts.filter { it.tracks.isEmpty() }.map { chart ->
                        async {
                            chart.spec.id to cloudSection {
                                app.api.playlistSongs(chart.spec.id, limit = 3).items
                            }
                        }
                    }.awaitAll().toMap()
                    ensureActive()
                    cloudRecommendedPlaylists = playlists.map { item ->
                        covers[item.id]?.takeIf(String::isNotBlank)?.let { item.copy(artwork = it) } ?: item
                    }
                    if (!cloudHomeFailed) {
                        val snapUserId = user?.userId ?: 0L
                        val snapHome = cloudHomeItems
                        val snapAlbums = cloudDiscoverAlbums
                        val snapRec = cloudRecommendedPlaylists
                        val snapFollowed = cloudFollowedAlbums
                        val snapBanners = cloudPublicBanners
                        val snapRecent = cloudRecentSongs
                        val snapDaily = cloudDailySongs
                        viewModelScope.launch(Dispatchers.IO) {
                            cloudHomeSnapshotStore.saveNetease(
                                btm.m.auraplayer.data.NeteaseHomeSnapshot(
                                    userId = snapUserId,
                                    homeItems = snapHome,
                                    discoverAlbums = snapAlbums,
                                    recommendedPlaylists = snapRec,
                                    followedAlbums = snapFollowed,
                                    publicBanners = snapBanners,
                                    recentSongs = snapRecent,
                                    dailySongs = snapDaily,
                                ),
                            )
                        }
                    }
                    if (homeChartPreviews.isNotEmpty()) {
                        cloudHomeCharts = cloudHomeCharts.map { chart ->
                            val previewSongs = homeChartPreviews[chart.spec.id].orEmpty()
                            if (previewSongs.isEmpty()) chart
                            else chart.copy(
                                artwork = chart.artwork.ifBlank { previewSongs.firstOrNull()?.artwork.orEmpty() },
                                tracks = previewSongs.take(3).map { NeteaseChartTrackPreview(it.title, it.artist) },
                            )
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (generation == cloudGeneration) cloudHomeFailed = true }
            finally { if (generation == cloudGeneration && isActive) cloudHomeLoading = false }
        }
    }

    fun refreshCloudCharts(force: Boolean = false) {
        if (!cloudEnabled) return
        if (cloudChartsLoading && !force) return
        if (!force && cloudChartsHydrated && cloudChartsByGroup.values.flatten().any { it.artwork.isNotBlank() }) return
        val generation = cloudGeneration
        cloudChartsLoading = true
        cloudChartsFailed = false
        cloudChartsJob?.cancel()
        cloudChartsJob = viewModelScope.launch {
            try {
                val meta = cloudSection { app.api.toplistMetaMap(refresh = force) }.orEmpty()
                ensureActive()
                if (generation != cloudGeneration) return@launch
                if (meta.isNotEmpty()) {
                    val existingAll = cloudChartsByGroup.values.flatten().associateBy { it.stableKey }
                    val existingHome = cloudHomeCharts.associateBy { it.stableKey }
                    cloudChartsByGroup = NeteaseChartCatalog.specsByGroup.mapValues { (_, specs) ->
                        applyToplistMeta(specs, meta, existingAll)
                    }
                    cloudHomeCharts = applyToplistMeta(NeteaseChartCatalog.homeSpecs, meta, existingHome)
                }
                val styleHydration = NeteaseChartCatalog.styleSpecs.map { spec ->
                    async {
                        spec.id to cloudSection { app.api.styleChartSongs(spec.id, cursor = 0, size = 3, refresh = force).items }
                    }
                }.awaitAll().toMap()
                ensureActive()
                if (generation != cloudGeneration) return@launch
                val currentById = cloudChartsByGroup.values.flatten().associateBy { it.spec.id }
                val playlistsNeedingTopSong = NeteaseChartCatalog.topSongCoverPlaylistSpecs.filter { spec ->
                    force || currentById[spec.id]?.let { it.topSongArtwork.isBlank() || it.tracks.isEmpty() } != false
                }
                val playlistTopSongHydration = playlistsNeedingTopSong.map { spec ->
                    async {
                        spec.id to cloudSection { app.api.playlistSongs(spec.id, offset = 0, limit = 1, refresh = force).items.firstOrNull() }
                    }
                }.awaitAll().toMap()
                ensureActive()
                if (generation != cloudGeneration) return@launch
                cloudChartsByGroup = cloudChartsByGroup.mapValues { (_, list) ->
                    list.map { item ->
                        when (item.spec.source) {
                            NeteaseChartSource.STYLE_TAG -> {
                                val songs = styleHydration[item.spec.id].orEmpty()
                                if (songs.isEmpty()) item
                                else {
                                    val cover = songs.firstOrNull { it.artwork.isNotBlank() }?.artwork
                                        ?.replaceFirst("http://", "https://")
                                        ?: item.artwork
                                    item.copy(
                                        artwork = cover,
                                        topSongArtwork = cover,
                                        tracks = songs.take(3).map { NeteaseChartTrackPreview(it.title, it.artist) },
                                    )
                                }
                            }
                            NeteaseChartSource.PLAYLIST -> {
                                val topSong = playlistTopSongHydration[item.spec.id]
                                if (topSong == null) item
                                else {
                                    val topCover = topSong.artwork.replaceFirst("http://", "https://")
                                    item.copy(
                                        topSongArtwork = topCover.ifBlank { item.topSongArtwork },
                                        tracks = if (item.tracks.isNotEmpty()) item.tracks else listOf(NeteaseChartTrackPreview(topSong.title, topSong.artist)),
                                    )
                                }
                            }
                        }
                    }
                }
                val anyHydrated = meta.isNotEmpty() || styleHydration.values.any { !it.isNullOrEmpty() } || playlistTopSongHydration.values.any { it != null }
                cloudChartsHydrated = anyHydrated
                cloudChartsFailed = !anyHydrated
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (generation == cloudGeneration) cloudChartsFailed = true
            } finally {
                if (generation == cloudGeneration && isActive) cloudChartsLoading = false
            }
        }
    }
    suspend fun fetchCloudDailySongs(refresh: Boolean = false): List<Song> {
        val user = account ?: return emptyList()
        if (!cloudEnabled) return emptyList()
        if (!refresh && dailySongsUserId == user.userId && cloudDailySongs.isNotEmpty()) return cloudDailySongs
        val inFlight = if (!refresh && dailySongsUserId == user.userId) dailySongsJob?.takeIf { it.isActive } else null
        if (inFlight != null) return inFlight.await().orEmpty()
        val generation = cloudGeneration
        dailySongsUserId = user.userId
        val job = viewModelScope.async { cloudSection { app.api.dailySongs(refresh) } }
        dailySongsJob = job
        val tracks = job.await()
        if (generation == cloudGeneration && account?.userId == user.userId && tracks != null) {
            cloudDailySongs = tracks
        }
        return tracks.orEmpty()
    }
    fun refreshListeningRankPreview() {
        val user = account ?: return
        if (!cloudEnabled || cloudRankPreviewSongs.isNotEmpty() || rankPreviewJob?.isActive == true) return
        val generation = cloudGeneration
        rankPreviewJob = viewModelScope.launch {
            val tracks = cloudSection { app.api.listeningRank(user.userId) }
            ensureActive()
            if (generation == cloudGeneration && tracks != null) cloudRankPreviewSongs = tracks
        }
    }
    suspend fun loadNeteaseListenReport(period: ListenReportPeriod, periodOffset: Int = 0): NeteaseListenReportData? {
        val user = account ?: return null
        if (!cloudEnabled) return null
        return NeteaseListenReportBuilder.load(app.api, app.neteaseListenStore, user.userId, period, periodOffset)
    }
    private fun refreshCloudExtras() {
        val user = account ?: return
        val generation = cloudGeneration
        likesJob?.cancel()
        likesJob = viewModelScope.launch {
            try { val ids = app.api.likedSongIds(user.userId)
                if (generation == cloudGeneration && account?.userId == user.userId) { cloudLikedIds = ids; cloudLikesReady = true }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (generation == cloudGeneration) cloudFailure(e) }
        }
        loadMoreSubscribedAlbums(reset = true)
    }
    fun loadMoreCloudPlaylists() {
        loadCloudPlaylists(reset = cloudPlaylistsFailed && cloudPlaylistRetryReset,
            refresh = cloudPlaylistsFailed && cloudPlaylistRetryRefresh)
    }
    fun forgetCloudMetadataCache(categories: Set<CloudCacheCategory>) {
        if (CloudCacheCategory.METADATA in categories) {
            cloudContents.clear()
            cloudHomeLoadedAtMs = 0L
            cloudRecommendedSinglesCache = emptyList()
            lyricRepository.clear()
        }
    }
    private fun loadCloudPlaylists(reset: Boolean = false, refresh: Boolean = false) {
        val user = account ?: return
        if (!cloudEnabled || cloudPlaylistsLoading || !reset && !cloudPlaylistsHasMore) return
        if (reset) refreshCloudExtras()
        val generation = cloudGeneration
        val offset = if (reset) 0 else cloudPlaylistOffset
        cloudPlaylistRetryReset = reset; cloudPlaylistRetryRefresh = refresh
        cloudPlaylistsLoading = true; cloudPlaylistsFailed = false
        cloudPlaylistJob = viewModelScope.launch {
            try {
                val page = app.api.playlists(user.userId, offset, refresh = refresh)
                ensureActive()
                if (generation != cloudGeneration || account?.userId != user.userId) return@launch
                cloudPlaylists = ((if (reset) emptyList() else cloudPlaylists) + page.items).distinctBy { it.id }.sortedByDescending { it.specialType == 5 && it.creatorId == user.userId }
                cloudPlaylistOffset = page.nextOffset; cloudPlaylistsHasMore = page.hasMore
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == cloudGeneration) { cloudPlaylistsFailed = true; cloudFailure(e) }
            }
            finally { if (generation == cloudGeneration) cloudPlaylistsLoading = false }
        }
    }
    fun sendCaptcha(phone: String, country: String) {
        if (smsRemaining > 0 || phone.isBlank() || country.isBlank()) return
        cloudAction {
            app.api.sendCaptcha(phone.trim(), country.trim().removePrefix("+"))
            loginMessage = tr("captcha_sent", "验证码已发送")
            viewModelScope.launch { smsRemaining = 60; while (smsRemaining > 0) { delay(1000); smsRemaining-- } }
        }
    }
    fun login(phone: String, country: String, captcha: String, onSuccess: () -> Unit = {}) = cloudAction {
        val generation = cloudGeneration
        val (cookie, user) = app.api.login(phone.trim(), country.trim().removePrefix("+"), captcha.trim())
        currentCoroutineContext().ensureActive()
        if (generation != cloudGeneration) return@cloudAction
        val previousUserId = account?.userId
        if (previousUserId != null && previousUserId != user.userId) clearCloudQueue() else resetCloudPaging()
        cloudPlaylists = emptyList()
        app.saveAccountSession(user, cookie)
        syncSavedAccounts()
        account = user
        loginMessage = tr("login_success", "登录成功")
        loadCloudPlaylists(reset = true)
        if (settings.value.homeContent in setOf("netease", "split")) refreshCloudHome()
        onSuccess()
    }
    fun completeOfficialLogin(sessionCookie: String, onSuccess: () -> Unit = {}) {
        if (cloudBusy || app.endpoint.isNotBlank()) return
        cloudAction {
            val generation = cloudGeneration
            val user = withContext(Dispatchers.IO) { NeteaseApi({ "" }, { sessionCookie }).account() }
            currentCoroutineContext().ensureActive()
            if (generation != cloudGeneration) return@cloudAction
            val previousUserId = account?.userId
            if (previousUserId != null && previousUserId != user.userId) clearCloudQueue() else resetCloudPaging()
            cloudPlaylists = emptyList()
            app.saveAccountSession(user, sessionCookie)
            syncSavedAccounts()
            account = user
            loginMessage = tr("login_success", "登录成功")
            loadCloudPlaylists(reset = true)
            if (settings.value.homeContent in setOf("netease", "split")) refreshCloudHome()
            onSuccess()
        }
    }
    fun switchCloudAccount(userId: Long) {
        if (account?.userId == userId && app.cookie.isNotBlank()) return
        cloudGeneration++
        cloudJob?.cancel()
        clearCloudQueue()
        val selected = app.switchAccount(userId)
        syncSavedAccounts()
        cloudPlaylists = emptyList()
        account = selected?.toAccount()
        if (selected == null) return
        loadCloudPlaylists(reset = true)
        if (settings.value.homeContent in setOf("netease", "split")) refreshCloudHome()
        cloudAction {
            val generation = cloudGeneration
            val refreshed = app.api.account()
            currentCoroutineContext().ensureActive()
            if (generation == cloudGeneration && refreshed.userId == userId) {
                app.saveAccountSession(refreshed, app.cookie)
                syncSavedAccounts()
                account = refreshed
            }
        }
    }
    fun deleteCloudAccount(userId: Long) {
        val wasActive = account?.userId == userId || app.activeStoredAccount()?.userId == userId
        val nextActive = app.removeAccount(userId)
        syncSavedAccounts()
        if (wasActive) {
            cloudGeneration++
            cloudJob?.cancel()
            clearCloudQueue()
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            cloudPlaylists = emptyList()
            cloudBusy = false
            account = nextActive?.toAccount()
            if (nextActive != null) {
                loadCloudPlaylists(reset = true)
                if (settings.value.homeContent in setOf("netease", "split")) refreshCloudHome()
            } else {
                loginMessage = tr("logged_out", "已退出登录")
            }
        }
    }
    fun useOfficialService() {
        cloudGeneration++
        cloudJob?.cancel()
        clearCloudQueue()
        app.useOfficialService()
        syncSavedAccounts()
        account = null; cloudPlaylists = emptyList(); cloudBusy = false; loginMessage = ""
    }
    fun logout() {
        cloudGeneration++
        cloudJob?.cancel()
        clearCloudQueue()
        app.clearCookie()
        syncSavedAccounts()
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        account = null
        cloudPlaylists = emptyList()
        cloudBusy = false
        loginMessage = tr("logged_out", "已退出登录")
    }
    private fun clearCloudQueue() {
        resetCloudPaging()
        controller?.let { player ->
            if (player.currentMediaItem?.mediaId?.startsWith("cloud:") == true) player.pause()
            for (index in player.mediaItemCount - 1 downTo 0) {
                if (player.getMediaItemAt(index).mediaId.startsWith("cloud:")) player.removeMediaItem(index)
            }
        }
    }
    override fun onCleared() {
        downloadsPreferences.unregisterOnSharedPreferenceChangeListener(downloadsListener)
        app.contentResolver.unregisterContentObserver(observer)
        controller?.removeListener(listener)
        MediaController.releaseFuture(future)
        super.onCleared()
    }
}
