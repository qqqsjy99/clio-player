// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * 集合内搜索的不可变请求快照，包含曲目列表引用、查询词与分页版本号。
 */
internal data class PlaylistSearchSnapshot(
    val tracks: List<Song>,
    val query: String,
    val paginationVersion: Int = tracks.size,
)

/**
 * 在后台协程执行集合过滤的纯计算入口：
 * - 空查询直接原样返回原列表，避免多余扫描和分配；
 * - 过滤循环内响应协程取消，长列表连打时可及时中止过期任务；
 * - 匹配规则与 filterPlaylistSongs 完全等价（空白分词、全词命中、四字段 Unicode 大小写不敏感）。
 */
internal suspend fun filterPlaylistSongsCancellable(
    songs: List<Song>,
    query: String,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): List<Song> {
    val terms = splitPlaylistSearchTerms(query)
    if (terms.isEmpty() || songs.isEmpty()) return songs
    return withContext(dispatcher) {
        val result = ArrayList<Song>()
        for (index in songs.indices) {
            if ((index and 0x3F) == 0) {
                coroutineContext.ensureActive()
            }
            val song = songs[index]
            if (matchesPlaylistSearchTerms(song, terms)) {
                result.add(song)
            }
        }
        result
    }
}

/**
 * 将长列表过滤移出 Compose 组合阶段：
 * - 空查询或空列表同步返回，保证零延迟与列表状态/滚动位置连续；
 * - 非空查询在后台 Dispatchers.Default 协程中对 (tracks, query, paginationVersion) 快照执行，
 *   输入或分页更新时自动取消前序任务，发布前再次核对当前快照是否仍为最新。
 */
@Composable
internal fun rememberFilteredPlaylistSongs(
    tracks: List<Song>,
    query: String,
    paginationVersion: Int = tracks.size,
    scopeKey: Any? = Unit,
): List<Song> {
    val latestQuery by rememberUpdatedState(query)
    val latestPaginationVersion by rememberUpdatedState(paginationVersion)
    val latestScopeKey by rememberUpdatedState(scopeKey)

    var asyncResult by remember(scopeKey) { mutableStateOf<List<Song>>(if (query.isBlank()) tracks else emptyList()) }
    var asyncHasResult by remember(scopeKey) { mutableStateOf(query.isBlank()) }

    LaunchedEffect(scopeKey, tracks, query, paginationVersion) {
        if (query.isBlank()) {
            asyncResult = tracks
            asyncHasResult = true
            return@LaunchedEffect
        }
        if (tracks.isEmpty()) {
            asyncResult = emptyList()
            asyncHasResult = true
            return@LaunchedEffect
        }
        val snapshot = PlaylistSearchSnapshot(tracks, query, paginationVersion)
        val computed = try {
            filterPlaylistSongsCancellable(snapshot.tracks, snapshot.query, Dispatchers.Default)
        } catch (e: CancellationException) {
            throw e
        }
        // 发布前只校验查询/分页/作用域是否仍为最新；tracks 内容变化会取消本协程，
        // 等值但引用不同的新列表不应丢弃已经算好的等价结果。
        if (latestScopeKey == scopeKey &&
            latestQuery == snapshot.query &&
            latestPaginationVersion == snapshot.paginationVersion
        ) {
            asyncResult = computed
            asyncHasResult = true
        }
    }

    return when {
        query.isBlank() -> tracks
        tracks.isEmpty() -> emptyList()
        asyncHasResult -> asyncResult
        else -> emptyList()
    }
}

// 与旧版 `query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }` 完全一致的 ASCII 空白分词，
// 避免 Unicode 空白（如 NBSP）在多词匹配时产生行为差异。
private val PLAYLIST_SEARCH_WHITESPACE = Regex("\\s+")

internal fun splitPlaylistSearchTerms(query: String): List<String> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return emptyList()
    return trimmed.split(PLAYLIST_SEARCH_WHITESPACE).filter { it.isNotEmpty() }
}

internal fun matchesPlaylistSearchTerms(song: Song, terms: List<String>): Boolean {
    for (termIndex in terms.indices) {
        val term = terms[termIndex]
        val hit = song.title.contains(term, ignoreCase = true) ||
            song.artist.contains(term, ignoreCase = true) ||
            song.album.contains(term, ignoreCase = true) ||
            song.albumArtist.contains(term, ignoreCase = true)
        if (!hit) return false
    }
    return true
}
