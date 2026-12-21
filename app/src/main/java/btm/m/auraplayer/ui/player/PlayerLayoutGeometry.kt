// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.BuildConfig

/** Compute once for both the cover position and the controls' additional inset. */
internal fun playerCoverInset(width: Dp, coverSize: Dp, outerMargin: Dp): Dp =
    ((width - coverSize) / 2 - outerMargin).coerceAtLeast(0.dp)

/**
 * Compute uniform control column X and width for non-landscape viewports so top rows
 * (title & progress slider) never narrow into a pyramid above wider transport/volume/bottom rows.
 */
internal fun portraitControlColumnRange(width: Dp, outerMargin: Dp): Pair<Dp, Dp> {
    val safeMargin = outerMargin.coerceAtLeast(0.dp)
    val columnWidth = (width - safeMargin * 2).coerceAtLeast(24.dp)
    return safeMargin to columnWidth
}

/** Existing mini-player material recipe; shared with the page blur cap, not a new setting. */
internal fun playerMiniBlurRadius(style: String, blurPercent: Int): Dp =
    (when (style) {
        "liquid_glass" -> 3f
        "harmony_os_floating" -> 18f * .29f
        else -> 18f * .24f
    }).dp * blurPercent / 100f

/** Page content stays sharper than the mini-player glass for the entire reversible morph. */
internal fun playerTransitionBlurRadius(miniBlurRadius: Dp, expansion: Float): Dp =
    miniBlurRadius * .8f * expansion.coerceIn(0f, 1f)

internal fun landscapePlayerShellReveal(expansion: Float): Float =
    ((1f - expansion) / .7f).coerceIn(0f, 1f)

internal fun playerMorphCornerRadius(expansion: Float, miniRadius: Dp, screenRadius: Dp): Dp {
    val progress = expansion.coerceIn(0f, 1f)
    return miniRadius * (1f - progress) + screenRadius * progress
}

/**
 * Layer transform (pivot as fractions of the cover layer, reciprocal zoom) that cancels the full
 * player's opening-overshoot zoom for the full-bleed immersive cover. The cover's rounded corners
 * are authored to sit on the display corners in screen space; without this cancelation the zoom
 * pushes them off-screen and the corners flash square for the whole overshoot.
 */
internal data class CoverOvershootTransform(val pivotX: Float, val pivotY: Float, val scale: Float)

internal fun playerImmersiveCoverOvershootTransform(
    openScale: Float,
    screenWidth: Float,
    screenHeight: Float,
    coverX: Float,
    coverY: Float,
    coverWidth: Float,
    coverHeight: Float,
): CoverOvershootTransform {
    if (openScale <= 1f || coverWidth <= 0f || coverHeight <= 0f) {
        return CoverOvershootTransform(.5f, .5f, 1f)
    }
    return CoverOvershootTransform(
        pivotX = (screenWidth * .5f - coverX) / coverWidth,
        pivotY = (screenHeight * .5f - coverY) / coverHeight,
        scale = 1f / openScale,
    )
}

internal data class FullscreenPlayerCard(val left: Dp, val top: Dp, val width: Dp, val height: Dp)

/** Landscape 4:3, bottom-centered, with a readable cover area above and bounded tablet width. */
internal fun fullscreenPlayerCard(width: Dp, height: Dp, status: Dp, navigation: Dp): FullscreenPlayerCard {
    val availableHeight = (height - status - navigation - 64.dp).coerceAtLeast(1.dp)
    val cardWidth = minOf((width - 28.dp).coerceAtLeast(1.dp), 520.dp, availableHeight * (4f / 3f))
    val cardHeight = cardWidth * .75f
    return FullscreenPlayerCard((width - cardWidth) / 2, height - navigation - 14.dp - cardHeight, cardWidth, cardHeight)
}

internal fun isLandscapePlayerLayout(width: Dp, height: Dp): Boolean =
    width >= 480.dp && (if (BuildConfig.CLIO_CAR_EDITION) width >= height else width > height * 1.08f)

internal fun isCompactPlayerWindow(width: Dp, height: Dp, isMultiWindow: Boolean): Boolean =
    isMultiWindow || (!isLandscapePlayerLayout(width, height) && (height < 640.dp || width < 330.dp))

internal data class LandscapePlayerGeometry(
    val leftPaneX: Dp,
    val leftPaneWidth: Dp,
    val rightPaneX: Dp,
    val rightPaneWidth: Dp,
    val usableTop: Dp,
    val usableBottom: Dp,
    val usableHeight: Dp,
    val heroCoverSize: Dp,
    val heroCoverX: Dp,
    val heroCoverY: Dp,
    val lyricsCompactCoverSize: Dp,
    val lyricsCompactCoverX: Dp,
    val lyricsCompactCoverY: Dp,
    val controlStackHeight: Dp,
    val controlStackTop: Dp,
    val controlsScale: Float,
)

