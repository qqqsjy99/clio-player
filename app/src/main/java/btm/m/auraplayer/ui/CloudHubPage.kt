package btm.m.auraplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import btm.m.auraplayer.ui.navigation.TabPagerSpring
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.PROVIDER_KUGOU
import btm.m.auraplayer.data.PROVIDER_KUWO
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.CloudFollow
import btm.m.auraplayer.data.cloudSection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun CloudHubPage(
    model: AuraViewModel,
    padding: PaddingValues,
    pager: PagerState,
    login: () -> Unit,
    loginQq: () -> Unit,
    openFollows: () -> Unit,
    openLibrary: (String) -> Unit,
    openReport: () -> Unit = {},
    showShortcuts: Boolean = true,
) {
    var followPager by remember(pager) { mutableStateOf(false) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            // The restored pager position must not overwrite the saved preference before the
            // preference has had a chance to move the pager to its target page.
            if (!followPager) return@collect
            val source = when (page) {
                1 -> "netease"
                2 -> PROVIDER_QQ
                else -> "all"
            }
            if (model.settings.value.cloudSource != source) {
                model.updateSettings { it.copy(cloudSource = source) }
            }
        }
    }
    LaunchedEffect(pager, model.settings.value.cloudSource) {
        val target = when (model.settings.value.cloudSource) {
            "netease" -> 1
            PROVIDER_QQ -> 2
            else -> 0
        }
        if (!pager.isScrollInProgress && pager.currentPage != target) {
            pager.animateScrollToPage(target, animationSpec = TabPagerSpring)
        }
        followPager = true
    }
    val parentActive = LocalTwoStagePullPageActive.current
    HorizontalPager(
        state = pager,
        flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = TabPagerSpring),
        modifier = Modifier.fillMaxSize(),
        key = { it },
    ) { page ->
        CompositionLocalProvider(LocalTwoStagePullPageActive provides (parentActive && page == pager.currentPage)) {
            CloudHubPane(model, padding, page, login, loginQq, openFollows, openLibrary, openReport, showShortcuts)
        }
    }
}

