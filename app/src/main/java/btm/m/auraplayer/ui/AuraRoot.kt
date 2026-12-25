package btm.m.auraplayer.ui


import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import btm.m.auraplayer.ui.navigation.TabPagerSpring
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.data.LOCAL_FAVORITES_COLLECTION
import btm.m.auraplayer.data.SongSort
import btm.m.auraplayer.data.localFavoriteSongs
import btm.m.auraplayer.data.netease
import btm.m.auraplayer.update.AppUpdateManager
import btm.m.auraplayer.update.UpdateInfo
import btm.m.auraplayer.ui.navigation.*
import btm.m.auraplayer.ui.player.LocalSongActions
import btm.m.auraplayer.ui.player.LocalOpenTagEditor
import btm.m.auraplayer.ui.player.PlayerNavigationGeometry
import btm.m.auraplayer.ui.player.SongActionRequest
import btm.m.auraplayer.ui.player.SongActionsSheet
import btm.m.auraplayer.ui.player.LyricShareRoute
import btm.m.auraplayer.ui.player.LyricShareTransitionState
import btm.m.auraplayer.ui.player.LocalLyricShareTransition
import btm.m.auraplayer.ui.player.playerMiniBlurRadius
import btm.m.auraplayer.ui.player.playerTransitionBlurRadius
import btm.m.auraplayer.ui.player.landscapePlayerShellReveal
import com.itos.coui.search.CouiSearchBarDefaults
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiTheme
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.theme.*

internal val colorPresets = listOf(
    Triple("blue", "澄空蓝", 0xFF6E92D8), Triple("cyan", "清泉青", 0xFF4B9BAA),
    Triple("teal", "薄荷绿", 0xFF4D9B86), Triple("moss", "苔庭绿", 0xFF71854C),
    Triple("amber", "暖琥珀", 0xFFB0833D), Triple("apricot", "杏霞", 0xFFC17C5B),
    Triple("rose", "玫瑰砂", 0xFFAD6E85), Triple("wisteria", "藤烟紫", 0xFF8973B0),
    Triple("indigo", "暮靛", 0xFF6376B5), Triple("slate", "岩雾", 0xFF73858A),
    Triple("mono", "黑白极简", 0xFF777777),
)
internal val paletteStyles = listOf(ThemePaletteStyle.TonalSpot, ThemePaletteStyle.Neutral, ThemePaletteStyle.Vibrant,
    ThemePaletteStyle.Expressive, ThemePaletteStyle.Rainbow, ThemePaletteStyle.FruitSalad, ThemePaletteStyle.Monochrome,
    ThemePaletteStyle.Fidelity, ThemePaletteStyle.Content)
private val AuraNavigationEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