internal fun computeLandscapePlayerGeometry(
    width: Dp,
    height: Dp,
    leftInset: Dp,
    topInset: Dp,
    rightInset: Dp,
    bottomInset: Dp,
    showVolume: Boolean,
): LandscapePlayerGeometry {
    // Keep the two columns together on panoramic displays. The entire group is
    // centered inside the safe bounds, including asymmetric cutout/navigation insets.
    val car = BuildConfig.CLIO_CAR_EDITION
    val edgeMargin = if (car) {
        maxOf(18.dp, width * .05f, (width - leftInset - rightInset - 1400.dp) / 2)
    } else maxOf(18.dp, width * 0.032f)
    val safeLeft = leftInset + edgeMargin
    val safeRight = width - rightInset - edgeMargin
    val safeWidth = (safeRight - safeLeft).coerceAtLeast(220.dp)
    val paneGap = maxOf(22.dp, safeWidth * 0.045f)
    val leftPaneWidth = ((safeWidth - paneGap) * 0.43f).coerceAtLeast(120.dp)
    val rightPaneX = safeLeft + leftPaneWidth + paneGap
    val rightPaneWidth = (safeRight - rightPaneX).coerceAtLeast(180.dp)
    val usableTop = topInset + 24.dp
    val usableBottom = (height - bottomInset - 8.dp).coerceAtLeast(usableTop + 100.dp)
    val usableHeight = (usableBottom - usableTop).coerceAtLeast(100.dp)

    val heroCoverSize = if (car) {
        minOf(leftPaneWidth * .92f, usableHeight * .78f, 480.dp)
    } else minOf(leftPaneWidth * 0.88f, usableHeight * 0.84f, 340.dp).coerceAtLeast(84.dp)
    val heroCoverX = safeLeft + (leftPaneWidth - heroCoverSize) / 2
    val heroCoverY = usableTop + (usableHeight - heroCoverSize) / 2

    val baseControlHeight = if (showVolume) 276.dp else 234.dp
    val controlsScale = (usableHeight.value / baseControlHeight.value).coerceIn(0.76f, 1.04f)
    val normalStack = (baseControlHeight * controlsScale).coerceAtLeast(168.dp)
    val controlStackHeight = minOf(usableHeight, if (car) maxOf(normalStack, heroCoverSize * .86f) else normalStack)
    val controlStackTop = usableTop + (usableHeight - controlStackHeight) / 2

    // Non-immersed lyrics/queue mode uses a sleek compact cover + full metadata/controls in the left pane.
    val lyricsCompactCoverSize = if (car) {
        minOf(usableHeight * .28f, leftPaneWidth * .33f, 138.dp, (usableHeight - 158.dp).coerceAtLeast(54.dp))
    } else minOf(usableHeight * 0.36f, leftPaneWidth * 0.40f, 128.dp).coerceAtLeast(64.dp)
    val lyricsCompactCoverX = safeLeft
    val lyricsCompactCoverY = usableTop + 6.dp

    return LandscapePlayerGeometry(
        leftPaneX = safeLeft,
        leftPaneWidth = leftPaneWidth,
        rightPaneX = rightPaneX,
        rightPaneWidth = rightPaneWidth,
        usableTop = usableTop,
        usableBottom = usableBottom,
        usableHeight = usableHeight,
        heroCoverSize = heroCoverSize,
        heroCoverX = heroCoverX,
        heroCoverY = heroCoverY,
        lyricsCompactCoverSize = lyricsCompactCoverSize,
        lyricsCompactCoverX = lyricsCompactCoverX,
        lyricsCompactCoverY = lyricsCompactCoverY,
        controlStackHeight = controlStackHeight,
        controlStackTop = controlStackTop,
        controlsScale = controlsScale,
    )
}

internal data class ImmersiveCoverGeometry(
    val coverX: Dp,
    val coverY: Dp,
    val coverWidth: Dp,
    val coverHeight: Dp,
    val titleY: Dp,
    val seekY: Dp,
)

internal fun computeImmersiveCoverGeometry(
    width: Dp,
    height: Dp,
    statusTop: Dp,
    seekCeiling: Dp,
    titleToSeek: Dp,
    compactWindow: Boolean,
): ImmersiveCoverGeometry {
    val targetSeek = height * (if (compactWindow) 0.575f else 0.625f)
    val minTitleY = statusTop + (if (compactWindow) 44.dp else 64.dp)
    val minSeekY = minTitleY + titleToSeek
    val seekY = if (seekCeiling <= minSeekY) {
        seekCeiling.coerceAtLeast(statusTop + titleToSeek + 12.dp)
    } else {
        targetSeek.coerceIn(minSeekY, seekCeiling)
    }
    val titleY = (seekY - titleToSeek).coerceAtLeast(statusTop + 28.dp)
    val coverHeight = (seekY + 12.dp).coerceIn(height * 0.46f, height * 0.69f)
    return ImmersiveCoverGeometry(
        coverX = 0.dp,
        coverY = 0.dp,
        coverWidth = width.coerceAtLeast(1.dp),
        coverHeight = coverHeight.coerceAtLeast(1.dp),
        titleY = titleY,
        seekY = seekY,
    )
}

internal fun computeLandscapeImmersiveCoverGeometry(
    width: Dp,
    height: Dp,
): ImmersiveCoverGeometry = ImmersiveCoverGeometry(
    coverX = 0.dp,
    coverY = 0.dp,
    // Landscape used to stop the expanded cover at the right pane, which left the rest of the
    // screen (including the area behind the status/navigation bars) as a flat fill and made the
    // backdrop look cut in half. Keep one continuous cover-derived layer across the full width;
    // the horizontal feather still blends it out behind the controls. Portrait keeps its own
    // geometry, so its existing look is unchanged.
    coverWidth = width.coerceAtLeast(1.dp),
    coverHeight = height.coerceAtLeast(1.dp),
    titleY = 0.dp,
    seekY = 0.dp,
)
