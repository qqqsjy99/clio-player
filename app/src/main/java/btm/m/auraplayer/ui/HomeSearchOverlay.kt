// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur as contentBlur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.ui.navigation.InteractiveHighlight
import btm.m.auraplayer.ui.navigation.DampedDragAnimation
import btm.m.auraplayer.ui.navigation.NavigationMaterial
import btm.m.auraplayer.ui.navigation.TabPagerSpring
import btm.m.auraplayer.ui.player.safeLiquidLensAmountPx
import btm.m.auraplayer.ui.player.safeLiquidLensHeightPx
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import btm.m.auraplayer.ui.SeamlessCard as Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.PI
import kotlin.math.sin

internal val SEARCH_GLASS_BLUR = 8.dp
internal val SEARCH_GLASS_REFRACTION = 40.dp

internal data class HomeSearchResult(
    val key: String,
    val title: String,
    val description: String,
    val scopes: String,
    val iconRes: Int? = null,
    val artwork: String = "",
    val showVipBadge: Boolean = false,
    val requiresService: Boolean = true,
    val onClick: () -> Unit,
    val onMore: (() -> Unit)? = null,
)

internal data class SearchFilterSelection(val cloud: Boolean, val category: SearchCategory, val sourceIndex: Int) {
    fun isAfter(previous: SearchFilterSelection): Boolean = when {
        // Visual order is cloud (left) then local (right), so moving to local is "after".
        cloud != previous.cloud -> !cloud
        sourceIndex != previous.sourceIndex -> sourceIndex > previous.sourceIndex
        else -> category.ordinal > previous.category.ordinal
    }
}

private val SearchFilterSpring = spring(
    dampingRatio = TabPagerSpring.dampingRatio,
    stiffness = TabPagerSpring.stiffness,
    visibilityThreshold = IntOffset(1, 1),
)

private data class SearchResultsState(val query: String, val searching: Boolean, val results: List<HomeSearchResult>)
private data class SearchPanelState(val filters: SearchFilterSelection, val results: SearchResultsState)

