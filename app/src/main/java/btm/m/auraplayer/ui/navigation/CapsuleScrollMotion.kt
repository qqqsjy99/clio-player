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
import kotlin.math.exp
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
        with(density) { CapsuleScrollMotion(scope, 164.dp.toPx(), 10.dp.toPx(), 700.dp.toPx()) }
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
    previous == 0f && progress >= .56f -> 1f
    previous == 1f && progress <= .44f -> 0f
    else -> previous
}

/**
 * 双向可见液态玻璃弹性的 Clio 收展弹簧：
 * 收起与展开均保留清晰、短小、自然的越位回弹再归位，避免目标处硬停或机械快跳。
 */
internal fun liquidDockSettleSpring(collapsing: Boolean): SpringSpec<Float> =
    if (collapsing) {
        spring(dampingRatio = .58f, stiffness = 86f, visibilityThreshold = .0015f)
    } else {
        spring(dampingRatio = .56f, stiffness = 78f, visibilityThreshold = .0015f)
    }

/**
 * 连续衔接松手前的手指拖动速度与快甩方向动量，并温和限幅，
 * 避免慢滑松手时速度断崖归零，也避免快甩瞬间跳变到终态。
 */
internal fun liquidDockReleaseVelocity(
    next: Float,
    current: Float,
    dragVelocityPerSec: Float,
    flingDirection: Float,
    travelPx: Float,
    cancelled: Boolean,
): Float {
    if (cancelled || travelPx <= 0f) return 0f
    val flingRate = if (flingDirection != 0f) flingDirection / travelPx * 0.24f else 0f
    val dragRate = dragVelocityPerSec * 0.50f
    val blended = when {
        flingRate != 0f && dragRate != 0f && flingRate.sign == dragRate.sign ->
            if (abs(flingRate) >= abs(dragRate)) flingRate else dragRate
        flingRate != 0f -> flingRate
        else -> dragRate
    }
    val towardTarget = next - current
    val aligned = if (towardTarget != 0f && blended.sign != towardTarget.sign) blended * 0.35f else blended
    return aligned.coerceIn(-1.15f, 1.15f)
}

/** 拖动越过 [0, 1] 时的柔和液态阻尼缓冲，避免手指划满行程时在终点撞上硬墙。 */
internal fun liquidDockDragRubberBand(excess: Float): Float {
    if (excess == 0f) return 0f
    return excess.sign * 0.085f * (1f - exp(-abs(excess) / 0.38f))
}

/** 仅观察子容器已消耗的纵向滚动，不消耗任何位移或速度。手指拖动直驱无延迟，松手走速度连续的柔和回弹弹簧。 */
@Stable
internal class CapsuleScrollMotion(
    private val scope: CoroutineScope,
    private val travelPx: Float,
    private val minimumFlingTravelPx: Float,
    private val flingVelocityPx: Float,
    private val clockNanos: () -> Long = System::nanoTime,
) : NestedScrollConnection {
    var progress by mutableFloatStateOf(0f)
        private set

    /** 弹簧越过 [0, 1] 时的温和弹性尾段，仅驱动真实玻璃轮廓与内部位置的视觉越位回弹，不偏移外层触控锚点。 */
    var overshoot by mutableFloatStateOf(0f)
        private set

    /** 单一连续视觉进度（含双向越位回弹），供轮廓与内部位移动画统一采样。 */
    val visualProgress: Float
        get() = progress + overshoot

    var reduceMotion by mutableStateOf(false)
    private var target = 0f
    private var dragging = false
    private var touching = false
    private var heldForPlayer = false
    private var dragProgress = 0f
    private var rawDragProgress = 0f
    private var directionTravel = 0f
    private var dragVelocityPerSec = 0f
    private var lastScrollNanos = 0L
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

        val now = clockNanos()
        if (!dragging) {
            animation?.cancel()
            release?.cancel()
            val visible = (progress + overshoot).coerceIn(0f, 1f)
            progress = visible
            dragging = true
            dragProgress = visible
            rawDragProgress = visible
            directionTravel = 0f
            dragVelocityPerSec = 0f
            lastScrollNanos = now
            reachedTop = false
        }
        if (vertical) {
            val delta = -consumed.y
            directionTravel = if (delta.sign == directionTravel.sign) directionTravel + delta else delta
            val prevRaw = rawDragProgress
            rawDragProgress = (rawDragProgress + delta / travelPx).coerceIn(-0.9f, 1.9f)
            dragProgress = rawDragProgress.coerceIn(0f, 1f)
            val dtSec = (now - lastScrollNanos) / 1_000_000_000f
            if (dtSec in 0.002f..0.16f) {
                val instantRate = ((rawDragProgress - prevRaw) / dtSec).coerceIn(-6f, 6f)
                dragVelocityPerSec = if (dragVelocityPerSec == 0f || instantRate.sign != dragVelocityPerSec.sign) {
                    instantRate
                } else {
                    dragVelocityPerSec * 0.55f + instantRate * 0.45f
                }
            } else if (dtSec > 0.16f) {
                dragVelocityPerSec = 0f
            }
            lastScrollNanos = now
            if (delta > 0f) reachedTop = false
        }
        if (topRemainder) reachedTop = true
        if (!reduceMotion) {
            progress = dragProgress
            val excess = rawDragProgress - dragProgress
            overshoot = if (excess != 0f) {
                liquidDockDragRubberBand(excess)
            } else if (abs(overshoot) < 0.004f) {
                0f
            } else {
                overshoot * 0.45f
            }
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
        // 保留当前视觉位置以便中途反向无缝接续，避免按下瞬间硬归零跳帧。
        progress = (progress + overshoot).coerceIn(0f, 1f)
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
            dragVelocityPerSec = 0f
            overshoot = 0f
        } else {
            settle(target)
        }
    }

    fun expand() {
        dragging = false
        reachedTop = false
        dragVelocityPerSec = 0f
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
        val initialVelocity = liquidDockReleaseVelocity(
            next = next,
            current = dragProgress,
            dragVelocityPerSec = dragVelocityPerSec,
            flingDirection = direction,
            travelPx = travelPx,
            cancelled = cancelled,
        )
        dragVelocityPerSec = 0f
        settle(next, initialVelocity)
    }

    private fun settle(next: Float, velocity: Float = 0f) {
        animation?.cancel()
        target = next
        if (heldForPlayer) return
        if (reduceMotion || (progress == next && overshoot == 0f && abs(velocity) < 0.05f)) {
            progress = next
            overshoot = 0f
            return
        }
        val start = progress + overshoot
        val collapsing = when {
            next > start -> true
            next < start -> false
            else -> next >= .5f
        }
        val spec = liquidDockSettleSpring(collapsing = collapsing)
        animation = scope.launch {
            animate(start, next, velocity, spec) { value, _ ->
                val clamped = value.coerceIn(0f, 1f)
                progress = clamped
                overshoot = (value - clamped).coerceIn(-.14f, .14f)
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
