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

/** All three surfaces sample the shell's existing page-only backdrop. */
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
    val tint = lerp(scheme.surface, scheme.primary, if (dark) .065f else .028f)
    val edge = remember(dark, glass) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = (if (dark) .40f else .88f) * glass),
                Color.White.copy(alpha = .08f * glass),
                Color.Black.copy(alpha = (if (dark) .58f else .21f) * glass),
            ),
        )
    }
    if (glass == 0f && playerColor != null) return background(playerColor, shape)
    return if (!effects) {
        shadow((5f * glass).dp, shape, clip = false)
            .background(lerp(tint, playerColor ?: tint, 1f - glass), shape)
            .border(1.dp, edge, shape)
    } else {
        drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(7.dp.toPx() * material.blur / 100f)
                val refraction = 1f - dockPhase(expansion, 0f, .16f)
                if (refraction > 0f) lens(
                    14.dp.toPx() * material.thickness / 100f * refraction,
                    23.dp.toPx() * material.refraction / 100f * refraction,
                    chromaticAberration = material.dispersion == true && expansion == 0f,
                )
            },
            highlight = { Highlight.Default.copy(alpha = material.light(.9f) * glass) },
            shadow = { Shadow.Default.copy(radius = 5.dp, alpha = .30f * glass) },
            onDrawSurface = {
                val tintAlpha = material.alpha(if (dark) .59f else .63f).coerceAtLeast(.46f)
                drawRect(tint.copy(alpha = tintAlpha))
                if (playerColor != null) drawRect(playerColor.copy(alpha = 1f - glass))
            },
        ).border(1.dp, edge, shape)
    }
}
