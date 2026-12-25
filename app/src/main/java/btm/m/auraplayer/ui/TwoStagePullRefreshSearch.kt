// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.exp

/** 二段式下拉手势（短拉刷新 · 长拉联动打开搜索）状态机阶段。 */
internal enum class TwoStagePullState {
    IDLE,
    PULLING,
    READY_TO_REFRESH,
    READY_TO_SEARCH,
    REFRESHING,
}

/** 二段式下拉松手时的唯一互斥裁决，确保短拉绝不开搜索、长拉绝不触发刷新。 */
internal enum class TwoStagePullReleaseAction {
    NONE,
    REFRESH,
    OPEN_SEARCH,
}

internal const val TwoStageRefreshThresholdDp = 64f
internal const val TwoStageSearchThresholdDp = 122f
internal const val TwoStageMaxVisualOffsetDp = 168f
private const val TwoStageDragScaleDp = 190f

/**
 * 橡皮筋阻尼位移映射（dp）：
 * - 手指短拉约 92dp 时达到 64dp 刷新阈值；
 * - 手指长拉约 245dp 时达到 122dp 搜索阈值；
 * - 继续下拉呈现柔和渐近张力，视觉位移绝不超过 [maxVisualDp]。
 */
internal fun computePullVisualOffsetDp(
    rawDragDp: Float,
    maxVisualDp: Float = TwoStageMaxVisualOffsetDp,
): Float {
    if (rawDragDp <= 0f || maxVisualDp <= 0f) return 0f
    return maxVisualDp * (1f - exp(-rawDragDp / TwoStageDragScaleDp))
}

/** 根据视觉位移与当前状态判定所处二段式阶段（支持长拉后推回无缝降级回刷新/取消）。 */
internal fun resolveTwoStagePullState(
    visualOffsetDp: Float,
    isRefreshing: Boolean,
    searchEnabled: Boolean,
    refreshThresholdDp: Float = TwoStageRefreshThresholdDp,
    searchThresholdDp: Float = TwoStageSearchThresholdDp,
): TwoStagePullState = when {
    isRefreshing -> TwoStagePullState.REFRESHING
    visualOffsetDp <= 0.5f -> TwoStagePullState.IDLE
    searchEnabled && visualOffsetDp >= searchThresholdDp -> TwoStagePullState.READY_TO_SEARCH
    visualOffsetDp >= refreshThresholdDp -> TwoStagePullState.READY_TO_REFRESH
    else -> TwoStagePullState.PULLING
}

/** 松手裁决：严格互斥，杜绝短拉误开搜索或长拉顺带触发刷新。 */
internal fun resolveTwoStagePullRelease(state: TwoStagePullState): TwoStagePullReleaseAction = when (state) {
    TwoStagePullState.READY_TO_SEARCH -> TwoStagePullReleaseAction.OPEN_SEARCH
    TwoStagePullState.READY_TO_REFRESH -> TwoStagePullReleaseAction.REFRESH
    else -> TwoStagePullReleaseAction.NONE
}

/**
 * 计算下拉接近/跨入搜索段时的预联动进度（0..1），驱动背景轻柔预柔焦与底栏柔和预退让，
 * 使长拉松手到搜索界面展开全程单调衔接、零回弹。
 */
internal fun computePullSearchPreviewProgress(
    visualOffsetDp: Float,
    searchEnabled: Boolean,
    refreshThresholdDp: Float = TwoStageRefreshThresholdDp,
    searchThresholdDp: Float = TwoStageSearchThresholdDp,
): Float {
    if (!searchEnabled || visualOffsetDp <= refreshThresholdDp || searchThresholdDp <= refreshThresholdDp) {
        return 0f
    }
    val span = searchThresholdDp - refreshThresholdDp
    val linear = ((visualOffsetDp - refreshThresholdDp) / span).coerceIn(0f, 1.35f)
    return if (linear <= 1f) {
        searchSmoothstep(0f, 1f, linear) * 0.72f
    } else {
        0.72f + searchSmoothstep(1f, 1.35f, linear) * 0.28f
    }.coerceIn(0f, 1f)
}

/** 上报给根容器非模糊浮层（zIndex=9f）渲染的顶部二段式下拉指示胶囊实时快照。 */
internal data class TwoStagePullIndicatorSnapshot(
    val visible: Boolean = false,
    val stage: TwoStagePullState = TwoStagePullState.IDLE,
    val visualOffsetDp: Float = 0f,
    val searchEnabled: Boolean = false,
    val topInsetDp: Float = 0f,
)

/** 手机版三大主页面与根容器搜索控制器之间的轻量桥接（车机版默认禁用）。 */
internal data class TwoStagePullSearchHost(
    val enabled: Boolean = false,
    val overlayMounted: Boolean = false,
    val onPreviewProgress: (Float) -> Unit = {},
    val onIndicatorSnapshot: (TwoStagePullIndicatorSnapshot) -> Unit = {},
    val previewBoundsProvider: () -> Rect? = { null },
    val onOpenSearch: (Rect?) -> Unit = {},
)

