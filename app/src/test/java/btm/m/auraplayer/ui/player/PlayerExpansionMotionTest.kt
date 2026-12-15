package btm.m.auraplayer.ui.player

import org.junit.Assert.*
import org.junit.Test

class PlayerExpansionMotionTest {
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
}
