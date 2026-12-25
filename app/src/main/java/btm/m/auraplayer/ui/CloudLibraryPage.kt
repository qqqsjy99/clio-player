package btm.m.auraplayer.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.R
import btm.m.auraplayer.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val CloudLibraryRecentTab = 0
internal const val CloudLibraryFavoriteTab = 1
internal const val CloudLibraryAlbumTab = 2
internal const val CloudLibraryArtistTab = 3
internal const val CloudLibraryPlaylistTab = 4

internal fun cloudLibraryTabFor(kind: String): Int = when (kind) {
    "favorites" -> CloudLibraryFavoriteTab
    "albums" -> CloudLibraryAlbumTab
    "artists" -> CloudLibraryArtistTab
    "playlists" -> CloudLibraryPlaylistTab
    else -> CloudLibraryRecentTab
}

@Composable
internal fun CloudGeneralPane(model: AuraViewModel, padding: PaddingValues, openLibrary: (String) -> Unit, showShortcuts: Boolean) {
    val revision = model.cloudLibrary.revision
    val recent = remember(revision) { model.cloudLibrary.recentSongs() }
    val favorites = rememberUnifiedFavorites(model)
    val albums = remember(revision, model.subscribedAlbums) { model.cloudLibraryAlbums() }
    val artists = remember(revision, model.cloudFollowedArtists) { model.cloudLibraryArtists() }
    val playlists = remember(revision) { model.cloudLibrary.playlists() }
    val likedPlaylist = model.cloudPlaylists.firstOrNull {
        it.specialType == 5 && it.creatorId == model.account?.userId
    }
    val favoriteCount = remember(
        revision, model.cloudPlaylists, model.cloudLikedIds, model.cloudLikesReady, model.account?.userId,
    ) { model.cloudLibraryFavoriteCount() }
    var creating by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(model.account?.userId, likedPlaylist?.id) {
        if (model.account == null) return@LaunchedEffect
        if (likedPlaylist != null && model.unifiedLikedContent == null) {
            model.loadUnifiedLikedSongs(likedPlaylist)
        }
        model.refreshCloudFollowedArtists()
        if (model.subscribedAlbums.isEmpty() && !model.subscribedAlbumsLoading) {
            model.loadMoreSubscribedAlbums(reset = true)
        }
    }

    var pullRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(pullRefreshing) {
        if (!pullRefreshing) return@LaunchedEffect
        val start = System.currentTimeMillis()
        try {
            model.refreshLibrary()
            model.refreshCloud()
            model.refreshCloudFollowedArtists()
            delay(80L)
            snapshotFlow { model.cloudPlaylistsLoading || model.subscribedAlbumsLoading || model.qqLoading }.first { !it }
            val elapsed = System.currentTimeMillis() - start
            if (elapsed < 350L) delay(350L - elapsed)
        } finally {
            pullRefreshing = false
        }
    }

    val generalList: @Composable () -> Unit = {
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showShortcuts) item("shortcuts") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CloudLibraryShortcut(tr("cloud_liked_shortcut", "喜欢的歌曲"), favoriteCount, MiuixIcons.Regular.Favorites, Modifier.weight(1f)) { openLibrary("favorites") }
                    CloudLibraryShortcut(tr("albums", "专辑"), albums.size, MiuixIcons.Regular.Album, Modifier.weight(1f)) { openLibrary("albums") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CloudLibraryShortcut(tr("artists", "艺人"), artists.size, MiuixIcons.Regular.ContactsCircle, Modifier.weight(1f)) { openLibrary("artists") }
                    CloudLibraryShortcut(tr("playlists_short", "歌单"), playlists.size, MiuixIcons.Regular.Playlist, Modifier.weight(1f)) { openLibrary("playlists") }
                }
            }
        }
        item("recent_header") {
            CloudSectionHeader(tr("recently_played_short", "最近播放"), onAll = { openLibrary("recent") })
        }
        if (recent.isEmpty()) item("empty_recent") { CloudLibraryEmpty(tr("cloud_library_recent_empty", "还没有播放在线歌曲")) }
        itemsIndexed(recent.take(3), key = { _, song -> "recent:${song.key}" }) { index, song ->
            CloudLibraryTrack(model, song, recentTrackMotion(), promoted = index == 0) { model.play(recent, index) }
        }
        item("playlist_header") {
            CloudSectionHeader(tr("cloud_library_playlists", "我的在线歌单"), onAll = { openLibrary("playlists") }, onAdd = { creating = true })
        }
        if (playlists.isEmpty()) item("empty_playlists") { CloudLibraryEmpty(tr("cloud_library_playlists_empty", "还没有在线歌单")) }
        items(playlists.take(3), key = { "playlist:${it.id}" }) { playlist -> CloudPlaylistRow(model, playlist) }
    }
    }
    if (!BuildConfig.CLIO_CAR_EDITION) {
        TwoStagePullRefreshSearchLayout(
            isRefreshing = pullRefreshing,
            onRefresh = { pullRefreshing = true },
            contentPadding = padding,
            topAppBarScrollBehavior = LocalPageScroll.current,
            content = generalList,
        )
    } else {
        generalList()
    }
    if (creating) CloudPlaylistNameDialog(onDismiss = { creating = false }) { name ->
        model.createCloudLibraryPlaylist(name)
        creating = false
    }
}

