package btm.m.auraplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手机版关于页白灰/深岩灰光影背景色板与车机隔离逻辑的单元测试。
 */
class AboutMaterialBackgroundTest {

    private fun paletteLuminances(palette: FloatArray): List<Float> =
        (0 until 4).map { i ->
            val r = palette[i * 4]
            val g = palette[i * 4 + 1]
            val b = palette[i * 4 + 2]
            0.299f * r + 0.587f * g + 0.114f * b
        }

    private fun paletteChannelSpreads(palette: FloatArray): List<Float> =
        (0 until 4).map { i ->
            val r = palette[i * 4]
            val g = palette[i * 4 + 1]
            val b = palette[i * 4 + 2]
            maxOf(r, g, b) - minOf(r, g, b)
        }

    @Test
    fun phoneLightPaletteIsNeutralWhiteGrayWithVisibleLightMotionContrast() {
        val palette = resolveAboutStaticPalette(dark = false, carEdition = false)
        assertEquals(16, palette.size)

        // 每个光斑通道合法且为极低饱和中性白灰色（RGB 差值不超过 0.015，约 <= 4/255），彻底无粉紫蓝偏色。
        palette.forEach { value ->
            assertTrue("通道值越界: $value", value in 0f..1f)
        }
        paletteChannelSpreads(palette).forEachIndexed { idx, spread ->
            assertTrue("浅色光斑 #$idx 存在彩色偏移 spread=$spread", spread <= 0.015f)
        }
        // alpha 保持 1.0，与 shader 归一化一致。
        for (i in 0 until 4) {
            assertEquals(1f, palette[i * 4 + 3], 1e-4f)
        }

        // 保持干净白灰基调同时有足够的明暗光影层次（避免退化成静态纯白或扁平灰底）。
        val lums = paletteLuminances(palette)
        assertTrue("最亮光斑应接近纯净白: ${lums.max()}", lums.max() >= 0.95f)
        assertTrue("最暗浅灰不应发黑显脏: ${lums.min()}", lums.min() in 0.65f..0.78f)
        assertTrue("浅色白灰光影明暗跨度需可感知: ${lums.max() - lums.min()}", lums.max() - lums.min() >= 0.22f)
    }

    @Test
    fun phoneDarkPaletteIsNeutralRockGrayWithVisibleLightMotionContrast() {
        val palette = resolveAboutStaticPalette(dark = true, carEdition = false)
        assertEquals(16, palette.size)

        palette.forEach { value ->
            assertTrue("通道值越界: $value", value in 0f..1f)
        }
        paletteChannelSpreads(palette).forEachIndexed { idx, spread ->
            assertTrue("深色光斑 #$idx 存在粉紫/彩色偏移 spread=$spread", spread <= 0.015f)
        }
        for (i in 0 until 4) {
            assertEquals(0.5f, palette[i * 4 + 3], 1e-4f)
        }

        val lums = paletteLuminances(palette)
        assertTrue("深色最暗光斑应保持曜石深岩灰: ${lums.min()}", lums.min() in 0.06f..0.16f)
        assertTrue("深色最亮光斑应提供微亮银灰光影: ${lums.max()}", lums.max() in 0.30f..0.46f)
        assertTrue("深色光影明暗跨度需可感知: ${lums.max() - lums.min()}", lums.max() - lums.min() >= 0.20f)
    }

    @Test
    fun phoneNeverUsesColoredMonetPaletteWhileCarKeepsExistingBehavior() {
        assertFalse(shouldUseMonetAboutPalette(monetEnabled = false, carEdition = false))
        assertFalse(shouldUseMonetAboutPalette(monetEnabled = true, carEdition = false))

        assertFalse(shouldUseMonetAboutPalette(monetEnabled = false, carEdition = true))
        assertTrue(shouldUseMonetAboutPalette(monetEnabled = true, carEdition = true))

        // 车机版保留既有非中性色板，确认改动仅作用于手机版关于页。
        val carLight = resolveAboutStaticPalette(dark = false, carEdition = true)
        val carDark = resolveAboutStaticPalette(dark = true, carEdition = true)
        assertTrue(paletteChannelSpreads(carLight).max() > 0.20f)
        assertTrue(paletteChannelSpreads(carDark).max() > 0.40f)
    }

    @Test
    fun aboutShaderPointsKeepFourMotionOrbs() {
        assertEquals(12, ABOUT_POINTS.size)
        for (i in 0 until 4) {
            val radius = ABOUT_POINTS[i * 3 + 2]
            assertEquals(1f, radius, 1e-4f)
        }
    }
}
