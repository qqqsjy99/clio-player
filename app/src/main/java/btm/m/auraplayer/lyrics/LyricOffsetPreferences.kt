// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.lyrics

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.roundToInt

internal const val LYRIC_OFFSET_STEP_MS = 100
internal const val LYRIC_OFFSET_MAX_MS = 10_000
internal const val LYRIC_OFFSET_GLOBAL_KEY = "offset_global_ms"
internal const val LYRIC_OFFSET_SONG_PREFIX = "offset_song:"

/** Rounds to the 0.1 s slider grid and keeps the value inside the ±10 s window. */
internal fun normalizeLyricOffsetMs(ms: Int): Int =
    (ms.toFloat() / LYRIC_OFFSET_STEP_MS).roundToInt()
        .coerceIn(-LYRIC_OFFSET_MAX_MS / LYRIC_OFFSET_STEP_MS, LYRIC_OFFSET_MAX_MS / LYRIC_OFFSET_STEP_MS) *
        LYRIC_OFFSET_STEP_MS

/** The lyric clock a position maps to: a positive offset delays the lyric. */
internal fun lyricClockMs(positionMs: Long, offsetMs: Int): Long =
    (positionMs - offsetMs).coerceAtLeast(0L)

/** The playback position a lyric line should seek to. */
internal fun lyricSeekTargetMs(lineStartMs: Int, offsetMs: Int): Long =
    (lineStartMs.toLong() + offsetMs).coerceAtLeast(0L)

/** A line start shifted onto the playback clock; the very first line cannot precede 0. */
internal fun shiftedLyricLineStartMs(lineStartMs: Int, offsetMs: Int): Int =
    (lineStartMs + offsetMs).coerceAtLeast(0)

/**
 * Lyric timing calibration, stored independently per song.
 *
 * A positive offset delays the singing (the line that starts at 10 s is highlighted at
 * 12 s); a negative one advances it. The key is [btm.m.auraplayer.data.Song.key] - a stable
 * provider/URI identity, never a queue position - so the value survives restarts, reordering
 * and playback from a different screen.
 *
 * A song without its own entry follows [globalMs]. Reset removes that song's entry rather
 * than writing 0, so a later change to the global default reaches it again.
 */
class LyricOffsetPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("aura.lyrics", Context.MODE_PRIVATE)

    var globalMs: Int
        get() = normalizeLyricOffsetMs(prefs.getInt(LYRIC_OFFSET_GLOBAL_KEY, 0))
        set(value) { prefs.edit().putInt(LYRIC_OFFSET_GLOBAL_KEY, normalizeLyricOffsetMs(value)).apply() }

    fun hasSongOffset(songKey: String): Boolean = prefs.contains(songKey(songKey))

    /** Null when the song has never been calibrated and should follow the global default. */
    fun songMs(songKey: String): Int? =
        if (prefs.contains(songKey(songKey))) normalizeLyricOffsetMs(prefs.getInt(songKey(songKey), 0)) else null

    fun effectiveMs(songKey: String?): Int = songKey?.let(::songMs) ?: globalMs

    fun setSongMs(songKey: String, ms: Int) {
        prefs.edit().putInt(songKey(songKey), normalizeLyricOffsetMs(ms)).apply()
    }

    /** Back to the global default. */
    fun clearSong(songKey: String) {
        prefs.edit().remove(songKey(songKey)).apply()
    }

    fun isOffsetKeyFor(changedKey: String?, songKey: String?): Boolean =
        changedKey == LYRIC_OFFSET_GLOBAL_KEY ||
            (changedKey != null && songKey != null && changedKey == songKey(songKey))

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unobserve(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun songKey(key: String): String = LYRIC_OFFSET_SONG_PREFIX + key
}
