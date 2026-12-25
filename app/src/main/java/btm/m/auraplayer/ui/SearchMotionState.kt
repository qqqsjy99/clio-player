// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as lerpColor
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sign

/** 手机版搜索界面统一圆角与间距设计 Token（遵循同心圆角规律：inner = outer - padding）。 */
internal object SearchDesignTokens {
    const val CardCornerRadiusDp = 22f
    const val CardInnerPaddingDp = 10f
    const val ConcentricArtworkRadiusDp = 12f
    const val ConcentricIconBoxRadiusDp = 12f
    const val TrackInnerPaddingDp = 3f
    /** 分组白卡内高亮行四边等距同心内缩（首项顶/尾项底与左右统一 6dp）。 */
    const val PlayingRowInsetDp = 6f
    /** 严格数学同心圆角：22dp - 6dp = 16dp，与外层 22dp 卡片弧线 100% 平行同心。 */
    const val PlayingRowConcentricCornerRadiusDp = CardCornerRadiusDp - PlayingRowInsetDp
    /** 中间项不贴靠外卡圆角时的上下柔和间距。 */
    const val PlayingRowInnerVerticalGapDp = 2f
    /** 本地曲库等通栏歌曲行（SongRow / RankSongRow）正在播放柔底圆角，与搜索同心圆角 16dp 保持一致。 */
    const val StandalonePlayingRowCornerRadiusDp = 16f
}

/** 分组卡片内单行高亮底色的同心几何参数（dp）。 */
internal data class GroupedPlayingRowGeometry(
    val horizontalInsetDp: Float,
    val topInsetDp: Float,
    val bottomInsetDp: Float,
    val topCornerRadiusDp: Float,
    val bottomCornerRadiusDp: Float,
)

/**
 * 计算分组卡片（外圆角 [outerCornerRadiusDp]）内任意位置行的严格同心内缩几何：
 * - 左右统一内缩 [insetDp]（默认 6dp）；
 * - 首项顶边同样内缩 [insetDp]，顶部圆角 = max(outerCornerRadiusDp - insetDp, 12dp) = 16dp，
 *   确保左上/右上弧线与外层白色卡片 22dp 圆角 100% 等距同心平行；
 * - 尾项底边同样内缩 [insetDp]，底部圆角 = 16dp，与外卡左下/右下弧线 100% 同心平行；
 * - 非贴边侧保持轻盈间距 [innerVerticalGapDp]（2dp）与柔和圆角（14dp）；
 * - 几何仅取决于索引位置而非播放状态，切歌时封面与文字基线 ±0px 零跳动。
 */
internal fun computeGroupedPlayingRowGeometry(
    index: Int,
    itemCount: Int,
    outerCornerRadiusDp: Float = SearchDesignTokens.CardCornerRadiusDp,
    insetDp: Float = SearchDesignTokens.PlayingRowInsetDp,
    innerVerticalGapDp: Float = SearchDesignTokens.PlayingRowInnerVerticalGapDp,
): GroupedPlayingRowGeometry {
    val safeCount = itemCount.coerceAtLeast(1)
    val safeIndex = index.coerceIn(0, safeCount - 1)
    val isFirst = safeIndex == 0
    val isLast = safeIndex == safeCount - 1
    val concentricRadius = (outerCornerRadiusDp - insetDp).coerceAtLeast(12f)
    val innerRadius = (concentricRadius - 2f).coerceAtLeast(12f)
    return GroupedPlayingRowGeometry(
        horizontalInsetDp = insetDp,
        topInsetDp = if (isFirst) insetDp else innerVerticalGapDp,
        bottomInsetDp = if (isLast) insetDp else innerVerticalGapDp,
        topCornerRadiusDp = if (isFirst) concentricRadius else innerRadius,
        bottomCornerRadiusDp = if (isLast) concentricRadius else innerRadius,
    )
}

