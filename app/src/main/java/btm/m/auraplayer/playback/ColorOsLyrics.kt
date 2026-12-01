package btm.m.auraplayer.playback

import btm.m.auraplayer.data.Song
import btm.m.auraplayer.lyrics.LyricLine
import btm.m.auraplayer.BuildConfig
import org.json.JSONObject
import java.util.Locale

/** ColorOS reads this key from the platform MediaSession metadata. */
internal object ColorOsLyrics {
    const val LYRIC_INFO_KEY = "lyricInfo"
    private const val SOURCE_NAME = "Clio Player"

    fun buildLyricInfo(
        song: Song,
        lines: List<LyricLine>,
        showTranslation: Boolean,
        sessionGeneration: Long,
    ): String? {
        if (lines.isEmpty()) return null
        val lyric = buildLrc(song, lines) { it.text }
        val translation = if (showTranslation) {
            buildLrc(song, lines.filter { !it.translation.isNullOrBlank() }) { it.translation.orEmpty() }
        } else {
            null
        }
        return JSONObject().apply {
            put("songName", song.title)
            put("artist", song.artist)
            put("songId", song.id.toString())
            put("lyricType", 0)
            put("lyric", lyric)
            if (!translation.isNullOrBlank()) put("translationLyric", translation)
            put("provider", BuildConfig.APPLICATION_ID)
            put("source", SOURCE_NAME)
            put("trackKey", song.key)
            put("sessionGeneration", sessionGeneration)
            put("noLyric", false)
        }.toString()
    }

    private fun buildLrc(song: Song, lines: List<LyricLine>, text: (LyricLine) -> String): String = buildString {
        append("[ti:").append(song.title.replace('\n', ' ')).append("]\n")
        append("[ar:").append(song.artist.replace('\n', ' ')).append("]\n")
        append("[al:").append(song.album.replace('\n', ' ')).append("]\n")
        lines.forEach { line ->
            val value = text(line).trim()
            if (value.isNotEmpty()) append(formatTimestamp(line.start)).append(value).append('\n')
        }
    }

    private fun formatTimestamp(ms: Int): String {
        val safe = ms.coerceAtLeast(0)
        val minutes = safe / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return String.format(Locale.ROOT, "[%02d:%02d.%03d]", minutes, seconds, millis)
    }
}
