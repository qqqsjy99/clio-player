package btm.m.auraplayer.ui.player

import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.math.sqrt
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.suspendCoroutine

class PlayerExpansionMotionTest {
    private class ManualDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runPending() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }

    private class TestFrameClock : MonotonicFrameClock {
        private val awaiting = ArrayDeque<Pair<(Long) -> Any?, Continuation<Any?>>>()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
            suspendCoroutine { continuation ->
                awaiting.addLast((onFrame as (Long) -> Any?) to (continuation as Continuation<Any?>))
            }

        fun deliver(frameTimeNanos: Long) {
            val batch = awaiting.toList()
            awaiting.clear()
            for ((onFrame, continuation) in batch) {
                continuation.resumeWith(Result.success(onFrame(frameTimeNanos)))
            }
        }
    }

    private fun frameAt(dispatcher: ManualDispatcher, clock: TestFrameClock, timeNanos: Long) {
        clock.deliver(timeNanos)
        dispatcher.runPending()
    }
    private fun opens(anchorOpen: Boolean, distance: Float, velocity: Float, height: Float = 800f): Boolean {
        val travel = height - 100f
        val progress = distance / travel
        return playerDragOpens(
            anchorOpen, if (anchorOpen) 1f - progress else progress, travel, height,
            if (anchorOpen) velocity else -velocity, if (anchorOpen) distance else -distance,
        )
    }

    @Test fun shortDragsCancelInBothDirections() {
        for (open in listOf(false, true)) {
            assertEquals(open, opens(open, 12f, 1800f))
            assertEquals(open, opens(open, 70f, 0f))
        }
    }

    @Test fun velocitySelectsTheOtherAnchorAndCanUndoAReversedRelease() {
        for (open in listOf(false, true)) {
            assertEquals(!open, opens(open, 35f, 1400f))
            assertEquals(open, opens(open, 35f, -1400f))
            assertEquals(open, opens(open, 120f, -1400f))
        }
    }

    @Test fun aSlowCommitDistanceAdaptsToShortWindows() {
        assertTrue(opens(false, 115f, 0f, 900f))
        assertFalse(opens(true, 100f, 0f, 600f))
        assertTrue(opens(true, 90f, 0f, 600f))
    }

    @Test fun aRegrabUsesItsOwnDirectionAndDistanceBeforeFlippingTheDestination() {
        assertTrue(playerDragOpens(true, .4f, 700f, 800f, 0f, 9f))
        assertFalse(playerDragOpens(true, .4f, 700f, 800f, 0f, 100f))
        assertFalse(playerDragOpens(false, .6f, 700f, 800f, 0f, -9f))
        assertTrue(playerDragOpens(false, .6f, 700f, 800f, 0f, -100f))
    }

    @Test fun dragFollowsBothDirectionsWithoutADeadZoneAtTheAnchors() {
        val full = playerDragProgress(.7f, -450f, 700f)
        assertEquals(1f, full, 0f)
        assertEquals(.9f, playerDragProgress(full, 70f, 700f), .0001f)
        val mini = playerDragProgress(.3f, 450f, 700f)
        assertEquals(0f, mini, 0f)
        assertEquals(.1f, playerDragProgress(mini, -70f, 700f), .0001f)
    }

    @Test fun grabbingDuringOvershootKeepsTheCurrentPosition() {
        assertEquals(1.04f, playerDragProgress(1.04f, 0f, 700f), 0f)
        assertEquals(.94f, playerDragProgress(1.04f, 70f, 700f), .0001f)
        assertEquals(.06f, playerDragProgress(-.04f, -70f, 700f), .0001f)
        assertEquals(0f, playerOvershoot(0f), 0f)
        assertTrue(playerOvershoot(.06f) in .1f..1f)
    }

    @Test fun collapseTailPreservesApproachAndReachesAnEarlierSmallerReboundOnEveryMiniReturn() {
        val cases = listOf(
            .43f to -.65f, // full-screen swipe-down collapse
            .094f to -.489f, // reverse drag that is still above the mini anchor
            .11f to .18f, // short pull-up that cancels back to mini
        )
        for ((start, releaseVelocity) in cases) {
            val original = playerSwipeSpring()
            val adjusted = playerCollapseSpring(start, releaseVelocity)
            val times = 0L..450L
            val baseline = times.map { original.getValueFromNanos(it * 1_000_000L, start, 0f, releaseVelocity) }
            val candidate = times.map { adjusted.getValueFromNanos(it * 1_000_000L, start, 0f, releaseVelocity) }
            val arrival = baseline.indexOfFirst { it <= 0f }
            assertTrue("expected an arrival for $start/$releaseVelocity", arrival > 0)
            assertEquals(arrival, candidate.indexOfFirst { it <= 0f })
            assertEquals(baseline.take(arrival + 1), candidate.take(arrival + 1))
            val arrivalNanos = arrival * 1_000_000L
            assertEquals(original.getVelocityFromNanos(arrivalNanos, start, 0f, releaseVelocity),
                adjusted.getVelocityFromNanos(arrivalNanos, start, 0f, releaseVelocity), .0001f)
            val oldPeak = baseline.indices.minBy { baseline[it] }
            val newPeak = candidate.indices.minBy { candidate[it] }
            assertTrue(oldPeak - newPeak >= 15)
            assertTrue(candidate[newPeak] / baseline[oldPeak] in 0.45f..0.8f)
            // The positive rebound after arrival is also shorter.
            val oldSecond = baseline.indices.filter { it > oldPeak }.maxBy { baseline[it] }
            val newSecond = candidate.indices.filter { it > newPeak }.maxBy { candidate[it] }
            assertTrue(candidate[newSecond] < baseline[oldSecond])
            assertTrue(adjusted.getDurationNanos(start, 0f, releaseVelocity) < original.getDurationNanos(start, 0f, releaseVelocity))
        }
    }

    @Test fun reverseDragReleasedAtOrBelowMiniUsesTheTighterRecoil() {
        for ((start, releaseVelocity) in listOf(0f to -.5f, -.04f to -.3f)) {
            val original = playerSwipeSpring()
            val adjusted = playerCollapseSpring(start, releaseVelocity)
            val times = 0L..450L
            val baseline = times.map { original.getValueFromNanos(it * 1_000_000L, start, 0f, releaseVelocity) }
            val candidate = times.map { adjusted.getValueFromNanos(it * 1_000_000L, start, 0f, releaseVelocity) }
            val oldPeak = baseline.indices.minBy { baseline[it] }
            val newPeak = candidate.indices.minBy { candidate[it] }
            if (start == 0f) assertTrue(candidate[newPeak] / baseline[oldPeak] in 0.45f..0.8f)
            else assertTrue(candidate[newPeak] >= baseline[oldPeak])
            val oldSecond = baseline.indices.filter { it > oldPeak }.maxBy { baseline[it] }
            val newSecond = candidate.indices.filter { it > newPeak }.maxBy { candidate[it] }
            assertTrue(candidate[newSecond] < baseline[oldSecond])
            assertTrue(adjusted.getDurationNanos(start, 0f, releaseVelocity) < original.getDurationNanos(start, 0f, releaseVelocity))
        }
    }

    @Test fun backInterceptionCoversEveryOpenAndOpeningWindowWithoutBlockingRestingMiniPlayer() {
        // 静止迷你播放器及短上滑取消回弹期必须放行，不能拦截正常返回/退出。
        assertFalse(shouldPlayerInterceptBack(open = false, dragging = false, destination = null, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))
        assertFalse(shouldPlayerInterceptBack(open = false, dragging = false, destination = false, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))

        // 点击展开瞬间、展开动画中、上滑拖拽中、上滑松手向展开态归位途中、完全展开、以及 open 仍为 true 的收起途中都必须拦截。
        assertTrue(shouldPlayerInterceptBack(open = true, dragging = false, destination = null, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))
        assertTrue(shouldPlayerInterceptBack(open = true, dragging = false, destination = true, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))
        assertTrue(shouldPlayerInterceptBack(open = false, dragging = true, destination = null, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))
        assertTrue(shouldPlayerInterceptBack(open = false, dragging = false, destination = true, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))
        assertTrue(shouldPlayerInterceptBack(open = true, dragging = false, destination = false, lyricMenuOpen = false, actionsBusy = false, shareOpening = false))

        // 浮层菜单/更多面板/分享过渡期间放行给对应浮层处理器。
        assertFalse(shouldPlayerInterceptBack(open = true, dragging = false, destination = null, lyricMenuOpen = true, actionsBusy = false, shareOpening = false))
        assertFalse(shouldPlayerInterceptBack(open = true, dragging = false, destination = null, lyricMenuOpen = false, actionsBusy = true, shareOpening = false))
        assertFalse(shouldPlayerInterceptBack(open = true, dragging = false, destination = null, lyricMenuOpen = false, actionsBusy = false, shareOpening = true))
    }

    @Test fun resolveBackActionMatchesOpeningCompactAndCollapsingStates() {
        assertEquals(
            PlayerBackAction.PASS_THROUGH,
            resolvePlayerBackAction(open = false, dragging = false, destination = null, compactOpen = false, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
        // 展开动画途中或拖拽途中按返回直接收起播放页，不滞留在展开态。
        assertEquals(
            PlayerBackAction.COLLAPSE_PLAYER,
            resolvePlayerBackAction(open = true, dragging = false, destination = true, compactOpen = false, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
        assertEquals(
            PlayerBackAction.COLLAPSE_PLAYER,
            resolvePlayerBackAction(open = true, dragging = false, destination = true, compactOpen = true, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
        assertEquals(
            PlayerBackAction.COLLAPSE_PLAYER,
            resolvePlayerBackAction(open = false, dragging = true, destination = null, compactOpen = true, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
        assertEquals(
            PlayerBackAction.COLLAPSE_PLAYER,
            resolvePlayerBackAction(open = false, dragging = false, destination = true, compactOpen = false, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
        // 完全展开在歌词/队列页时，优先关闭二级视图。
        assertEquals(
            PlayerBackAction.CLOSE_COMPACT,
            resolvePlayerBackAction(open = true, dragging = false, destination = null, compactOpen = true, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
        // 正在收起动画途中且 open 尚未归零时，消费返回防穿透退出且不反弹。
        assertEquals(
            PlayerBackAction.CONSUME_COLLAPSING,
            resolvePlayerBackAction(open = true, dragging = false, destination = false, compactOpen = false, lyricMenuOpen = false, actionsBusy = false, shareOpening = false),
        )
    }

    @Test fun openChangeSettleDoesNotClobberActiveSwipeExpandSpring() {
        // 点击迷你播放器展开：尚无目标动画，需要启动展开动画。
        assertTrue(shouldSettleForOpenChange(open = true, position = 0f, destination = null))
        // 上滑松手已以 playerSwipeSpring 启动 destination=true，随后同步 open=true 时绝不能覆盖原弹簧。
        assertFalse(shouldSettleForOpenChange(open = true, position = 0.45f, destination = true))
        // 展开途中按返回触发 open=false：destination 与 open 相反，必须打断展开并收起。
        assertTrue(shouldSettleForOpenChange(open = false, position = 0.45f, destination = true))
        // 已归位到目标端点时无需重启动画。
        assertFalse(shouldSettleForOpenChange(open = true, position = 1f, destination = null))
        assertFalse(shouldSettleForOpenChange(open = false, position = 0f, destination = null))
    }

    @Test fun swipeUpCommitReportsTargetSynchronouslyAndImmediateBackCancelsPendingOpen() {
        val dispatcher = ManualDispatcher()
        val motion = PlayerExpansionMotion(CoroutineScope(dispatcher), open = false, animatorsEnabled = { false })
        var openState = false
        val finishedTargets = mutableListOf<Boolean>()

        // 模拟上滑展开达到阈值并松手。
        motion.beginDrag(open = false, travelPx = 700f)
        assertTrue(motion.dragging)
        assertTrue(shouldPlayerInterceptBack(openState, motion.dragging, motion.destination, false, false, false))
        motion.dragBy(-240f)
        motion.endDrag(
            velocityY = -1600f,
            distanceY = -240f,
            density = 1f,
            height = 800f,
            released = true,
            onTarget = { opened ->
                if (opened && !openState) openState = true
            },
            onFinish = { opened ->
                finishedTargets += opened
                openState = opened
            },
        )

        // 松手瞬间即同步 open=true 且 destination=true，LaunchedEffect 不会覆盖 playerSwipeSpring。
        assertTrue(openState)
        assertFalse(motion.dragging)
        assertEquals(true, motion.destination)
        assertFalse(shouldSettleForOpenChange(openState, motion.position, motion.destination))
        assertTrue(shouldPlayerInterceptBack(openState, motion.dragging, motion.destination, false, false, false))

        // 模拟在弹簧归位结束前立刻按返回：立即反向收起，且原本的 onFinish(true) 被取消。
        var collapseFinished = false
        openState = false
        motion.settle(false, spring(.88f, 300f, visibilityThreshold = .0005f)) {
            collapseFinished = true
        }
        assertEquals(false, motion.destination)
        dispatcher.runPending()

        assertTrue(collapseFinished)
        assertTrue(finishedTargets.isEmpty())
        assertFalse(openState)
        assertEquals(0f, motion.position, 0f)
        assertNull(motion.destination)
    }

    @Test fun backDuringActiveUpwardDragPreventsReleaseFromReopeningPlayer() {
        val dispatcher = ManualDispatcher()
        val motion = PlayerExpansionMotion(CoroutineScope(dispatcher), open = false, animatorsEnabled = { false })
        var openState = false
        var endDragCalled = false

        motion.beginDrag(open = false, travelPx = 700f)
        motion.dragBy(-260f)
        assertTrue(motion.dragging)

        // 拖拽未松手时触发系统返回：打断拖拽并收起。
        motion.settle(false, spring(.88f, 300f, visibilityThreshold = .0005f))
        assertFalse(motion.dragging)
        assertEquals(false, motion.destination)

        // 手指随后抬起调用 endDrag，必须被安全忽略，不能重新打开播放页。
        motion.endDrag(
            velocityY = -1800f,
            distanceY = -260f,
            density = 1f,
            height = 800f,
            released = true,
            onTarget = { endDragCalled = true; openState = it },
            onFinish = { endDragCalled = true; openState = it },
        )
        dispatcher.runPending()

        assertFalse(endDragCalled)
        assertFalse(openState)
        assertEquals(0f, motion.position, 0f)
        assertNull(motion.destination)
    }

    @Test fun pacedFrameDeltaCapsStallsAndFollowsDurationScale() {
        assertEquals(0L, playerPacedFrameNanos(-5_000_000L, 1f))
        assertEquals(16_666_667L, playerPacedFrameNanos(16_666_667L, 1f))
        assertEquals(PlayerSettleMaxFrameNanos, playerPacedFrameNanos(70_000_000L, 1f))
        assertEquals(10_000_000L, playerPacedFrameNanos(70_000_000L, .5f))
        assertEquals(0L, playerPacedFrameNanos(70_000_000L, 0f))
    }

    @Test fun settleStretchesStalledFirstFrameInsteadOfSkippingTheMorph() {
        val dispatcher = ManualDispatcher()
        val clock = TestFrameClock()
        val motion = PlayerExpansionMotion(CoroutineScope(dispatcher + clock), open = false, animatorsEnabled = { true })
        val spec = playerSwipeSpring()
        val velocity = 3.4f
        var finished = false
        motion.settle(true, spec, velocity) { finished = true }
        dispatcher.runPending()

        val start = 1_000_000_000L
        frameAt(dispatcher, clock, start)
        assertEquals(0f, motion.position, 0f)
        assertEquals(true, motion.destination)

        // 冷启动首帧卡顿 70ms：只能推进 20ms 弹簧，不能直接跳到 70ms 处的位置。
        frameAt(dispatcher, clock, start + 70_000_000L)
        val paced = spec.getValueFromNanos(20_000_000L, 0f, 1f, velocity)
        val skipped = spec.getValueFromNanos(70_000_000L, 0f, 1f, velocity)
        assertEquals(paced, motion.position, .001f)
        assertTrue("stalled frame must not skip the morph", motion.position < skipped - .1f)

        var time = start + 70_000_000L
        var last = motion.position
        var frames = 0
        while (!finished && frames < 400) {
            time += 25_000_000L
            frameAt(dispatcher, clock, time)
            frames++
            assertTrue("each frame advances a bounded amount", motion.position - last <= .2f)
            last = motion.position
        }
        assertTrue(finished)
        assertEquals(1f, motion.position, 0f)
        assertNull(motion.destination)
        assertTrue("fast fling still plays many intermediate frames", frames > 15)
    }

    @Test fun settleKeepsExactSpringSamplesOnNormalFrameCadence() {
        val dispatcher = ManualDispatcher()
        val clock = TestFrameClock()
        val motion = PlayerExpansionMotion(CoroutineScope(dispatcher + clock), open = false, animatorsEnabled = { true })
        val spec = playerSwipeSpring()
        val velocity = 3.4f
        var finished = false
        motion.settle(true, spec, velocity) { finished = true }
        dispatcher.runPending()

        val start = 5_000_000_000L
        val step = 16_666_667L
        frameAt(dispatcher, clock, start)
        var time = start
        var frames = 0
        while (!finished && frames < 200) {
            time += step
            frameAt(dispatcher, clock, time)
            frames++
            if (!finished) {
                val playTime = time - start
                assertEquals(
                    spec.getValueFromNanos(playTime, 0f, 1f, velocity),
                    motion.position,
                    .0005f,
                )
            }
        }
        assertTrue(finished)
        assertTrue(frames > 5)
        assertEquals(1f, motion.position, 0f)
        assertNull(motion.destination)
    }

    @Test fun settleHonorsMotionDurationScaleIncludingZero() {
        val dispatcher = ManualDispatcher()
        val clock = TestFrameClock()
        val halfScale = object : MotionDurationScale {
            override val scaleFactor: Float = .5f
        }
        val motion = PlayerExpansionMotion(
            CoroutineScope(dispatcher + clock + halfScale),
            open = false,
            animatorsEnabled = { true },
        )
        val spec = playerSwipeSpring()
        var finished = false
        motion.settle(true, spec, 3.4f) { finished = true }
        dispatcher.runPending()
        val start = 2_000_000_000L
        frameAt(dispatcher, clock, start)
        frameAt(dispatcher, clock, start + 40_000_000L)
        // 40ms 墙钟在 0.5x 下只推进 10ms 动画时间。
        assertEquals(spec.getValueFromNanos(10_000_000L, 0f, 1f, 3.4f), motion.position, .001f)

        val zeroDispatcher = ManualDispatcher()
        val zeroClock = TestFrameClock()
        val zeroScale = object : MotionDurationScale {
            override val scaleFactor: Float = 0f
        }
        val immediate = PlayerExpansionMotion(
            CoroutineScope(zeroDispatcher + zeroClock + zeroScale),
            open = false,
            animatorsEnabled = { true },
        )
        var zeroFinished = false
        immediate.settle(true, spec, 3.4f) { zeroFinished = true }
        zeroDispatcher.runPending()
        frameAt(zeroDispatcher, zeroClock, 0L)
        frameAt(zeroDispatcher, zeroClock, 16_000_000L)
        assertTrue(zeroFinished)
        assertEquals(1f, immediate.position, 0f)
        assertNull(immediate.destination)
    }

    @Test fun craftOpenSpringKeepsOriginalCurveAndVelocityButStopsAtFirstArrival() {
        for ((damping, stiffness) in listOf(.61f to 255f, .88f to 300f, .88f to 320f)) {
            val spec = playerOpenSpring(damping, stiffness)
            val baseline = FloatSpringSpec(damping, stiffness, .0005f)
            for (start in listOf(0f, .06f, .2f, .5f, .9f, .99f)) {
                for (velocity in listOf(-3.4f, -1f, 0f, 1.4f, 3.4f)) {
                    val durationNanos = spec.getDurationNanos(start, 1f, velocity)
                    assertTrue(durationNanos > 0L)
                    var previous = spec.getValueFromNanos(0L, start, 1f, velocity)
                    assertEquals(start, previous, .0001f)
                    // The release velocity is handed to the original spring unchanged (no clamp).
                    assertEquals(velocity, spec.getVelocityFromNanos(0L, start, 1f, velocity), .01f)
                    var arrivedAt = -1L
                    val baselineDurationMs = baseline.getDurationNanos(start, 1f, velocity) / 1_000_000L
                    for (ms in 1L..(baselineDurationMs + 30L)) {
                        val t = ms * 1_000_000L
                        val value = spec.getValueFromNanos(t, start, 1f, velocity)
                        assertTrue("open must never overshoot past 1 (start=$start v=$velocity ms=$ms value=$value)",
                            value <= 1f + .0001f)
                        if (t < durationNanos) {
                            // Identical to the original spring before arrival: same speed and responsiveness.
                            assertEquals(baseline.getValueFromNanos(t, start, 1f, velocity), value, .0001f)
                            if (velocity >= 0f) {
                                assertTrue("craft opening must approach monotonically (start=$start v=$velocity ms=$ms $previous->$value)",
                                    value >= previous - .0001f)
                            }
                        } else {
                            assertEquals(1f, value, 0f)
                            assertEquals(0f, spec.getVelocityFromNanos(t, start, 1f, velocity), 0f)
                            if (arrivedAt < 0) arrivedAt = ms
                        }
                        previous = value
                    }
                    assertTrue(arrivedAt > 0)
                    // Stops on the first crossing of the original spring: same arrival time, no rebound.
                    assertEquals(arrivedAt, durationNanos / 1_000_000L)
                    assertTrue(baseline.getValueFromNanos(durationNanos, start, 1f, velocity) >= 1f - .0005f)
                    if (durationNanos > 1_000_000L) {
                        assertTrue(baseline.getValueFromNanos(durationNanos - 1_000_000L, start, 1f, velocity) < 1f)
                    }
                    val baselineDuration = baseline.getDurationNanos(start, 1f, velocity)
                    assertTrue("arrival must not outlast baseline (start=$start v=$velocity)",
                        durationNanos <= baselineDuration)
                }
            }
        }
        // A hard flick right before the target keeps its full hand-off velocity instead of being clipped.
        assertEquals(3.4f, playerOpenSpring().getVelocityFromNanos(0L, .9f, 1f, 3.4f), .01f)
    }

    @Test fun craftDragOpenNeverCrossesOneWhileCarOpeningKeepsItsElasticOvershoot() {
        fun peakAfterRelease(bounceOpen: Boolean): Float {
            val dispatcher = ManualDispatcher()
            val clock = TestFrameClock()
            val motion = PlayerExpansionMotion(
                CoroutineScope(dispatcher + clock),
                open = false,
                animatorsEnabled = { true },
                bounceOpen = bounceOpen,
            )
            motion.beginDrag(open = false, travelPx = 700f)
            motion.dragBy(-240f)
            motion.endDrag(
                velocityY = -1600f,
                distanceY = -240f,
                density = 1f,
                height = 800f,
                released = true,
                onTarget = {},
                onFinish = {},
            )
            assertEquals(true, motion.destination)
            dispatcher.runPending()
            var time = 1_000_000_000L
            frameAt(dispatcher, clock, time)
            var peak = motion.position
            var frames = 0
            while (motion.destination != null && frames < 400) {
                time += 16_666_667L
                frameAt(dispatcher, clock, time)
                peak = maxOf(peak, motion.position)
                frames++
            }
            assertNull(motion.destination)
            assertEquals(1f, motion.position, 0f)
            assertTrue("settle must play intermediate frames", frames > 5)
            return peak
        }

        val craftPeak = peakAfterRelease(bounceOpen = false)
        assertTrue("craft opening must stay at or below the full player", craftPeak <= 1f + .0001f)
        val carPeak = peakAfterRelease(bounceOpen = true)
        assertTrue("car opening keeps its elastic overshoot", carPeak > 1.02f)
    }

    @Test fun openingOvershootZoomOnlyRaisedAfterProgressCrossesOne() {
        for (position in listOf(-.2f, 0f, .5f, .99f, 1f)) {
            assertEquals(1f, playerOpenOvershootScale(position), 0f)
        }
        val tapOvershoot = playerOpenOvershootScale(1.089f)
        val flingOvershoot = playerOpenOvershootScale(1.25f)
        assertTrue(tapOvershoot > 1f && tapOvershoot < 1f + PlayerOpenOvershootZoom)
        assertTrue(flingOvershoot > tapOvershoot && flingOvershoot < 1f + PlayerOpenOvershootZoom)
        assertEquals(1f + PlayerOpenOvershootZoom * .875f, playerOpenOvershootScale(10f), .0001f)
    }
}
