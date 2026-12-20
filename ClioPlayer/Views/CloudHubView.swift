import SwiftUI

struct CloudHubView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Environment(\.clioReservesBottomChrome) private var reservesBottomChrome
    @Environment(\.colorScheme) private var colorScheme
    var isActive = true
    @State private var selectedTab = 0
    @State private var hasInitializedTab = false
    @State private var selectedPlaylist: CloudPlaylist?
    @State private var showNeteaseLogin = false
    @State private var showQqLogin = false
    @State private var showNewPlaylistAlert = false
    @State private var newPlaylistName = ""
    @State private var showReport = false
    @State private var actionSong: Song?
    @State private var accountPanel: CloudAccountPlatform?

    private let titles = ["通用", "网易云音乐", "QQ音乐"]

    private var isNeteaseLoggedIn: Bool { !appState.neteaseCookie.isEmpty }

    /// 合并本机收藏的在线歌曲与已登录网易云服务端红心，确保点击喜欢后列表与计数立刻同步。
    private var likedSongsForDisplay: [Song] {
        appState.cloudFavoriteSongs
    }

    private var likedCountForDisplay: Int {
        appState.cloudFavoriteCount
    }

    private var allOnlinePlaylists: [CloudPlaylist] {
        appState.neteaseUserPlaylists + appState.qqUserPlaylists
            + appState.qqRecommendedPlaylists + appState.qqHotPlaylists
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                // 顶部三栏液态玻璃分段切换（按住拖动预览、松手切换）
                ClioDragSegmentedControl(
                    items: Array(0..<titles.count),
                    title: { titles[$0] },
                    selection: $selectedTab,
                    height: 36
                )
                .padding(4)
                .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                .padding(.horizontal, 18)
                .padding(.top, 6)

                Group {
                    switch selectedTab {
                    case 0: generalCloudTab
                    case 1: neteaseCloudTab
                    default: qqCloudTab
                    }
                }
                .animation(ClioSpring.snappy, value: selectedTab)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("云端")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $selectedPlaylist) { pl in
                PlaylistDetailSheet(playlist: pl)
                    .environmentObject(appState)
            }
            .sheet(item: $actionSong) { song in
                SongActionsSheet(song: song)
                    .environmentObject(appState)
            }
            .sheet(isPresented: $showNeteaseLogin) {
                LoginWebView(platform: .netease, clearCookiesOnAppear: true) { cookie in
                    appState.saveNeteaseCookie(cookie)
                    showNeteaseLogin = false
                    Task { await appState.refreshHome() }
                }
            }
            .sheet(isPresented: $showQqLogin) {
                LoginWebView(platform: .qq, clearCookiesOnAppear: true) { cookie in
                    appState.saveQqCookie(cookie)
                    showQqLogin = false
                    Task { await appState.refreshHome() }
                }
            }
            .sheet(item: $accountPanel) { platform in
                CloudAccountManagementSheet(platform: platform) {
                    accountPanel = nil
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                        switch platform {
                        case .netease: showNeteaseLogin = true
                        case .qq: showQqLogin = true
                        }
                    }
                }
                .environmentObject(appState)
            }
            .sheet(isPresented: $showReport) {
                ListeningReportSheet()
                    .environmentObject(appState)
            }
            .alert("新建在线歌单", isPresented: $showNewPlaylistAlert) {
                TextField("输入歌单名称", text: $newPlaylistName)
                Button("取消", role: .cancel) { newPlaylistName = "" }
                Button("创建") {
                    appState.createUserPlaylist(name: newPlaylistName)
                    newPlaylistName = ""
                }
            }
            .onAppear {
                if !hasInitializedTab {
                    selectedTab = appState.settings.cloudDefaultTab.rawValue
                    hasInitializedTab = true
                }
            }
            .onChange(of: appState.settings.cloudDefaultTab) { newTab in
                selectedTab = newTab.rawValue
            }
            .task(id: isActive) {
                if isActive { await appState.refreshQqUserPlaylists() }
            }
        }
    }

    // MARK: - 通用分栏（1:1 还原 2x2 快捷入口 + 最近播放 + 我的在线歌单）
    private var generalCloudTab: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                // 2x2 快捷入口卡片网格
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                    NavigationLink {
                        SongCollectionDetailView(
                            title: "喜欢的歌曲",
                            subtitle: "\(likedCountForDisplay) 首收藏曲目",
                            songs: likedSongsForDisplay,
                            liveSource: .cloudFavorites
                        )
                    } label: {
                        quickTile(title: "喜欢的歌曲", count: "\(likedCountForDisplay) 首", icon: "heart.fill", color: .pink)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        CloudAlbumCollectionListView(title: "收藏专辑", albums: appState.neteaseSubscribedAlbums)
                    } label: {
                        quickTile(title: "专辑", count: "\(appState.neteaseSubscribedAlbums.count) 张", icon: "square.stack.fill", color: .indigo)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        CloudArtistCollectionListView(title: "关注艺人", artists: appState.neteaseFollowedArtists)
                    } label: {
                        quickTile(title: "艺人", count: "\(appState.neteaseFollowedArtists.count) 位", icon: "person.2.fill", color: .teal)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        CloudPlaylistCollectionListView(
                            title: "在线歌单",
                            playlists: allOnlinePlaylists
                        ) { playlist in
                            selectedPlaylist = playlist
                        }
                    } label: {
                        quickTile(
                            title: "歌单",
                            count: "\(appState.userPlaylists.count + appState.neteaseUserPlaylists.count + appState.qqUserPlaylists.count) 个",
                            icon: "music.note.list",
                            color: .orange
                        )
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 18)

                if !isNeteaseLoggedIn {
                    Text("登录网易云音乐后，这里会显示服务端的红心歌曲、收藏专辑与关注艺人")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 18)
                }

                // 最近播放（预览前 3 首 + 查看全部）
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("最近播放")
                            .font(.title3.bold())
                        Spacer()
                        if !appState.recentSongs.isEmpty {
                            NavigationLink {
                                SongCollectionDetailView(
                                    title: "最近播放",
                                    subtitle: "\(appState.recentSongs.count) 首记录",
                                    songs: appState.recentSongs,
                                    onClear: { appState.clearRecentSongs() },
                                    liveSource: .recent
                                )
                            } label: {
                                Text("查看全部")
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                    }
                    .padding(.horizontal, 18)

                    if appState.recentSongs.isEmpty {
                        Text("暂无最近播放记录")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 18)
                    } else {
                        VStack(spacing: 2) {
                            ForEach(Array(appState.recentSongs.prefix(3).enumerated()), id: \.element.id) { idx, song in
                                songRow(song: song, list: appState.recentSongs, index: idx)
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }

                // 我的在线歌单（带新建歌单按钮）
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("我的在线歌单")
                            .font(.title3.bold())
                        Spacer()
                        Button {
                            showNewPlaylistAlert = true
                        } label: {
                            Label("新建", systemImage: "plus")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(Color.accentColor)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 18)

                    if appState.userPlaylists.isEmpty {
                        Text("点击右上角「+ 新建」创建自定义歌单，或在任意歌曲菜单中收藏到歌单")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 18)
                    } else {
                        let songLookup = appState.songsMapById()
                        LazyVStack(spacing: 0) {
                            ForEach(Array(appState.userPlaylists.enumerated()), id: \.element.id) { idx, pl in
                                let plSongs = appState.songs(forPlaylist: pl, map: songLookup)
                                NavigationLink {
                                    SongCollectionDetailView(
                                        title: pl.name,
                                        subtitle: "\(plSongs.count) 首歌曲",
                                        songs: plSongs,
                                        artworkURL: plSongs.first?.artworkURL ?? "",
                                        liveSource: .userPlaylist(id: pl.id)
                                    )
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: plSongs.first?.artworkURL ?? "", size: 46, cornerRadius: 12)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(pl.name).font(.body.weight(.medium)).foregroundStyle(.primary)
                                            Text("\(pl.songIds.count) 首歌曲").font(.caption).foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                                    }
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 10)
                                }
                                .buttonStyle(.plain)
                                .contextMenu {
                                    Button(role: .destructive) {
                                        appState.deleteUserPlaylist(id: pl.id)
                                    } label: {
                                        Label("删除歌单", systemImage: "trash")
                                    }
                                }
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }
            }
            .padding(.top, 8)
            .padding(.bottom, ClioAdaptive.contentBottomPadding(
                landscape: isLandscapeWide,
                hasMiniPlayer: appState.currentSong != nil,
                reservesBottomChrome: reservesBottomChrome
            ))
        }
        .refreshable {
            await appState.refreshCloudLibrary()
        }
    }

    // MARK: - 网易云音乐个人资料库分栏
    private var neteaseCloudTab: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                // 账号信息卡片
                HStack(spacing: 14) {
                    if let profile = appState.neteaseProfile {
                        CoverArtworkView(urlString: profile.avatarURL, size: 54, cornerRadius: 27)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(profile.nickname).font(.headline)
                            Text("UID: \(profile.userId)").font(.caption).foregroundStyle(.secondary)
                        }
                    } else {
                        Image(systemName: "person.crop.circle.fill")
                            .font(.system(size: 46))
                            .foregroundStyle(.secondary)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(appState.neteaseCookie.isEmpty ? "未登录网易云音乐" : "已连接网易云音乐")
                                .font(.headline)
                            Text("登录后同步个人歌单、红心与听歌排行")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    accountActionButton(isNeteaseLoggedIn ? "管理" : "登录") {
                        if isNeteaseLoggedIn {
                            accountPanel = .netease
                        } else {
                            showNeteaseLogin = true
                        }
                    }
                }
                .padding(16)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .padding(.horizontal, 18)

                // 听歌报告 & 听歌排行快捷卡片
                HStack(spacing: 12) {
                    Button {
                        showReport = true
                    } label: {
                        quickTile(title: "听歌报告", count: "统计概览", icon: "chart.bar.xaxis", color: .red)
                    }
                    .buttonStyle(.plain)

                    Group {
                        if isNeteaseLoggedIn {
                            NavigationLink {
                                NeteaseListeningRankView()
                            } label: {
                                quickTile(title: "听歌排行", count: listeningRankTileCount, icon: "flame.fill", color: .orange)
                            }
                            .buttonStyle(.plain)
                        } else {
                            Button {
                                showNeteaseLogin = true
                            } label: {
                                quickTile(title: "听歌排行", count: "登录后查看", icon: "flame.fill", color: .orange)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, 18)

                // 个人歌单
                VStack(alignment: .leading, spacing: 10) {
                    Text("我的网易云歌单")
                        .font(.title3.bold())
                        .padding(.horizontal, 18)

                    if appState.neteaseUserPlaylists.isEmpty {
                        Text(appState.neteaseCookie.isEmpty ? "登录网易云音乐后将在这里展示您的全部个人歌单" : "下拉刷新以同步个人歌单")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 18)
                    } else {
                        LazyVStack(spacing: 0) {
                            ForEach(Array(appState.neteaseUserPlaylists.enumerated()), id: \.element.id) { idx, pl in
                                Button {
                                    selectedPlaylist = pl
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: pl.artworkURL, size: 48, cornerRadius: 12)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(pl.title).font(.body.weight(.medium)).foregroundStyle(.primary).lineLimit(1)
                                            Text(pl.subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                        }
                                        Spacer()
                                        Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                                    }
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 10)
                                }
                                .buttonStyle(.plain)
                                if idx < appState.neteaseUserPlaylists.count - 1 {
                                    Divider().padding(.leading, 72)
                                }
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }
            }
            .padding(.top, 8)
            .padding(.bottom, ClioAdaptive.contentBottomPadding(
                landscape: isLandscapeWide,
                hasMiniPlayer: appState.currentSong != nil,
                reservesBottomChrome: reservesBottomChrome
            ))
        }
        .refreshable {
            await appState.refreshHome()
        }
    }

    // MARK: - QQ 音乐资料库分栏
    private var qqCloudTab: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 14) {
                    Image(systemName: "music.note.house.fill")
                        .font(.system(size: 36))
                        .foregroundStyle(.green)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(appState.qqCookie.isEmpty ? "未登录 QQ 音乐" : "QQ 音乐已登录")
                            .font(.headline)
                        Text("支持网页登录同步账号与无损音质解析")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    accountActionButton(appState.qqCookie.isEmpty ? "登录" : "管理") {
                        if appState.qqCookie.isEmpty {
                            showQqLogin = true
                        } else {
                            accountPanel = .qq
                        }
                    }
                }
                .padding(16)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .padding(.horizontal, 18)

                // QQ 音乐个人歌单（服务端 user/songlist 等官方接口）
                VStack(alignment: .leading, spacing: 10) {
                    Text("QQ 音乐歌单")
                        .font(.title3.bold())
                        .padding(.horizontal, 18)

                    if appState.qqUserPlaylists.isEmpty {
                        Group {
                            if appState.qqUserPlaylistsLoading {
                                ProgressView("正在同步 QQ 音乐歌单…")
                            } else if appState.qqUserPlaylistsFailed {
                                Button("同步失败，点按重试") {
                                    Task { await appState.refreshQqUserPlaylists() }
                                }
                            } else {
                                Text(appState.qqCookie.isEmpty ? "登录 QQ 音乐后同步个人歌单" : "暂无 QQ 音乐歌单")
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .font(.footnote)
                        .padding(.horizontal, 18)
                    } else {
                        LazyVStack(spacing: 0) {
                            ForEach(Array(appState.qqUserPlaylists.enumerated()), id: \.element.id) { idx, pl in
                                cloudPlaylistRow(pl)
                                if idx < appState.qqUserPlaylists.count - 1 {
                                    Divider().padding(.leading, 72)
                                }
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }

                if !appState.qqRecommendedPlaylists.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("QQ 音乐推荐歌单")
                            .font(.title3.bold())
                            .padding(.horizontal, 18)

                        LazyVStack(spacing: 0) {
                            ForEach(Array(appState.qqRecommendedPlaylists.prefix(12).enumerated()), id: \.element.id) { idx, pl in
                                cloudPlaylistRow(pl)
                                if idx < min(12, appState.qqRecommendedPlaylists.count) - 1 {
                                    Divider().padding(.leading, 72)
                                }
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }
            }
            .padding(.top, 8)
            .padding(.bottom, ClioAdaptive.contentBottomPadding(
                landscape: isLandscapeWide,
                hasMiniPlayer: appState.currentSong != nil,
                reservesBottomChrome: reservesBottomChrome
            ))
        }
        .refreshable {
            await appState.refreshQqHome()
        }
    }

    private func cloudPlaylistRow(_ pl: CloudPlaylist) -> some View {
        Button {
            selectedPlaylist = pl
        } label: {
            HStack(spacing: 12) {
                CoverArtworkView(urlString: pl.artworkURL, size: 48, cornerRadius: 12)
                VStack(alignment: .leading, spacing: 2) {
                    Text(pl.title).font(.body.weight(.medium)).foregroundStyle(.primary).lineLimit(1)
                    Text(pl.subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var listeningRankTileCount: String {
        if appState.neteaseListeningRankLoading { return "加载中…" }
        if appState.neteaseListeningRankError != nil { return "点击重试" }
        if appState.neteaseListeningRank.isEmpty { return "暂无记录" }
        return "\(appState.neteaseListeningRank.count) 首"
    }

    private func accountActionButton(_ title: String, action: @escaping () -> Void) -> some View {
        let fill = appState.effectiveAccentColor
        let onFill = fill.clioOnFilledColor(in: colorScheme)
        let border = fill.clioFilledBorderColor(in: colorScheme)
        return Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(onFill)
                .padding(.horizontal, 14)
                .frame(height: 34)
                .background(Capsule().fill(fill))
                .overlay(Capsule().strokeBorder(border, lineWidth: 0.8))
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.94))
    }

    private func quickTile(title: String, count: String, icon: String, color: Color) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(color)
                .frame(width: 38, height: 38)
                .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                Text(count).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.05), lineWidth: 0.5)
        )
    }

    private func songRow(song: Song, list: [Song], index: Int) -> some View {
        HStack(spacing: 12) {
            Button {
                appState.play(songs: list, startIndex: index)
            } label: {
                HStack(spacing: 12) {
                    CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 12)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(song.title).font(.body.weight(.medium)).foregroundStyle(.primary).lineLimit(1)
                        Text("\(song.artist) · \(song.provider.displayName)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                actionSong = song
            } label: {
                Image(systemName: "ellipsis")
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }
}

/// 曲目合集详情页动态数据源：绑定后页内点喜欢/取消喜欢或切回播放页修改都能实时刷新。
enum SongCollectionLiveSource: Equatable {
    case localFavorites
    case cloudFavorites
    case recent
    case userPlaylist(id: String)
}

// MARK: - 通用曲目合集详情页（歌单 / 专辑 / 艺人 / 收藏 / 最近播放复用）
struct SongCollectionDetailView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Environment(\.clioReservesBottomChrome) private var reservesBottomChrome
    @Environment(\.colorScheme) private var colorScheme
    let title: String
    let subtitle: String
    let songs: [Song]
    var artworkURL: String? = nil
    var onClear: (() -> Void)? = nil
    var liveSource: SongCollectionLiveSource? = nil

    @State private var searchText = ""
    @State private var actionSong: Song?

    private var resolvedSongs: [Song] {
        guard let liveSource else { return songs }
        switch liveSource {
        case .localFavorites:
            return appState.localFavoriteSongs
        case .cloudFavorites:
            return appState.cloudFavoriteSongs
        case .recent:
            return appState.recentSongs
        case .userPlaylist(let id):
            guard let playlist = appState.userPlaylists.first(where: { $0.id == id }) else { return [] }
            return appState.songs(forPlaylist: playlist)
        }
    }

    private var resolvedSubtitle: String {
        guard let liveSource else { return subtitle }
        switch liveSource {
        case .localFavorites:
            return "\(resolvedSongs.count) 首歌曲"
        case .cloudFavorites:
            return "\(appState.cloudFavoriteCount) 首收藏曲目"
        case .recent:
            return "\(resolvedSongs.count) 首记录"
        case .userPlaylist:
            return "\(resolvedSongs.count) 首歌曲"
        }
    }

    private var filtered: [Song] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let base = resolvedSongs
        guard !q.isEmpty else { return base }
        return base.filter {
            $0.title.lowercased().contains(q) || $0.artist.lowercased().contains(q)
        }
    }

    var body: some View {
        let activeSongs = resolvedSongs
        let activeSubtitle = resolvedSubtitle
        let coverURL = artworkURL.flatMap { $0.isEmpty ? nil : $0 } ?? activeSongs.first?.artworkURL ?? ""
        let fillColor = appState.effectiveAccentColor
        let onFill = fillColor.clioOnFilledColor(in: colorScheme)
        let fillBorder = fillColor.clioFilledBorderColor(in: colorScheme)
        List {
            if !activeSongs.isEmpty {
                if isLandscapeWide {
                    // 横屏：头图压缩为 72pt，标题与操作区合并到同一行，纵向空间全部留给曲目列表。
                    Section {
                        HStack(spacing: 14) {
                            CoverArtworkView(
                                urlString: coverURL,
                                size: 72,
                                cornerRadius: 14
                            )
                            VStack(alignment: .leading, spacing: 3) {
                                Text(title)
                                    .font(.title3.bold())
                                    .lineLimit(1)
                                Text(activeSubtitle)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: 8)

                            Button {
                                appState.play(songs: filtered, startIndex: 0)
                            } label: {
                                Image(systemName: "play.fill")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(onFill)
                                    .frame(width: 42, height: 42)
                                    .background(Circle().fill(fillColor))
                                    .overlay(Circle().strokeBorder(fillBorder, lineWidth: 0.8))
                            }
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                            .accessibilityLabel("全部播放")

                            Button {
                                appState.play(songs: filtered.shuffled(), startIndex: 0)
                            } label: {
                                Image(systemName: "shuffle")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(.primary)
                                    .frame(width: 42, height: 42)
                                    .background(Circle().fill(Color.primary.opacity(0.08)))
                            }
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                            .accessibilityLabel("随机播放")
                        }
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 6, trailing: 0))
                    }
                } else {
                    Section {
                        ClioCollectionActionBar(
                            playTitle: "全部播放",
                            count: filtered.count,
                            onPlayAll: { appState.play(songs: filtered, startIndex: 0) },
                            onShuffle: { appState.play(songs: filtered.shuffled(), startIndex: 0) }
                        )
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
                    }
                }
            }

            Section(activeSubtitle) {
                if filtered.isEmpty {
                    Text("暂无曲目").foregroundStyle(.secondary)
                } else {
                    ForEach(Array(filtered.enumerated()), id: \.element.id) { idx, song in
                        HStack(spacing: 12) {
                            Button {
                                appState.play(songs: filtered, startIndex: idx)
                            } label: {
                                HStack(spacing: 12) {
                                    CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 12)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(song.title).lineLimit(1)
                                        Text(song.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                    }
                                    Spacer()
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            Button {
                                actionSong = song
                            } label: {
                                Image(systemName: "ellipsis")
                                    .foregroundStyle(.secondary)
                                    .frame(width: 28, height: 28)
                            }
                            .buttonStyle(.plain)
                        }
                        .listRowSeparator(.hidden)
                    }
                }
            }

            // 横屏时底部导航已在左侧分栏，这里仅给悬浮迷你播放条预留滚动余量，避免最后一行被遮挡。
            if isLandscapeWide && !reservesBottomChrome && appState.currentSong != nil {
                Section {
                    Color.clear
                        .frame(height: 76)
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                }
            }
        }
        .modifier(ClioWideCollectionBackground(artworkURL: coverURL))
        .refreshable {
            if liveSource == .cloudFavorites {
                await appState.refreshCloudLibrary()
            }
        }
        .searchable(text: $searchText, prompt: "在列表内搜索")
        .navigationTitle(isLandscapeWide && !activeSongs.isEmpty ? "" : title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let onClear, !activeSongs.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("清空", role: .destructive, action: onClear)
                }
            }
        }
        .sheet(item: $actionSong) { song in
            SongActionsSheet(song: song)
                .environmentObject(appState)
        }
    }
}