/**
 * 统一的正在播放歌曲行柔和加深背景色（适配浅色模式、深色模式与关闭取色岩灰模式）：
 * 在搜索页（云端/本地分组白卡）与本地曲库（SongRow / RankSongRow / 详情页）间保持一致质感。
 */
internal fun playingSongRowBackgroundColor(
    dark: Boolean,
    primary: Color,
    onSurface: Color,
): Color {
    val neutralTint = if (dark) Color.White else onSurface
    val neutralAlpha = if (dark) 0.08f else 0.058f
    val primaryAlpha = if (dark) 0.145f else 0.088f
    return lerpColor(
        neutralTint.copy(alpha = neutralAlpha),
        primary.copy(alpha = primaryAlpha),
        0.48f,
    )
}

/** 液态滑动指示胶囊的逐帧几何（含速度驱动的水平拉伸与近似面积守恒的纵向微压缩）。 */
internal data class LiquidPillGeometry(
    val leftPx: Float,
    val widthPx: Float,
    val scaleY: Float,
)

/**
 * 计算液态滑动指示器在轨道中的实时形变几何：
 * - 静止（velocity = 0）时严格对齐 [leftPx] 与 [widthPx]，[scaleY] = 1f；
 * - 滑行时随实时水平速度 [velocityPxPerSec] 沿运动方向柔和拉伸，并做指数饱和限幅；
 * - 全程严格约束在 `[0f, trackWidthPx]` 轨道范围内，绝不越界或穿帮。
 */
internal fun computeLiquidPillGeometry(
    leftPx: Float,
    widthPx: Float,
    velocityPxPerSec: Float,
    trackWidthPx: Float,
): LiquidPillGeometry {
    val safeTrack = trackWidthPx.coerceAtLeast(1f)
    val safeWidth = widthPx.coerceIn(1f, safeTrack)
    val safeLeft = leftPx.coerceIn(0f, (safeTrack - safeWidth).coerceAtLeast(0f))
    val speed = abs(velocityPxPerSec)
    if (speed < 1f) {
        return LiquidPillGeometry(safeLeft, safeWidth, 1f)
    }
    // 饱和拉伸：速度越快拉长越明显，上限约 +16% 宽度，保持优雅果冻张力不过度变形
    val stretchFactor = 0.16f * (1f - exp(-speed / 1800f))
    val extraWidth = (safeWidth * stretchFactor).coerceAtMost(safeTrack - safeWidth)
    val stretchedWidth = (safeWidth + extraWidth).coerceAtMost(safeTrack)
    // 沿运动方向偏置伸展，尾部轻拖产生液态流动感
    val shift = if (velocityPxPerSec > 0f) -extraWidth * 0.62f else -extraWidth * 0.38f
    val finalLeft = (safeLeft + shift).coerceIn(0f, (safeTrack - stretchedWidth).coerceAtLeast(0f))
    val scaleY = (1f - stretchFactor * 0.42f).coerceIn(0.92f, 1f)
    return LiquidPillGeometry(finalLeft, stretchedWidth, scaleY)
}

/**
 * 顶部分栏按场景精简策略：
 * - 云端空查询态只展示 2 层统一液态轨道（作用域 + 5 大音源平台），把可视空间留给历史与输入法；
 * - 云端输入关键词后平滑展开第 3 层分类液态轨道；
 * - 本地模式无平台行，始终展示 2 层统一液态轨道（作用域 + 本地 4 分类），切源时头部等高不跳动。
 */
internal fun shouldShowSearchCategoryTrack(cloud: Boolean, query: String): Boolean =
    !cloud || query.isNotBlank()

/** 根容器坐标系中的矩形几何（像素单位）。 */
internal data class SearchRectPx(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val isValid: Boolean get() = width > 1f && height > 1f
}

