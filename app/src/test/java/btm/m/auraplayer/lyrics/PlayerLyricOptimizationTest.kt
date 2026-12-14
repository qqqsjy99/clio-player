package btm.m.auraplayer.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLyricOptimizationTest {

    private fun line(text: String, start: Int, end: Int = start + 1000, opposite: Boolean = false) =
        LyricLine(text, null, start, end, opposite, null, null, null)

    @Test
    fun activeLineLookupMatchesIndexOfLastAcrossEdgeCasesAndDuplicateTimestamps() {
        assertEquals(0, findActiveLyricLineIndex(emptyList(), 0))
        assertEquals(0, findActiveLyricLineIndex(emptyList(), 5000))

        // 包含多行等时起句（双声部/和声）
        val sortedLines = listOf(
            line("Intro", 1000, 2000),
            line("Duet A", 2000, 4000, opposite = false),
            line("Duet B", 2000, 4000, opposite = true),
            line("Duet C", 2000, 4500, opposite = false),
            line("Bridge", 5000, 6000),
            line("Outro", 8000, 10000),
        )
        assertTrue(isLyricLinesSortedByStart(sortedLines))

        val testTimes = listOf(-100, 0, 999, 1000, 1500, 1999, 2000, 2001, 4999, 5000, 7999, 8000, 12000)
        for (ms in testTimes) {
            val expected = sortedLines.indexOfLast { it.start <= ms }.coerceAtLeast(0)
            val actual = findActiveLyricLineIndex(sortedLines, ms, sortedByStart = true)
            assertEquals("Mismatch at ms=$ms", expected, actual)
        }
        // 等时起句 2000ms 必须返回最后一个 2000ms 元素的下标 3
        assertEquals(3, findActiveLyricLineIndex(sortedLines, 2000, sortedByStart = true))
    }

    @Test
    fun unsortedLyricInputSafelyFallsBackToLinearSearch() {
        val unsorted = listOf(
            line("A", 1000),
            line("B", 5000),
            line("C", 3000),
            line("D", 7000),
        )
        assertFalse(isLyricLinesSortedByStart(unsorted))
        val sortedFlag = isLyricLinesSortedByStart(unsorted)

        for (ms in listOf(0, 1000, 2500, 3000, 4500, 5000, 6000, 7000, 9000)) {
            val expected = unsorted.indexOfLast { it.start <= ms }.coerceAtLeast(0)
            val actual = findActiveLyricLineIndex(unsorted, ms, sortedByStart = sortedFlag)
            assertEquals("Unsorted fallback mismatch at ms=$ms", expected, actual)
        }
    }

    @Test
    fun edgeMaskCacheReusesWithinSameParamsAndRebuildsOnParamOrSizeChange() {
        val cache = LyricEdgeMaskCache<String>()
        assertNull(cache.getOrCreate(0, 1000, 3f, 78f) { h, f -> "$h:$f" })
        assertNull(cache.getOrCreate(1000, 0, 3f, 78f) { h, f -> "$h:$f" })
        assertNull(cache.getOrCreate(1000, 1000, 3f, 0f) { h, f -> "$h:$f" })
        assertEquals(0, cache.rebuildCount)

        val first = cache.getOrCreate(1272, 2000, 3f, 78f) { h, f -> "grad:$h:$f" }
        assertEquals("grad:2000:78.0", first)
        assertEquals(1, cache.rebuildCount)

        // 连续 1000 帧相同参数必须复用同一实例，0 次重建
        repeat(1000) {
            val reused = cache.getOrCreate(1272, 2000, 3f, 78f) { h, f -> "grad:$h:$f" }
            assertSame(first, reused)
        }
        assertEquals(1, cache.rebuildCount)

        // 高度变化（如横竖屏旋转）
        cache.getOrCreate(1272, 1000, 3f, 78f) { h, f -> "grad:$h:$f" }
        assertEquals(2, cache.rebuildCount)

        // 宽度变化
        cache.getOrCreate(2772, 1000, 3f, 78f) { h, f -> "grad:$h:$f" }
        assertEquals(3, cache.rebuildCount)

        // 密度变化
        cache.getOrCreate(2772, 1000, 3.5f, 78f) { h, f -> "grad:$h:$f" }
        assertEquals(4, cache.rebuildCount)

        // 羽化尺寸变化
        cache.getOrCreate(2772, 1000, 3.5f, 91f) { h, f -> "grad:$h:$f" }
        assertEquals(5, cache.rebuildCount)

        // 显式失效
        cache.invalidate()
        cache.getOrCreate(2772, 1000, 3.5f, 91f) { h, f -> "grad:$h:$f" }
        assertEquals(6, cache.rebuildCount)
    }

    @Test
    fun benchmarkTwoThousandLyricLinesLookupAndEdgeMaskAcross3600Frames() {
        val lines = List(2_000) { i ->
            val start = (i / 2) * 300 // 包含成对等时起句
            line("Lyric line $i", start, start + 280, opposite = i % 2 == 1)
        }
        val sorted = isLyricLinesSortedByStart(lines)
        assertTrue(sorted)

        val frames = 3_600
        val legacyStart = System.nanoTime()
        var legacySum = 0
        for (frame in 0 until frames) {
            val ms = frame * 80
            legacySum += lines.indexOfLast { it.start <= ms }.coerceAtLeast(0)
        }
        val legacyLookupMs = (System.nanoTime() - legacyStart) / 1_000_000.0

        val optStart = System.nanoTime()
        var optSum = 0
        for (frame in 0 until frames) {
            val ms = frame * 80
            optSum += findActiveLyricLineIndex(lines, ms, sorted)
        }
        val optLookupMs = (System.nanoTime() - optStart) / 1_000_000.0
        assertEquals(legacySum, optSum)

        val maskCache = LyricEdgeMaskCache<FloatArray>()
        var legacyMaskAllocations = 0
        repeat(frames) {
            legacyMaskAllocations++
            maskCache.getOrCreate(1272, 2000, 3f, 78f) { h, f ->
                floatArrayOf(0f, f / h, 1f - f / h, 1f)
            }
        }
        println(
            "BENCH_LYRICS_2000x3600: lookupLegacyMs=${"%.2f".format(legacyLookupMs)} lookupOptMs=${"%.2f".format(optLookupMs)} | " +
                "maskLegacyAllocs=$legacyMaskAllocations maskOptRebuilds=${maskCache.rebuildCount}",
        )
        assertEquals(1, maskCache.rebuildCount)
    }
}
