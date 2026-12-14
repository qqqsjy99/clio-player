// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.lyrics

/**
 * 边缘渐隐遮罩颜色停靠点，保持与原 LinearGradient 完全一致的颜色系数。
 */
internal val LYRIC_EDGE_MASK_COLORS = intArrayOf(
    0x00000000,
    0xFFFFFFFF.toInt(),
    0xFFFFFFFF.toInt(),
    0x00000000,
)

/**
 * 当前时钟下已经唱到的字符数（含音节内部的小数进度）。
 * 与播放页逐字渲染共用 [LyricLine.sungChars] 的同一套字词时间戳，
 * 行级歌词在没有字词时间戳时退化为「开始前 0、开始后整行」。
 */
internal fun LyricLine.sungCharacterCount(clockMs: Int): Float = sungChars(clockMs)

/** 该行是否带有真实字词时间戳。 */
internal fun LyricLine.hasWordTiming(): Boolean = hasWords()

/** 该行的字词起始时间（毫秒，文件原始时钟）；行级歌词返回 null。 */
internal fun LyricLine.wordStartTimes(): IntArray? = if (hasWords()) sylStart else null

/** 每个字词结束处的字符下标，与 [wordStartTimes] 一一对应；行级歌词返回 null。 */
internal fun LyricLine.wordEndCharacters(): IntArray? = if (hasWords()) charEnd else null

/**
 * 检查歌词行列表是否按起唱时间 [LyricLine.start] 非降序排列。
 */
internal fun isLyricLinesSortedByStart(lines: List<LyricLine>): Boolean {
    for (index in 1 until lines.size) {
        if (lines[index].start < lines[index - 1].start) return false
    }
    return true
}

/**
 * 查找当前播放位置对应的有效歌词行下标，语义严格等价于：
 * `lines.indexOfLast { it.start <= positionMs }.coerceAtLeast(0)`。
 * - 当输入已按 start 非降序排列时，使用 O(log N) 上界二分查找，等时起句返回最后一个满足条件的元素；
 * - 当检测到未排序输入时，安全回退到线性逆向扫描。
 */
internal fun findActiveLyricLineIndex(
    lines: List<LyricLine>,
    positionMs: Int,
    sortedByStart: Boolean = isLyricLinesSortedByStart(lines),
): Int {
    if (lines.isEmpty()) return 0
    if (!sortedByStart) {
        return lines.indexOfLast { it.start <= positionMs }.coerceAtLeast(0)
    }
    var low = 0
    var high = lines.size - 1
    var result = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].start <= positionMs) {
            result = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return result.coerceAtLeast(0)
}

/**
 * 上下边缘渐隐遮罩的缓存键，任一影响遮罩几何或羽化比例的参数变更都会触发失效重建。
 */
internal data class LyricEdgeMaskKey(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val featherPx: Float,
)

/**
 * 上下边缘遮罩缓存，避免在每帧 onDraw 中重复分配 LinearGradient 与停靠点数组。
 */
internal class LyricEdgeMaskCache<T> {
    private var cachedKey: LyricEdgeMaskKey? = null
    private var cachedMask: T? = null

    /** 记录遮罩重建次数，用于单元测试与回归核验。 */
    var rebuildCount: Int = 0
        private set

    fun getOrCreate(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        featherPx: Float,
        factory: (heightPx: Int, featherPx: Float) -> T,
    ): T? {
        if (widthPx <= 0 || heightPx <= 0 || featherPx <= 0f) {
            return null
        }
        val currentKey = cachedKey
        val currentMask = cachedMask
        if (currentKey != null &&
            currentMask != null &&
            currentKey.widthPx == widthPx &&
            currentKey.heightPx == heightPx &&
            currentKey.density == density &&
            currentKey.featherPx == featherPx
        ) {
            return currentMask
        }
        val rebuilt = factory(heightPx, featherPx)
        cachedKey = LyricEdgeMaskKey(widthPx, heightPx, density, featherPx)
        cachedMask = rebuilt
        rebuildCount++
        return rebuilt
    }

    fun invalidate() {
        cachedKey = null
        cachedMask = null
    }
}
