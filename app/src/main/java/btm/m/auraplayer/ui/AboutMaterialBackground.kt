// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.graphics.Paint
import android.graphics.RuntimeShader
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import btm.m.auraplayer.BuildConfig
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 判断关于页动态背景是否走动态取色色板。
 *
 * 手机版关于页固定使用白灰 / 深岩灰中性光影色板，避免跟随壁纸或默认色产生粉紫/彩色偏色；
 * 车机版保持既有行为不变。
 */
internal fun shouldUseMonetAboutPalette(
    monetEnabled: Boolean,
    carEdition: Boolean = BuildConfig.CLIO_CAR_EDITION,
): Boolean = carEdition && monetEnabled

/**
 * 解析关于页静态光影色板（4 个光斑的 RGBA 浮点数组）。
 *
 * - 手机版浅色：纯净白、亮雾白、浅银灰、微岩灰中性层次，兼顾通透白灰基调与肉眼可感知的流动光影；
 * - 手机版深色：深岩灰、石墨灰、曜石灰与微亮银灰光影层次，彻底去除粉紫蓝彩度；
 * - 车机版：沿用既有色板，不影响车机端视觉。
 */
internal fun resolveAboutStaticPalette(
    dark: Boolean,
    carEdition: Boolean = BuildConfig.CLIO_CAR_EDITION,
): FloatArray = if (carEdition) {
    if (dark) ABOUT_CAR_DARK_COLORS else ABOUT_CAR_LIGHT_COLORS
} else {
    if (dark) ABOUT_PHONE_DARK_COLORS else ABOUT_PHONE_LIGHT_COLORS
}

@Composable
internal fun AboutMaterialBackground(modifier: Modifier = Modifier, monetEnabled: Boolean = false) {
    val scheme = MiuixTheme.colorScheme
    if (!LocalAdvancedMaterialEnabled.current) {
        Box(modifier.background(scheme.surface))
        return
    }
    val dark = scheme.surface.luminance() < .5f
    val colors = if (shouldUseMonetAboutPalette(monetEnabled)) {
        // Use the resolved theme so wallpaper, presets, custom and monochrome colors
        // all follow the same palette and light/dark mode as the rest of the app.
        val targets = listOf(
            lerp(scheme.surface, scheme.primary, if (dark) .64f else .42f),
            lerp(scheme.surface, scheme.primaryContainer, .90f),
            lerp(scheme.surface, scheme.secondaryVariant, .86f),
            lerp(scheme.surface, scheme.primary, if (dark) .40f else .22f),
        )
        val animated = targets.mapIndexed { index, target ->
            animateColorAsState(target, tween(600), label = "aboutMonetColor$index").value
        }
        remember(animated) {
            FloatArray(16).apply {
                animated.forEachIndexed { index, color ->
                    this[index * 4] = color.red
                    this[index * 4 + 1] = color.green
                    this[index * 4 + 2] = color.blue
                    this[index * 4 + 3] = 1f
                }
            }
        }
    } else {
        resolveAboutStaticPalette(dark)
    }
    val shader = remember { RuntimeShader(ABOUT_BACKGROUND_SHADER) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader } }
    var animationTime by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var lastFrame = withFrameNanos { it }
        var direction = 1f
        while (isActive) {
            val frame = withFrameNanos { it }
            animationTime += ((frame - lastFrame) * 1e-9f).coerceIn(0f, .05f) * direction
            if (animationTime >= 120f) direction = -1f else if (animationTime <= 0f) direction = 1f
            lastFrame = frame
        }
    }
    Canvas(modifier) {
        shader.setFloatUniform("uResolution", size.width, size.height)
        shader.setFloatUniform("uAnimTime", animationTime)
        shader.setFloatUniform("uPoints", ABOUT_POINTS)
        shader.setFloatUniform("uColors", colors)
        shader.setFloatUniform("uNoiseScale", 1.5f)
        shader.setFloatUniform("uPointOffset", if (dark) .4f else .2f)
        shader.setFloatUniform("uSaturateOffset", if (dark) .17f else .2f)
        shader.setFloatUniform("uLightOffset", if (dark) 0f else .1f)
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
        }
    }
}

