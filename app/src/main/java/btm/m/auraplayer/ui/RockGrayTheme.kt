// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.ui.graphics.Color
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.ColorExtractionMode
import dev.pascal.oneuikit.MonetTones
import dev.pascal.oneuikit.fixedOneUiTones
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * 手机版（craft）关闭取色模式时的「岩灰」强调色。
 *
 * 只替换原来蓝色系的主色/强调色及其彩色容器 token；页面背景（原纯白）、卡片、中性面、
 * 文字、描边、分隔线与深色背景等全部保持修改前原值。
 *
 * 车机版（[BuildConfig.CLIO_CAR_EDITION]）保持原有蓝色默认配色不变；动态取色（Oklab / Monet）
 * 与颜色主题预设也不走这里。
 */
internal const val ROCK_GRAY_LIGHT_PRIMARY: Int = 0xFF666C73.toInt()
internal const val ROCK_GRAY_LIGHT_PRIMARY_DEEP: Int = 0xFF555B62.toInt()
internal const val ROCK_GRAY_LIGHT_CONTAINER: Int = 0xFFE4E7EA.toInt()
internal const val ROCK_GRAY_LIGHT_ON_CONTAINER: Int = 0xFF2B3035.toInt()

internal const val ROCK_GRAY_DARK_PRIMARY: Int = 0xFFB5BCC4.toInt()
internal const val ROCK_GRAY_DARK_PRIMARY_DEEP: Int = 0xFFC5CBD2.toInt()
internal const val ROCK_GRAY_DARK_CONTAINER: Int = 0xFF3A4047.toInt()
internal const val ROCK_GRAY_DARK_ON_CONTAINER: Int = 0xFFDCE1E7.toInt()

/** 仅手机版关闭取色模式（[ColorExtractionMode.OFF]）使用岩灰强调色。 */
internal fun ColorExtractionMode.usesMobileRockGrayTheme(): Boolean =
    this == ColorExtractionMode.OFF && !BuildConfig.CLIO_CAR_EDITION

/** [AuraColorStyle] 版本：保持与 [ColorExtractionMode.usesMobileRockGrayTheme] 一致。 */
internal fun AuraColorStyle.usesMobileRockGrayTheme(): Boolean = mode.usesMobileRockGrayTheme()

/**
 * Hyper 风格（miuix Colors）的岩灰强调色色板。
 *
 * 以 miuix 默认浅/深色色板为基底（即修改前 [ColorExtractionMode.OFF] 使用的配色），
 * 仅把原本蓝色的 primary / container / slider 相关 token 替换为岩灰。
 */
internal fun rockGrayMiuixColors(dark: Boolean): Colors {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return if (dark) base.copy(
        primary = Color(ROCK_GRAY_DARK_PRIMARY),
        onPrimary = Color(0xFF1D2125),
        primaryVariant = Color(ROCK_GRAY_DARK_CONTAINER),
        onPrimaryVariant = Color(ROCK_GRAY_DARK_ON_CONTAINER),
        disabledPrimary = Color(0xFF2E3237),
        disabledOnPrimary = Color(0xFF6B7178),
        disabledPrimaryButton = Color(0xFF2E3237),
        disabledOnPrimaryButton = Color(0xFF6B7178),
        disabledPrimarySlider = Color(0xFF454B52),
        primaryContainer = Color(ROCK_GRAY_DARK_CONTAINER),
        onPrimaryContainer = Color(ROCK_GRAY_DARK_ON_CONTAINER),
        tertiaryContainer = Color(0xFF343A41),
        onTertiaryContainer = Color(0xFFC5CBD2),
        tertiaryContainerVariant = Color(0xFF343A41),
        sliderKeyPoint = Color(ROCK_GRAY_DARK_PRIMARY).copy(alpha = 0.35f),
        sliderKeyPointForeground = Color(ROCK_GRAY_DARK_PRIMARY),
    ) else base.copy(
        primary = Color(ROCK_GRAY_LIGHT_PRIMARY),
        onPrimary = Color(0xFFFFFFFF),
        primaryVariant = Color(ROCK_GRAY_LIGHT_PRIMARY_DEEP),
        onPrimaryVariant = Color(0xFFDCE1E7),
        disabledPrimary = Color(0xFFD4D7DB),
        disabledOnPrimary = Color(0xFFF4F5F6),
        disabledPrimaryButton = Color(0xFFD4D7DB),
        disabledOnPrimaryButton = Color(0xFFF4F5F6),
        disabledPrimarySlider = Color(0xFFC3C7CC),
        primaryContainer = Color(ROCK_GRAY_LIGHT_CONTAINER),
        onPrimaryContainer = Color(ROCK_GRAY_LIGHT_ON_CONTAINER),
        tertiaryContainer = Color(0xFFE8EAED),
        onTertiaryContainer = Color(ROCK_GRAY_LIGHT_PRIMARY_DEEP),
        tertiaryContainerVariant = Color(0xFFE8EAED),
        sliderKeyPoint = Color(ROCK_GRAY_LIGHT_PRIMARY).copy(alpha = 0.35f),
        sliderKeyPointForeground = Color(ROCK_GRAY_LIGHT_PRIMARY),
    )
}

/**
 * One UI 风格（[MonetTones]）的岩灰强调色色板。
 *
 * 中性色沿用关闭动态取色时的既有固定配色（[fixedOneUiTones]），仅把原本蓝色的
 * accent / accentDeep / onAccent / chip / onChip 替换为岩灰。
 */
internal fun rockGrayOneUiTones(dark: Boolean): MonetTones {
    val base = fixedOneUiTones(dark)
    return if (dark) MonetTones(
        background = base.background,
        card = base.card,
        cardAlt = base.cardAlt,
        text = base.text,
        subText = base.subText,
        divider = base.divider,
        accent = ROCK_GRAY_DARK_PRIMARY,
        accentDeep = ROCK_GRAY_DARK_PRIMARY_DEEP,
        onAccent = 0xFF1D2125.toInt(),
        chip = ROCK_GRAY_DARK_CONTAINER,
        onChip = ROCK_GRAY_DARK_ON_CONTAINER,
        track = base.track,
        segmentTrack = base.segmentTrack,
        segmentThumb = base.segmentThumb,
    ) else MonetTones(
        background = base.background,
        card = base.card,
        cardAlt = base.cardAlt,
        text = base.text,
        subText = base.subText,
        divider = base.divider,
        accent = ROCK_GRAY_LIGHT_PRIMARY,
        accentDeep = ROCK_GRAY_LIGHT_PRIMARY_DEEP,
        onAccent = 0xFFFFFFFF.toInt(),
        chip = ROCK_GRAY_LIGHT_CONTAINER,
        onChip = 0xFF3F454C.toInt(),
        track = base.track,
        segmentTrack = base.segmentTrack,
        segmentThumb = base.segmentThumb,
    )
}