struct ClioWideCollectionBackground: ViewModifier {
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    let artworkURL: String

    func body(content: Content) -> some View {
        content
            .scrollContentBackground(isLandscapeWide ? .hidden : .automatic)
            .background(alignment: .top) {
                if isLandscapeWide {
                    Color(.systemGroupedBackground)
                    if !artworkURL.isEmpty {
                        ClioBlurredImageView(urlString: artworkURL, blurRadius: 24, saturation: 1.15)
                            .frame(height: 230)
                            .clipped()
                            .opacity(0.38)
                            .mask(alignment: .top) {
                                LinearGradient(colors: [.white, .clear], startPoint: .top, endPoint: .bottom)
                                    .frame(height: 230)
                            }
                            .accessibilityHidden(true)
                    }
                }
            }
    }
}

struct AlbumCollectionListView: View {
    let title: String
    let albums: [(name: String, artwork: String, songs: [Song])]

    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 148), spacing: 14)], spacing: 16) {
                ForEach(albums, id: \.name) { album in
                    NavigationLink {
                        SongCollectionDetailView(
                            title: album.name,
                            subtitle: "\(album.songs.count) 首曲目",
                            songs: album.songs
                        )
                    } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            CoverArtworkView(urlString: album.artwork, size: 152, cornerRadius: 16)
                            Text(album.name).font(.subheadline.weight(.semibold)).foregroundStyle(.primary).lineLimit(1)
                            Text("\(album.songs.count) 首").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(18)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct ArtistCollectionListView: View {
    let title: String
    let artists: [(name: String, artwork: String, songs: [Song])]

    var body: some View {
        List {
            ForEach(artists, id: \.name) { artist in
                NavigationLink {
                    SongCollectionDetailView(
                        title: artist.name,
                        subtitle: "\(artist.songs.count) 首曲目",
                        songs: artist.songs
                    )
                } label: {
                    HStack(spacing: 12) {
                        CoverArtworkView(urlString: artist.artwork, size: 46, cornerRadius: 23)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(artist.name).font(.body.weight(.medium))
                            Text("\(artist.songs.count) 首歌曲").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
                .listRowSeparator(.hidden)
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 按住拖动预览、松手切换的分段控件（云端三栏 / 首页分栏 / 搜索平台栏复用）

struct ClioDragSegmentedControl<Item: Hashable>: View {
    let items: [Item]
    let title: (Item) -> String
    @Binding var selection: Item
    var height: CGFloat = 36
    var font: Font = .subheadline
    var selectedWeight: Font.Weight = .semibold
    var unselectedWeight: Font.Weight = .medium
    var onChange: (() -> Void)? = nil

    @State private var dragX: CGFloat = 0
    @State private var dragging = false

    var body: some View {
        GeometryReader { geo in
            let count = max(1, items.count)
            let tabW = geo.size.width / CGFloat(count)
            let index = items.firstIndex(of: selection) ?? 0
            let pillX = max(0, min(geo.size.width - tabW, CGFloat(index) * tabW + dragX))

            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Color.primary.opacity(0.11))
                    .frame(width: tabW, height: height)
                    .scaleEffect(x: dragging ? 1.03 : 1.0, y: dragging ? 1.04 : 1.0)
                    .offset(x: pillX)
                    .animation(dragging ? nil : ClioSpring.liquid, value: selection)
                    .animation(ClioSpring.snappy, value: dragging)

                HStack(spacing: 0) {
                    ForEach(items, id: \.self) { item in
                        let selected = item == selection
                        Button {
                            guard !dragging else { return }
                            ClioHaptics.selection()
                            withAnimation(ClioSpring.liquid) { selection = item }
                            onChange?()
                        } label: {
                            Text(title(item))
                                .font(font.weight(selected ? selectedWeight : unselectedWeight))
                                .foregroundStyle(selected ? .primary : .secondary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.82)
                                .frame(maxWidth: .infinity)
                                .frame(height: height)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .contentShape(Rectangle())
            .simultaneousGesture(
                DragGesture(minimumDistance: 8)
                    .onChanged { value in
                        guard count > 1 else { return }
                        if !dragging { dragging = true }
                        dragX = value.translation.width
                    }
                    .onEnded { value in
                        guard count > 1 else { return }
                        let predicted = CGFloat(index) * tabW + value.predictedEndTranslation.width
                        let target = max(0, min(count - 1, Int((predicted / tabW).rounded())))
                        if items.indices.contains(target), items[target] != selection {
                            ClioHaptics.selection()
                            withAnimation(ClioSpring.liquid) { selection = items[target] }
                            onChange?()
                        }
                        withAnimation(ClioSpring.liquid) {
                            dragX = 0
                            dragging = false
                        }
                    }
            )
        }
        .frame(height: height)
    }
}

// MARK: - 云端专辑 / 艺人列表（服务端真实数据，按需拉取曲目）

struct CloudAlbumCollectionListView: View {
    @EnvironmentObject var appState: AppState
    let title: String
    let albums: [CloudAlbum]

    var body: some View {
        List {
            if albums.isEmpty {
                Text("暂无收藏专辑").foregroundStyle(.secondary)
            } else {
                ForEach(albums) { album in
                    NavigationLink {
                        CloudAlbumDetailLoader(album: album)
                    } label: {
                        HStack(spacing: 12) {
                            CoverArtworkView(urlString: album.artworkURL, size: 48, cornerRadius: 10)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(album.title).font(.body.weight(.medium)).lineLimit(1)
                                Text(album.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                        }
                    }
                    .listRowSeparator(.hidden)
                }
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct CloudArtistCollectionListView: View {
    @EnvironmentObject var appState: AppState
    let title: String
    let artists: [CloudArtist]

    var body: some View {
        List {
            if artists.isEmpty {
                Text("暂无关注艺人").foregroundStyle(.secondary)
            } else {
                ForEach(artists) { artist in
                    NavigationLink {
                        CloudArtistDetailLoader(artist: artist)
                    } label: {
                        HStack(spacing: 12) {
                            CoverArtworkView(urlString: artist.artworkURL, size: 46, cornerRadius: 23)
                            Text(artist.name).font(.body.weight(.medium))
                        }
                    }
                    .listRowSeparator(.hidden)
                }
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct CloudAlbumDetailLoader: View {
    @EnvironmentObject var appState: AppState
    let album: CloudAlbum
    @State private var songs: [Song] = []
    @State private var loading = true

    var body: some View {
        Group {
            if loading {
                ProgressView("加载专辑曲目…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                SongCollectionDetailView(
                    title: album.title,
                    subtitle: "\(album.artist) · \(songs.count) 首曲目",
                    songs: songs,
                    artworkURL: album.artworkURL
                )
            }
        }
        .task {
            songs = await CloudMusicService.shared.fetchAlbumSongs(
                album: album,
                cookieNetease: appState.neteaseCookie,
                cookieQq: appState.qqCookie
            )
            loading = false
        }
    }
}

struct CloudArtistDetailLoader: View {
    @EnvironmentObject var appState: AppState
    let artist: CloudArtist
    @State private var songs: [Song] = []
    @State private var loading = true

    var body: some View {
        Group {
            if loading {
                ProgressView("加载艺人曲目…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                SongCollectionDetailView(
                    title: artist.name,
                    subtitle: "热门曲目 · \(songs.count) 首",
                    songs: songs,
                    artworkURL: artist.artworkURL
                )
            }
        }
        .task {
            songs = await CloudMusicService.shared.fetchArtistSongs(
                artist: artist,
                cookieNetease: appState.neteaseCookie
            )
            loading = false
        }
    }
}

struct CloudPlaylistCollectionListView: View {
    let title: String
    let playlists: [CloudPlaylist]
    let onSelect: (CloudPlaylist) -> Void

    var body: some View {
        List {
            if playlists.isEmpty {
                Text("暂无在线歌单").foregroundStyle(.secondary)
            } else {
                ForEach(playlists) { playlist in
                    Button {
                        onSelect(playlist)
                    } label: {
                        HStack(spacing: 12) {
                            CoverArtworkView(urlString: playlist.artworkURL, size: 48, cornerRadius: 12)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(playlist.title).font(.body.weight(.medium)).lineLimit(1)
                                Text(playlist.subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer()
                            Text(playlist.provider.displayName)
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                    .listRowSeparator(.hidden)
                }
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 云端账号管理面板（展示账号 / 切换账号 / 退出登录）

enum CloudAccountPlatform: String, Identifiable {
    case netease
    case qq

    var id: String { rawValue }

    var title: String {
        switch self {
        case .netease: return "网易云音乐"
        case .qq: return "QQ 音乐"
        }
    }
}

struct CloudAccountManagementSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    let platform: CloudAccountPlatform
    let onSwitchAccount: () -> Void
    @State private var showLogoutConfirm = false

    private var accent: Color {
        appState.readableAccentColor(for: colorScheme)
    }

    private var isLoggedIn: Bool {
        switch platform {
        case .netease: return !appState.neteaseCookie.isEmpty
        case .qq: return !appState.qqCookie.isEmpty
        }
    }

    private var accountTitle: String {
        switch platform {
        case .netease:
            if let profile = appState.neteaseProfile, !profile.nickname.isEmpty {
                return profile.nickname
            }
            return isLoggedIn ? "网易云音乐账号" : "未登录网易云音乐"
        case .qq:
            if let uin = ClioCookieUtil.map(appState.qqCookie)["uin"], !uin.isEmpty {
                return "QQ \(uin)"
            }
            return isLoggedIn ? "QQ 音乐账号" : "未登录 QQ 音乐"
        }
    }

    private var accountSubtitle: String {
        switch platform {
        case .netease:
            if let uid = appState.neteaseProfile?.userId, !uid.isEmpty {
                return "UID: \(uid)"
            }
            return isLoggedIn ? "已连接网易云音乐" : "登录后同步个人歌单、红心与听歌排行"
        case .qq:
            if isLoggedIn {
                return "已登录 · 已同步 \(appState.qqUserPlaylists.count) 个个人歌单"
            }
            return "登录后同步个人歌单与高品音质解析"
        }
    }

    var body: some View {
        ClioSheetContainer(title: "账号管理", subtitle: platform.title) {
            ScrollView {
                VStack(spacing: 14) {
                    HStack(spacing: 14) {
                        if platform == .netease, let profile = appState.neteaseProfile {
                            CoverArtworkView(urlString: profile.avatarURL, size: 56, cornerRadius: 28)
                        } else {
                            Image(systemName: platform == .netease ? "person.crop.circle.fill" : "music.note.house.fill")
                                .font(.system(size: 46))
                                .foregroundStyle(platform == .netease ? accent : Color.green)
                                .frame(width: 56, height: 56)
                        }
                        VStack(alignment: .leading, spacing: 3) {
                            Text(accountTitle)
                                .font(.headline)
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Text(accountSubtitle)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 8)
                        Text(isLoggedIn ? "已登录" : "未登录")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(accent)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 4)
                            .background(accent.opacity(colorScheme == .dark ? 0.18 : 0.12), in: Capsule())
                    }
                    .padding(16)
                    .background(
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .fill(colorScheme == .dark ? Color.white.opacity(0.08) : Color.white.opacity(0.88))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .strokeBorder(colorScheme == .dark ? Color.white.opacity(0.12) : Color.black.opacity(0.06), lineWidth: 0.6)
                    )

                    ClioSheetCardGroup {
                        ClioSheetActionRow(
                            icon: "arrow.triangle.2.circlepath",
                            title: "切换账号",
                            subtitle: "退出当前账号并重新登录\(platform.title)",
                            tint: accent,
                            showChevron: true
                        ) {
                            switchAccount()
                        }
                        ClioSheetDivider()
                        ClioSheetActionRow(
                            icon: "rectangle.portrait.and.arrow.right",
                            title: "退出登录",
                            subtitle: "清除本机登录状态与网页登录 Cookie",
                            destructive: true
                        ) {
                            showLogoutConfirm = true
                        }
                    }

                    Text("切换或退出账号会清除云端通用中的网易云红心残留与会话数据；本地音频收藏不会删除。")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.leading)
                        .padding(.horizontal, 6)
                }
                .padding(.horizontal, 16)
                .padding(.top, 6)
                .padding(.bottom, 24)
            }
        }
        .clioSheetPresentation(detents: [.medium, .large])
        .confirmationDialog(
            "退出\(platform.title)账号？",
            isPresented: $showLogoutConfirm,
            titleVisibility: .visible
        ) {
            Button("退出登录", role: .destructive) {
                ClioHaptics.medium()
                performLogout()
                dismiss()
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("退出后将清除该账号在本机的登录状态与网络 Cookie；本地音频文件与收藏保留。")
        }
    }

    private func switchAccount() {
        ClioHaptics.light()
        performLogout()
        onSwitchAccount()
    }

    private func performLogout() {
        switch platform {
        case .netease: appState.logoutNetease()
        case .qq: appState.logoutQq()
        }
    }
}

// MARK: - 网易云官方听歌排行（/api/v1/play/record 真实数据）

struct NeteaseListeningRankView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.colorScheme) private var colorScheme

    private var items: [ListeningRankItem] { appState.neteaseListeningRank }
    private var songs: [Song] { items.map(\.song) }

    private var accent: Color {
        appState.readableAccentColor(for: colorScheme)
    }

    private var weekBinding: Binding<Bool> {
        Binding(
            get: { appState.neteaseListeningRankWeek },
            set: { newValue in
                guard newValue != appState.neteaseListeningRankWeek else { return }
                Task { await appState.refreshNeteaseListeningRank(week: newValue) }
            }
        )
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                Picker("排行范围", selection: weekBinding) {
                    Text("累计最常听").tag(false)
                    Text("最近一周").tag(true)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 18)

                if appState.neteaseListeningRankLoading && items.isEmpty {
                    ProgressView("正在加载网易云听歌排行…")
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 56)
                } else if let error = appState.neteaseListeningRankError {
                    VStack(spacing: 12) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.system(size: 30))
                            .foregroundStyle(.orange)
                        Text(error)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button {
                            Task { await appState.refreshNeteaseListeningRank() }
                        } label: {
                            Text("重新加载")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(accent)
                                .padding(.horizontal, 18)
                                .padding(.vertical, 9)
                                .background(accent.opacity(colorScheme == .dark ? 0.18 : 0.12), in: Capsule())
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 44)
                    .padding(.horizontal, 24)
                } else if items.isEmpty {
                    VStack(spacing: 12) {
                        Image(systemName: "flame")
                            .font(.system(size: 32))
                            .foregroundStyle(.secondary)
                        Text("暂无网易云听歌排行数据")
                            .font(.headline)
                        Text("在网易云音乐播放歌曲后，官方排行会同步到这里。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button {
                            Task { await appState.refreshNeteaseListeningRank() }
                        } label: {
                            Text("刷新")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(accent)
                                .padding(.horizontal, 18)
                                .padding(.vertical, 9)
                                .background(accent.opacity(colorScheme == .dark ? 0.18 : 0.12), in: Capsule())
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 44)
                    .padding(.horizontal, 24)
                } else {
                    VStack(spacing: 10) {
                        Text("\(appState.neteaseListeningRankWeek ? "最近一周" : "累计最常听") · 共 \(items.count) 首")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 18)

                        ClioCollectionActionBar(
                            playTitle: "播放全部",
                            count: songs.count,
                            onPlayAll: { appState.play(songs: songs, startIndex: 0) },
                            onShuffle: { appState.play(songs: songs.shuffled(), startIndex: 0) }
                        )
                        .padding(.horizontal, 18)
                    }

                    VStack(spacing: 0) {
                        ForEach(Array(items.enumerated()), id: \.element.id) { idx, item in
                            Button {
                                appState.play(songs: songs, startIndex: idx)
                            } label: {
                                HStack(spacing: 12) {
                                    Text("\(idx + 1)")
                                        .font(.system(size: 15, weight: .bold, design: .rounded))
                                        .foregroundStyle(idx < 3 ? accent : Color.secondary)
                                        .frame(width: 28, alignment: .center)
                                    CoverArtworkView(urlString: item.song.artworkURL, size: 46, cornerRadius: 12)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(item.song.title)
                                            .font(.body.weight(.medium))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        Text(item.song.artist)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer(minLength: 8)
                                    Text("\(item.playCount) 次")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            if idx < items.count - 1 {
                                Divider().padding(.leading, 100)
                            }
                        }
                    }
                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .padding(.horizontal, 18)
                }
            }
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("听歌排行")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            await appState.refreshNeteaseListeningRank()
        }
        .refreshable {
            await appState.refreshNeteaseListeningRank()
        }
    }
}
