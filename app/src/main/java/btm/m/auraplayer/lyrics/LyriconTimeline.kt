package btm.m.auraplayer.lyrics

import btm.m.auraplayer.data.Song
import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song as LyriconSong

internal fun lyriconTimeline(song: Song, lines: List<LyricLine>, offsetMs: Int = 0): LyriconSong? {
    val shift = normalizeLyricOffsetMs(offsetMs)
    val timedLines = lines.filter { it.start >= 0 }.sortedBy { it.start }
    val lyrics = timedLines.mapIndexedNotNull { index, line ->
        if (line.text.isBlank()) return@mapIndexedNotNull null
        val begin = line.start.toLong()
        val end = line.end.toLong().takeIf { it > begin }
            ?: timedLines.getOrNull(index + 1)?.start?.toLong()?.takeIf { it > begin }
            ?: song.duration.takeIf { it > begin }
            ?: (begin + 4_000L)
        val shiftedBegin = shiftClock(begin, shift)
        val shiftedEnd = shiftClock(end, shift).coerceAtLeast(shiftedBegin + 1L)
        RichLyricLine(
            begin = shiftedBegin,
            end = shiftedEnd,
            text = line.text,
            words = line.lyriconWords(shift),
            secondary = line.bg?.text,
            secondaryWords = line.bg?.lyriconWords(shift),
            isAlignedRight = line.opposite,
            translation = line.translation,
            roma = line.roma,
        )
    }
    if (lyrics.isEmpty()) return null
    return LyriconSong(
        id = song.key,
        name = song.title,
        artist = song.artist,
        duration = maxOf(song.duration, lyrics.maxOf { it.end }),
        lyrics = lyrics,
    )
}

/** Both the line and its syllables live on the playback clock. */
private fun shiftClock(ms: Long, offsetMs: Int): Long = (ms + offsetMs).coerceAtLeast(0L)

private fun LyricLine.lyriconWords(offsetMs: Int): List<LyricWord>? {
    if (!hasWords() || charEnd.last() != text.length) return null
    var from = 0
    return charEnd.mapIndexed { index, to ->
        val rawBegin = sylStart[index].toLong()
        val rawEnd = sylEnd[index].toLong()
        if (to <= from || to > text.length || rawBegin < 0L || rawEnd <= rawBegin) return null
        val begin = shiftClock(rawBegin, offsetMs)
        val end = shiftClock(rawEnd, offsetMs).coerceAtLeast(begin + 1L)
        LyricWord(begin = begin, end = end, text = text.substring(from, to)).also { from = to }
    }
}
