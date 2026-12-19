// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperChanger MainActivity.kt; renderer retained.
package btm.m.auraplayer.ui
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import btm.m.auraplayer.ui.navigation.NavigationMaterial
import btm.m.auraplayer.ui.navigation.headerTabDragModifier
import btm.m.auraplayer.ui.navigation.rememberHeaderTabMotion
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.*
import com.kyant.backdrop.highlight.Highlight
import com.kyant.shapes.Capsule
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported

internal data class SoftGlassHeaderTabsColors(
    val surfaceTint: Color,
    val selectedContainer: Color,
    val selectedContent: Color,
    val unselectedContent: Color,
)

/** Fixed content height keeps the glass capsule from expanding inside scaffold top bars. */
internal val SoftGlassHeaderTabRowHeight = 44.dp

internal fun resolveSoftGlassHeaderTabsColors(
    surface: Color,
    surfaceContainer: Color,
    primary: Color,
    primaryContainer: Color,
    onSurface: Color,
    selectionOpacity: Int = 100,
): SoftGlassHeaderTabsColors {
    val dark = surface.luminance() < .5f
    val baseSelectedAlpha = if (dark) .46f else .38f
    return SoftGlassHeaderTabsColors(
        surfaceTint = lerp(surfaceContainer, primaryContainer, if (dark) .22f else .16f),
        selectedContainer = lerp(primaryContainer, primary, if (dark) .28f else .16f)
            .copy(alpha = (baseSelectedAlpha * selectionOpacity / 100f).coerceIn(0f, .88f)),
        selectedContent = primary,
        unselectedContent = onSurface.copy(alpha = .72f),
    )
}

@Composable
internal fun SoftGlassHeaderTabs(
    tabs: List<String>,
    selected: Int,
    navigationStyle: String = "",
    material: NavigationMaterial? = null,
    surfaceAlpha: Float? = null,
    pager: PagerState? = null,
    compactLabels: Boolean = false,
    usePageMargin: Boolean = true,
    onSelected: (Int) -> Unit,
) = SoftGlassHeaderTabs(
    tabs, selected, 1f,
    navigationStyle = navigationStyle,
    material = material,
    surfaceAlpha = surfaceAlpha,
    pager = pager,
    compactLabels = compactLabels,
    usePageMargin = usePageMargin,
    onSelected = onSelected,
)

