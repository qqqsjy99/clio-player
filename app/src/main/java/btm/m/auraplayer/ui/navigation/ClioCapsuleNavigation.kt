// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.ui.LocalAdvancedMaterialEnabled
import btm.m.auraplayer.ui.tr
import com.kyant.backdrop.Backdrop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

internal const val CLIO_CAPSULE_NAVIGATION = "clio_capsule"

// Clio's sculpted squircle-pill geometry (distinct from circular buttons, zero per-frame allocation).
private val capsuleShape = RoundedCornerShape(21.dp)
private val searchShape = RoundedCornerShape(20.dp)

@Composable
internal fun ClioCapsuleDock(
    backdrop: Backdrop,
    tabIds: List<Int>,
    labels: List<String>,
    selected: Int,
    labelMode: String,
    tabsEnabled: Boolean,
    searchEnabled: Boolean,
    searchPhase: Float,
    navExit: Float,
    searchExit: Float,
    bottom: Dp,
    landscapeWidth: Dp?,
    landscapeEndInset: Dp,
    hasMini: Boolean,
    motion: CapsuleScrollMotion,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
    onSearch: () -> Unit,
) {
    Layout(modifier = modifier, content = {
        ClioCapsuleNavigation(
            backdrop = backdrop,
            tabIds = tabIds,
            labels = labels,
            selected = selected,
            labelMode = labelMode,
            enabled = tabsEnabled,
            collapsesToSingleAnchor = hasMini,
            motion = motion,
            modifier = Modifier.graphicsLayer { alpha = 1f - navExit }
                .then(if (navExit > .001f) Modifier.blur((navExit * 10f).dp, BlurredEdgeTreatment.Unbounded) else Modifier),
            onSelect = onSelect,
        )
        if (landscapeWidth == null) {
            ClioCapsuleSearch(
                backdrop = backdrop,
                searchPhase = searchPhase,
                enabled = searchEnabled,
                modifier = Modifier.graphicsLayer { alpha = 1f - searchExit }
                    .then(if (searchExit > .001f) Modifier.blur((searchExit * 10f).dp, BlurredEdgeTreatment.Unbounded) else Modifier),
                onClick = onSearch,
            )
        }
    }) { measurables, constraints ->
        val geometry = ClioDockGeometry(
            constraints.maxWidth.toDp(), tabIds.size, landscapeWidth, landscapeEndInset, hasMini,
        )
        val compact = motion.progress
        val nav = geometry.navigation(compact)
        val search = geometry.search(compact)
        val navPlaceable = measurables.first().measure(Constraints.fixed(nav.width.roundToPx(), nav.height.roundToPx()))
        val searchPlaceable = measurables.getOrNull(1)?.measure(
            Constraints.fixed(search.width.roundToPx(), search.height.roundToPx())
        )
        val exitDistance = (bottom + 80.dp).toPx()
        layout(constraints.maxWidth, constraints.maxHeight) {
            navPlaceable.placeRelative(
                nav.start.roundToPx(),
                constraints.maxHeight - (bottom + nav.bottom + nav.height).roundToPx() + (navExit * exitDistance).toInt(),
            )
            searchPlaceable?.placeRelative(
                search.start.roundToPx(),
                constraints.maxHeight - (bottom + search.bottom + search.height).roundToPx() + (searchExit * exitDistance).toInt(),
            )
        }
    }
}

