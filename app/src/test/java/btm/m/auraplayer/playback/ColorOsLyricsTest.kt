package btm.m.auraplayer.playback

import btm.m.auraplayer.data.Song
import btm.m.auraplayer.lyrics.LyricLine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorOsLyricsTest {
    private val song = Song(1, "Title", "Artist", "Album", duration = 30_000, uri = "content://audio/1")
    private val line = LyricLine("Line", "Translated", 10_000, 12_000, false, null, null, null)

    @Test
    fun positiveOffsetShiftsTheLrcTimestamps() {
        val info = checkNotNull(ColorOsLyrics.buildLyricInfo(song, listOf(line), false, 1, offsetMs = 2_000))
        val lyric = JSONObject(info).getString("lyric")
        assertTrue(lyric.contains("[00:12.000]Line"))
    }

    @Test
    fun negativeOffsetShiftsBothLanesAndClampsAtZero() {
        val info = checkNotNull(ColorOsLyrics.buildLyricInfo(song, listOf(line), true, 1, offsetMs = -12_000))
        val json = JSONObject(info)
        assertTrue(json.getString("lyric").contains("[00:00.000]Line"))
        assertTrue(json.getString("translation").contains("[00:00.000]Translated"))
    }

    @Test
    fun noOffsetKeepsTheOriginalTimestamp() {
        val info = checkNotNull(ColorOsLyrics.buildLyricInfo(song, listOf(line), false, 1))
        assertEquals(true, JSONObject(info).getString("lyric").contains("[00:10.000]Line"))
    }
}