@Composable
internal fun SoftGlassHeaderTabs(
    tabs: List<String>,
    selected: Int,
    widthScale: Float,
    finalWidthScale: Float = 1f,
    scrollable: Boolean = false,
    navigationStyle: String = "",
    material: NavigationMaterial? = null,
    surfaceAlpha: Float? = null,
    pager: PagerState? = null,
    compactLabels: Boolean = false,
    usePageMargin: Boolean = true,
    onSelected: (Int) -> Unit,
) {
    if (tabs.isEmpty()) return
    val motion = rememberHeaderTabMotion(selected, tabs.size, pager)
    val dragModifier = headerTabDragModifier(motion, selected, tabs.size, scrollable, onSelected)
    val select: (Int) -> Unit = { index ->
        motion.settle(index)
        onSelected(index)
    }
    when (LocalAppUiStyle.current) {
        AppUiStyle.MATERIAL -> {
            MaterialExpressiveSegmentedTabs(
                tabs = tabs,
                selected = selected,
                scrollable = scrollable,
                motion = motion,
                dragModifier = dragModifier,
                compactLabels = compactLabels,
                onSelected = select,
            )
            return
        }
        AppUiStyle.ONE -> {
            OneUiSegmentedTabs(
                tabs = tabs,
                selected = selected,
                scrollable = scrollable,
                motion = motion,
                dragModifier = dragModifier,
                compactLabels = compactLabels,
                onSelected = select,
            )
            return
        }
        AppUiStyle.HYPER -> Unit
    }
    val backdrop = LocalToolbarBackdrop.current
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    val colorStyle = LocalAppInterfaceStyle.current == AppInterfaceStyle.COLOR
    val glassSpec = material?.let {
        resolveFloatingGlassMaterialSpec(navigationStyle, it, dark, colorStyle)
    }
    val colors = resolveSoftGlassHeaderTabsColors(
        surface = scheme.surface,
        surfaceContainer = scheme.surfaceContainer,
        primary = scheme.primary,
        primaryContainer = scheme.primaryContainer,
        onSurface = scheme.onSurface,
        selectionOpacity = material?.selectionOpacity ?: 100,
    )
    val surfaceTint by animateColorAsState(colors.surfaceTint, tween(320, easing = FastOutSlowInEasing), label = "tabsSurfaceTint")
    val shape = remember { Capsule() }
    val advancedMaterial = LocalAdvancedMaterialEnabled.current
    val resolvedSurfaceAlpha = surfaceAlpha ?: glassSpec?.surfaceAlpha ?: .6f
    val glass = if (advancedMaterial && backdrop != null && isRuntimeShaderSupported()) Modifier.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            if (glassSpec != null) {
                blur(glassSpec.blurRadius.toPx())
                lens(
                    glassSpec.refractionHeight.toPx(),
                    glassSpec.refractionAmount.toPx(),
                    depthEffect = glassSpec.depthEffect,
                    chromaticAberration = glassSpec.chromaticAberration,
                )
            } else {
                blur(3.dp.toPx())
                lens(10.dp.toPx(), 24.dp.toPx(), depthEffect = true, chromaticAberration = true)
            }
        },
        highlight = { Highlight.Default.copy(alpha = glassSpec?.highlightAlpha ?: .62f) },
        onDrawSurface = { drawRect(surfaceTint.copy(alpha = resolvedSurfaceAlpha)) },
    ) else Modifier.background(surfaceTint.copy(alpha = surfaceAlpha ?: 1f), shape)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val outerMargin = if (usePageMargin) LocalAuraLayout.current.pageMargin * 2 else 0.dp
        val tabsWidth = ((maxWidth - outerMargin).coerceAtLeast(0.dp) * widthScale).coerceAtMost(maxWidth) * finalWidthScale
        // Height is explicit: this header lives inside a scaffold top bar whose
        // max height is the whole page. fillMaxSize() here made the glass capsule
        // grow into a full-page overlay whenever Hyper style was active.
        val tabRowHeight = SoftGlassHeaderTabRowHeight
        BoxWithConstraints(Modifier.align(Alignment.Center).width(tabsWidth).padding(vertical = 8.dp).clip(shape)) {
        Box(Modifier.fillMaxWidth().height(tabRowHeight).drawWithContent {
            drawContent()
            if (scrollable) {
                val fade = 32.dp.toPx()
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to surfaceTint.copy(alpha = 0f),
                        1f to surfaceTint.copy(alpha = .96f),
                        startX = size.width - fade,
                        endX = size.width,
                    ),
                    topLeft = Offset(size.width - fade, 0f),
                    size = Size(fade, size.height),
                )
            }
        }) {
        Box(
            Modifier.matchParentSize()
                .clip(shape)
                .then(glass),
        )
        Row(
            Modifier.fillMaxWidth().height(tabRowHeight).padding(4.dp).then(dragModifier)
                .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            tabs.forEachIndexed { index, label ->
                val active = index == motion.previewIndex
                val weight = motion.weight(index)
                val tabBackground = colors.selectedContainer.copy(alpha = colors.selectedContainer.alpha * weight)
                val tabTextColor = lerp(colors.unselectedContent, colors.selectedContent, weight)
                Box(
                    (if (scrollable) Modifier.width(80.dp) else Modifier.weight(1f))
                        .fillMaxHeight()
                        .clip(shape)
                        .background(tabBackground)
                        .clickable { select(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = tabTextColor,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = if (compactLabels) 13.sp else 14.sp,
                        maxLines = if (compactLabels) 2 else 1,
                        textAlign = TextAlign.Center,
                        lineHeight = if (compactLabels) 14.sp else TextUnit.Unspecified,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = if (compactLabels) 2.dp else 6.dp),
                    )
                }
            }
        }
        }
    }
    }
}
