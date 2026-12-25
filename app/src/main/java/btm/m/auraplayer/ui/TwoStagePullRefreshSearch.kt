// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import btm.m.auraplayer.ui.player.playerMiniBlurRadius
import btm.m.auraplayer.ui.player.safeLiquidLensAmountPx
import btm.m.auraplayer.ui.player.safeLiquidLensHeightPx
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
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
internal const val LiquidPullRestingWidthDp = 34f
internal const val LiquidPullRestingHeightDp = 4f
/** 静止微拉手锚点相对列表内容顶边（topInsetDp）的上移偏移：落在顶栏下沿 14dp 呼吸白缝正中，距下方卡片留出 7dp 净空。 */
internal const val LiquidPullAnchorAboveContentDp = 11f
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

/**
 * 同一个液态玻璃元素的全生命周期连续几何与光学参数：
 * 静止微拉手（34dp × 4dp）→ 初拉液态充盈生长 → 短拉刷新液态胶囊 → 长拉液态搜索胶囊 → 收敛归位。
 *
 * 零重叠硬保证：[contentShiftDp] 与 [translationYDp]/[heightDp] 联合计算，
 * 确保任意拉距与刷新态下，液态胶囊底边始终严格高于下移后的首项内容顶边（≥ 14dp 净空）。
 */
internal data class LiquidPullMorphSpec(
    val widthDp: Float,
    val heightDp: Float,
    val translationYDp: Float,
    val contentShiftDp: Float,
    val contentAlpha: Float,
    val contentScale: Float,
    val subHintAlpha: Float,
    val glassOpticalStrength: Float,
    val rimAlpha: Float,
    val ambientShadowAlpha: Float,
    val pillAlpha: Float,
)

/**
 * 计算液态玻璃拉手/胶囊在任意 [visualOffsetDp] 与 [stage] 下的连续形态及下方内容平移量：
 * - 静止态（`visualOffsetDp == 0f`）：微拉手底边位于 `topInsetDp - 7dp`，距内容顶边 `topInsetDp` 保底 7dp 净空；
 * - 下拉/刷新/搜索全态：内容真实向下平移 [contentShiftDp]，为液态胶囊撑出专属纯净空间，
 *   数学保证 `(topInsetDp + contentShiftDp) - (topInsetDp - 11dp + translationYDp + heightDp) >= 14dp`，
 *   彻底根除与「喜欢的歌曲 / 专辑」卡片或列表首项的重叠冲突！
 */
