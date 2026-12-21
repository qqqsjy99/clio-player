// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.ui.DEFAULT_MATERIAL_EXPRESSIVE_SEED
import btm.m.auraplayer.ui.LocalAuraExpressiveScheme
import btm.m.auraplayer.ui.rememberAuraExpressiveScheme
import btm.m.auraplayer.ui.rememberModuleNavigationMaterial
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 钳位液态玻璃折射高度，确保胶囊/正圆中心始终留出安全平区（-sd >= refractionHeight），
 * 永久避免 AGSL gradSdRoundedRect 在水平中线或圆心触发 normalize(0, 0) NaN 1px 亮线伪影。
 */
internal fun safeLiquidLensHeightPx(requestedPx: Float, minDimensionPx: Float, maxRatio: Float = 0.42f): Float {
    if (requestedPx <= 0f || minDimensionPx <= 0f) return 0f
    return minOf(requestedPx, minDimensionPx * maxRatio)
}

/** 按组件最小边比例钳位折射位移，保留边缘通透折射的同时防止紧凑圆形中心畸变。 */
internal fun safeLiquidLensAmountPx(requestedPx: Float, minDimensionPx: Float, maxRatio: Float = 0.44f): Float {
    if (requestedPx <= 0f || minDimensionPx <= 0f) return 0f
    return minOf(requestedPx, minDimensionPx * maxRatio)
}

/** One recipe for the real mini player and the material settings preview. */
@Composable
internal fun Modifier.miniPlayerMaterial(
    backdrop: Backdrop,
    style: String,
    shape: Shape,
    expansion: Float = 0f,
    settledBaseColor: Color? = null,
): Modifier {
    val dark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val chromeStyle = btm.m.auraplayer.ui.resolveBottomBarChromeUiStyle(style)
    val progress = expansion.coerceIn(0f, 1f)
    val surfaceBlend = (progress / .24f).coerceIn(0f, 1f)
    val fade = 1f - if (settledBaseColor != null) surfaceBlend else progress
    // All mini materials converge on exactly the same opaque player base.
    if (surfaceBlend == 1f && settledBaseColor != null) return background(settledBaseColor, shape)
    if (chromeStyle == btm.m.auraplayer.ui.AppUiStyle.MATERIAL) {
        val expressive = LocalAuraExpressiveScheme.current ?: rememberAuraExpressiveScheme(DEFAULT_MATERIAL_EXPRESSIVE_SEED, dark)
        val container = expressive.surfaceContainerHigh
        return this
            .shadow(
                elevation = (6 * fade).dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = (if (dark) .45f else .18f) * fade),
                spotColor = Color.Black.copy(alpha = (if (dark) .45f else .18f) * fade),
            )
            .background(lerp(container, settledBaseColor ?: container, surfaceBlend), shape)
            .border(BorderStroke(1.dp, expressive.outlineVariant.copy(alpha = (if (dark) .32f else .5f) * fade)), shape)
    }
    if (chromeStyle == btm.m.auraplayer.ui.AppUiStyle.ONE) {
        val onePalette = btm.m.auraplayer.ui.rememberActiveOneUiPalette()
        val container = Color(onePalette.card)
        return this
            .shadow(
                elevation = (6 * fade).dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = (if (dark) .48f else .14f) * fade),
                spotColor = Color.Black.copy(alpha = (if (dark) .48f else .14f) * fade),
            )
            .background(lerp(container, settledBaseColor ?: container, surfaceBlend), shape)
            .border(BorderStroke(0.75.dp, Color(onePalette.divider).copy(alpha = fade)), shape)
    }
    if (!btm.m.auraplayer.ui.LocalAdvancedMaterialEnabled.current) {
        val solidContainer = if (dark) Color(0xFF242424) else Color(0xFFF5F5F5)
        return this
            .shadow(
                elevation = (6 * fade).dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = .35f * fade),
                spotColor = Color.Black.copy(alpha = .35f * fade),
            )
            .background(lerp(solidContainer, settledBaseColor ?: solidContainer, surfaceBlend), shape)
    }
    // Skip expensive full-screen backdrop blur/refraction once the expanding container
    // has transitioned to the player's base surface.
    val glassFade = (1f - progress / .24f).coerceIn(0f, 1f)
    val lensFade = (1f - progress / .12f).coerceIn(0f, 1f)
    val backingAlpha = if (settledBaseColor != null) surfaceBlend else 0f
    val material = rememberModuleNavigationMaterial(style)
    val liquid = style == "liquid_glass"
    val harmony = style == "harmony_os_floating"
    val tint = if (liquid) (if (dark) Color(0xFF121212) else Color(0xFFFAFAFA)).copy(alpha = .4f)
        else if (dark) Color.Black.copy(alpha = if (harmony) .36f else .30f)
        else Color(0xFFF5F5F5).copy(alpha = if (harmony) .48f else .42f)
    return drawBackdrop(backdrop = backdrop, shape = { shape }, effects = {
        vibrancy()
        blur(playerMiniBlurRadius(style, material.blur).toPx())
        if (lensFade > .01f) {
            val chromatic = material.dispersion ?: false
            val minDim = size.minDimension
            if (liquid) {
                lens(
                    safeLiquidLensHeightPx(24.dp.toPx() * material.thickness / 100f * lensFade, minDim),
                    safeLiquidLensAmountPx(24.dp.toPx() * material.refraction / 100f * lensFade, minDim),
                    chromaticAberration = chromatic,
                )
            } else {
                lens(
                    safeLiquidLensHeightPx(16.dp.toPx() * material.thickness / 100f * lensFade, minDim, maxRatio = 0.44f),
                    safeLiquidLensAmountPx(32.dp.toPx() * material.refraction / 100f * lensFade, minDim, maxRatio = 0.56f),
                    depthEffect = true,
                    chromaticAberration = chromatic,
                )
            }
        }
    }, highlight = if (glassFade > .01f) ({
        Highlight.Default.copy(alpha = material.light((if (dark) .78f else .96f) * if (harmony) .72f else 1f) * glassFade)
    }) else null,
        shadow = if (glassFade > .01f) ({
            Shadow.Default.copy(radius = 6.dp, alpha = .35f * glassFade)
        }) else null,
        onDrawSurface = {
            if (glassFade > .001f) {
                drawRect(tint.copy(alpha = material.alpha(tint.alpha) * glassFade))
                // 液态玻璃内芯柔和亮度保护：仅在上下边界之间轻托中心文字与控制区可读性，保留完整边缘折射。
                if (liquid) {
                    val veilColor = if (dark) Color(0xFF141518) else Color.White
                    val centerAlpha = (if (dark) 0.14f else 0.22f) * glassFade
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.22f to veilColor.copy(alpha = centerAlpha),
                            0.78f to veilColor.copy(alpha = centerAlpha),
                            1.0f to Color.Transparent,
                        ),
                    )
                }
            }
            if (settledBaseColor != null && backingAlpha > .001f) drawRect(settledBaseColor.copy(alpha = backingAlpha))
        })
}