/** 单一连续进度 [progress] 下，搜索形变胶囊、底栏退让与搜索页内容的逐帧几何与透明度。 */
internal data class SearchMorphFrame(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val cornerRadius: Float,
    val iconLeftOffset: Float,
    val fieldContentAlpha: Float,
    val cancelAlpha: Float,
    val cancelTranslationX: Float,
    val scrimAlpha: Float,
    val contentAlpha: Float,
    val contentTranslationY: Float,
    val bottomNavAlpha: Float,
    val bottomNavTranslationY: Float,
    val bottomNavScale: Float,
    val miniPlayerHideProgress: Float,
)

/**
 * 底部主导航胶囊在搜索展开期间的统一退让曲线。
 * 0.00 -> 0.44 从容舒展退让，与搜索圆钮起步拉伸平滑衔接。
 */
internal fun searchBottomChromeHide(progress: Float): Float =
    searchSmoothstep(0.0f, 0.44f, progress.coerceIn(0f, 1f))

/**
 * 迷你播放底栏在搜索展开期间的退让曲线：
 * 在 0.00 -> 0.30 内干脆柔和退让完成，配合 Z 轴层级隔离，
 * 确保飞行中的搜索胶囊起飞与归位全程清晰位于最上层，绝不被迷你底栏压住发虚。
 */
internal fun searchMiniChromeHide(progress: Float): Float =
    searchSmoothstep(0.0f, 0.30f, progress.coerceIn(0f, 1f))

/**
 * 手机版搜索全生命周期中，迷你播放底栏的停靠位置、显隐与 Z 轴层级协同状态：
 * - [dockProgress]：0f 为主页底部导航栏上方原位，1f 为搜索页屏幕底部黄金停靠位（告别半空悬停）；
 * - [hideProgress]：0f 完全可见可操作，1f 柔和微缩隐退（飞行过渡期与软键盘弹出态自动避让）；
 * - [aboveSearchOverlay]：仅当搜索页已落位且软键盘收起时为 true（升至搜索列表之上可控播/展开全屏播放页）。
 */
internal data class SearchMiniPlayerState(
    val hideProgress: Float,
    val dockProgress: Float,
    val aboveSearchOverlay: Boolean,
)

/**
 * 统一裁决手机版迷你播放底栏在搜索态的和谐位置、显隐与层级：
 * - 主页静止态：显示在导航栏上方原位（dock=0, hide=0, above=false）；
 * - 二段下拉预联动 / 搜索展开飞行期（progress < 0.90）：先柔和退让且位于搜索浮层之下，绝不压盖飞行胶囊；
 * - 搜索页落位 + 键盘弹出：停在底部黄金位但保持隐藏（dock=1, hide=1），绝不顶在键盘上方打架；
 * - 搜索页落位 + 键盘收起：以真液态玻璃浮现在底部黄金位并升至搜索列表之上（dock=1, hide=0, above=true）；
 * - 退出搜索收起期：若收起前已在底部黄金位可见，则全程不消失而是随 progress 平滑上移回主页导航栏上方原位；
 *   若收起前因键盘弹出处于隐藏态，则等 progress < 0.30 时随主页底栏同步柔和浮现。
 */
