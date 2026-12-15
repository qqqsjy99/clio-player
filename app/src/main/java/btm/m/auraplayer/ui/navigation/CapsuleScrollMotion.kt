// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.SpringSpec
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
        with(density) { CapsuleScrollMotion(scope, 104.dp.toPx(), 10.dp.toPx(), 700.dp.toPx()) }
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

/**
 * 较缓、柔化起止并保留自然回弹的 Clio 液态玻璃底栏收展弹簧：
 * 收起与展开均在约 480–720 ms 内柔和落定，即使快甩也不会瞬间跳变。
 */
internal fun liquidDockSettleSpring(collapsing: Boolean): SpringSpec<Float> =
    if (collapsing) {
        spring(dampingRatio = .72f, stiffness = 92f, visibilityThreshold = .001f)
    } else {
        spring(dampingRatio = .68f, stiffness = 84f, visibilityThreshold = .001f)
    }

/** 限制快甩注入弹簧的初速度，避免快甩直接跳到终态，同时保留自然方向动量。 */
internal fun liquidDockReleaseVelocity(direction: Float, travelPx: Float, cancelled: Boolean): Float {
    if (direction == 0f || cancelled || travelPx <= 0f) return 0f
    return (direction / travelPx * 0.14f).coerceIn(-0.85f, 0.85f)
}

/** 仅观察子容器已消耗的纵向滚动，不消耗任何位移或速度。手指拖动直驱无延迟，松手走柔和回弹弹簧。 */
@Stable
internal class CapsuleScrollMotion(
    private val scope: CoroutineScope,
    private val travelPx: Float,
    private val minimumFlingTravelPx: Float,
    private val flingVelocityPx: Float,
) : NestedScrollConnection {
    var progress by mutableFloatStateOf(0f)
        private set

    /** 弹簧越过 [0, 1] 时的温和弹性尾段，仅供 graphicsLayer 表现自然回弹，不影响布局防碰撞。 */
    var overshoot by mutableFloatStateOf(0f)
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
            overshoot = 0f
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
        if (!reduceMotion) {
            progress = dragProgress
            overshoot = 0f
        }
        if (!touching) settleAfterRelease()
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        val vertical = if (abs(available.y) > abs(available.x)) -available.y else 0f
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
        overshoot = 0f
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
        release?.cancel()
        release = scope.launch {
            delay(40)
            release = null
            if (dragging) finish(0f, cancelled = false) else if (animation?.isActive != true) settle(target)
        }
    }

    /** 完整播放器开合期间锁定迷你播放器停靠点，避免几何跳位。 */
    fun holdForPlayer(held: Boolean) {
        if (heldForPlayer == held) return
        heldForPlayer = held
        if (held) {
            animation?.cancel()
            release?.cancel()
            dragging = false
            overshoot = 0f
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
        val initialVelocity = liquidDockReleaseVelocity(direction, travelPx, cancelled)
        settle(next, initialVelocity)
    }

    private fun settle(next: Float, velocity: Float = 0f) {
        animation?.cancel()
        target = next
        if (heldForPlayer) return
        if (reduceMotion || (progress == next && overshoot == 0f)) {
            progress = next
            overshoot = 0f
            return
        }
        val start = progress + overshoot
        val spec = liquidDockSettleSpring(collapsing = next > start)
        animation = scope.launch {
            animate(start, next, velocity, spec) { value, _ ->
                val clamped = value.coerceIn(0f, 1f)
                progress = clamped
                overshoot = (value - clamped).coerceIn(-.08f, .08f)
            }
            progress = next
            overshoot = 0f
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
