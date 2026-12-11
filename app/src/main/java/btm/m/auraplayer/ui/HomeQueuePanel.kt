// SPDX-License-Identifier: GPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.Song
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 横屏首页左侧的播放队列面板。
 *
 * 只负责展示与跳转：不改变播放列表本身，点击某一行走 [AuraViewModel.queueTo]，
 * 与播放页、悬浮队列共用同一份 `model.queue`，所以三处永远同步。
 */
@Composable
fun HomeQueuePanel(
    model: AuraViewModel,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    // 嵌入左侧栏时不要再套一层卡片底，否则变成卡片套卡片。
    ownSurface: Boolean = true,
) {
    val queue = model.queue
    val currentIndex = model.queueIndex
    val current = model.current
    val listState = rememberLazyListState()
    val scheme = MiuixTheme.colorScheme

    // 切歌时若当前曲目不在可视范围，把面板滚过去，避免长队列里看不见正在播放的那首。
    LaunchedEffect(currentIndex, queue.size) {
        if (currentIndex !in queue.indices) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == currentIndex }
        if (!visible) listState.animateScrollToItem(currentIndex)
    }

    Column(
        modifier
            .then(if (ownSurface) Modifier.clip(RoundedCornerShape(24.dp)).background(scheme.surfaceContainer) else Modifier)
            .padding(top = topInset)
            .padding(horizontal = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("play_queue", "播放队列"),
                modifier = Modifier.weight(1f),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${queue.size} ${tr("songs_unit", "首")}",
                fontSize = 12.sp,
                color = scheme.onSurfaceVariantSummary,
            )
        }

        if (queue.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    tr("queue_empty", "队列为空"),
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariantSummary,
                )
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(queue, key = { index, song -> "${song.key}#$index" }) { index, song ->
                    QueuePanelRow(
                        song = song,
                        isCurrent = current?.key == song.key && index == currentIndex,
                        onClick = { model.queueTo(index) },
                    )
                }
                item { Spacer(Modifier.height(10.dp)) }
            }
        }
    }
}

@Composable
private fun QueuePanelRow(
    song: Song,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val highlight by animateFloatAsState(if (isCurrent) 1f else 0f, label = "queueRowHighlight")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.primary.copy(alpha = 0.12f * highlight))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            uri = song.artwork,
            modifier = Modifier.size(40.dp),
            cornerRadius = 10.dp,
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                song.title,
                fontSize = 13.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCurrent) scheme.primary else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                song.artist,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
