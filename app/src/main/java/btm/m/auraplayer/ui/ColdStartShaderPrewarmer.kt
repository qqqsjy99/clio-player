// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.graphics.Paint as AndroidPaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.ui.player.AMBIENT_AURORA_AGSL
import btm.m.auraplayer.ui.player.BACKDROP_DITHER_AGSL
import btm.m.auraplayer.ui.player.COVER_FEATHER_MASK_AGSL
import btm.m.auraplayer.ui.player.playerMenuMaterial
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur as kyantBlur
import com.kyant.backdrop.effects.lens as kyantLens
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.effects.vibrancy as kyantVibrancy
import com.kyant.backdrop.highlight.Highlight as KyantHighlight
import com.kyant.shapes.Capsule
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.layerBackdrop as miuixLayerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop as rememberMiuixLayerBackdrop
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import java.util.concurrent.atomic.AtomicBoolean

private object ColdStartShaderWarmupGate {
    val completed = AtomicBoolean(false)
}

/**
 * 手机版冷启动首帧稳定后的进程级一次性 GPU 着色器与 RenderEffect 预热器。
 *
 * 在首帧渲染完成后分阶段以肉眼不可见的 0.002 透明度真实提交少量极小画布绘制，
 * 提前将首次滑动页面与首次展开/收起播放页涉及的 Skia/HWUI 管线编译进 GPU Pipeline Cache：
 * 1. 页面首滑顶栏渐进模糊（progressiveTextureBlur Top）与沉浸封面底部羽化渐进模糊（Bottom）；
 * 2. 顶栏圆形按钮与分段胶囊液态玻璃（CircleShape / Capsule + depthEffect + chromaticAberration）；
 * 3. 播放页圆角羽化遮罩（COVER_FEATHER_MASK_AGSL）、流光背景（AMBIENT_AURORA_AGSL）、
 *    防色带抖动（BACKDROP_DITHER_AGSL）及播放页毛玻璃菜单（playerMenuMaterial）；
 * 4. 搜索浮层顶栏渐隐（SearchHeaderFadeShader）；
 * 5. Skia 高斯模糊全部 12 档离散整数卷积核半径（kernel radius 1..12 + 2x 下采样，覆盖 Clamp/Decal），
 *    消除展开/收起过渡期间连续变化模糊半径反复触发 shader_compile。
 * 预热完成后立即从组合树彻底卸载，零常驻内存与绘制开销。
 */
