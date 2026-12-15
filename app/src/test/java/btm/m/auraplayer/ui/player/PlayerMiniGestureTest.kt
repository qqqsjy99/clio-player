package btm.m.auraplayer.ui.player

import org.junit.Assert.*
import org.junit.Test

class PlayerMiniGestureTest {
    @Test fun trackExitFollowsTheSwipeDirectionOnlyAfterReleaseBeyondThreshold() {
        assertEquals(-1f, miniTrackExitFraction(-80f, 42f, released = true), 0f)
        assertEquals(1f, miniTrackExitFraction(80f, 42f, released = true), 0f)
        assertEquals(0f, miniTrackExitFraction(42f, 42f, released = true), 0f)
        assertEquals(0f, miniTrackExitFraction(80f, 42f, released = false), 0f)
    }

    @Test fun incomingTrackStaysHiddenUntilReleaseAndBlendsContinuously() {
        val drag = miniTrackDragFraction(-500f, 48f)
        assertTrue(drag in -.46f..0f)
        assertEquals(-drag, miniTrackDragFraction(500f, 48f), .0001f)
        assertEquals(0f, miniTrackIncomingAlpha(drag), 0f)
        assertEquals(.5f, miniTrackIncomingAlpha(.73f), .0001f)
        assertEquals(1f, miniTrackIncomingAlpha(-1f), 0f)
        assertEquals(1f, miniTrackIncomingAlpha(1f), 0f)
    }
}
