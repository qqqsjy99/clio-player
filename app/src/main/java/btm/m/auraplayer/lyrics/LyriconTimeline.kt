package btm.m.auraplayer.lyrics

import btm.m.auraplayer.data.Song
import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song as LyriconSong

internal fun lyriconTimeline(song: Song, lines: List<LyricLine>): LyriconSong? {
    val timedLines = lines.filter { it.start >= 0 }.sortedBy { it.start }
    val lyrics = timedLines.mapIndexedNotNull { index, line ->
        if (line.text.isBlank()) return@mapIndexedNotNull null
        val begin = line.start.toLong()
        val end = line.end.toLong().takeIf { it > begin }
            ?: timedLines.getOrNull(index + 1)?.start?.toLong()?.takeIf { it > begin }
            ?: song.duration.takeIf { it > begin }
            ?: (begin + 4_000L)
        RichLyricLine(
            begin = begin,
            end = end,
            text = line.text,
            words = line.lyriconWords(),
            secondary = line.bg?.text,
            secondaryWords = line.bg?.lyriconWords(),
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

private fun LyricLine.lyriconWords(): List<LyricWord>? {
    if (!hasWords() || charEnd.last() != text.length) return null
    var from = 0
    return charEnd.mapIndexed { index, to ->
        val begin = sylStart[index].toLong()
        val end = sylEnd[index].toLong()
        if (to <= from || to > text.length || begin < 0L || end <= begin) return null
        LyricWord(begin = begin, end = end, text = text.substring(from, to)).also { from = to }
    }
}