@Composable
internal fun ColdStartShaderPrewarmer() {
    if (BuildConfig.CLIO_CAR_EDITION) return
    if (!LocalAdvancedMaterialEnabled.current || !isRuntimeShaderSupported()) return
    // 分 3 阶段（每阶段 1 帧）平摊预热，既不阻塞冷启动首帧，也让每帧编译耗时可控。
    var stage by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        if (!ColdStartShaderWarmupGate.completed.compareAndSet(false, true)) return@LaunchedEffect
        // 让冷启动首帧与初始布局完全落定后再开始预热。
        withFrameNanos { }
        withFrameNanos { }
        try {
            stage = 1
            withFrameNanos { }
            stage = 2
            withFrameNanos { }
            stage = 3
            withFrameNanos { }
        } finally {
            stage = 0
        }
    }
    if (stage == 0) return

    val miuixBackdrop = rememberMiuixLayerBackdrop {
        drawRect(Color(0xFF808080))
        drawContent()
    }
    val kyantBackdrop = rememberLayerBackdrop {
        drawRect(Color(0xFF808080))
        drawContent()
    }
    val featherShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(COVER_FEATHER_MASK_AGSL) }.getOrNull()
        } else null
    }
    val featherPaint = remember(featherShader) {
        featherShader?.let { s ->
            AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                shader = s
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
        }
    }
    val auroraShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(AMBIENT_AURORA_AGSL) }.getOrNull()
        } else null
    }
    val auroraPaint = remember(auroraShader) {
        auroraShader?.let { s ->
            AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.DITHER_FLAG).apply {
                shader = s
            }
        }
    }
    val ditherEffect = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                AndroidRenderEffect.createRuntimeShaderEffect(RuntimeShader(BACKDROP_DITHER_AGSL), "content")
                    .asComposeRenderEffect()
            }.getOrNull()
        } else null
    }
    val capsuleShape = remember { Capsule() }
    val roundedShape = remember { RoundedCornerShape(14.dp) }
    val nonSolidBrush = remember {
        Brush.linearGradient(listOf(Color(0xFF607080), Color(0xFF90A0B0)))
    }

    // 0.002f 量化至 8-bit 帧缓冲为 0 像素差异（肉眼完全不可见），同时穿过 HWUI alpha > 0 门控，
    // 驱动 RenderThread 真实编译并写入 Skia GPU pipeline cache。
    Box(
        Modifier
            .size(48.dp)
            .clearAndSetSemantics { }
            .graphicsLayer { alpha = 0.002f },
    ) {
        // 供 backdrop 采样的非纯色渐变基底（避免 Skia 将纯色 Rect 折叠优化掉纹理采样着色器）。
        Box(
            Modifier
                .fillMaxSize()
                .miuixLayerBackdrop(miuixBackdrop)
                .layerBackdrop(kyantBackdrop)
                .background(nonSolidBrush),
        )

        if (stage == 1) {
            // 阶段 1：页面首滑顶栏与工具栏玻璃 + 搜索浮层渐隐
            Box(
                Modifier
                    .fillMaxSize()
                    .progressiveTextureBlur(
                        backdrop = miuixBackdrop,
                        shape = RectangleShape,
                        blurRadius = 3.6f,
                        gradient = ProgressiveBlur.Top.copy(startFraction = 0.48f),
                    ),
            )
            // 顶栏圆形按钮与分段胶囊液态玻璃（depthEffect + chromaticAberration，对应 AAConvexPathOp）
            Box(
                Modifier
                    .size(44.dp)
                    .drawBackdrop(
                        backdrop = kyantBackdrop,
                        shape = { CircleShape },
                        effects = {
                            kyantVibrancy()
                            kyantBlur(2.dp.toPx())
                            kyantLens(16.dp.toPx(), 32.dp.toPx(), depthEffect = true, chromaticAberration = true)
                        },
                        highlight = { KyantHighlight.Default.copy(alpha = 0.76f) },
                        onDrawSurface = { drawRect(Color(0xCCFFFFFF)) },
                    ),
            )
            Box(
                Modifier
                    .size(48.dp, 28.dp)
                    .drawBackdrop(
                        backdrop = kyantBackdrop,
                        shape = { capsuleShape },
                        effects = {
                            kyantVibrancy()
                            kyantBlur(3.dp.toPx())
                            kyantLens(10.dp.toPx(), 24.dp.toPx(), depthEffect = true, chromaticAberration = true)
                        },
                        highlight = { KyantHighlight.Default.copy(alpha = 0.62f) },
                        onDrawSurface = { drawRect(Color(0x99EEEEEE)) },
                    ),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .drawPlainBackdrop(
                        backdrop = kyantBackdrop,
                        shape = { RectangleShape },
                        effects = {
                            kyantBlur(3.6.dp.toPx())
                            runtimeShaderEffect("search-header-fade", SearchHeaderFadeShader, "content") {
                                setFloatUniform("height", size.height)
                                setFloatUniform("fadeHeight", size.height * 0.5f)
                            }
                        },
                    ),
            )
        } else if (stage == 2) {
            // 阶段 2：播放页 AGSL RuntimeShader 家族 + 沉浸封面底部羽化 + 菜单毛玻璃
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .progressiveTextureBlur(
                        backdrop = miuixBackdrop,
                        shape = RectangleShape,
                        blurRadius = 3.8f,
                        gradient = ProgressiveBlur.Bottom,
                    ),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (ditherEffect != null) {
                            Modifier.graphicsLayer { renderEffect = ditherEffect }
                        } else Modifier,
                    ),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val s = auroraShader
                    val p = auroraPaint
                    if (s != null && p != null && size.width > 0f && size.height > 0f) {
                        s.setFloatUniform("uResolution", size.width, size.height)
                        s.setFloatUniform("uBase", 0.12f, 0.14f, 0.18f, 1f)
                        s.setFloatUniform("uOrb0", 0.35f, 0.45f, 0.65f, 1f)
                        s.setFloatUniform("uOrb1", 0.55f, 0.35f, 0.50f, 1f)
                        s.setFloatUniform("uOrb2", 0.25f, 0.50f, 0.45f, 1f)
                        s.setFloatUniform("uPhase", 0.25f)
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, p)
                        }
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawRect(nonSolidBrush)
                        val s = featherShader
                        val p = featherPaint
                        if (s != null && p != null && size.width > 0f && size.height > 0f) {
                            s.setFloatUniform("uSize", size.width, size.height)
                            s.setFloatUniform("uRadii", 12f, 12f, 8f, 8f)
                            s.setFloatUniform("uFeather", 0.5f)
                            s.setFloatUniform("uHorizontal", 0f)
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, p)
                            }
                        }
                    },
            )
            Box(Modifier.size(32.dp).playerMenuMaterial(miuixBackdrop, Color(0xFFE8EAEE), 16.dp))
            Box(Modifier.size(32.dp).playerMenuMaterial(miuixBackdrop, Color(0xFF1F2229), 16.dp))
            // 播放页圆角封面背景裁切管线（CircularRRectOp）
            Box(Modifier.size(32.dp).background(nonSolidBrush, roundedShape))
        } else {
            // 阶段 3：预热 Skia 高斯模糊全部 12 档离散整数核半径（sigma 0.30..4.00px + 8px 下采样），
            // 覆盖播放页展开/收起连续变化 BlurEffect 半径的所有内核变体。
            for (k in 1..12) {
                val sigmaPx = (k / 3f - 0.04f).coerceAtLeast(0.25f)
                Box(
                    Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            renderEffect = BlurEffect(sigmaPx, sigmaPx, TileMode.Clamp)
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color(0xFF405060), Offset.Zero, Size(size.width * 0.5f, size.height))
                        drawRect(Color(0xFF8090A0), Offset(size.width * 0.5f, 0f), Size(size.width * 0.5f, size.height))
                    }
                }
            }
            // 下采样模糊（sigma > 4px）及 Decal 模式（Modifier.blur 默认边界）
            for (sigmaPx in floatArrayOf(8f, 16f, 32f)) {
                Box(
                    Modifier
                        .size(32.dp)
                        .graphicsLayer {
                            renderEffect = BlurEffect(sigmaPx, sigmaPx, TileMode.Clamp)
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color(0xFF405060), Offset.Zero, Size(size.width * 0.5f, size.height))
                        drawRect(Color(0xFF8090A0), Offset(size.width * 0.5f, 0f), Size(size.width * 0.5f, size.height))
                    }
                }
            }
            for (sigmaPx in floatArrayOf(2f, 6f, 14f)) {
                Box(
                    Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            renderEffect = BlurEffect(sigmaPx, sigmaPx, TileMode.Decal)
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color(0xFF405060), Offset.Zero, Size(size.width * 0.5f, size.height))
                        drawRect(Color(0xFF8090A0), Offset(size.width * 0.5f, 0f), Size(size.width * 0.5f, size.height))
                    }
                }
            }
        }
    }
}