@Composable
private fun CloudHubPane(
    model: AuraViewModel,
    padding: PaddingValues,
    page: Int,
    login: () -> Unit,
    loginQq: () -> Unit,
    openFollows: () -> Unit,
    openLibrary: (String) -> Unit,
    openReport: () -> Unit,
    showShortcuts: Boolean,
) {
    val user = model.account
    if (page == 0) {
        CloudGeneralPane(model, padding, openLibrary, showShortcuts)
        return
    }
    val showNetease = page == 1
    val showQq = page == 2
    val pullToRefreshState = rememberPullToRefreshState()
    var isRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing) return@LaunchedEffect
        val start = System.currentTimeMillis()
        try {
            model.refreshLibrary()
            model.refreshCloud()
            if (showNetease) model.refreshListeningRankPreview()
            snapshotFlow { model.cloudPlaylistsLoading || model.subscribedAlbumsLoading || model.qqLoading }.first { !it }
            val elapsed = System.currentTimeMillis() - start
            if (elapsed < 350L) delay(350L - elapsed)
        } finally {
            isRefreshing = false
        }
    }

    // A cached home snapshot restores recommendations but not the private playlist list, so an
    // empty recommendation state is not a valid "already loaded" signal. Load whenever the QQ
    // page is shown with no playlist data instead of waiting for a manual pull-to-refresh.
    LaunchedEffect(showQq, model.app.qqEndpoint) {
        if (showQq && model.qqPlaylists.isEmpty() && !model.qqLoading) model.refreshQq()
    }
    LaunchedEffect(showNetease, user?.userId) { if (showNetease) model.refreshListeningRankPreview() }
    val cloudHubList: @Composable () -> Unit = {
        LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (showNetease) {
            item("account") {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
                    ArrowPreference(title = user?.let { "${it.nickname} · ${it.userId}" } ?: tr("netease", "网易云音乐"),
                        summary = tr("account_manage", "管理账号与连接"), onClick = login,
                        startAction = { user?.avatar?.takeIf { it.isNotBlank() }?.let { Artwork(it, Modifier.padding(end = 12.dp).size(44.dp), true) } })
                }
            }
            item("rank") {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
                    ArrowPreference(title = tr("listening_rank", "听歌排行"), onClick = { if (user == null) login() else model.openListeningRank() },
                        startAction = { Artwork(model.cloudRankPreviewSongs.firstOrNull()?.artwork.orEmpty(), Modifier.padding(end = 12.dp).size(48.dp), cornerRadius = ListArtworkCornerRadius) })
                    ArrowPreference(title = tr("listening_report", "听歌报告"), summary = tr("listening_report_summary", "日 / 周 / 月 / 年收听足迹"),
                        onClick = { if (user == null) login() else openReport() })
                    ArrowPreference(title = tr("my_follows", "我的关注"), onClick = { if (user == null) login() else openFollows() })
                }
            }
            item("playlists") {
                Group(tr("playlists", "歌单")) {
                    model.cloudPlaylists.forEach { playlist ->
                        val liked = playlist.specialType == 5 && playlist.creatorId == user?.userId
                        ArrowPreference(title = if (liked) tr("liked_music", "我喜欢的音乐") else playlist.name,
                            summary = "${playlist.count} ${tr("song_count", "首歌曲")}", onClick = { model.openCloudPlaylist(playlist) },
                            startAction = { Artwork(playlist.artwork, Modifier.padding(end = 12.dp).size(48.dp), cornerRadius = ListArtworkCornerRadius) })
                    }
                    if (user == null) Preference(tr("login_required", "请先登录网易云音乐"), onClick = login)
                    else if (model.cloudPlaylists.isEmpty() && !model.cloudPlaylistsLoading) Text(tr("no_cloud_playlists", "暂无网易云歌单"), Modifier.padding(20.dp))
                }
            }
            if (user != null && (model.cloudPlaylistsHasMore || model.cloudPlaylistsLoading || model.cloudPlaylistsFailed)) item("playlist_paging") {
                CloudPagingFooter(model.cloudPlaylistsLoading, model.cloudPlaylistsFailed, model::loadMoreCloudPlaylists)
            }
            item("albums") {
                Group(tr("saved_albums", "收藏的专辑")) {
                    model.subscribedAlbums.forEach { album ->
                        ArrowPreference(title = album.title, summary = album.artist, onClick = { model.openCatalogAlbum(album) },
                            startAction = { Artwork(album.artwork, Modifier.padding(end = 12.dp).size(48.dp), cornerRadius = ListArtworkCornerRadius) })
                    }
                    if (model.subscribedAlbums.isEmpty() && !model.subscribedAlbumsLoading) Text(tr("no_saved_albums", "暂无收藏的专辑"),
                        Modifier.padding(20.dp), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            if (user != null && (model.subscribedAlbumsHasMore || model.subscribedAlbumsLoading || model.subscribedAlbumsFailed)) item("album_paging") {
                CloudPagingFooter(model.subscribedAlbumsLoading, model.subscribedAlbumsFailed) { model.loadMoreSubscribedAlbums() }
            }
        }
        if (showQq) qqSection(model, loginQq)
        }
    }
    if (!BuildConfig.CLIO_CAR_EDITION) {
        TwoStagePullRefreshSearchLayout(
            isRefreshing = isRefreshing,
            onRefresh = { isRefreshing = true },
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding,
            topAppBarScrollBehavior = LocalPageScroll.current,
            content = cloudHubList,
        )
    } else {
        PullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = { isRefreshing = true },
            modifier = Modifier.fillMaxSize(),
            pullToRefreshState = pullToRefreshState,
            contentPadding = padding,
            topAppBarScrollBehavior = LocalPageScroll.current,
            color = MiuixTheme.colorScheme.primary,
            refreshTexts = listOf(
                tr("pull_to_refresh", "下拉刷新"),
                tr("release_to_refresh", "松开刷新"),
                tr("refreshing", "正在刷新…"),
                tr("refresh_completed", "刷新完成"),
            ),
            content = cloudHubList,
        )
    }
}