@Composable
private fun ClioCapsuleNavigation(
    backdrop: Backdrop,
    tabIds: List<Int>,
    labels: List<String>,
    selected: Int,
    labelMode: String,
    enabled: Boolean,
    collapsesToSingleAnchor: Boolean,
    motion: CapsuleScrollMotion,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
) {
    val palette = MiuixTheme.colorScheme
    val dark = palette.surface.luminance() < .35f
    val glassActive = LocalAdvancedMaterialEnabled.current && isRuntimeShaderSupported()
    val surface = lerp(palette.surface, palette.onSurface, if (dark) .115f else .032f)
    val selectedFill = if (glassActive) {
        lerp(Color.White, palette.primary, if (dark) .32f else .22f).copy(alpha = if (dark) .22f else .46f)
    } else {
        lerp(surface, palette.primary, if (dark) .38f else .20f)
    }
    val selectedRim = Color.White.copy(alpha = when {
        !glassActive -> if (dark) .12f else .24f
        dark -> .22f
        else -> .46f
    })
    val selectedPosition = animateFloatAsState(
        selected.toFloat(),
        if (motion.reduceMotion) snap() else spring(dampingRatio = .79f, stiffness = 515f),
        label = "capsuleSelection",
    )
    val labelsShown = LabelMode.fromPreference(labelMode)
    val isSingleAnchor by remember(collapsesToSingleAnchor, motion) {
        derivedStateOf { collapsesToSingleAnchor && motion.progress >= .5f }
    }
    val currentLabel = labels.getOrElse(selected) { labels.firstOrNull().orEmpty() }
    val expandHint = tr("capsule_nav_expand", "展开导航")
    val anchorModifier = if (isSingleAnchor) {
        Modifier
            .clickable(enabled = enabled, role = Role.Button) { motion.expand() }
            .semantics { contentDescription = "$currentLabel，$expandHint" }
    } else {
        Modifier.selectableGroup()
    }

    Layout(
        modifier = modifier
            .clioCapsuleGlass(backdrop, capsuleShape)
            .clip(capsuleShape)
            .drawBehind {
                val compact = motion.progress
                val collapsePhase = if (collapsesToSingleAnchor) dockPhase(compact, 0f, .60f) else 0f
                val inset = (5.dp - 1.dp * collapsePhase).toPx()
                val innerWidth = (size.width - 2 * inset).coerceAtLeast(0f)
                val multiSlot = innerWidth / tabIds.size
                val position = selectedPosition.value.coerceIn(0f, tabIds.lastIndex.toFloat())
                val index = if (layoutDirection == LayoutDirection.Ltr) position else tabIds.lastIndex - position
                val multiLeft = inset + multiSlot * index + 2.dp.toPx()
                val multiWidth = (multiSlot - 4.dp.toPx()).coerceAtLeast(0f)
                val anchorLeft = inset + 2.dp.toPx()
                val anchorWidth = (innerWidth - 4.dp.toPx()).coerceAtLeast(0f)
                val left = multiLeft + (anchorLeft - multiLeft) * collapsePhase
                val indicatorWidth = multiWidth + (anchorWidth - multiWidth) * collapsePhase
                val vertical = (4.dp + 1.dp * compact).toPx()
                val indicatorSize = Size(indicatorWidth, (size.height - 2 * vertical).coerceAtLeast(0f))
                val indicatorCorner = CornerRadius((17.dp - 2.dp * compact).toPx())
                val pillAlpha = 1f - .28f * collapsePhase
                drawRoundRect(
                    color = selectedFill.copy(alpha = selectedFill.alpha * pillAlpha),
                    topLeft = Offset(left, vertical),
                    size = indicatorSize,
                    cornerRadius = indicatorCorner,
                )
                drawRoundRect(
                    color = selectedRim.copy(alpha = selectedRim.alpha * pillAlpha),
                    topLeft = Offset(left, vertical),
                    size = indicatorSize,
                    cornerRadius = indicatorCorner,
                    style = Stroke(width = 0.75.dp.toPx()),
                )
                val lineWidth = (12.dp + 3.dp * compact).toPx()
                drawRoundRect(
                    color = palette.primary,
                    topLeft = Offset(left + (indicatorWidth - lineWidth) / 2, size.height - (7.5.dp - .5.dp * compact).toPx()),
                    size = Size(lineWidth, 2.2.dp.toPx()),
                    cornerRadius = CornerRadius(1.1.dp.toPx()),
                )
            }
            .then(anchorModifier),
        content = {
            tabIds.forEachIndexed { index, id ->
                val label = labels[index]
                val isSelected = index == selected
                val ink = if (isSelected) palette.onSurface else palette.onSurface.copy(alpha = .75f)
                val tabInteractive = if (isSingleAnchor) {
                    Modifier.clearAndSetSemantics { }
                } else {
                    Modifier
                        .clip(RoundedCornerShape(17.dp))
                        .selectable(selected = isSelected, enabled = enabled, role = Role.Tab) { onSelect(id) }
                        .semantics { contentDescription = label }
                }
                Column(
                    modifier = tabInteractive
                        .graphicsLayer {
                            if (collapsesToSingleAnchor && !isSelected) {
                                val fade = dockPhase(motion.progress, .04f, .42f)
                                alpha = 1f - fade
                                val s = 1f - .24f * fade
                                scaleX = s
                                scaleY = s
                            }
                        }
                        .padding(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (labelsShown != LabelMode.TEXT_ONLY || isSingleAnchor) {
                        CapsuleGlyph(
                            id, ink,
                            when {
                                labelsShown == LabelMode.TEXT_ONLY -> Modifier.graphicsLayer {
                                    alpha = if (collapsesToSingleAnchor && isSelected) dockPhase(motion.progress, .25f, .65f) else 0f
                                }
                                labelsShown == LabelMode.ICON_ONLY -> Modifier
                                else -> Modifier.graphicsLayer {
                                    translationY = 7.dp.toPx() * dockPhase(motion.progress, .14f, .72f)
                                }
                            },
                        )
                    }
                    if (labelsShown != LabelMode.ICON_ONLY) {
                        Text(
                            text = label,
                            modifier = Modifier.clearAndSetSemantics { }
                                .then(
                                    if (labelsShown == LabelMode.TEXT_ONLY && !collapsesToSingleAnchor) {
                                        Modifier
                                    } else {
                                        Modifier.graphicsLayer {
                                            val gone = dockPhase(motion.progress, .08f, .55f)
                                            alpha = 1f - gone
                                            translationY = -4.dp.toPx() * gone
                                        }
                                    }
                                ),
                            fontSize = if (labelsShown == LabelMode.TEXT_ONLY) 13.sp else 10.sp,
                            lineHeight = if (labelsShown == LabelMode.TEXT_ONLY) 15.sp else 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val compact = motion.progress
        val collapsePhase = if (collapsesToSingleAnchor) dockPhase(compact, 0f, .60f) else 0f
        val inset = (5.dp.toPx() * (1f - collapsePhase)).roundToInt()
        val innerWidth = (constraints.maxWidth - 2 * inset).coerceAtLeast(1)
        val multiSlotWidth = (innerWidth / tabIds.size.coerceAtLeast(1)).coerceAtLeast(1)
        val tabWidth = if (collapsesToSingleAnchor) {
            maxOf(multiSlotWidth, minOf(constraints.maxWidth, 48.dp.roundToPx()))
        } else {
            multiSlotWidth
        }
        val tabConstraints = Constraints.fixed(tabWidth, constraints.maxHeight)
        val placeables = measurables.map { it.measure(tabConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val centerX = (constraints.maxWidth - tabWidth) / 2f
            placeables.forEachIndexed { index, placeable ->
                val expandedX = inset + index * multiSlotWidth + (multiSlotWidth - tabWidth) / 2f
                val x = expandedX + (centerX - expandedX) * collapsePhase
                placeable.placeRelative(x.roundToInt(), 0, zIndex = if (index == selected) 1f else 0f)
            }
        }
    }
}

@Composable
private fun ClioCapsuleSearch(
    backdrop: Backdrop,
    searchPhase: Float,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val palette = MiuixTheme.colorScheme
    val label = tr("category_search_open", "搜索音乐")
    Box(
        modifier.clioCapsuleGlass(backdrop, searchShape)
            .clip(searchShape)
            .drawBehind { drawRect(palette.primary.copy(alpha = searchPhase * .22f)) }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer {
            scaleX = 1f - .10f * searchPhase
            scaleY = scaleX
        }) {
            CapsuleGlyph(3, palette.onSurface)
        }
    }
}

@Composable
private fun CapsuleGlyph(id: Int, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val unit = size.minDimension / 20f
        val stroke = Stroke(1.65f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, point(x1, y1), point(x2, y2), stroke.width, StrokeCap.Round)

        when (id) {
            0 -> {
                val roof = Path().apply {
                    moveTo(2.5f * unit, 9f * unit)
                    lineTo(10f * unit, 3.4f * unit)
                    lineTo(17.5f * unit, 9f * unit)
                    lineTo(16.2f * unit, 9f * unit)
                    lineTo(16.2f * unit, 15.4f * unit)
                    quadraticTo(16.2f * unit, 16.6f * unit, 15f * unit, 16.6f * unit)
                    lineTo(5f * unit, 16.6f * unit)
                    quadraticTo(3.8f * unit, 16.6f * unit, 3.8f * unit, 15.4f * unit)
                    lineTo(3.8f * unit, 9f * unit)
                    close()
                }
                drawPath(roof, color, style = stroke)
                line(8.2f, 12.8f, 11.8f, 12.8f)
            }
            1 -> {
                val cloud = Path().apply {
                    moveTo(5.2f * unit, 15.2f * unit)
                    cubicTo(.7f * unit, 15.2f * unit, .8f * unit, 8.8f * unit, 5.8f * unit, 8.8f * unit)
                    cubicTo(6.8f * unit, 3.2f * unit, 14.6f * unit, 3.5f * unit, 15f * unit, 8.8f * unit)
                    cubicTo(19.5f * unit, 8.1f * unit, 20f * unit, 15.2f * unit, 15.4f * unit, 15.2f * unit)
                    lineTo(5.2f * unit, 15.2f * unit)
                }
                drawPath(cloud, color, style = stroke)
                line(7.5f, 11.8f, 12.5f, 11.8f)
            }
            2 -> {
                drawRoundRect(color, point(3f, 3.5f), Size(14f * unit, 13f * unit), CornerRadius(3f * unit), style = stroke)
                line(7f, 9f, 7f, 12f)
                line(10f, 7f, 10f, 14f)
                line(13f, 8f, 13f, 12.8f)
            }
            else -> {
                drawCircle(color, 5.2f * unit, point(8.6f, 8.6f), style = stroke)
                line(12.4f, 12.4f, 16.9f, 16.9f)
            }
        }
    }
}
