// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.widget

import btm.m.auraplayer.lyrics.LyricLine
import btm.m.auraplayer.lyrics.findActiveLyricLineIndex
import btm.m.auraplayer.lyrics.hasWordTiming
import btm.m.auraplayer.lyrics.isLyricLinesSortedByStart
import btm.m.auraplayer.lyrics.sungCharacterCount
import btm.m.auraplayer.lyrics.wordEndCharacters
import btm.m.auraplayer.lyrics.wordStartTimes
import kotlin.math.ceil

/** 字词边界更新合并：低于该间隔的连续边界合并，避免无意义的密集刷新。 */
internal const val LYRIC_WIDGET_MIN_STEP_MS = 80L
/** 超长间奏/无字词输入时的兜底唤醒间隔，只用于重新核对时间轴，不改变视觉。 */
internal const val LYRIC_WIDGET_MAX_STEP_MS = 12_000L

/**
 * 小组件某时刻要绘制的歌词状态：当前行、已唱字符数、下一行。
 * [activeIndex] 与播放页一致使用 `findActiveLyricLineIndex`（等时起句取最后一个）。
 */
internal data class LyricWidgetDisplay(
    val activeIndex: Int,
    val activeText: String,
    val highlightedChars: Int,
    val hasWordTiming: Boolean,
    val nextText: String?,
)

/**
 * 逐字歌词小组件的纯时间轴逻辑，可脱离 Android 框架单测。
 * 所有时间都是歌词时钟（播放位置减去当前歌曲的有效偏移）。
 */
internal class LyricWidgetTimeline(lines: List<LyricLine>) {
    private val lines = lines.toList()
    // The playback ticker and the widget renderer share the same line order.
    private val sortedByStart by lazy { isLyricLinesSortedByStart(this.lines) }

    fun isEmpty(): Boolean = lines.isEmpty()

    fun display(clockMs: Int): LyricWidgetDisplay {
        if (lines.isEmpty()) {
            return LyricWidgetDisplay(-1, "", 0, false, null)
        }
        val index = findActiveLyricLineIndex(lines, clockMs, sortedByStart)
        val line = lines.getOrNull(index)
        val text = line?.text.orEmpty()
        val highlighted = line?.let { highlightedCharacterCount(it, clockMs) } ?: 0
        val nextText = firstNonBlankAfter(index)
        return LyricWidgetDisplay(
            activeIndex = index,
            activeText = text,
            highlightedChars = highlighted,
            hasWordTiming = line?.hasWordTiming() == true,
            nextText = nextText,
        )
    }

    /** 当前行之后第一条有文字的行，跳过纯间奏/占位行。 */
    fun firstNonBlankAfter(index: Int): String? {
        if (index < 0) return null
        for (i in (index + 1) until lines.size) {
            val text = lines[i].text
            if (text.isNotBlank()) return text
        }
        return null
    }

    /**
     * 下一个需要重绘的歌词时钟点：当前行尚未唱到的字词起点，或下一行的起唱时间。
     * 没有更多边界时返回 null（时间轴结束）。
     */
    fun nextBoundaryClockMs(activeIndex: Int, clockMs: Int): Long? {
        if (activeIndex !in lines.indices) return null
        val line = lines[activeIndex]
        var best: Long? = null
        // 播放位置落在第一行之前时 activeIndex 被钳到 0，这一行自己的起唱点也是边界。
        if (line.start > clockMs) best = line.start.toLong()
        val wordStarts = line.wordStartTimes()
        if (wordStarts != null) {
            for (start in wordStarts) {
                if (start > clockMs && (best == null || start < best)) best = start.toLong()
            }
        }
        for (i in (activeIndex + 1) until lines.size) {
            val start = lines[i].start
            if (start > clockMs) {
                if (best == null || start < best) best = start.toLong()
                break
            }
        }
        return best
    }

    /**
     * 距离下一个字词/行边界还需要等待的墙钟毫秒数，按播放速度换算。
     * 播放暂停或没有更多边界时返回 null；短间隔合并、长间隔定期复核。
     */
    fun nextUpdateDelayMs(clockMs: Int, speed: Float): Long? {
        if (lines.isEmpty()) return null
        val index = findActiveLyricLineIndex(lines, clockMs, sortedByStart)
        val boundary = nextBoundaryClockMs(index, clockMs) ?: return null
        val remaining = (boundary - clockMs).coerceAtLeast(1L)
        val effectiveSpeed = speed.takeIf { it.isFinite() && it > 0f } ?: 1f
        // 向上取整，避免提前几毫秒醒来却因最小步长把这一拍硬拖到 80ms 后。
        val wallMs = ceil(remaining.toDouble() / effectiveSpeed).toLong()
        return wallMs.coerceIn(LYRIC_WIDGET_MIN_STEP_MS, LYRIC_WIDGET_MAX_STEP_MS)
    }

    /**
     * 小组件只在字词边界唤醒，因此某个字一开始唱就整字点亮；
     * 若在字内部等待下一次边界，当前字会整段保持未唱状态，观感与逐字歌词相反。
     * 带真实字词时间戳的行取「已开始字词」的最大字符终点；行级歌词退回整行开关。
     */
    private fun highlightedCharacterCount(line: LyricLine, clockMs: Int): Int {
        if (clockMs < line.start) return 0
        val starts = line.wordStartTimes()
        val ends = line.wordEndCharacters()
        if (starts != null && ends != null && starts.isNotEmpty()) {
            var lit = 0
            for (index in starts.indices) {
                if (starts[index] <= clockMs) {
                    val end = if (index < ends.size) ends[index] else line.text.length
                    if (end > lit) lit = end
                }
            }
            return snapToCodePointBoundary(line.text, lit.coerceIn(0, line.text.length))
        }
        return snapToCodePointBoundary(
            line.text,
            line.sungCharacterCount(clockMs).toInt().coerceIn(0, line.text.length),
        )
    }

    /** 小数唱字进度取整后可能停在代理对中间，Spannable 不能从半个 emoji 处切分。 */
    private fun snapToCodePointBoundary(text: String, index: Int): Int {
        var boundary = index.coerceIn(0, text.length)
        if (boundary in 1 until text.length &&
            text[boundary - 1].isHighSurrogate() &&
            text[boundary].isLowSurrogate()
        ) {
            boundary -= 1
        }
        return boundary
    }

    companion object {
        val Empty = LyricWidgetTimeline(emptyList())
    }
}