/** Only the result layer is recorded for the search header. */
@Composable
internal fun HomeSearchOverlay(
    expanded: Boolean,
    navigationStyle: String,
    interactionEnabled: Boolean = true,
    bottomChromeInset: Dp,
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<HomeSearchResult>,
    searching: Boolean,
    filters: SearchFilterSelection,
    filterContent: (@Composable () -> Unit)? = null,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onClosed: () -> Unit,
    onProgress: (Float) -> Unit,
) {
    val motion = remember { Animatable(0f) }
    val latestOnClosed by rememberUpdatedState(onClosed)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded) {
        if (!expanded) { focus.clearFocus(); keyboard?.hide() }
        motion.animateTo(if (expanded) 1f else 0f, tween(480, easing = FastOutSlowInEasing))
        if (!expanded) latestOnClosed()
    }
    BackHandler(enabled = interactionEnabled) { onDismiss() }
    val base = LocalToolbarBackdrop.current ?: rememberLayerBackdrop()
    val resultsBackdrop = rememberLayerBackdrop()
    val foregroundBackdrop = rememberCombinedBackdrop(base, resultsBackdrop)
    val density = LocalDensity.current
    val searchTitle = tr("category_search_title", "搜索")
    val progress = motion.value
    SideEffect { onProgress(progress) }
    val contentAlpha = searchPhase(progress, .08f, .95f)
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val dark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val colorStyle = LocalAppInterfaceStyle.current == AppInterfaceStyle.COLOR
    val surface = MiuixTheme.colorScheme.surfaceContainer
    BoxWithConstraints(
        Modifier.fillMaxSize().then(
            if (BuildConfig.CLIO_CAR_EDITION) Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            ) else Modifier
        ).semantics { paneTitle = searchTitle },
    ) {
        val layout = LocalAuraLayout.current
        val carLandscape = BuildConfig.CLIO_CAR_EDITION && layout.landscape
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val fieldTop = if (carLandscape) topInset + 10.dp else topInset + 64.dp
        // Filter rows differ by page (scope / category / source). Measure them instead of
        // assuming one row height, otherwise the first result sits under the last row.
        var filtersHeightPx by remember { mutableStateOf(0) }
        val filtersHeight = with(density) { filtersHeightPx.toDp() }
        val fieldWidth = if (carLandscape) minOf(maxWidth * 0.34f, 440.dp) else minOf(maxWidth - 32.dp, 560.dp)
        val fieldLeft = if (carLandscape) layout.pageMargin else (maxWidth - fieldWidth) / 2
        // Car landscape: search field and the filter pills share one row so results keep
        // ~80% of the short head-unit viewport instead of a ~250px stacked header.
        val filtersX = if (carLandscape) (fieldLeft + fieldWidth + 16.dp).coerceAtMost((maxWidth - layout.pageMargin).coerceAtLeast(fieldLeft)) else 0.dp
        val filtersWidth = if (carLandscape) (maxWidth - filtersX - layout.pageMargin).coerceAtLeast(1.dp) else maxWidth
        val headerBottom = if (carLandscape) fieldTop + maxOf(56.dp, filtersHeight) + 4.dp else fieldTop + 64.dp + filtersHeight
        val headerFadeEnd = if (carLandscape) fieldTop + maxOf(56.dp, filtersHeight) + 12.dp else fieldTop + 72.dp + filtersHeight
        val carResultColumns = when {
            !carLandscape -> 0
            maxWidth >= 1500.dp -> 3
            maxWidth >= 680.dp -> 2
            else -> 1
        }
        val bottomInset = WindowInsets(bottom = (bottomChromeInset + 8.dp).coerceAtLeast(0.dp))
            .union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface.copy(alpha = .26f * progress))
            .clickable(interactionSource = null, indication = null, onClick = onDismiss)
            .clearAndSetSemantics {})
        // The scroll viewport starts at the screen top. Padding sets the initial position;
        // scrolling cards continue behind the header instead of hitting a hard viewport edge.
        Box(Modifier.fillMaxSize()
            .windowInsetsPadding(bottomInset)
            .clipToBounds()
            .graphicsLayer {
                alpha = contentAlpha
                translationY = (1f - contentAlpha) * 18.dp.toPx()
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .contentBlur(((1f - contentAlpha) * 6f).dp)
            .drawWithContent {
                if (size.height <= 0f) return@drawWithContent
                drawContent()
                val start = with(density) { (fieldTop - if (carLandscape) 12.dp else 24.dp).toPx() } / size.height
                val end = with(density) { headerFadeEnd.toPx() } / size.height
                drawRect(Brush.verticalGradient(
                    0f to Color.Transparent,
                    start.coerceIn(0f, 1f) to Color.Transparent,
                    end.coerceIn(0f, 1f) to Color.White,
                    1f to Color.White,
                ), blendMode = BlendMode.DstIn)
                drawRect(
                    Brush.verticalGradient(
                        colors = listOf(Color.White, Color.Transparent),
                        startY = (size.height - 12.dp.toPx()).coerceAtLeast(0f),
                        endY = size.height,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            // Capture before the outer fade mask. Glass sees the cards as they
            // travel behind the header while the visible list fades out softly.
            .layerBackdrop(resultsBackdrop)) {
            AnimatedContent(
                targetState = SearchPanelState(filters, SearchResultsState(query, searching, results)),
                contentKey = { it.filters },
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val direction = if (targetState.filters.isAfter(initialState.filters)) {
                        AnimatedContentTransitionScope.SlideDirection.Start
                    } else {
                        AnimatedContentTransitionScope.SlideDirection.End
                    }
                    (slideIntoContainer(direction, SearchFilterSpring) togetherWith
                        slideOutOfContainer(direction, SearchFilterSpring)).using(null)
                },
                label = "searchFilterPanel",
            ) { panel ->
                val activePanel = panel.filters == filters
                AnimatedContent(
                    targetState = panel.results,
                    contentKey = { Triple(it.query, it.searching, it.results.map { result -> result.key }) },
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInVertically(tween(320, easing = FastOutSlowInEasing)) { with(density) { 18.dp.roundToPx() } })
                            .togetherWith(fadeOut(tween(180)) + slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { with(density) { -8.dp.roundToPx() } })
                            .using(SizeTransform(clip = false))
                    },
                    label = "searchResults",
                ) { snapshot ->
                    val listState = rememberLazyListState()
                    val resultBlur by transition.animateFloat(transitionSpec = { tween(260) }, label = "searchResultBlur") {
                        if (it == EnterExitState.Visible) 0f else 6f
                    }
                    val listPadding = PaddingValues(
                        start = if (carLandscape) layout.pageMargin else fieldLeft,
                        end = if (carLandscape) layout.pageMargin else fieldLeft,
                        top = if (carLandscape) headerBottom + 12.dp else fieldTop + 80.dp + filtersHeight,
                        bottom = 16.dp,
                    )
                    val resultEnabled: (HomeSearchResult) -> Boolean = { result ->
                        activePanel && interactionEnabled && (enabled || !result.requiresService) &&
                            expanded && contentAlpha > .98f && snapshot.query == query
                    }
                    val onResultClick: (HomeSearchResult) -> Unit = { result ->
                        focus.clearFocus()
                        keyboard?.hide()
                        result.onClick()
                    }
                    val onResultMore: (HomeSearchResult) -> (() -> Unit)? = { result ->
                        result.onMore?.let { openActions ->
                            {
                                focus.clearFocus()
                                keyboard?.hide()
                                openActions()
                            }
                        }
                    }
                    val scrollEnabled = activePanel && expanded && contentAlpha > .98f
                    if (carResultColumns > 0) {
                        val gridState = rememberLazyGridState()
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(carResultColumns),
                            modifier = Modifier.fillMaxSize().contentBlur(resultBlur.dp),
                            state = gridState,
                            userScrollEnabled = scrollEnabled,
                            contentPadding = listPadding,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (snapshot.searching && snapshot.query.isNotBlank()) {
                                item(key = "searching", span = { GridItemSpan(maxLineSpan) }) {
                                    SearchMessageCard(base, navigationStyle, material, dark, colorStyle, tr("searching", "正在搜索…"))
                                }
                            } else if (snapshot.query.isBlank() || (!snapshot.searching && snapshot.results.isEmpty())) {
                                item(key = "message", span = { GridItemSpan(maxLineSpan) }) {
                                    SearchMessageCard(base, navigationStyle, material, dark, colorStyle, searchEmptyMessage(snapshot, filters.cloud))
                                }
                            } else if (!snapshot.searching) {
                                gridItems(
                                    items = snapshot.results,
                                    key = { it.key },
                                    span = { result -> GridItemSpan(if (result.key == "more") maxLineSpan else 1) },
                                ) { result ->
                                    SearchResultCard(base, navigationStyle, material, dark, colorStyle,
                                        result, resultEnabled(result), onResultClick, onResultMore)
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize().contentBlur(resultBlur.dp),
                            state = listState,
                            userScrollEnabled = scrollEnabled,
                            contentPadding = listPadding,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (snapshot.searching && snapshot.query.isNotBlank()) {
                                item("searching") {
                                    SearchGlassCard(base, navigationStyle, material, dark, colorStyle) {
                                        Text(tr("searching", "正在搜索…"), modifier = Modifier.padding(20.dp), style = MiuixTheme.textStyles.body2)
                                    }
                                }
                            } else if (snapshot.query.isBlank() || (!snapshot.searching && snapshot.results.isEmpty())) {
                                item("message") {
                                    SearchMessageCard(base, navigationStyle, material, dark, colorStyle, searchEmptyMessage(snapshot, filters.cloud))
                                }
                            } else if (!snapshot.searching) items(snapshot.results, key = { it.key }) { result ->
                                SearchResultCard(base, navigationStyle, material, dark, colorStyle,
                                    result, resultEnabled(result), onResultClick, onResultMore)
                            }
                        }
                    }
                }
            }
        }
        // Unmasked cards remain available to the field and progressive header material.
        if (LocalAdvancedMaterialEnabled.current) {
            Box(
                Modifier.fillMaxWidth().height(headerBottom + 48.dp)
                    .graphicsLayer { alpha = contentAlpha }
                    .drawPlainBackdrop(
                        backdrop = foregroundBackdrop, shape = { RectangleShape },
                        effects = {
                            blur(3.6.dp.toPx())
                            runtimeShaderEffect("search-header-fade", SearchHeaderFadeShader, "content") {
                                setFloatUniform("height", size.height)
                                setFloatUniform("fadeHeight", 104.dp.toPx())
                            }
                        },
                    ),
            )
        }
        // Results scroll behind the header. A surface scrim keeps the stacked filter
        // rows legible instead of letting cards show through the gaps between pills.
        val scrimHeight = headerBottom + 18.dp
        Box(
            Modifier.fillMaxWidth().height(scrimHeight)
                .graphicsLayer { alpha = contentAlpha }
                .background(
                    Brush.verticalGradient(
                        0f to surface,
                        (headerBottom / scrimHeight).coerceIn(0f, 1f) to surface,
                        1f to surface.copy(alpha = 0f),
                    ),
                ),
        )
        if (!carLandscape) {
            Text(searchTitle,
                modifier = Modifier.offset(y = topInset + 12.dp).fillMaxWidth().height(40.dp)
                    .searchContentMotion(contentAlpha).wrapContentSize(Alignment.Center),
                style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.onSurface,
            )
        }
        NavigationAppSearchField(
            query = query, onQueryChange = onQueryChange,
            modifier = Modifier.offset(fieldLeft, fieldTop).width(fieldWidth)
                .searchContentMotion(contentAlpha)
                .searchGlass(foregroundBackdrop, RoundedCornerShape(50), surface, navigationStyle, material, dark, colorStyle),
            hint = tr("category_search_placeholder", "搜索歌曲、艺术家或专辑"),
            floating = false, drawSurface = false,
            requestFocus = interactionEnabled && expanded && progress > .96f, enabled = interactionEnabled && expanded && progress > .96f,
        )
        if (filterContent != null) {
            Box(
                Modifier.offset(x = filtersX, y = if (carLandscape) fieldTop else fieldTop + 64.dp)
                    .width(filtersWidth)
                    .onGloballyPositioned { filtersHeightPx = it.size.height }
                    .searchContentMotion(contentAlpha),
            ) {
                CompositionLocalProvider(LocalToolbarBackdrop provides foregroundBackdrop) { filterContent() }
            }
        }
    }
}