internal fun resolveSearchMiniPlayerState(
    visualProgress: Float,
    searchMounted: Boolean,
    searchExpanded: Boolean,
    imeVisible: Boolean,
    wasVisibleBeforeClose: Boolean,
    pullPreviewProgress: Float = 0f,
): SearchMiniPlayerState {
    val p = visualProgress.coerceIn(0f, 1f)
    if (!searchMounted && pullPreviewProgress <= 0.001f) {
        return SearchMiniPlayerState(hideProgress = 0f, dockProgress = 0f, aboveSearchOverlay = false)
    }
    if (!searchMounted) {
        // 顶部二段下拉预联动期间：柔和退让且停在搜索浮层之下
        return SearchMiniPlayerState(
            hideProgress = searchMiniChromeHide(p),
            dockProgress = 0f,
            aboveSearchOverlay = false,
        )
    }
    val dock = searchSmoothstep(0.10f, 0.86f, p)
    if (searchExpanded) {
        if (p < 0.90f) {
            return SearchMiniPlayerState(
                hideProgress = searchMiniChromeHide(p),
                dockProgress = dock,
                aboveSearchOverlay = false,
            )
        }
        return if (imeVisible) {
            SearchMiniPlayerState(hideProgress = 1f, dockProgress = 1f, aboveSearchOverlay = false)
        } else {
            SearchMiniPlayerState(hideProgress = 0f, dockProgress = 1f, aboveSearchOverlay = true)
        }
    }
    // 正在退出搜索：若收起前迷你底栏在底部黄金位可见，则顺滑随 dock 上移回主页原位零闪烁；否则在末段与底栏同步浮现
    val closeHide = if (wasVisibleBeforeClose && !imeVisible) 0f else searchMiniChromeHide(p)
    return SearchMiniPlayerState(
        hideProgress = closeHide,
        dockProgress = dock,
        aboveSearchOverlay = false,
    )
}

/**
 * 计算手机版搜索页底部停靠迷你播放底栏的下沿距屏幕底边距离（dp）：
 * - 隐藏手势条全屏（nav <= 0.5dp）：距底边 14dp，贴合屏幕圆角安全区；
 * - 全面屏手势导航（0.5dp < nav <= 32dp，如一加 ColorOS 16dp / 标准 Android 24dp，小白条顶边约 10~11dp）：
 *   对齐至 max(nav, 22dp)，稳稳坐落在小白条上方约 11~13dp 的屏幕最底部黄金位，
 *   不重复叠加主页 navigationOffsetDp 与额外间距，彻底消除悬空感与底部夹露整行歌曲；
 * - 经典三键导航栏（nav > 32dp，如 48dp）：在导航栏上沿额外留出 8dp 呼吸间距，不紧贴按键边缘。
 */
internal fun computeSearchDockedMiniBottomDp(navInsetDp: Float): Float {
    val nav = navInsetDp.coerceAtLeast(0f)
    return when {
        nav <= 0.5f -> 14f
        nav > 32f -> nav + 8f
        else -> maxOf(nav, 22f)
    }
}

/**
 * 参考 Apple Music / iOS 流体响应的悬浮胶囊搜索形变曲线（v1.0.53 舒缓调校）：
 * 展开采用 response≈0.41s 的柔和阻尼弹簧（stiffness = 235, dampingRatio = 0.90），
 * 告别过快冲顶的「傻快」感；收起略紧实利落（stiffness = 265, dampingRatio = 0.93），
 * 并支持中途打断无缝反向。
 */
internal fun searchMorphSpring(expanding: Boolean): SpringSpec<Float> =
    if (expanding) {
        spring(dampingRatio = 0.90f, stiffness = 235f, visibilityThreshold = 0.001f)
    } else {
        spring(dampingRatio = 0.93f, stiffness = 265f, visibilityThreshold = 0.001f)
    }

internal fun searchSmoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun searchLerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

/**
 * 计算搜索按钮形变为顶部搜索栏的精确逐帧参数。
 *
 * 关键保证：
 * - `progress == 0f` 时输出几何与 [anchor] 像素级完全重合，图标精确居中，便于与底部圆钮无缝交接；
 * - `progress == 1f` 时输出几何与 [target] 像素级完全重合，输入框与取消键满不透明度就绪；
 * - 弹簧极微小过冲只作用于位置与尺寸并做下界保护，圆角、透明度严格钳制在合法范围。
 */
