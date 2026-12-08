import SwiftUI

struct CloudHubView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var hasInitializedTab = false
    @State private var selectedPlaylist: CloudPlaylist?
    @State private var showNeteaseLogin = false
    @State private var showQqLogin = false
    @State private var showNewPlaylistAlert = false
    @State private var newPlaylistName = ""
    @State private var showReport = false
    @State private var actionSong: Song?
    @Namespace private var hubNamespace

    private let titles = ["通用", "网易云音乐", "QQ音乐"]

    private var allKnownCloudSongs: [Song] {
        var seen = Set<String>()
        var out: [Song] = []
        for s in (appState.favoriteSongs + appState.recentSongs + appState.recommendedSongs + appState.qqRecommendedSongs) {
            if seen.insert(s.id).inserted { out.append(s) }
        }
        return out
    }

    private var groupedAlbums: [(name: String, artwork: String, songs: [Song])] {
        let groups = Dictionary(grouping: allKnownCloudSongs.filter { !$0.album.isEmpty }) { $0.album }
        return groups.map { (name: $0.key, artwork: $0.value.first?.artworkURL ?? "", songs: $0.value) }
            .sorted { $0.songs.count > $1.songs.count }
    }

    private var groupedArtists: [(name: String, artwork: String, songs: [Song])] {
        let groups = Dictionary(grouping: allKnownCloudSongs.filter { !$0.artist.isEmpty }) { $0.artist }
        return groups.map { (name: $0.key, artwork: $0.value.first?.artworkURL ?? "", songs: $0.value) }
            .sorted { $0.songs.count > $1.songs.count }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                // 顶部三栏液态玻璃分段切换
                HStack(spacing: 4) {
                    ForEach(0..<titles.count, id: \.self) { idx in
                        let selected = selectedTab == idx
                        Button {
                            ClioHaptics.selection()
                            withAnimation(ClioSpring.liquid) {
                                selectedTab = idx
                            }
                        } label: {
                            Text(titles[idx])
                                .font(.subheadline.weight(selected ? .semibold : .medium))
                                .foregroundStyle(selected ? .primary : .secondary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 36)
                                .background {
                                    if selected {
                                        Capsule()
                                            .fill(Color.primary.opacity(0.11))
                                            .matchedGeometryEffect(id: "cloud-hub-tab", in: hubNamespace)
                                    }
                                }
                        }
                        .buttonStyle(.plain)
                    }
                }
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
                LoginWebView(platform: .netease) { cookie in
                    appState.saveNeteaseCookie(cookie)
                    showNeteaseLogin = false
                    Task { await appState.refreshHome() }
                }
            }
            .sheet(isPresented: $showQqLogin) {
                LoginWebView(platform: .qq) { cookie in
                    appState.saveQqCookie(cookie)
                    showQqLogin = false
                    Task { await appState.refreshHome() }
                }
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
                            subtitle: "\(appState.favoriteSongs.count) 首收藏曲目",
                            songs: appState.favoriteSongs
                        )
                    } label: {
                        quickTile(title: "喜欢的歌曲", count: "\(appState.favoriteSongs.count) 首", icon: "heart.fill", color: .pink)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        AlbumCollectionListView(title: "专辑", albums: groupedAlbums)
                    } label: {
                        quickTile(title: "专辑", count: "\(groupedAlbums.count) 张", icon: "square.stack.fill", color: .indigo)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        ArtistCollectionListView(title: "艺人", artists: groupedArtists)
                    } label: {
                        quickTile(title: "艺人", count: "\(groupedArtists.count) 位", icon: "person.2.fill", color: .teal)
                    }
                    .buttonStyle(.plain)

                    NavigationLink {
                        SongCollectionDetailView(
                            title: "全部推荐",
                            subtitle: "\(allKnownCloudSongs.count) 首曲目",
                            songs: allKnownCloudSongs
                        )
                    } label: {
                        quickTile(title: "歌单", count: "\(appState.userPlaylists.count + appState.neteaseUserPlaylists.count) 个", icon: "music.note.list", color: .orange)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 18)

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
                                    onClear: { appState.clearRecentSongs() }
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
                        VStack(spacing: 0) {
                            ForEach(Array(appState.recentSongs.prefix(3).enumerated()), id: \.element.id) { idx, song in
                                songRow(song: song, list: appState.recentSongs, index: idx)
                                if idx < min(3, appState.recentSongs.count) - 1 {
                                    Divider().padding(.leading, 68)
                                }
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
                        VStack(spacing: 0) {
                            ForEach(Array(appState.userPlaylists.enumerated()), id: \.element.id) { idx, pl in
                                let plSongs = appState.songs(forPlaylist: pl)
                                NavigationLink {
                                    SongCollectionDetailView(
                                        title: pl.name,
                                        subtitle: "\(plSongs.count) 首歌曲",
                                        songs: plSongs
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
                                if idx < appState.userPlaylists.count - 1 {
                                    Divider().padding(.leading, 68)
                                }
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }
            }
            .padding(.top, 8)
            .padding(.bottom, appState.currentSong != nil ? 156 : 96)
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
                    Button(appState.neteaseCookie.isEmpty ? "登录" : "管理") {
                        showNeteaseLogin = true
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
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

                    NavigationLink {
                        SongCollectionDetailView(
                            title: "听歌排行",
                            subtitle: "近期常听单曲",
                            songs: appState.recentSongs
                        )
                    } label: {
                        quickTile(title: "听歌排行", count: "\(appState.recentSongs.count) 首", icon: "flame.fill", color: .orange)
                    }
                    .buttonStyle(.plain)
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
                        VStack(spacing: 0) {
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
            .padding(.bottom, appState.currentSong != nil ? 156 : 96)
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
                    Button(appState.qqCookie.isEmpty ? "登录" : "管理") {
                        showQqLogin = true
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                }
                .padding(16)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .padding(.horizontal, 18)

                if !appState.qqRecommendedSongs.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("QQ 音乐热门单曲")
                            .font(.title3.bold())
                            .padding(.horizontal, 18)

                        VStack(spacing: 0) {
                            ForEach(Array(appState.qqRecommendedSongs.prefix(10).enumerated()), id: \.element.id) { idx, song in
                                songRow(song: song, list: appState.qqRecommendedSongs, index: idx)
                                if idx < min(10, appState.qqRecommendedSongs.count) - 1 {
                                    Divider().padding(.leading, 68)
                                }
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }
            }
            .padding(.top, 8)
            .padding(.bottom, appState.currentSong != nil ? 156 : 96)
        }
        .refreshable {
            await appState.refreshHome()
        }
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

// MARK: - 通用曲目合集详情页（歌单 / 专辑 / 艺人 / 收藏 / 最近播放复用）
struct SongCollectionDetailView: View {
    @EnvironmentObject var appState: AppState
    let title: String
    let subtitle: String
    let songs: [Song]
    var onClear: (() -> Void)? = nil

    @State private var searchText = ""
    @State private var actionSong: Song?

    private var filtered: [Song] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return songs }
        return songs.filter {
            $0.title.lowercased().contains(q) || $0.artist.lowercased().contains(q)
        }
    }

    var body: some View {
        List {
            if !songs.isEmpty {
                Section {
                    HStack(spacing: 12) {
                        Button {
                            appState.play(songs: filtered, startIndex: 0)
                        } label: {
                            Label("全部播放 (\(filtered.count))", systemImage: "play.fill")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)

                        Button {
                            appState.play(songs: filtered.shuffled(), startIndex: 0)
                        } label: {
                            Label("随机播放", systemImage: "shuffle")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                    }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
                }
            }

            Section(subtitle) {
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
                    }
                }
            }
        }
        .searchable(text: $searchText, prompt: "在列表内搜索")
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let onClear, !songs.isEmpty {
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
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}
