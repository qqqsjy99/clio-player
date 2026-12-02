package btm.m.auraplayer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs

internal val LocalRootTabMotion = staticCompositionLocalOf<RootTabMotion?> { null }

private fun tabStiffness(response: Float): Float {
    val angularFrequency = 2f * PI.toFloat() / response
    return angularFrequency * angularFrequency
}

internal val TabPageSpring = spring(dampingRatio = 1f, stiffness = tabStiffness(.42f), visibilityThreshold = .002f)
internal val TabPagerSpring = spring(dampingRatio = 1f, stiffness = tabStiffness(.42f), visibilityThreshold = 1f)
internal val TabIndicatorSpring = spring(dampingRatio = .85f, stiffness = tabStiffness(.40f), visibilityThreshold = .001f)

internal data class RootTabFrame(val position: Float, val weights: List<Float>) {
    fun towards(target: Int, progress: Float): RootTabFrame {
        val mix = progress.coerceIn(0f, 1f)
        return RootTabFrame(
            position = position + (target - position) * mix,
            weights = weights.mapIndexed { index, weight ->
                weight * (1f - mix) + if (index == target) mix else 0f
            },
        )
    }

    fun layerAlpha(slot: Int): Float {
        val fraction = ((weights[slot] - .35f) / .65f).coerceIn(0f, 1f)
        return fraction * fraction * (3f - 2f * fraction)
    }

    companion object {
        fun at(position: Float, count: Int): RootTabFrame {
            val bounded = position.coerceIn(0f, (count - 1).toFloat())
            return RootTabFrame(bounded, List(count) { (1f - abs(bounded - it)).coerceAtLeast(0f) })
        }
    }
}

@Stable
internal class RootTabMotion(
    private val scope: CoroutineScope,
    initial: Int,
    val count: Int,
) {
    var frame by mutableStateOf(RootTabFrame.at(initial.toFloat(), count))
        private set
    private val indicatorAnimation = Animatable(initial.toFloat(), .001f)
    val indicator: Float get() = indicatorAnimation.value.coerceIn(0f, count - 1f)
    var mountedSlots by mutableIntStateOf(1 shl initial)
        private set
    var warmingSlot by mutableIntStateOf(-1)
        private set
    var inMotion by mutableStateOf(false)
        private set

    private var settlingTo = initial
    private var runner: Job? = null
    private var pageVelocity = 0f
    private var indicatorRunner: Job? = null
    private var indicatorTarget = initial

    fun preview(slot: Int) {
        moveIndicator(slot.coerceIn(0, count - 1))
    }

    fun pauseIndicator() {
        indicatorRunner?.cancel()
    }

    private fun moveIndicator(target: Int, start: Float? = null, releaseVelocity: Float? = null) {
        if (start == null && indicatorTarget == target && indicatorRunner?.isActive == true) return
        val velocity = releaseVelocity ?: indicatorAnimation.velocity
        indicatorRunner?.cancel()
        indicatorTarget = target
        indicatorRunner = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (start != null) indicatorAnimation.snapTo(start)
            if (indicatorAnimation.value != target.toFloat()) {
                indicatorAnimation.animateTo(target.toFloat(), TabIndicatorSpring, velocity.coerceIn(-10f, 10f))
            }
        }
    }

    fun settle(slot: Int, releaseVelocity: Float? = null, draggedIndicator: Float? = null) {
        val target = slot.coerceIn(0, count - 1)
        moveIndicator(target, draggedIndicator, releaseVelocity)
        if (draggedIndicator == null && settlingTo == target && runner?.isActive == true) return
        val carryVelocity = releaseVelocity ?: if (runner?.isActive == true) pageVelocity else 0f
        runner?.cancel()
        val start = frame
        val end = RootTabFrame.at(target.toFloat(), count)
        settlingTo = target
        pageVelocity = 0f
        warmingSlot = -1
        if (start == end) {
            mountedSlots = 1 shl target
            inMotion = false
            return
        }
        val targetMask = 1 shl target
        val needsWarmup = mountedSlots and targetMask == 0
        mountedSlots = mountedSlots or targetMask
        inMotion = true
        runner = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (needsWarmup) {
                warmingSlot = target
                repeat(2) { withFrameNanos { } }
                warmingSlot = -1
            }
            val distance = target - start.position
            val phaseVelocity = if (abs(distance) > .02f) {
                (carryVelocity / distance).coerceIn(-4f, 7f)
            } else 0f
            Animatable(0f, .002f).animateTo(
                targetValue = 1f,
                animationSpec = TabPageSpring,
                initialVelocity = phaseVelocity,
            ) {
                frame = start.towards(target, value)
                pageVelocity = velocity * distance
            }
            frame = end
            mountedSlots = targetMask
            pageVelocity = 0f
            inMotion = false
        }
    }
}

@Composable
internal fun RootTabPages(
    motion: RootTabMotion,
    activeSlot: Int,
    direction: Int,
    background: Color,
    content: @Composable (Int) -> Unit,
) {
    Box(Modifier.fillMaxSize().clipToBounds()) {
        val mounted = motion.mountedSlots
        repeat(motion.count) { slot ->
            if (mounted and (1 shl slot) != 0) key(slot) {
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            val frame = motion.frame
                            val weight = frame.weights[slot]
                            val distance = (slot - frame.position).coerceIn(-1f, 1f)
                            alpha = if (motion.warmingSlot == slot && weight == 0f) .004f else frame.layerAlpha(slot)
                            translationX = distance * direction * size.width * .026f
                            scaleX = .96f + .04f * weight
                            scaleY = scaleX
                        }
                        .drawBehind { if (motion.inMotion) drawRect(background) }
                        .then(if (slot == activeSlot) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
                ) { content(slot) }
            }
        }
        if (motion.inMotion) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            })
        }
    }
}
