package btm.m.auraplayer.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Stable
internal class HeaderTabMotion(
    private val scope: CoroutineScope,
    initial: Int,
    private val count: Int,
    private val pager: PagerState?,
) {
    private val animation = Animatable(initial.toFloat(), .001f)
    private var direct by mutableFloatStateOf(Float.NaN)
    private var followingPager by mutableStateOf(false)
    private var selectionJob: Job? = null
    private var destination = initial
    private var tracking = false

    val position: Float
        get() = when {
            !direct.isNaN() -> direct
            followingPager && pager != null -> pager.currentPage + pager.currentPageOffsetFraction
            else -> animation.value
        }.coerceIn(0f, count - 1f)

    val previewIndex: Int get() = position.roundToInt()

    fun weight(index: Int): Float = (1f - abs(position - index)).coerceAtLeast(0f)

    fun drag(position: Float) {
        if (!tracking) {
            selectionJob?.cancel()
            tracking = true
        }
        followingPager = false
        direct = position.coerceIn(0f, count - 1f)
    }

    fun willSelect(index: Int, selected: Int): Boolean = index != selected || destination != index

    fun followPager() {
        if (tracking || followingPager) return
        selectionJob?.cancel()
        direct = Float.NaN
        followingPager = true
    }

    fun settle(index: Int) {
        val target = index.coerceIn(0, count - 1)
        if (!tracking && destination == target && selectionJob?.isActive == true) return
        tracking = false
        if (followingPager) {
            direct = position
            followingPager = false
        }
        if (direct.isNaN() && animation.value == target.toFloat() && selectionJob?.isActive != true) return
        selectionJob?.cancel()
        destination = target
        selectionJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!direct.isNaN()) animation.snapTo(direct)
            direct = Float.NaN
            animation.animateTo(target.toFloat(), TabIndicatorSpring)
        }
    }

    fun synchronize(index: Int) {
        if (!tracking) settle(index)
    }
}

@Composable
internal fun rememberHeaderTabMotion(selected: Int, count: Int, pager: PagerState?): HeaderTabMotion {
    val scope = rememberCoroutineScope()
    val motion = remember(count, pager) { HeaderTabMotion(scope, selected.coerceIn(0, count - 1), count, pager) }
    if (pager == null) {
        LaunchedEffect(motion, selected) { motion.synchronize(selected) }
    } else {
        val isDragged by pager.interactionSource.collectIsDraggedAsState()
        LaunchedEffect(motion, isDragged) { if (isDragged) motion.followPager() }
        LaunchedEffect(motion, pager) {
            snapshotFlow { if (pager.isScrollInProgress) null else pager.settledPage }
                .filterNotNull().collect(motion::synchronize)
        }
    }
    return motion
}

@Composable
internal fun headerTabDragModifier(
    motion: HeaderTabMotion,
    selected: Int,
    count: Int,
    scrollable: Boolean,
    onSelected: (Int) -> Unit,
): Modifier {
    if (scrollable || count < 2) return Modifier
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelected by rememberUpdatedState(onSelected)
    return Modifier.pointerInput(motion, count, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || size.width <= 0) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            var dragging = false
            var released = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    val delta = change.position - down.position
                    if (!dragging && change.pressed) {
                        if (abs(delta.y) > slop && abs(delta.y) > abs(delta.x)) break
                        dragging = abs(delta.x) >= slop
                    }
                    if (dragging) {
                        val x = if (rtl) size.width - change.position.x else change.position.x
                        motion.drag(x * count / size.width - .5f)
                        change.consume()
                    }
                    if (!change.pressed) {
                        if (dragging) {
                            val target = motion.position.roundToInt()
                            val commit = motion.willSelect(target, latestSelected)
                            motion.settle(target)
                            if (commit) latestOnSelected(target)
                        }
                        released = true
                        break
                    }
                }
            } finally {
                if (dragging && !released) motion.settle(latestSelected)
            }
        }
    }
}
