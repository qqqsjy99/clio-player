package btm.m.auraplayer.ui.navigation

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RootTabMotionTest {
    @Test
    fun pressPreviewsImmediatelyAndReleaseDoesNotRestartTheIndicator() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val motion = RootTabMotion(this, initial = 0, count = 3)
            val home = motion.frame
            try {
                motion.preview(2)
                clock.sendFrame(16_000_000L)
                yield()
                clock.sendFrame(32_000_000L)
                yield()
                val pressedPosition = motion.indicator
                assertTrue(pressedPosition > 0f)
                assertEquals(home, motion.frame)
                assertEquals(1, motion.mountedSlots)

                motion.settle(2)
                clock.sendFrame(48_000_000L)
                yield()
                assertTrue(motion.indicator > pressedPosition)
                assertEquals(home, motion.frame)
                assertEquals(0b101, motion.mountedSlots)
            } finally {
                coroutineContext.cancelChildren()
            }
        }
    }

    @Test
    fun committedTransferFadesPagesUsingTheSamePhase() {
        val frame = RootTabFrame.at(1f, 3).towards(2, .25f)
        assertEquals(1.25f, frame.position, .001f)
        assertEquals(listOf(0f, .75f, .25f), frame.weights)
        assertTrue(frame.layerAlpha(1) > .65f)
        assertEquals(0f, frame.layerAlpha(2), .001f)
        val midway = RootTabFrame.at(.5f, 3)
        assertTrue(midway.layerAlpha(0) < .15f)
        assertEquals(midway.layerAlpha(0), midway.layerAlpha(1), .001f)
    }

    @Test
    fun nonAdjacentTapDoesNotShowTheIntermediatePage() {
        val halfway = RootTabFrame.at(0f, 3).towards(2, .5f)
        assertEquals(1f, halfway.position, .001f)
        assertEquals(listOf(.5f, 0f, .5f), halfway.weights)
        assertEquals(halfway, halfway.towards(0, 0f))
        assertEquals(RootTabFrame.at(0f, 3), halfway.towards(0, 1f))
    }

    @Test
    fun releaseOnTheActivePageDoesNotFadeIt() {
        val current = RootTabFrame.at(1f, 3)
        assertEquals(current, current.towards(1, .5f))
        assertEquals(1f, current.layerAlpha(1), .001f)
    }
}