internal fun computeSearchMorphFrame(
    anchor: SearchRectPx,
    target: SearchRectPx,
    progress: Float,
    iconSizePx: Float,
    fieldIconStartPaddingPx: Float,
    cancelSlideDistancePx: Float,
    contentSlideDistancePx: Float,
    bottomNavSlideDistancePx: Float,
    contentTopGapPx: Float = 0f,
): SearchMorphFrame {
    val safeAnchor = if (anchor.isValid) anchor else target
    val clamped = progress.coerceIn(0f, 1f)
    val morph = progress.coerceIn(-0.02f, 1.025f)

    // 水平宽度与高度按主弹簧平滑拉伸；垂直轨迹使用快起慢落柔和弧线，
    // 使搜索胶囊更早飞越下方分栏区域并在顶栏附近从容减速落位，杜绝胶囊压在分栏轨道上。
    val width = searchLerp(safeAnchor.width, target.width, morph).coerceAtLeast(minOf(safeAnchor.width, target.width) * 0.85f)
    val height = searchLerp(safeAnchor.height, target.height, morph).coerceAtLeast(minOf(safeAnchor.height, target.height) * 0.85f)
    val anchorCenterX = safeAnchor.left + safeAnchor.width * 0.5f
    val anchorCenterY = safeAnchor.top + safeAnchor.height * 0.5f
    val targetCenterX = target.left + target.width * 0.5f
    val targetCenterY = target.top + target.height * 0.5f
    val yCurve = (1f - (1f - clamped).pow(2.6f)) + (morph - clamped) * 0.25f
    val centerX = searchLerp(anchorCenterX, targetCenterX, morph)
    val centerY = searchLerp(anchorCenterY, targetCenterY, yCurve)
    val left = centerX - width * 0.5f
    val top = centerY - height * 0.5f
    val cornerRadius = (minOf(width, height) * 0.5f).coerceAtLeast(1f)

    val centeredStartIconLeft = ((safeAnchor.width - iconSizePx) * 0.5f).coerceAtLeast(0f)
    // 从底部圆形搜索钮（窄锚点）起飞时图标居中；从顶部二段长拉宽预览胶囊起飞时图标偏左对齐避免横向跳动
    val startIconLeft = if (safeAnchor.width > target.width * 0.45f) {
        minOf(centeredStartIconLeft, fieldIconStartPaddingPx * 1.6f)
    } else {
        centeredStartIconLeft
    }
    val iconLeftOffset = searchLerp(startIconLeft, fieldIconStartPaddingPx, searchSmoothstep(0.08f, 0.82f, clamped))

    // 几何零压盖硬门控：
    // 仅当飞行胶囊底边已完全高于下方分栏轨道顶边（target.bottom + contentTopGapPx）后，
    // 分栏轨道与下方内容区才允许开始淡入；胶囊抵达 target.bottom 时门控严格收敛为 1f，
    // 从数学层面 100% 杜绝胶囊盖压分栏，同时保证终态 contentAlpha == 1f。
    val capsuleBottom = top + height
    val clearanceBand = if (contentTopGapPx > 0.5f) contentTopGapPx else maxOf(target.height * 0.25f, 12f)
    val contentTopEdge = target.bottom + clearanceBand
    val clearanceGate = if (safeAnchor.top > target.top + 1f) {
        val rawClearance = ((contentTopEdge - capsuleBottom) / clearanceBand).coerceIn(0f, 1f)
        searchSmoothstep(0f, 1f, rawClearance)
    } else {
        1f
    }

    val fieldContentAlpha = searchSmoothstep(0.56f, 0.90f, clamped)
    val cancelPhase = searchSmoothstep(0.62f, 0.95f, clamped)
    val scrimAlpha = searchSmoothstep(0.0f, 0.78f, clamped)
    val contentAlpha = searchSmoothstep(0.68f, 0.98f, clamped) * clearanceGate
    val navHide = searchBottomChromeHide(clamped)
    val miniHide = searchMiniChromeHide(clamped)

    return SearchMorphFrame(
        left = left,
        top = top,
        width = width,
        height = height,
        cornerRadius = cornerRadius,
        iconLeftOffset = iconLeftOffset,
        fieldContentAlpha = fieldContentAlpha,
        cancelAlpha = cancelPhase,
        cancelTranslationX = (1f - cancelPhase) * cancelSlideDistancePx,
        scrimAlpha = scrimAlpha,
        contentAlpha = contentAlpha,
        contentTranslationY = (1f - contentAlpha) * contentSlideDistancePx,
        bottomNavAlpha = 1f - navHide,
        bottomNavTranslationY = navHide * bottomNavSlideDistancePx,
        bottomNavScale = searchLerp(1f, 0.93f, navHide),
        miniPlayerHideProgress = miniHide,
    )
}