internal val LocalTwoStagePullSearch = compositionLocalOf { TwoStagePullSearchHost() }

/**
 * 统一用于手机版「主页 / 云端 / 本地」的二段式顶部下拉协调容器：
 * - 列表到达顶部后继续下拉：
 *   - 短拉（≥ 64dp 视觉位移）→ 轻触感震动，提示「松手刷新」，松手仅执行 [onRefresh]；
 *   - 长拉（≥ 122dp 视觉位移）→ 二次触感震动，顶部平滑形变为液态搜索胶囊预览，
 *     并实时驱动底栏与背景预联动；松手不刷新而是无缝从该预览胶囊展开搜索界面；
 *   - 长拉后若推回阶段 1 则平滑退回刷新态，推回 0 则取消；
 * - 仅接管纵向 `NestedScrollSource.UserInput` 且 `consumed.y == 0f`，与 `HorizontalPager`、
 *   列表惯性甩滚回顶及普通滚动零冲突。
 */
@Composable
internal fun TwoStagePullRefreshSearchLayout(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    topAppBarScrollBehavior: ScrollBehavior? = null,
    indicatorExtraTopPadding: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val host = LocalTwoStagePullSearch.current
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val latestRefreshing by rememberUpdatedState(isRefreshing)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestHost by rememberUpdatedState(host)
    val latestScrollBehavior by rememberUpdatedState(topAppBarScrollBehavior)

    val refreshingHoldDp = 56f
    val animatedVisualOffsetDp = remember { Animatable(0f) }
    var rawDragDp by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    val visualOffsetDp = animatedVisualOffsetDp.value
    val stage = resolveTwoStagePullState(
        visualOffsetDp = visualOffsetDp,
        isRefreshing = isRefreshing && !isDragging,
        searchEnabled = host.enabled,
    )

    // 跨阶段轻触感反馈（刷新段 / 搜索段清晰区分）
    var previousStage by remember { mutableStateOf(TwoStagePullState.IDLE) }
    LaunchedEffect(stage) {
        if (stage != previousStage) {
            when (stage) {
                TwoStagePullState.READY_TO_REFRESH -> {
                    val code = if (previousStage == TwoStagePullState.READY_TO_SEARCH) {
                        HapticFeedbackConstants.CLOCK_TICK
                    } else {
                        HapticFeedbackConstants.CLOCK_TICK
                    }
                    view.performHapticFeedback(code)
                }
                TwoStagePullState.READY_TO_SEARCH -> {
                    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.CONFIRM
                    } else {
                        HapticFeedbackConstants.LONG_PRESS
                    }
                    view.performHapticFeedback(code)
                }
                else -> Unit
            }
            previousStage = stage
        }
    }

    val topIndicatorBase = contentPadding.calculateTopPadding() + indicatorExtraTopPadding

    // 同步预联动进度与顶层锐利指示胶囊快照给根容器，离开或禁用时自动归零
    val previewProgress = computePullSearchPreviewProgress(
        visualOffsetDp = visualOffsetDp,
        searchEnabled = host.enabled && isDragging && !isRefreshing,
    )
    LaunchedEffect(previewProgress, host.overlayMounted) {
        if (!host.overlayMounted) {
            host.onPreviewProgress(previewProgress)
        }
    }
    val indicatorVisible = (visualOffsetDp > 2f || isRefreshing) && !host.overlayMounted
    val snapshot = TwoStagePullIndicatorSnapshot(
        visible = indicatorVisible,
        stage = stage,
        visualOffsetDp = visualOffsetDp,
        searchEnabled = host.enabled,
        topInsetDp = topIndicatorBase.value,
    )
    LaunchedEffect(snapshot) {
        host.onIndicatorSnapshot(snapshot)
    }
    DisposableEffect(Unit) {
        onDispose {
            latestHost.onPreviewProgress(0f)
            latestHost.onIndicatorSnapshot(TwoStagePullIndicatorSnapshot())
        }
    }

    // 刷新状态变化时优雅悬停或平滑回弹
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            rawDragDp = 0f
            isDragging = false
            animatedVisualOffsetDp.animateTo(
                targetValue = refreshingHoldDp,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f),
            )
        } else if (!isDragging && animatedVisualOffsetDp.value > 0.5f) {
            animatedVisualOffsetDp.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.90f, stiffness = 340f),
            )
        }
    }

    // 搜索浮层接管后，底层偏移立即平滑复位（此时胶囊已交棒给 MorphingSearchBarCapsule）
    LaunchedEffect(host.overlayMounted) {
        if (host.overlayMounted && (rawDragDp > 0f || animatedVisualOffsetDp.value > 0.5f)) {
            rawDragDp = 0f
            isDragging = false
            animatedVisualOffsetDp.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.92f, stiffness = 320f),
            )
        }
    }

    val nestedScrollConnection = remember(density) {
        object : NestedScrollConnection {
            private fun canEngagePull(): Boolean {
                if (latestRefreshing || latestHost.overlayMounted) return false
                val behavior = latestScrollBehavior
                if (behavior != null && behavior.state.heightOffset < -1.5f) return false
                return true
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // 用户处于下拉态并向上推回时，平滑可逆地缩回下拉距离（长拉可退回刷新或取消）
                if (source == NestedScrollSource.UserInput && rawDragDp > 0f && available.y < 0f) {
                    val deltaDp = with(density) { available.y.toDp().value }
                    val nextRaw = (rawDragDp + deltaDp).coerceAtLeast(0f)
                    val consumedDp = nextRaw - rawDragDp
                    rawDragDp = nextRaw
                    isDragging = nextRaw > 0.5f
                    val nextVisual = computePullVisualOffsetDp(nextRaw)
                    scope.launch { animatedVisualOffsetDp.snapTo(nextVisual) }
                    return Offset(0f, with(density) { consumedDp.dp.toPx() })
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (!canEngagePull()) return Offset.Zero
                // 仅在子列表已达最顶部且纵向意图明确时接管，避免干扰横向 HorizontalPager 滑动
                if (consumed.y != 0f || available.y <= 0f) return Offset.Zero
                if (abs(available.y) <= abs(available.x) * 1.15f) return Offset.Zero

                val deltaDp = with(density) { available.y.toDp().value }
                rawDragDp = (rawDragDp + deltaDp).coerceAtLeast(0f)
                isDragging = true
                val nextVisual = computePullVisualOffsetDp(rawDragDp)
                scope.launch { animatedVisualOffsetDp.snapTo(nextVisual) }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (rawDragDp <= 0f && !isDragging) return Velocity.Zero
                val currentVisual = animatedVisualOffsetDp.value
                val releaseStage = resolveTwoStagePullState(
                    visualOffsetDp = currentVisual,
                    isRefreshing = false,
                    searchEnabled = latestHost.enabled,
                )
                val action = resolveTwoStagePullRelease(releaseStage)
                rawDragDp = 0f
                isDragging = false
                when (action) {
                    TwoStagePullReleaseAction.OPEN_SEARCH -> {
                        val anchor = latestHost.previewBoundsProvider()
                        // 立刻交棒给顶层搜索形变控制器，保持同帧无缝衔接
                        latestHost.onIndicatorSnapshot(TwoStagePullIndicatorSnapshot())
                        latestHost.onOpenSearch(anchor)
                        scope.launch {
                            animatedVisualOffsetDp.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.92f, stiffness = 320f),
                            )
                        }
                    }
                    TwoStagePullReleaseAction.REFRESH -> {
                        latestHost.onPreviewProgress(0f)
                        latestOnRefresh()
                        scope.launch {
                            animatedVisualOffsetDp.animateTo(
                                targetValue = refreshingHoldDp,
                                animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f),
                            )
                        }
                    }
                    TwoStagePullReleaseAction.NONE -> {
                        latestHost.onPreviewProgress(0f)
                        scope.launch {
                            animatedVisualOffsetDp.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.90f, stiffness = 340f),
                            )
                        }
                    }
                }
                return available
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection),
    ) {
        // 下方列表在绘制层做充足温和的弹性随动，为顶部悬浮胶囊留出纯净留白区，且零布局重排
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = (animatedVisualOffsetDp.value * 0.64f).dp.toPx()
                },
        ) {
            content()
        }
    }
}

