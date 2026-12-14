// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.ui.LocalAdvancedMaterialEnabled
import btm.m.auraplayer.ui.rememberModuleNavigationMaterial
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun clioCapsuleBlurRadius(blurPercent: Int): Dp =
    4.5.dp * blurPercent / 100f

/** All three surfaces sample the shell's existing page-only backdrop with Clio's curved glass rim. */
@Composable
internal fun Modifier.clioCapsuleGlass(
    backdrop: Backdrop,
    shape: Shape,
    expansion: Float = 0f,
    playerColor: Color? = null,
): Modifier {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val material = rememberModuleNavigationMaterial("liquid_glass")
    val effects = LocalAdvancedMaterialEnabled.current && isRuntimeShaderSupported()
    val glass = 1f - dockPhase(expansion, 0f, .24f)
    val baseSurface = if (dark) Color(0xFF14161A) else Color(0xFFFAFAFA)
    val tint = lerp(baseSurface, scheme.primary, if (dark) .07f else .035f)
    val fallbackTint = lerp(scheme.surface, scheme.primary, if (dark) .08f else .035f)
    val edge = remember(dark, glass) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = (if (dark) .46f else .88f) * glass),
                Color.White.copy(alpha = (if (dark) .10f else .18f) * glass),
                if (dark) Color.White.copy(alpha = .18f * glass) else Color.Black.copy(alpha = .15f * glass),
            ),
        )
    }
    if (glass == 0f && playerColor != null) return background(playerColor, shape)
    return if (!effects) {
        shadow((5f * glass).dp, shape, clip = false)
            .background(lerp(fallbackTint, playerColor ?: fallbackTint, 1f - glass), shape)
            .border(1.dp, edge, shape)
    } else {
        drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(clioCapsuleBlurRadius(material.blur).toPx())
                val refraction = 1f - dockPhase(expansion, 0f, .16f)
                if (refraction > 0f) lens(
                    18.dp.toPx() * material.thickness / 100f * refraction,
                    26.dp.toPx() * material.refraction / 100f * refraction,
                    depthEffect = expansion == 0f,
                    chromaticAberration = material.dispersion == true && expansion == 0f,
                )
            },
            highlight = { Highlight.Default.copy(alpha = material.light(if (dark) .86f else .98f) * glass) },
            shadow = { Shadow.Default.copy(radius = 6.dp, alpha = (if (dark) .36f else .24f) * glass) },
            onDrawSurface = {
                if (glass > .001f) {
                    val tintAlpha = material.alpha(if (dark) .42f else .44f) * glass
                    drawRect(tint.copy(alpha = tintAlpha))
                    drawRect(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (if (dark) .09f else .22f) * glass),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height * .48f,
                        ),
                    )
                }
                if (playerColor != null && glass < .999f) {
                    drawRect(playerColor.copy(alpha = 1f - glass))
                }
            },
        ).border(1.dp, edge, shape)
    }
}