@Composable
private fun CloudLibraryShortcut(title: String, count: Int, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier.heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(icon, null, Modifier.size(21.dp), colorFilter = ColorFilter.tint(colors.primary))
        Text(title, Modifier.weight(1f), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(count.toString(), style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
    }
}

@Composable
private fun CloudSectionHeader(title: String, onAll: () -> Unit, onAdd: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)
        if (onAdd != null) IconButton(onAdd, Modifier.size(44.dp)) {
            Image(MiuixIcons.Regular.Add, tr("new_cloud_playlist", "新建在线歌单"), Modifier.size(22.dp), colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.primary))
        }
        Text(
            tr("view_all", "查看全部"),
            Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onAll).padding(horizontal = 10.dp, vertical = 13.dp),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun CloudLibraryPage(model: AuraViewModel, padding: PaddingValues, tab: Int, active: Boolean) {
    val revision = model.cloudLibrary.revision
    var query by rememberSaveable(tab) { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CloudLibraryPlaylist?>(null) }
    var deleting by remember { mutableStateOf<CloudLibraryPlaylist?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val recent = tab == CloudLibraryRecentTab
    val likedPlaylist = model.cloudPlaylists.firstOrNull { it.specialType == 5 && it.creatorId == model.account?.userId }
    val likedContent = model.unifiedLikedContent
    val tracks = when (tab) {
        CloudLibraryRecentTab -> remember(revision) { model.cloudLibrary.recentSongs() }
        CloudLibraryFavoriteTab -> rememberUnifiedFavorites(model)
        else -> emptyList()
    }
    val tracksShown = rememberFilteredPlaylistSongs(
        tracks = tracks,
        query = query,
        paginationVersion = tracks.size,
        scopeKey = tab to model.account?.userId,
    )
    val albums = remember(tab, revision, model.subscribedAlbums) { if (tab == CloudLibraryAlbumTab) model.cloudLibraryAlbums() else emptyList() }
    val artists = remember(tab, revision, model.cloudFollowedArtists) { if (tab == CloudLibraryArtistTab) model.cloudLibraryArtists() else emptyList() }
    val playlists = remember(tab, revision) { if (tab == CloudLibraryPlaylistTab) model.cloudLibrary.playlists() else emptyList() }
    LaunchedEffect(active, tab, model.account?.userId) {
        if (active && tab == CloudLibraryArtistTab) model.refreshCloudFollowedArtists()
    }
    LaunchedEffect(active, tab, likedPlaylist?.id) {
        if (active && tab == CloudLibraryFavoriteTab && likedPlaylist != null) model.loadUnifiedLikedSongs(likedPlaylist)
    }

    key(tab) {
        val listState = rememberLazyListState()
        val firstTrackKey = tracksShown.firstOrNull()?.key
        var previousFirstTrackKey by remember(query) { mutableStateOf(firstTrackKey) }
        SideEffect {
            if (recent && firstTrackKey != null && firstTrackKey != previousFirstTrackKey) {
                val firstVisibleIndex = listState.firstVisibleItemIndex
                val anchoredTrack = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleIndex }
                if (firstVisibleIndex > 1 && anchoredTrack?.key == firstTrackKey) {
                    listState.requestScrollToItem(firstVisibleIndex, listState.firstVisibleItemScrollOffset)
                }
            }
            previousFirstTrackKey = firstTrackKey
        }
        LazyColumn(pageContentModifier(), state = listState, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (tab) {
                CloudLibraryRecentTab, CloudLibraryFavoriteTab -> {
                    if (tracks.isNotEmpty() || query.isNotEmpty()) item("filter") {
                        CloudTrackToolbar(
                            query = query,
                            onQueryChange = { query = it },
                            canPlay = tracksShown.isNotEmpty(),
                            onPlay = { model.play(tracksShown) },
                            onShuffle = { model.play(tracksShown, shuffle = true) },
                            onClearHistory = if (recent) {{ clearing = true }} else null,
                        )
                    }
                    if (tracksShown.isEmpty() && (recent || likedContent?.loading != true && likedContent?.failed != true)) item("empty") {
                        CloudLibraryEmpty(when {
                            query.isNotBlank() -> tr("no_search_results", "没有匹配的歌曲")
                            recent -> tr("cloud_library_recent_empty", "还没有播放在线歌曲")
                            else -> tr("cloud_library_favorites_empty", "还没有收藏在线歌曲")
                        })
                    }
                    itemsIndexed(tracksShown, key = { _, song -> song.key }) { index, song ->
                        CloudLibraryTrack(model, song, if (recent) recentTrackMotion() else Modifier, promoted = recent && index == 0) {
                            model.play(tracksShown, index)
                        }
                    }
                    if (active && !recent && likedPlaylist != null && likedContent != null &&
                        (likedContent.loading || likedContent.failed || likedContent.hasMore)) item("more_liked") {
                        CloudPagingFooter(likedContent.loading, likedContent.failed) { model.loadUnifiedLikedSongs(likedPlaylist, loadMore = true) }
                    }
                }
                CloudLibraryAlbumTab -> {
                    if (albums.isEmpty()) item("empty") { CloudLibraryEmpty(tr("cloud_library_albums_empty", "还没有收藏专辑")) }
                    items(albums, key = { it.key }) { album ->
                        CloudCatalogRow(album.title, album.artist, album.artwork, model.app.providers.providerName(album.provider), false) { model.openCloudLibraryAlbum(album) }
                    }
                    if (active && model.account != null && (model.subscribedAlbumsLoading || model.subscribedAlbumsHasMore || model.subscribedAlbumsFailed)) item("pagination") {
                        CloudPagingFooter(model.subscribedAlbumsLoading, model.subscribedAlbumsFailed) { model.loadMoreSubscribedAlbums() }
                    }
                }
                CloudLibraryArtistTab -> {
                    if (artists.isEmpty()) item("empty") { CloudLibraryEmpty(tr("cloud_library_artists_empty", "还没有收藏艺人")) }
                    items(artists, key = { it.key }) { artist ->
                        CloudCatalogRow(artist.name, "", artist.artwork, model.app.providers.providerName(artist.provider), true) { model.openCloudLibraryArtist(artist) }
                    }
                }
                else -> {
                    item("create") {
                        GlassDialogButton({ editing = null; naming = true }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) {
                            Text(tr("new_cloud_playlist", "新建在线歌单"))
                        }
                    }
                    if (playlists.isEmpty()) item("empty") { CloudLibraryEmpty(tr("cloud_library_playlists_empty", "还没有在线歌单")) }
                    items(playlists, key = { it.id }) { playlist ->
                        CloudPlaylistRow(model, playlist, onRename = { editing = playlist; naming = true }, onDelete = { deleting = playlist })
                    }
                }
            }
        }
    }

    if (active && naming) CloudPlaylistNameDialog(editing?.name, onDismiss = { naming = false }) { name ->
        val playlist = editing
        if (playlist == null) model.createCloudLibraryPlaylist(name) else model.renameCloudLibraryPlaylist(playlist.id, name)
        naming = false
    }
    if (active && deleting != null) CloudLibraryConfirm(tr("delete_playlist", "删除歌单？"), deleting?.name.orEmpty(), tr("delete", "删除"), { deleting = null }) {
        deleting?.let { model.deleteCloudLibraryPlaylist(it.id) }
        deleting = null
    }
    if (active && clearing) CloudLibraryConfirm(tr("cloud_recent_clear", "清空最近播放"), tr("cloud_recent_clear_summary", "移除此设备的在线播放记录。"), tr("clear", "清空"), { clearing = false }) {
        model.cloudLibrary.clearRecent()
        clearing = false
    }
}