/**
 * 挂载在根容器模糊层（pageBlurModifier）之外、搜索浮层（zIndex=10f）之下的锐利指示胶囊宿主：
 * 即使长拉进入搜索段触发底层主页柔和预模糊，顶部的「松手打开搜索」液态胶囊也始终保持清晰锐利，
 * 并在松手瞬间像素级同帧交棒给 MorphingSearchBarCapsule。
 */
@Composable
internal fun TwoStagePullIndicatorOverlay(
    snapshot: TwoStagePullIndicatorSnapshot,
    overlayMounted: Boolean,
    onSearchPreviewBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!snapshot.visible || overlayMounted) return
    Box(modifier.fillMaxSize()) {
        TwoStagePullIndicatorPill(
            stage = snapshot.stage,
            visualOffsetDp = snapshot.visualOffsetDp,
            searchEnabled = snapshot.searchEnabled,
            topInset = snapshot.topInsetDp.dp,
            onSearchPreviewBounds = onSearchPreviewBounds,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun TwoStagePullIndicatorPill(
    stage: TwoStagePullState,
    visualOffsetDp: Float,
    searchEnabled: Boolean,
    topInset: Dp,
    onSearchPreviewBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val isSearchReady = stage == TwoStagePullState.READY_TO_SEARCH
    val isRefreshReady = stage == TwoStagePullState.READY_TO_REFRESH
    val isRefreshing = stage == TwoStagePullState.REFRESHING

    val appearProgress = ((visualOffsetDp - 6f) / 36f).coerceIn(0f, 1f)
    val refreshProgress = (visualOffsetDp / TwoStageRefreshThresholdDp).coerceIn(0f, 1f)
    val showSearchHint = searchEnabled && !isRefreshing && visualOffsetDp >= TwoStageRefreshThresholdDp * 0.78f

    // 阶段 2 时胶囊平滑舒展接近搜索框尺度，方便松手无缝接管形变
    val targetMinWidth = when {
        isSearchReady -> 244.dp
        isRefreshing -> 136.dp
        showSearchHint -> 196.dp
        else -> 148.dp
    }
    val targetHeight = if (isSearchReady) 46.dp else 40.dp
    val pillMinWidth by animateDpAsState(
        targetValue = targetMinWidth,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
        label = "pullPillWidth",
    )
    val pillHeight by animateDpAsState(
        targetValue = targetHeight,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
        label = "pullPillHeight",
    )
    val pillScale by animateFloatAsState(
        targetValue = if (isSearchReady) 1.03f else 0.90f + 0.10f * appearProgress,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 380f),
        label = "pullPillScale",
    )

    val spinTransition = rememberInfiniteTransition(label = "pullRefreshSpin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 860, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pullRefreshAngle",
    )

    val containerBg = when {
        isSearchReady && isDark -> colors.surfaceContainerHigh.copy(alpha = 0.94f)
        isSearchReady -> Color.White.copy(alpha = 0.96f)
        isDark -> colors.surfaceContainer.copy(alpha = 0.92f)
        else -> Color.White.copy(alpha = 0.92f)
    }
    val borderColor = when {
        isSearchReady -> colors.primary.copy(alpha = if (isDark) 0.52f else 0.42f)
        isRefreshReady -> colors.primary.copy(alpha = if (isDark) 0.30f else 0.24f)
        isDark -> Color.White.copy(alpha = 0.14f)
        else -> Color.Black.copy(alpha = 0.08f)
    }
    val iconTint = when {
        isSearchReady || isRefreshReady || isRefreshing -> colors.primary
        else -> colors.onSurfaceVariantSummary
    }

    val slideYDp = (visualOffsetDp * 0.28f - 8f).coerceIn(0f, 36f)

    Box(
        modifier = modifier
            .padding(top = topInset + 6.dp)
            .graphicsLayer {
                alpha = if (isRefreshing) 1f else appearProgress
                scaleX = pillScale
                scaleY = pillScale
                translationY = slideYDp.dp.toPx()
            }
            .widthIn(min = pillMinWidth)
            .height(pillHeight)
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                if (bounds.width > 1f && bounds.height > 1f) {
                    onSearchPreviewBounds(bounds)
                }
            }
            .shadow(
                elevation = if (isSearchReady) 10.dp else 5.dp,
                shape = CircleShape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.35f else 0.10f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.35f else 0.10f),
            )
            .clip(CircleShape)
            .background(containerBg, CircleShape)
            .border(if (isSearchReady) 1.dp else 0.65.dp, borderColor, CircleShape)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedContent(
                targetState = isSearchReady,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                label = "pullPillIcon",
            ) { searchMode ->
                if (searchMode) {
                    Image(
                        imageVector = MiuixIcons.Regular.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        colorFilter = ColorFilter.tint(iconTint),
                    )
                } else {
                    val iconRotation = if (isRefreshing) spinAngle else refreshProgress * 220f
                    Image(
                        imageVector = MiuixIcons.Regular.Refresh,
                        contentDescription = null,
                        modifier = Modifier
                            .size(17.dp)
                            .graphicsLayer { rotationZ = iconRotation },
                        colorFilter = ColorFilter.tint(iconTint),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.Center) {
                val primaryText = when (stage) {
                    TwoStagePullState.REFRESHING -> tr("refreshing", "正在刷新…")
                    TwoStagePullState.READY_TO_SEARCH -> tr("pull_release_to_search", "松手打开搜索")
                    TwoStagePullState.READY_TO_REFRESH -> tr("pull_release_to_refresh", "松手刷新")
                    else -> tr("pull_to_refresh", "下拉刷新")
                }
                Text(
                    text = primaryText,
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = if (isSearchReady || isRefreshReady) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSearchReady) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showSearchHint && !isSearchReady) {
                    Text(
                        text = tr("pull_continue_for_search", "继续下拉打开搜索"),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        color = colors.onSurfaceVariantSummary.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
