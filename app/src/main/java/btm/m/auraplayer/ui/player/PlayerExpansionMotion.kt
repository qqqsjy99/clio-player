// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import android.animation.ValueAnimator
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.animate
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
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.sqrt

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

private const val SwipeDamping = .61f
private const val SwipeStiffness = 255f
private const val SwipeVisibilityThreshold = .0005f
private const val NanosPerMillisecond = 1_000_000L

internal fun playerSwipeSpring(): FloatAnimationSpec =
    FloatSpringSpec(SwipeDamping, SwipeStiffness, SwipeVisibilityThreshold)

/**
 * The first approach to the mini anchor stays on [playerSwipeSpring]. Once it crosses zero, the
 * remaining overshoot and rebound are handed to a shorter recoil spring. This applies to every
 * released return to the mini player (partial pull-up cancel, reverse drag, and full collapse).
 */
internal fun playerCollapseSpring(start: Float, releaseVelocity: Float): FloatAnimationSpec {
    val approach = playerSwipeSpring()
    val recoil = FloatSpringSpec(.68f, 560f, SwipeVisibilityThreshold)
    if (start == 0f && releaseVelocity <= 0f) return recoil

    // First crossing of zero for the approach spring. Compose springs sample in whole milliseconds.
    val naturalFrequency = sqrt(SwipeStiffness.toDouble())
    val decay = SwipeDamping * naturalFrequency
    val oscillation = sqrt(SwipeStiffness - decay * decay)
    val phase = atan2(releaseVelocity + decay * start, oscillation * start)
    val turns = ceil((-phase - PI / 2) / PI)
    val joinNanos = ceil((phase + PI / 2 + turns * PI) * 1000 / oscillation).toLong().coerceAtLeast(0L) *
        NanosPerMillisecond
    val joinValue = approach.getValueFromNanos(joinNanos, start, 0f, releaseVelocity)
    val joinVelocity = approach.getVelocityFromNanos(joinNanos, start, 0f, releaseVelocity)

    return object : FloatAnimationSpec {
        override fun getValueFromNanos(playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float): Float =
            if (playTimeNanos < joinNanos) approach.getValueFromNanos(playTimeNanos, initialValue, targetValue, initialVelocity)
            else recoil.getValueFromNanos(playTimeNanos - joinNanos, joinValue, targetValue, joinVelocity)

        override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float): Float =
            if (playTimeNanos < joinNanos) approach.getVelocityFromNanos(playTimeNanos, initialValue, targetValue, initialVelocity)
            else recoil.getVelocityFromNanos(playTimeNanos - joinNanos, joinValue, targetValue, joinVelocity)

        override fun getDurationNanos(initialValue: Float, targetValue: Float, initialVelocity: Float): Long =
            joinNanos + recoil.getDurationNanos(joinValue, targetValue, joinVelocity)
    }
}

internal enum class PlayerBackAction {
    /** 播放器未处于需要拦截返回的状态，放行给底层页面或系统。 */
    PASS_THROUGH,
    /** 仅收起歌词/队列二级视图，保持播放页展开。 */
    CLOSE_COMPACT,
    /** 播放页正在收起途中，消费本次返回以防穿透退出且不打断当前收起动画。 */
    CONSUME_COLLAPSING,
    /** 打断当前展开/拖拽状态并平滑收起播放页。 */
    COLLAPSE_PLAYER,
}

internal fun shouldPlayerInterceptBack(
    open: Boolean,
    dragging: Boolean,
    destination: Boolean?,
    lyricMenuOpen: Boolean,
    actionsBusy: Boolean,
    shareOpening: Boolean,
): Boolean = (open || dragging || destination == true) && !lyricMenuOpen && !actionsBusy && !shareOpening

internal fun resolvePlayerBackAction(
    open: Boolean,
    dragging: Boolean,
    destination: Boolean?,
    compactOpen: Boolean,
    lyricMenuOpen: Boolean,
    actionsBusy: Boolean,
    shareOpening: Boolean,
): PlayerBackAction {
    if (!shouldPlayerInterceptBack(open, dragging, destination, lyricMenuOpen, actionsBusy, shareOpening)) {
        return PlayerBackAction.PASS_THROUGH
    }
    if (compactOpen && open && !dragging && destination == null) {
        return PlayerBackAction.CLOSE_COMPACT
    }
    if (!dragging && destination == false) {
        return PlayerBackAction.CONSUME_COLLAPSING
    }
    return PlayerBackAction.COLLAPSE_PLAYER
}

internal fun shouldSettleForOpenChange(
    open: Boolean,
    position: Float,
    destination: Boolean?,
): Boolean = destination != open && position != (if (open) 1f else 0f)

@Stable
internal class PlayerExpansionMotion(
    private val scope: CoroutineScope,
    open: Boolean,
    private val animatorsEnabled: () -> Boolean = { ValueAnimator.areAnimatorsEnabled() },
) {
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

    fun endDrag(
        velocityY: Float,
        distanceY: Float,
        density: Float,
        height: Float,
        released: Boolean,
        onTarget: (Boolean) -> Unit = {},
        onFinish: (Boolean) -> Unit,
    ) {
        if (!dragging) return
        val target = if (released) {
            playerDragOpens(anchorOpen, progress, travel / density, height, velocityY / density, distanceY / density)
        } else anchorOpen
        val releaseVelocity = if (released) (-velocityY / travel).coerceIn(-3.4f, 3.4f) else 0f
        val spec = if (released && !target) playerCollapseSpring(position, releaseVelocity)
        else playerSwipeSpring()
        settle(target, spec, releaseVelocity) { onFinish(target) }
        onTarget(target)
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
            if (animatorsEnabled() && (position != target || initialVelocity != 0f)) {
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