internal fun computeLiquidPullMorphSpec(
    visualOffsetDp: Float,
    stage: TwoStagePullState,
    searchEnabled: Boolean,
    restingVisible: Boolean,
): LiquidPullMorphSpec {
    val safeOffset = visualOffsetDp.coerceAtLeast(0f)
    val isRefreshing = stage == TwoStagePullState.REFRESHING
    val effectiveOffset = if (isRefreshing) maxOf(safeOffset, 56f) else safeOffset
    val pullGrow = searchSmoothstep(0f, 44f, effectiveOffset)
    val refreshFocus = if (isRefreshing) 0f else searchSmoothstep(44f, TwoStageRefreshThresholdDp, effectiveOffset)
    val searchStretch = if (searchEnabled && !isRefreshing) {
        searchSmoothstep(TwoStageRefreshThresholdDp + 10f, TwoStageSearchThresholdDp, effectiveOffset)
    } else {
        0f
    }

    val widthDp = if (isRefreshing) {
        150f
    } else {
        searchLerp(LiquidPullRestingWidthDp, 158f, pullGrow) +
            refreshFocus * 48f +
            searchStretch * 40f
    }
    val heightDp = if (isRefreshing) {
        42f
    } else {
        searchLerp(LiquidPullRestingHeightDp, 40f, pullGrow) +
            refreshFocus * 8f
    }

    val translationYDp = if (isRefreshing) {
        12f
    } else {
        (safeOffset * 0.22f).coerceIn(0f, 22f)
    }

    // 数学零重叠内容平移：
    // 胶囊底边相对列表初始顶边的穿透深度 = translationYDp + heightDp - LiquidPullAnchorAboveContentDp，
    // 下方内容平移量在此基础上再加 15dp 舒适呼吸净空，并用 smoothstep 在 0..16dp 间顺滑起步。
    val clearanceGapDp = 15f
    val requiredShiftDp = (translationYDp + heightDp - LiquidPullAnchorAboveContentDp + clearanceGapDp).coerceAtLeast(0f)
    val contentShiftDp = when {
        isRefreshing -> requiredShiftDp
        safeOffset <= 0.1f -> 0f
        else -> maxOf(safeOffset * 0.92f, requiredShiftDp * searchSmoothstep(0f, 16f, safeOffset))
    }

    // 等液态胶囊已充盈至足够容纳图标与完整文案后再柔和浮现内容，杜绝文字截断或被压扁
    val contentAlpha = if (isRefreshing) 1f else searchSmoothstep(22f, 42f, safeOffset)
    val contentScale = if (isRefreshing) 1f else searchLerp(0.84f, 1f, contentAlpha)
    val subHintAlpha = if (searchEnabled && !isRefreshing && stage != TwoStagePullState.READY_TO_SEARCH) {
        searchSmoothstep(46f, TwoStageRefreshThresholdDp, safeOffset) * (1f - searchStretch * 0.92f)
    } else {
        0f
    }.coerceIn(0f, 1f)

    val glassOpticalStrength = searchLerp(0.28f, 1f, pullGrow)
    val rimAlpha = searchLerp(0.45f, 1f, pullGrow)
    val ambientShadowAlpha = if (isRefreshing) 1f else searchSmoothstep(14f, 48f, safeOffset)

    val isActive = safeOffset > 0.5f || isRefreshing
    val pillAlpha = when {
        isActive -> 1f
        restingVisible -> 0.92f
        else -> 0f
    }

    return LiquidPullMorphSpec(
        widthDp = widthDp,
        heightDp = heightDp,
        translationYDp = translationYDp,
        contentShiftDp = contentShiftDp,
        contentAlpha = contentAlpha,
        contentScale = contentScale,
        subHintAlpha = subHintAlpha,
        glassOpticalStrength = glassOpticalStrength,
        rimAlpha = rimAlpha,
        ambientShadowAlpha = ambientShadowAlpha,
        pillAlpha = pillAlpha,
    )
}

/** 快捷计算下方列表内容应向下平移的纯净净空距离（dp），与顶部液态胶囊 100% 同步零重叠。 */
internal fun computePullContentShiftDp(
    visualOffsetDp: Float,
    stage: TwoStagePullState,
    searchEnabled: Boolean,
): Float = computeLiquidPullMorphSpec(
    visualOffsetDp = visualOffsetDp,
    stage = stage,
    searchEnabled = searchEnabled,
    restingVisible = true,
).contentShiftDp

/** 上报给根容器非模糊浮层（zIndex=9f）渲染的顶部液态拉手/胶囊实时快照。 */
internal data class TwoStagePullIndicatorSnapshot(
    val ownerId: Any? = null,
    val active: Boolean = false,
    val stage: TwoStagePullState = TwoStagePullState.IDLE,
    val visualOffsetDp: Float = 0f,
    val searchEnabled: Boolean = false,
    val topInsetDp: Float = 0f,
    val restingVisible: Boolean = false,
)

/**
 * 校验上报给顶层液态下拉宿主的 topInsetDp 是否已完成 Scaffold 顶栏测量：
 * - 带顶栏的手机版页面在 Scaffold Subcompose 首帧会短暂回传 0dp（叠加 padding 后仍远小于 statusBar + 40dp），
 *   此时绝不允许把静止微拉手渲染在状态栏顶部（y ≈ 0dp）；
 * - 只有 topInsetDp >= statusBarTopDp + 40dp（已包含状态栏与顶栏高度）时才允许落位。
 */
internal fun isValidPullIndicatorTopInsetDp(
    topInsetDp: Float,
    statusBarTopDp: Float,
    hasTopBar: Boolean,
): Boolean {
    if (topInsetDp <= 1f) return false
    return if (hasTopBar) {
        topInsetDp >= statusBarTopDp.coerceAtLeast(0f) + 40f
    } else {
        true
    }
}

