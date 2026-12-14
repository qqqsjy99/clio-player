// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.widget

import btm.m.auraplayer.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricWidgetTimelineTest {

    private fun wordLine(
        text: String,
        start: Int,
        starts: IntArray,
        ends: IntArray,
        chars: IntArray,
    ): LyricLine = LyricLine(text, null, start, ends.last(), false, starts, ends, chars)

    private fun plainLine(text: String, start: Int, end: Int): LyricLine =
        LyricLine(text, null, start, end, false, null, null, null)

    @Test
    fun wordHighlightLightsWholeWordAtItsStartAndStaysLit() {
        val line = wordLine(
            text = "hello world",
            start = 0,
            starts = intArrayOf(0, 500),
            ends = intArrayOf(400, 900),
            chars = intArrayOf(5, 11),
        )
        val timeline = LyricWidgetTimeline(listOf(line))

        assertEquals(5, timeline.display(0).highlightedChars)
        assertEquals(5, timeline.display(499).highlightedChars)
        assertEquals(11, timeline.display(500).highlightedChars)
        assertTrue(timeline.display(500).hasWordTiming)
    }

    @Test
    fun wordBoundarySchedulesNextWordAndMergesShortSteps() {
        val line = wordLine(
            text = "abcde",
            start = 0,
            starts = intArrayOf(0, 500),
            ends = intArrayOf(200, 800),
            chars = intArrayOf(2, 5),
        )
        val timeline = LyricWidgetTimeline(listOf(line))

        assertEquals(500L, timeline.nextBoundaryClockMs(0, 0))
        assertEquals(400L, timeline.nextUpdateDelayMs(100, 1f))
        assertEquals(200L, timeline.nextUpdateDelayMs(100, 2f))
        // 60ms 后的边界按 80ms 最小步长合并。
        assertEquals(
            LYRIC_WIDGET_MIN_STEP_MS,
            timeline.nextUpdateDelayMs(440, 1f),
        )
    }

    @Test
    fun longGapIsCappedAndEndOfTimelineStopsScheduling() {
        val first = plainLine("first", 0, 20_000)
        val second = plainLine("second", 40_000, 41_000)
        val timeline = LyricWidgetTimeline(listOf(first, second))

        assertEquals(
            LYRIC_WIDGET_MAX_STEP_MS,
            timeline.nextUpdateDelayMs(0, 1f),
        )
        assertNull(LyricWidgetTimeline(listOf(plainLine("only", 0, 1000))).nextUpdateDelayMs(500, 1f))
    }

    @Test
    fun lineTimedLyricsFallBackToWholeLineHighlight() {
        val first = plainLine("first line", 1_000, 2_000)
        val second = plainLine("second line", 3_000, 4_000)
        val timeline = LyricWidgetTimeline(listOf(first, second))

        val before = timeline.display(999)
        assertEquals(0, before.highlightedChars)
        assertFalse(before.hasWordTiming)

        val singing = timeline.display(1_000)
        assertEquals("first line".length, singing.highlightedChars)
        assertEquals("second line", singing.nextText)
    }

    @Test
    fun firstLineBeforeStartIsStillRenderedUnlit() {
        val first = plainLine("intro", 1_000, 2_000)
        val second = plainLine("verse", 2_000, 3_000)
        val timeline = LyricWidgetTimeline(listOf(first, second))

        val display = timeline.display(0)
        assertEquals(0, display.activeIndex)
        assertEquals("intro", display.activeText)
        assertEquals(0, display.highlightedChars)
        assertEquals(1_000L, timeline.nextBoundaryClockMs(0, 0))
    }

    @Test
    fun equalStartLinesPickTheLastOneLikeThePlayerPage() {
        val lines = listOf(
            plainLine("duet a", 0, 1_000),
            plainLine("duet b", 0, 1_000),
            plainLine("next", 1_000, 2_000),
        )
        val timeline = LyricWidgetTimeline(lines)
        assertEquals(1, timeline.display(0).activeIndex)
        assertEquals("duet b", timeline.display(0).activeText)
        assertEquals(1, timeline.display(500).activeIndex)
    }

    @Test
    fun unsortedInputFallsBackToLinearSemantics() {
        val lines = listOf(
            plainLine("zero", 0, 500),
            plainLine("two thousand", 2_000, 2_500),
            plainLine("one thousand", 1_000, 1_500),
        )
        val timeline = LyricWidgetTimeline(lines)
        val at1500 = timeline.display(1_500)
        assertEquals(2, at1500.activeIndex)
        assertEquals("one thousand", at1500.activeText)

        val at2500 = timeline.display(2_500)
        assertEquals(2, at2500.activeIndex)
        assertEquals(1_400L, timeline.nextUpdateDelayMs(600, 1f))
        assertNull(timeline.nextUpdateDelayMs(1_800, 1f))
    }

    @Test
    fun firstNonBlankAfterSkipsInterludeRows() {
        val lines = listOf(
            wordLine("sing", 0, intArrayOf(0), intArrayOf(300), intArrayOf(4)),
            plainLine("", 300, 500),
            plainLine("next", 500, 900),
        )
        val timeline = LyricWidgetTimeline(lines)
        assertEquals("next", timeline.firstNonBlankAfter(0))
        assertNull(timeline.firstNonBlankAfter(2))
    }

    @Test
    fun surrogatePairIsNeverSplitByWordHighlight() {
        val emoji = "😀a" // 😀a，charEnd 落在代理对中间
        val line = wordLine(
            text = emoji,
            start = 0,
            starts = intArrayOf(0, 100),
            ends = intArrayOf(50, 200),
            chars = intArrayOf(1, emoji.length),
        )
        val timeline = LyricWidgetTimeline(listOf(line))
        val display = timeline.display(0)
        assertEquals(0, display.highlightedChars)
        assertEquals(emoji.length, timeline.display(100).highlightedChars)
    }

    @Test
    fun publishedTimelineKeepsItsOrderDuringSeekAndLyricReplacement() {
        val lines = mutableListOf(plainLine("first", 0, 1_000), plainLine("next", 1_000, 2_000))
        val original = LyricWidgetTimeline(lines)
        assertEquals(800L, original.nextUpdateDelayMs(200, 1f))

        lines.reverse()
        val replacement = LyricWidgetTimeline(lines)
        assertEquals("next", original.display(1_500).activeText)
        assertEquals("first", original.display(200).activeText)
        assertEquals("first", replacement.display(1_500).activeText)
        assertEquals(800L, original.nextUpdateDelayMs(200, 1f))
        assertNull(LyricWidgetTimeline.Empty.nextUpdateDelayMs(0, 1f))
    }

    @Test
    fun benchmarkWordTimelineLookup() {
        val lines = ArrayList<LyricLine>(2_000)
        for (i in 0 until 2_000) {
            val start = i * 1_000
            lines.add(
                wordLine(
                    text = "line $i words here",
                    start = start,
                    starts = intArrayOf(start, start + 300, start + 600),
                    ends = intArrayOf(start + 250, start + 550, start + 900),
                    chars = intArrayOf(3, 7, 12),
                ),
            )
        }
        val startedAt = System.nanoTime()
        val timeline = LyricWidgetTimeline(lines)
        var checksum = 0
        repeat(2_000) { tick ->
            val display = timeline.display(tick * 1_000)
            checksum += display.activeIndex + display.highlightedChars
            timeline.nextUpdateDelayMs(tick * 1_000, 1f)
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000.0
        println(
            "BENCH_LYRIC_WIDGET_2000x2000: elapsedMs=%.2f checksum=%d".format(elapsedMs, checksum),
        )
    }
}