/**
 * 计算锁存式 IME 底部滚动缓冲（dp）：
 *
 * 根治「键盘弹出时滑动搜索列表，键盘退场逐帧压缩 contentPadding.bottom 导致卡顿与强行拉回顶部」：
 * - 键盘升起（[liveImeDp] > [currentLatchedDp]）时平滑提升缓冲上限以保证可滚出键盘上方；
 * - 列表滑动或惯性滑行期间（[isScrolling] == true）严格锁存当前缓冲高度绝不缩减，零重排零反向拉扯；
 * - 仅当滑动彻底停止、键盘完全收起（[liveImeDp] <= 0.5f）且列表已回到顶部（[isAtTop] == true）时，
 *   无感归零释放多余缓冲；若用户停在列表下方继续浏览则保持缓冲不把画面拽回顶部。
 */
internal fun resolveLatchedImeBufferDp(
    currentLatchedDp: Float,
    liveImeDp: Float,
    isScrolling: Boolean,
    isAtTop: Boolean,
): Float {
    val safeCurrent = currentLatchedDp.coerceAtLeast(0f)
    val safeLive = liveImeDp.coerceAtLeast(0f)
    if (safeLive > safeCurrent) return safeLive
    if (isScrolling) return safeCurrent
    if (safeLive <= 0.5f && isAtTop) return 0f
    return safeCurrent
}

/**
 * 统一协调搜索入口按钮、底栏退让、背景模糊与搜索形变胶囊的单一状态源。
 *
 * 消除原来 Overlay -> SideEffect -> AuraRoot 的跨帧滞后：
 * - [isMounted] 为 true 时由形变胶囊全权接管渲染，底部原圆钮在同帧隐藏；
 * - 关闭动画彻底归零后才将 [isMounted] 置 false，同帧把渲染权交还给底部原圆钮，彻底杜绝末端闪烁或双影。
 */
