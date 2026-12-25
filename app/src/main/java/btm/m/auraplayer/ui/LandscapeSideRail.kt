// SPDX-License-Identifier: GPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.Song
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 横屏左侧栏：顶部固定 Clio 标识 + 主分栏切换，下面是**一个**滚动区，
 * 依次是当前分栏的分类/入口和播放队列。
 *
 * 刻意只用一层滚动：横屏高度本来就矮，分类区和队列各占一个滚动容器会互相挤，
 * 实测会把「功能入口」裁在边界上。
 */
@Composable
fun LandscapeSideRail(
    model: AuraViewModel,
    selectedTab: Int,
    onSettings: () -> Unit,
    onSearch: () -> Unit,
    onSearchAnchorBounds: ((Rect) -> Unit)? = null,
    pager: PagerState?,
    onPage: (Int) -> Unit,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
    ambient: Boolean = false,
) {
    val scheme = MiuixTheme.colorScheme
    val car = BuildConfig.CLIO_CAR_EDITION
    val settings = model.settings.value
    val queue = model.queue
    val currentIndex = model.queueIndex
    val current = model.current
    val listState = rememberLazyListState()

    // 不要在这里自动滚动队列：分类段占多少项是变化的，用固定 HEADER_ITEMS 估算会滚到错的位置，
    // 表现就是「点一首歌，列表自己乱跳」。当前曲目靠高亮标记就够了。

    // 详情页横屏时整窗共用一层封面模糊背景，侧栏只留半透明 scrim 保证文字可读，
    // 不再用实色 surfaceContainer 把左栏和右栏切成两块。
    val darkBackground = scheme.surface.luminance() < .5f
    val railBackground = if (ambient) {
        scheme.surfaceContainer.copy(alpha = if (darkBackground) .50f else .42f)
    } else {
        scheme.surfaceContainer
    }
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(railBackground)
            // 侧栏背景本身没有手势，横向拖动会穿透到下层主分栏 pager
            // （表现就是「在分类条上滑一下就切了首页/云端/本地」）。这里吃掉横向拖动。
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> change.consume() }
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = if (car) 16.dp else 14.dp, end = 8.dp, top = if (car) 14.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Clio Player",
                modifier = Modifier.weight(1f),
                fontSize = if (car) 18.sp else 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            RailIconButton(
                MiuixIcons.Regular.Search,
                tr("search", "搜索"),
                onSearch,
                modifier = if (onSearchAnchorBounds != null) {
                    Modifier.onGloballyPositioned { onSearchAnchorBounds(it.boundsInWindow()) }
                } else {
                    Modifier
                },
            )
            RailIconButton(MiuixIcons.Regular.Settings, tr("settings", "设置"), onSettings)
        }

        // 主分栏切换已回到右下角导航栏，这里不再重复一遍。

        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (selectedTab) {
                0 -> {
                    if (pager != null && !settings.cloudDisabled && settings.homeContent == "split") {
                        item { RailSectionTitle(tr("home_section", "首页内容")) }
                        item {
                            RailSegmented(
                                labels = listOf(tr("netease", "网易云音乐"), tr("qq_music", "QQ音乐")),
                                selected = pager.settledPage,
                                pager = pager,
                                onSelected = onPage,
                            )
                        }
                    }
                }

                1 -> {
                    item { RailSectionTitle(tr("cloud_section", "云端分类")) }
                    if (pager != null) item {
                        RailSegmented(
                            labels = listOf(
                                tr("cloud_general_section", "通用"),
                                tr("netease_short", "网易云"),
                                tr("qq_short", "QQ"),
                            ),
                            selected = pager.settledPage,
                            pager = pager,
                            onSelected = onPage,
                        )
                    }
                    item { RailSectionTitle(tr("cloud_entries", "功能入口")) }
                    item {
                        // 和上面的分类切换保持同一套芯片样式，两列排布，不再是一列文字行。
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                RailChip(tr("cloud_liked_shortcut", "喜欢的歌曲"), Modifier.weight(1f)) { open("cloud_library:favorites") }
                                RailChip(tr("playlists_short", "歌单"), Modifier.weight(1f)) { open("cloud_library:playlists") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                RailChip(tr("cloud_follows", "关注"), Modifier.weight(1f)) { open("cloud_follows") }
                                RailChip(tr("cloud_report", "听歌报告"), Modifier.weight(1f)) { open("cloud_report") }
                            }
                        }
                    }
                }

                2 -> {
                    item { RailSectionTitle(tr("local_section", "本地分类")) }
                    if (pager != null) item {
                        RailSegmented(
                            labels = listOf(
                                tr("songs", "单曲"),
                                tr("albums", "专辑"),
                                tr("artist_short", "艺人"),
                                tr("playlist_short", "歌单"),
                            ),
                            selected = pager.settledPage,
                            pager = pager,
                            onSelected = onPage,
                        )
                    }
                    item {
                        Text(
                            tr("songs_unit_full", "共 %d 首").format(model.sortedSongs.size),
                            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 2.dp),
                            fontSize = if (car) 13.sp else 12.sp,
                            color = scheme.onSurfaceVariantSummary,
                            maxLines = 1,
                        )
                    }
                }
            }

            item { RailSectionTitle("${tr("play_queue", "播放队列")}  ·  ${queue.size}") }

            if (queue.isEmpty()) {
                item {
                    Text(
                        tr("queue_empty", "队列为空"),
                        modifier = Modifier.padding(start = 20.dp, top = 8.dp),
                        fontSize = if (car) 13.sp else 12.sp,
                        color = scheme.onSurfaceVariantSummary,
                    )
                }
            } else {
                itemsIndexed(queue, key = { index, song -> "${song.key}#$index" }) { index, song ->
                    RailQueueRow(
                        song = song,
                        isCurrent = current?.key == song.key && index == currentIndex,
                        onClick = { model.queueTo(index) },
                    )
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

/** 分类段占用的列表项数上界，用来把队列 index 换算回列表位置。 */
private const val HEADER_ITEMS = 12

@Composable
private fun RailSectionTitle(text: String) {
    val car = BuildConfig.CLIO_CAR_EDITION
    Text(
        text,
        modifier = Modifier.padding(start = if (car) 16.dp else 14.dp, top = if (car) 10.dp else 8.dp, bottom = if (car) 5.dp else 3.dp),
        fontSize = if (car) 13.sp else 11.sp,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 侧栏分类条：直接用竖屏那套 SoftGlassHeaderTabs。
 *
 * 自己手写会丢三样东西——拖拽切换、和 pager 联动的液态指示器、以及材质玻璃底，
 * 之前那版就是这样「点着滞后、还压字」的。这里一律复用，不再另起一套。
 */
@Composable
private fun RailSegmented(
    labels: List<String>,
    selected: Int,
    pager: PagerState? = null,
    onSelected: (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    Box(Modifier.fillMaxWidth()) {
        SoftGlassHeaderTabs(
            tabs = labels,
            selected = selected,
            pager = pager,
            compactLabels = labels.size > 3,
            usePageMargin = !BuildConfig.CLIO_CAR_EDITION,
            onSelected = onSelected,
        )
    }
}

/** 与分类切换同一套外观的入口芯片。 */
@Composable
private fun RailChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Box(
        modifier
            .clip(RoundedCornerShape(if (BuildConfig.CLIO_CAR_EDITION) 12.dp else 10.dp))
            .background(scheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = if (BuildConfig.CLIO_CAR_EDITION) 11.dp else 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            fontSize = if (BuildConfig.CLIO_CAR_EDITION) 13.sp else 11.5.sp,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RailEntry(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = if (BuildConfig.CLIO_CAR_EDITION) 9.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            fontSize = if (BuildConfig.CLIO_CAR_EDITION) 13.5.sp else 12.5.sp,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RailQueueRow(song: Song, isCurrent: Boolean, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val car = BuildConfig.CLIO_CAR_EDITION
    val highlight by animateFloatAsState(if (isCurrent) 1f else 0f, label = "railQueueHighlight")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = if (car) 12.dp else 10.dp)
            .clip(RoundedCornerShape(if (car) 12.dp else 10.dp))
            .background(scheme.primary.copy(alpha = 0.12f * highlight))
            .clickable(onClick = onClick)
            .padding(horizontal = if (car) 8.dp else 6.dp, vertical = if (car) 7.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(song.artwork, Modifier.size(if (car) 40.dp else 34.dp), cornerRadius = if (car) 10.dp else 9.dp)
        Column(Modifier.weight(1f).padding(start = if (car) 10.dp else 8.dp)) {
            Text(
                song.title,
                fontSize = if (car) 14.sp else 12.5.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCurrent) scheme.primary else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                song.artist,
                fontSize = if (car) 12.sp else 10.5.sp,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RailIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val car = BuildConfig.CLIO_CAR_EDITION
    Box(
        modifier.size(if (car) 48.dp else 34.dp).clip(RoundedCornerShape(if (car) 12.dp else 10.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.size(if (car) 22.dp else 19.dp))
    }
}