@Composable
private fun CloudTrackToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    canPlay: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onClearHistory: (() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val focus = LocalFocusManager.current
    val hint = tr("search_song", "搜索歌曲")
    val expressive = if (LocalAppUiStyle.current == AppUiStyle.MATERIAL) rememberActiveExpressiveScheme() else null
    val ink = expressive?.onSurface ?: colors.onSurface
    val secondaryInk = expressive?.onSurfaceVariant ?: colors.onSurfaceVariantSummary
    val surface = expressive?.surfaceContainer ?: colors.surfaceContainer
    val accent = expressive?.primary ?: colors.primary
    val actionShape = RoundedCornerShape(14.dp)
    val labelStyle = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium)
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().clip(actionShape).background(surface)
                .semantics { contentDescription = hint },
            singleLine = true,
            textStyle = labelStyle.copy(color = ink),
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(MiuixIcons.Regular.Search, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(secondaryInk))
                    Box(Modifier.weight(1f).padding(end = if (query.isEmpty()) 12.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(hint, color = secondaryInk, style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        input()
                    }
                    if (query.isNotEmpty()) {
                        IconButton({ onQueryChange("") }, Modifier.size(48.dp)) {
                            Image(MiuixIcons.Regular.Close, tr("category_search_clear", "清除"), Modifier.size(16.dp), colorFilter = ColorFilter.tint(secondaryInk))
                        }
                    }
                }
            },
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CloudTrackToolbarAction(
                tr("play_all", "播放全部"), R.drawable.ic_player_play, canPlay,
                expressive?.primaryContainer ?: colors.primaryContainer,
                expressive?.onPrimaryContainer ?: colors.onPrimaryContainer,
                Modifier.weight(1f), onPlay,
            )
            CloudTrackToolbarAction(
                tr("shuffle", "随机播放"), R.drawable.ic_player_shuffle, canPlay,
                surface, ink, Modifier.weight(1f), onShuffle,
            )
            if (onClearHistory != null) {
                Box(
                    Modifier.size(48.dp).clip(actionShape).background(surface)
                        .clickable(role = Role.Button, onClick = onClearHistory),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        MiuixIcons.Regular.Delete, tr("cloud_recent_clear", "清空最近播放"),
                        Modifier.size(18.dp), colorFilter = ColorFilter.tint(secondaryInk),
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudTrackToolbarAction(
    label: String,
    iconRes: Int,
    enabled: Boolean,
    fill: Color,
    content: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val ink = if (enabled) content else content.copy(alpha = .38f)
    Row(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (enabled) fill else fill.copy(alpha = .48f * fill.alpha))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(iconRes), null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(ink))
        Text(label, style = MiuixTheme.textStyles.body2, color = ink, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun rememberUnifiedFavorites(model: AuraViewModel): List<Song> = remember(
    model.cloudLibrary.revision, model.unifiedLikedContent?.songs, model.cloudLikesReady, model.cloudLikedIds,
) { model.cloudLibraryFavorites() }

private fun LazyItemScope.recentTrackMotion(): Modifier = Modifier.animateItem(
    fadeInSpec = tween(160),
    placementSpec = tween(270, easing = FastOutSlowInEasing),
    fadeOutSpec = tween(130),
)

@Composable
private fun CloudLibraryTrack(model: AuraViewModel, song: Song, modifier: Modifier, promoted: Boolean, onClick: () -> Unit) {
    val provider = model.app.providers.providerName(song.provider.ifBlank { PROVIDER_NETEASE })
    val foreground = if (promoted) {
        Modifier.zIndex(1f).background(MiuixTheme.colorScheme.surface, RoundedCornerShape(12.dp))
    } else Modifier
    Box(modifier.fillMaxWidth().then(foreground)) {
        SongRow(song, model, onClick, subtitleOverride = listOf(song.artist, provider).filter(String::isNotBlank).joinToString(" · "))
    }
}

@Composable
private fun CloudCatalogRow(title: String, subtitle: String, artwork: String, provider: String, circular: Boolean, onClick: () -> Unit) {
    ArrowPreference(
        title = title,
        summary = listOf(subtitle, provider).filter(String::isNotBlank).joinToString(" · "),
        startAction = { Artwork(artwork, Modifier.padding(end = 10.dp).size(44.dp), circular = circular, cornerRadius = ListArtworkCornerRadius) },
        onClick = onClick,
    )
}

@Composable
private fun CloudPlaylistRow(model: AuraViewModel, playlist: CloudLibraryPlaylist, onRename: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            CloudCatalogRow(playlist.name, "${playlist.songs.size} ${tr("song_count", "首歌曲")}",
                playlist.songs.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty(), "", false) {
                model.openCloudLibraryPlaylist(playlist)
            }
        }
        if (onRename != null && onDelete != null) GlassIconDropdownMenu(
            DropdownEntry(listOf(DropdownItem(tr("rename", "重命名"), onClick = onRename), DropdownItem(tr("delete", "删除"), onClick = onDelete))),
            LocalToolbarBackdrop.current,
        ) {
            Image(ClioMoreHorizontalIcon, tr("more", "更多"), Modifier.size(22.dp), colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurfaceVariantSummary))
        }
    }
}

