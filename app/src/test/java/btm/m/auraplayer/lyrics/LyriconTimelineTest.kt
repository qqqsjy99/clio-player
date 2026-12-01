package btm.m.auraplayer.lyrics

import btm.m.auraplayer.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyriconTimelineTest {
    private val song = Song(3, "Example", "Artist", "Album", duration = 9_000, uri = "content://audio/3")

    @Test
    fun timelinePreservesWordsAndTranslation() {
        val line = LyricLine("你好", "Hello", 300, 700, false, intArrayOf(300, 500), intArrayOf(500, 700), intArrayOf(1, 2))
        val timeline = checkNotNull(lyriconTimeline(song, listOf(line)))
        val result = checkNotNull(timeline.lyrics).single()
        assertEquals(song.key, timeline.id)
        assertEquals(300L, result.begin)
        assertEquals(700L, result.end)
        assertEquals("Hello", result.translation)
        assertEquals(listOf("你", "好"), result.words?.map { it.text })
        assertEquals(listOf(300L, 500L), result.words?.map { it.begin })
    }

    @Test
    fun lineWithoutEndUsesNextMarkerEvenWhenMarkerIsBlank() {
        val first = LyricLine("First", null, 1_000, 1_000, false, null, null, null)
        val gap = LyricLine("", null, 2_000, 2_000, false, null, null, null)
        val last = LyricLine("Last", null, 6_000, 6_000, false, null, null, null)
        val lyrics = checkNotNull(lyriconTimeline(song, listOf(last, first, gap))?.lyrics)
        assertEquals(listOf("First", "Last"), lyrics.map { it.text })
        assertEquals(listOf(2_000L, 9_000L), lyrics.map { it.end })
        assertNull(lyriconTimeline(song, listOf(gap)))
    }
}