@Stable
internal class SearchTransitionController(
    private val scope: CoroutineScope,
) {
    private val animatable = Animatable(0f)
    private var activeJob: Job? = null

    var isExpanded by mutableStateOf(false)
        private set

    var isMounted by mutableStateOf(false)
        private set

    /** 当前连续动效进度（实时读取 Animatable，零帧滞后）。 */
    val progress: Float
        get() = animatable.value

    /** 根容器在窗口中的左上角坐标。 */
    var rootOriginInWindow by mutableStateOf(Offset.Zero)
        private set

    /** 触发搜索的默认入口按钮（底栏圆钮 / 横屏侧栏图标）在窗口中的边界。 */
    var anchorBoundsInWindow by mutableStateOf<Rect?>(null)
        private set

    /** 从顶部二段下拉长拉松手时临时接管的预览胶囊边界，仅用于本次展开衔接，收起时仍优雅归位至底栏搜索钮。 */
    private var overrideOpenAnchorInWindow by mutableStateOf<Rect?>(null)

    /** 主页面二段式下拉接近/进入搜索段时的实时预联动进度（0..1），供底栏与背景轻柔呼应。 */
    var pullPreviewProgress by mutableStateOf(0f)
        private set

    /**
     * 综合搜索进度与顶部二段下拉预联动进度，供背景模糊、底栏与迷你底栏统一驱动：
     * 长拉阶段 2 预联动最多推进到 0.34f，松手后 animatable 从 0 -> 1 追上并平滑接管，
     * 保证背景柔焦与底栏退让全程严格单调、零回弹、零闪烁。
     */
    val visualBackdropProgress: Float
        get() = maxOf(progress.coerceIn(0f, 1f), pullPreviewProgress * 0.34f)

    /** 将当前生效的锚点换算到根容器坐标系中。 */
    val anchorRectInRoot: SearchRectPx?
        get() {
            val rect = (if (isExpanded) overrideOpenAnchorInWindow else null) ?: anchorBoundsInWindow ?: return null
            val candidate = SearchRectPx(
                left = rect.left - rootOriginInWindow.x,
                top = rect.top - rootOriginInWindow.y,
                width = rect.width,
                height = rect.height,
            )
            return candidate.takeIf { it.isValid }
        }

    fun updateRootOrigin(origin: Offset) {
        if (rootOriginInWindow != origin) {
            rootOriginInWindow = origin
        }
    }

    fun updateAnchorBounds(bounds: Rect) {
        if (bounds.width > 1f && bounds.height > 1f && anchorBoundsInWindow != bounds) {
            anchorBoundsInWindow = bounds
        }
    }

    fun updatePullPreview(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (pullPreviewProgress != clamped) {
            pullPreviewProgress = clamped
        }
    }

    fun open() {
        overrideOpenAnchorInWindow = null
        pullPreviewProgress = 0f
        isMounted = true
        isExpanded = true
        activeJob?.cancel()
        activeJob = scope.launch {
            animatable.animateTo(1f, searchMorphSpring(expanding = true))
            animatable.snapTo(1f)
        }
    }

    /** 由主页/云端/本地二段长拉松手触发：以顶部下拉预览胶囊为无缝起点丝滑展开为顶栏搜索框。 */
    fun openFromPullAnchor(previewBounds: Rect?) {
        overrideOpenAnchorInWindow = previewBounds?.takeIf { it.width > 1f && it.height > 1f }
        // 保留当前 pullPreviewProgress，待 animatable.value 超过预联动值后自动单调接管，杜绝松手瞬间 1 帧回弹
        isMounted = true
        isExpanded = true
        activeJob?.cancel()
        activeJob = scope.launch {
            animatable.snapTo(0f)
            animatable.animateTo(1f, searchMorphSpring(expanding = true))
            animatable.snapTo(1f)
            pullPreviewProgress = 0f
            overrideOpenAnchorInWindow = null
        }
    }

    fun close() {
        if (!isMounted && !isExpanded) return
        overrideOpenAnchorInWindow = null
        pullPreviewProgress = 0f
        isExpanded = false
        activeJob?.cancel()
        activeJob = scope.launch {
            animatable.animateTo(0f, searchMorphSpring(expanding = false))
            animatable.snapTo(0f)
            if (!isExpanded) {
                isMounted = false
            }
        }
    }

    fun toggle() {
        if (isExpanded) close() else open()
    }

    fun closeImmediately() {
        activeJob?.cancel()
        overrideOpenAnchorInWindow = null
        pullPreviewProgress = 0f
        isExpanded = false
        isMounted = false
        scope.launch {
            animatable.snapTo(0f)
        }
    }
}

@Composable
internal fun rememberSearchTransitionController(): SearchTransitionController {
    val scope = rememberCoroutineScope()
    return remember(scope) { SearchTransitionController(scope) }
}

/** 搜索界面主内容区清晰状态机。 */
internal enum class SearchUiState {
    IDLE,
    LOADING,
    ERROR,
    EMPTY_RESULTS,
    RESULTS,
}

internal fun resolveSearchUiState(
    query: String,
    searching: Boolean,
    error: String?,
    resultCount: Int,
): SearchUiState = when {
    query.isBlank() -> SearchUiState.IDLE
    searching -> SearchUiState.LOADING
    !error.isNullOrBlank() && resultCount == 0 -> SearchUiState.ERROR
    resultCount == 0 -> SearchUiState.EMPTY_RESULTS
    else -> SearchUiState.RESULTS
}