@Composable
private fun CloudLibraryEmpty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun CloudPlaylistNameDialog(initialName: String? = null, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName.orEmpty()) }
    WindowDialog(true, title = if (initialName == null) tr("new_cloud_playlist", "新建在线歌单") else tr("rename", "重命名"), onDismissRequest = onDismiss) {
        AuraTextField(name, { name = it }, label = tr("playlist_name", "歌单名称"), singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassDialogButton(onDismiss, Modifier.weight(1f)) { Text(tr("cancel", "取消")) }
            GlassDialogButton({ onSave(name.trim()) }, Modifier.weight(1f), enabled = name.isNotBlank(), colors = ButtonDefaults.buttonColorsPrimary()) {
                Text(if (initialName == null) tr("create", "创建") else tr("save", "保存"))
            }
        }
    }
}

@Composable
private fun CloudLibraryConfirm(title: String, summary: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    WindowDialog(true, title = title, summary = summary, onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassDialogButton(onDismiss, Modifier.weight(1f)) { Text(tr("cancel", "取消")) }
            GlassDialogButton(onConfirm, Modifier.weight(1f), colors = ButtonDefaults.buttonColorsPrimary()) { Text(action) }
        }
    }
}

@Composable
internal fun CloudPlaylistTrackPicker(model: AuraViewModel, playlistId: String, existing: List<Song>, onDismiss: () -> Unit) {
    val revision = model.cloudLibrary.revision
    val favorites = rememberUnifiedFavorites(model)
    val candidates = remember(revision, existing, favorites) {
        val existingKeys = existing.mapTo(hashSetOf()) { it.key }
        (favorites + model.cloudLibrary.recentSongs()).distinctBy { it.key }.filterNot { it.key in existingKeys }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val visible = rememberFilteredPlaylistSongs(
        tracks = candidates,
        query = query,
        paginationVersion = candidates.size,
        scopeKey = playlistId to model.account?.userId,
    )
    WindowDialog(true, title = tr("add_songs", "添加歌曲"), summary = tr("cloud_picker_scope", "最近播放和喜欢的歌曲"), onDismissRequest = onDismiss) {
        if (candidates.isNotEmpty()) AuraTextField(query, { query = it }, label = tr("search_song", "搜索歌曲"), singleLine = true, modifier = Modifier.fillMaxWidth())
        if (visible.isEmpty()) CloudLibraryEmpty(tr("cloud_picker_empty", "没有可添加的歌曲"))
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
            items(visible, key = { it.key }) { song ->
                val toggle = { selected = if (song.key in selected) selected - song.key else selected + song.key }
                Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AuraCheckbox(checked = song.key in selected, onCheckedChange = toggle, modifier = Modifier.size(30.dp))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(song.artist, model.app.providers.providerName(song.provider.ifBlank { PROVIDER_NETEASE })).filter(String::isNotBlank).joinToString(" · "),
                            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassDialogButton(onDismiss, Modifier.weight(1f)) { Text(tr("cancel", "取消")) }
            GlassDialogButton({ model.addSongsToCloudLibraryPlaylist(playlistId, candidates.filter { it.key in selected }); onDismiss() },
                Modifier.weight(1f), enabled = selected.isNotEmpty(), colors = ButtonDefaults.buttonColorsPrimary()) { Text(tr("add_songs", "添加歌曲")) }
        }
    }
}
