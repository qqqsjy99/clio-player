// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur as contentBlur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.ui.SeamlessCard as Card
import btm.m.auraplayer.ui.navigation.DampedDragAnimation
import btm.m.auraplayer.ui.navigation.InteractiveHighlight
import btm.m.auraplayer.ui.navigation.NavigationMaterial
import btm.m.auraplayer.ui.navigation.TabPagerSpring
import btm.m.auraplayer.ui.navigation.performLightNavigationTick
import btm.m.auraplayer.ui.player.PlayerNavigationGeometry
import btm.m.auraplayer.ui.player.safeLiquidLensAmountPx
import btm.m.auraplayer.ui.player.safeLiquidLensHeightPx
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

internal val SEARCH_GLASS_BLUR = 8.dp
internal val SEARCH_GLASS_REFRACTION = 40.dp

private val SearchCardRadius = SearchDesignTokens.CardCornerRadiusDp.dp
private val SearchCardShape = RoundedCornerShape(SearchCardRadius)
private val SearchArtworkRadius = SearchDesignTokens.ConcentricArtworkRadiusDp.dp
private val SearchIconBoxRadius = SearchDesignTokens.ConcentricIconBoxRadiusDp.dp

internal data class HomeSearchResult(
    val key: String,
    val title: String,
    val description: String,
    val scopes: String,
    val iconRes: Int? = null,
    val artwork: String = "",
    val showVipBadge: Boolean = false,
    val requiresService: Boolean = true,
    val category: SearchCategory? = null,
    val songKey: String? = null,
    val onClick: () -> Unit,
    val onMore: (() -> Unit)? = null,
)

internal data class SearchQuickShortcut(
    val key: String,
    val title: String,
    val subtitle: String,
    val artwork: String = "",
    val songKey: String = "",
    val onClick: () -> Unit,
)

internal data class SearchFilterSelection(val cloud: Boolean, val category: SearchCategory, val sourceIndex: Int) {
    fun isAfter(previous: SearchFilterSelection): Boolean = when {
        // 视觉顺序为左「云端」、右「本地」，因此切向本地为向右推进。
        cloud != previous.cloud -> !cloud
        sourceIndex != previous.sourceIndex -> sourceIndex > previous.sourceIndex
        else -> category.ordinal > previous.category.ordinal
    }
}

private val SearchFilterSpring = spring(
    dampingRatio = TabPagerSpring.dampingRatio,
    stiffness = TabPagerSpring.stiffness,
    visibilityThreshold = IntOffset(1, 1),
)

private val LiquidTabSpring = spring<Float>(
    dampingRatio = 0.78f,
    stiffness = 460f,
    visibilityThreshold = 0.001f,
)

private data class SearchResultsState(val query: String, val searching: Boolean, val results: List<HomeSearchResult>)
private data class SearchPanelState(val filters: SearchFilterSelection, val results: SearchResultsState)

/**
 * 手机版搜索界面入口（v1.0.52）：
 * - 参考 Apple Music 悬浮胶囊连续形变 + 统一液态滑动轨道分栏；
 * - 搜索期间底部导航与迷你播放底栏同帧协同优雅退让，零突兀悬浮；
 * - 统一 22dp/12dp 同心圆角视觉语言，主体区平滑跟随 IME 动画并带柔和底部渐隐承接。
 */
