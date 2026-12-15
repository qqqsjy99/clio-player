// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import btm.m.auraplayer.ui.player.PlayerNavigationGeometry

internal data class DockItem(val start: Dp, val bottom: Dp, val width: Dp, val height: Dp)

/**
 * Coordinates are relative to the content pane and its bottom safe area.
 *
 * When a mini player is present on portrait screens, the compact state reserves center priority
 * for the full mini player between a single destination nav anchor on the left and a dedicated
 * search button on the right: `[Nav] [Full Mini Player] [Search]`.
 */
internal class ClioDockGeometry(
    val width: Dp,
    tabCount: Int,
    landscapeWidth: Dp?,
    private val landscapeEndInset: Dp,
    val hasMini: Boolean,
) {
    private val metrics = PlayerNavigationGeometry
    private val landscape = landscapeWidth != null
    private val expandedInset = metrics.outerInset
    private val compactInset = if (width < 340.dp) 8.dp else 10.dp
    private val bottom = if (landscape) 0.dp else metrics.bottomSpacing
    private val expandedGap = metrics.searchGap
    private val compactGap = 6.dp
    private val compactHeight = 50.dp
    private val compactAnchorSize = if (width < 340.dp) 48.dp else 50.dp
    private val expandedHeight = metrics.barHeight

    /** True when the navigation capsule collapses into a single destination anchor to yield space to the mini player. */
    val collapsesToSingleAnchor: Boolean = hasMini

    private val expandedNavWidth = (landscapeWidth ?: metrics.bodyWidth(width)).coerceAtLeast(1.dp)
    private val compactNavWidth = if (collapsesToSingleAnchor) {
        compactAnchorSize.coerceAtMost(expandedNavWidth)
    } else {
        (tabCount * 48 + 10).dp.coerceAtMost(expandedNavWidth)
    }
    private val expandedMiniWidth = (landscapeWidth ?: (width - expandedInset * 2)).coerceAtLeast(1.dp)
    private val compactSearchWidth = compactAnchorSize
    private val compactSearchStart = width - compactInset - compactSearchWidth

    private val centerMiniStart = compactInset + compactNavWidth + compactGap
    private val centerMiniWidth = (compactSearchStart - compactGap - centerMiniStart).coerceAtLeast(1.dp)
    val inlineMini: Boolean = hasMini && !landscape && centerMiniWidth >= 160.dp

    private val compactLandscapeNavStart = width - landscapeEndInset - compactNavWidth
    private val compactLandscapeMiniMax = (compactLandscapeNavStart - 16.dp - expandedInset).coerceAtLeast(160.dp)
    private val compactMiniWidth = when {
        landscape -> minOf(compactLandscapeMiniMax, maxOf(expandedMiniWidth, 240.dp))
        inlineMini -> centerMiniWidth
        else -> minOf(expandedMiniWidth, maxOf(160.dp, expandedMiniWidth * .86f))
    }

    private val expandedNavStart = if (landscape) width - landscapeEndInset - expandedNavWidth else expandedInset
    private val compactNavStart = when {
        landscape -> compactLandscapeNavStart
        inlineMini -> compactInset
        else -> (width - compactNavWidth - compactGap - compactSearchWidth) / 2
    }
    private val expandedMiniStart = expandedInset
    private val compactMiniStart = when {
        landscape -> expandedInset
        inlineMini -> centerMiniStart
        else -> (width - compactMiniWidth) / 2
    }

    fun navigation(progress: Float): DockItem {
        val gather = dockPhase(progress, 0f, .68f)
        return DockItem(
            lerp(expandedNavStart, compactNavStart, gather),
            bottom,
            lerp(expandedNavWidth, compactNavWidth, gather),
            lerp(expandedHeight, compactHeight, progress),
        )
    }

    fun search(progress: Float): DockItem {
        val gather = dockPhase(progress, 0f, .68f)
        val size = lerp(expandedHeight, compactSearchWidth, progress)
        val expandedSearchStart = expandedNavStart + expandedNavWidth + expandedGap
        val start = if (inlineMini) {
            lerp(expandedSearchStart, compactSearchStart, gather)
        } else {
            val nav = navigation(progress)
            minOf(nav.start + nav.width + lerp(expandedGap, compactGap, progress), width - compactInset - size)
        }
        return DockItem(start, bottom, size, lerp(expandedHeight, compactHeight, progress))
    }

    fun mini(progress: Float): DockItem {
        val height = lerp(if (landscape) expandedHeight else metrics.miniHeight, compactHeight, progress)
        val horizontal = dockPhase(progress, 0f, .66f)
        val drop = dockPhase(progress, .46f, 1f)
        val expandedBaseline = bottom + expandedHeight + metrics.miniGap
        return DockItem(
            lerp(expandedMiniStart, compactMiniStart, horizontal),
            when {
                landscape -> bottom
                inlineMini -> lerp(expandedBaseline, bottom, drop)
                else -> lerp(expandedBaseline, bottom + compactHeight + compactGap, drop)
            },
            lerp(expandedMiniWidth, compactMiniWidth, horizontal),
            height,
        )
    }

    /**
     * 含双向液态玻璃弹性越位的导航视觉轮廓：
     * 收起越位（overshoot > 0）向中心轻柔收紧并下沉回弹；展开越位（overshoot < 0）舒展微涨再落定。
     * 仅作用于视觉渲染轮廓，外层触控锚点保持使用 [navigation] 的稳定 [0, 1] 几何。
     */
    fun visualNavigation(progress: Float, overshoot: Float): DockItem {
        val base = navigation(progress)
        val o = overshoot.coerceIn(-.14f, .14f)
        if (o == 0f) return base
        return if (o > 0f) {
            val dw = -38.dp * o
            val dh = -38.dp * o
            val dy = -34.dp * o
            DockItem(
                start = base.start - dw / 2f,
                bottom = base.bottom + dy,
                width = (base.width + dw).coerceAtLeast(36.dp),
                height = (base.height + dh).coerceAtLeast(36.dp),
            )
        } else {
            val b = -o
            val dw = 44.dp * b
            val dh = 32.dp * b
            if (landscape) {
                val newW = base.width + dw
                val maxW = (width - landscapeEndInset - expandedInset - 16.dp - compactMiniWidth).coerceAtLeast(base.width)
                val finalW = minOf(newW, maxW)
                DockItem(
                    start = base.start + base.width - finalW,
                    bottom = base.bottom + 10.dp * b,
                    width = finalW,
                    height = base.height + dh,
                )
            } else {
                val searchVis = visualSearch(progress, o)
                val start = maxOf(6.dp, base.start - dw * .45f)
                val maxW = (searchVis.start - 4.dp - start).coerceAtLeast(base.width)
                DockItem(
                    start = start,
                    bottom = base.bottom + 10.dp * b,
                    width = minOf(base.width + dw, maxW),
                    height = base.height + dh,
                )
            }
        }
    }

    /** 含双向液态玻璃弹性越位的搜索圆钮视觉轮廓（1:1 真实尺寸驱动 backdrop 与高光，无刚性缩放失真）。 */
    fun visualSearch(progress: Float, overshoot: Float): DockItem {
        val base = search(progress)
        val o = overshoot.coerceIn(-.14f, .14f)
        if (o == 0f) return base
        return if (o > 0f) {
            val d = -38.dp * o
            DockItem(
                start = base.start - d / 2f,
                bottom = base.bottom - 34.dp * o,
                width = (base.width + d).coerceAtLeast(36.dp),
                height = (base.height + d).coerceAtLeast(36.dp),
            )
        } else {
            val b = -o
            val d = 34.dp * b
            val newSize = base.width + d
            val start = minOf(width - 6.dp - newSize, base.start + d * .15f)
            DockItem(
                start = start,
                bottom = base.bottom + 10.dp * b,
                width = newSize,
                height = base.height + d,
            )
        }
    }

    /** 含双向液态玻璃弹性越位的迷你播放器视觉轮廓，与左右玻璃同步呼吸且全程零碰撞。 */
    fun visualMini(progress: Float, overshoot: Float): DockItem {
        val base = mini(progress)
        val o = overshoot.coerceIn(-.14f, .14f)
        if (o == 0f) return base
        return if (o > 0f) {
            val dw = -(if (landscape) 52.dp else 96.dp) * o
            val dh = -38.dp * o
            val dy = -(if (landscape) 26.dp else 56.dp) * o
            DockItem(
                start = if (landscape) base.start else base.start - dw / 2f,
                bottom = base.bottom + dy,
                width = (base.width + dw).coerceAtLeast(140.dp),
                height = (base.height + dh).coerceAtLeast(40.dp),
            )
        } else {
            val b = -o
            val dw = (if (landscape) 36.dp else 54.dp) * b
            val dh = 30.dp * b
            if (landscape) {
                val navVis = visualNavigation(progress, o)
                val maxW = (navVis.start - 12.dp - base.start).coerceAtLeast(base.width)
                DockItem(
                    start = base.start,
                    bottom = base.bottom + 14.dp * b,
                    width = minOf(base.width + dw, maxW),
                    height = base.height + dh,
                )
            } else {
                val start = maxOf(6.dp, base.start - dw / 2f)
                val maxW = (width - start * 2f).coerceAtLeast(base.width)
                DockItem(
                    start = start,
                    bottom = base.bottom + 74.dp * b,
                    width = minOf(base.width + dw, maxW),
                    height = base.height + dh,
                )
            }
        }
    }
}

internal fun dockPhase(progress: Float, start: Float, end: Float): Float {
    val fraction = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}

internal fun capsuleChromeReveal(playerExpansion: Float): Float =
    1f - dockPhase(playerExpansion, .04f, .52f)
