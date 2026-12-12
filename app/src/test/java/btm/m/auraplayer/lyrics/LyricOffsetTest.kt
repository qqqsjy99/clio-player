package btm.m.auraplayer.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricOffsetTest {
    @Test
    fun normalizesToTenthsOfASecond() {
        assertEquals(600, normalizeLyricOffsetMs(649))
        assertEquals(700, normalizeLyricOffsetMs(650))
        assertEquals(-600, normalizeLyricOffsetMs(-649))
        assertEquals(0, normalizeLyricOffsetMs(49))
    }

    @Test
    fun clampsToTenSeconds() {
        assertEquals(10_000, normalizeLyricOffsetMs(99_000))
        assertEquals(-10_000, normalizeLyricOffsetMs(-99_000))
    }

    @Test
    fun positiveOffsetMovesTheLyricClockBackwards() {
        assertEquals(10_000L, lyricClockMs(12_000L, 2_000))
        assertEquals(14_000L, lyricClockMs(12_000L, -2_000))
    }

    @Test
    fun clockAndSeekNeverGoNegative() {
        assertEquals(0L, lyricClockMs(1_000L, 2_000))
        assertEquals(0L, lyricSeekTargetMs(1_000, -2_000))
        assertEquals(0, shiftedLyricLineStartMs(500, -2_000))
        assertEquals(12_000L, lyricSeekTargetMs(10_000, 2_000))
    }
}