internal val ABOUT_POINTS = floatArrayOf(.8f, .2f, 1f, .8f, .9f, 1f, .2f, .9f, 1f, .2f, .2f, 1f)

// 手机版浅色白灰光影色板：右下微岩灰、右上纯净白、左上浅银灰、左下亮雾白（对角明暗交错，无彩度偏色）
internal val ABOUT_PHONE_LIGHT_COLORS = floatArrayOf(
    .69f, .695f, .70f, 1f,
    .97f, .972f, .975f, 1f,
    .75f, .754f, .758f, 1f,
    .89f, .892f, .895f, 1f,
)

// 手机版深色岩灰光影色板：右下深岩灰、右上微亮银灰、左上石墨灰、左下曜石灰
internal val ABOUT_PHONE_DARK_COLORS = floatArrayOf(
    .14f, .144f, .148f, .5f,
    .38f, .385f, .392f, .5f,
    .24f, .244f, .250f, .5f,
    .09f, .093f, .096f, .5f,
)

// 车机版保留既有默认色板，避免影响车机端视觉
private val ABOUT_CAR_LIGHT_COLORS = floatArrayOf(
    .58f, .74f, 1f, 1f, 1f, .9f, .93f, 1f,
    .74f, .76f, 1f, 1f, .97f, .77f, .84f, 1f,
)
private val ABOUT_CAR_DARK_COLORS = floatArrayOf(
    .07f, .15f, .79f, .5f, .62f, .21f, .67f, .5f,
    .06f, .25f, .84f, .5f, 0f, .2f, .78f, .5f,
)

private const val ABOUT_BACKGROUND_SHADER = """
uniform float2 uResolution;
uniform float uAnimTime;
uniform float3 uPoints[4];
uniform half4 uColors[4];
uniform float uNoiseScale;
uniform float uPointOffset;
uniform float uSaturateOffset;
uniform float uLightOffset;

float hash(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.13);
    p3 += dot(p3, p3.yzx + 3.333);
    return fract((p3.x + p3.y) * p3.z);
}
float perlin(float2 x) {
    float2 i = floor(x); float2 f = fract(x);
    float a = hash(i); float b = hash(i + float2(1.0, 0.0));
    float c = hash(i + float2(0.0, 1.0)); float d = hash(i + float2(1.0, 1.0));
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(a, b, u.x) + (c - a) * u.y * (1.0 - u.x) + (d - b) * u.x * u.y;
}
float gradientNoise(float2 uv) {
    return fract(52.9829189 * fract(dot(uv, float2(0.06711056, 0.00583715))));
}
half4 main(float2 fragCoord) {
    float2 uv = fragCoord / uResolution; uv.y = 1.0 - uv.y;
    float noiseValue = perlin(uv * uNoiseScale + float2(-uAnimTime));
    half4 color = half4(0.0);
    for (int i = 0; i < 4; i++) {
        half4 pointColor = uColors[i]; pointColor.rgb *= pointColor.a;
        float2 point = uPoints[i].xy;
        point.x += sin(uAnimTime + point.y) * uPointOffset;
        point.y += cos(uAnimTime + point.x) * uPointOffset;
        float pct = smoothstep(uPoints[i].z, 0.0, distance(uv, point));
        color.rgb = mix(color.rgb, pointColor.rgb, pct);
        color.a = mix(color.a, pointColor.a, pct);
    }
    color.rgb /= max(color.a, 0.001);
    float gray = dot(color.rgb, half3(.299, .587, .114));
    color.rgb = mix(color.rgb, half3(gray), noiseValue * uSaturateOffset);
    color.rgb += noiseValue * uLightOffset;
    color.rgb += (10.0 / 255.0) * gradientNoise(fragCoord) - (5.0 / 255.0);
    return half4(color.rgb, 1.0);
}
"""