@Composable
internal fun CloudFollowsPage(model: AuraViewModel, padding: PaddingValues) {
    val user = model.account?.takeIf { model.cloudEnabled } ?: return
    val follows = remember(user.userId) { mutableStateListOf<CloudFollow>() }
    var offset by remember(user.userId) { mutableIntStateOf(0) }
    var hasMore by remember(user.userId) { mutableStateOf(true) }
    var loading by remember(user.userId) { mutableStateOf(true) }
    var failed by remember(user.userId) { mutableStateOf(false) }
    var request by remember(user.userId) { mutableIntStateOf(0) }
    LaunchedEffect(user.userId, request) {
        loading = true
        failed = false
        val page = cloudSection { model.app.api.follows(user.userId, offset) }
        if (page == null) failed = true
        else {
            val existing = follows.mapTo(hashSetOf()) { it.userId }
            follows.addAll(page.items.filter { existing.add(it.userId) })
            offset = page.nextOffset
            hasMore = page.hasMore
        }
        loading = false
    }
    val listState = rememberLazyListState()
    var wasEmpty by remember(user.userId) { mutableStateOf(follows.isEmpty()) }
    LaunchedEffect(follows.isEmpty()) {
        if (wasEmpty && follows.isNotEmpty() && listState.firstVisibleItemIndex > 0) {
            listState.scrollToItem(0)
        }
        wasEmpty = follows.isEmpty()
    }
    LazyColumn(pageContentModifier(), state = listState, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(follows, key = { it.userId }) { follow ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Artwork(follow.avatar, Modifier.size(46.dp), circular = true)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(follow.nickname, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if (follow.signature.isNotBlank()) Text(follow.signature, style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
        if (loading || failed || hasMore) item(if (follows.isEmpty()) "initial_more" else "more") {
            CloudPagingFooter(loading, failed) { if (!loading) request++ }
        }
        else if (follows.isEmpty()) item("empty") { Text(tr("no_follows", "暂无关注"), color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
    }
}

/** QQ Music section of the Cloud tab: account/service entry, the user's playlists, then recommendations. */
private fun androidx.compose.foundation.lazy.LazyListScope.qqSection(model: AuraViewModel, loginQq: () -> Unit) {
    val qqUser = model.qqAccount
    val hasUser = qqUser != null || model.app.qqUin.isNotBlank() || model.app.qqCookie.isNotBlank()
    item("qq_account") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
            ArrowPreference(
                title = qqUser?.let { if (it.userId > 0L) "${it.nickname} · ${it.userId}" else it.nickname } ?: tr("qq_music", "QQ音乐"),
                summary = if (model.app.qqEndpoint.isNotBlank()) tr("qq_custom_service", "自建服务连接") else tr("account_manage", "管理账号与连接"),
                onClick = loginQq,
                startAction = { qqAccountAvatar(qqUser).takeIf { it.isNotBlank() }?.let { Artwork(it, Modifier.padding(end = 12.dp).size(44.dp), true) } },
            )
        }
    }
    item("qq_playlists") {
        Group(tr("qq_my_playlists", "QQ音乐歌单")) {
            model.qqPlaylists.forEach { playlist ->
                ArrowPreference(title = playlist.name, summary = "${playlist.count} ${tr("song_count", "首歌曲")}",
                    onClick = { model.openCloudPlaylist(playlist) },
                    startAction = { Artwork(playlist.artwork, Modifier.padding(end = 12.dp).size(48.dp), cornerRadius = ListArtworkCornerRadius) })
            }
            if (!hasUser) Preference(tr("qq_login_required", "请先登录 QQ音乐"), onClick = loginQq)
            else if (model.qqPlaylists.isEmpty() && !model.qqLoading) Text(
                when {
                    // A failed fetch must not read as "this account has no playlists".
                    model.qqFailed && model.qqMessage.isNotBlank() -> model.qqMessage
                    model.qqFailed || model.qqPlaylistsFailed -> tr("qq_playlists_failed", "歌单加载失败，请下拉重试")
                    else -> tr("no_qq_playlists", "暂无 QQ音乐 歌单")
                }, Modifier.padding(20.dp))
        }
    }
    if (model.qqRecommended.isNotEmpty()) item("qq_recommended") {
        Group(tr("recommended_playlists", "推荐歌单")) {
            model.qqRecommended.take(12).forEach { playlist ->
                ArrowPreference(title = playlist.name, summary = if (playlist.count > 0) "${playlist.count} ${tr("song_count", "首歌曲")}" else null,
                    onClick = { model.openCloudPlaylist(playlist) },
                    startAction = { Artwork(playlist.artwork, Modifier.padding(end = 12.dp).size(48.dp), cornerRadius = ListArtworkCornerRadius) })
            }
        }
    }
}

@Composable
internal fun searchCategoryLabel(category: SearchCategory): String = when (category) {
    SearchCategory.ALL -> tr("search_all", "综合")
    SearchCategory.SONG -> tr("search_song", "单曲")
    SearchCategory.ALBUM -> tr("albums", "专辑")
    SearchCategory.ARTIST -> tr("artists", "艺术家")
    SearchCategory.LYRICS -> tr("lyrics", "歌词")
    SearchCategory.VOICE -> tr("search_voice", "声音")
    SearchCategory.BLOG -> tr("search_blog", "博客")
}

@Composable
internal fun SearchFilters(model: AuraViewModel, selection: SearchFilterSelection) {
    val types = when {
        !selection.cloud -> SearchCategory.entries.take(4)
        SearchCloudSources[selection.sourceIndex] != "netease" ->
            listOf(SearchCategory.ALL, SearchCategory.SONG)
        else -> SearchCategory.entries
    }
    val navigationStyle = model.settings.value.navigation
    val material = rememberModuleNavigationMaterial(navigationStyle)
    val layout = LocalAuraLayout.current
    // Car landscape: the three filter rows used to stack into ~200px of header height on a
    // 600px-tall head unit. Lay them out side by side in a single compact row instead.
    if (BuildConfig.CLIO_CAR_EDITION && layout.landscape) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (model.cloudEnabled) Box(Modifier.weight(0.62f)) {
                SoftGlassHeaderTabs(listOf(tr("cloud", "云端"), tr("local", "本地")), if (selection.cloud) 0 else 1,
                    navigationStyle = navigationStyle, material = material, surfaceAlpha = .94f, usePageMargin = false) { index ->
                    val cloud = index == 0
                    if (cloud != model.searchCloud) model.changeSearchScope(cloud)
                }
            }
            val categoryWeight = if (types.size <= 2) 0.88f else 1.5f
            Box(Modifier.weight(categoryWeight)) {
                SoftGlassHeaderTabs(types.map { searchCategoryLabel(it) }, types.indexOf(selection.category).coerceAtLeast(0),
                    widthScale = 1f,
                    navigationStyle = navigationStyle, material = material, surfaceAlpha = .94f,
                    compactLabels = types.size > 4,
                    scrollable = layout.width < 900f && types.size > 2,
                    usePageMargin = false) { index ->
                    val category = types[index]
                    if (category != model.searchCategory) model.changeSearchCategory(category)
                }
            }
            if (selection.cloud) {
                val labels = listOf(
                    tr("netease", "网易云"),
                    tr("qq_music", "QQ音乐"),
                    tr("kuwo_music", "酷我音乐"),
                    tr("kugou_music", "酷狗音乐"),
                    tr("cloud_source_all", "全部平台"),
                )
                Box(Modifier.weight(1.7f)) {
                    SoftGlassHeaderTabs(
                        labels,
                        selection.sourceIndex,
                        widthScale = 1f,
                        navigationStyle = navigationStyle,
                        material = material,
                        surfaceAlpha = .94f,
                        compactLabels = true,
                        scrollable = layout.width < 900f,
                        usePageMargin = false,
                    ) { index ->
                        model.updateSettings { it.copy(cloudSearchSource = SearchCloudSources[index]) }
                    }
                }
            }
        }
        return
    }
    Column {
        // Cloud is the first (left) tab so the default scope sits where the panel opens; the
        // selected index and the index-to-scope mapping must stay consistent with this order.
        if (model.cloudEnabled) SoftGlassHeaderTabs(listOf(tr("cloud", "云端"), tr("local", "本地")), if (selection.cloud) 0 else 1,
            navigationStyle = navigationStyle, material = material, surfaceAlpha = .94f) { index ->
            val cloud = index == 0
            if (cloud != model.searchCloud) model.changeSearchScope(cloud)
        }
        SoftGlassHeaderTabs(types.map { searchCategoryLabel(it) }, types.indexOf(selection.category).coerceAtLeast(0),
            navigationStyle = navigationStyle, material = material, surfaceAlpha = .94f, compactLabels = types.size > 4) { index ->
            val category = types[index]
            if (category != model.searchCategory) model.changeSearchCategory(category)
        }
        if (selection.cloud) {
            val labels = listOf(
                tr("netease", "网易云"),
                tr("qq_music", "QQ音乐"),
                tr("kuwo_music", "酷我音乐"),
                tr("kugou_music", "酷狗音乐"),
                tr("cloud_source_all", "全部平台"),
            )
            SoftGlassHeaderTabs(
                labels,
                selection.sourceIndex,
                navigationStyle = navigationStyle,
                material = material,
                surfaceAlpha = .94f,
                compactLabels = true,
            ) { index ->
                model.updateSettings { it.copy(cloudSearchSource = SearchCloudSources[index]) }
            }
        }
    }
}

internal val SearchCloudSources = listOf("netease", PROVIDER_QQ, PROVIDER_KUWO, PROVIDER_KUGOU, "all")
