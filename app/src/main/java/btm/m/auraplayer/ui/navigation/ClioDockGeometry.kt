// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import btm.m.auraplayer.ui.player.PlayerNavigationGeometry

internal data class DockItem(val start: Dp, val bottom: Dp, val width: Dp, val height: Dp)

/** Coordinates are relative to the content pane and its bottom safe area. */
internal class ClioDockGeometry(
    width: Dp,
    tabCount: Int,
    landscapeWidth: Dp?,
    landscapeEndInset: Dp,
    hasMini: Boolean,
) {
    private val metrics = PlayerNavigationGeometry
    private val landscape = landscapeWidth != null
    private val inset = metrics.outerInset
    private val bottom = if (landscape) 0.dp else metrics.bottomSpacing
    private val gap = metrics.searchGap
    private val compactHeight = 48.dp
    private val expandedHeight = metrics.barHeight
    private val expandedNavWidth = (landscapeWidth ?: metrics.bodyWidth(width)).coerceAtLeast(1.dp)
    private val compactNavWidth = (tabCount * 48 + 10).dp.coerceAtMost(expandedNavWidth)
    private val expandedMiniWidth = (landscapeWidth ?: (width - inset * 2)).coerceAtLeast(1.dp)
    private val compactSearchStart = width - inset - compactHeight
    private val trailingNavStart = compactSearchStart - gap - compactNavWidth
    private val inlineMiniWidth = trailingNavStart - gap - inset
    private val inlineMini = hasMini && !landscape && inlineMiniWidth >= 100.dp
    private val compactMiniWidth = when {
        landscape -> minOf(expandedMiniWidth, maxOf(144.dp, expandedMiniWidth * .74f))
        inlineMini -> inlineMiniWidth
        else -> minOf(expandedMiniWidth, maxOf(100.dp, expandedMiniWidth * .65f))
    }
    private val expandedNavStart = if (landscape) width - landscapeEndInset - expandedNavWidth else inset
    private val compactNavStart = when {
        landscape -> width - landscapeEndInset - compactNavWidth
        inlineMini -> trailingNavStart
        else -> (width - compactNavWidth - gap - compactHeight) / 2
    }

    fun navigation(progress: Float): DockItem {
        val gather = dockPhase(progress, 0f, .72f)
        return DockItem(
            lerp(expandedNavStart, compactNavStart, gather),
            bottom,
            lerp(expandedNavWidth, compactNavWidth, gather),
            lerp(expandedHeight, compactHeight, progress),
        )
    }

    fun search(progress: Float): DockItem {
        val nav = navigation(progress)
        val size = lerp(expandedHeight, compactHeight, progress)
        val start = minOf(nav.start + nav.width + gap, compactSearchStart + compactHeight - size)
        return DockItem(start, bottom, size, size)
    }

    fun mini(progress: Float): DockItem {
        val height = lerp(if (landscape) expandedHeight else metrics.miniHeight, compactHeight, progress)
        val drop = dockPhase(progress, .52f, 1f)
        val expandedBaseline = bottom + expandedHeight + metrics.miniGap
        return DockItem(
            inset,
            when {
                landscape -> bottom
                inlineMini -> lerp(expandedBaseline, bottom, drop)
                else -> lerp(expandedBaseline, bottom + compactHeight + gap, drop)
            },
            lerp(expandedMiniWidth, compactMiniWidth, dockPhase(progress, 0f, .66f)),
            height,
        )
    }
}

internal fun dockPhase(progress: Float, start: Float, end: Float): Float {
    val fraction = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}

internal fun capsuleChromeReveal(playerExpansion: Float): Float =
    1f - dockPhase(playerExpansion, .04f, .52f)
