// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
    fun compactWidthKeepsTabTargetsAtLeast48DpWhenRoomAllows() {
        assertEquals(50.dp, capsuleWidthReduction(250.dp, 3))
        assertEquals(6.dp, capsuleWidthReduction(160.dp, 3))
        assertEquals(0.dp, capsuleWidthReduction(142.dp, 3))
        assertEquals(50.dp, capsuleWidthReduction(160.dp, 2))
    }
}
