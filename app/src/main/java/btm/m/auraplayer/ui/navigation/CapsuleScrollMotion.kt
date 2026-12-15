// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

@Composable
internal fun rememberCapsuleScrollMotion(): CapsuleScrollMotion {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val resolver = LocalContext.current.contentResolver
    var reduced by remember(resolver) { mutableStateOf(!ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = !ValueAnimator.areAnimatorsEnabled()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    val motion = remember(scope, density) {
        with(density) { CapsuleScrollMotion(scope, 88.dp.toPx(), 10.dp.toPx(), 700.dp.toPx()) }
    }
    SideEffect { motion.reduceMotion = reduced }
    return motion
}

internal fun capsuleSettleTarget(
    previous: Float,
    progress: Float,
    flingDirection: Float,
    atTop: Boolean,
    cancelled: Boolean,
): Float = when {
    cancelled -> previous
    atTop -> 0f
    flingDirection > 0f -> 1f
    flingDirection < 0f -> 0f
    previous == 0f && progress >= .60f -> 1f
    previous == 1f && progress <= .40f -> 0f
    else -> previous
}

/** Reads scroll after the content and its toolbar have handled it. Every callback consumes zero. */
@Stable
internal class CapsuleScrollMotion(
    private val scope: CoroutineScope,
    private val travelPx: Float,
    private val minimumFlingTravelPx: Float,
    private val flingVelocityPx: Float,
) : NestedScrollConnection {
    var progress by mutableFloatStateOf(0f)
        private set
    var reduceMotion by mutableStateOf(false)
    private var target = 0f
    private var dragging = false
    private var touching = false
    private var heldForPlayer = false
    private var dragProgress = 0f
    private var directionTravel = 0f
    private var reachedTop = false
    private var animation: Job? = null
    private var release: Job? = null

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (heldForPlayer) return Offset.Zero
        val horizontal = abs(consumed.x) + abs(available.x)
        val topRemainder = available.y > 1f && available.y > horizontal
        if (source != NestedScrollSource.UserInput) {
            if (topRemainder && !touching && !dragging && target != 0f) settle(0f)
            return Offset.Zero
        }
        val vertical = abs(consumed.y) > horizontal
        if (!vertical && !topRemainder) return Offset.Zero

        if (!dragging) {
            animation?.cancel()
            release?.cancel()
            dragging = true
            dragProgress = progress
            directionTravel = 0f
            reachedTop = false
        }
        if (vertical) {
            val delta = -consumed.y
            directionTravel = if (delta.sign == directionTravel.sign) directionTravel + delta else delta
            dragProgress = (dragProgress + delta / travelPx).coerceIn(0f, 1f)
            if (delta > 0f) reachedTop = false
        }
        if (topRemainder) reachedTop = true
        if (!reduceMotion) progress = dragProgress
        if (!touching) settleAfterRelease()
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        val vertical = if (abs(available.y) > abs(available.x)) -available.y else 0f
        // Compose also emits a zero-velocity fling while cancelling a scrollable. Let the
        // final pointer pass distinguish cancellation from release before settling at rest.
        if (!touching || vertical != 0f) finish(vertical, cancelled = false)
        return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (!heldForPlayer && !touching && !dragging && target != 0f &&
            available.y > 1f && available.y > abs(available.x) + abs(consumed.x)
        ) settle(0f)
        return Velocity.Zero
    }

    fun beginTouch() {
        touching = true
        animation?.cancel()
        release?.cancel()
    }

    fun finishTouch(cancelled: Boolean) {
        touching = false
        if (heldForPlayer) return
        if (cancelled) {
            if (dragging) finish(0f, cancelled = true) else settle(target)
        } else {
            settleAfterRelease()
        }
    }

    private fun settleAfterRelease() {
        // Give scrollables time to deliver their measured release velocity. This also handles
        // wheel and accessibility input and containers that never dispatch a fling.
        release?.cancel()
        release = scope.launch {
            delay(40)
            release = null
            if (dragging) finish(0f, cancelled = false) else if (animation?.isActive != true) settle(target)
        }
    }

    /** Keep the mini player anchored at the same point throughout its full-screen morph. */
    fun holdForPlayer(held: Boolean) {
        if (heldForPlayer == held) return
        heldForPlayer = held
        if (held) {
            animation?.cancel()
            release?.cancel()
            dragging = false
        } else {
            settle(target)
        }
    }

    fun expand() {
        dragging = false
        reachedTop = false
        release?.cancel()
        settle(0f)
    }

    fun reset() {
        expand()
    }

    private fun finish(velocity: Float, cancelled: Boolean) {
        if (!dragging) return
        dragging = false
        release?.cancel()
        val direction = if (abs(directionTravel) >= minimumFlingTravelPx &&
            abs(velocity) >= flingVelocityPx && directionTravel.sign == velocity.sign
        ) velocity else 0f
        val next = capsuleSettleTarget(target, dragProgress, direction, reachedTop, cancelled)
        settle(next, if (direction != 0f && !cancelled) direction / travelPx else 0f)
    }

    private fun settle(next: Float, velocity: Float = 0f) {
        animation?.cancel()
        target = next
        if (heldForPlayer) return
        if (reduceMotion || progress == next) {
            progress = next
            return
        }
        animation = scope.launch {
            animate(progress, next, velocity.coerceIn(-7f, 7f), spring(dampingRatio = .83f, stiffness = 410f, visibilityThreshold = .002f)) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
            progress = next
        }
    }
}

internal fun Modifier.observeCapsuleScroll(motion: CapsuleScrollMotion): Modifier =
    nestedScroll(motion).pointerInput(motion) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            motion.beginTouch()
            var released = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val pressed = event.changes.any { it.pressed }
                    released = !pressed && event.type == PointerEventType.Release
                } while (pressed)
            } finally {
                motion.finishTouch(cancelled = !released)
            }
        }
    }
