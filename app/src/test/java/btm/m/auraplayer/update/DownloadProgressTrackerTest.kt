// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadProgressTrackerTest {
    @Test
    fun stallIsReportedOnlyAfterTimeoutWithoutNewBytes() {
        val tracker = DownloadProgressTracker(stallTimeoutMs = 15_000L, idleSpeedResetMs = 2_000L)
        tracker.reset(now = 1_000L)

        assertFalse(tracker.sample(now = 2_000L, bytes = 0L).stalled)
        assertFalse(tracker.sample(now = 8_000L, bytes = 0L).stalled)
        assertFalse(tracker.sample(now = 15_000L, bytes = 0L).stalled)
        assertTrue(tracker.sample(now = 16_000L, bytes = 0L).stalled)
    }

    @Test
    fun newBytesResetTheStallWindow() {
        val tracker = DownloadProgressTracker(stallTimeoutMs = 15_000L, idleSpeedResetMs = 2_000L)
        tracker.reset(now = 0L)

        assertFalse(tracker.sample(now = 10_000L, bytes = 1_024L).stalled)
        assertFalse(tracker.sample(now = 20_000L, bytes = 2_048L).stalled)
        assertFalse(tracker.sample(now = 25_999L, bytes = 2_048L).stalled)
        assertTrue(tracker.sample(now = 35_000L, bytes = 2_048L).stalled)
    }

    @Test
    fun speedIsSmoothedAndDropsToZeroWhenIdle() {
        val tracker = DownloadProgressTracker(stallTimeoutMs = 15_000L, idleSpeedResetMs = 2_000L)
        tracker.reset(now = 0L)

        assertEquals(0L, tracker.sample(now = 1_000L, bytes = 0L).bytesPerSecond)
        assertEquals(1_024L, tracker.sample(now = 2_000L, bytes = 1_024L).bytesPerSecond)
        assertEquals(1_024L, tracker.sample(now = 3_000L, bytes = 2_048L).bytesPerSecond)
        assertEquals(0L, tracker.sample(now = 6_000L, bytes = 2_048L).bytesPerSecond)
    }

    @Test
    fun downloadPercentHandlesUnknownTotalAndClamps() {
        assertEquals(0, AppUpdateManager.downloadPercent(0L, 100L))
        assertEquals(50, AppUpdateManager.downloadPercent(50L, 100L))
        assertEquals(100, AppUpdateManager.downloadPercent(150L, 100L))
        assertEquals(100, AppUpdateManager.downloadPercent(100L, 100L))
        assertNull(AppUpdateManager.downloadPercent(10L, 0L))
    }

    @Test
    fun formatDownloadSpeedUsesReadableUnits() {
        assertEquals("", AppUpdateManager.formatDownloadSpeed(0L))
        assertEquals("512 B/s", AppUpdateManager.formatDownloadSpeed(512L))
        assertEquals("2 KB/s", AppUpdateManager.formatDownloadSpeed(2_048L))
        assertEquals("1.0 MB/s", AppUpdateManager.formatDownloadSpeed(1_048_576L))
    }
}