internal enum class SearchSuggestionKind {
    HISTORY,
    LOCAL_TRACK,
    LOCAL_ARTIST,
    LOCAL_ALBUM,
}

internal data class SearchSuggestionItem(
    val text: String,
    val subtitle: String,
    val kind: SearchSuggestionKind,
)

/**
 * 结合搜索历史与本地曲库元数据生成的轻量化实时联想建议：
 * 优先历史前缀/包含匹配，再补足本地艺人、专辑与曲目标题，保证去重与顺序稳定。
 */
internal fun buildSearchSuggestions(
    query: String,
    history: List<String>,
    localSongs: List<Song>,
    limit: Int = 5,
): List<SearchSuggestionItem> {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || limit <= 0) return emptyList()
    val results = ArrayList<SearchSuggestionItem>(limit)
    val seen = HashSet<String>()
    fun tryAdd(text: String, subtitle: String, kind: SearchSuggestionKind): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || clean.equals(trimmed, ignoreCase = true)) return false
        if (!seen.add(clean.lowercase())) return false
        results.add(SearchSuggestionItem(clean, subtitle, kind))
        return results.size >= limit
    }

    // 1. 历史记录优先（前缀匹配排在子串匹配之前）
    val historyMatches = history.filter { it.contains(trimmed, ignoreCase = true) }
        .sortedBy { if (it.startsWith(trimmed, ignoreCase = true)) 0 else 1 }
    for (item in historyMatches) {
        if (tryAdd(item, "", SearchSuggestionKind.HISTORY)) return results
    }

    // 2. 本地艺人 / 专辑 / 曲目标题快速联想
    for (song in localSongs) {
        if (song.artist.contains(trimmed, ignoreCase = true)) {
            if (tryAdd(song.artist, "", SearchSuggestionKind.LOCAL_ARTIST)) return results
        }
        if (song.album.contains(trimmed, ignoreCase = true)) {
            if (tryAdd(song.album, song.artist, SearchSuggestionKind.LOCAL_ALBUM)) return results
        }
        if (song.title.contains(trimmed, ignoreCase = true)) {
            if (tryAdd(song.title, song.artist, SearchSuggestionKind.LOCAL_TRACK)) return results
        }
    }
    return results
}

internal data class SearchResultSection(
    val category: SearchCategory,
    val items: List<HomeSearchResult>,
)

/**
 * 当处于「综合」分类且结果包含多种类型时，按 Apple Music 搜索结果层级分组：
 * 艺人 -> 专辑 -> 单曲 -> 歌词 -> 声音 -> 博客。
 * 若结果只有单一类别或明确选择了具体分类，则保持扁平顺序不额外加分组头。
 */
internal fun groupSearchResultsByCategory(
    category: SearchCategory,
    results: List<HomeSearchResult>,
): List<SearchResultSection> {
    if (results.isEmpty()) return emptyList()
    val actionable = results.filterNot { it.key == "more" }
    if (category != SearchCategory.ALL) {
        return listOf(SearchResultSection(category, actionable))
    }
    val distinctKinds = actionable.mapNotNull { it.category }.distinct()
    if (distinctKinds.size <= 1) {
        return listOf(SearchResultSection(distinctKinds.firstOrNull() ?: SearchCategory.SONG, actionable))
    }
    val order = listOf(
        SearchCategory.ARTIST,
        SearchCategory.ALBUM,
        SearchCategory.SONG,
        SearchCategory.LYRICS,
        SearchCategory.VOICE,
        SearchCategory.BLOG,
        SearchCategory.ALL,
    )
    return order.mapNotNull { kind ->
        val matching = actionable.filter { (it.category ?: SearchCategory.SONG) == kind }
        if (matching.isEmpty()) null else SearchResultSection(kind, matching)
    }
}