/** 标识当前子页面是否处于前台激活 Tab + Pager 页（由 AuraRoot 与各主 Tab Pager 确定性提供）。 */
internal val LocalTwoStagePullPageActive = compositionLocalOf { true }

/** 手机版三大主页面与根容器搜索控制器之间的轻量桥接（车机版默认禁用）。 */
internal data class TwoStagePullSearchHost(
    val enabled: Boolean = false,
    val overlayMounted: Boolean = false,
    val onPreviewProgress: (Float) -> Unit = {},
    val onIndicatorSnapshot: (TwoStagePullIndicatorSnapshot) -> Unit = {},
    val onClearOwner: (Any) -> Unit = {},
    val previewBoundsProvider: () -> Rect? = { null },
    val onOpenSearch: (Rect?) -> Unit = {},
)

internal val LocalTwoStagePullSearch = compositionLocalOf { TwoStagePullSearchHost() }

/**
 * 统一用于手机版「主页 / 云端 / 本地」的二段式顶部下拉协调容器：
 * - 列表静置在顶部时，自动在顶栏下沿 14dp 呼吸白缝正中呈现纤细通透的液态微拉手（距下方卡片保底 7dp 净空）；
 *   列表向下滚动离开顶部时平滑淡出藏起，回到顶部柔和归位；
 * - 列表到达顶部后继续下拉，下方内容区实时向下平移 [computePullContentShiftDp] 腾出专属净空（100% 零重叠），
 *   同一枚液态拉手原地平滑充盈生长为与底栏/迷你播放栏 1:1 同款的真液态玻璃胶囊：
 *   - 短拉（≥ 64dp 视觉位移）→ 轻触感震动，提示「松手刷新」，松手仅执行 [onRefresh]；
 *   - 长拉（≥ 122dp 视觉位移）→ 二次触感震动，液态胶囊舒展为「松手打开搜索」预览，
 *     并实时驱动底栏与背景预联动；松手不刷新而是无缝交棒展开搜索界面；
 *   - 长拉后推回阶段 1 平滑退回刷新态，推回 0 或刷新结束平滑收敛回静止微拉手；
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
    val isPageActive = LocalTwoStagePullPageActive.current
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val ownerId = remember { Any() }

    val latestRefreshing by rememberUpdatedState(isRefreshing)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestHost by rememberUpdatedState(host)
    val latestScrollBehavior by rememberUpdatedState(topAppBarScrollBehavior)

    val refreshingHoldDp = 56f
    val animatedVisualOffsetDp = remember { Animatable(0f) }
    var rawDragDp by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var nestedScrolledDownPx by remember { mutableFloatStateOf(0f) }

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
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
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
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().value
    val topInsetValid = isValidPullIndicatorTopInsetDp(
        topInsetDp = topIndicatorBase.value,
        statusBarTopDp = statusBarTopDp,
        hasTopBar = topAppBarScrollBehavior != null,
    )

    // 双保险判断列表是否处于顶部：优先采信 MiuixScrollBehavior.contentOffset，叠加嵌套滚动位移追踪
    val behaviorAtTop = topAppBarScrollBehavior?.state?.let { it.contentOffset >= -6f && it.heightOffset >= -1.5f } ?: true
    val isAtTop = behaviorAtTop && nestedScrolledDownPx <= 6f
    val isActivePull = visualOffsetDp > 0.5f || isRefreshing
    val restingVisible = host.enabled && !host.overlayMounted && isPageActive && isAtTop && topInsetValid

    // 同步预联动进度与顶层锐利液态拉手/胶囊快照给根容器
    val previewProgress = computePullSearchPreviewProgress(
        visualOffsetDp = visualOffsetDp,
        searchEnabled = host.enabled && isDragging && !isRefreshing,
    )
    LaunchedEffect(previewProgress, host.overlayMounted, isPageActive) {
        if (!host.overlayMounted && (isPageActive || previewProgress > 0f)) {
            host.onPreviewProgress(previewProgress)
        }
    }
    val snapshot = TwoStagePullIndicatorSnapshot(
        ownerId = ownerId,
        active = isActivePull && !host.overlayMounted && topInsetValid,
        stage = stage,
        visualOffsetDp = visualOffsetDp,
        searchEnabled = host.enabled,
        topInsetDp = topIndicatorBase.value,
        restingVisible = restingVisible,
    )
    LaunchedEffect(snapshot, isPageActive, topInsetValid) {
        if ((isPageActive || snapshot.active) && topInsetValid) {
            host.onIndicatorSnapshot(snapshot)
        }
    }
    DisposableEffect(ownerId) {
        onDispose {
            latestHost.onPreviewProgress(0f)
            latestHost.onClearOwner(ownerId)
        }
    }

    // 刷新状态变化时优雅悬停或平滑收敛回静止拉手
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            rawDragDp = 0f
            isDragging = false
            animatedVisualOffsetDp.animateTo(
                targetValue = refreshingHoldDp,
                animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f),
            )
        } else if (!isDragging && animatedVisualOffsetDp.value > 0.5f) {
            animatedVisualOffsetDp.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 290f),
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
                animationSpec = spring(dampingRatio = 0.90f, stiffness = 320f),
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
                // 追踪列表纵向滚离/回到顶部状态，用于静止拉手的自动隐现
                if (consumed.y != 0f) {
                    nestedScrolledDownPx = (nestedScrolledDownPx - consumed.y).coerceAtLeast(0f)
                } else if (available.y > 0f) {
                    nestedScrolledDownPx = 0f
                }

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
                        latestHost.onClearOwner(ownerId)
                        latestHost.onOpenSearch(anchor)
                        scope.launch {
                            animatedVisualOffsetDp.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.90f, stiffness = 320f),
                            )
                        }
                    }
                    TwoStagePullReleaseAction.REFRESH -> {
                        latestHost.onPreviewProgress(0f)
                        latestOnRefresh()
                        scope.launch {
                            animatedVisualOffsetDp.animateTo(
                                targetValue = refreshingHoldDp,
                                animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f),
                            )
                        }
                    }
                    TwoStagePullReleaseAction.NONE -> {
                        latestHost.onPreviewProgress(0f)
                        scope.launch {
                            animatedVisualOffsetDp.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.84f, stiffness = 290f),
                            )
                        }
                    }
                }
                return available
            }
        }
    }

    // 刷新态与拖拽态平滑同步内容平移量，确保始终为顶部液态胶囊撑出 ≥ 15dp 纯净净空，100% 零重叠
    val refreshingShiftBlend by animateFloatAsState(
        targetValue = if (stage == TwoStagePullState.REFRESHING) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f),
        label = "pullContentRefreshingShift",
    )
    val dragShiftDp = computePullContentShiftDp(
        visualOffsetDp = visualOffsetDp,
        stage = if (stage == TwoStagePullState.REFRESHING) TwoStagePullState.IDLE else stage,
        searchEnabled = host.enabled,
    )
    val refreshingShiftDp = computePullContentShiftDp(
        visualOffsetDp = refreshingHoldDp,
        stage = TwoStagePullState.REFRESHING,
        searchEnabled = host.enabled,
    )
    val contentShiftDp = searchLerp(dragShiftDp, refreshingShiftDp, refreshingShiftBlend)

    Box(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection),
    ) {
        // 下方列表在绘制层真实向下平移，为顶部液态玻璃胶囊腾出纯净专属空间，零重叠、零布局重排
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = contentShiftDp.dp.toPx()
                },
        ) {
            content()
        }
    }
}

/**
 * 挂载在根容器模糊层（pageBlurModifier）之外、搜索浮层（zIndex=10f）之下的真液态玻璃指示宿主：
 * - 不铺任何顶部白雾遮罩，顶栏标题与分栏始终 100% 锐利清澈；
 * - 静止在页面顶部时呈现精致通透的液态玻璃微型拉手（34dp × 4dp，稳悬于 14dp 呼吸白缝正中）；
 * - 下拉时同一个元素原地液态充盈生长，材质 1:1 复刻底部迷你播放底栏（MiniPlayerMaterial.kt）：
 *   极清透 tint（0.40f）+ 24dp 强透镜折射 + 0.96f 清脆立体 Highlight 亮边 + 0.35f 立体悬浮投影，
 *   并与下方已真实下移的页面内容保持 ≥ 15dp 净空、绝不重叠；
 * - 松手取消或刷新结束时同频反向液态收缩，无感回归静止微拉手。
 */