private fun searchEmptyMessage(snapshot: SearchResultsState, cloud: Boolean): String = when {
    snapshot.query.isBlank() -> if (cloud) {
        tr("category_search_start_cloud", "搜索云端歌曲、歌手或专辑")
    } else {
        tr("category_search_start", "搜索本地歌曲、歌手或专辑")
    }
    else -> tr("category_search_no_results", "没有找到匹配的音乐")
}

@Composable
private fun SearchMessageCard(
    base: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    message: String,
) {
    SearchGlassCard(base, navigationStyle, material, dark, colorStyle) {
        Text(
            message,
            modifier = Modifier.padding(20.dp),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SearchResultCard(
    base: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    result: HomeSearchResult,
    enabled: Boolean,
    onClick: (HomeSearchResult) -> Unit,
    onMore: (HomeSearchResult) -> (() -> Unit)?,
) {
    SearchGlassCard(base, navigationStyle, material, dark, colorStyle) {
        SearchResultPreference(
            result = result,
            enabled = enabled,
            onClick = { onClick(result) },
            onMore = onMore(result),
        )
    }
}

@Composable
private fun SearchResultPreference(
    result: HomeSearchResult,
    enabled: Boolean,
    onClick: () -> Unit,
    onMore: (() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val moreInteraction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else .38f
    val car = BuildConfig.CLIO_CAR_EDITION
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (car) 66.dp else 58.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(start = 10.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (result.artwork.isNotBlank()) {
            Artwork(
                result.artwork,
                Modifier.size(if (car) 52.dp else 46.dp),
                cornerRadius = 12.dp,
                adaptIrregular = false,
                lookupPlaceholder = false,
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(
                result.title,
                style = MiuixTheme.textStyles.body1,
                color = colors.onSurface.copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (result.description.isNotBlank() || result.showVipBadge) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (result.showVipBadge) {
                        SongVipBadge(colors.primary.copy(alpha = alpha))
                    }
                    if (result.description.isNotBlank()) {
                        Text(
                            result.description,
                            style = MiuixTheme.textStyles.footnote2,
                            color = colors.onSurfaceVariantSummary.copy(alpha = alpha),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (result.scopes.isNotBlank()) {
            Text(
                result.scopes,
                modifier = Modifier.widthIn(max = 60.dp).padding(end = 4.dp),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary.copy(alpha = alpha),
                maxLines = 1,
            )
        }
        result.iconRes?.let { resource ->
            androidx.compose.foundation.Image(
                painter = painterResource(resource),
                contentDescription = null,
                modifier = Modifier.padding(horizontal = 4.dp).size(16.dp),
                colorFilter = ColorFilter.tint(colors.primary.copy(alpha = alpha)),
            )
        }
        Box(
            modifier = Modifier
                .size(if (car) 44.dp else 36.dp)
                .clip(CircleShape)
                .then(
                    if (onMore != null) {
                        Modifier.clickable(
                            interactionSource = moreInteraction,
                            indication = null,
                            enabled = enabled,
                            onClick = onMore,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = if (onMore != null) tr("song_actions", "歌曲操作") else null,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(colors.onSurfaceVariantSummary.copy(alpha = alpha)),
            )
        }
    }
}

private fun Modifier.searchContentMotion(alpha: Float): Modifier =
    graphicsLayer { this.alpha = alpha; translationY = (1f - alpha) * 18.dp.toPx() }
        .contentBlur(((1f - alpha) * 6f).dp)

/** 光学严格居中的 Clio 原创搜索图标：外包框 [5.1..18.9]，几何与视觉重心均落于 (12, 12)。 */
internal val ClioSearchIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ClioSearch",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 镜圈：圆心 (10.75, 10.75)，半径 5.65 -> 左/上边界 5.10，右/下边界 16.40
            moveTo(16.40f, 10.75f)
            arcTo(5.65f, 5.65f, 0f, isMoreThanHalf = true, isPositiveArc = true, 5.10f, 10.75f)
            arcTo(5.65f, 5.65f, 0f, isMoreThanHalf = true, isPositiveArc = true, 16.40f, 10.75f)
            close()
            // 手柄：从镜圈 45° 外缘 (14.82, 14.82) 延伸至 (18.90, 18.90)
            moveTo(14.82f, 14.82f)
            lineTo(18.90f, 18.90f)
        }
    }.build()
}

/** Fixed square measurement (or 1:1 container fill) and one circular surface for every search/close action. */
@Composable
internal fun SearchRoundButton(
    backdrop: Backdrop,
    size: Dp,
    primary: Boolean,
    closeProgress: Float,
    navigationStyle: String,
    icon: ImageVector? = null,
    iconRes: Int? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motionAlpha: Float = 1f,
    motionBlur: Dp = 0.dp,
    fillContainer: Boolean = false,
    onClick: () -> Unit,
) {
    val chromeStyle = resolveBottomBarChromeUiStyle(navigationStyle)
    if (iconRes == null && chromeStyle == AppUiStyle.ONE) {
        OneUiSearchButton(
            size = size,
            primary = primary,
            closeProgress = closeProgress,
            icon = icon,
            modifier = modifier,
            enabled = enabled,
            motionAlpha = motionAlpha,
            onClick = onClick,
        )
        return
    }
    if (iconRes == null && chromeStyle == AppUiStyle.MATERIAL) {
        MaterialExpressiveSearchButton(
            size = size,
            primary = primary,
            closeProgress = closeProgress,
            icon = icon,
            modifier = modifier,
            enabled = enabled,
            motionAlpha = motionAlpha,
            onClick = onClick,
        )
        return
    }
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val colorStyle = LocalAppInterfaceStyle.current == AppInterfaceStyle.COLOR
    val dark = MiuixTheme.colorScheme.surface.luminance() < .5f
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "searchActionHighlight")
    val highlightAlpha = material.light(when (navigationStyle) {
        "color_os" -> if (colorStyle) .92f else .70f
        "liquid_glass" -> Highlight.Default.alpha
        "harmony_os_floating" -> (if (dark) .78f else .96f) * (.72f + .28f * press)
        "hyper_os_floating" -> if (dark) .78f else .96f
        else -> .70f
    })
    val scope = rememberCoroutineScope()
    val drag = remember(scope) {
        DampedDragAnimation(scope, 0f, -1f..1f, .001f, 1f, 1.08f,
            onDragStopped = { animateToValue(0f) },
            onDrag = { size, amount -> updateValue((targetValue + amount.x / size.width.coerceAtLeast(1)).coerceIn(-1f, 1f)) })
    }
    val highlight = remember(scope) { InteractiveHighlight(scope) { size, offset ->
        Offset(offset.x.coerceIn(0f, size.width), offset.y.coerceIn(0f, size.height))
    } }
    val liquid = navigationStyle == "liquid_glass"
    val harmony = navigationStyle == "harmony_os_floating"
    val floating = harmony || navigationStyle == "hyper_os_floating"
    val advancedMaterial = LocalAdvancedMaterialEnabled.current
    val useEffects = advancedMaterial && isRuntimeShaderSupported()
    // Match CustomNavigation's container, including the material preference multipliers.
    // Search fields/cards deliberately keep their own searchGlass recipe.
    val baseTint = when {
        primary -> MiuixTheme.colorScheme.primary.copy(alpha = if (useEffects) .42f else 1f)
        !advancedMaterial -> if (dark) Color(0xFF242424) else Color(0xFFF5F5F5)
        liquid -> (if (dark) Color(0xFF121212) else Color(0xFFFAFAFA)).copy(alpha = .4f)
        !useEffects -> (if (dark) Color(0xFF242424) else Color(0xFFF5F5F5))
            .copy(alpha = if (dark) .88f else .82f)
        else -> (if (dark) Color.Black else Color(0xFFF5F5F5))
            .copy(alpha = if (harmony) { if (dark) .36f else .48f } else { if (dark) .30f else .42f })
    }
    val tint = if (advancedMaterial) baseTint.copy(alpha = material.alpha(baseTint.alpha)) else baseTint
    val surface = if (useEffects) Modifier.drawBackdrop(
        backdrop = backdrop, shape = { CircleShape },
        effects = {
            vibrancy()
            blur((if (colorStyle) 16f else if (liquid) 3f * 8f / 18f else 18f * if (harmony) .29f else .24f).dp.toPx() * material.blur / 100f)
            val boost = if (harmony) 1f + .3f * press * material.pressBoost / 100f else 1f
            val minDim = this.size.minDimension
            val rawHeight = (if (liquid) 24.dp else 16.dp).toPx() * boost * material.thickness / 100f
            val rawAmount = if (colorStyle) 0f else (if (liquid) 24.dp else 32.dp).toPx() * boost * material.refraction / 100f
            lens(
                safeLiquidLensHeightPx(rawHeight, minDim, maxRatio = if (liquid) 0.40f else 0.44f),
                safeLiquidLensAmountPx(rawAmount, minDim, maxRatio = if (liquid) 0.42f else 0.56f),
                depthEffect = !liquid,
                chromaticAberration = material.dispersion ?: false,
            )
        },
        highlight = { Highlight.Default.copy(alpha = highlightAlpha) },
        shadow = { Shadow.Default }, innerShadow = null,
        layerBlock = {
            scaleX = drag.scaleX
            scaleY = drag.scaleY
            translationX = drag.value * 5.dp.toPx()
        },
        onDrawSurface = {
            drawRect(tint)
            // 液态玻璃圆钮中心径向亮度护底：当浅色主页压在深灰/深色卡片上时稳住图标可读性，
            // 同时外缘自然淡出，完整保留边缘折射和高光轮廓。
            if (liquid && !primary) {
                val coreColor = if (dark) Color(0xFF141518) else Color.White
                val coreCenterAlpha = (if (dark) 0.36f else 0.44f) * (material.opacity / 100f).coerceIn(0.75f, 1.2f)
                val coreEdgeAlpha = if (dark) 0.04f else 0.06f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to coreColor.copy(alpha = coreCenterAlpha.coerceIn(0f, 0.58f)),
                        0.60f to coreColor.copy(alpha = (coreCenterAlpha * 0.80f).coerceIn(0f, 0.48f)),
                        0.88f to coreColor.copy(alpha = coreEdgeAlpha),
                        1.0f to Color.Transparent,
                        center = Offset(this.size.width / 2f, this.size.height / 2f),
                        radius = this.size.minDimension / 2f,
                    ),
                )
            }
        },
    ) else Modifier.background(tint, CircleShape)
    val outerShadow = if (floating) Modifier.shadow(
        elevation = 6.dp, shape = CircleShape, clip = false,
        ambientColor = Color.Black.copy(alpha = .35f), spotColor = Color.Black.copy(alpha = .35f),
    ) else Modifier
    val iconColor = when {
        primary -> MiuixTheme.colorScheme.onPrimary
        liquid -> if (dark) Color(0xFFF5F7FA) else Color(0xFF121316)
        else -> MiuixTheme.colorScheme.onSurface
    }
    val resolvedIcon = icon ?: if (liquid) ClioSearchIcon else MiuixIcons.Regular.Search
    val iconDrawSize = if (liquid && iconRes == null) 22.dp else 24.dp
    val iconBlur = sin(PI.toFloat() * closeProgress).coerceAtLeast(0f) * 5f
    // Unbounded blur still records its input within the layer's rectangular bounds.
    // Reserve space BEFORE that recording for Shadow.Default (24dp blur, 4dp offset)
    // and the animated blur. Keep the measured anchor and interactive circle unchanged.
    val shadowSpace = 64.dp
    val renderButton: @Composable BoxScope.(Dp) -> Unit = { actualSize ->
        Box(
            Modifier.matchParentSize().wrapContentSize(Alignment.Center, unbounded = true)
                .requiredSize(actualSize + shadowSpace * 2)
                .graphicsLayer { alpha = motionAlpha }
                .contentBlur(motionBlur, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                .padding(shadowSpace)
                .then(outerShadow).then(surface)
                .clip(CircleShape).then(drag.modifier).then(highlight.gestureModifier).then(highlight.modifier)
                .clickable(enabled = enabled, interactionSource = interactions, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (iconRes != null) {
                androidx.compose.foundation.Image(painterResource(iconRes), tr("next_track", "下一曲"),
                    Modifier.size(24.dp).graphicsLayer { alpha = 1f - closeProgress }.contentBlur(iconBlur.dp),
                    colorFilter = ColorFilter.tint(iconColor))
            } else {
                Icon(resolvedIcon, if (closeProgress < .5f) tr("category_search_open", "搜索音乐") else null,
                    Modifier.size(iconDrawSize).graphicsLayer { alpha = 1f - closeProgress }.contentBlur(iconBlur.dp), tint = iconColor)
            }
            Icon(MiuixIcons.Regular.Close, if (closeProgress >= .5f) tr("category_search_close", "关闭搜索") else null,
                Modifier.size(24.dp).graphicsLayer { alpha = closeProgress }.contentBlur(iconBlur.dp), tint = iconColor)
        }
    }
    if (fillContainer) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            renderButton(minOf(maxWidth, maxHeight))
        }
    } else {
        Box(modifier.requiredSize(size)) {
            renderButton(size)
        }
    }
}

@Composable
private fun Modifier.searchGlass(
    backdrop: Backdrop,
    shape: Shape,
    surfaceColor: Color,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
): Modifier {
    if (navigationStyle == "material") {
        val tone = if (dark) Color(0xFF282430) else Color(0xFFECE6F0)
        return shadow(6.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) .4f else .15f), spotColor = Color.Black.copy(alpha = if (dark) .4f else .15f))
            .background(tone, shape)
    }
    if (!LocalAdvancedMaterialEnabled.current) {
        val solidTone = if (dark) Color(0xFF242424) else Color(0xFFF5F5F5)
        return background(solidTone, shape)
    }
    val spec = resolveFloatingGlassMaterialSpec(navigationStyle, material, dark, colorStyle)
    val tint = surfaceColor.copy(alpha = spec.surfaceAlpha)
    return if (isRuntimeShaderSupported()) drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = {
            vibrancy()
            blur(spec.blurRadius.toPx())
            lens(
                spec.refractionHeight.toPx(),
                spec.refractionAmount.toPx(),
                depthEffect = spec.depthEffect,
                chromaticAberration = spec.chromaticAberration,
            )
        },
        highlight = { Highlight.Default.copy(alpha = spec.highlightAlpha) },
        shadow = { Shadow.Default.copy(radius = 8.dp, alpha = .12f) }, innerShadow = null,
        onDrawSurface = { drawRect(tint) },
    ) else background(tint, shape)
}

@Composable
private fun SearchGlassCard(
    backdrop: Backdrop,
    navigationStyle: String,
    material: NavigationMaterial,
    dark: Boolean,
    colorStyle: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (navigationStyle == "one" || LocalAppUiStyle.current == AppUiStyle.ONE) {
        val palette = rememberActiveOneUiPalette()
        val oneShape = RoundedCornerShape(OneUiCardRadius)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(BorderStroke(0.75.dp, Color(palette.divider)), oneShape),
            cornerRadius = OneUiCardRadius,
            colors = CardDefaults.defaultColors(color = Color(palette.card)),
            content = content,
        )
        return
    }
    if (navigationStyle == "material" || LocalAppUiStyle.current == AppUiStyle.MATERIAL) {
        val scheme = rememberActiveExpressiveScheme()
        val m3Shape = RoundedCornerShape(24.dp)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = .28f)), m3Shape),
            cornerRadius = 24.dp,
            colors = CardDefaults.defaultColors(color = scheme.surfaceContainerLow),
            content = content,
        )
        return
    }
    val shape = RoundedCornerShape(22.5.dp)
    val scope = rememberCoroutineScope()
    val highlight = remember(scope) { InteractiveHighlight(scope) { size, offset ->
        Offset(offset.x.coerceIn(0f, size.width), offset.y.coerceIn(0f, size.height))
    } }
    val surface = MiuixTheme.colorScheme.surfaceContainer
    Card(modifier = Modifier.fillMaxWidth().searchGlass(backdrop, shape, surface, navigationStyle, material, dark, colorStyle)
        .clip(shape).then(highlight.gestureModifier).then(highlight.modifier),
        cornerRadius = 22.5.dp, colors = CardDefaults.defaultColors(color = Color.Transparent), content = content)
}

internal const val SearchHeaderFadeShader = """
uniform shader content;
uniform float height;
uniform float fadeHeight;
half4 main(float2 coord) {
    return content.eval(coord) * half(smoothstep(height, height - fadeHeight, coord.y));
}
"""

internal fun searchPhase(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
