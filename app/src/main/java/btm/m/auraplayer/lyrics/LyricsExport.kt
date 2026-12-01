package btm.m.auraplayer.lyrics

import java.util.Locale

object LyricsExport {
    fun toLrc(lines: List<LyricLine>, includeTranslations: Boolean = true): String {
        return lines.asSequence()
            .filter { it.text.isNotBlank() || !it.translation.isNullOrBlank() }
            .map { line ->
                buildString {
                    append(timestamp(line.start))
                    append(line.text.trim())
                    if (includeTranslations && !line.translation.isNullOrBlank()) {
                        append('\n')
                        append(timestamp(line.start))
                        append(line.translation.trim())
                    }
                }
            }
            .joinToString("\n")
            .lineSequence()
            .filter(String::isNotBlank)
            .joinToString("\n")
    }

    private fun timestamp(millis: Int): String {
        val safeMillis = millis.coerceAtLeast(0)
        val minutes = safeMillis / 60_000
        val seconds = safeMillis / 1_000 % 60
        val fraction = safeMillis % 1_000
        return "[%02d:%02d.%03d]".format(Locale.ROOT, minutes, seconds, fraction)
    }
}