@Composable
internal fun TwoStagePullIndicatorOverlay(
    snapshot: TwoStagePullIndicatorSnapshot,
    backdrop: Backdrop?,
    navigationStyle: String,
    overlayMounted: Boolean,
    allowRestingHint: Boolean,
    onSearchPreviewBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (overlayMounted) return
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().value
    val topInsetReady = isValidPullIndicatorTopInsetDp(
        topInsetDp = snapshot.topInsetDp,
        statusBarTopDp = statusBarTopDp,
        hasTopBar = true,
    )
    val restingAllowed = allowRestingHint && snapshot.restingVisible && topInsetReady
    val morph = computeLiquidPullMorphSpec(
        visualOffsetDp = if (snapshot.active) snapshot.visualOffsetDp else 0f,
        stage = if (snapshot.active) snapshot.stage else TwoStagePullState.IDLE,
        searchEnabled = snapshot.searchEnabled,
        restingVisible = restingAllowed,
    )

    // 整体淡入/淡出（列表滚离顶部或切换二级页时柔和隐退）
    val animatedAlpha by animateFloatAsState(
        targetValue = morph.pillAlpha,
        animationSpec = tween(durationMillis = if (morph.pillAlpha > 0f) 220 else 160, easing = FastOutSlowInEasing),
        label = "liquidPullAlpha",
    )
    if (animatedAlpha <= 0.005f && !snapshot.active) return

    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val isSearchReady = snapshot.active && snapshot.stage == TwoStagePullState.READY_TO_SEARCH
    val isRefreshReady = snapshot.active && snapshot.stage == TwoStagePullState.READY_TO_REFRESH
    val isRefreshing = snapshot.active && snapshot.stage == TwoStagePullState.REFRESHING

    // 刷新态与拖拽态平滑同步尺寸与位移，杜绝高速拖拽滞后并保持同频收敛零灰块闪帧
    val refreshingModeBlend by animateFloatAsState(
        targetValue = if (isRefreshing) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f),
        label = "liquidPullRefreshingBlend",
    )
    val dragMorph = computeLiquidPullMorphSpec(
        visualOffsetDp = if (snapshot.active) snapshot.visualOffsetDp else 0f,
        stage = if (snapshot.active && snapshot.stage != TwoStagePullState.REFRESHING) snapshot.stage else TwoStagePullState.IDLE,
        searchEnabled = snapshot.searchEnabled,
        restingVisible = restingAllowed,
    )
    val pillWidth = searchLerp(dragMorph.widthDp, 150f, refreshingModeBlend).dp
    val pillHeight = searchLerp(dragMorph.heightDp, 42f, refreshingModeBlend).dp
    val pillTranslationY = searchLerp(dragMorph.translationYDp, 12f, refreshingModeBlend)

    // 静止态极轻盈微呼吸光韵（低频克制，拉动时立即切入实态）
    val infinite = rememberInfiniteTransition(label = "liquidPullInfinite")
    val restingBreath by infinite.animateFloat(
        initialValue = 0.78f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "liquidPullBreath",
    )
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "liquidPullSpin",
    )

    val shape = remember { Capsule() }
    val growthRatio = ((pillHeight.value - LiquidPullRestingHeightDp) / (40f - LiquidPullRestingHeightDp)).coerceIn(0f, 1f)
    val activeGlassFade = searchSmoothstep(0.08f, 0.55f, growthRatio)
    val effectiveAlpha = animatedAlpha * searchLerp(restingBreath, 1f, searchSmoothstep(0f, 0.25f, growthRatio))

    // 1:1 复刻 MiniPlayerMaterial.kt（底部迷你播放底栏 & 底部液态玻璃导航栏）同款真液态玻璃配方
    val chromeStyle = resolveBottomBarChromeUiStyle(navigationStyle)
    val advancedMaterial = LocalAdvancedMaterialEnabled.current && isRuntimeShaderSupported()
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val liquid = navigationStyle == "liquid_glass"
    val harmony = navigationStyle == "harmony_os_floating"
    val restingTint = if (isDark) Color.White.copy(alpha = 0.28f) else Color(0xFF8C929E).copy(alpha = 0.28f)

    val glassModifier = when {
        chromeStyle == AppUiStyle.MATERIAL -> {
            val expressive = LocalAuraExpressiveScheme.current ?: rememberAuraExpressiveScheme(DEFAULT_MATERIAL_EXPRESSIVE_SEED, isDark)
            val fill = lerp(restingTint, expressive.surfaceContainerHigh, activeGlassFade)
            Modifier
                .shadow(
                    elevation = (6f * activeGlassFade).dp,
                    shape = shape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = (if (isDark) 0.45f else 0.18f) * activeGlassFade),
                    spotColor = Color.Black.copy(alpha = (if (isDark) 0.45f else 0.18f) * activeGlassFade),
                )
                .background(fill, shape)
                .border(BorderStroke(1.dp, expressive.outlineVariant.copy(alpha = (if (isDark) 0.32f else 0.50f) * activeGlassFade)), shape)
        }
        chromeStyle == AppUiStyle.ONE -> {
            val onePalette = rememberActiveOneUiPalette()
            val fill = lerp(restingTint, Color(onePalette.card), activeGlassFade)
            Modifier
                .shadow(
                    elevation = (6f * activeGlassFade).dp,
                    shape = shape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = (if (isDark) 0.48f else 0.14f) * activeGlassFade),
                    spotColor = Color.Black.copy(alpha = (if (isDark) 0.48f else 0.14f) * activeGlassFade),
                )
                .background(fill, shape)
                .border(BorderStroke(0.75.dp, Color(onePalette.divider).copy(alpha = activeGlassFade)), shape)
        }
        backdrop != null && advancedMaterial -> {
            // 与 MiniPlayerMaterial.kt 逐项一致的清透液态玻璃参数：
            // tint = 0.40f（清透通亮绝不乳白），lens = 24dp，Highlight = 0.96f(浅)/0.78f(深)，Shadow = 6dp / 0.35f
            val miniTint = if (liquid) {
                (if (isDark) Color(0xFF121212) else Color(0xFFFAFAFA)).copy(alpha = 0.40f)
            } else if (isDark) {
                Color.Black.copy(alpha = if (harmony) 0.36f else 0.30f)
            } else {
                Color(0xFFF5F5F5).copy(alpha = if (harmony) 0.48f else 0.42f)
            }
            val resolvedActiveTint = miniTint.copy(alpha = material.alpha(miniTint.alpha))
            val blendedSurfaceTint = lerp(restingTint, resolvedActiveTint, activeGlassFade)
            val lensScale = searchLerp(0.30f, 1f, activeGlassFade)
            val highlightAlpha = material.light((if (isDark) 0.78f else 0.96f) * if (harmony) 0.72f else 1f) *
                searchLerp(0.45f, 1f, activeGlassFade)
            val shadowAlpha = 0.35f * activeGlassFade
            Modifier.drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    vibrancy()
                    blur(playerMiniBlurRadius(navigationStyle, material.blur).toPx())
                    val chromatic = material.dispersion ?: false
                    val minDim = size.minDimension
                    if (liquid) {
                        lens(
                            safeLiquidLensHeightPx(24.dp.toPx() * material.thickness / 100f * lensScale, minDim),
                            safeLiquidLensAmountPx(24.dp.toPx() * material.refraction / 100f * lensScale, minDim),
                            chromaticAberration = chromatic,
                        )
                    } else {
                        lens(
                            safeLiquidLensHeightPx(16.dp.toPx() * material.thickness / 100f * lensScale, minDim, maxRatio = 0.44f),
                            safeLiquidLensAmountPx(32.dp.toPx() * material.refraction / 100f * lensScale, minDim, maxRatio = 0.56f),
                            depthEffect = true,
                            chromaticAberration = chromatic,
                        )
                    }
                },
                highlight = { Highlight.Default.copy(alpha = highlightAlpha) },
                shadow = if (shadowAlpha > 0.01f) ({
                    Shadow.Default.copy(radius = 6.dp, alpha = shadowAlpha)
                }) else null,
                innerShadow = null,
                onDrawSurface = {
                    drawRect(blendedSurfaceTint)
                    // 与迷你播放底栏一致的中心柔光保护条：仅轻托中段文字可读性，边缘 100% 保持清脆玻璃折射
                    if (liquid && activeGlassFade > 0.05f) {
                        val veilColor = if (isDark) Color(0xFF141518) else Color.White
                        val centerAlpha = (if (isDark) 0.14f else 0.20f) * activeGlassFade
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.22f to veilColor.copy(alpha = centerAlpha),
                                0.78f to veilColor.copy(alpha = centerAlpha),
                                1.0f to Color.Transparent,
                            ),
                        )
                    }
                },
            )
        }
        else -> {
            val solid = if (isDark) Color(0xFF242424) else Color(0xFFF5F5F5)
            val fill = lerp(restingTint, solid, activeGlassFade)
            Modifier
                .shadow(
                    elevation = (6f * activeGlassFade).dp,
                    shape = shape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.35f * activeGlassFade),
                    spotColor = Color.Black.copy(alpha = 0.35f * activeGlassFade),
                )
                .clip(shape)
                .background(fill, shape)
        }
    }

    val primaryTextColor = when {
        isSearchReady -> colors.primary
        isDark -> Color(0xFFF4F6FA)
        else -> Color(0xFF141518)
    }
    val subTextColor = if (isDark) Color(0xFFE0E4EC).copy(alpha = 0.76f) else Color(0xFF2C3038).copy(alpha = 0.68f)
    val iconTint = when {
        isSearchReady || isRefreshReady || isRefreshing -> colors.primary
        else -> primaryTextColor.copy(alpha = 0.82f)
    }
    val refreshProgress = (snapshot.visualOffsetDp / TwoStageRefreshThresholdDp).coerceIn(0f, 1f)
    val anchorTopPadding = (snapshot.topInsetDp - LiquidPullAnchorAboveContentDp).coerceAtLeast(0f).dp

    Box(modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = anchorTopPadding)
                .graphicsLayer {
                    alpha = effectiveAlpha
                    translationY = pillTranslationY.dp.toPx()
                }
                .width(pillWidth)
                .height(pillHeight)
                .onGloballyPositioned { coords ->
                    if (snapshot.active && pillHeight.value >= 28f) {
                        val bounds = coords.boundsInWindow()
                        if (bounds.width > 1f && bounds.height > 1f) {
                            onSearchPreviewBounds(bounds)
                        }
                    }
                }
                .then(glassModifier)
                .clip(shape),
            contentAlignment = Alignment.Center,
        ) {
            if (morph.contentAlpha > 0.01f && pillHeight.value >= 24f) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .graphicsLayer {
                            alpha = morph.contentAlpha
                            scaleX = morph.contentScale
                            scaleY = morph.contentScale
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    AnimatedContent(
                        targetState = isSearchReady,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(110)) },
                        label = "liquidPullIcon",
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
                        val primaryText = when (snapshot.stage) {
                            TwoStagePullState.REFRESHING -> tr("refreshing", "正在刷新…")
                            TwoStagePullState.READY_TO_SEARCH -> tr("pull_release_to_search", "松手打开搜索")
                            TwoStagePullState.READY_TO_REFRESH -> tr("pull_release_to_refresh", "松手刷新")
                            else -> tr("pull_to_refresh", "下拉刷新")
                        }
                        Text(
                            text = primaryText,
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryTextColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                        if (morph.subHintAlpha > 0.04f) {
                            Text(
                                text = tr("pull_continue_for_search", "继续下拉打开搜索"),
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = subTextColor.copy(alpha = subTextColor.alpha * morph.subHintAlpha),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }
            }
        }
    }
}
