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
    landscapeEndInset: Dp,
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
        val gather = dockPhase(progress, 0f, .60f)
        return DockItem(
            lerp(expandedNavStart, compactNavStart, gather),
            bottom,
            lerp(expandedNavWidth, compactNavWidth, gather),
            lerp(expandedHeight, compactHeight, progress),
        )
    }

    fun search(progress: Float): DockItem {
        val gather = dockPhase(progress, 0f, .60f)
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
        val horizontal = dockPhase(progress, 0f, .58f)
        val drop = dockPhase(progress, .56f, 1f)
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
}

internal fun dockPhase(progress: Float, start: Float, end: Float): Float {
    val fraction = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}

internal fun capsuleChromeReveal(playerExpansion: Float): Float =
    1f - dockPhase(playerExpansion, .04f, .52f)
