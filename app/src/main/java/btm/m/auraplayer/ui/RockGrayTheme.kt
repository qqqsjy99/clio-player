// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.ui.graphics.Color
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.ColorExtractionMode
import dev.pascal.oneuikit.MonetTones
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * 手机版（craft）关闭取色模式时的默认「岩灰」基础配色：
 * 白色系背景 + 中性沉稳的岩灰主色/强调色。
 *
 * 车机版（[BuildConfig.CLIO_CAR_EDITION]）保持原有蓝/紫默认配色不变；动态取色（Oklab / Monet）
 * 与颜色主题预设也不走这里。
 */
internal const val ROCK_GRAY_LIGHT_PRIMARY: Int = 0xFF666C73.toInt()
internal const val ROCK_GRAY_LIGHT_PRIMARY_DEEP: Int = 0xFF555B62.toInt()
internal const val ROCK_GRAY_LIGHT_BACKGROUND: Int = 0xFFF7F7F7.toInt()
internal const val ROCK_GRAY_LIGHT_CARD: Int = 0xFFFFFFFF.toInt()
internal const val ROCK_GRAY_LIGHT_TEXT: Int = 0xFF17191C.toInt()
internal const val ROCK_GRAY_LIGHT_SUBTEXT: Int = 0xFF62676D.toInt()

internal const val ROCK_GRAY_DARK_PRIMARY: Int = 0xFFB5BCC4.toInt()
internal const val ROCK_GRAY_DARK_PRIMARY_DEEP: Int = 0xFFC5CBD2.toInt()
internal const val ROCK_GRAY_DARK_BACKGROUND: Int = 0xFF0F1012.toInt()
internal const val ROCK_GRAY_DARK_CARD: Int = 0xFF1A1C1F.toInt()
internal const val ROCK_GRAY_DARK_TEXT: Int = 0xFFECEEF0.toInt()
internal const val ROCK_GRAY_DARK_SUBTEXT: Int = 0xFFAEB4BB.toInt()

/** 播放页在关闭取色模式时用于生成中性岩灰色调的 CorePalette 种子。 */
internal const val ROCK_GRAY_PLAYER_SEED: Int = ROCK_GRAY_LIGHT_PRIMARY

/** 仅手机版关闭取色模式（[ColorExtractionMode.OFF]）使用岩灰基础配色。 */
internal fun ColorExtractionMode.usesMobileRockGrayTheme(): Boolean =
    this == ColorExtractionMode.OFF && !BuildConfig.CLIO_CAR_EDITION

/** [AuraColorStyle] 版本：保持与 [ColorExtractionMode.usesMobileRockGrayTheme] 一致。 */
internal fun AuraColorStyle.usesMobileRockGrayTheme(): Boolean = mode.usesMobileRockGrayTheme()

