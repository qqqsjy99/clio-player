package btm.m.auraplayer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.ColorExtractionMode
import dev.pascal.oneuikit.MonetTones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class RockGrayThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    private fun contrast(a: Int, b: Int): Float = contrast(Color(a), Color(b))

    private fun channelSpread(color: Int): Int {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    @Test
    fun onlyPhoneOffModeUsesRockGray() {
        assumeFalse(BuildConfig.CLIO_CAR_EDITION)
        assertTrue(ColorExtractionMode.OFF.usesMobileRockGrayTheme())
        assertFalse(ColorExtractionMode.MONET.usesMobileRockGrayTheme())
        assertFalse(ColorExtractionMode.OKLAB.usesMobileRockGrayTheme())

        val offStyle = AuraColorStyle(mode = ColorExtractionMode.OFF)
        assertTrue(offStyle.usesMobileRockGrayTheme())
        assertFalse(AuraColorStyle(mode = ColorExtractionMode.MONET).usesMobileRockGrayTheme())
        assertFalse(AuraColorStyle(mode = ColorExtractionMode.OKLAB).usesMobileRockGrayTheme())
    }

    @Test
    fun lightRockGrayIsWhiteBackgroundWithNeutralGrayPrimary() {
        assertEquals(0xFFF7F7F7.toInt(), ROCK_GRAY_LIGHT_BACKGROUND)
        assertEquals(0xFFFFFFFF.toInt(), ROCK_GRAY_LIGHT_CARD)
        assertTrue(channelSpread(ROCK_GRAY_LIGHT_PRIMARY) <= 16)
        assertTrue(channelSpread(ROCK_GRAY_LIGHT_PRIMARY_DEEP) <= 16)
        assertTrue(Color(ROCK_GRAY_LIGHT_BACKGROUND).luminance() > 0.90f)
        assertTrue(Color(ROCK_GRAY_LIGHT_PRIMARY).luminance() < Color(ROCK_GRAY_LIGHT_BACKGROUND).luminance())

        assertTrue(contrast(ROCK_GRAY_LIGHT_PRIMARY, 0xFFFFFFFF.toInt()) >= 4.5f)
        assertTrue(contrast(ROCK_GRAY_LIGHT_PRIMARY, ROCK_GRAY_LIGHT_BACKGROUND) >= 4.5f)
        assertTrue(contrast(ROCK_GRAY_LIGHT_TEXT, ROCK_GRAY_LIGHT_BACKGROUND) >= 7f)
        assertTrue(contrast(ROCK_GRAY_LIGHT_SUBTEXT, ROCK_GRAY_LIGHT_BACKGROUND) >= 4.5f)

        val scheme = rockGrayExpressiveScheme(dark = false)
        assertEquals(Color(ROCK_GRAY_LIGHT_BACKGROUND), scheme.surface)
        assertEquals(Color(ROCK_GRAY_LIGHT_CARD), scheme.surfaceContainer)
        assertEquals(Color(ROCK_GRAY_LIGHT_PRIMARY), scheme.primary)
    }

    @Test
    fun darkRockGrayUsesLightNeutralAccentOnDarkBackground() {
        assertTrue(channelSpread(ROCK_GRAY_DARK_PRIMARY) <= 16)
        assertTrue(Color(ROCK_GRAY_DARK_BACKGROUND).luminance() < 0.05f)
        assertTrue(Color(ROCK_GRAY_DARK_PRIMARY).luminance() > 0.35f)
        assertTrue(contrast(ROCK_GRAY_DARK_PRIMARY, ROCK_GRAY_DARK_BACKGROUND) >= 4.5f)
        assertTrue(contrast(ROCK_GRAY_DARK_PRIMARY, ROCK_GRAY_DARK_CARD) >= 4.5f)
        assertTrue(contrast(ROCK_GRAY_DARK_TEXT, ROCK_GRAY_DARK_BACKGROUND) >= 7f)
        assertTrue(contrast(ROCK_GRAY_DARK_SUBTEXT, ROCK_GRAY_DARK_BACKGROUND) >= 4.5f)

        val scheme = rockGrayExpressiveScheme(dark = true)
        assertEquals(Color(ROCK_GRAY_DARK_BACKGROUND), scheme.surface)
        assertEquals(Color(ROCK_GRAY_DARK_CARD), scheme.surfaceContainer)
        assertEquals(Color(ROCK_GRAY_DARK_PRIMARY), scheme.primary)
        assertTrue(contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5f)
    }

    @Test
    fun heavyOneUiRockGrayTonesStayNeutralAndReadable() {
        val light = rockGrayOneUiTones(dark = false)
        assertTrue(channelSpread(light.accent) <= 16)
        assertTrue(channelSpread(light.accentDeep) <= 16)
        assertTrue(MonetTones.luma(light.card) > MonetTones.luma(light.background))
        assertTrue(contrast(light.accentDeep, light.card) >= 4.5f)
        assertTrue(contrast(light.accentDeep, light.background) >= 4.5f)
        assertTrue(contrast(light.text, light.background) >= 7f)
        assertTrue(contrast(light.subText, light.background) >= 4.5f)
        assertTrue(contrast(light.onChip, light.chip) >= 4.5f)

        val dark = rockGrayOneUiTones(dark = true)
        assertTrue(channelSpread(dark.accent) <= 16)
        assertTrue(channelSpread(dark.accentDeep) <= 16)
        assertTrue(MonetTones.luma(dark.card) > MonetTones.luma(dark.background))
        assertTrue(contrast(dark.accentDeep, dark.card) >= 4.5f)
        assertTrue(contrast(dark.accentDeep, dark.background) >= 4.5f)
        assertTrue(contrast(dark.text, dark.background) >= 7f)
        assertTrue(contrast(dark.subText, dark.background) >= 4.5f)
        assertTrue(contrast(dark.onChip, dark.chip) >= 4.5f)
    }
}