@Composable
internal fun PhoneAppleMusicSearchOverlay(
    controller: SearchTransitionController,
    navigationStyle: String,
    cloudEnabled: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmitQuery: (String) -> Unit,
    results: List<HomeSearchResult>,
    searching: Boolean,
    loadingMore: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    searchError: String?,
    onRetry: () -> Unit,
    filters: SearchFilterSelection,
    onScopeChange: (Boolean) -> Unit,
    onCategoryChange: (SearchCategory) -> Unit,
    onCloudSourceChange: (Int) -> Unit,
    history: List<String>,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    localSongs: List<Song>,
    quickShortcuts: List<SearchQuickShortcut>,
    localLibrarySummary: String,
    currentPlayingKey: String? = null,
    hasMiniPlayer: Boolean = false,
    backEnabled: Boolean = true,
    onDismiss: () -> Unit,
) {
    val expanded = controller.isExpanded
    val progress = controller.progress
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val density = LocalDensity.current
    val layout = LocalAuraLayout.current
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val colorStyle = LocalAppInterfaceStyle.current == AppInterfaceStyle.COLOR
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val baseBackdrop = LocalToolbarBackdrop.current ?: rememberLayerBackdrop()
    val searchTitle = tr("category_search_title", "搜索")
    val cancelLabel = tr("cancel", "取消")

    val dismissWithKeyboard: () -> Unit = {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onDismiss()
    }

    // 收起时立即释放焦点并收键盘；展开时在输入框挂载后即时聚焦，保证每次展开稳定弹起键盘。
    LaunchedEffect(expanded) {
        if (!expanded) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }

    BackHandler(enabled = expanded && backEnabled) { dismissWithKeyboard() }

    val dismissThresholdPx = with(density) { 12.dp.toPx() }
    val scrollDismissKeyboard = remember(focusManager, keyboard, dismissThresholdPx) {
        object : NestedScrollConnection {
            private var accumulatedDragPx = 0f
            private var dismissedInGesture = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && abs(available.y) > 0.5f) {
                    if (!dismissedInGesture) {
                        accumulatedDragPx += abs(available.y)
                        if (accumulatedDragPx >= dismissThresholdPx) {
                            dismissedInGesture = true
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                accumulatedDragPx = 0f
                dismissedInGesture = false
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                accumulatedDragPx = 0f
                dismissedInGesture = false
                return Velocity.Zero
            }
        }
    }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .semantics { paneTitle = searchTitle },
    ) {
        val horizontalMargin = layout.pageMargin
        val maxContentWidth = if (layout.landscape) minOf(maxWidth - horizontalMargin * 2, 720.dp) else minOf(maxWidth - horizontalMargin * 2, 560.dp)
        val contentStart = (maxWidth - maxContentWidth) / 2f
        val barTop = topInset + if (layout.landscape) 8.dp else 10.dp
        val barHeight = if (layout.landscape) 44.dp else 48.dp
        val barToFilterGap = if (layout.landscape) 8.dp else 12.dp
        val cancelSlotWidth = 64.dp
        val cancelGap = 8.dp
        val targetFieldWidth = (maxContentWidth - cancelSlotWidth - cancelGap).coerceAtLeast(160.dp)

        val fallbackAnchor = remember(maxWidth, maxHeight, navInset, density) {
            with(density) {
                val sizePx = PlayerNavigationGeometry.barHeight.toPx()
                val leftPx = (maxWidth - PlayerNavigationGeometry.outerInset - PlayerNavigationGeometry.barHeight).toPx()
                val topPx = (maxHeight - navInset - PlayerNavigationGeometry.bottomSpacing - PlayerNavigationGeometry.barHeight).toPx()
                SearchRectPx(leftPx, topPx, sizePx, sizePx)
            }
        }
        val anchorRect = controller.anchorRectInRoot ?: fallbackAnchor
        val targetRect = with(density) {
            SearchRectPx(
                left = contentStart.toPx(),
                top = barTop.toPx(),
                width = targetFieldWidth.toPx(),
                height = barHeight.toPx(),
            )
        }
        val frame = with(density) {
            computeSearchMorphFrame(
                anchor = anchorRect,
                target = targetRect,
                progress = progress,
                iconSizePx = 22.dp.toPx(),
                fieldIconStartPaddingPx = 15.dp.toPx(),
                cancelSlideDistancePx = 16.dp.toPx(),
                contentSlideDistancePx = 10.dp.toPx(),
                bottomNavSlideDistancePx = 20.dp.toPx(),
                contentTopGapPx = barToFilterGap.toPx(),
            )
        }
        val readyForKeyboard = expanded && progress >= 0.72f && frame.fieldContentAlpha > 0.01f
        LaunchedEffect(readyForKeyboard) {
            if (readyForKeyboard) {
                runCatching { focusRequester.requestFocus() }
                keyboard?.show()
            }
        }

        // 1. 柔和通透的整页背景层（深浅色与岩灰主题一致纯净）
        val backdropSurfaceAlpha = if (dark) 0.93f else 0.95f
        val backdropColor = scheme.surface.copy(alpha = backdropSurfaceAlpha * frame.scrimAlpha)
        Box(
            Modifier
                .fillMaxSize()
                .background(backdropColor)
                .clickable(
                    enabled = expanded && progress > 0.25f,
                    interactionSource = null,
                    indication = null,
                    onClick = dismissWithKeyboard,
                )
                .clearAndSetSemantics {},
        )

        // 2. 搜索页主体区域：顶部液态分栏固定稳固，下方内容区随 IME 平滑伸缩并柔和渐隐承接
        if (frame.contentAlpha > 0.002f) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = barTop + barHeight + barToFilterGap)
                    .graphicsLayer {
                        alpha = frame.contentAlpha
                        translationY = frame.contentTranslationY
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 统一液态滑动分栏头部（空态清爽两层，输入后平滑展开可横滑液态分类条）
                LiquidSearchFilterHeader(
                    cloudEnabled = cloudEnabled,
                    filters = filters,
                    query = query,
                    compactLandscape = layout.landscape,
                    onScopeChange = onScopeChange,
                    onCategoryChange = onCategoryChange,
                    onCloudSourceChange = onCloudSourceChange,
                    modifier = Modifier.width(maxContentWidth),
                )

                Spacer(Modifier.height(if (layout.landscape) 6.dp else 10.dp))

                val uiState = resolveSearchUiState(
                    query = query,
                    searching = searching,
                    error = searchError,
                    resultCount = results.size,
                )
                val suggestions = remember(query, history, localSongs) {
                    if (query.isBlank()) emptyList() else buildSearchSuggestions(query, history, localSongs, limit = 4)
                }

                // 滚动容器保持固定全高铺满下方区域（不施加 windowInsetsPadding(ime) 压缩 viewport），
                // 避免输入法弹出瞬间重算容器高度导致滑动内容向上跳动；底部留白由 LazyColumn contentPadding 承接。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .nestedScroll(scrollDismissKeyboard),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val contentKey = Triple(filters.cloud, filters.sourceIndex, filters.category)
                    AnimatedContent(
                        targetState = contentKey to uiState,
                        contentKey = { it },
                        transitionSpec = {
                            fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
                                fadeOut(tween(120, easing = FastOutSlowInEasing))
                        },
                        label = "appleMusicSearchBody",
                        modifier = Modifier.width(maxContentWidth).fillMaxHeight(),
                    ) { (_, state) ->
                        val listState = rememberLazyListState()
                        // 独立隔离并锁存 IME 底部缓冲：键盘退场动画期间严格锁定不骤减，
                        // 彻底杜绝手指上滑与惯性滑行时因 contentPadding.bottom 塌缩引发的卡顿、拉扯与强行弹回；
                        // 收起键盘且存在底部停靠迷你播放底栏时预留充足净空，保证最后一条结果可完整滚至迷你底栏上方。
                        val latchedImeBufferDp = rememberLatchedImeBufferDp(listState, query)
                        val miniPlayerBottomClearance = if (hasMiniPlayer) {
                            computeSearchDockedMiniBottomDp(navInset.value).dp + PlayerNavigationGeometry.barHeight + 20.dp
                        } else {
                            navInset + 28.dp
                        }
                        val scrollBottomPadding = maxOf(miniPlayerBottomClearance, latchedImeBufferDp + 28.dp)
                        val interactive = expanded && progress > 0.72f
                        when (state) {
                            SearchUiState.IDLE -> {
                                SearchIdleContent(
                                    cloud = filters.cloud,
                                    sourceIndex = filters.sourceIndex,
                                    history = history,
                                    quickShortcuts = quickShortcuts,
                                    localLibrarySummary = localLibrarySummary,
                                    currentPlayingKey = currentPlayingKey,
                                    listState = listState,
                                    bottomPadding = scrollBottomPadding,
                                    enabled = interactive,
                                    onSelectHistory = { term ->
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSelectHistory(term)
                                    },
                                    onRemoveHistory = onRemoveHistory,
                                    onClearHistory = onClearHistory,
                                    onQuickShortcutClick = { shortcut ->
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        shortcut.onClick()
                                    },
                                )
                            }

                            SearchUiState.LOADING -> {
                                SearchLoadingContent(
                                    suggestions = suggestions,
                                    bottomPadding = scrollBottomPadding,
                                    onSelectSuggestion = { term ->
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSubmitQuery(term)
                                    },
                                )
                            }

                            SearchUiState.ERROR -> {
                                SearchErrorContent(
                                    message = searchError ?: tr("cloud_search_failed", "云端搜索失败，请重试"),
                                    bottomPadding = scrollBottomPadding,
                                    onRetry = onRetry,
                                )
                            }

                            SearchUiState.EMPTY_RESULTS -> {
                                SearchEmptyResultsContent(
                                    query = query,
                                    cloud = filters.cloud,
                                    cloudEnabled = cloudEnabled,
                                    suggestions = suggestions,
                                    bottomPadding = scrollBottomPadding,
                                    onSelectSuggestion = { term ->
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSubmitQuery(term)
                                    },
                                    onSwitchScope = onScopeChange,
                                )
                            }

                            SearchUiState.RESULTS -> {
                                SearchResultsContent(
                                    category = filters.category,
                                    results = results,
                                    hasMore = hasMore,
                                    loadingMore = loadingMore,
                                    currentPlayingKey = currentPlayingKey,
                                    listState = listState,
                                    bottomPadding = scrollBottomPadding,
                                    enabled = interactive,
                                    onResultClick = { result ->
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        result.onClick()
                                    },
                                    onResultMore = { result ->
                                        result.onMore?.let { more ->
                                            {
                                                focusManager.clearFocus()
                                                keyboard?.hide()
                                                more()
                                            }
                                        }
                                    },
                                    onLoadMore = onLoadMore,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. 右侧「取消」按钮（与搜索栏同高度，在形变到位后顺滑滑入）
        if (frame.cancelAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .offset(x = contentStart + targetFieldWidth + cancelGap, y = barTop)
                    .width(cancelSlotWidth)
                    .height(barHeight)
                    .graphicsLayer {
                        alpha = frame.cancelAlpha
                        translationX = frame.cancelTranslationX
                    }
                    .clip(CircleShape)
                    .clickable(
                        enabled = expanded && frame.cancelAlpha > 0.5f,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = dismissWithKeyboard,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = cancelLabel,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = scheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 4. 核心形变胶囊：从底部圆形搜索按钮（或横屏侧栏搜索按钮）连续形变为顶部搜索输入框
        MorphingSearchBarCapsule(
            frame = frame,
            progress = progress,
            query = query,
            onQueryChange = onQueryChange,
            onSubmit = {
                focusManager.clearFocus()
                keyboard?.hide()
                onSubmitQuery(query)
            },
            onClear = {
                onQueryChange("")
                runCatching { focusRequester.requestFocus() }
                keyboard?.show()
            },
            focusRequester = focusRequester,
            backdrop = baseBackdrop,
            navigationStyle = navigationStyle,
            material = material,
            dark = dark,
            colorStyle = colorStyle,
            enabled = expanded,
            hint = tr("category_search_placeholder", "搜索歌曲、艺术家或专辑"),
        )
    }
}

@Composable
private fun rememberLatchedImeBufferDp(
    listState: LazyListState,
    resetKey: Any,
): Dp {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    var latchedDp by remember(resetKey) { mutableFloatStateOf(0f) }

    LaunchedEffect(listState, resetKey, imeInsets, density) {
        snapshotFlow {
            val liveImeDp = with(density) { imeInsets.getBottom(density).toDp().value }
            val scrolling = listState.isScrollInProgress
            val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= 2
            Triple(liveImeDp, scrolling, atTop)
        }.collect { (liveImeDp, scrolling, atTop) ->
            val next = resolveLatchedImeBufferDp(
                currentLatchedDp = latchedDp,
                liveImeDp = liveImeDp,
                isScrolling = scrolling,
                isAtTop = atTop,
            )
            if (abs(next - latchedDp) >= 1f) {
                latchedDp = next
            }
        }
    }
    return latchedDp.dp
}

/**
 * 轻量监听搜索态软键盘显隐（仅在布尔切换时回调，避免键盘升降动画逐帧触发 AuraRoot 重组）：
 * - 键盘弹起立即上报 true（0ms 避让，绝不与软键盘打架）；
 * - 键盘收起或初进搜索页空窗延迟 ~120ms 确认仍无键盘再上报 false，杜绝展开搜索时键盘尚未弹起瞬间的迷你底栏 1 帧闪烁。
 */
@Composable
internal fun SearchImeVisibilityObserver(
    onImeVisibleChange: (Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val latestCallback by rememberUpdatedState(onImeVisibleChange)
    val thresholdPx = with(density) { 48.dp.toPx() }
    var rawImeVisible by remember { mutableStateOf(true) }

    LaunchedEffect(imeInsets, density, thresholdPx) {
        snapshotFlow { imeInsets.getBottom(density) > thresholdPx }
            .collect { visible ->
                rawImeVisible = visible
            }
    }
    LaunchedEffect(rawImeVisible) {
        if (rawImeVisible) {
            latestCallback(true)
        } else {
            delay(130L)
            latestCallback(false)
        }
    }
}

@Composable
private fun MorphingSearchBarCapsule(
    frame: SearchMorphFrame,
    progress: Float,
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
    backdrop: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    enabled: Boolean,
    hint: String,
) {
    val density = LocalDensity.current
    val scheme = MiuixTheme.colorScheme
    val widthDp = with(density) { frame.width.toDp() }
    val heightDp = with(density) { frame.height.toDp() }
    val shape = RoundedCornerShape(50)
    val iconSizeDp = with(density) { searchLerp(22f, 19f, searchSmoothstep(0.08f, 0.80f, progress.coerceIn(0f, 1f))).dp }
    val iconLeftDp = with(density) { frame.iconLeftOffset.toDp() }
    val uiStyle = LocalAppUiStyle.current
    val advancedMaterial = LocalAdvancedMaterialEnabled.current
    val liquid = navigationStyle == "liquid_glass"
    val useBackdrop = advancedMaterial && isRuntimeShaderSupported() &&
        uiStyle == AppUiStyle.HYPER && navigationStyle != "material" && navigationStyle != "one"

    val borderStrokeColor = if (dark) Color.White.copy(alpha = 0.13f) else Color.Black.copy(alpha = 0.07f)
    val surfaceModifier = when {
        uiStyle == AppUiStyle.ONE || navigationStyle == "one" -> {
            val palette = rememberActiveOneUiPalette()
            Modifier
                .shadow(4.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) .4f else .12f), spotColor = Color.Black.copy(alpha = if (dark) .4f else .12f))
                .background(Color(palette.cardAlt), shape)
                .border(0.75.dp, Color(palette.divider), shape)
        }
        uiStyle == AppUiStyle.MATERIAL || navigationStyle == "material" -> {
            val m3 = rememberActiveExpressiveScheme()
            Modifier
                .shadow(5.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) .4f else .14f), spotColor = Color.Black.copy(alpha = if (dark) .4f else .14f))
                .background(m3.surfaceContainerHigh, shape)
        }
        useBackdrop -> {
            val spec = resolveFloatingGlassMaterialSpec(navigationStyle, material, dark, colorStyle)
            val tintBase = if (dark) Color(0xFF1F2125) else Color(0xFFF6F7F9)
            val tintAlpha = searchLerp(
                if (liquid) (if (dark) 0.44f else 0.56f) else spec.surfaceAlpha,
                if (dark) 0.74f else 0.88f,
                searchSmoothstep(0.10f, 0.85f, progress.coerceIn(0f, 1f)),
            )
            Modifier
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        vibrancy()
                        blur(spec.blurRadius.toPx())
                        val minDim = this.size.minDimension
                        lens(
                            safeLiquidLensHeightPx(spec.refractionHeight.toPx(), minDim, maxRatio = 0.36f),
                            safeLiquidLensAmountPx(spec.refractionAmount.toPx(), minDim, maxRatio = 0.38f),
                            depthEffect = spec.depthEffect,
                            chromaticAberration = false,
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = spec.highlightAlpha * 0.85f) },
                    shadow = { Shadow.Default.copy(radius = 10.dp, alpha = if (dark) 0.24f else 0.13f) },
                    innerShadow = null,
                    onDrawSurface = { drawRect(tintBase.copy(alpha = tintAlpha)) },
                )
                .border(0.6.dp, borderStrokeColor, shape)
        }
        else -> {
            val solid = if (dark) Color(0xFF26282C) else Color(0xFFF0F1F4)
            Modifier
                .shadow(4.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) .36f else .10f), spotColor = Color.Black.copy(alpha = if (dark) .36f else .10f))
                .background(solid, shape)
                .border(0.6.dp, borderStrokeColor, shape)
        }
    }

    val iconTint = lerp(
        if (liquid) (if (dark) Color(0xFFF5F7FA) else Color(0xFF121316)) else scheme.onSurface,
        scheme.onSurfaceVariantSummary,
        searchSmoothstep(0.15f, 0.85f, progress.coerceIn(0f, 1f)),
    )

    Box(
        modifier = Modifier
            .offset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
            .size(width = widthDp, height = heightDp)
            .then(surfaceModifier)
            .clip(shape),
    ) {
        Icon(
            imageVector = ClioSearchIcon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = iconLeftDp)
                .size(iconSizeDp),
        )

        if (frame.fieldContentAlpha > 0.01f) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = frame.fieldContentAlpha }
                    .padding(start = 42.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .semantics { contentDescription = hint },
                    singleLine = true,
                    enabled = enabled,
                    textStyle = MiuixTheme.textStyles.body1.copy(
                        color = scheme.onSurface,
                        fontSize = 15.5.sp,
                    ),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = hint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MiuixTheme.textStyles.body1,
                                    fontSize = 15.sp,
                                    color = scheme.onSurfaceVariantSummary.copy(alpha = 0.78f),
                                )
                            }
                            innerTextField()
                        }
                    },
                )

                AnimatedVisibility(
                    visible = query.isNotEmpty(),
                    enter = fadeIn(tween(120)) + scaleIn(tween(150), initialScale = 0.72f),
                    exit = fadeOut(tween(100)) + scaleOut(tween(120), targetScale = 0.72f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(scheme.onSurface.copy(alpha = if (dark) 0.16f else 0.11f))
                            .clickable(
                                enabled = enabled,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onClear,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Regular.Close,
                            contentDescription = tr("category_search_clear", "清除"),
                            modifier = Modifier.size(14.dp),
                            tint = scheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 统一液态滑动分栏头部：
 * - 所有分栏统一采用「连续液态滑块轨道」语言，支持点击与横向拖滑 + 速度驱动液态拉伸；
 * - 云端空态仅呈现 2 层清爽对齐轨道（作用域 + 5 大音源平台），输入关键词后平滑展开第 3 层自适应宽度可滑分类轨；
 * - 本地模式呈 2 层等高轨道（作用域 + 本地 4 分类），切换云端↔本地时头部高度严格稳定不跳动。
 */
@Composable
private fun LiquidSearchFilterHeader(
    cloudEnabled: Boolean,
    filters: SearchFilterSelection,
    query: String,
    compactLandscape: Boolean,
    onScopeChange: (Boolean) -> Unit,
    onCategoryChange: (SearchCategory) -> Unit,
    onCloudSourceChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categories = when {
        !filters.cloud -> SearchCategory.entries.take(4)
        SearchCloudSources[filters.sourceIndex] != "netease" -> listOf(SearchCategory.ALL, SearchCategory.SONG)
        else -> SearchCategory.entries
    }
    val scopeLabels = listOf(tr("cloud", "云端"), tr("local", "本地"))
    val sourceLabels = listOf(
        tr("netease_short", "网易云"),
        tr("qq_short", "QQ"),
        tr("kuwo_short", "酷我"),
        tr("kugou_short", "酷狗"),
        tr("search_source_all_short", "全部"),
    )
    val showCloudCategories = filters.cloud && shouldShowSearchCategoryTrack(cloud = true, query = query)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 6.dp else 8.dp),
    ) {
        if (compactLandscape) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (cloudEnabled) {
                    LiquidSlidingSegmentedBar(
                        labels = scopeLabels,
                        selectedIndex = if (filters.cloud) 0 else 1,
                        height = 36.dp,
                        primaryStyle = true,
                        onSelect = { idx ->
                            val targetCloud = idx == 0
                            if (targetCloud != filters.cloud) onScopeChange(targetCloud)
                        },
                        modifier = Modifier.width(168.dp),
                    )
                }
                if (filters.cloud) {
                    LiquidSlidingSegmentedBar(
                        labels = sourceLabels,
                        selectedIndex = filters.sourceIndex,
                        height = 36.dp,
                        primaryStyle = false,
                        onSelect = onCloudSourceChange,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    LiquidSlidingSegmentedBar(
                        labels = categories.map { searchCategoryLabel(it) },
                        selectedIndex = categories.indexOf(filters.category).coerceAtLeast(0),
                        height = 36.dp,
                        primaryStyle = false,
                        onSelect = { idx -> categories.getOrNull(idx)?.let(onCategoryChange) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            AnimatedVisibility(
                visible = showCloudCategories,
                enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(110)),
            ) {
                ScrollableLiquidTabBar(
                    labels = categories.map { searchCategoryLabel(it) },
                    selectedIndex = categories.indexOf(filters.category).coerceAtLeast(0),
                    onSelect = { idx -> categories.getOrNull(idx)?.let(onCategoryChange) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            // 第一层：主作用域液态轨道（严格左「云端」右「本地」）
            if (cloudEnabled) {
                LiquidSlidingSegmentedBar(
                    labels = scopeLabels,
                    selectedIndex = if (filters.cloud) 0 else 1,
                    height = 38.dp,
                    primaryStyle = true,
                    onSelect = { idx ->
                        val targetCloud = idx == 0
                        if (targetCloud != filters.cloud) onScopeChange(targetCloud)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // 第二层：云端 5 大音源平台液态轨道 / 本地 4 分类液态轨道（等高 34dp，切源不跳动）
            AnimatedContent(
                targetState = filters.cloud,
                transitionSpec = {
                    fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(120, easing = FastOutSlowInEasing))
                },
                label = "searchSecondaryLiquidTrack",
                modifier = Modifier.fillMaxWidth(),
            ) { isCloud ->
                if (isCloud) {
                    LiquidSlidingSegmentedBar(
                        labels = sourceLabels,
                        selectedIndex = filters.sourceIndex,
                        height = 34.dp,
                        primaryStyle = false,
                        onSelect = onCloudSourceChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val localCategories = SearchCategory.entries.take(4)
                    LiquidSlidingSegmentedBar(
                        labels = localCategories.map { searchCategoryLabel(it) },
                        selectedIndex = localCategories.indexOf(filters.category).coerceAtLeast(0),
                        height = 34.dp,
                        primaryStyle = false,
                        onSelect = { idx -> localCategories.getOrNull(idx)?.let(onCategoryChange) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            // 第三层（仅云端输入关键词后平滑展开）：自适应宽度可横滑液态分类轨道
            AnimatedVisibility(
                visible = showCloudCategories,
                enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
            ) {
                ScrollableLiquidTabBar(
                    labels = categories.map { searchCategoryLabel(it) },
                    selectedIndex = categories.indexOf(filters.category).coerceAtLeast(0),
                    onSelect = { idx -> categories.getOrNull(idx)?.let(onCategoryChange) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 等宽液态滑动分栏轨道（支持点击 + 横向手指拖拽切换 + 速度驱动液态弹性拉伸 + 轻触感反馈）。
 */
@Composable
private fun LiquidSlidingSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    height: Dp,
    primaryStyle: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.isEmpty()) return
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val count = labels.size
    val safeSelected = selectedIndex.coerceIn(0, count - 1)
    val latestOnSelect by rememberUpdatedState(onSelect)

    val positionAnim = remember(count) { Animatable(safeSelected.toFloat(), 0.001f) }
    var directPosition by remember(count) { mutableFloatStateOf(Float.NaN) }
    var lastHapticIndex by remember(count) { mutableIntStateOf(safeSelected) }

    LaunchedEffect(safeSelected, count) {
        if (directPosition.isNaN()) {
            positionAnim.animateTo(safeSelected.toFloat(), LiquidTabSpring)
        }
    }

    val currentPosition = (if (!directPosition.isNaN()) directPosition else positionAnim.value)
        .coerceIn(0f, (count - 1).toFloat())

    val trackBackground = when {
        primaryStyle -> if (dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.055f)
        else -> if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
    }
    val trackBorder = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    val pillColor = when {
        primaryStyle -> if (dark) scheme.surfaceContainerHigh else Color.White
        else -> scheme.primary
    }
    val pillBorder = when {
        primaryStyle -> if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.06f)
        else -> Color.White.copy(alpha = if (dark) 0.18f else 0.24f)
    }
    val selectedTextColor = if (primaryStyle) scheme.onSurface else scheme.onPrimary
    val unselectedTextColor = scheme.onSurfaceVariantSummary

    val dragModifier = if (count >= 2) {
        Modifier.pointerInput(count, rtl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.isConsumed || size.width <= 0) return@awaitEachGesture
                val slop = viewConfiguration.touchSlop
                var dragging = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val delta = change.position - down.position
                        if (!dragging && change.pressed) {
                            if (abs(delta.y) > slop && abs(delta.y) > abs(delta.x)) break
                            dragging = abs(delta.x) >= slop
                        }
                        if (dragging) {
                            val x = if (rtl) size.width - change.position.x else change.position.x
                            val pos = (x * count / size.width - 0.5f).coerceIn(0f, (count - 1).toFloat())
                            directPosition = pos
                            val preview = pos.roundToInt().coerceIn(0, count - 1)
                            if (preview != lastHapticIndex) {
                                lastHapticIndex = preview
                                view.performLightNavigationTick()
                            }
                            change.consume()
                        }
                        if (!change.pressed) {
                            if (dragging) {
                                val target = directPosition.roundToInt().coerceIn(0, count - 1)
                                val snapStart = directPosition
                                directPosition = Float.NaN
                                scope.launch {
                                    positionAnim.snapTo(snapStart)
                                    positionAnim.animateTo(target.toFloat(), LiquidTabSpring)
                                }
                                latestOnSelect(target)
                            }
                            break
                        }
                    }
                } finally {
                    if (!directPosition.isNaN()) {
                        val snapStart = directPosition
                        directPosition = Float.NaN
                        scope.launch {
                            positionAnim.snapTo(snapStart)
                            positionAnim.animateTo(safeSelected.toFloat(), LiquidTabSpring)
                        }
                    }
                }
            }
        }
    } else Modifier

    val innerPad = SearchDesignTokens.TrackInnerPaddingDp.dp
    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(trackBackground)
            .border(0.5.dp, trackBorder, CircleShape)
            .padding(innerPad)
            .then(dragModifier),
    ) {
        val density = LocalDensity.current
        val trackWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val segmentWidthPx = trackWidthPx / count
        val velocityPxPerSec = if (!directPosition.isNaN()) 0f else positionAnim.velocity * segmentWidthPx
        val pillGeometry = computeLiquidPillGeometry(
            leftPx = currentPosition * segmentWidthPx,
            widthPx = segmentWidthPx,
            velocityPxPerSec = velocityPxPerSec,
            trackWidthPx = trackWidthPx,
        )
        val pillWidthDp = with(density) { pillGeometry.widthPx.toDp() }

        // 连续液态滑动指示胶囊（带速度拉伸与顶部柔和液态高光）
        Box(
            modifier = Modifier
                .offset { IntOffset(pillGeometry.leftPx.roundToInt(), 0) }
                .width(pillWidthDp)
                .fillMaxHeight()
                .graphicsLayer { scaleY = pillGeometry.scaleY }
                .shadow(
                    elevation = if (primaryStyle) (if (dark) 2.dp else 3.dp) else 2.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = if (dark) 0.34f else 0.12f),
                    spotColor = Color.Black.copy(alpha = if (dark) 0.34f else 0.12f),
                )
                .clip(CircleShape)
                .background(pillColor)
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (primaryStyle) (if (dark) 0.10f else 0.45f) else 0.18f),
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = if (dark) 0.10f else 0.03f),
                    ),
                )
                .border(0.5.dp, pillBorder, CircleShape),
        )

        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { index, label ->
                val weight = (1f - abs(currentPosition - index)).coerceIn(0f, 1f)
                val textColor = lerp(unselectedTextColor, selectedTextColor, weight)
                val active = weight >= 0.5f
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) {
                            if (index != safeSelected) {
                                lastHapticIndex = index
                                view.performLightNavigationTick()
                                onSelect(index)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = if (primaryStyle) 13.5.sp else 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 自适应宽度的可横滑液态分类轨道：
 * - 精准测量每项在轨道内的偏移与宽度，用双弹簧驱动液态高亮胶囊连续滑移与宽幅自适应；
 * - 滑行过程随实时水平速度产生液态拉伸形变；
 * - 选中偏右侧标签时自动平滑滚动居中至可视区内，无截断或跳闪。
 */
@Composable
private fun ScrollableLiquidTabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.isEmpty()) return
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val view = LocalView.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val safeSelected = selectedIndex.coerceIn(0, labels.lastIndex)

    val itemBounds = remember(labels) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    var contentWidthPx by remember(labels) { mutableFloatStateOf(0f) }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    val leftAnim = remember(labels) { Animatable(0f) }
    val widthAnim = remember(labels) { Animatable(0f) }
    var initialized by remember(labels) { mutableStateOf(false) }

    val targetBounds = itemBounds[safeSelected]
    LaunchedEffect(targetBounds, safeSelected, viewportWidthPx, contentWidthPx) {
        val (targetLeft, targetWidth) = targetBounds ?: return@LaunchedEffect
        if (!initialized || widthAnim.value <= 1f) {
            leftAnim.snapTo(targetLeft)
            widthAnim.snapTo(targetWidth)
            initialized = true
        } else {
            launch { leftAnim.animateTo(targetLeft, LiquidTabSpring) }
            launch { widthAnim.animateTo(targetWidth, LiquidTabSpring) }
        }
        // 自动平滑滚入可视居中区域
        if (viewportWidthPx > 1f && contentWidthPx > viewportWidthPx) {
            val desiredScroll = (targetLeft + targetWidth * 0.5f - viewportWidthPx * 0.5f)
                .coerceIn(0f, (contentWidthPx - viewportWidthPx).coerceAtLeast(0f))
                .roundToInt()
            if (abs(scrollState.value - desiredScroll) > 6) {
                scrollState.animateScrollTo(desiredScroll, tween(240, easing = FastOutSlowInEasing))
            }
        }
    }

    val trackBg = if (dark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.035f)
    val trackBorder = if (dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f)
    val pillBg = scheme.primaryContainer.copy(alpha = if (dark) 0.90f else 0.96f)
    val pillBorder = scheme.primary.copy(alpha = if (dark) 0.24f else 0.16f)
    val innerPad = SearchDesignTokens.TrackInnerPaddingDp.dp

    Box(
        modifier = modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(trackBg)
            .border(0.5.dp, trackBorder, CircleShape)
            .onGloballyPositioned { viewportWidthPx = it.size.width.toFloat() }
            .padding(innerPad),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(scrollState)
                .onGloballyPositioned { contentWidthPx = it.size.width.toFloat() },
        ) {
            if (initialized && widthAnim.value > 1f && contentWidthPx > 1f) {
                val pillGeometry = computeLiquidPillGeometry(
                    leftPx = leftAnim.value,
                    widthPx = widthAnim.value,
                    velocityPxPerSec = leftAnim.velocity,
                    trackWidthPx = contentWidthPx,
                )
                Box(
                    modifier = Modifier
                        .offset { IntOffset(pillGeometry.leftPx.roundToInt(), 0) }
                        .width(with(density) { pillGeometry.widthPx.toDp() })
                        .fillMaxHeight()
                        .graphicsLayer { scaleY = pillGeometry.scaleY }
                        .clip(CircleShape)
                        .background(pillBg)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = if (dark) 0.10f else 0.35f),
                                1f to Color.Transparent,
                            ),
                        )
                        .border(0.5.dp, pillBorder, CircleShape),
                )
            }

            Row(
                modifier = Modifier.fillMaxHeight(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                labels.forEachIndexed { index, label ->
                    val selected = index == safeSelected
                    val textColor by animateColorAsState(
                        targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariantSummary,
                        animationSpec = tween(160),
                        label = "scrollableLiquidTabText",
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .onGloballyPositioned { coords ->
                                val left = coords.positionInParent().x
                                val width = coords.size.width.toFloat()
                                if (width > 1f && itemBounds[index] != (left to width)) {
                                    itemBounds[index] = left to width
                                }
                            }
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                            ) {
                                if (!selected) {
                                    view.performLightNavigationTick()
                                    onSelect(index)
                                }
                            }
                            .padding(horizontal = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 空查询态：
 * - 统一 22dp 大圆角与 12dp 同心圆角规范；
 * - 全程采用稳定的顶部自然流式间距（绝不依赖剩余高度动态居中），保证软键盘弹出/收起时内容 Y 坐标纹丝不动；
 * - 有历史/快捷播放时以整合面板 + 轻盈底部源提示脚注呈现，消除孤立双白卡割裂感。
 */
@Composable
private fun SearchIdleContent(
    cloud: Boolean,
    sourceIndex: Int,
    history: List<String>,
    quickShortcuts: List<SearchQuickShortcut>,
    localLibrarySummary: String,
    currentPlayingKey: String?,
    listState: LazyListState,
    bottomPadding: Dp,
    enabled: Boolean,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onQuickShortcutClick: (SearchQuickShortcut) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val cardColor = searchPanelCardColor(dark)
    val dividerColor = searchPanelDividerColor(dark)
    val sourceLabel = when (SearchCloudSources.getOrNull(sourceIndex)) {
        "qq" -> tr("qq_music", "QQ音乐")
        "kuwo" -> tr("kuwo_music", "酷我音乐")
        "kugou" -> tr("kugou_music", "酷狗音乐")
        "all" -> tr("cloud_source_all", "全部平台")
        else -> tr("netease", "网易云音乐")
    }
    val guideHeadline = if (cloud) {
        tr("category_search_start_cloud", "搜索云端歌曲、歌手或专辑")
    } else {
        tr("category_search_start", "搜索本地歌曲、歌手或专辑")
    }
    val guideSubtitle = if (cloud) {
        tr("search_cloud_source_hint", "当前云端音源：%s").format(sourceLabel)
    } else {
        localLibrarySummary
    }
    val hasContentAboveGuide = history.isNotEmpty() || quickShortcuts.isNotEmpty()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (history.isNotEmpty()) {
            item(key = "history_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("search_recent_title", "最近搜索"),
                            modifier = Modifier.weight(1f),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                        )
                        Text(
                            text = tr("search_clear_all", "清除"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = enabled, onClick = onClearHistory)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SearchCardShape)
                            .background(cardColor)
                            .border(0.6.dp, dividerColor, SearchCardShape),
                    ) {
                        val visibleHistory = history.take(8)
                        visibleHistory.forEachIndexed { idx, term ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = enabled) { onSelectHistory(term) }
                                    .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = ClioSearchIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = scheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = term,
                                    modifier = Modifier.weight(1f),
                                    style = MiuixTheme.textStyles.body1,
                                    fontSize = 14.5.sp,
                                    color = scheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = enabled) { onRemoveHistory(term) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = MiuixIcons.Regular.Close,
                                        contentDescription = tr("search_remove_history", "删除历史记录"),
                                        modifier = Modifier.size(14.dp),
                                        tint = scheme.onSurfaceVariantSummary.copy(alpha = 0.65f),
                                    )
                                }
                            }
                            if (idx < visibleHistory.lastIndex) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 42.dp, end = 14.dp)
                                        .height(0.5.dp)
                                        .background(dividerColor),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (quickShortcuts.isNotEmpty()) {
            item(key = "quick_shortcuts") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (cloud) tr("search_quick_cloud", "最近听过") else tr("search_quick_local", "本地快捷播放"),
                        modifier = Modifier.padding(horizontal = 6.dp),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SearchCardShape)
                            .background(cardColor)
                            .border(0.6.dp, dividerColor, SearchCardShape),
                    ) {
                        val playingRowBg = playingSongRowBackgroundColor(dark, scheme.primary, scheme.onSurface)
                        quickShortcuts.forEachIndexed { idx, item ->
                            val isPlayingShortcut = !currentPlayingKey.isNullOrBlank() && item.songKey == currentPlayingKey
                            val nextIsPlayingShortcut = !currentPlayingKey.isNullOrBlank() &&
                                quickShortcuts.getOrNull(idx + 1)?.songKey == currentPlayingKey
                            val geom = computeGroupedPlayingRowGeometry(idx, quickShortcuts.size)
                            val rowShape = RoundedCornerShape(
                                topStart = geom.topCornerRadiusDp.dp,
                                topEnd = geom.topCornerRadiusDp.dp,
                                bottomEnd = geom.bottomCornerRadiusDp.dp,
                                bottomStart = geom.bottomCornerRadiusDp.dp,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = geom.horizontalInsetDp.dp,
                                        end = geom.horizontalInsetDp.dp,
                                        top = geom.topInsetDp.dp,
                                        bottom = geom.bottomInsetDp.dp,
                                    )
                                    .clip(rowShape)
                                    .background(if (isPlayingShortcut) playingRowBg else Color.Transparent)
                                    .clickable(enabled = enabled) { onQuickShortcutClick(item) }
                                    .padding(horizontal = 6.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (item.artwork.isNotBlank()) {
                                    Artwork(
                                        item.artwork,
                                        Modifier.size(44.dp),
                                        cornerRadius = SearchArtworkRadius,
                                        adaptIrregular = false,
                                        lookupPlaceholder = false,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MiuixTheme.textStyles.body1,
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isPlayingShortcut) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isPlayingShortcut) scheme.primary else scheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.subtitle.isNotBlank()) {
                                        Text(
                                            text = item.subtitle,
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = scheme.onSurfaceVariantSummary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Image(
                                    imageVector = MiuixIcons.Regular.ChevronForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    colorFilter = ColorFilter.tint(scheme.onSurfaceVariantSummary.copy(alpha = 0.65f)),
                                )
                            }
                            if (idx < quickShortcuts.lastIndex && !isPlayingShortcut && !nextIsPlayingShortcut) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = if (item.artwork.isNotBlank()) 68.dp else 14.dp, end = 14.dp)
                                        .height(0.5.dp)
                                        .background(dividerColor),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (hasContentAboveGuide) {
            // 有历史/快捷项时，用轻盈融合的底部源提示替代笨重孤立的第二张白卡，保持整体通透不割裂
            item(key = "scope_guide_inline") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = guideHeadline,
                        style = MiuixTheme.textStyles.footnote2,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                    )
                    if (guideSubtitle.isNotBlank()) {
                        Text(
                            text = guideSubtitle,
                            style = MiuixTheme.textStyles.footnote2,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            // 干净初始空态：固定顶部自然流式留白（不随剩余视口高度动态居中），键盘弹出/收起时 ±0px 零跳动
            item(key = "scope_guide_stable") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp)
                        .clip(SearchCardShape)
                        .background(cardColor)
                        .border(0.6.dp, dividerColor, SearchCardShape)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(SearchIconBoxRadius))
                            .background(scheme.primaryContainer.copy(alpha = if (dark) 0.78f else 0.92f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = ClioSearchIcon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = scheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = guideHeadline,
                            style = MiuixTheme.textStyles.body1,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurface,
                        )
                        if (guideSubtitle.isNotBlank()) {
                            Text(
                                text = guideSubtitle,
                                style = MiuixTheme.textStyles.footnote2,
                                color = scheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 加载态：输入联想建议 + 统一圆角呼吸骨架占位行。 */
@Composable
private fun SearchLoadingContent(
    suggestions: List<SearchSuggestionItem>,
    bottomPadding: Dp,
    onSelectSuggestion: (String) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val cardColor = searchPanelCardColor(dark)
    val dividerColor = searchPanelDividerColor(dark)
    val pulseTransition = rememberInfiniteTransition(label = "searchSkeletonPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = if (dark) 0.10f else 0.06f,
        targetValue = if (dark) 0.20f else 0.13f,
        animationSpec = infiniteRepeatable(
            animation = tween(820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "searchSkeletonAlpha",
    )
    val skeletonTint = scheme.onSurface.copy(alpha = pulseAlpha)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (suggestions.isNotEmpty()) {
            item(key = "suggestions") {
                SearchSuggestionsCard(
                    suggestions = suggestions,
                    cardColor = cardColor,
                    dividerColor = dividerColor,
                    onSelect = onSelectSuggestion,
                )
            }
        }
        item(key = "skeleton") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SearchCardShape)
                    .background(cardColor)
                    .border(0.6.dp, dividerColor, SearchCardShape),
            ) {
                repeat(6) { idx ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(SearchArtworkRadius))
                                .background(skeletonTint),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Box(
                                Modifier
                                    .fillMaxWidth(if (idx % 2 == 0) 0.62f else 0.48f)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(skeletonTint),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(if (idx % 2 == 0) 0.38f else 0.54f)
                                    .height(11.dp)
                                    .clip(RoundedCornerShape(5.5.dp))
                                    .background(skeletonTint),
                            )
                        }
                    }
                    if (idx < 5) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 68.dp, end = 14.dp)
                                .height(0.5.dp)
                                .background(dividerColor),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSuggestionsCard(
    suggestions: List<SearchSuggestionItem>,
    cardColor: Color,
    dividerColor: Color,
    onSelect: (String) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SearchCardShape)
            .background(cardColor)
            .border(0.6.dp, dividerColor, SearchCardShape),
    ) {
        suggestions.forEachIndexed { idx, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(item.text) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = ClioSearchIcon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = scheme.primary.copy(alpha = 0.85f),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.text,
                        style = MiuixTheme.textStyles.body1,
                        fontSize = 14.5.sp,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (idx < suggestions.lastIndex) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 42.dp, end = 14.dp)
                        .height(0.5.dp)
                        .background(dividerColor),
                )
            }
        }
    }
}

/** 错误重试态：稳定顶部流式排布与统一 22dp 大圆角，不随 IME 重算居中跳动。 */
@Composable
private fun SearchErrorContent(
    message: String,
    bottomPadding: Dp,
    onRetry: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val cardColor = searchPanelCardColor(dark)
    val dividerColor = searchPanelDividerColor(dark)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 20.dp, bottom = bottomPadding),
    ) {
        item(key = "error_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SearchCardShape)
                    .background(cardColor)
                    .border(0.6.dp, dividerColor, SearchCardShape)
                    .padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = tr("search_error_subtitle", "请检查网络连接或切换其他音源平台后重试"),
                    style = MiuixTheme.textStyles.footnote2,
                    color = scheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(scheme.primary)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 22.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tr("retry", "重试"),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onPrimary,
                    )
                }
            }
        }
    }
}

/** 空结果态：清晰反馈无结果，统一 22dp/12dp 圆角规范并提供跨源切换。 */
@Composable
private fun SearchEmptyResultsContent(
    query: String,
    cloud: Boolean,
    cloudEnabled: Boolean,
    suggestions: List<SearchSuggestionItem>,
    bottomPadding: Dp,
    onSelectSuggestion: (String) -> Unit,
    onSwitchScope: (Boolean) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val cardColor = searchPanelCardColor(dark)
    val dividerColor = searchPanelDividerColor(dark)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "empty_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SearchCardShape)
                    .background(cardColor)
                    .border(0.6.dp, dividerColor, SearchCardShape)
                    .padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(SearchIconBoxRadius))
                        .background(scheme.onSurface.copy(alpha = if (dark) 0.10f else 0.06f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = ClioSearchIcon,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = scheme.onSurfaceVariantSummary,
                    )
                }
                Text(
                    text = tr("category_search_no_results", "没有找到匹配的音乐"),
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (cloud) {
                        tr("search_empty_cloud_hint", "未找到与「%s」相关的云端结果，可切换上方音源平台或试试本地搜索").format(query.trim())
                    } else {
                        tr("search_empty_local_hint", "本地曲库中未找到「%s」，试试其他关键词或切换到云端搜索").format(query.trim())
                    },
                    style = MiuixTheme.textStyles.footnote2,
                    color = scheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
                if (cloudEnabled) {
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(scheme.primaryContainer.copy(alpha = if (dark) 0.85f else 0.95f))
                            .clickable { onSwitchScope(!cloud) }
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = if (cloud) {
                                tr("search_try_local", "在本地曲库中搜索")
                            } else {
                                tr("search_try_cloud", "在云端曲库中搜索")
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
        if (suggestions.isNotEmpty()) {
            item(key = "empty_suggestions") {
                SearchSuggestionsCard(
                    suggestions = suggestions,
                    cardColor = cardColor,
                    dividerColor = dividerColor,
                    onSelect = onSelectSuggestion,
                )
            }
        }
    }
}

/** 结果态：Apple Music 风格分组卡片列表（统一 22dp/12dp 同心圆角）+ 当前播歌行内高亮 + 原地分页加载更多。 */
@Composable
private fun SearchResultsContent(
    category: SearchCategory,
    results: List<HomeSearchResult>,
    hasMore: Boolean,
    loadingMore: Boolean,
    currentPlayingKey: String?,
    listState: LazyListState,
    bottomPadding: Dp,
    enabled: Boolean,
    onResultClick: (HomeSearchResult) -> Unit,
    onResultMore: (HomeSearchResult) -> (() -> Unit)?,
    onLoadMore: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val cardColor = searchPanelCardColor(dark)
    val dividerColor = searchPanelDividerColor(dark)
    val sections = remember(category, results) { groupSearchResultsByCategory(category, results) }
    val showSectionHeaders = sections.size > 1

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        sections.forEach { section ->
            if (showSectionHeaders) {
                item(key = "header_${section.category.name}") {
                    Text(
                        text = searchCategoryLabel(section.category),
                        modifier = Modifier.padding(start = 6.dp, top = 2.dp),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                }
            }
            item(key = "group_${section.category.name}") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SearchCardShape)
                        .background(cardColor)
                        .border(0.6.dp, dividerColor, SearchCardShape),
                ) {
                    section.items.forEachIndexed { idx, result ->
                        val isPlayingRow = !currentPlayingKey.isNullOrBlank() && result.songKey == currentPlayingKey
                        val nextIsPlayingRow = !currentPlayingKey.isNullOrBlank() &&
                            section.items.getOrNull(idx + 1)?.songKey == currentPlayingKey
                        AppleMusicSearchResultRow(
                            result = result,
                            index = idx,
                            itemCount = section.items.size,
                            showScopeTag = !showSectionHeaders && category == SearchCategory.ALL,
                            isCurrentSong = isPlayingRow,
                            enabled = enabled,
                            onClick = { onResultClick(result) },
                            onMore = onResultMore(result),
                        )
                        if (idx < section.items.lastIndex && !isPlayingRow && !nextIsPlayingRow) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = if (result.artwork.isNotBlank()) 68.dp else 14.dp, end = 14.dp)
                                    .height(0.5.dp)
                                    .background(dividerColor),
                            )
                        }
                    }
                }
            }
        }

        if (hasMore) {
            item(key = "load_more") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(cardColor)
                            .border(0.6.dp, dividerColor, CircleShape)
                            .clickable(enabled = enabled && !loadingMore, onClick = onLoadMore)
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (loadingMore) tr("search_loading_more", "正在加载更多…") else tr("load_more", "加载更多"),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (loadingMore) scheme.onSurfaceVariantSummary else scheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppleMusicSearchResultRow(
    result: HomeSearchResult,
    index: Int,
    itemCount: Int,
    showScopeTag: Boolean,
    isCurrentSong: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onMore: (() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val isArtist = result.category == SearchCategory.ARTIST
    val rowInteraction = remember { MutableInteractionSource() }
    val moreInteraction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.5f
    val geom = remember(index, itemCount) { computeGroupedPlayingRowGeometry(index, itemCount) }
    val rowShape = remember(geom) {
        RoundedCornerShape(
            topStart = geom.topCornerRadiusDp.dp,
            topEnd = geom.topCornerRadiusDp.dp,
            bottomEnd = geom.bottomCornerRadiusDp.dp,
            bottomStart = geom.bottomCornerRadiusDp.dp,
        )
    }
    val playingRowBg = playingSongRowBackgroundColor(dark, colors.primary, colors.onSurface)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = geom.horizontalInsetDp.dp,
                end = geom.horizontalInsetDp.dp,
                top = geom.topInsetDp.dp,
                bottom = geom.bottomInsetDp.dp,
            )
            .heightIn(min = 58.dp)
            .clip(rowShape)
            .background(if (isCurrentSong) playingRowBg else Color.Transparent)
            .clickable(
                interactionSource = rowInteraction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(start = 6.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (result.artwork.isNotBlank()) {
            Artwork(
                result.artwork,
                Modifier.size(46.dp),
                cornerRadius = if (isArtist) 23.dp else SearchArtworkRadius,
                adaptIrregular = false,
                lookupPlaceholder = false,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = if (result.artwork.isNotBlank()) 12.dp else 4.dp, end = 8.dp),
        ) {
            Text(
                text = result.title,
                style = MiuixTheme.textStyles.body1,
                fontSize = 15.sp,
                fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                color = (if (isCurrentSong) colors.primary else colors.onSurface).copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (result.description.isNotBlank() || result.showVipBadge || (showScopeTag && result.scopes.isNotBlank())) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (result.showVipBadge) {
                        SongVipBadge(colors.primary.copy(alpha = alpha))
                    }
                    val subtitleText = buildString {
                        if (showScopeTag && result.scopes.isNotBlank()) {
                            append(result.scopes)
                            if (result.description.isNotBlank()) append(" · ")
                        }
                        append(result.description)
                    }
                    if (subtitleText.isNotBlank()) {
                        Text(
                            text = subtitleText,
                            style = MiuixTheme.textStyles.footnote2,
                            color = colors.onSurfaceVariantSummary.copy(alpha = alpha),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (onMore != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = moreInteraction,
                        indication = null,
                        enabled = enabled,
                        onClick = onMore,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = ClioMoreHorizontalIcon,
                    contentDescription = tr("song_actions", "歌曲操作"),
                    modifier = Modifier.size(18.dp),
                    tint = colors.onSurfaceVariantSummary.copy(alpha = alpha),
                )
            }
        } else {
            Box(
                modifier = Modifier.size(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    imageVector = MiuixIcons.Regular.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    colorFilter = ColorFilter.tint(colors.onSurfaceVariantSummary.copy(alpha = alpha * 0.72f)),
                )
            }
        }
    }
}

@Composable
private fun searchPanelCardColor(dark: Boolean): Color {
    val uiStyle = LocalAppUiStyle.current
    return when (uiStyle) {
        AppUiStyle.ONE -> Color(rememberActiveOneUiPalette().card)
        AppUiStyle.MATERIAL -> rememberActiveExpressiveScheme().surfaceContainerLow
        AppUiStyle.HYPER -> if (dark) Color(0xFF1E2024).copy(alpha = 0.88f) else Color.White.copy(alpha = 0.92f)
    }
}

@Composable
private fun searchPanelDividerColor(dark: Boolean): Color {
    val uiStyle = LocalAppUiStyle.current
    return when (uiStyle) {
        AppUiStyle.ONE -> Color(rememberActiveOneUiPalette().divider)
        AppUiStyle.MATERIAL -> rememberActiveExpressiveScheme().outlineVariant.copy(alpha = 0.35f)
        AppUiStyle.HYPER -> if (dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.065f)
    }
}

/** 车机版既有搜索浮层（保持车机横屏布局与行为不变）。 */
@Composable
internal fun HomeSearchOverlay(
    expanded: Boolean,
    navigationStyle: String,
    interactionEnabled: Boolean = true,
    bottomChromeInset: Dp,
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<HomeSearchResult>,
    searching: Boolean,
    filters: SearchFilterSelection,
    filterContent: (@Composable () -> Unit)? = null,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onClosed: () -> Unit,
    onProgress: (Float) -> Unit,
) {
    val motion = remember { Animatable(0f) }
    val latestOnClosed by rememberUpdatedState(onClosed)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded) {
        if (!expanded) { focus.clearFocus(); keyboard?.hide() }
        motion.animateTo(if (expanded) 1f else 0f, tween(480, easing = FastOutSlowInEasing))
        if (!expanded) latestOnClosed()
    }
    BackHandler(enabled = interactionEnabled) { onDismiss() }
    val base = LocalToolbarBackdrop.current ?: rememberLayerBackdrop()
    val resultsBackdrop = rememberLayerBackdrop()
    val foregroundBackdrop = rememberCombinedBackdrop(base, resultsBackdrop)
    val density = LocalDensity.current
    val searchTitle = tr("category_search_title", "搜索")
    val progress = motion.value
    SideEffect { onProgress(progress) }
    val contentAlpha = searchPhase(progress, .08f, .95f)
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val dark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val colorStyle = LocalAppInterfaceStyle.current == AppInterfaceStyle.COLOR
    val surface = MiuixTheme.colorScheme.surfaceContainer
    BoxWithConstraints(
        Modifier.fillMaxSize().then(
            if (BuildConfig.CLIO_CAR_EDITION) Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            ) else Modifier
        ).semantics { paneTitle = searchTitle },
    ) {
        val layout = LocalAuraLayout.current
        val carLandscape = BuildConfig.CLIO_CAR_EDITION && layout.landscape
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val fieldTop = if (carLandscape) topInset + 10.dp else topInset + 64.dp
        var filtersHeightPx by remember { mutableStateOf(0) }
        val filtersHeight = with(density) { filtersHeightPx.toDp() }
        val fieldWidth = if (carLandscape) minOf(maxWidth * 0.34f, 440.dp) else minOf(maxWidth - 32.dp, 560.dp)
        val fieldLeft = if (carLandscape) layout.pageMargin else (maxWidth - fieldWidth) / 2
        val filtersX = if (carLandscape) (fieldLeft + fieldWidth + 16.dp).coerceAtMost((maxWidth - layout.pageMargin).coerceAtLeast(fieldLeft)) else 0.dp
        val filtersWidth = if (carLandscape) (maxWidth - filtersX - layout.pageMargin).coerceAtLeast(1.dp) else maxWidth
        val headerBottom = if (carLandscape) fieldTop + maxOf(56.dp, filtersHeight) + 4.dp else fieldTop + 64.dp + filtersHeight
        val headerFadeEnd = if (carLandscape) fieldTop + maxOf(56.dp, filtersHeight) + 12.dp else fieldTop + 72.dp + filtersHeight
        val carResultColumns = when {
            !carLandscape -> 0
            maxWidth >= 1500.dp -> 3
            maxWidth >= 680.dp -> 2
            else -> 1
        }
        val bottomInset = WindowInsets(bottom = (bottomChromeInset + 8.dp).coerceAtLeast(0.dp))
            .union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface.copy(alpha = .26f * progress))
            .clickable(interactionSource = null, indication = null, onClick = onDismiss)
            .clearAndSetSemantics {})
        Box(Modifier.fillMaxSize()
            .windowInsetsPadding(bottomInset)
            .clipToBounds()
            .graphicsLayer {
                alpha = contentAlpha
                translationY = (1f - contentAlpha) * 18.dp.toPx()
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .contentBlur(((1f - contentAlpha) * 6f).dp)
            .drawWithContent {
                if (size.height <= 0f) return@drawWithContent
                drawContent()
                val start = with(density) { (fieldTop - if (carLandscape) 12.dp else 24.dp).toPx() } / size.height
                val end = with(density) { headerFadeEnd.toPx() } / size.height
                drawRect(Brush.verticalGradient(
                    0f to Color.Transparent,
                    start.coerceIn(0f, 1f) to Color.Transparent,
                    end.coerceIn(0f, 1f) to Color.White,
                    1f to Color.White,
                ), blendMode = BlendMode.DstIn)
                drawRect(
                    Brush.verticalGradient(
                        colors = listOf(Color.White, Color.Transparent),
                        startY = (size.height - 12.dp.toPx()).coerceAtLeast(0f),
                        endY = size.height,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            .layerBackdrop(resultsBackdrop)) {
            AnimatedContent(
                targetState = SearchPanelState(filters, SearchResultsState(query, searching, results)),
                contentKey = { it.filters },
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val direction = if (targetState.filters.isAfter(initialState.filters)) {
                        AnimatedContentTransitionScope.SlideDirection.Start
                    } else {
                        AnimatedContentTransitionScope.SlideDirection.End
                    }
                    (slideIntoContainer(direction, SearchFilterSpring) togetherWith
                        slideOutOfContainer(direction, SearchFilterSpring)).using(null)
                },
                label = "searchFilterPanel",
            ) { panel ->
                val activePanel = panel.filters == filters
                AnimatedContent(
                    targetState = panel.results,
                    contentKey = { Triple(it.query, it.searching, it.results.map { result -> result.key }) },
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInVertically(tween(320, easing = FastOutSlowInEasing)) { with(density) { 18.dp.roundToPx() } })
                            .togetherWith(fadeOut(tween(180)) + slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { with(density) { -8.dp.roundToPx() } })
                            .using(SizeTransform(clip = false))
                    },
                    label = "searchResults",
                ) { snapshot ->
                    val listState = rememberLazyListState()
                    val resultBlur by transition.animateFloat(transitionSpec = { tween(260) }, label = "searchResultBlur") {
                        if (it == EnterExitState.Visible) 0f else 6f
                    }
                    val listPadding = PaddingValues(
                        start = if (carLandscape) layout.pageMargin else fieldLeft,
                        end = if (carLandscape) layout.pageMargin else fieldLeft,
                        top = if (carLandscape) headerBottom + 12.dp else fieldTop + 80.dp + filtersHeight,
                        bottom = 16.dp,
                    )
                    val resultEnabled: (HomeSearchResult) -> Boolean = { result ->
                        activePanel && interactionEnabled && (enabled || !result.requiresService) &&
                            expanded && contentAlpha > .98f && snapshot.query == query
                    }
                    val onResultClick: (HomeSearchResult) -> Unit = { result ->
                        focus.clearFocus()
                        keyboard?.hide()
                        result.onClick()
                    }
                    val onResultMore: (HomeSearchResult) -> (() -> Unit)? = { result ->
                        result.onMore?.let { openActions ->
                            {
                                focus.clearFocus()
                                keyboard?.hide()
                                openActions()
                            }
                        }
                    }
                    val scrollEnabled = activePanel && expanded && contentAlpha > .98f
                    if (carResultColumns > 0) {
                        val gridState = rememberLazyGridState()
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(carResultColumns),
                            modifier = Modifier.fillMaxSize().contentBlur(resultBlur.dp),
                            state = gridState,
                            userScrollEnabled = scrollEnabled,
                            contentPadding = listPadding,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (snapshot.searching && snapshot.query.isNotBlank()) {
                                item(key = "searching", span = { GridItemSpan(maxLineSpan) }) {
                                    SearchMessageCard(base, navigationStyle, material, dark, colorStyle, tr("searching", "正在搜索…"))
                                }
                            } else if (snapshot.query.isBlank() || (!snapshot.searching && snapshot.results.isEmpty())) {
                                item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
                                    SearchMessageCard(base, navigationStyle, material, dark, colorStyle, searchEmptyMessage(snapshot, filters.cloud))
                                }
                            } else if (!snapshot.searching) {
                                gridItems(
                                    items = snapshot.results,
                                    key = { it.key },
                                    span = { result -> GridItemSpan(if (result.key == "more") maxLineSpan else 1) },
                                ) { result ->
                                    SearchResultCard(base, navigationStyle, material, dark, colorStyle,
                                        result, resultEnabled(result), onResultClick, onResultMore)
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize().contentBlur(resultBlur.dp),
                            state = listState,
                            userScrollEnabled = scrollEnabled,
                            contentPadding = listPadding,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (snapshot.searching && snapshot.query.isNotBlank()) {
                                item("searching") {
                                    SearchGlassCard(base, navigationStyle, material, dark, colorStyle) {
                                        Text(tr("searching", "正在搜索…"), modifier = Modifier.padding(20.dp), style = MiuixTheme.textStyles.body2)
                                    }
                                }
                            } else if (snapshot.query.isBlank() || (!snapshot.searching && snapshot.results.isEmpty())) {
                                item("message") {
                                    SearchMessageCard(base, navigationStyle, material, dark, colorStyle, searchEmptyMessage(snapshot, filters.cloud))
                                }
                            } else if (!snapshot.searching) items(snapshot.results, key = { it.key }) { result ->
                                SearchResultCard(base, navigationStyle, material, dark, colorStyle,
                                    result, resultEnabled(result), onResultClick, onResultMore)
                            }
                        }
                    }
                }
            }
        }
        if (LocalAdvancedMaterialEnabled.current) {
            Box(
                Modifier.fillMaxWidth().height(headerBottom + 48.dp)
                    .graphicsLayer { alpha = contentAlpha }
                    .drawPlainBackdrop(
                        backdrop = foregroundBackdrop, shape = { RectangleShape },
                        effects = {
                            blur(3.6.dp.toPx())
                            runtimeShaderEffect("search-header-fade", SearchHeaderFadeShader, "content") {
                                setFloatUniform("height", size.height)
                                setFloatUniform("fadeHeight", 104.dp.toPx())
                            }
                        },
                    ),
            )
        }
        val scrimHeight = headerBottom + 18.dp
        Box(
            Modifier.fillMaxWidth().height(scrimHeight)
                .graphicsLayer { alpha = contentAlpha }
                .background(
                    Brush.verticalGradient(
                        0f to surface,
                        (headerBottom / scrimHeight).coerceIn(0f, 1f) to surface,
                        1f to surface.copy(alpha = 0f),
                    ),
                ),
        )
        if (!carLandscape) {
            Text(searchTitle,
                modifier = Modifier.offset(y = topInset + 12.dp).fillMaxWidth().height(40.dp)
                    .searchContentMotion(contentAlpha).wrapContentSize(Alignment.Center),
                style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.onSurface,
            )
        }
        NavigationAppSearchField(
            query = query, onQueryChange = onQueryChange,
            modifier = Modifier.offset(fieldLeft, fieldTop).width(fieldWidth)
                .searchContentMotion(contentAlpha)
                .searchGlass(foregroundBackdrop, RoundedCornerShape(50), surface, navigationStyle, material, dark, colorStyle),
            hint = tr("category_search_placeholder", "搜索歌曲、艺术家或专辑"),
            floating = false, drawSurface = false,
            requestFocus = interactionEnabled && expanded && progress > .96f, enabled = interactionEnabled && expanded && progress > .96f,
        )
        if (filterContent != null) {
            Box(
                Modifier.offset(x = filtersX, y = if (carLandscape) fieldTop else fieldTop + 64.dp)
                    .width(filtersWidth)
                    .onGloballyPositioned { filtersHeightPx = it.size.height }
                    .searchContentMotion(contentAlpha),
            ) {
                CompositionLocalProvider(LocalToolbarBackdrop provides foregroundBackdrop) { filterContent() }
            }
        }
    }
}

private fun searchEmptyMessage(snapshot: SearchResultsState, cloud: Boolean): String = when {
    snapshot.query.isBlank() -> if (cloud) {
        tr("category_search_start_cloud", "搜索云端歌曲、歌手或专辑")
    } else {
        tr("category_search_start", "搜索本地歌曲、歌手或专辑")
    }
    else -> tr("category_search_no_results", "没有找到匹配的音乐")
}

@Composable
private fun SearchMessageCard(
    base: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    message: String,
) {
    SearchGlassCard(base, navigationStyle, material, dark, colorStyle) {
        Text(
            message,
            modifier = Modifier.padding(20.dp),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SearchResultCard(
    base: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    result: HomeSearchResult,
    enabled: Boolean,
    onClick: (HomeSearchResult) -> Unit,
    onMore: (HomeSearchResult) -> (() -> Unit)?,
) {
    SearchGlassCard(base, navigationStyle, material, dark, colorStyle) {
        SearchResultPreference(
            result = result,
            enabled = enabled,
            onClick = { onClick(result) },
            onMore = onMore(result),
        )
    }
}

@Composable
private fun SearchResultPreference(
    result: HomeSearchResult,
    enabled: Boolean,
    onClick: () -> Unit,
    onMore: (() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val moreInteraction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else .38f
    val car = BuildConfig.CLIO_CAR_EDITION
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (car) 66.dp else 58.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(start = 10.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (result.artwork.isNotBlank()) {
            Artwork(
                result.artwork,
                Modifier.size(if (car) 52.dp else 46.dp),
                cornerRadius = 12.dp,
                adaptIrregular = false,
                lookupPlaceholder = false,
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(
                result.title,
                style = MiuixTheme.textStyles.body1,
                color = colors.onSurface.copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (result.description.isNotBlank() || result.showVipBadge) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (result.showVipBadge) {
                        SongVipBadge(colors.primary.copy(alpha = alpha))
                    }
                    if (result.description.isNotBlank()) {
                        Text(
                            result.description,
                            style = MiuixTheme.textStyles.footnote2,
                            color = colors.onSurfaceVariantSummary.copy(alpha = alpha),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (result.scopes.isNotBlank()) {
            Text(
                result.scopes,
                modifier = Modifier.widthIn(max = 60.dp).padding(end = 4.dp),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary.copy(alpha = alpha),
                maxLines = 1,
            )
        }
        result.iconRes?.let { resource ->
            Image(
                painter = painterResource(resource),
                contentDescription = null,
                modifier = Modifier.padding(horizontal = 4.dp).size(16.dp),
                colorFilter = ColorFilter.tint(colors.primary.copy(alpha = alpha)),
            )
        }
        Box(
            modifier = Modifier
                .size(if (car) 44.dp else 36.dp)
                .clip(CircleShape)
                .then(
                    if (onMore != null) {
                        Modifier.clickable(
                            interactionSource = moreInteraction,
                            indication = null,
                            enabled = enabled,
                            onClick = onMore,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = if (onMore != null) tr("song_actions", "歌曲操作") else null,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(colors.onSurfaceVariantSummary.copy(alpha = alpha)),
            )
        }
    }
}

private fun Modifier.searchContentMotion(alpha: Float): Modifier =
    graphicsLayer { this.alpha = alpha; translationY = (1f - alpha) * 18.dp.toPx() }
        .contentBlur(((1f - alpha) * 6f).dp)

/** 光学严格居中的 Clio 原创搜索图标：外包框 [5.1..18.9]，几何与视觉重心均落于 (12, 12)。 */
internal val ClioSearchIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ClioSearch",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 镜圈：圆心 (10.75, 10.75)，半径 5.65 -> 左/上边界 5.10，右/下边界 16.40
            moveTo(16.40f, 10.75f)
            arcTo(5.65f, 5.65f, 0f, isMoreThanHalf = true, isPositiveArc = true, 5.10f, 10.75f)
            arcTo(5.65f, 5.65f, 0f, isMoreThanHalf = true, isPositiveArc = true, 16.40f, 10.75f)
            close()
            // 手柄：从镜圈 45° 外缘 (14.82, 14.82) 延伸至 (18.90, 18.90)
            moveTo(14.82f, 14.82f)
            lineTo(18.90f, 18.90f)
        }
    }.build()
}

/** Fixed square measurement (or 1:1 container fill) and one circular surface for every search/close action. */
@Composable
internal fun SearchRoundButton(
    backdrop: Backdrop,
    size: Dp,
    primary: Boolean,
    closeProgress: Float,
    navigationStyle: String,
    icon: ImageVector? = null,
    iconRes: Int? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motionAlpha: Float = 1f,
    motionBlur: Dp = 0.dp,
    fillContainer: Boolean = false,
    onClick: () -> Unit,
) {
    val chromeStyle = resolveBottomBarChromeUiStyle(navigationStyle)
    if (iconRes == null && chromeStyle == AppUiStyle.ONE) {
        OneUiSearchButton(
            size = size,
            primary = primary,
            closeProgress = closeProgress,
            icon = icon,
            modifier = modifier,
            enabled = enabled,
            motionAlpha = motionAlpha,
            onClick = onClick,
        )
        return
    }
    if (iconRes == null && chromeStyle == AppUiStyle.MATERIAL) {
        MaterialExpressiveSearchButton(
            size = size,
            primary = primary,
            closeProgress = closeProgress,
            icon = icon,
            modifier = modifier,
            enabled = enabled,
            motionAlpha = motionAlpha,
            onClick = onClick,
        )
        return
    }
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val colorStyle = LocalAppInterfaceStyle.current == AppInterfaceStyle.COLOR
    val dark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "searchActionHighlight")
    val highlightAlpha = material.light(when (navigationStyle) {
        "color_os" -> if (colorStyle) .92f else .70f
        "liquid_glass" -> Highlight.Default.alpha
        "harmony_os_floating" -> (if (dark) .78f else .96f) * (.72f + .28f * press)
        "hyper_os_floating" -> if (dark) .78f else .96f
        else -> .70f
    })
    val scope = rememberCoroutineScope()
    val drag = remember(scope) {
        DampedDragAnimation(scope, 0f, -1f..1f, .001f, 1f, 1.08f,
            onDragStopped = { animateToValue(0f) },
            onDrag = { size, amount -> updateValue((targetValue + amount.x / size.width.coerceAtLeast(1)).coerceIn(-1f, 1f)) })
    }
    val highlight = remember(scope) { InteractiveHighlight(scope) { size, offset ->
        Offset(offset.x.coerceIn(0f, size.width), offset.y.coerceAtLeast(0f).coerceAtMost(size.height))
    } }
    val liquid = navigationStyle == "liquid_glass"
    val harmony = navigationStyle == "harmony_os_floating"
    val floating = harmony || navigationStyle == "hyper_os_floating"
    val advancedMaterial = LocalAdvancedMaterialEnabled.current
    val useEffects = advancedMaterial && isRuntimeShaderSupported()
    val baseTint = when {
        primary -> MiuixTheme.colorScheme.primary.copy(alpha = if (useEffects) .42f else 1f)
        !advancedMaterial -> if (dark) Color(0xFF242424) else Color(0xFFF5F5F5)
        liquid -> (if (dark) Color(0xFF121212) else Color(0xFFFAFAFA)).copy(alpha = .4f)
        !useEffects -> (if (dark) Color(0xFF242424) else Color(0xFFF5F5F5))
            .copy(alpha = if (dark) .88f else .82f)
        else -> (if (dark) Color.Black else Color(0xFFF5F5F5))
            .copy(alpha = if (harmony) { if (dark) .36f else .48f } else { if (dark) .30f else .42f })
    }
    val tint = if (advancedMaterial) baseTint.copy(alpha = material.alpha(baseTint.alpha)) else baseTint
    val surface = if (useEffects) Modifier.drawBackdrop(
        backdrop = backdrop, shape = { CircleShape },
        effects = {
            vibrancy()
            blur((if (colorStyle) 16f else if (liquid) 3f * 8f / 18f else 18f * if (harmony) .29f else .24f).dp.toPx() * material.blur / 100f)
            val boost = if (harmony) 1f + .3f * press * material.pressBoost / 100f else 1f
            val minDim = this.size.minDimension
            val rawHeight = (if (liquid) 24.dp else 16.dp).toPx() * boost * material.thickness / 100f
            val rawAmount = if (colorStyle) 0f else (if (liquid) 24.dp else 32.dp).toPx() * boost * material.refraction / 100f
            lens(
                safeLiquidLensHeightPx(rawHeight, minDim, maxRatio = if (liquid) 0.40f else 0.44f),
                safeLiquidLensAmountPx(rawAmount, minDim, maxRatio = if (liquid) 0.42f else 0.56f),
                depthEffect = !liquid,
                chromaticAberration = material.dispersion ?: false,
            )
        },
        highlight = { Highlight.Default.copy(alpha = highlightAlpha) },
        shadow = { Shadow.Default }, innerShadow = null,
        layerBlock = {
            scaleX = drag.scaleX
            scaleY = drag.scaleY
            translationX = drag.value * 5.dp.toPx()
        },
        onDrawSurface = {
            drawRect(tint)
            if (liquid && !primary) {
                val coreColor = if (dark) Color(0xFF141518) else Color.White
                val coreCenterAlpha = (if (dark) 0.36f else 0.44f) * (material.opacity / 100f).coerceIn(0.75f, 1.2f)
                val coreEdgeAlpha = if (dark) 0.04f else 0.06f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to coreColor.copy(alpha = coreCenterAlpha.coerceIn(0f, 0.58f)),
                        0.60f to coreColor.copy(alpha = (coreCenterAlpha * 0.80f).coerceIn(0f, 0.48f)),
                        0.88f to coreColor.copy(alpha = coreEdgeAlpha),
                        1.0f to Color.Transparent,
                        center = Offset(this.size.width / 2f, this.size.height / 2f),
                        radius = this.size.minDimension / 2f,
                    ),
                )
            }
        },
    ) else Modifier.background(tint, CircleShape)
    val outerShadow = if (floating) Modifier.shadow(
        elevation = 6.dp, shape = CircleShape, clip = false,
        ambientColor = Color.Black.copy(alpha = .35f), spotColor = Color.Black.copy(alpha = .35f),
    ) else Modifier
    val iconColor = when {
        primary -> MiuixTheme.colorScheme.onPrimary
        liquid -> if (dark) Color(0xFFF5F7FA) else Color(0xFF121316)
        else -> MiuixTheme.colorScheme.onSurface
    }
    val resolvedIcon = icon ?: if (liquid) ClioSearchIcon else MiuixIcons.Regular.Search
    val iconDrawSize = if (liquid && iconRes == null) 22.dp else 24.dp
    val iconBlur = sin(PI.toFloat() * closeProgress).coerceAtLeast(0f) * 5f
    val shadowSpace = 64.dp
    val renderButton: @Composable BoxScope.(Dp) -> Unit = { actualSize ->
        Box(
            Modifier.matchParentSize().wrapContentSize(Alignment.Center, unbounded = true)
                .requiredSize(actualSize + shadowSpace * 2)
                .graphicsLayer { alpha = motionAlpha }
                .then(if (motionBlur > 0.05.dp) Modifier.contentBlur(motionBlur, edgeTreatment = BlurredEdgeTreatment.Unbounded) else Modifier)
                .padding(shadowSpace)
                .then(outerShadow).then(surface)
                .clip(CircleShape).then(drag.modifier).then(highlight.gestureModifier).then(highlight.modifier)
                .clickable(enabled = enabled, interactionSource = interactions, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (iconRes != null) {
                Image(painterResource(iconRes), tr("next_track", "下一曲"),
                    Modifier.size(24.dp).graphicsLayer { alpha = 1f - closeProgress }.contentBlur(iconBlur.dp),
                    colorFilter = ColorFilter.tint(iconColor))
            } else {
                Icon(resolvedIcon, if (closeProgress < .5f) tr("category_search_open", "搜索音乐") else null,
                    Modifier.size(iconDrawSize).graphicsLayer { alpha = 1f - closeProgress }.contentBlur(iconBlur.dp), tint = iconColor)
            }
            Icon(MiuixIcons.Regular.Close, if (closeProgress >= .5f) tr("category_search_close", "关闭搜索") else null,
                Modifier.size(24.dp).graphicsLayer { alpha = closeProgress }.contentBlur(iconBlur.dp), tint = iconColor)
        }
    }
    if (fillContainer) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            renderButton(minOf(maxWidth, maxHeight))
        }
    } else {
        Box(modifier.requiredSize(size)) {
            renderButton(size)
        }
    }
}

@Composable
private fun Modifier.searchGlass(
    backdrop: Backdrop,
    shape: Shape,
    surfaceColor: Color,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
): Modifier {
    if (navigationStyle == "material") {
        val tone = if (dark) Color(0xFF282430) else Color(0xFFECE6F0)
        return shadow(6.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) .4f else .15f), spotColor = Color.Black.copy(alpha = if (dark) .4f else .15f))
            .background(tone, shape)
    }
    if (!LocalAdvancedMaterialEnabled.current) {
        val solidTone = if (dark) Color(0xFF242424) else Color(0xFFF5F5F5)
        return background(solidTone, shape)
    }
    val spec = resolveFloatingGlassMaterialSpec(navigationStyle, material, dark, colorStyle)
    val tint = surfaceColor.copy(alpha = spec.surfaceAlpha)
    return if (isRuntimeShaderSupported()) drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = {
            vibrancy()
            blur(spec.blurRadius.toPx())
            lens(
                spec.refractionHeight.toPx(),
                spec.refractionAmount.toPx(),
                depthEffect = spec.depthEffect,
                chromaticAberration = spec.chromaticAberration,
            )
        },
        highlight = { Highlight.Default.copy(alpha = spec.highlightAlpha) },
        shadow = { Shadow.Default.copy(radius = 8.dp, alpha = .12f) }, innerShadow = null,
        onDrawSurface = { drawRect(tint) },
    ) else background(tint, shape)
}

@Composable
private fun SearchGlassCard(
    backdrop: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (navigationStyle == "one" || LocalAppUiStyle.current == AppUiStyle.ONE) {
        val palette = rememberActiveOneUiPalette()
        val oneShape = RoundedCornerShape(OneUiCardRadius)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(BorderStroke(0.75.dp, Color(palette.divider)), oneShape),
            cornerRadius = OneUiCardRadius,
            colors = CardDefaults.defaultColors(color = Color(palette.card)),
            content = content,
        )
        return
    }
    if (navigationStyle == "material" || LocalAppUiStyle.current == AppUiStyle.MATERIAL) {
        val scheme = rememberActiveExpressiveScheme()
        val m3Shape = RoundedCornerShape(24.dp)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = .28f)), m3Shape),
            cornerRadius = 24.dp,
            colors = CardDefaults.defaultColors(color = scheme.surfaceContainerLow),
            content = content,
        )
        return
    }
    val shape = RoundedCornerShape(22.5.dp)
    val scope = rememberCoroutineScope()
    val highlight = remember(scope) { InteractiveHighlight(scope) { size, offset ->
        Offset(offset.x.coerceIn(0f, size.width), offset.y.coerceIn(0f, size.height))
    } }
    val surface = MiuixTheme.colorScheme.surfaceContainer
    Card(modifier = Modifier.fillMaxWidth().searchGlass(backdrop, shape, surface, navigationStyle, material, dark, colorStyle)
        .clip(shape).then(highlight.gestureModifier).then(highlight.modifier),
        cornerRadius = 22.5.dp, colors = CardDefaults.defaultColors(color = Color.Transparent), content = content)
}

internal const val SearchHeaderFadeShader = """
uniform shader content;
uniform float height;
uniform float fadeHeight;
half4 main(float2 coord) {
    return content.eval(coord) * half(smoothstep(height, height - fadeHeight, coord.y));
}
"""

internal fun searchPhase(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
