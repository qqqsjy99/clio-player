// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

internal enum class PlayerDragAxis { TRACK, EXPANSION }

internal fun miniTrackDragFraction(distancePx: Float, travelPx: Float): Float =
    .46f * distancePx / (travelPx.coerceAtLeast(1f) + abs(distancePx))

internal fun miniTrackExitFraction(distancePx: Float, thresholdPx: Float, released: Boolean): Float =
    if (released && abs(distancePx) > thresholdPx) {
        if (distancePx < 0f) -1f else 1f
    } else 0f

internal fun miniTrackIncomingAlpha(fraction: Float): Float =
    1f - ((1f - abs(fraction)) / (1f - .46f)).coerceIn(0f, 1f)

/** The container owns both directions for the lifetime of a touch. Children can consume slop first. */
@Composable
internal fun Modifier.playerDragGesture(
    canExpand: Boolean,
    canCollapse: Boolean,
    headerBottom: Float?,
    allowTrackSwipe: Boolean,
    onStart: (PlayerDragAxis) -> Unit,
    onDelta: (PlayerDragAxis, Offset) -> Unit,
    onEnd: (PlayerDragAxis, Boolean, Float, Float) -> Unit,
): Modifier {
    val expands by rememberUpdatedState(canExpand)
    val collapses by rememberUpdatedState(canCollapse)
    val header by rememberUpdatedState(headerBottom)
    val canSwipeTracks by rememberUpdatedState(allowTrackSwipe)
    val startCallback by rememberUpdatedState(onStart)
    val deltaCallback by rememberUpdatedState(onDelta)
    val endCallback by rememberUpdatedState(onEnd)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val mayExpand = expands
            val mayCollapse = collapses
            val maySwipeTracks = canSwipeTracks
            val inHeader = header?.let { down.position.y <= it } ?: true
            if (!maySwipeTracks && !(inHeader && (mayExpand || mayCollapse))) return@awaitEachGesture
            var axis: PlayerDragAxis? = null
            var initialDelta = Offset.Zero
            val start = awaitTouchSlopOrCancellation(down.id) { change, delta ->
                axis = when {
                    abs(delta.x) > abs(delta.y) && maySwipeTracks -> PlayerDragAxis.TRACK
                    abs(delta.y) >= abs(delta.x) && inHeader &&
                        (if (delta.y < 0f) mayExpand else mayCollapse) -> PlayerDragAxis.EXPANSION
                    else -> null
                }
                if (axis != null) {
                    initialDelta = delta
                    change.consume()
                }
            } ?: return@awaitEachGesture
            val gestureAxis = axis ?: return@awaitEachGesture
            val tracker = VelocityTracker()
            // The container can move between down and slop while a spring is running.
            // Track delivered deltas so that movement of the container isn't counted as a swipe.
            var distanceY = initialDelta.y
            var lastMove = start.uptimeMillis
            tracker.addPosition(down.uptimeMillis, Offset.Zero)
            tracker.addPosition(lastMove, Offset(0f, distanceY))
            var completed = false
            try {
                startCallback(gestureAxis)
                deltaCallback(gestureAxis, initialDelta)
                val released = drag(start.id) { change ->
                    val delta = change.position - change.previousPosition
                    if (gestureAxis == PlayerDragAxis.EXPANSION) {
                        distanceY += delta.y
                        lastMove = change.uptimeMillis
                        tracker.addPosition(lastMove, Offset(0f, distanceY))
                    }
                    deltaCallback(gestureAxis, delta)
                    change.consume()
                }
                val upTime = currentEvent.changes.firstOrNull { !it.pressed }?.uptimeMillis ?: lastMove
                val velocity = if (released && gestureAxis == PlayerDragAxis.EXPANSION && upTime - lastMove < 45) {
                    tracker.calculateVelocity().y
                } else 0f
                completed = true
                endCallback(gestureAxis, released, velocity, distanceY)
            } finally {
                // Includes pointer coroutine cancellation when the view leaves composition.
                if (!completed) endCallback(gestureAxis, false, 0f, distanceY)
            }
        }
    }
}
