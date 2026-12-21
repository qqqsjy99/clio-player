package btm.m.auraplayer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.ColorExtractionMode
import dev.pascal.oneuikit.MonetTones
import dev.pascal.oneuikit.fixedOneUiTones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.max
import kotlin.math.min

class RockGrayThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    private fun contrast(a: Int, b: Int): Float = contrast(Color(a), Color(b))

    private fun channelSpread(color: Color): Int {
        val argb = color.toArgb()
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    private fun channelSpread(color: Int): Int = channelSpread(Color(color))

    private fun assertMiuixNeutralsUnchanged(base: Colors, rock: Colors) {
        assertEquals(base.error, rock.error)
        assertEquals(base.onError, rock.onError)
        assertEquals(base.errorContainer, rock.errorContainer)
        assertEquals(base.onErrorContainer, rock.onErrorContainer)
        assertEquals(base.secondary, rock.secondary)
        assertEquals(base.onSecondary, rock.onSecondary)
        assertEquals(base.secondaryVariant, rock.secondaryVariant)
        assertEquals(base.onSecondaryVariant, rock.onSecondaryVariant)
        assertEquals(base.disabledSecondary, rock.disabledSecondary)
        assertEquals(base.disabledOnSecondary, rock.disabledOnSecondary)
        assertEquals(base.disabledSecondaryVariant, rock.disabledSecondaryVariant)
        assertEquals(base.disabledOnSecondaryVariant, rock.disabledOnSecondaryVariant)
        assertEquals(base.secondaryContainer, rock.secondaryContainer)
        assertEquals(base.onSecondaryContainer, rock.onSecondaryContainer)
        assertEquals(base.secondaryContainerVariant, rock.secondaryContainerVariant)
        assertEquals(base.onSecondaryContainerVariant, rock.onSecondaryContainerVariant)
        assertEquals(base.background, rock.background)
        assertEquals(base.onBackground, rock.onBackground)
        assertEquals(base.onBackgroundVariant, rock.onBackgroundVariant)
        assertEquals(base.surface, rock.surface)
        assertEquals(base.onSurface, rock.onSurface)
        assertEquals(base.surfaceVariant, rock.surfaceVariant)
        assertEquals(base.onSurfaceSecondary, rock.onSurfaceSecondary)
        assertEquals(base.onSurfaceVariantSummary, rock.onSurfaceVariantSummary)
        assertEquals(base.onSurfaceVariantActions, rock.onSurfaceVariantActions)
        assertEquals(base.disabledOnSurface, rock.disabledOnSurface)
        assertEquals(base.surfaceContainer, rock.surfaceContainer)
        assertEquals(base.onSurfaceContainer, rock.onSurfaceContainer)
        assertEquals(base.onSurfaceContainerVariant, rock.onSurfaceContainerVariant)
        assertEquals(base.surfaceContainerHigh, rock.surfaceContainerHigh)
        assertEquals(base.onSurfaceContainerHigh, rock.onSurfaceContainerHigh)
        assertEquals(base.surfaceContainerHighest, rock.surfaceContainerHighest)
        assertEquals(base.onSurfaceContainerHighest, rock.onSurfaceContainerHighest)
        assertEquals(base.outline, rock.outline)
        assertEquals(base.dividerLine, rock.dividerLine)
        assertEquals(base.windowDimming, rock.windowDimming)
        assertEquals(base.sliderBackground, rock.sliderBackground)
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
    fun lightHyperKeepsOriginalWhiteBackgroundAndAllNeutralTokens() {
        val base = lightColorScheme()
        val rock = rockGrayMiuixColors(dark = false)

        // 修改前浅色页面底色是纯白，不能被换成 #F7F7F7 等偏灰底色。
        assertEquals(Color(0xFFFFFFFF.toInt()), base.background)
        assertEquals(Color(0xFFFFFFFF.toInt()), rock.background)
        assertEquals(base.surface, rock.surface)
        assertEquals(Color(0xFFFFFFFF.toInt()), rock.surfaceContainer)

        assertMiuixNeutralsUnchanged(base, rock)

        // 只有原本蓝色的主色/强调色 token 被替换成中性岩灰。
        assertEquals(Color(ROCK_GRAY_LIGHT_PRIMARY), rock.primary)
        assertNotEquals(base.primary, rock.primary)
        assertTrue(channelSpread(rock.primary) <= 16)
        assertTrue(channelSpread(rock.primaryVariant) <= 16)
        assertTrue(channelSpread(rock.primaryContainer) <= 16)
        assertTrue(channelSpread(rock.tertiaryContainer) <= 16)
        assertTrue(channelSpread(rock.onTertiaryContainer) <= 16)
        assertTrue(channelSpread(rock.sliderKeyPointForeground) <= 16)

        assertTrue(contrast(rock.primary, Color(0xFFFFFFFF.toInt())) >= 4.5f)
        assertTrue(contrast(rock.primary, Color(0xFFF7F7F7.toInt())) >= 4.5f)
        assertTrue(contrast(rock.onPrimaryContainer, rock.primaryContainer) >= 4.5f)
        assertTrue(contrast(rock.onTertiaryContainer, rock.tertiaryContainer) >= 4.5f)
    }

    @Test
    fun darkHyperKeepsOriginalDarkSurfacesAndOnlySwapsBlueAccents() {
        val base = darkColorScheme()
        val rock = rockGrayMiuixColors(dark = true)

        assertEquals(base.background, rock.background)
        assertEquals(Color(0xFF242424), rock.background)
        assertEquals(base.surface, rock.surface)
        assertEquals(base.surfaceContainer, rock.surfaceContainer)
        assertMiuixNeutralsUnchanged(base, rock)

        assertEquals(Color(ROCK_GRAY_DARK_PRIMARY), rock.primary)
        assertNotEquals(base.primary, rock.primary)
        assertTrue(channelSpread(rock.primary) <= 16)
        assertTrue(channelSpread(rock.primaryVariant) <= 16)
        assertTrue(channelSpread(rock.primaryContainer) <= 16)
        assertTrue(channelSpread(rock.onTertiaryContainer) <= 16)
        assertTrue(channelSpread(rock.sliderKeyPointForeground) <= 16)

        assertTrue(contrast(rock.primary, rock.background) >= 4.5f)
        assertTrue(contrast(rock.primary, rock.surface) >= 4.5f)
        assertTrue(contrast(rock.onPrimary, rock.primary) >= 4.5f)
        assertTrue(contrast(rock.onPrimaryContainer, rock.primaryContainer) >= 4.5f)
        assertTrue(contrast(rock.onTertiaryContainer, rock.tertiaryContainer) >= 4.5f)
    }

    @Test
    fun lightOneUiKeepsOriginalFixedNeutralsAndOnlySwapsBlueAccents() {
        val base = fixedOneUiTones(dark = false)
        val rock = rockGrayOneUiTones(dark = false)

        assertEquals(0xFFF2F2F2.toInt(), base.background)
        assertEquals(0xFFFFFFFF.toInt(), base.card)
        assertEquals(0xFFF7F7F7.toInt(), base.cardAlt)
        assertEquals(0xFF101010.toInt(), base.text)
        assertEquals(0xFF6E6E6E.toInt(), base.subText)
        assertEquals(0xFFEDEDED.toInt(), base.divider)
        assertEquals(0xFFE6E6E6.toInt(), base.track)
        assertEquals(0xFFE9E9E9.toInt(), base.segmentTrack)
        assertEquals(0xFFFFFFFF.toInt(), base.segmentThumb)

        assertEquals(base.background, rock.background)
        assertEquals(base.card, rock.card)
        assertEquals(base.cardAlt, rock.cardAlt)
        assertEquals(base.text, rock.text)
        assertEquals(base.subText, rock.subText)
        assertEquals(base.divider, rock.divider)
        assertEquals(base.track, rock.track)
        assertEquals(base.segmentTrack, rock.segmentTrack)
        assertEquals(base.segmentThumb, rock.segmentThumb)

        assertEquals(ROCK_GRAY_LIGHT_PRIMARY, rock.accent)
        assertEquals(ROCK_GRAY_LIGHT_PRIMARY_DEEP, rock.accentDeep)
        assertNotEquals(base.accent, rock.accent)
        assertNotEquals(base.accentDeep, rock.accentDeep)
        assertTrue(channelSpread(rock.accent) <= 16)
        assertTrue(channelSpread(rock.accentDeep) <= 16)
        assertTrue(channelSpread(rock.chip) <= 16)
        assertTrue(channelSpread(rock.onChip) <= 16)

        assertTrue(contrast(rock.accentDeep, 0xFFFFFFFF.toInt()) >= 4.5f)
        assertTrue(contrast(rock.accentDeep, rock.background) >= 4.5f)
        assertTrue(contrast(rock.onChip, rock.chip) >= 4.5f)
        assertTrue(contrast(rock.onAccent, rock.accentDeep) >= 4.5f)
    }

    @Test
    fun darkOneUiKeepsOriginalFixedNeutralsAndOnlySwapsBlueAccents() {
        val base = fixedOneUiTones(dark = true)
        val rock = rockGrayOneUiTones(dark = true)

        assertEquals(0xFF000000.toInt(), base.background)
        assertEquals(0xFF1B1B1B.toInt(), base.card)
        assertEquals(0xFF242424.toInt(), base.cardAlt)
        assertEquals(0xFFF2F2F2.toInt(), base.text)
        assertEquals(0xFF9A9A9A.toInt(), base.subText)
        assertEquals(0xFF2A2A2A.toInt(), base.divider)
        assertEquals(0xFF2E2E2E.toInt(), base.track)
        assertEquals(0xFF292929.toInt(), base.segmentTrack)
        assertEquals(0xFF3C3C3C.toInt(), base.segmentThumb)

        assertEquals(base.background, rock.background)
        assertEquals(base.card, rock.card)
        assertEquals(base.cardAlt, rock.cardAlt)
        assertEquals(base.text, rock.text)
        assertEquals(base.subText, rock.subText)
        assertEquals(base.divider, rock.divider)
        assertEquals(base.track, rock.track)
        assertEquals(base.segmentTrack, rock.segmentTrack)
        assertEquals(base.segmentThumb, rock.segmentThumb)

        assertEquals(ROCK_GRAY_DARK_PRIMARY, rock.accent)
        assertEquals(ROCK_GRAY_DARK_PRIMARY_DEEP, rock.accentDeep)
        assertNotEquals(base.accent, rock.accent)
        assertNotEquals(base.accentDeep, rock.accentDeep)
        assertTrue(channelSpread(rock.accent) <= 16)
        assertTrue(channelSpread(rock.accentDeep) <= 16)
        assertTrue(channelSpread(rock.chip) <= 16)
        assertTrue(channelSpread(rock.onChip) <= 16)

        assertTrue(contrast(rock.accentDeep, rock.card) >= 4.5f)
        assertTrue(contrast(rock.accentDeep, rock.background) >= 4.5f)
        assertTrue(contrast(rock.onChip, rock.chip) >= 4.5f)
        assertTrue(contrast(rock.onAccent, rock.accent) >= 4.5f)
    }
}