/** Hyper 风格（miuix Colors）的岩灰语义色板。 */
internal fun rockGrayMiuixColors(dark: Boolean): Colors {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return if (dark) base.copy(
        primary = Color(ROCK_GRAY_DARK_PRIMARY),
        onPrimary = Color(0xFF1D2125),
        primaryVariant = Color(0xFF3A4047),
        onPrimaryVariant = Color(0xFFDCE1E7),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        disabledPrimary = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.12f),
        disabledOnPrimary = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.38f),
        disabledPrimaryButton = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.12f),
        disabledOnPrimaryButton = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.38f),
        disabledPrimarySlider = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.38f),
        primaryContainer = Color(0xFF3A4047),
        onPrimaryContainer = Color(0xFFDCE1E7),
        secondary = Color(0xFFA9B0B8),
        onSecondary = Color(0xFF1E2226),
        secondaryVariant = Color(0xFF3A4047),
        onSecondaryVariant = Color(0xFFD7DCE2),
        disabledSecondary = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.12f),
        disabledOnSecondary = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.38f),
        disabledSecondaryVariant = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.12f),
        disabledOnSecondaryVariant = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.38f),
        secondaryContainer = Color(0xFF3A4047),
        onSecondaryContainer = Color(0xFFD7DCE2),
        secondaryContainerVariant = Color(0xFF3A4047),
        onSecondaryContainerVariant = Color(0xFFD7DCE2),
        tertiaryContainer = Color(0xFF40464D),
        onTertiaryContainer = Color(0xFFDCE1E7),
        tertiaryContainerVariant = Color(0xFF40464D),
        background = Color(ROCK_GRAY_DARK_BACKGROUND),
        onBackground = Color(ROCK_GRAY_DARK_TEXT),
        onBackgroundVariant = Color(ROCK_GRAY_DARK_SUBTEXT),
        surface = Color(ROCK_GRAY_DARK_BACKGROUND),
        onSurface = Color(ROCK_GRAY_DARK_TEXT),
        surfaceVariant = Color(0xFF24272B),
        onSurfaceSecondary = Color(ROCK_GRAY_DARK_SUBTEXT),
        onSurfaceVariantSummary = Color(ROCK_GRAY_DARK_SUBTEXT),
        onSurfaceVariantActions = Color(ROCK_GRAY_DARK_SUBTEXT),
        disabledOnSurface = Color(ROCK_GRAY_DARK_TEXT).copy(alpha = 0.38f),
        surfaceContainer = Color(ROCK_GRAY_DARK_CARD),
        onSurfaceContainer = Color(ROCK_GRAY_DARK_TEXT),
        onSurfaceContainerVariant = Color(ROCK_GRAY_DARK_SUBTEXT),
        surfaceContainerHigh = Color(0xFF24272B),
        onSurfaceContainerHigh = Color(ROCK_GRAY_DARK_TEXT),
        surfaceContainerHighest = Color(0xFF2E3237),
        onSurfaceContainerHighest = Color(ROCK_GRAY_DARK_TEXT),
        outline = Color(0xFF8A9098),
        dividerLine = Color(0xFF2C3035),
        sliderKeyPoint = Color(ROCK_GRAY_DARK_PRIMARY).copy(alpha = 0.35f),
        sliderKeyPointForeground = Color(ROCK_GRAY_DARK_PRIMARY),
        sliderBackground = Color(0xFF3A4047),
    ) else base.copy(
        primary = Color(ROCK_GRAY_LIGHT_PRIMARY),
        onPrimary = Color(0xFFFFFFFF),
        primaryVariant = Color(0xFFE4E7EA),
        onPrimaryVariant = Color(0xFF2B3035),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        disabledPrimary = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.12f),
        disabledOnPrimary = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.38f),
        disabledPrimaryButton = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.12f),
        disabledOnPrimaryButton = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.38f),
        disabledPrimarySlider = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.38f),
        primaryContainer = Color(0xFFE4E7EA),
        onPrimaryContainer = Color(0xFF2B3035),
        secondary = Color(0xFF767C83),
        onSecondary = Color(0xFFFFFFFF),
        secondaryVariant = Color(0xFFE8EAED),
        onSecondaryVariant = Color(0xFF2F3439),
        disabledSecondary = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.12f),
        disabledOnSecondary = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.38f),
        disabledSecondaryVariant = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.12f),
        disabledOnSecondaryVariant = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.38f),
        secondaryContainer = Color(0xFFE8EAED),
        onSecondaryContainer = Color(0xFF2F3439),
        secondaryContainerVariant = Color(0xFFE8EAED),
        onSecondaryContainerVariant = Color(0xFF2F3439),
        tertiaryContainer = Color(0xFFE3E5E8),
        onTertiaryContainer = Color(0xFF2C3035),
        tertiaryContainerVariant = Color(0xFFE3E5E8),
        background = Color(ROCK_GRAY_LIGHT_BACKGROUND),
        onBackground = Color(ROCK_GRAY_LIGHT_TEXT),
        onBackgroundVariant = Color(ROCK_GRAY_LIGHT_SUBTEXT),
        surface = Color(ROCK_GRAY_LIGHT_BACKGROUND),
        onSurface = Color(ROCK_GRAY_LIGHT_TEXT),
        surfaceVariant = Color(0xFFECEEF0),
        onSurfaceSecondary = Color(ROCK_GRAY_LIGHT_SUBTEXT),
        onSurfaceVariantSummary = Color(ROCK_GRAY_LIGHT_SUBTEXT),
        onSurfaceVariantActions = Color(ROCK_GRAY_LIGHT_SUBTEXT),
        disabledOnSurface = Color(ROCK_GRAY_LIGHT_TEXT).copy(alpha = 0.38f),
        surfaceContainer = Color(ROCK_GRAY_LIGHT_CARD),
        onSurfaceContainer = Color(ROCK_GRAY_LIGHT_TEXT),
        onSurfaceContainerVariant = Color(ROCK_GRAY_LIGHT_SUBTEXT),
        surfaceContainerHigh = Color(0xFFF0F2F4),
        onSurfaceContainerHigh = Color(ROCK_GRAY_LIGHT_TEXT),
        surfaceContainerHighest = Color(0xFFE6E8EA),
        onSurfaceContainerHighest = Color(ROCK_GRAY_LIGHT_TEXT),
        outline = Color(0xFF74797F),
        dividerLine = Color(0xFFE3E5E8),
        sliderKeyPoint = Color(ROCK_GRAY_LIGHT_PRIMARY).copy(alpha = 0.35f),
        sliderKeyPointForeground = Color(ROCK_GRAY_LIGHT_PRIMARY),
        sliderBackground = Color(0xFFE3E6E9),
    )
}

