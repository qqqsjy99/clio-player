// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleScrollMotionTest {
    @Test
    fun shortDragAndCancellationReturnToThePreviousState() {
        assertEquals(0f, capsuleSettleTarget(0f, .31f, 0f, atTop = false, cancelled = false))
        assertEquals(1f, capsuleSettleTarget(1f, .68f, 0f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(0f, .93f, 1f, atTop = false, cancelled = true))
        assertEquals(1f, capsuleSettleTarget(1f, .15f, -1f, atTop = false, cancelled = true))
    }

    @Test
    fun directionAndTopOverrideTheDistanceWhenAppropriate() {
        assertEquals(1f, capsuleSettleTarget(0f, .62f, 0f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(1f, .39f, 0f, atTop = false, cancelled = false))
        assertEquals(1f, capsuleSettleTarget(0f, .20f, 1f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(1f, .81f, -1f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(1f, .81f, 0f, atTop = true, cancelled = false))
    }

    @Test
    fun scrollObserverLeavesAllScrollAndFlingWithTheContent() = runBlocking {
        val motion = CapsuleScrollMotion(this, travelPx = 76f, minimumFlingTravelPx = 10f, flingVelocityPx = 720f)
        motion.reduceMotion = true
        assertEquals(Offset.Zero, motion.onPostScroll(Offset(-90f, -2f), Offset.Zero, NestedScrollSource.UserInput))
        assertEquals(Velocity.Zero, motion.onPreFling(Velocity(-1000f, -30f)))
        assertEquals(0f, motion.progress)

        assertEquals(Offset.Zero, motion.onPostScroll(Offset(0f, -12f), Offset.Zero, NestedScrollSource.UserInput))
        assertEquals(0f, motion.progress)
        assertEquals(Velocity.Zero, motion.onPreFling(Velocity(0f, -960f)))
        assertEquals(1f, motion.progress)

        assertEquals(Offset.Zero, motion.onPostScroll(Offset.Zero, Offset(0f, 18f), NestedScrollSource.UserInput))
        assertEquals(Velocity.Zero, motion.onPreFling(Velocity.Zero))
        assertEquals(0f, motion.progress)
    }

    @Test
    fun anInterruptedDragFollowsBothDirectionsAndReturnsToItsAnchor() = runBlocking {
        val motion = CapsuleScrollMotion(this, travelPx = 100f, minimumFlingTravelPx = 10f, flingVelocityPx = 720f)
        motion.onPostScroll(Offset(0f, -42f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(.42f, motion.progress, .001f)
        motion.onPostScroll(Offset(0f, 22f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(.20f, motion.progress, .001f)
        motion.onPostScroll(Offset(0f, -31f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(.51f, motion.progress, .001f)
        motion.reduceMotion = true
        motion.finishTouch(cancelled = true)
        assertEquals(0f, motion.progress)
    }

    @Test
    fun portraitDockSharesARowWithoutOverlappingDuringTheTransition() {
        for (width in listOf(320.dp, 360.dp, 393.dp, 480.dp)) {
            for (tabs in 2..3) {
                val dock = ClioDockGeometry(width, tabs, null, 0.dp, hasMini = true)
                val fractions = (0..100).map { it / 100f }
                fractions.forEach {
                    val nav = dock.navigation(it)
                    val mini = dock.mini(it)
                    val search = dock.search(it)
                    assertTrue("Tab touch targets", nav.width >= (48 * tabs + 10).dp)
                    assertTrue("Search stays inside the pane", search.start + search.width <= width)
                    val collides = mini.bottom < nav.bottom + nav.height && mini.start + mini.width > nav.start
                    assertTrue("Mini player intersects navigation at ${width.value}/$tabs/$it", !collides)
                }
                assertTrue(dock.mini(1f).width < dock.mini(0f).width)
                if (width >= 360.dp) assertEquals(dock.navigation(1f).bottom, dock.mini(1f).bottom)
            }
        }
    }

    @Test
    fun landscapeDockShrinksBothSurfacesAndKeepsTheSameBottomEdge() {
        val dock = ClioDockGeometry(502.dp, 3, 225.dp, 22.dp, hasMini = true)
        for (step in 0..100) {
            val progress = step / 100f
            val nav = dock.navigation(progress)
            val mini = dock.mini(progress)
            assertEquals(480f, (nav.start + nav.width).value, .001f)
            assertEquals(nav.bottom, mini.bottom)
            assertEquals(nav.height, mini.height)
            assertTrue(mini.start + mini.width < nav.start)
        }
        assertEquals(48.dp, dock.mini(1f).height)
        assertTrue(dock.mini(1f).width < dock.mini(0f).width)
    }

    @Test
    fun playerMorphRevealsTheDockMonotonicallyOnReturn() {
        val reveal = (0..100).map { capsuleChromeReveal(it / 100f) }
        assertEquals(1f, reveal.first())
        assertTrue(reveal[25] in 0.30f..0.80f)
        assertEquals(0f, reveal.last())
        assertTrue(reveal.zipWithNext().all { (previous, next) -> previous >= next })
    }

    @Test
    fun aFlickIntoTheBottomBoundaryCannotCollapseTheDockWithoutConsumedMotion() = runBlocking {
        val motion = CapsuleScrollMotion(this, travelPx = 88f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
        motion.reduceMotion = true
        motion.beginTouch()
        motion.onPostScroll(Offset.Zero, Offset(0f, -30f), NestedScrollSource.UserInput)
        motion.onPreFling(Velocity(0f, -1500f))
        motion.finishTouch(cancelled = false)
        assertEquals(0f, motion.progress)
    }

    @Test
    fun springCancellationStartsAtTheVisiblePositionAndReturnsThroughIntermediateFrames() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val motion = CapsuleScrollMotion(this, travelPx = 100f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
            motion.beginTouch()
            motion.onPostScroll(Offset(0f, -83f), Offset.Zero, NestedScrollSource.UserInput)
            motion.finishTouch(cancelled = true)
            assertEquals(.83f, motion.progress, .001f)
            yield()
            clock.sendFrame(0L)
            yield()
            clock.sendFrame(64_000_000L)
            yield()
            assertTrue(motion.progress in 0.1f..0.8f)
            motion.beginTouch()
            val interrupted = motion.progress
            motion.onPostScroll(Offset(0f, -12f), Offset.Zero, NestedScrollSource.UserInput)
            assertEquals(interrupted + .12f, motion.progress, .001f)
            motion.finishTouch(cancelled = true)
            yield()
            repeat(30) {
                clock.sendFrame((5 + it) * 16_000_000L)
                yield()
            }
            assertEquals(0f, motion.progress, .002f)
        }
    }

    @Test
    fun holdingForPlayerFreezesDockProgressAndIgnoresStrayScroll() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val motion = CapsuleScrollMotion(this, travelPx = 100f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
            motion.beginTouch()
            motion.onPostScroll(Offset(0f, -100f), Offset.Zero, NestedScrollSource.UserInput)
            motion.onPreFling(Velocity(0f, -900f))
            motion.finishTouch(cancelled = false)
            assertEquals(1f, motion.progress, .001f)

            motion.holdForPlayer(true)
            motion.onPostScroll(Offset(0f, 80f), Offset(0f, 40f), NestedScrollSource.UserInput)
            assertEquals(1f, motion.progress, .001f)

            motion.holdForPlayer(false)
            assertEquals(1f, motion.progress, .001f)
            assertEquals(4.5f, clioCapsuleBlurRadius(100).value, .001f)
        }
    }
}
