package btm.m.auraplayer.ui.player

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.*
import btm.m.auraplayer.download.MusicDownloads
import btm.m.auraplayer.ui.*
import com.kyant.backdrop.Backdrop
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.UUID

internal data class SongActionRequest(val song: Song, val backdrop: Backdrop?, val remove: (() -> Unit)? = null)
internal val LocalSongActions = staticCompositionLocalOf<(SongActionRequest) -> Unit> { {} }
internal val LocalOpenTagEditor = staticCompositionLocalOf<(Song) -> Unit> { {} }

@Composable
internal fun SongActionsSheet(model: AuraViewModel, request: SongActionRequest, show: Boolean,
                              dismiss: () -> Unit, onDismissFinished: () -> Unit,
                              openPage: (String) -> Unit = {}) {
    val song = request.song
    val context = LocalContext.current
    val editTags = LocalOpenTagEditor.current
    val foreground = sheetForeground()
    val expressive = if (LocalAppUiStyle.current == AppUiStyle.MATERIAL) {
        LocalAuraExpressiveScheme.current?.toPlayerExpressiveColors()
    } else null
    var artists by remember(song.key) { mutableStateOf(song.creditedArtists()) }
    var playlistOpen by remember(song.key) { mutableStateOf(false) }
    var playlistMounted by remember(song.key) { mutableStateOf(false) }
    var audioInfoOpen by remember(song.key) { mutableStateOf(false) }
    var blockConfirmOpen by remember(song.key) { mutableStateOf(false) }
    var deleteConfirmOpen by remember(song.key) { mutableStateOf(false) }
    val canDeleteLocal = !song.cloud && song.uri.isNotBlank()
    val deleteFailed: () -> Unit = {
        Toast.makeText(
            context,
            tr("delete_downloaded_song_failed", "无法删除音频文件，请检查文件和文件夹权限后重试。"),
            Toast.LENGTH_LONG,
        ).show()
    }
    val performDelete: () -> Unit = {
        model.deleteLocalSong(song) { deleted ->
            if (deleted) {
                deleteConfirmOpen = false
                dismiss()
            } else {
                deleteFailed()
            }
        }
    }
    val mediaStoreDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) performDelete()
    }
    val folderWriteAccess = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val expected = song.treeUri()?.let(Uri::parse)
        val matches = expected != null && runCatching {
            tree.authority == expected.authority &&
                DocumentsContract.getTreeDocumentId(tree) == DocumentsContract.getTreeDocumentId(expected)
        }.getOrDefault(false)
        if (!matches) {
            Toast.makeText(
                context,
                tr("delete_folder_mismatch", "请选择该歌曲所在的音乐文件夹后再试。"),
                Toast.LENGTH_LONG,
            ).show()
            return@rememberLauncherForActivityResult
        }
        val persisted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            true
        }.getOrDefault(false)
        if (!persisted) {
            deleteFailed()
            return@rememberLauncherForActivityResult
        }
        model.saveSelectedFolder(tree)
        performDelete()
    }
    LaunchedEffect(show) {
        if (!show) {
            audioInfoOpen = false
            blockConfirmOpen = false
            deleteConfirmOpen = false
        }
    }
    LaunchedEffect(song.key) { artists = model.resolveSongArtists(song) }
    val historyRevision = model.history.revision
    val favorite = model.isFavorite(song)
    val isOneUi = expressive == null && LocalAppUiStyle.current == AppUiStyle.ONE
    @Composable fun action(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, summary: String? = null,
                            enabled: Boolean = true, position: SheetItemPosition = SheetItemPosition.SINGLE, onClick: () -> Unit) {
        if (expressive != null || isOneUi) {
            SheetActionRow(icon, title, summary, enabled, expressive = expressive, position = position, onClick = onClick)
        } else {
            ArrowPreference(title, summary = summary,
                titleColor = BasicComponentColors(foreground, foreground.copy(alpha = .35f)),
                summaryColor = BasicComponentColors(foreground.copy(alpha = .68f), foreground.copy(alpha = .3f)),
                startAction = { Image(icon, null, Modifier.padding(end = 14.dp).size(24.dp), colorFilter = ColorFilter.tint(foreground)) },
                insideMargin = PaddingValues(horizontal = 20.dp, vertical = 12.dp), enabled = enabled, onClick = onClick)
        }
    }
    @Composable fun divider() {
        when {
            isOneUi -> HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), thickness = 0.75.dp, color = androidx.compose.ui.graphics.Color(rememberActiveOneUiPalette().divider))
            expressive == null -> HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = foreground.copy(alpha = .14f))
            else -> Spacer(Modifier.height(10.dp))
        }
    }
    val sheetModifier = if (expressive != null) {
        val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Modifier.clip(sheetShape).background(expressive.surfaceContainerLow, sheetShape)
    } else {
        Modifier.neutralSheetMaterial(request.backdrop)
    }
    OverlayBottomSheet(show = show, onDismissRequest = dismiss, onDismissFinished = onDismissFinished,
        modifier = sheetModifier, backgroundColor = androidx.compose.ui.graphics.Color.Transparent,
        insideMargin = DpSize(0.dp, 0.dp), dragHandleColor = expressive?.dragHandleColor ?: foreground.copy(alpha = .45f), allowDismiss = !model.downloadBusy) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            if (expressive != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(expressive.surfaceContainerHigh)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(song.artwork, Modifier.size(56.dp), cornerRadius = 16.dp)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(song.title, color = expressive.onSurface, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "), color = expressive.secondaryInk,
                            fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { model.toggleFavorite(song) }, modifier = Modifier.size(44.dp)) {
                        Image(if (favorite) MiuixIcons.Regular.FavoritesFill else MiuixIcons.Regular.Favorites,
                            if (favorite) tr("unfavorite", "取消收藏") else tr("favorite", "收藏"), Modifier.size(24.dp),
                            colorFilter = ColorFilter.tint(if (favorite) expressive.primary else expressive.onSurface))
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(song.artwork, Modifier.size(58.dp), cornerRadius = ListArtworkCornerRadius)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(song.title, color = foreground, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "), color = foreground.copy(alpha = .68f),
                            fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { model.toggleFavorite(song) }, modifier = Modifier.size(48.dp)) {
                        Image(if (favorite) MiuixIcons.Regular.FavoritesFill else MiuixIcons.Regular.Favorites,
                            if (favorite) tr("unfavorite", "取消收藏") else tr("favorite", "收藏"), Modifier.size(26.dp), colorFilter = ColorFilter.tint(foreground))
                    }
                }
            }
            divider()
            val groupModifier = if (expressive != null) Modifier.fillMaxWidth().padding(horizontal = 16.dp) else Modifier.fillMaxWidth()
            Column(groupModifier, verticalArrangement = Arrangement.spacedBy(if (expressive != null) 2.dp else 0.dp)) {
                if (song.cloud) SongDownloadPreference(model, song, show, request.backdrop, expressive = expressive, position = SheetItemPosition.TOP)
                action(
                    MiuixIcons.Regular.Merge,
                    tr("smart_switch_source", "智能换源"),
                    tr("smart_switch_source_summary", "在已配置平台中匹配同名、同歌手版本"),
                    enabled = !model.sourceSwitching,
                    position = if (song.cloud) SheetItemPosition.MIDDLE else SheetItemPosition.TOP,
                ) {
                    dismiss()
                    Toast.makeText(context, tr("smart_switch_searching", "正在匹配可用完整音源…"), Toast.LENGTH_SHORT).show()
                    model.smartSwitchSource(song) { message ->
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }
                action(MiuixIcons.Regular.Layers, tr("play_next", "下一首播放"),
                    position = SheetItemPosition.MIDDLE) { model.enqueueNext(song); dismiss() }
                action(MiuixIcons.Regular.Playlist, tr("add_to_queue", "添加到播放队列"), position = SheetItemPosition.MIDDLE) { model.enqueue(song); dismiss() }
                action(MiuixIcons.Regular.AddFolder, tr("add_to_playlist", "收藏到歌单"),
                    position = if (request.remove != null) SheetItemPosition.MIDDLE else SheetItemPosition.BOTTOM) { playlistMounted = true; playlistOpen = true }
                request.remove?.let { remove ->
                    action(MiuixIcons.Regular.Delete, tr("remove_from_playlist", "从歌单移除"), position = SheetItemPosition.BOTTOM) { remove(); dismiss() }
                }
            }
            divider()
            Column(groupModifier, verticalArrangement = Arrangement.spacedBy(if (expressive != null) 2.dp else 0.dp)) {
                action(MiuixIcons.Regular.Album, tr("album", "专辑"), song.album, song.albumId > 0 || song.album.isNotBlank(),
                    position = SheetItemPosition.TOP) { model.openSongAlbum(song); dismiss() }
                val artistPosition = SheetItemPosition.MIDDLE
                if (artists.size > 1) SheetDropdown(MiuixIcons.Regular.ContactsCircle, tr("artist", "艺术家"), song.artist, request.backdrop,
                    DropdownEntry(artists.map { artist -> DropdownItem(artist.name, enabled = artist.name.isNotBlank() || artist.id > 0,
                        icon = { Artwork(artist.artwork, it.size(30.dp), circular = true) },
                        onClick = { model.openSongArtist(song, artist); dismiss() }) }), expressive = expressive, position = artistPosition)
                else action(MiuixIcons.Regular.ContactsCircle, tr("artist", "艺术家"), song.artist, song.artistId > 0 || song.artist.isNotBlank(),
                    position = artistPosition) { model.openSongArtist(song); dismiss() }
                if (song.netease) {
                    action(
                        MiuixIcons.Regular.Merge,
                        tr("production_team", "制作团队"),
                        position = SheetItemPosition.BOTTOM,
                    ) {
                        model.rememberSongForCredits(song)
                        dismiss()
                        openPage(songCreditsRoute(song))
                    }
                } else if (!song.cloud) {
                    if (!BuildConfig.CLIO_CAR_EDITION) {
                        action(MiuixIcons.Regular.File, tr("tag_editor", "标签编辑器"), position = SheetItemPosition.MIDDLE) { dismiss(); editTags(song) }
                    }
                    action(MiuixIcons.Regular.Info, tr("audio_info", "音频信息"), position = SheetItemPosition.BOTTOM) { audioInfoOpen = true }
                }
            }
            if (!song.cloud) {
                divider()
                Column(groupModifier) {
                    SheetActionRow(
                        icon = MiuixIcons.Regular.Hide,
                        title = tr("block_song", "屏蔽该歌曲"),
                        expressive = expressive,
                        position = if (canDeleteLocal) SheetItemPosition.TOP else SheetItemPosition.SINGLE,
                        destructive = true,
                        onClick = { blockConfirmOpen = true },
                    )
                    if (canDeleteLocal) {
                        SheetActionRow(
                            icon = MiuixIcons.Regular.Delete,
                            title = tr("delete_downloaded_song", "删除该歌曲"),
                            expressive = expressive,
                            position = SheetItemPosition.BOTTOM,
                            destructive = true,
                            enabled = !model.deletingDownload,
                            onClick = { deleteConfirmOpen = true },
                        )
                    }
                }
            }
        }
    }
    if (playlistMounted) SongPlaylistPicker(model, song, playlistOpen, request.backdrop,
        dismiss = { playlistOpen = false }, onDismissFinished = { playlistMounted = false })
    if (!song.cloud) {
        AudioInfoDialog(
            song = song,
            show = audioInfoOpen,
            playingFormat = model.audioFormat.takeIf { model.current?.key == song.key },
            onDismissRequest = { audioInfoOpen = false },
        )
        WindowDialog(
            show = blockConfirmOpen,
            title = tr("block_song_confirm_title", "屏蔽该歌曲？"),
            summary = tr(
                "block_song_confirm_summary",
                "屏蔽后，「%s」将不会在本地音乐库中显示，你可以在“设置 - 音频 - 扫描 - 已屏蔽的歌曲”中随时取消屏蔽。",
            ).format(song.title.ifBlank { tr("unknown_title", "未命名歌曲") }),
            titleTextAlign = TextAlign.Start,
            summaryTextAlign = TextAlign.Start,
            onDismissRequest = { blockConfirmOpen = false },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = { blockConfirmOpen = false },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(tr("cancel", "取消"))
                }
                GlassDialogButton(
                    onClick = {
                        blockConfirmOpen = false
                        model.blockSong(song)
                        dismiss()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(tr("block_song_confirm_action", "屏蔽"))
                }
            }
        }
    }
    WindowDialog(
        show = deleteConfirmOpen,
        title = tr("delete_downloaded_song_confirm", "删除该歌曲？"),
        summary = tr(
            "delete_downloaded_song_summary",
            "将从设备上永久删除「%s」的音频文件。此操作无法撤销。",
        ).format(song.title.ifBlank { tr("unknown_title", "未命名歌曲") }),
        titleTextAlign = TextAlign.Start,
        summaryTextAlign = TextAlign.Start,
        onDismissRequest = { if (!model.deletingDownload) deleteConfirmOpen = false },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(
                onClick = { deleteConfirmOpen = false },
                modifier = Modifier.weight(1f),
                enabled = !model.deletingDownload,
            ) { Text(tr("cancel", "取消")) }
            GlassDialogButton(
                onClick = {
                    when (MusicDownloads.deleteAccess(context, song.uri)) {
                        MusicDownloads.LocalDeleteAccess.DIRECT -> performDelete()
                        MusicDownloads.LocalDeleteAccess.REQUEST_FOLDER_WRITE -> {
                            val tree = song.treeUri()?.let(Uri::parse)
                            if (tree == null) {
                                deleteFailed()
                            } else {
                                deleteConfirmOpen = false
                                Toast.makeText(
                                    context,
                                    tr(
                                        "delete_folder_write_required",
                                        "删除本地歌曲需要文件夹写入权限，请在接下来的页面选择该歌曲所在文件夹。",
                                    ),
                                    Toast.LENGTH_LONG,
                                ).show()
                                folderWriteAccess.launch(
                                    DocumentsContract.buildDocumentUriUsingTree(
                                        tree,
                                        DocumentsContract.getTreeDocumentId(tree),
                                    ),
                                )
                            }
                        }
                        MusicDownloads.LocalDeleteAccess.REQUEST_MEDIASTORE_DELETE -> {
                            deleteConfirmOpen = false
                            runCatching {
                                val request = MediaStore.createDeleteRequest(
                                    context.contentResolver,
                                    listOf(Uri.parse(song.uri)),
                                )
                                mediaStoreDelete.launch(
                                    IntentSenderRequest.Builder(request.intentSender).build(),
                                )
                            }.onFailure { deleteFailed() }
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !model.deletingDownload,
            ) { Text(tr("delete", "删除"), color = MiuixTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun SongPlaylistPicker(model: AuraViewModel, song: Song, show: Boolean, backdrop: Backdrop?,
                               dismiss: () -> Unit, onDismissFinished: () -> Unit) {
    val foreground = sheetForeground()
    val revision = model.history.revision
    val libraryRevision = model.cloudLibrary.revision
    val unifiedPlaylists = remember(revision, libraryRevision) { model.cloudLibrary.playlists() }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var createOpen by remember { mutableStateOf(false) }
    var createUnified by remember { mutableStateOf(false) }
    val cloud = model.cloudPlaylists.filter { it.creatorId == model.account?.userId && it.specialType != 5 }
    OverlayBottomSheet(show, title = tr("add_to_playlist", "收藏到歌单"), onDismissRequest = { if (!busy) dismiss() },
        onDismissFinished = onDismissFinished, modifier = Modifier.neutralSheetMaterial(backdrop),
        backgroundColor = androidx.compose.ui.graphics.Color.Transparent, insideMargin = DpSize(0.dp, 0.dp), allowDismiss = !busy,
        dragHandleColor = foreground.copy(alpha = .45f)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            if (song.cloud) {
                unifiedPlaylists.forEach { playlist ->
                    BasicComponent(
                        title = playlist.name,
                        summary = tr("cloud_library_playlist", "在线歌单"),
                        startAction = { Artwork(playlist.songs.firstOrNull()?.artwork.orEmpty(), Modifier.padding(end = 12.dp).size(44.dp), cornerRadius = ListArtworkCornerRadius) },
                        onClick = {
                            model.addSongToCloudLibraryPlaylist(playlist.id, song)
                            dismiss()
                        },
                    )
                }
                BasicComponent(title = tr("new_cloud_playlist", "新建在线歌单"), onClick = { createUnified = true; createOpen = true })
            }
            if (song.netease && model.account != null) {
                cloud.forEach { playlist ->
                    BasicComponent(title = playlist.name, summary = tr("cloud_playlist", "云端歌单"), enabled = !busy,
                        startAction = { Artwork(playlist.artwork, Modifier.padding(end = 12.dp).size(44.dp), cornerRadius = ListArtworkCornerRadius) },
                        onClick = { busy = true; failed = false; model.addSongToCloudPlaylist(playlist, song) { success ->
                            busy = false; failed = !success; if (success) dismiss()
                        } })
                }
                if (model.cloudPlaylistsHasMore || model.cloudPlaylistsLoading || model.cloudPlaylistsFailed)
                    CloudPagingFooter(model.cloudPlaylistsLoading, model.cloudPlaylistsFailed, model::loadMoreCloudPlaylists)
                if (model.account != null && cloud.isEmpty() && !model.cloudPlaylistsLoading)
                    Text(tr("no_playlists", "暂无可用歌单"), Modifier.padding(20.dp), color = foreground.copy(alpha = .68f))
            } else if (!song.cloud) {
                model.history.playlists().forEach { playlist ->
                    BasicComponent(title = playlist.name, summary = tr("local_playlist", "本地歌单"), onClick = {
                        model.history.savePlaylists(model.history.playlists().map {
                            if (it.id == playlist.id) it.copy(songKeys = (it.songKeys + song.key).distinct()) else it
                        }); dismiss()
                    })
                }
                BasicComponent(title = tr("new_playlist", "新建歌单"), onClick = { createUnified = false; createOpen = true })
            }
            if (busy) Text(tr("saving", "正在保存…"), Modifier.padding(20.dp), color = foreground)
            if (failed) Text(tr("playlist_add_failed", "添加失败，请点击歌单重试"), Modifier.padding(20.dp), color = foreground)
        }
    }
    WindowDialog(createOpen, title = tr("new_playlist", "新建歌单"), titleTextAlign = androidx.compose.ui.text.style.TextAlign.Start,
        onDismissRequest = { createOpen = false }) {
        AuraTextField(name, { name = it }, singleLine = true, label = tr("playlist_name", "歌单名称"), modifier = Modifier.fillMaxWidth())
        GlassDialogButton({
            if (createUnified) {
                model.createCloudLibraryPlaylist(name, listOf(song))
            } else {
                model.history.savePlaylists(model.history.playlists() + LocalPlaylist(UUID.randomUUID().toString(), name.trim(), listOf(song.key)))
            }
            createOpen = false; dismiss()
        }, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = name.isNotBlank()) { Text(tr("create", "创建")) }
    }
}