@Composable
fun AuraRoot(model: AuraViewModel) {
    val settings = model.settings.value
    SideEffect { I18n.language = settings.language }
    ProvideAuraAppTheme(
        settings = settings,
        previewColor = model.settings.previewColor,
        coverArtwork = model.current?.artwork.orEmpty(),
    ) {
        AuraAdaptiveLayout {
            if (BuildConfig.CLIO_CAR_EDITION) {
                AuraShell(model)
            } else {
                val context = LocalContext.current
                val oobePreferences = remember(context) { context.getSharedPreferences("oobe", android.content.Context.MODE_PRIVATE) }
                var showOobe by rememberSaveable {
                    mutableStateOf(!oobePreferences.getBoolean("completed", false))
                }
                val surface = MiuixTheme.colorScheme.surface
                val advancedMaterial = LocalAdvancedMaterialEnabled.current
                AnimatedContent(
                    targetState = showOobe,
                    transitionSpec = {
                        if (targetState) {
                            (slideInHorizontally(tween(520, easing = FastOutSlowInEasing)) { -it / 3 } + fadeIn(tween(380)) + scaleIn(tween(520), initialScale = .975f)) togetherWith
                                (slideOutHorizontally(tween(420, easing = FastOutSlowInEasing)) { it / 7 } + fadeOut(tween(320)) + scaleOut(tween(420), targetScale = .985f))
                        } else {
                            (slideInHorizontally(tween(560, easing = FastOutSlowInEasing)) { it / 7 } + fadeIn(tween(420)) + scaleIn(tween(560), initialScale = .985f)) togetherWith
                                (slideOutHorizontally(tween(460, easing = FastOutSlowInEasing)) { -it / 3 } + fadeOut(tween(360)) + scaleOut(tween(460), targetScale = .975f))
                        }
                    },
                    label = "oobeRootTransition",
                    modifier = Modifier.fillMaxSize().background(surface),
                ) { oobeVisible ->
                    val rootBlurRadius by transition.animateFloat(
                        transitionSpec = { tween(560, easing = FastOutSlowInEasing) },
                        label = "oobeRootBlur",
                    ) { state ->
                        if (!advancedMaterial) 0f
                        else if (showOobe) {
                            if (state == EnterExitState.PostExit) 14f else 0f
                        } else {
                            if (state == EnterExitState.PreEnter) 14f else 0f
                        }
                    }
                    Box(Modifier.fillMaxSize().then(if (rootBlurRadius > 0.1f) Modifier.blur(rootBlurRadius.dp) else Modifier)) {
                        if (oobeVisible) {
                            OobeFlow(
                                model = model,
                                onFinished = {
                                    oobePreferences.edit().putBoolean("completed", true).apply()
                                    showOobe = false
                                },
                            )
                        } else {
                            AuraShell(model, onEnterOobe = { showOobe = true })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProvideAuraCouiTheme(monet: Boolean, content: @Composable () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val couiColors = remember(scheme, dark) {
        CouiColorScheme(
            accent = scheme.primary,
            onAccent = scheme.onPrimary,
            surface = scheme.surface,
            container = scheme.surfaceContainer,
            onSurface = scheme.onSurface,
            onSurfaceVariant = scheme.onSurfaceVariantSummary,
            outlineVariant = scheme.outline,
            background = scheme.background,
            card = scheme.surfaceContainer,
        )
    }
    CouiTheme(
        darkTheme = dark,
        colorScheme = couiColors,
        materialTint = if (monet) scheme.surface else Color.Transparent,
        content = content,
    )
}

/** HyperChanger Shell ownership: retained page stack, delayed pop, per-page gesture owner. */
@Composable
private fun AuraShell(model: AuraViewModel, onEnterOobe: () -> Unit = {}) {
    val context = LocalContext.current
    val settings = model.settings.value
    val miniBlurRadius = playerMiniBlurRadius(settings.navigation,
        rememberModuleNavigationMaterial(settings.navigation).blur)
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        model.refreshLibrary()
    }
    val requestPermission: () -> Unit = {
        if (permissionDenied) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        else permission.launch(Manifest.permission.READ_MEDIA_AUDIO)
    }
    val selected = rememberSaveable { mutableIntStateOf(0) }
    // Pure local mode has no Cloud tab; never stay on it.
    if (!model.cloudEnabled && selected.intValue == 1) selected.intValue = 0
    val pages = remember { mutableStateListOf<String>() }
    val pageVisibility = remember { mutableStateMapOf<Pair<Int, String>, MutableTransitionState<Boolean>>() }
    val forwardDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val tagEditorExitGuard = remember { TagEditorExitGuard() }
    val seamless = remember { SeamlessNavigationState() }
    val lyricShareTransition = remember { LyricShareTransitionState() }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var closingIndex by remember { mutableIntStateOf(-1) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var playerReturnIndex by rememberSaveable { mutableIntStateOf(-1) }
    var restoreLyricsRequest by remember { mutableIntStateOf(0) }
    var playerExpansion by remember { mutableFloatStateOf(0f) }
    val mainActivity = context as btm.m.auraplayer.MainActivity
    val mediaPlayerRequest = mainActivity.mediaPlayerRequest
    var handledMediaPlayerRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(mediaPlayerRequest, model.current) {
        if (mediaPlayerRequest > handledMediaPlayerRequest && model.current != null) {
            handledMediaPlayerRequest = mediaPlayerRequest
            if (model.app.nowPlaying.state.value.openFromNotification) playerOpen = true
        }
    }
    var songActions by remember { mutableStateOf<SongActionRequest?>(null) }
    var songActionsOpen by remember { mutableStateOf(false) }
    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(AppUpdateManager.startupUpdatePending) }
    LaunchedEffect(model.current) { if (model.current == null) playerOpen = false }
    val playerDark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val nowPlayingConfig by (context.applicationContext as btm.m.auraplayer.AuraApplication).nowPlaying.state.collectAsState()
    val playerHasLightSurface = !nowPlayingConfig.resolveDarkTheme(appDark = playerDark)
    val topRoute = pages.lastOrNull()
    val visibleCollection = topRoute?.takeIf {
        it.substringBefore(':') in setOf("collection", "albumInfo", "artistInfo")
    }?.substringAfter(':')?.toLongOrNull()?.let(model::collectionDestination)?.collection
    val catalogDark = topRoute?.substringBefore(':') in setOf("albumInfo", "artistInfo") ||
        visibleCollection?.key?.let { it.startsWith("artist:") || it.startsWith("cloud:artist:") } == true
    val playerCoveringBars = playerOpen && (!lyricShareTransition.active || lyricShareTransition.progress < .45f)
    val configuration = LocalConfiguration.current
    val isLandscapeMode = LocalAuraLayout.current.landscape || configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val hideStatusBar = shouldHideStatusBar(
        mode = nowPlayingConfig.statusBarHideMode,
        playerCoveringBars = playerCoveringBars,
        isLandscape = isLandscapeMode,
    )
    val landscapeHomeSplit = LocalAuraLayout.current.landscape
    val landscapeChromeInsets = if (landscapeHomeSplit) WindowInsets.safeDrawing.asPaddingValues() else null
    val carInsets = if (BuildConfig.CLIO_CAR_EDITION && landscapeHomeSplit) {
        WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    } else null
    val railStart = 12.dp + (carInsets?.calculateStartPadding(LocalLayoutDirection.current) ?: 0.dp)
    val landscapePanelWidth = LocalAuraLayout.current.landscapePanelWidth + (railStart - 12.dp)
    val landscapeChromeEnd = landscapeChromeInsets?.calculateEndPadding(LocalLayoutDirection.current)?.let {
        it + PlayerNavigationGeometry.outerInset
    } ?: 0.dp
    val landscapeChromeBottom = landscapeChromeInsets?.let { maxOf(24.dp, it.calculateBottomPadding()) }
    val landscapeBarWidth = if (landscapeHomeSplit) {
        ((LocalAuraLayout.current.width.dp - landscapePanelWidth - PlayerNavigationGeometry.outerInset -
            landscapeChromeEnd - 16.dp) / 2f).coerceIn(1.dp, 240.dp)
    } else null
    val railPagers = remember { mutableStateMapOf<Int, PagerState>() }
    val landscapeContentOffset = if (landscapeHomeSplit) Modifier.padding(start = landscapePanelWidth) else Modifier
    // 横屏分栏详情：整窗（含左栏）共用详情页的封面/模糊背景，避免左右割裂。
    val landscapeAmbient = landscapeHomeSplit && visibleCollection != null
    val applySystemBars: () -> Unit = {
        val activity = context as btm.m.auraplayer.MainActivity
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = if (playerCoveringBars) playerHasLightSurface else !playerDark && !catalogDark
        controller.isAppearanceLightNavigationBars = if (playerCoveringBars) playerHasLightSurface else !playerDark
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideStatusBar) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }
    SideEffect {
        val activity = context as btm.m.auraplayer.MainActivity
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = if (playerCoveringBars) playerHasLightSurface else !playerDark && !catalogDark
            isAppearanceLightNavigationBars = if (playerCoveringBars) playerHasLightSurface else !playerDark
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        activity.window.statusBarColor = android.graphics.Color.TRANSPARENT
        activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
        activity.window.isStatusBarContrastEnforced = false
    }
    LaunchedEffect(playerCoveringBars, playerDark, playerHasLightSurface, catalogDark, hideStatusBar) {
        applySystemBars()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (hideStatusBar) applySystemBars()
        model.retryCloudRestoreIfPending()
    }
    val phoneAppleSearch = !BuildConfig.CLIO_CAR_EDITION
    val searchController = rememberSearchTransitionController()
    var searchOpen by remember { mutableStateOf(false) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchProgress by remember { mutableFloatStateOf(0f) }
    val activeSearchVisible = if (phoneAppleSearch) searchController.isMounted else searchVisible
    val activeSearchProgress = if (phoneAppleSearch) searchController.visualBackdropProgress else searchProgress
    val openSearch: () -> Unit = {
        if (phoneAppleSearch) searchController.open()
        else { searchVisible = true; searchOpen = true }
    }
    val closeSearch: () -> Unit = {
        if (phoneAppleSearch) searchController.close()
        else searchOpen = false
    }
    val toggleSearch: () -> Unit = {
        if (phoneAppleSearch) searchController.toggle()
        else if (searchVisible) searchOpen = false
        else { searchVisible = true; searchOpen = true }
    }
    val currentSong = model.current
    var retainedSong by remember { mutableStateOf(currentSong) }
    if (currentSong != null) retainedSong = currentSong
    val playerSong = currentSong ?: retainedSong
    var bannerOverviewRequest by remember { mutableStateOf<BannerOverviewRequest?>(null) }
    var bannerOverviewProgress by remember { mutableFloatStateOf(0f) }
    var localSelectionMode by remember { mutableStateOf(false) }
    var localSelectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var localConfirmDelete by remember { mutableStateOf(false) }
    var localPlaylistSheetOpen by remember { mutableStateOf(false) }
    var localPlaylistSheetMounted by remember { mutableStateOf(false) }
    LaunchedEffect(selected.intValue) {
        if (selected.intValue != 2 && localSelectionMode) {
            localSelectionMode = false
            localSelectedKeys = emptySet()
        }
    }
    val page = pages.lastOrNull()
    BackHandler(enabled = page == null && selected.intValue == 2 && localSelectionMode && !activeSearchVisible && !playerOpen) {
        localSelectionMode = false
        localSelectedKeys = emptySet()
    }
    val open: (String) -> Unit = { target ->
        if (!closing && pages.lastOrNull() != target) {
            seamless.open(pages.size, enabled = false)
            pages += target
        }
    }
    val openFromPlayer: (String) -> Unit = { target ->
        open(target)
        if (pages.lastOrNull() == target) {
            playerReturnIndex = pages.lastIndex
        }
    }
    LaunchedEffect(model.activeCollectionId) {
        val route = "collection:${model.activeCollectionId}"
        if (model.collection != null && route !in pages) open(route)
    }
    val collectionIds = model.collectionDestinationIds
    LaunchedEffect(collectionIds) {
        for (index in pages.lastIndex downTo 0) {
            val route = pages[index]
            if (route.substringBefore(':') in setOf("collection", "albumInfo", "artistInfo", "artistSongs", "artistAlbums", "artistSingles") && route.substringAfter(':').toLongOrNull() !in collectionIds) {
                pages.removeAt(index); seamless.entries.remove(index)
                if (index == playerReturnIndex) playerReturnIndex = -1
                else if (index < playerReturnIndex) playerReturnIndex--
            }
        }
    }
    LaunchedEffect(model.directory) {
        if (model.directory != null && "directory" !in pages) open("directory")
    }
    var pageExitDirection by remember { mutableIntStateOf(1) }
    val dismissPage: (Int) -> Unit = { requestedDirection ->
        if (!closing && pages.isNotEmpty() && !tagEditorExitGuard.intercept(pages.lastOrNull())) {
            pageExitDirection = requestedDirection
            val index = pages.lastIndex
            val leaving = pages.last()
            val visibility = pageVisibility[index to leaving]
            val entry = seamless.entries[index]
            val returnToPlayer = index == playerReturnIndex
            closing = true
            if (entry == null) {
                closingIndex = index
                visibility?.targetState = false
            }
            scope.launch {
                try {
                    if (entry != null) entry.close(if (entry.gesturing) entry.releaseVelocity else 0f,
                        if (entry.gesturing) entry.progress.value else null)
                    else if (visibility != null) {
                        snapshotFlow { visibility.isIdle || pages.getOrNull(index) != leaving }.first { it }
                    }
                    if (pages.lastIndex != index || pages.lastOrNull() != leaving) return@launch
                    seamless.entries.remove(index)
                    pages.removeAt(index)
                    if (returnToPlayer) {
                        playerReturnIndex = -1
                        if (leaving == "lyricShare") restoreLyricsRequest++
                        if (model.current != null) playerOpen = true
                    }
                    if (leaving.startsWith("collection:")) leaving.substringAfter(':').toLongOrNull()?.let(model::closeCollection)
                    if (leaving == "directory") model.closeDirectory()
                } finally { closingIndex = -1; closing = false }
            }
        }
    }
    val backState = rememberMomentumPredictiveBack(
        enabled = page != null && settings.predictive && seamless.entries[pages.lastIndex] == null && !closing && !activeSearchVisible && !playerOpen,
        defaultExitDirection = forwardDirection,
        maxProgress = settings.maxBackProgress, onBack = { direction -> dismissPage(direction) })
    val exitDirection = pageExitDirection
    val momentumOwner = remember(backState.isSwiping) { pages.lastIndex to page }
    LaunchedEffect(pages.size) { if (pages.isNotEmpty()) backState.reset() }
    BackHandler(enabled = page != null && (closing || !settings.predictive) && !activeSearchVisible && !playerOpen, onBack = { dismissPage(forwardDirection) })
    SeamlessPredictiveBack(seamless.entries[pages.lastIndex], page != null && settings.predictive && !closing && !activeSearchVisible && !playerOpen,
        settings.maxBackProgress, { dismissPage(forwardDirection) })
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
    val topEntry = seamless.entries[pages.lastIndex]
    val gestureBlur = if (topEntry != null) 8f * topEntry.progress.value
        else 8f - 5f * (backState.gestureProgress / settings.maxBackProgress).coerceIn(0f, 1f)
    val revealingBase = page == null || closingIndex == 0
    // A completed nested back gesture can outlive the page that owned it until the
    // stack-size effect resets backState. Never apply that gesture to the revealed page.
    val rootBackGesture = pages.size == 1 && backState.isSwiping && !closing &&
        momentumOwner == (pages.lastIndex to page)
    val secondaryProgress by animateFloatAsState(
        targetValue = when {
            revealingBase -> 0f
            rootBackGesture ->
                1f - (backState.gestureProgress / settings.maxBackProgress).coerceIn(0f, 1f)
            else -> 1f
        },
        animationSpec = if (rootBackGesture) snap()
            else tween(280, easing = FastOutSlowInEasing), label = "secondaryPlayerDock")
    val chromeHidden = shouldHideBottomChrome(pages, closingIndex)
    val materialChromeExit by animateFloatAsState(
        if (chromeHidden) 1f else 0f,
        if (lyricShareTransition.active && chromeHidden) snap() else tween(280, easing = FastOutSlowInEasing),
        label = "materialPreviewChromeExit",
    )
    val baseBlur by animateFloatAsState(when {
        revealingBase -> 0f
        rootBackGesture || (topEntry != null && pages.size == 1) -> gestureBlur
        else -> 8f
    }, animationSpec = if (!revealingBase && (rootBackGesture || (topEntry != null && pages.size == 1))) snap() else tween(220, easing = AuraNavigationEase))
    val rootLabels = listOf(tr("home", "首页"), tr("cloud", "云端"), tr("local", "本地"))
    val saveableTabs = rememberSaveableStateHolder()
    val atMiniPlayer by remember { derivedStateOf { playerExpansion <= .001f } }
    val playerTabsReady by remember { derivedStateOf { playerExpansion < .01f } }
    val rootTabsAvailable = pages.isEmpty() &&
        secondaryProgress < .01f && !playerOpen && playerTabsReady && bannerOverviewRequest == null
    val rootTabIds = if (model.cloudEnabled) listOf(0, 1, 2) else listOf(0, 2)
    val rootSlot = rootTabIds.indexOf(selected.intValue).coerceAtLeast(0)
    val rootMotion = remember(rootTabIds) {
        btm.m.auraplayer.ui.navigation.RootTabMotion(scope, rootSlot, rootTabIds.size)
    }
    val capsuleMotion = if (settings.navigation == "liquid_glass") rememberCapsuleScrollMotion() else null
    if (capsuleMotion != null) {
        LaunchedEffect(capsuleMotion, rootSlot) { capsuleMotion.reset() }
        LaunchedEffect(capsuleMotion, playerOpen || !atMiniPlayer) {
            capsuleMotion.holdForPlayer(playerOpen || !atMiniPlayer)
        }
    }
    var pullIndicatorSnapshot by remember { mutableStateOf(TwoStagePullIndicatorSnapshot()) }
    var pullPreviewBounds by remember { mutableStateOf<Rect?>(null) }
    val twoStagePullSearchHost = remember(phoneAppleSearch, rootTabsAvailable, activeSearchVisible, localSelectionMode) {
        TwoStagePullSearchHost(
            enabled = phoneAppleSearch && rootTabsAvailable && !activeSearchVisible && !localSelectionMode,
            overlayMounted = phoneAppleSearch && searchController.isMounted,
            onPreviewProgress = { progress -> if (phoneAppleSearch) searchController.updatePullPreview(progress) },
            onIndicatorSnapshot = { snapshot ->
                val current = pullIndicatorSnapshot
                // 活跃下拉/刷新态优先独占；静止态仅在无其他页面正在下拉时更新
                if (snapshot.active || !current.active || current.ownerId === snapshot.ownerId) {
                    pullIndicatorSnapshot = snapshot
                }
            },
            onClearOwner = { owner ->
                if (pullIndicatorSnapshot.ownerId === owner) {
                    pullIndicatorSnapshot = TwoStagePullIndicatorSnapshot()
                }
            },
            previewBoundsProvider = { pullPreviewBounds },
            onOpenSearch = { previewBounds -> if (phoneAppleSearch) searchController.openFromPullAnchor(previewBounds) },
        )
    }
    CompositionLocalProvider(LocalSeamlessNavigation provides seamless, LocalDialogBackdrop provides backdrop,
        LocalTwoStagePullSearch provides twoStagePullSearchHost,
        LocalLyricShareTransition provides lyricShareTransition,
        LocalTagEditorExitGuard provides tagEditorExitGuard,
        LocalBannerOverviewOpener provides { bannerOverviewRequest = it },
        LocalOpenTagEditor provides { song ->
            if (!BuildConfig.CLIO_CAR_EDITION) { playerOpen = false; closeSearch(); open(tagEditorRoute(song)) }
        },
        LocalSongActions provides { request -> songActions = request; songActionsOpen = true }) {
        // MIUIX PopupLayout(renderInRootScaffold=true) must be hosted outside recorded pages.
        Scaffold(containerColor = Color.Transparent) {
            val playerMorphVisible by remember { derivedStateOf { playerExpansion > .001f } }
            val bypassShellBackdropLayer = chromeHidden && activeSearchProgress <= .001f && bannerOverviewProgress <= .001f && !playerMorphVisible
            val usbHudBackdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
            var usbHudMounted by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(surface)
                    .onGloballyPositioned { coordinates ->
                        if (phoneAppleSearch) searchController.updateRootOrigin(coordinates.positionInWindow())
                    },
            ) {
                Box(Modifier.fillMaxSize().then(if (usbHudMounted) Modifier.layerBackdrop(usbHudBackdrop) else Modifier)) {
                // Record page content only; floating controls sample the currently visible page
                // without recording themselves back into their own glass backgrounds.
                // Pages that hide bottom chrome without active search/player blur bypass the extra
                // RenderNodeLayer so HWUI platform blur/blend views (e.g. About) sample behind directly.
                // Keep the transition BlurEffect on an outer graphicsLayer so per-frame blur updates
                // do not invalidate the inner layerBackdrop for floating glass controls.
                val pageBlurModifier = if (bypassShellBackdropLayer) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.fillMaxSize().graphicsLayer {
                        val reveal = if (landscapeHomeSplit) landscapePlayerShellReveal(playerExpansion)
                            else if (playerExpansion >= 1f) 0f else 1f
                        alpha = reveal
                        translationY = if (landscapeHomeSplit) (1f - reveal) * 10.dp.toPx() else 0f
                        // Read progress in the draw layer, without recomposing the whole page stack
                        // for each spring/gesture frame. Clamp keeps the screen edges filled.
                        val currentSearchBlur = (if (phoneAppleSearch) searchController.visualBackdropProgress else searchProgress).coerceIn(0f, 1f)
                        val radius = ((currentSearchBlur * 14f + bannerOverviewProgress * 18f).dp + playerTransitionBlurRadius(miniBlurRadius, playerExpansion)).toPx()
                        renderEffect = if (reveal > 0f && radius > .01f) BlurEffect(radius, radius, TileMode.Clamp) else null
                    }
                }
                val pageBackdropModifier = if (bypassShellBackdropLayer) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.fillMaxSize().layerBackdrop(backdrop)
                }
                Box(pageBlurModifier) {
                Box(pageBackdropModifier) {
                Box(
                    Modifier.fillMaxSize()
                        .then(landscapeContentOffset)
                        .blur(baseBlur.dp)
                        .then(if (capsuleMotion != null && rootTabsAvailable && !activeSearchVisible && !localSelectionMode) {
                            Modifier.observeCapsuleScroll(capsuleMotion)
                        } else Modifier),
                ) {
                    btm.m.auraplayer.ui.navigation.RootTabPages(rootMotion, rootSlot, forwardDirection, surface) { slot ->
                        val tab = rootTabIds[slot]
                        saveableTabs.SaveableStateProvider(tab) {
                            val cloudHomePager = if (tab == 0) {
                                rememberPagerState(
                                    initialPage = if (settings.homeSplitSource == "qq") 1 else 0,
                                    pageCount = { 2 },
                                )
                            } else {
                                null
                            }
                            val cloudHubPager = if (tab == 1) {
                                rememberPagerState(
                                    initialPage = when (settings.cloudSource) {
                                        "netease" -> 1
                                        "qq" -> 2
                                        else -> 0
                                    },
                                    pageCount = { 3 },
                                )
                            } else {
                                null
                            }
                            val localLibraryPager = if (tab == 2) {
                                rememberPagerState(pageCount = { 4 })
                            } else {
                                null
                            }
                            if (landscapeHomeSplit) {
                                val railPager = cloudHomePager ?: cloudHubPager ?: localLibraryPager
                                if (railPager != null) DisposableEffect(tab, railPager) {
                                    railPagers[tab] = railPager
                                    onDispose {
                                        if (railPagers[tab] === railPager) railPagers.remove(tab)
                                    }
                                }
                            }
                            val cloudHomePage = cloudHomePager?.currentPage ?: 0
                            val activeHomeTarget = when {
                                tab != 0 -> null
                                settings.cloudDisabled || settings.homeContent == "local" -> btm.m.auraplayer.data.HomeBannerTarget.LOCAL
                                settings.homeContent == "netease" -> btm.m.auraplayer.data.HomeBannerTarget.NETEASE
                                settings.homeContent == "qq" -> btm.m.auraplayer.data.HomeBannerTarget.QQ
                                settings.homeContent == "split" && cloudHomePage == 1 -> btm.m.auraplayer.data.HomeBannerTarget.QQ
                                else -> btm.m.auraplayer.data.HomeBannerTarget.NETEASE
                            }
                            LaunchedEffect(cloudHomePager) {
                                val pager = cloudHomePager ?: return@LaunchedEffect
                                snapshotFlow { pager.settledPage }.collect { page ->
                                    val current = model.settings.value
                                    if (current.cloudDisabled || current.homeContent != "split") return@collect
                                    val content = if (page == 1) "qq" else "netease"
                                    if (current.homeSplitSource != content) {
                                        model.updateSettings { it.copy(homeSplitSource = content) }
                                    }
                                }
                            }
                            LaunchedEffect(cloudHomePager, settings.homeSplitSource, settings.homeContent, settings.cloudDisabled) {
                                val pager = cloudHomePager ?: return@LaunchedEffect
                                if (settings.cloudDisabled || settings.homeContent != "split") return@LaunchedEffect
                                val target = if (settings.homeSplitSource == "qq") 1 else 0
                                if (!pager.isScrollInProgress && pager.currentPage != target) {
                                    pager.animateScrollToPage(target, animationSpec = TabPagerSpring)
                                }
                            }
                            val activeBannerConfig = activeHomeTarget?.let { settings.bannerConfig(it) }
                            val activeStyleConfig = activeBannerConfig?.let { it.styleConfig(it.style) }
                            val activeBannerStyle = activeBannerConfig?.style
                            val immersiveHomeBanner = activeBannerStyle == btm.m.auraplayer.data.LocalBannerStyle.IMMERSIVE ||
                                activeBannerStyle == btm.m.auraplayer.data.LocalBannerStyle.IMMERSIVE_GLASS
                            val coloredHomeBg = immersiveHomeBanner && activeStyleConfig != null &&
                                activeStyleConfig.backgroundStyle != btm.m.auraplayer.data.HomeBackgroundStyle.DEFAULT
                            val homeBannerTheme = if (coloredHomeBg && activeBannerConfig != null) {
                                rememberHomeBannerTheme(activeBannerConfig.imagePath)
                            } else {
                                null
                            }
                            val localSongs = if (tab == 2) model.sortedSongs else emptyList()
                            val selectedLocalSongs = remember(localSongs, localSelectedKeys) {
                                if (localSelectedKeys.isEmpty()) emptyList() else localSongs.filter { it.key in localSelectedKeys }
                            }
                            val localToolbarBottomPadding = settings.navigationOffsetDp.coerceAtLeast(0).dp +
                                PlayerNavigationGeometry.barHeight +
                                PlayerNavigationGeometry.bottomSpacing +
                                12.dp +
                                if (model.current != null) {
                                    PlayerNavigationGeometry.miniHeight + PlayerNavigationGeometry.miniGap
                                } else {
                                    0.dp
                                }
                            Box(Modifier.fillMaxSize()) {
                                AppPage(
                                    // 横屏：标识、分栏切换、分类标签都搬到左侧栏了，页面自身不再画顶栏。
                                    showTopBar = !landscapeHomeSplit,
                                    title = if (immersiveHomeBanner) "" else if (tab == 0) "Clio Player" else rootLabels[tab],
                                    showLargeTitle = !immersiveHomeBanner && !landscapeHomeSplit,
                                    topBarTint = homeBannerTheme?.topBarTint,
                                    useLegacyTopBarBackdrop = false,
                                    pageBackground = if (coloredHomeBg && homeBannerTheme != null && activeBannerConfig != null && activeStyleConfig != null) {
                                        {
                                            HomeBannerPageBackground(
                                                bannerUri = activeBannerConfig.imagePath,
                                                styleConfig = activeStyleConfig,
                                                theme = homeBannerTheme,
                                                modifier = Modifier.matchParentSize(),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    actions = {
                                        if (landscapeHomeSplit) Unit
                                        else if (tab == 0) GlassToolbarIconButton(MiuixIcons.Regular.Settings, tr("settings", "设置")) { open("settings") }
                                        else if (tab == 2) SongsToolbarMenu(model) {
                                            localSelectionMode = true
                                            localSelectedKeys = emptySet()
                                        }
                                    },
                                    header = {
                                        if (landscapeHomeSplit) Unit
                                        else if (tab == 0 && cloudHomePager != null &&
                                            !settings.cloudDisabled && settings.homeContent == "split"
                                        ) {
                                            SoftGlassHeaderTabs(
                                                tabs = listOf(
                                                    tr("netease", "网易云音乐"),
                                                    tr("qq_music", "QQ音乐"),
                                                ),
                                                selected = cloudHomePager.settledPage,
                                                pager = cloudHomePager,
                                                onSelected = { index ->
                                                    scope.launch { cloudHomePager.animateScrollToPage(index, animationSpec = TabPagerSpring) }
                                                },
                                            )
                                        } else if (tab == 1 && cloudHubPager != null) {
                                            SoftGlassHeaderTabs(
                                                tabs = listOf(
                                                    tr("cloud_general_section", "通用"),
                                                    tr("netease", "网易云音乐"),
                                                    tr("qq_music", "QQ音乐"),
                                                ),
                                                selected = cloudHubPager.settledPage,
                                                pager = cloudHubPager,
                                                onSelected = { index ->
                                                    scope.launch { cloudHubPager.animateScrollToPage(index, animationSpec = TabPagerSpring) }
                                                },
                                            )
                                        } else if (tab == 2 && localLibraryPager != null) {
                                            SoftGlassHeaderTabs(
                                                tabs = listOf(
                                                    tr("songs", "单曲"),
                                                    tr("albums", "专辑"),
                                                    tr("artists", "艺术家"),
                                                    tr("local_playlists_tab", "歌单列表"),
                                                ),
                                                selected = localLibraryPager.settledPage,
                                                pager = localLibraryPager,
                                                onSelected = { index ->
                                                    scope.launch { localLibraryPager.animateScrollToPage(index, animationSpec = TabPagerSpring) }
                                                },
                                            )
                                        }
                                    },
                                    floatingToolbarPosition = ToolbarPosition.BottomCenter,
                                    floatingToolbar = {
                                        if (tab == 2) {
                                            SongMultiSelectFloatingToolbar(
                                                visible = localSelectionMode,
                                                hasTracks = localSongs.isNotEmpty(),
                                                selectedCount = selectedLocalSongs.size,
                                                showDownload = false,
                                                downloadEnabled = false,
                                                showDelete = true,
                                                deleteAsHide = true,
                                                busy = false,
                                                bottomPadding = localToolbarBottomPadding,
                                                onSelectAll = {
                                                    val allKeys = localSongs.mapTo(linkedSetOf()) { it.key }
                                                    val allSelected = allKeys.isNotEmpty() && allKeys.all { it in localSelectedKeys }
                                                    localSelectedKeys = if (allSelected) emptySet() else allKeys
                                                },
                                                onDownload = {},
                                                onDelete = { localConfirmDelete = true },
                                                onAddToQueue = {
                                                    if (model.enqueueAll(selectedLocalSongs)) {
                                                        Toast.makeText(
                                                            context,
                                                            tr("added_to_queue_count", "已添加 %d 首歌曲到播放队列").format(selectedLocalSongs.size),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                        localSelectionMode = false
                                                        localSelectedKeys = emptySet()
                                                    }
                                                },
                                                onAddToPlaylist = {
                                                    localPlaylistSheetMounted = true
                                                    localPlaylistSheetOpen = true
                                                },
                                                onClose = {
                                                    localSelectionMode = false
                                                    localSelectedKeys = emptySet()
                                                },
                                            )
                                        }
                                    },
                                ) { padding, _ ->
                                    val chromeSpace = if (model.current != null) 184 else 112
                                    val rootExtraTop = if (phoneAppleSearch && !landscapeHomeSplit) 14.dp else 4.dp
                                    val contentPadding = auraContentPadding(padding, chromeSpace + settings.navigationOffsetDp.coerceAtLeast(0), extraTop = rootExtraTop)
                                    val homeContentPadding = if (immersiveHomeBanner) {
                                        PaddingValues(bottom = contentPadding.calculateBottomPadding())
                                    } else {
                                        contentPadding
                                    }
                                    val immersiveTop = if (immersiveHomeBanner) padding.calculateTopPadding() else 0.dp
                                    val tabIsActive = selected.intValue == tab
                                    CompositionLocalProvider(LocalTwoStagePullPageActive provides tabIsActive) {
                                    when (tab) {
                                        0 -> when {
                                            settings.cloudDisabled || settings.homeContent == "local" || cloudHomePager == null -> HomePage(
                                                model = model,
                                                padding = homeContentPadding,
                                                requestPermission = requestPermission,
                                                immersiveTopPadding = immersiveTop,
                                            )
                                            settings.homeContent == "netease" -> CloudHomePage(
                                                model = model,
                                                padding = homeContentPadding,
                                                login = { open("login") },
                                                onRecommended = { open("cloud_recommended") },
                                                onCharts = { open("cloud_charts") },
                                                immersiveTopPadding = immersiveTop,
                                                onReport = { open("cloud_report") },
                                            )
                                            settings.homeContent == "qq" -> QqHomePage(model, homeContentPadding, { open("qq_login") }, immersiveTop)
                                            else -> HorizontalPager(
                                                state = cloudHomePager,
                                                flingBehavior = PagerDefaults.flingBehavior(cloudHomePager, snapAnimationSpec = TabPagerSpring),
                                                modifier = Modifier.fillMaxSize(),
                                                key = { it },
                                            ) { page ->
                                                CompositionLocalProvider(
                                                    LocalTwoStagePullPageActive provides (tabIsActive && page == cloudHomePager.currentPage),
                                                ) {
                                                    if (page == 0) {
                                                        CloudHomePage(
                                                            model = model,
                                                            padding = homeContentPadding,
                                                            login = { open("login") },
                                                            onRecommended = { open("cloud_recommended") },
                                                            onCharts = { open("cloud_charts") },
                                                            immersiveTopPadding = immersiveTop,
                                                            onReport = { open("cloud_report") },
                                                        )
                                                    } else {
                                                        QqHomePage(model, homeContentPadding, { open("qq_login") }, immersiveTop)
                                                    }
                                                }
                                            }
                                        }
                                        1 -> if (cloudHubPager != null) {
                                            CloudHubPage(
                                                model = model,
                                                padding = contentPadding,
                                                pager = cloudHubPager,
                                                login = { open("login") },
                                                loginQq = { open("qq_login") },
                                                openFollows = { open("cloud_follows") },
                                                openLibrary = { kind -> open("cloud_library:$kind") },
                                                openReport = { open("cloud_report") },
                                                showShortcuts = !landscapeHomeSplit,
                                            )
                                        }
                                        2 -> if (localLibraryPager != null) {
                                            LocalLibraryPage(
                                                model = model,
                                                padding = contentPadding,
                                                pager = localLibraryPager,
                                                selectionMode = localSelectionMode,
                                                selectedKeys = localSelectedKeys,
                                                onEnterSelection = { song ->
                                                    localSelectionMode = true
                                                    localSelectedKeys = localSelectedKeys + song.key
                                                },
                                                onToggleSelect = { song ->
                                                    localSelectedKeys = if (song.key in localSelectedKeys) {
                                                        localSelectedKeys - song.key
                                                    } else {
                                                        localSelectedKeys + song.key
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }
                }
                if (landscapeAmbient) {
                    // 根容器级别的一层背景：从左侧栏一直铺到右栏，详情页与首页内容都盖在它上面。
                    LandscapeDetailAmbientBackground(
                        route = topRoute,
                        collection = visibleCollection,
                        nowPlayingConfig = nowPlayingConfig,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (landscapeHomeSplit) {
                    val railTab = selected.intValue
                    val railPager = railPagers[railTab]
                    LandscapeSideRail(
                        model = model,
                        selectedTab = railTab,
                        onSettings = { open("settings") },
                        onSearch = openSearch,
                        onSearchAnchorBounds = if (phoneAppleSearch) searchController::updateAnchorBounds else null,
                        pager = railPager,
                        onPage = { index ->
                            if (railPager != null) scope.launch { railPager.animateScrollToPage(index, animationSpec = TabPagerSpring) }
                        },
                        open = open,
                        ambient = landscapeAmbient,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(landscapePanelWidth)
                            .fillMaxHeight()
                            // 底部留到 24dp：导航胶囊自身贴底后的视觉底边就在这条线上（实测）。
                            .padding(start = railStart, top = maxOf(12.dp, carInsets?.calculateTopPadding() ?: 0.dp),
                                bottom = maxOf(24.dp, carInsets?.calculateBottomPadding() ?: 0.dp))
                            .graphicsLayer {
                                val reveal = landscapePlayerShellReveal(playerExpansion)
                                alpha = reveal
                                translationY = (1f - reveal) * 10.dp.toPx()
                            },
                    )
                }
                CompositionLocalProvider(LocalLandscapeAmbientBackground provides landscapeAmbient) {
                pages.forEachIndexed { index, stackPage ->
                    key(index, stackPage) {
                        val entry = remember { seamless.entries[index] }
                        val isTop = index == pages.lastIndex
                        val revealing = isTop || closingIndex == index + 1
                        val coveredBlur by animateFloatAsState(when {
                            revealing -> 0f
                            index == pages.lastIndex - 1 && (backState.isSwiping || topEntry != null) -> gestureBlur
                            else -> 8f
                        }, animationSpec = if (!revealing && index == pages.lastIndex - 1 && (backState.isSwiping || topEntry != null)) snap() else tween(220, easing = AuraNavigationEase))
                        val visible = remember { MutableTransitionState(false).apply { targetState = true } }
                        DisposableEffect(visible) {
                            val identity = index to stackPage
                            pageVisibility[identity] = visible
                            onDispose { if (pageVisibility[identity] === visible) pageVisibility.remove(identity) }
                        }
                        val seamlessLyricEntry = stackPage == "lyricShare" && lyricShareTransition.active
                        AnimatedVisibility(visibleState = visible,
                            enter = if (entry != null || seamlessLyricEntry) EnterTransition.None else slideInHorizontally(tween(238, easing = AuraNavigationEase)) { forwardDirection * it / 7 } + fadeIn(tween(168)) + scaleIn(tween(238), initialScale = .985f),
                            exit = if (entry != null) ExitTransition.None else slideOutHorizontally(tween(196, easing = AuraNavigationEase)) { exitDirection * it / 3 } + fadeOut(tween(146)) + scaleOut(tween(196), targetScale = .975f),
                            modifier = Modifier.fillMaxSize()) {
                            val transitionBlur by transition.animateFloat(transitionSpec = { tween(196, easing = AuraNavigationEase) }) { state ->
                                if (entry != null || seamlessLyricEntry || state == EnterExitState.Visible) 0f else 8f
                            }
                            // 横屏：详情页也在右侧渲染，左侧栏保持常驻。
                            Box(Modifier.fillMaxSize()
                                .then(landscapeContentOffset)
                                .blur((coveredBlur + transitionBlur).dp).then(
                                if (isTop && entry == null && momentumOwner == (index to stackPage)) Modifier.momentumBackTransform(backState) else Modifier)) {
                                SeamlessPageFrame(entry) {
                                    DetailPage(stackPage, model, if (isTop) ({ dismissPage(forwardDirection) }) else ({}), open,
                                        isActive = isTop && closingIndex != index, onEnterOobe = onEnterOobe,
                                        landscapePaneWidth = if (landscapeHomeSplit) LocalAuraLayout.current.width.dp - landscapePanelWidth else null)
                                }
                            }
                        }
                    }
                }
                }
                }
                }
                if (!phoneAppleSearch && searchVisible) {
                    CompositionLocalProvider(LocalToolbarBackdrop provides backdrop) {
                        val results = model.searchHits.map { hit -> HomeSearchResult(hit.key, hit.title,
                            hit.subtitle, searchCategoryLabel(hit.kind), artwork = hit.artwork,
                            showVipBadge = hit.song?.shouldShowVipBadge(settings) == true,
                            requiresService = false, category = hit.kind, onClick = {
                                model.openSearchHit(hit)
                                if (hit.kind in listOf(btm.m.auraplayer.data.SearchCategory.ALBUM, btm.m.auraplayer.data.SearchCategory.ARTIST, btm.m.auraplayer.data.SearchCategory.BLOG)) searchOpen = false
                            },
                            onMore = hit.song?.takeIf {
                                hit.kind == btm.m.auraplayer.data.SearchCategory.SONG ||
                                    hit.kind == btm.m.auraplayer.data.SearchCategory.LYRICS
                            }?.let { song ->
                                {
                                    songActions = SongActionRequest(song, backdrop)
                                    songActionsOpen = true
                                }
                            }) }.toMutableList()
                        if (model.searchHasMore) results += HomeSearchResult("more", tr("load_more", "加载更多"), "", "", requiresService = false, onClick = model::loadMoreSearch)
                        val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        val chromeInset = navInset + settings.navigationOffsetDp.dp +
                            PlayerNavigationGeometry.topInset(secondaryProgress, playerSong != null)
                        val searchFilters = SearchFilterSelection(
                            cloud = model.searchCloud,
                            category = model.searchCategory,
                            sourceIndex = if (model.searchCloud) SearchCloudSources.indexOf(settings.cloudSearchSource).coerceAtLeast(0) else 0,
                        )
                        HomeSearchOverlay(searchOpen, navigationStyle = settings.navigation, bottomChromeInset = chromeInset,
                            query = model.searchQuery, onQueryChange = model::search, results = results, searching = model.searching,
                            filters = searchFilters, filterContent = { SearchFilters(model, searchFilters) },
                            enabled = true, onDismiss = { searchOpen = false }, onClosed = { searchVisible = false; searchProgress = 0f }, onProgress = { searchProgress = it })
                    }
                }
                val bottomBar: @Composable BoxScope.() -> Unit = {
                    AuraBottomBar(selected, model, backdrop, Modifier.align(Alignment.BottomCenter).graphicsLayer {
                        val playerHide = ((playerExpansion - 0.08f) / 0.42f).coerceIn(0f, 1f)
                        val reveal = if (landscapeHomeSplit) {
                            landscapePlayerShellReveal(playerExpansion)
                        } else if (capsuleMotion != null) {
                            capsuleChromeReveal(playerExpansion)
                        } else {
                            1f - playerHide
                        }
                        alpha = reveal * (1f - bannerOverviewProgress * 0.45f)
                        translationY = if (landscapeHomeSplit) {
                            (1f - reveal) * 10.dp.toPx()
                        } else if (capsuleMotion != null) {
                            (1f - reveal) * 16.dp.toPx()
                        } else {
                            0f
                        }
                        val radius = (bannerOverviewProgress * 18f).dp.toPx()
                        renderEffect = if (playerHide < 1f && radius > .01f) BlurEffect(radius, radius, TileMode.Clamp) else null
                    }.drawWithContent {
                        val show = if (landscapeHomeSplit) {
                            landscapePlayerShellReveal(playerExpansion) > 0f
                        } else if (capsuleMotion != null) {
                            capsuleChromeReveal(playerExpansion) > 0f
                        } else {
                            playerExpansion < 0.50f || bannerOverviewProgress > .001f
                        }
                        if (show) drawContent()
                    },
                    searchProgress = activeSearchProgress,
                    secondaryProgress = secondaryProgress,
                    onSearch = toggleSearch,
                    searchButtonHidden = phoneAppleSearch && searchController.isMounted,
                    searchButtonPreHide = if (phoneAppleSearch) searchController.pullPreviewProgress else 0f,
                    onSearchAnchorBounds = if (phoneAppleSearch) searchController::updateAnchorBounds else null,
                    searchExitProgress = materialChromeExit,
                    landscapeWidth = landscapeBarWidth,
                    landscapeEndInset = landscapeChromeEnd,
                    landscapeBottomInset = landscapeChromeBottom ?: 0.dp,
                    tabsEnabled = rootTabsAvailable && (!phoneAppleSearch || !searchController.isMounted),
                    rootMotion = rootMotion,
                    capsuleMotion = capsuleMotion,
                    capsuleHasMini = playerSong != null,
                    capsuleSearchEnabled = !playerOpen && atMiniPlayer && (!phoneAppleSearch || !searchController.isMounted),
                    onTabSelected = { tab ->
                        closeSearch()
                        rootMotion.settle(rootTabIds.indexOf(tab))
                        selected.intValue = tab
                    })
                }
                if (landscapeHomeSplit) {
                    // 始终参与布局：收起手势进行中 playerOpen 仍为 true，若此时才挂载底栏，
                    // 会拖到手势结束才出现，重新产生「硬弹出」。alpha/绘制门控负责隐藏。
                    Box(Modifier.fillMaxSize().then(landscapeContentOffset), content = bottomBar)
                } else {
                    bottomBar()
                }
                if (phoneAppleSearch) {
                    TwoStagePullIndicatorOverlay(
                        snapshot = pullIndicatorSnapshot,
                        backdrop = if (bypassShellBackdropLayer) null else backdrop,
                        navigationStyle = settings.navigation,
                        overlayMounted = searchController.isMounted,
                        allowRestingHint = rootTabsAvailable && !localSelectionMode && !landscapeHomeSplit,
                        onSearchPreviewBounds = { bounds -> pullPreviewBounds = bounds },
                        modifier = Modifier.fillMaxSize().zIndex(9f),
                    )
                }
                val searchOverlayBackdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
                var searchImeVisible by remember { mutableStateOf(false) }
                var searchMiniVisibleBeforeClose by remember { mutableStateOf(false) }
                LaunchedEffect(phoneAppleSearch, searchController.isMounted) {
                    if (!phoneAppleSearch || !searchController.isMounted) {
                        searchImeVisible = false
                        searchMiniVisibleBeforeClose = false
                    }
                }
                if (phoneAppleSearch && searchController.isMounted) {
                    SearchImeVisibilityObserver { visible ->
                        searchImeVisible = visible
                    }
                    LaunchedEffect(searchController.isExpanded, searchImeVisible) {
                        if (searchController.isExpanded) {
                            searchMiniVisibleBeforeClose = !searchImeVisible && searchController.progress >= 0.85f
                        }
                    }
                    // 搜索浮层固定置于折叠态主页迷你底栏（zIndex=1f）之上、搜索态底部黄金停靠迷你底栏（zIndex=12f）
                    // 与全屏播放页（zIndex=20f）之下，并记录自身 backdrop 供搜索页内迷你底栏实时折射搜索列表。
                    Box(Modifier.fillMaxSize().zIndex(10f).layerBackdrop(searchOverlayBackdrop)) {
                    CompositionLocalProvider(LocalToolbarBackdrop provides backdrop) {
                        val results = model.searchHits.map { hit ->
                            HomeSearchResult(
                                key = hit.key,
                                title = hit.title,
                                description = hit.subtitle,
                                scopes = searchCategoryLabel(hit.kind),
                                artwork = hit.artwork,
                                showVipBadge = hit.song?.shouldShowVipBadge(settings) == true,
                                requiresService = false,
                                category = hit.kind,
                                songKey = hit.song?.key,
                                onClick = {
                                    if (model.searchQuery.isNotBlank()) model.recordSearchHistory(model.searchQuery)
                                    model.openSearchHit(hit)
                                    if (hit.kind in listOf(
                                            btm.m.auraplayer.data.SearchCategory.ALBUM,
                                            btm.m.auraplayer.data.SearchCategory.ARTIST,
                                            btm.m.auraplayer.data.SearchCategory.BLOG,
                                        )
                                    ) {
                                        searchController.close()
                                    }
                                },
                                onMore = hit.song?.takeIf {
                                    hit.kind == btm.m.auraplayer.data.SearchCategory.SONG ||
                                        hit.kind == btm.m.auraplayer.data.SearchCategory.LYRICS
                                }?.let { song ->
                                    {
                                        songActions = SongActionRequest(song, backdrop)
                                        songActionsOpen = true
                                    }
                                },
                            )
                        }
                        val searchFilters = SearchFilterSelection(
                            cloud = model.searchCloud,
                            category = model.searchCategory,
                            sourceIndex = if (model.searchCloud) SearchCloudSources.indexOf(settings.cloudSearchSource).coerceAtLeast(0) else 0,
                        )
                        val cloudLibRevision = model.app.cloudLibrary.revision
                        val localHistoryRevision = model.history.revision
                        val quickShortcuts = remember(model.searchCloud, cloudLibRevision, localHistoryRevision, model.sortedSongs) {
                            if (model.searchCloud) {
                                val recentCloud = model.app.cloudLibrary.recentSongs(limit = 4)
                                recentCloud.mapIndexed { idx, song ->
                                    SearchQuickShortcut(
                                        key = "cloud_recent:${song.key}",
                                        title = song.title,
                                        subtitle = song.artist,
                                        artwork = song.artwork,
                                        onClick = { model.play(recentCloud, idx) },
                                    )
                                }
                            } else {
                                val lastPlayed = model.history.playbackStatsSnapshot().lastPlayed
                                val recentLocal = model.sortedSongs
                                    .filter { (lastPlayed[it.key] ?: 0L) > 0L }
                                    .sortedByDescending { lastPlayed[it.key] ?: 0L }
                                    .take(4)
                                recentLocal.mapIndexed { idx, song ->
                                    SearchQuickShortcut(
                                        key = "local_recent:${song.key}",
                                        title = song.title,
                                        subtitle = song.artist,
                                        artwork = song.artwork,
                                        onClick = { model.play(recentLocal, idx) },
                                    )
                                }
                            }
                        }
                        val localLibrarySummary = remember(model.songs) {
                            val songCount = model.songs.size
                            val albumCount = model.songs.mapTo(HashSet()) { "${it.volume}:${it.albumId}:${it.album}" }.size
                            val artistCount = model.songs.mapTo(HashSet()) { "${it.volume}:${it.artistId}:${it.artist}" }.size
                            tr("search_local_library_stats", "共 %d 首单曲 · %d 张专辑 · %d 位艺术家")
                                .format(songCount, albumCount, artistCount)
                        }
                        PhoneAppleMusicSearchOverlay(
                            controller = searchController,
                            navigationStyle = settings.navigation,
                            cloudEnabled = model.cloudEnabled,
                            query = model.searchQuery,
                            onQueryChange = model::search,
                            onSubmitQuery = model::submitSearchNow,
                            results = results,
                            searching = model.searching,
                            loadingMore = model.searchLoadingMore,
                            hasMore = model.searchHasMore,
                            onLoadMore = model::loadMoreSearch,
                            searchError = model.searchError,
                            onRetry = model::retrySearch,
                            filters = searchFilters,
                            onScopeChange = { cloud ->
                                if (cloud != model.searchCloud) model.changeSearchScope(cloud)
                            },
                            onCategoryChange = { category ->
                                if (category != model.searchCategory) model.changeSearchCategory(category)
                            },
                            onCloudSourceChange = { index ->
                                val source = SearchCloudSources.getOrNull(index) ?: return@PhoneAppleMusicSearchOverlay
                                if (source != settings.cloudSearchSource) {
                                    model.updateSettings { it.copy(cloudSearchSource = source) }
                                }
                            },
                            history = model.searchHistory,
                            onSelectHistory = model::submitSearchNow,
                            onRemoveHistory = model::removeSearchHistory,
                            onClearHistory = model::clearSearchHistory,
                            localSongs = model.songs,
                            quickShortcuts = quickShortcuts,
                            localLibrarySummary = localLibrarySummary,
                            currentPlayingKey = model.current?.key,
                            isPlaybackActive = model.playbackRequested,
                            hasMiniPlayer = playerSong != null,
                            miniBottomExtraInset = settings.navigationOffsetDp.coerceAtLeast(0).dp,
                            backEnabled = !playerOpen && playerExpansion <= .001f,
                            onDismiss = searchController::close,
                        )
                    }
                    }
                }
                // 手机版搜索全生命周期迷你播放底栏协调：
                // - 展开飞行期与软键盘弹出态自动避让（zIndex=1f 绝不压盖飞行胶囊、绝不顶在键盘上打架）；
                // - 搜索页落位且键盘收起时以 1:1 真液态玻璃稳稳停靠在屏幕底部黄金位（zIndex=12f 实时折射搜索列表）；
                // - 全屏播放页展开（playerOpen / playerExpansion > 0）时自动升至 zIndex=20f 盖于顶层，收起后原样回到搜索结果页。
                val rawSearchMiniState = if (phoneAppleSearch) {
                    resolveSearchMiniPlayerState(
                        visualProgress = searchController.visualBackdropProgress,
                        searchMounted = searchController.isMounted,
                        searchExpanded = searchController.isExpanded,
                        imeVisible = searchImeVisible,
                        wasVisibleBeforeClose = searchMiniVisibleBeforeClose,
                        pullPreviewProgress = searchController.pullPreviewProgress,
                    )
                } else {
                    SearchMiniPlayerState(hideProgress = 0f, dockProgress = 0f, aboveSearchOverlay = false)
                }
                val smoothSearchMiniHide by animateFloatAsState(
                    targetValue = rawSearchMiniState.hideProgress,
                    animationSpec = if (phoneAppleSearch && searchController.isExpanded && searchController.progress >= 0.90f) {
                        tween(durationMillis = if (rawSearchMiniState.hideProgress < 0.5f) 240 else 160, easing = FastOutSlowInEasing)
                    } else {
                        snap()
                    },
                    label = "searchMiniHideSmooth",
                )
                val playerAboveSearchOverlay = phoneAppleSearch && rawSearchMiniState.aboveSearchOverlay && smoothSearchMiniHide < 0.98f
                val playerZIndex = when {
                    playerOpen || playerExpansion > .001f -> 20f
                    playerAboveSearchOverlay -> 12f
                    else -> 1f
                }
                val activePlayerBackdrop = if (playerAboveSearchOverlay) searchOverlayBackdrop else backdrop
                Box(
                    // 不要在这里做每帧变化的 padding/layout：PlayerHost 根节点是 BoxWithConstraints，
                    // 任何尺寸变化都会触发一次重新测量，拖拽时明显掉帧。
                    // 横屏的左偏移现在交给 PlayerHost 内部的 miniInset 处理，这里保持零成本。
                    Modifier.fillMaxSize()
                        .zIndex(playerZIndex)
                        .graphicsLayer {
                            val radius = (bannerOverviewProgress * 18f).dp.toPx()
                            renderEffect = if (radius > .01f) BlurEffect(radius, radius, TileMode.Clamp) else null
                            alpha = 1f - bannerOverviewProgress * 0.35f
                        },
                ) {
                    btm.m.auraplayer.ui.player.PlayerHost(model, activePlayerBackdrop, song = playerSong,
                        landscapeMiniWidth = landscapeBarWidth,
                        capsuleMotion = capsuleMotion,
                        capsuleTabCount = rootTabIds.size,
                        landscapeEndInset = landscapeChromeEnd,
                        miniInset = if (landscapeHomeSplit) landscapePanelWidth else 0.dp,
                        miniBottomAlign = landscapeChromeBottom,
                        secondaryProgress = secondaryProgress,
                        chromeExitProgress = materialChromeExit,
                        searchHideProgress = smoothSearchMiniHide,
                        searchDockProgress = if (phoneAppleSearch) rawSearchMiniState.dockProgress else 0f,
                        restoreLyricsRequest = restoreLyricsRequest,
                        onExpansionProgress = { playerExpansion = it },
                        open = playerOpen, onOpenChange = { opened ->
                            if (opened) {
                                // 手机版搜索结果页内展开全屏播放页时保留搜索状态，收起播放页后稳稳回到原搜索结果页
                                if (!phoneAppleSearch) closeSearch()
                                capsuleMotion?.holdForPlayer(true)
                            }
                            playerOpen = opened
                        }, openPage = openFromPlayer)
                }
                bannerOverviewRequest?.let { request ->
                    BannerOverviewOverlay(
                        request = request,
                        onProgress = { bannerOverviewProgress = it },
                        onClosed = {
                            bannerOverviewRequest = null
                            bannerOverviewProgress = 0f
                        },
                    )
                }
                PresetChangeGuard(model.app.effects)
                UpdateAvailableDialog(
                    show = pendingUpdate != null,
                    currentVersion = BuildConfig.VERSION_NAME,
                    latestVersion = pendingUpdate?.versionName.orEmpty(),
                    onDismiss = {
                        pendingUpdate = null
                        AppUpdateManager.startupUpdatePending = null
                    },
                    onViewUpdate = {
                        pendingUpdate = null
                        AppUpdateManager.startupUpdatePending = null
                        open("software_update")
                    },
                )
                WindowDialog(model.error != null, title = tr("notice", "提示"), summary = model.error, onDismissRequest = model::dismissError) {
                    GlassDialogButton(model::dismissError, Modifier.fillMaxWidth()) { Text(tr("ok", "确定")) }
                }
                songActions?.let { request -> key(request.song.key) {
                    CompositionLocalProvider(LocalDialogBackdrop provides (request.backdrop ?: backdrop)) {
                        SongActionsSheet(model, request, songActionsOpen, dismiss = { songActionsOpen = false },
                            onDismissFinished = { if (!songActionsOpen) songActions = null },
                            openPage = open)
                    }
                } }
                if (!BuildConfig.CLIO_CAR_EDITION) {
                    val statusLyricConfig by model.app.statusLyric.state.collectAsState()
                    LaunchedEffect(
                        model.current?.key,
                        model.lyrics,
                        statusLyricConfig,
                        model.showTranslation,
                        model.playbackRequested,
                    ) {
                        model.syncSystemStatusLyric(statusLyricConfig)
                    }
                }
                val activeLocalSelectedSongs = remember(model.sortedSongs, localSelectedKeys) {
                    model.sortedSongs.filter { it.key in localSelectedKeys }
                }
                BatchDeleteConfirmDialog(
                    show = localConfirmDelete && activeLocalSelectedSongs.isNotEmpty(),
                    title = tr("batch_block_songs_title", "屏蔽选中的 %d 首歌曲？").format(activeLocalSelectedSongs.size),
                    summary = tr(
                        "batch_block_songs_summary",
                        "屏蔽后这些歌曲将不会在本地音乐库中显示，你可以在“设置 - 音频 - 扫描 - 已屏蔽的歌曲”中随时取消屏蔽。",
                    ),
                    confirmLabel = tr("block_song_confirm_action", "屏蔽"),
                    onDismiss = { localConfirmDelete = false },
                    onConfirm = {
                        model.blockSongs(activeLocalSelectedSongs)
                        localConfirmDelete = false
                        localSelectionMode = false
                        localSelectedKeys = emptySet()
                    },
                )
                if (localPlaylistSheetMounted) {
                    CompositionLocalProvider(LocalDialogBackdrop provides backdrop) {
                        BatchPlaylistPickerSheet(
                            model = model,
                            songs = activeLocalSelectedSongs,
                            show = localPlaylistSheetOpen,
                            backdrop = backdrop,
                            dismiss = { localPlaylistSheetOpen = false },
                            onDismissFinished = { if (!localPlaylistSheetOpen) localPlaylistSheetMounted = false },
                            onCompleted = {
                                localSelectionMode = false
                                localSelectedKeys = emptySet()
                            },
                        )
                    }
                }
                }
                IosUsbVolumeHud(
                    effects = model.app.effects,
                    backdrop = usbHudBackdrop,
                    navigationStylePreference = settings.navigation,
                    onMountedChange = { usbHudMounted = it },
                )
                if (!BuildConfig.CLIO_CAR_EDITION) {
                    ColdStartShaderPrewarmer()
                    CutoutRingPlaybackSync(model)
                    InAppCutoutRingOverlay()
                }
            }
        }
    }
}

/**
 * 独立隔离挖孔灵动环的播放状态与主题色同步：
 * 1. 仅在开启灵动环时订阅 model.position（100ms 更新），关闭时零订阅；
 * 2. 独立 Composable 作用域避免在 AuraShell 根容器读取 model.position 造成每秒 10 次整窗重组。
 */
@Composable
private fun CutoutRingPlaybackSync(model: AuraViewModel) {
    val activeThemePrimaryArgb = MiuixTheme.colorScheme.primary.toArgb()
    LaunchedEffect(activeThemePrimaryArgb) {
        model.app.cutoutRingController.updateThemePrimaryColor(activeThemePrimaryArgb)
    }
    val cutoutConfig by model.app.cutoutRing.state.collectAsState()
    LaunchedEffect(model, cutoutConfig.enabled) {
        if (!cutoutConfig.enabled) {
            model.app.cutoutRingController.updateUiPlaybackFallback(null)
            return@LaunchedEffect
        }
        snapshotFlow {
            val song = model.current
            if (song == null) null else CutoutRingPlaybackSnapshot(
                positionMs = model.position,
                durationMs = model.duration,
                isPlaying = model.playing,
                playbackSpeed = model.playbackSpeed,
                artworkUri = song.artwork,
            )
        }.collect { snapshot ->
            model.app.cutoutRingController.updateUiPlaybackFallback(snapshot)
        }
    }
}

@Composable
private fun auraContentPadding(padding: PaddingValues, bottom: Int, extraTop: Dp = 4.dp) = PaddingValues(LocalAuraLayout.current.pageMargin,
    padding.calculateTopPadding() + extraTop, LocalAuraLayout.current.pageMargin, padding.calculateBottomPadding() + bottom.dp)

@Composable
private fun DetailPage(route: String, model: AuraViewModel, back: () -> Unit, open: (String) -> Unit, isActive: Boolean,
                       onEnterOobe: () -> Unit = {}, landscapePaneWidth: Dp? = null) {
    if (!BuildConfig.CLIO_CAR_EDITION && route == "donate") {
        DonatePage(back)
        return
    }
    var presetTab by rememberSaveable { mutableIntStateOf(0) }
    var materialTab by rememberSaveable {
        mutableIntStateOf(NavigationMaterialSettings.styles.indexOf(NavigationStyle.fromPreference(model.settings.value.navigation)).coerceAtLeast(0))
    }
    var cloudTab by rememberSaveable { mutableIntStateOf(0) }
    var reportTab by rememberSaveable { mutableIntStateOf(0) }
    var reportRefreshNonce by rememberSaveable { mutableIntStateOf(0) }
    var chartsTab by rememberSaveable { mutableIntStateOf(0) }
    val cloudLibraryPager = if (route.startsWith("cloud_library")) {
        rememberPagerState(initialPage = cloudLibraryTabFor(route.substringAfter(':', "")), pageCount = { CloudLibraryPlaylistTab + 1 })
    } else null
    val cloudLibraryScope = rememberCoroutineScope()
    val tagEditorExitGuard = LocalTagEditorExitGuard.current
    val destination = route.takeIf { it.startsWith("collection:") }?.substringAfter(':')?.toLongOrNull()?.let(model::collectionDestination)
    val albumInfoDestination = route.takeIf { it.substringBefore(':') in setOf("albumInfo", "artistInfo", "artistSongs", "artistAlbums", "artistSingles") }?.substringAfter(':')?.toLongOrNull()?.let(model::collectionDestination)
    val page = when {
        route.startsWith("tagEditor:") -> "tagEditor"
        route.startsWith("llm_translation_edit:") -> "llm_translation_edit"
        route.startsWith("song_credits:") -> "song_credits"
        route.startsWith("collection:") -> "collection"
        route.startsWith("spatial_cover_preview:") -> "spatial_cover_preview"
        route.startsWith("home_order:") -> "home_order"
        route.startsWith("cloud_library") -> "cloud_library"
        route.substringBefore(':') in setOf("albumInfo", "artistInfo", "artistSongs", "artistAlbums", "artistSingles") -> route.substringBefore(':')
        else -> route
    }
    val chartsPager = if (page == "cloud_charts") {
        rememberPagerState(initialPage = chartsTab, pageCount = { 5 })
    } else null
    LaunchedEffect(chartsPager) {
        val pager = chartsPager ?: return@LaunchedEffect
        snapshotFlow { pager.settledPage }.collect { chartsTab = it }
    }
    val originalCollection = destination?.collection ?: albumInfoDestination?.collection
    val collection = if (originalCollection?.key == LOCAL_FAVORITES_COLLECTION) {
        val favoriteKeys = model.history.favorites()
        remember(originalCollection, model.songs, favoriteKeys) {
            originalCollection.copy(songs = localFavoriteSongs(model.songs, favoriteKeys))
        }
    } else originalCollection
    val catalog = collection?.isCatalog() == true
    val app = LocalContext.current.applicationContext as AuraApplication
    val nowPlayingConfig by app.nowPlaying.state.collectAsState()
    val activeCatalogDestination = destination ?: albumInfoDestination
    val activeCatalogTracks = activeCatalogDestination?.cloud?.songs ?: collection?.songs.orEmpty()
    val catalogMotionPath = rememberCatalogMotionCoverPath(
        collection = if (page in setOf("collection", "albumInfo") && catalog && !collection.isArtist()) collection else null,
        tracks = activeCatalogTracks,
        enabled = nowPlayingConfig.albumAnimatedCover,
    )
    val catalogAlbumRecordLabel = rememberCatalogAlbumRecordLabel(
        collection = if (page in setOf("collection", "albumInfo") && catalog && !collection.isArtist()) collection else null,
        tracks = activeCatalogTracks,
        catalogArtist = activeCatalogDestination?.cloud?.catalog?.artist,
        cloudLoading = activeCatalogDestination?.cloud?.loading == true,
        enabled = nowPlayingConfig.appleMusicAlbumRecordLabel,
    )
    val artistCatalogMedia = rememberCatalogArtistMedia(
        collection = if (page in setOf("collection", "artistInfo") && catalog && collection.isArtist()) collection else null,
        needLogo = page == "collection" && nowPlayingConfig.artistWordmarkLogo,
        needArtwork = nowPlayingConfig.appleMusicArtistArtwork,
        needMotionVideo = page in setOf("collection", "artistInfo") && nowPlayingConfig.artistAnimatedCover,
    )
    val effectiveCollection = if (collection != null && page in setOf("collection", "artistInfo") && collection.isArtist() &&
        nowPlayingConfig.appleMusicArtistArtwork && !artistCatalogMedia.artworkUrl.isNullOrBlank()
    ) {
        collection.copy(artwork = artistCatalogMedia.artworkUrl)
    } else {
        collection
    }
    val immersiveAlbumCatalog = shouldShowImmersiveAlbumHero(
        isArtist = effectiveCollection?.isArtist() == true,
        albumAnimatedCoverEnabled = nowPlayingConfig.albumAnimatedCover,
        motionVideoPath = catalogMotionPath,
    )
    val catalogTopBarTint = if (effectiveCollection != null && (page in setOf("albumInfo", "artistInfo") || (page == "collection" && (effectiveCollection.isArtist() || immersiveAlbumCatalog)))) {
        btm.m.auraplayer.ui.player.rememberCatalogPlayerThemeTokens(
            artwork = effectiveCollection.artwork,
            config = nowPlayingConfig,
            fallbackDarkSurface = MiuixTheme.colorScheme.surface.luminance() < .5f,
            forceHeroSurface = effectiveCollection.isArtist() || immersiveAlbumCatalog,
        ).surface
    } else null
    val title = when (page) {
        "tagEditor" -> tr("tag_editor", "标签编辑器")
        "settings" -> tr("settings", "设置")
        "dlna" -> tr("dlna_cast", "DLNA 投送")
        "cloud_settings" -> tr("cloud", "云端")
        "local_settings" -> tr("local", "本地")
        "sources" -> tr("sources_manage", "音源管理")
        "theme" -> tr("theme_color", "主题与颜色")
        "navigation_material" -> tr("nav_material_title", "底部导航栏材质参数调整")
        "login" -> tr("netease", "网易云音乐")
        "qq_login" -> tr("qq_music", "QQ音乐")
        "home_order" -> tr("home_section_order", "首页排序")
        "switch_user", "qq_switch_user" -> tr("switch_user", "切换账号")
        "cloud_recommended" -> tr("recommended_playlists", "推荐歌单")
        "cloud_charts" -> tr("charts", "排行榜")
        "cloud_follows" -> tr("my_follows", "我的关注")
        "cloud_library" -> tr("cloud_library", "云端资料库")
        "cloud_report" -> tr("listening_report", "听歌报告")
        "downloads" -> tr("downloaded_music", "已下载的音乐")
        "audio_effects" -> tr("audio_effects", "音效")
        "effect_library" -> tr("preset_library", "预设库")
        "effect_custom" -> tr("custom", "自定义")
        "effect_online" -> tr("online_presets", "在线预设库")
        "audio_settings" -> tr("audio_settings", "音频")
        "blocked_songs" -> tr("blocked_songs", "已屏蔽的歌曲")
        "artist_album_settings" -> tr("artist_and_album", "艺术家与专辑")
        "llm_translation" -> tr("llm_translation", "大模型翻译")
        "llm_translation_cache" -> tr("llm_translation_cache", "翻译缓存")
        "llm_raw_output_history" -> tr("llm_raw_history_title", "历史输出")
        "llm_translation_edit" -> tr("llm_edit_lines", "编辑译文")
        "llm_auto_language_rules" -> tr("llm_auto_rules_title", "自动翻译语言规则")
        "song_credits" -> tr("production_team", "制作团队")
        "now_playing_settings" -> tr("now_playing_page", "正在播放界面")
        "status_bar_lyric" -> tr("status_bar_lyric", "词幕状态栏歌词")
        "aura_sing" -> tr("aura_sing_title", "Clio Voice")
        "aura_sing_downloads" -> tr("spatial_model_downloads", "模型下载")
        "aura_sing_cache" -> tr("aura_sing_cache_title", "伴奏与人声分离缓存")
        "spatial_cover_downloads" -> tr("spatial_model_downloads", "模型下载")
        "spatial_cover_cache" -> tr("spatial_cover_cache_title", "空间封面数据缓存")
        "cutout_ring" -> tr("cutout_ring", "挖孔光环")
        "rear_screen" -> tr("rear_screen", "背屏")
        "about" -> tr("about", "关于")
        "software_update" -> tr("software_update", "软件更新")
        "update_log" -> tr("update_log", "更新日志")
        "localPlaylists" -> tr("playback_lists", "播放列表")
        "albums" -> tr("albums", "专辑")
        "artists" -> tr("artists", "艺术家")
        "collection" -> collection?.title.orEmpty()
        "albumInfo", "artistInfo" -> collection?.title.orEmpty()
        "artistSongs" -> tr("top_songs", "热门歌曲")
        "artistAlbums" -> tr("albums", "专辑")
        "artistSingles" -> tr("singles_and_eps", "单曲与EP")
        "directory" -> model.directory?.title.orEmpty()
        else -> legalTitle(page)
    }
    if (!BuildConfig.CLIO_CAR_EDITION && page == "tagEditor") {
        val uri = Uri.decode(route.substringAfter(':'))
        TagEditorPage(model, model.localSong(uri), { if (!tagEditorExitGuard.intercept(route)) back() }, isActive)
        return
    }
    if (page == "lyricShare") {
        LyricShareRoute(model, back, isActive)
        return
    }
    if (page == "spatial_cover_preview") {
        val key = route.substringAfter(':')
        SpatialCoverPreviewPage(key, back)
        return
    }
    if (page == "llm_translation_cache") {
        LlmTranslationCachePage(
            model = model,
            back = back,
            open = open,
            isActive = isActive,
        )
        return
    }
    if (page == "llm_raw_output_history") {
        LlmRawOutputHistoryPage(
            model = model,
            back = back,
            isActive = isActive,
        )
        return
    }
    if (page == "llm_translation_edit") {
        val cacheKey = Uri.decode(route.substringAfter(':'))
        LlmTranslationLineEditorRoute(
            cacheKey = cacheKey,
            model = model,
            back = back,
        )
        return
    }
    val detailContext = LocalContext.current
    val playlistPage = page == "collection" && !catalog && effectiveCollection != null
    val playlistSearchSupported = playlistPage
    val playlistRevision = model.history.revision
    val playlistSortRevision = model.playlistSort.revision
    val playlistCloud = destination?.cloud
    val playlistSortOrder = if (playlistPage && effectiveCollection != null) {
        remember(effectiveCollection.key, playlistSortRevision) {
            model.playlistSortOrder(effectiveCollection.key)
        }
    } else SongSort.DEFAULT
    val localPlaylist = if (playlistPage && effectiveCollection != null) {
        remember(effectiveCollection.key, playlistRevision) {
            model.history.playlists().find { "playlist:${it.id}" == effectiveCollection.key }
        }
    } else null
    val isLocalUserPlaylist = localPlaylist != null
    val unifiedPlaylistId = effectiveCollection?.key?.takeIf { it.startsWith("cloudplaylist:") }?.substringAfter(':')
    val isOwnedCloudPlaylist = playlistPage && model.isOwnedNeteasePlaylist(playlistCloud)
    val isDailyCollection = effectiveCollection?.key == "cloud:daily"
    val playlistVisibleByKey = remember(model.songs) { model.songs.associateBy { it.key } }
    val playlistRawTracks = remember(
        playlistPage,
        localPlaylist,
        model.songs,
        playlistCloud?.songs,
        effectiveCollection?.songs,
        playlistVisibleByKey,
    ) {
        if (!playlistPage || effectiveCollection == null) emptyList()
        else if (localPlaylist != null) localPlaylist.songKeys.mapNotNull(playlistVisibleByKey::get).distinctBy { it.key }
        else (playlistCloud?.songs ?: effectiveCollection.songs.filter { it.cloud || it.key in playlistVisibleByKey }).distinctBy { it.key }
    }
    val playlistSortedTracks = remember(playlistRawTracks, playlistSortOrder) {
        playlistSortOrder.applyToPlaylist(playlistRawTracks)
    }
    val playlistCoverUri = if (playlistPage && effectiveCollection != null) {
        remember(effectiveCollection, destination?.cloud?.songs, model.songs, playlistRevision) {
            resolvePlaylistCoverUri(model, effectiveCollection, destination?.cloud)
        }
    } else ""
    val playlistHeroTheme = if (playlistPage) rememberHomeBannerTheme(playlistCoverUri) else null
    var playlistAddSongs by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistSearchQuery by rememberSaveable { mutableStateOf("") }
    var playlistSearchExpanded by rememberSaveable { mutableStateOf(false) }
    val playlistDisplayedTracks = rememberFilteredPlaylistSongs(
        tracks = playlistSortedTracks,
        query = playlistSearchQuery,
        paginationVersion = playlistCloud?.songs?.size ?: playlistSortedTracks.size,
        scopeKey = effectiveCollection?.key,
    )
    var playlistSelectionMode by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistSelectedKeys by remember(effectiveCollection?.key) { mutableStateOf<Set<String>>(emptySet()) }
    var playlistConfirmDelete by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistDeleting by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistDownloadSheetOpen by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistDownloadSheetMounted by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistAddSheetOpen by remember(effectiveCollection?.key) { mutableStateOf(false) }
    var playlistAddSheetMounted by remember(effectiveCollection?.key) { mutableStateOf(false) }
    val selectedPlaylistSongs = remember(playlistDisplayedTracks, playlistSelectedKeys) {
        playlistDisplayedTracks.filter { it.key in playlistSelectedKeys }
    }
    val closePlaylistSelection = {
        playlistSelectionMode = false
        playlistSelectedKeys = emptySet()
        Unit
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val closePlaylistSearch = {
        playlistSearchExpanded = false
        playlistSearchQuery = ""
        keyboard?.hide()
        Unit
    }
    BackHandler(
        enabled = playlistPage && playlistSelectionMode,
        onBack = closePlaylistSelection,
    )
    BackHandler(
        enabled = playlistSearchSupported && !playlistSelectionMode && (playlistSearchExpanded || playlistSearchQuery.isNotEmpty()),
        onBack = closePlaylistSearch,
    )
    val playlistToolbarBottomPadding = model.settings.value.navigationOffsetDp.coerceAtLeast(0).dp +
        if (model.current != null) {
            PlayerNavigationGeometry.miniHeight + PlayerNavigationGeometry.bottomSpacing + 14.dp
        } else {
            0.dp
        }
    AppPage(title, back, compactTopBar = landscapePaneWidth != null,
        showLargeTitle = page != "about" && page != "collection" && (!catalog || page in setOf("artistSongs", "artistAlbums", "artistSingles")),
        actions = {
            if (page == "cloud_report") {
                GlassToolbarIconButton(MiuixIcons.Regular.Refresh, tr("refresh", "刷新")) { reportRefreshNonce++ }
            } else if (page == "cloud_charts") {
                GlassToolbarIconButton(MiuixIcons.Regular.Refresh, tr("refresh", "刷新")) { model.refreshCloudCharts(force = true) }
            } else if (playlistPage && effectiveCollection != null) {
                PlaylistToolbarMenu(
                    model = model,
                    isLocalUserPlaylist = isLocalUserPlaylist,
                    isUnifiedPlaylist = unifiedPlaylistId != null,
                    cloud = playlistCloud,
                    isDailyCollection = isDailyCollection,
                    tracks = playlistDisplayedTracks,
                    sortOrder = playlistSortOrder,
                    onAddSongs = { playlistAddSongs = true },
                    onEnterMultiSelect = {
                        playlistSelectionMode = true
                        playlistSelectedKeys = emptySet()
                    },
                    onSelectSort = { sort ->
                        model.setPlaylistSortOrder(effectiveCollection.key, sort)
                    },
                )
            }
        },
        floatingToolbarPosition = ToolbarPosition.BottomCenter,
        floatingToolbar = {
            if (playlistPage && effectiveCollection != null) {
                val showDownload = playlistCloud?.playlist?.provider != PROVIDER_QQ &&
                    (playlistCloud != null || playlistDisplayedTracks.any { it.netease })
                val downloadEnabled = selectedPlaylistSongs.any { it.netease }
                val showDelete = isLocalUserPlaylist || isOwnedCloudPlaylist || unifiedPlaylistId != null
                SongMultiSelectFloatingToolbar(
                    visible = playlistSelectionMode,
                    hasTracks = playlistDisplayedTracks.isNotEmpty(),
                    selectedCount = selectedPlaylistSongs.size,
                    showDownload = showDownload,
                    downloadEnabled = downloadEnabled,
                    showDelete = showDelete,
                    busy = playlistDeleting || model.downloadBusy,
                    bottomPadding = playlistToolbarBottomPadding,
                    onSelectAll = {
                        val allKeys = playlistDisplayedTracks.mapTo(linkedSetOf()) { it.key }
                        val allSelected = allKeys.isNotEmpty() && allKeys.all { it in playlistSelectedKeys }
                        playlistSelectedKeys = if (allSelected) emptySet() else allKeys
                    },
                    onDownload = {
                        playlistDownloadSheetMounted = true
                        playlistDownloadSheetOpen = true
                    },
                    onDelete = { playlistConfirmDelete = true },
                    onAddToQueue = {
                        if (model.enqueueAll(selectedPlaylistSongs)) {
                            Toast.makeText(
                                detailContext,
                                tr("added_to_queue_count", "已添加 %d 首歌曲到播放队列").format(selectedPlaylistSongs.size),
                                Toast.LENGTH_SHORT,
                            ).show()
                            closePlaylistSelection()
                        }
                    },
                    onAddToPlaylist = {
                        playlistAddSheetMounted = true
                        playlistAddSheetOpen = true
                    },
                    onClose = closePlaylistSelection,
                )
            }
        },
        header = {
            when (page) {
                "effect_library" -> SoftGlassHeaderTabs(listOf(tr("builtin_presets", "内置预设"), tr("user_presets", "用户预设")), presetTab) { presetTab = it }
                "navigation_material" -> SoftGlassHeaderTabs(listOf(tr("nav_material_hyper", "HyperOS"), tr("nav_material_harmony", "HarmonyOS"), tr("nav_material_liquid", "液态玻璃")), materialTab) { materialTab = it }
                "cloud_settings" -> SoftGlassHeaderTabs(
                    listOf(tr("cloud_tab_general", "通用"), tr("netease", "网易云音乐"), tr("qq_music", "QQ音乐")),
                    cloudTab,
                ) { cloudTab = it }
                "cloud_report" -> SoftGlassHeaderTabs(
                    listOf(tr("report_day", "日"), tr("report_week", "周"), tr("report_month", "月"), tr("report_year", "年")),
                    reportTab,
                ) { reportTab = it }
                "cloud_charts" -> if (chartsPager != null) SoftGlassHeaderTabs(
                    tabs = listOf(
                        tr("charts_tab_all", "全部"),
                        tr("charts_group_featured", "精选榜"),
                        tr("charts_group_genre", "曲风榜"),
                        tr("charts_group_global", "全球榜"),
                        tr("charts_group_language", "语种榜"),
                    ),
                    selected = chartsPager.settledPage,
                    pager = chartsPager,
                    widthScale = 1f,
                ) { index -> cloudLibraryScope.launch { chartsPager.animateScrollToPage(index, animationSpec = TabPagerSpring) } }
                "cloud_library" -> if (cloudLibraryPager != null) SoftGlassHeaderTabs(
                    tabs = listOf(
                        tr("recently_played_short", "最近"),
                        tr("liked_songs_short", "喜欢"),
                        tr("albums", "专辑"),
                        tr("artists", "艺人"),
                        tr("playlists_short", "歌单"),
                    ),
                    selected = cloudLibraryPager.settledPage,
                    pager = cloudLibraryPager,
                    widthScale = 1f,
                ) { index -> cloudLibraryScope.launch { cloudLibraryPager.animateScrollToPage(index, animationSpec = TabPagerSpring) } }
                "collection" -> if (playlistSearchSupported) {
                    Column(Modifier.fillMaxWidth()) {
                        if (destination?.cloud?.source == "rank") {
                            SoftGlassHeaderTabs(
                                listOf(tr("rank_week", "最近一周"), tr("rank_all", "所有时间")),
                                if (model.listeningRankWeek) 0 else 1,
                                onSelected = { model.changeListeningRankPeriod(it == 0) },
                            )
                        }
                        PlaylistHeaderSearchBar(
                            query = playlistSearchQuery,
                            expanded = playlistSearchExpanded,
                            onQueryChange = { playlistSearchQuery = it },
                            onExpandedChange = { expanded ->
                                playlistSearchExpanded = expanded
                                if (!expanded) playlistSearchQuery = ""
                            },
                            onSearch = { keyboard?.hide() },
                            maxWidth = if (BuildConfig.CLIO_CAR_EDITION && LocalAuraLayout.current.landscape) 720.dp else null,
                        )
                    }
                }
            }
        },
        useLegacyTopBarBackdrop = page == "about",
        topBarTint = catalogTopBarTint ?: playlistHeroTheme?.topBarTint,
        overlay = {
            if (playlistPage && effectiveCollection != null) {
                val backdrop = LocalDialogBackdrop.current
                BatchDeleteConfirmDialog(
                    show = playlistConfirmDelete && selectedPlaylistSongs.isNotEmpty(),
                    title = tr("batch_remove_from_playlist_title", "从歌单移除选中的 %d 首歌曲？").format(selectedPlaylistSongs.size),
                    summary = if (isLocalUserPlaylist) {
                        tr("batch_remove_local_playlist_summary", "只会从当前歌单移除，不会删除本地音频文件。")
                    } else {
                        tr("batch_remove_cloud_playlist_summary", "确认将选中的歌曲从该云端歌单中移除吗？")
                    },
                    confirmLabel = tr("delete", "删除"),
                    busy = playlistDeleting,
                    onDismiss = { playlistConfirmDelete = false },
                    onConfirm = {
                        if (localPlaylist != null) {
                            model.removeSongsFromLocalPlaylist(localPlaylist.id, selectedPlaylistSongs.mapTo(hashSetOf()) { it.key })
                            playlistConfirmDelete = false
                            closePlaylistSelection()
                        } else if (unifiedPlaylistId != null) {
                            model.removeSongsFromCloudLibraryPlaylist(unifiedPlaylistId, selectedPlaylistSongs.mapTo(hashSetOf()) { it.key })
                            playlistConfirmDelete = false
                            closePlaylistSelection()
                        } else if (playlistCloud != null && isOwnedCloudPlaylist) {
                            playlistDeleting = true
                            model.removeSongsFromCloudPlaylist(playlistCloud.playlist, selectedPlaylistSongs) { success ->
                                playlistDeleting = false
                                if (success) {
                                    playlistConfirmDelete = false
                                    closePlaylistSelection()
                                } else {
                                    Toast.makeText(
                                        detailContext,
                                        tr("playlist_remove_failed", "移除失败，请重试"),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    },
                )
                if (playlistDownloadSheetMounted) {
                    BatchDownloadQualitySheet(
                        model = model,
                        songs = selectedPlaylistSongs,
                        show = playlistDownloadSheetOpen,
                        backdrop = backdrop,
                        dismiss = { playlistDownloadSheetOpen = false },
                        onDismissFinished = { if (!playlistDownloadSheetOpen) playlistDownloadSheetMounted = false },
                        onComplete = { succeeded, failed ->
                            val message = when {
                                succeeded > 0 && failed == 0 -> tr("batch_download_started", "已开始下载 %d 首歌曲").format(succeeded)
                                succeeded > 0 && failed > 0 -> tr("batch_download_partial", "已开始下载 %d 首，%d 首失败").format(succeeded, failed)
                                else -> tr("download_unavailable", "下载失败，此音质可能需要会员或购买，请选择其他音质重试")
                            }
                            Toast.makeText(detailContext, message, Toast.LENGTH_SHORT).show()
                            if (succeeded > 0) closePlaylistSelection()
                        },
                    )
                }
                if (playlistAddSheetMounted) {
                    BatchPlaylistPickerSheet(
                        model = model,
                        songs = selectedPlaylistSongs,
                        show = playlistAddSheetOpen,
                        backdrop = backdrop,
                        dismiss = { playlistAddSheetOpen = false },
                        onDismissFinished = { if (!playlistAddSheetOpen) playlistAddSheetMounted = false },
                        onCompleted = closePlaylistSelection,
                    )
                }
            }
        },
        pageBackground = when {
            page in setOf("albumInfo", "artistInfo") && effectiveCollection != null -> ({ AlbumInfoBackground(effectiveCollection, Modifier.matchParentSize()) })
            catalog && page !in setOf("artistSongs", "artistAlbums", "artistSingles") -> ({
                CatalogBackground(
                    collection = effectiveCollection,
                    modifier = Modifier.matchParentSize(),
                    nowPlayingConfig = nowPlayingConfig,
                    immersiveAlbum = immersiveAlbumCatalog,
                )
            })
            playlistHeroTheme != null -> ({
                Box(Modifier.matchParentSize().background(playlistHeroTheme.surfaceColor))
            })
            page == "about" -> ({ AboutMaterialBackground(Modifier.matchParentSize(), model.settings.value.dynamicColorEnabled) })
            else -> null
        }) { padding, _ ->
        val chromeSpace = if (landscapePaneWidth != null) {
            if (model.current != null && page !in CHROME_HIDDEN_ROUTES) {
                (PlayerNavigationGeometry.barHeight + maxOf(24.dp, WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()) + 8.dp)
                    .minus(padding.calculateBottomPadding()).value.roundToInt().coerceAtLeast(0)
            } else 12
        } else if (model.current != null && page !in CHROME_HIDDEN_ROUTES) {
            104 + model.settings.value.navigationOffsetDp.coerceAtLeast(0)
        } else 28
        val contentPadding = auraContentPadding(padding, chromeSpace)
        when (page) {
            "settings" -> SettingsPage(model, contentPadding, open)
            "dlna" -> if (!BuildConfig.CLIO_CAR_EDITION) DlnaSettingsPage(model, contentPadding)
            "cloud_settings" -> CloudSettingsPage(model, contentPadding, cloudTab, open)
            "local_settings" -> LocalSettingsPage(model, contentPadding)
            "sources" -> SourcesPage(model, contentPadding)
            "theme" -> ThemePage(model, contentPadding)
            "navigation_material" -> NavigationMaterialPage(model, contentPadding, NavigationMaterialSettings.styles[materialTab])
            "login" -> LoginPage(model, contentPadding, open)
            "qq_login" -> QqMusicPage(model, contentPadding, open)
            "home_order" -> HomeOrderPage(
                model = model,
                target = if (route.substringAfter(':') == "qq") btm.m.auraplayer.data.HomeSectionTarget.QQ else btm.m.auraplayer.data.HomeSectionTarget.NETEASE,
                padding = contentPadding,
            )
            "switch_user" -> SwitchUserPage(model, contentPadding)
            "qq_switch_user" -> SwitchUserPage(model, contentPadding, isQq = true)
            "cloud_recommended" -> CloudRecommendedPage(model, contentPadding)
            "cloud_charts" -> if (chartsPager != null) HorizontalPager(
                state = chartsPager,
                flingBehavior = PagerDefaults.flingBehavior(chartsPager, snapAnimationSpec = TabPagerSpring),
                modifier = Modifier.fillMaxSize(),
                key = { it },
            ) { tab ->
                CloudChartsPage(model, contentPadding, tab)
            }
            "cloud_follows" -> CloudFollowsPage(model, contentPadding)
            "cloud_library" -> if (cloudLibraryPager != null) HorizontalPager(
                state = cloudLibraryPager,
                flingBehavior = PagerDefaults.flingBehavior(cloudLibraryPager, snapAnimationSpec = TabPagerSpring),
                modifier = Modifier.fillMaxSize(),
                key = { it },
            ) { tab ->
                CloudLibraryPage(model, contentPadding, tab, active = isActive && cloudLibraryPager.settledPage == tab)
            }
            "cloud_report" -> NeteaseListenReportPage(model, contentPadding, reportTab, reportRefreshNonce) { open("login") }
            "downloads" -> DownloadedMusicPage(model, contentPadding)
            "audio_effects" -> AudioEffectsPage(contentPadding, isActive, open)
            "effect_library" -> PresetLibraryPage(contentPadding, presetTab, open)
            "effect_custom" -> CustomEffectsPage(contentPadding)
            "audio_settings" -> AudioPreferencesPage(model, contentPadding, open)
            "blocked_songs" -> BlockedSongsPage(model, contentPadding)
            "aura_sing" -> AuraSingPage(contentPadding, isActive, open)
            "aura_sing_downloads" -> AuraSingDownloadsPage(contentPadding)
            "aura_sing_cache" -> AuraSingCachePage(contentPadding)
            "effect_online" -> Box(Modifier.fillMaxSize().padding(contentPadding))
            "artist_album_settings" -> ArtistAlbumSettingsPage(contentPadding)
            "llm_translation" -> LlmTranslationSettingsPage(model, contentPadding, open)
            "llm_auto_language_rules" -> LlmAutoLanguageRulesPage(contentPadding)
            "song_credits" -> route.substringAfter(':').toLongOrNull()?.let { songId ->
                SongCreditsPage(songId, model, contentPadding)
            }
            "now_playing_settings" -> NowPlayingSettingsPage(contentPadding, open)
            "status_bar_lyric" -> if (!BuildConfig.CLIO_CAR_EDITION) StatusBarLyricSettingsPage(contentPadding)
            "spatial_cover_downloads" -> SpatialCoverDownloadsPage(contentPadding)
            "spatial_cover_cache" -> SpatialCoverCachePage(contentPadding, open)
            "cutout_ring" -> if (!BuildConfig.CLIO_CAR_EDITION) CutoutRingSettingsPage(contentPadding)
            "rear_screen" -> if (!BuildConfig.CLIO_CAR_EDITION) RearScreenSettingsPage(contentPadding)
            "about" -> AboutPage(model, contentPadding, open, onEnterOobe)
            "software_update" -> if (!BuildConfig.CLIO_CAR_EDITION) SoftwareUpdatePage(contentPadding, open)
            "update_log" -> UpdateLogPage(contentPadding)
            "localPlaylists" -> LocalPlaylistsPage(model, contentPadding)
            "albums" -> AlbumsArtistsPage(model, contentPadding, 0)
            "artists" -> AlbumsArtistsPage(model, contentPadding, 1)
            "collection" -> if (effectiveCollection != null && destination != null) {
                if (catalog) CatalogDetailPage(
                    model = model,
                    padding = contentPadding,
                    collection = effectiveCollection,
                    cloud = destination.cloud,
                    destinationId = destination.id,
                    open = open,
                    nowPlayingConfig = nowPlayingConfig,
                    motionVideoPath = catalogMotionPath,
                    artistLogoUrl = artistCatalogMedia.logoUrl,
                    artistMotionVideoPath = artistCatalogMedia.motionVideoPath,
                    appleMusicRecordLabel = catalogAlbumRecordLabel,
                    landscapePaneWidth = landscapePaneWidth,
                )
                else CollectionPage(
                    model = model,
                    padding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                    collection = effectiveCollection,
                    cloud = destination.cloud,
                    searchQuery = playlistSearchQuery,
                    searchExpanded = playlistSearchExpanded,
                    immersiveTopPadding = padding.calculateTopPadding(),
                    bannerTheme = playlistHeroTheme,
                    addToPlaylist = playlistAddSongs,
                    onDismissAddToPlaylist = { playlistAddSongs = false },
                    unifiedPlaylistId = unifiedPlaylistId,
                    onAddSongs = { playlistAddSongs = true },
                    sortOrder = playlistSortOrder,
                    selectionMode = playlistSelectionMode,
                    selectedKeys = playlistSelectedKeys,
                    onEnterSelection = { song ->
                        playlistSelectionMode = true
                        playlistSelectedKeys = playlistSelectedKeys + song.key
                    },
                    onToggleSelect = { song ->
                        playlistSelectedKeys = if (song.key in playlistSelectedKeys) {
                            playlistSelectedKeys - song.key
                        } else {
                            playlistSelectedKeys + song.key
                        }
                    },
                    onResetSortToDefault = {
                        model.setPlaylistSortOrder(effectiveCollection.key, SongSort.DEFAULT)
                    },
                )
            }
            "artistSongs", "artistAlbums", "artistSingles" -> if (collection != null && albumInfoDestination != null) {
                ArtistContentsPage(
                    model = model,
                    padding = contentPadding,
                    collection = collection,
                    cloud = albumInfoDestination.cloud,
                    mode = when (page) {
                        "artistAlbums" -> ArtistContentMode.ALBUMS
                        "artistSingles" -> ArtistContentMode.SINGLES_EPS
                        else -> ArtistContentMode.SONGS
                    },
                )
            }
            "albumInfo" -> if (collection != null && albumInfoDestination != null) AlbumInfoPage(model, contentPadding, collection, albumInfoDestination.cloud, catalogAlbumRecordLabel, catalogMotionPath)
            "artistInfo" -> if (effectiveCollection != null && albumInfoDestination != null) ArtistInfoPage(contentPadding, effectiveCollection, albumInfoDestination.cloud, artistCatalogMedia.motionVideoPath)
            "directory" -> DirectoryPage(model, contentPadding)
            else -> LegalPage(page, contentPadding)
        }
    }
}

internal fun shouldHideStatusBar(
    mode: btm.m.auraplayer.playback.StatusBarHideMode,
    playerCoveringBars: Boolean,
    isLandscape: Boolean,
): Boolean = when (mode) {
    btm.m.auraplayer.playback.StatusBarHideMode.NEVER -> false
    btm.m.auraplayer.playback.StatusBarHideMode.ALWAYS -> true
    btm.m.auraplayer.playback.StatusBarHideMode.NOW_PLAYING_ONLY -> playerCoveringBars
    btm.m.auraplayer.playback.StatusBarHideMode.LANDSCAPE_ONLY -> isLandscape
}

private val CHROME_HIDDEN_ROUTES = setOf("navigation_material", "lyricShare", "about", "donate", "spatial_cover_preview")

internal fun shouldHideBottomChrome(pages: List<String>, closingIndex: Int): Boolean {
    val topIndex = pages.lastIndex
    if (topIndex < 0) return false
    val routeKey = { r: String -> r.substringBefore(':') }
    val topHidesChrome = routeKey(pages[topIndex]) in CHROME_HIDDEN_ROUTES && closingIndex != topIndex
    val revealingHiddenUnderlay = topIndex >= 1 && closingIndex == topIndex && routeKey(pages[topIndex - 1]) in CHROME_HIDDEN_ROUTES
    return topHidesChrome || revealingHiddenUnderlay
}

/** Original HyperChanger BottomBar geometry. */
@Composable
internal fun AuraBottomBar(selected: MutableIntState, model: AuraViewModel, backdrop: com.kyant.backdrop.Backdrop,
    modifier: Modifier, searchProgress: Float, secondaryProgress: Float,
    onSearch: () -> Unit,
    searchButtonHidden: Boolean = false,
    searchButtonPreHide: Float = 0f,
    onSearchAnchorBounds: ((Rect) -> Unit)? = null,
    navigationStyle: String = model.settings.value.navigation, searchExitProgress: Float = 0f,
    tabsEnabled: Boolean = secondaryProgress < .01f,
    rootMotion: btm.m.auraplayer.ui.navigation.RootTabMotion? = null,
    capsuleMotion: CapsuleScrollMotion? = null,
    capsuleHasMini: Boolean = false,
    capsuleSearchEnabled: Boolean = true,
    landscapeWidth: Dp? = null,
    landscapeEndInset: Dp = 0.dp,
    landscapeBottomInset: Dp = 0.dp,
    onTabSelected: (Int) -> Unit = { selected.intValue = it }) {
    val settings = model.settings.value
    val liquid = navigationStyle == "liquid_glass"
    val view = LocalView.current
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barHeight = btm.m.auraplayer.ui.player.PlayerNavigationGeometry.barHeight
    val navExit = secondaryProgress
    // 手机版搜索形变展开时，主导航胶囊与迷你底栏共用同一条从容退让曲线。
    val searchNavHide = if (!BuildConfig.CLIO_CAR_EDITION) searchBottomChromeHide(searchProgress) else 0f
    val buttonCloseProgress = if (BuildConfig.CLIO_CAR_EDITION) searchPhase(searchProgress, .15f, .85f) else 0f
    val buttonMotionAlpha = if (searchButtonHidden) 0f else (1f - searchExitProgress) * (1f - searchButtonPreHide.coerceIn(0f, 1f))
    // Tab ids stay 0 = home, 1 = cloud, 2 = local; pure local mode simply omits the cloud tab.
    val tabIds = if (model.cloudEnabled) listOf(0, 1, 2) else listOf(0, 2)
    val allLabels = listOf(tr("home", "首页"), tr("cloud", "云端"), tr("local", "本地"))
    val labels = tabIds.map { allLabels[it] }
    val navSelected = remember { mutableIntStateOf(0) }
    navSelected.intValue = tabIds.indexOf(selected.intValue).coerceAtLeast(0)
    val landscape = landscapeWidth != null
    val navOffsetY = if (landscape) 0.dp else settings.navigationOffsetDp.dp
    if (capsuleMotion != null && liquid) {
        val accent by animateColorAsState(MiuixTheme.colorScheme.primary, tween(420, easing = FastOutSlowInEasing))
        val bottomPad = if (landscape) landscapeBottomInset else navInset
        val liquidMaterial = rememberModuleNavigationMaterial(navigationStyle)
        val heightFactor = barHeight.value / 64f
        val dimensions = NavigationScaleSettings.Settings(
            widthEnabled = false,
            widthHundredths = 0,
            heightEnabled = true,
            heightHundredths = ((heightFactor - 1f) * 10000f).roundToInt(),
        )
        val compactNavAnchorEnabled by remember(capsuleMotion) {
            derivedStateOf { capsuleMotion.progress >= .88f }
        }
        Layout(
            modifier = Modifier.offset(y = -navOffsetY).then(modifier)
                .fillMaxWidth().height(112.dp + navInset),
            content = {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val exitDistance = (barHeight + bottomPad + 24.dp).toPx()
                        val navVisibility = (1f - navExit) * (1f - searchNavHide)
                        val navScale = searchLerp(1f, 0.93f, searchNavHide)
                        alpha = navVisibility
                        scaleX = navScale
                        scaleY = navScale
                        translationY = navExit * exitDistance + searchNavHide * 20.dp.toPx()
                    }.then(if (navExit > .001f && navExit < .999f) Modifier.blur((navExit * 10f).dp) else Modifier)
                        .drawWithContent { if (navExit < .999f && searchNavHide < .999f) drawContent() },
                ) {
                    CompositionLocalProvider(
                        btm.m.auraplayer.ui.navigation.LocalMainNavigationEnabled provides tabsEnabled,
                        btm.m.auraplayer.ui.navigation.LocalRootTabMotion provides rootMotion,
                    ) {
                        CustomNavigation(
                            view,
                            tabs = labels.mapIndexed { index, label ->
                                HostTab(label, "aura.${tabIds[index]}") {
                                    if (tabsEnabled) onTabSelected(tabIds[index])
                                }
                            },
                            selectedIndex = navSelected,
                            blurRadius = 3,
                            labelMode = settings.labels,
                            navigationStyle = navigationStyle,
                            advancedMaterial = LocalAdvancedMaterialEnabled.current,
                            colorMode = settings.theme,
                            accentColorOverride = accent,
                            material = liquidMaterial,
                            dimensionScale = dimensions,
                            liquidBottomSpacingDp = 7,
                            fillDockWidth = true,
                            onHostPreDraw = {},
                            backdropOverride = backdrop,
                            tabIconContent = { index, color -> AuraTabIcon(tabIds.getOrElse(index) { index }, color) },
                            scrollMotion = capsuleMotion,
                            collapsesToSingleAnchor = capsuleHasMini,
                        )
                    }
                }
                // 紧凑态越位回弹期间保持左侧外层稳定触控区（仅视觉轮廓弹性收放，触控位置不偏移）。
                Box(
                    Modifier.clickable(
                        enabled = capsuleHasMini && tabsEnabled && navExit < .01f && searchNavHide < .01f && compactNavAnchorEnabled,
                        interactionSource = null,
                        indication = null,
                    ) { capsuleMotion.expand() },
                )
                if (!landscape) {
                    SearchRoundButton(
                        backdrop,
                        barHeight,
                        false,
                        buttonCloseProgress,
                        navigationStyle,
                        icon = null,
                        modifier = if (onSearchAnchorBounds != null) {
                            Modifier.onGloballyPositioned { onSearchAnchorBounds(it.boundsInWindow()) }
                        } else {
                            Modifier
                        },
                        motionAlpha = buttonMotionAlpha,
                        motionBlur = (searchExitProgress * 10f).dp,
                        enabled = !searchButtonHidden && capsuleSearchEnabled && searchExitProgress < .01f,
                        fillContainer = true,
                        onClick = onSearch,
                    )
                    // 搜索键外层稳定 [0, 1] 触控兜底，避免收起向内回弹峰值时外缘 1–2dp 失手。
                    Box(
                        Modifier.clickable(
                            enabled = !searchButtonHidden && capsuleSearchEnabled && searchExitProgress < .01f,
                            interactionSource = null,
                            indication = null,
                            onClick = onSearch,
                        ),
                    )
                }
            },
        ) { measurables, constraints ->
            val geometry = ClioDockGeometry(
                constraints.maxWidth.toDp(), tabIds.size, landscapeWidth, landscapeEndInset, capsuleHasMini,
            )
            val compact = capsuleMotion.progress
            val bounce = if (navExit < .01f && searchExitProgress < .01f) capsuleMotion.overshoot else 0f
            val baseNav = geometry.navigation(compact)
            val visNav = geometry.visualNavigation(compact, bounce)
            val baseSearch = geometry.search(compact)
            val visSearch = geometry.visualSearch(compact, bounce)
            val navPlaceable = measurables[0].measure(
                Constraints.fixed(visNav.width.roundToPx().coerceAtLeast(1), visNav.height.roundToPx().coerceAtLeast(1)),
            )
            val navAnchorPlaceable = measurables[1].measure(
                Constraints.fixed(baseNav.width.roundToPx().coerceAtLeast(1), baseNav.height.roundToPx().coerceAtLeast(1)),
            )
            val searchW = visSearch.width.roundToPx().coerceAtLeast(1)
            val searchH = visSearch.height.roundToPx().coerceAtLeast(1)
            val searchPlaceable = measurables.getOrNull(2)?.measure(Constraints.fixed(searchW, searchH))
            val searchAnchorPlaceable = measurables.getOrNull(3)?.measure(
                Constraints.fixed(baseSearch.width.roundToPx().coerceAtLeast(1), baseSearch.height.roundToPx().coerceAtLeast(1)),
            )
            val searchExitPx = (searchExitProgress * (barHeight + bottomPad + 24.dp).toPx())
            layout(constraints.maxWidth, constraints.maxHeight) {
                if (compact >= .88f && bounce > .001f) {
                    navAnchorPlaceable.placeRelative(
                        baseNav.start.roundToPx(),
                        constraints.maxHeight - (bottomPad + baseNav.bottom + baseNav.height).roundToPx(),
                    )
                }
                navPlaceable.placeRelative(
                    visNav.start.roundToPx(),
                    constraints.maxHeight - (bottomPad + visNav.bottom + visNav.height).roundToPx(),
                )
                if (bounce > .001f) {
                    searchAnchorPlaceable?.placeRelative(
                        baseSearch.start.roundToPx(),
                        constraints.maxHeight - (bottomPad + baseSearch.bottom + baseSearch.height).roundToPx(),
                    )
                }
                searchPlaceable?.let { placeable ->
                    val x = visSearch.start.roundToPx()
                    val y = constraints.maxHeight - (bottomPad + visSearch.bottom).roundToPx() - searchH
                    placeable.placeRelativeWithLayer(x, y) {
                        translationY = searchExitPx
                    }
                }
            }
        }
        return
    }
    BoxWithConstraints(Modifier.offset(y = -navOffsetY).then(modifier).fillMaxWidth().height(100.dp + navInset)) {
        val buttonSize = barHeight
        val gap = btm.m.auraplayer.ui.player.PlayerNavigationGeometry.searchGap
        val barWidth = PlayerNavigationGeometry.bodyWidth(maxWidth)
        val shift = if (landscape) 0.dp else -(buttonSize + gap) / 2
        val right = maxWidth / 2 + barWidth / 2 + shift
        val centerY = maxHeight - navInset - (8f * .82f).dp - barHeight / 2
        val widthFactor = if (liquid) barWidth.value / ((maxWidth.value - 28f) * .53f * .82f * 1.10f)
            else barWidth.value / (maxWidth.value * .53f * .82f)
        val heightFactor = if (liquid) barHeight.value / 64f else .95f
        val dimensions = NavigationScaleSettings.Settings(
            widthEnabled = !landscape,
            widthHundredths = if (landscape) 0 else ((widthFactor - 1f) * 10000f).roundToInt(),
            heightEnabled = true,
            heightHundredths = ((heightFactor - 1f) * 10000f).roundToInt(),
        )
        val accent by animateColorAsState(MiuixTheme.colorScheme.primary, tween(420, easing = FastOutSlowInEasing))
        Box(Modifier.fillMaxSize().graphicsLayer {
            val navScale = searchLerp(1f, 0.93f, searchNavHide)
            translationX = shift.toPx()
            translationY = navExit * (barHeight + navInset + 24.dp).toPx() + searchNavHide * 20.dp.toPx() + if (liquid && !landscape) .44.dp.toPx() else 0f
            scaleX = navScale
            scaleY = navScale
            alpha = (1f - navExit) * (1f - searchNavHide)
        }.blur(if (navExit < .999f) (navExit * 10f).dp else 0.dp).drawWithContent {
            if (navExit < .999f && searchNavHide < .999f) drawContent()
        }) {
            val dockModifier = if (landscapeWidth != null) {
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = landscapeEndInset, bottom = landscapeBottomInset)
                    .width(landscapeWidth)
                    .fillMaxHeight()
            } else Modifier.fillMaxSize()
            Box(dockModifier) {
                CompositionLocalProvider(
                    btm.m.auraplayer.ui.navigation.LocalMainNavigationEnabled provides tabsEnabled,
                    btm.m.auraplayer.ui.navigation.LocalRootTabMotion provides rootMotion,
                ) {
                    CustomNavigation(view, tabs = labels.mapIndexed { index, label -> HostTab(label, "aura.${tabIds[index]}") {
                        if (tabsEnabled) onTabSelected(tabIds[index])
                    } }, selectedIndex = navSelected, blurRadius = if (liquid) 3 else 18, labelMode = settings.labels,
                        navigationStyle = navigationStyle, advancedMaterial = LocalAdvancedMaterialEnabled.current, colorMode = settings.theme,
                        accentColorOverride = accent, material = rememberModuleNavigationMaterial(navigationStyle),
                        dimensionScale = dimensions, liquidBottomSpacingDp = 7, fillDockWidth = landscape,
                        onHostPreDraw = {}, backdropOverride = backdrop,
                        tabIconContent = { index, color -> AuraTabIcon(tabIds.getOrElse(index) { index }, color) })
                }
            }
        }
        if (!landscape) SearchRoundButton(backdrop, buttonSize, false, buttonCloseProgress, navigationStyle,
            icon = appleMusicTabIcon(4),
            motionAlpha = buttonMotionAlpha,
            motionBlur = (searchExitProgress * 10f).dp,
            modifier = Modifier.offset(right + gap, centerY - buttonSize / 2)
                .then(if (onSearchAnchorBounds != null) Modifier.onGloballyPositioned { onSearchAnchorBounds(it.boundsInWindow()) } else Modifier)
                .graphicsLayer {
                    translationY = searchExitProgress * (barHeight + navInset + 24.dp).toPx()
                },
            enabled = !searchButtonHidden && searchExitProgress < .01f, onClick = onSearch)
    }
}