/** Material 风格（[AuraExpressiveScheme]）的岩灰语义色板。 */
internal fun rockGrayExpressiveScheme(dark: Boolean): AuraExpressiveScheme = if (dark) {
    AuraExpressiveScheme(
        dark = true,
        surface = Color(ROCK_GRAY_DARK_BACKGROUND),
        surfaceContainerLowest = Color(0xFF0A0B0C),
        surfaceContainerLow = Color(0xFF16181B),
        surfaceContainer = Color(ROCK_GRAY_DARK_CARD),
        surfaceContainerHigh = Color(0xFF24272B),
        surfaceContainerHighest = Color(0xFF2E3237),
        onSurface = Color(ROCK_GRAY_DARK_TEXT),
        onSurfaceVariant = Color(ROCK_GRAY_DARK_SUBTEXT),
        primary = Color(ROCK_GRAY_DARK_PRIMARY),
        onPrimary = Color(0xFF1D2125),
        primaryContainer = Color(0xFF3A4047),
        onPrimaryContainer = Color(0xFFDCE1E7),
        secondary = Color(0xFFA9B0B8),
        onSecondary = Color(0xFF1E2226),
        secondaryContainer = Color(0xFF3A4047),
        onSecondaryContainer = Color(0xFFD7DCE2),
        tertiary = Color(0xFFAEB5BC),
        onTertiary = Color(0xFF23272B),
        tertiaryContainer = Color(0xFF40464D),
        onTertiaryContainer = Color(0xFFDCE1E7),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF8A9098),
        outlineVariant = Color(0xFF3B4046),
    )
} else {
    AuraExpressiveScheme(
        dark = false,
        surface = Color(ROCK_GRAY_LIGHT_BACKGROUND),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF2F3F4),
        surfaceContainer = Color(ROCK_GRAY_LIGHT_CARD),
        surfaceContainerHigh = Color(0xFFF0F2F4),
        surfaceContainerHighest = Color(0xFFE6E8EA),
        onSurface = Color(ROCK_GRAY_LIGHT_TEXT),
        onSurfaceVariant = Color(ROCK_GRAY_LIGHT_SUBTEXT),
        primary = Color(ROCK_GRAY_LIGHT_PRIMARY),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE4E7EA),
        onPrimaryContainer = Color(0xFF2B3035),
        secondary = Color(0xFF767C83),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE8EAED),
        onSecondaryContainer = Color(0xFF2F3439),
        tertiary = Color(0xFF6F757C),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE3E5E8),
        onTertiaryContainer = Color(0xFF2C3035),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF74797F),
        outlineVariant = Color(0xFFD9DCE0),
    )
}

/** One UI 风格（[MonetTones]）的岩灰语义色板。 */
internal fun rockGrayOneUiTones(dark: Boolean): MonetTones = if (dark) MonetTones(
    background = ROCK_GRAY_DARK_BACKGROUND,
    card = ROCK_GRAY_DARK_CARD,
    cardAlt = 0xFF23262A.toInt(),
    text = ROCK_GRAY_DARK_TEXT,
    subText = ROCK_GRAY_DARK_SUBTEXT,
    divider = 0xFF2C3035.toInt(),
    accent = ROCK_GRAY_DARK_PRIMARY,
    accentDeep = ROCK_GRAY_DARK_PRIMARY_DEEP,
    onAccent = 0xFF17191C.toInt(),
    chip = 0xFF30353B.toInt(),
    onChip = 0xFFD6DBE0.toInt(),
    track = 0xFF2D3136.toInt(),
    segmentTrack = 0xFF202327.toInt(),
    segmentThumb = 0xFF3A3F45.toInt(),
) else MonetTones(
    background = ROCK_GRAY_LIGHT_BACKGROUND,
    card = ROCK_GRAY_LIGHT_CARD,
    cardAlt = 0xFFF0F2F4.toInt(),
    text = ROCK_GRAY_LIGHT_TEXT,
    subText = ROCK_GRAY_LIGHT_SUBTEXT,
    divider = 0xFFE3E5E8.toInt(),
    accent = 0xFF6B7178.toInt(),
    accentDeep = ROCK_GRAY_LIGHT_PRIMARY_DEEP,
    onAccent = 0xFFFFFFFF.toInt(),
    chip = 0xFFE5E8EB.toInt(),
    onChip = 0xFF33383D.toInt(),
    track = 0xFFDFE2E5.toInt(),
    segmentTrack = 0xFFEAECEF.toInt(),
    segmentThumb = 0xFFFFFFFF.toInt(),
)
