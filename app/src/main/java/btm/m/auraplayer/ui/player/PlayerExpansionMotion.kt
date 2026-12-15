// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import android.animation.ValueAnimator
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.exp

internal fun playerDragProgress(progress: Float, deltaY: Float, travel: Float): Float =
    // Allow a regrab to unwind an existing overshoot. At an anchor, reverse immediately.
    (progress - deltaY / travel.coerceAtLeast(1f)).coerceIn(minOf(progress, 0f), maxOf(progress, 1f))

internal fun playerDragOpens(
    anchorOpen: Boolean,
    progress: Float,
    travelDp: Float,
    heightDp: Float,
    velocityYDp: Float,
    distanceYDp: Float,
): Boolean {
    val direction = if (anchorOpen) 1f else -1f
    val distance = (if (anchorOpen) 1f - progress else progress) * travelDp
    val velocity = velocityYDp * direction
    val threshold = maxOf(16f, minOf(112f, heightDp * .16f))
    val projected = distance + (velocity * .075f).coerceIn(-threshold * .6f, threshold * .6f)
    val crosses = distanceYDp * direction >= 16f && distance >= 16f &&
        (projected >= threshold || velocity >= 1000f)
    return if (crosses) !anchorOpen else anchorOpen
}

/** Deliberately bounded deformation for drawing only. Layout and hit testing use [PlayerExpansionMotion.progress]. */
internal fun playerOvershoot(distance: Float): Float =
    .875f * (1f - exp(-distance.coerceAtLeast(0f) / .048f))

internal fun playerSwipeSpring(): AnimationSpec<Float> =
    spring(dampingRatio = .61f, stiffness = 255f, visibilityThreshold = .0005f)

@Stable
internal class PlayerExpansionMotion(private val scope: CoroutineScope, open: Boolean) {
    var position by mutableFloatStateOf(if (open) 1f else 0f)
        private set
    val progress by derivedStateOf { position.coerceIn(0f, 1f) }
    var dragging by mutableStateOf(false)
        private set
    var destination by mutableStateOf<Boolean?>(null)
        private set
    private var animation: Job? = null
    private var velocity = 0f
    private var anchorOpen = open
    private var travel = 1f

    fun beginDrag(open: Boolean, travelPx: Float) {
        anchorOpen = destination ?: open
        travel = travelPx
        stop()
        dragging = true
    }

    fun dragBy(deltaY: Float) {
        position = playerDragProgress(position, deltaY, travel)
    }

    fun endDrag(velocityY: Float, distanceY: Float, density: Float, height: Float, released: Boolean, onFinish: (Boolean) -> Unit) {
        if (!dragging) return
        val target = if (released) {
            playerDragOpens(anchorOpen, progress, travel / density, height, velocityY / density, distanceY / density)
        } else anchorOpen
        val releaseVelocity = if (released) (-velocityY / travel).coerceIn(-3.4f, 3.4f) else 0f
        settle(target, playerSwipeSpring(), releaseVelocity) { onFinish(target) }
    }

    fun snapTo(progress: Float) {
        stop()
        position = progress
        velocity = 0f
    }

    fun settle(
        open: Boolean,
        spec: AnimationSpec<Float>,
        initialVelocity: Float = velocity,
        onFinish: () -> Unit = {},
    ): Job {
        stop()
        val target = if (open) 1f else 0f
        destination = open
        return scope.launch(start = CoroutineStart.LAZY) {
            if (ValueAnimator.areAnimatorsEnabled() && (position != target || initialVelocity != 0f)) {
                animate(position, target, initialVelocity, spec) { value, speed ->
                    position = value
                    velocity = speed
                }
            }
            position = target
            velocity = 0f
            destination = null
            animation = null
            onFinish()
        }.also { job ->
            animation = job
            job.start()
        }
    }

    private fun stop() {
        animation?.cancel()
        animation = null
        destination = null
        dragging = false
    }
}
