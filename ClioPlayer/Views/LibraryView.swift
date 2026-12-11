import SwiftUI
import UniformTypeIdentifiers

enum LocalSortOrder: String, CaseIterable, Identifiable {
    case title = "按歌名"
    case artist = "按艺术家"
    case album = "按专辑"
    case duration = "按时长"
    case added = "最近添加"

    var id: String { rawValue }
}

struct LibraryView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var sortOrder: LocalSortOrder = .title
    @State private var showImporter = false
    @State private var showNewPlaylistAlert = false
    @State private var newPlaylistName = ""
    @State private var actionSong: Song?
    @State private var isMultiSelect = false
    @State private var selectedSongIds = Set<String>()
    @State private var renameTargetPlaylist: UserPlaylist?
    @State private var renameText = ""
    @Namespace private var libNamespace

    private let tabs = ["歌曲", "专辑", "艺术家", "歌单"]

    private var sortedSongs: [Song] {
        switch sortOrder {
        case .title: return appState.localSongs.sorted { $0.title.localizedCompare($1.title) == .orderedAscending }
        case .artist: return appState.localSongs.sorted { $0.artist.localizedCompare($1.artist) == .orderedAscending }
        case .album: return appState.localSongs.sorted { $0.album.localizedCompare($1.album) == .orderedAscending }
        case .duration: return appState.localSongs.sorted { $0.durationMs > $1.durationMs }
        case .added:
            return appState.localSongs.sorted {
                ($0.addedAt ?? .distantPast) > ($1.addedAt ?? .distantPast)
            }
        }
    }

    private var albums: [(name: String, artwork: String, songs: [Song])] {
        let grouped = Dictionary(grouping: appState.localSongs) { $0.album.isEmpty ? "未知专辑" : $0.album }
        return grouped.map { ($0.key, $0.value.first?.artworkURL ?? "", $0.value) }
            .sorted { $0.name.localizedCompare($1.name) == .orderedAscending }
    }

    private var artists: [(name: String, artwork: String, songs: [Song])] {
        let grouped = Dictionary(grouping: appState.localSongs) { $0.artist.isEmpty ? "未知艺术家" : $0.artist }
        return grouped.map { ($0.key, $0.value.first?.artworkURL ?? "", $0.value) }
            .sorted { $0.name.localizedCompare($1.name) == .orderedAscending }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                // 顶部 4 栏液态玻璃分段切换（歌曲 / 专辑 / 艺术家 / 歌单）
                HStack(spacing: 4) {
                    ForEach(0..<tabs.count, id: \.self) { idx in
                        let selected = selectedTab == idx
                        Button {
                            ClioHaptics.selection()
                            withAnimation(ClioSpring.liquid) {
                                selectedTab = idx
                            }
                        } label: {
                            Text(tabs[idx])
                                .font(.subheadline.weight(selected ? .semibold : .medium))
                                .foregroundStyle(selected ? .primary : .secondary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 36)
                                .background {
                                    if selected {
                                        Capsule()
                                            .fill(Color.primary.opacity(0.11))
                                            .matchedGeometryEffect(id: "local-lib-tab", in: libNamespace)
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
                    case 0: songsTab
                    case 1: albumsTab
                    case 2: artistsTab
                    default: playlistsTab
                    }
                }
                .animation(ClioSpring.snappy, value: selectedTab)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("本地")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    HStack(spacing: 12) {
                        Menu {
                            ForEach(LocalSortOrder.allCases) { order in
                                Button {
                                    sortOrder = order
                                } label: {
                                    HStack {
                                        Text(order.rawValue)
                                        if sortOrder == order { Image(systemName: "checkmark") }
                                    }
                                }
                            }
                        } label: {
                            Image(systemName: "arrow.up.arrow.down")
                        }

                        if !sortedSongs.isEmpty {
                            Button {
                                withAnimation(ClioSpring.snappy) {
                                    isMultiSelect.toggle()
                                    selectedSongIds.removeAll()
                                }
                            } label: {
                                Image(systemName: isMultiSelect ? "checkmark.circle.fill" : "checkmark.circle")
                            }
                        }
                    }
                }

                ToolbarItem(placement: .topBarTrailing) {
                    HStack(spacing: 12) {
                        Button {
                            showNewPlaylistAlert = true
                        } label: {
                            Image(systemName: "folder.badge.plus")
                        }
                        Button {
                            showImporter = true
                        } label: {
                            Image(systemName: "plus")
                        }
                    }
                }
            }
            .fileImporter(
                isPresented: $showImporter,
                allowedContentTypes: [.audio],
                allowsMultipleSelection: true
            ) { result in
                if case .success(let urls) = result {
                    appState.importLocalAudio(urls: urls)
                }
            }
            .alert("新建本地歌单", isPresented: $showNewPlaylistAlert) {
                TextField("输入歌单名称", text: $newPlaylistName)
                Button("取消", role: .cancel) { newPlaylistName = "" }
                Button("创建") {
                    appState.createUserPlaylist(name: newPlaylistName)
                    newPlaylistName = ""
                }
            }
            .sheet(item: $actionSong) { song in
                SongActionsSheet(song: song)
                    .environmentObject(appState)
            }
        }
    }

    // MARK: - 歌曲分栏（支持多选批量操作 + A-Z 索引）
    private var songsTab: some View {
        ScrollViewReader { proxy in
            ZStack(alignment: .trailing) {
                ScrollView {
                    LazyVStack(spacing: 12) {
                        if sortedSongs.isEmpty {
                            emptyLocalView
                        } else {
                            if isMultiSelect {
                                HStack(spacing: 10) {
                                    Button("全选") {
                                        selectedSongIds = Set(sortedSongs.map(\.id))
                                    }
                                    .buttonStyle(.bordered)
                                    Button("加入队列 (\(selectedSongIds.count))") {
                                        for s in sortedSongs where selectedSongIds.contains(s.id) {
                                            appState.addToQueue(song: s)
                                        }
                                        isMultiSelect = false
                                        selectedSongIds.removeAll()
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .disabled(selectedSongIds.isEmpty)
                                    Button("删除", role: .destructive) {
                                        for s in sortedSongs where selectedSongIds.contains(s.id) {
                                            appState.deleteLocalSong(s)
                                        }
                                        isMultiSelect = false
                                        selectedSongIds.removeAll()
                                    }
                                    .buttonStyle(.bordered)
                                    .disabled(selectedSongIds.isEmpty)
                                }
                                .padding(.horizontal, 18)
                            } else {
                                HStack(spacing: 12) {
                                    Button {
                                        appState.play(songs: sortedSongs, startIndex: 0)
                                    } label: {
                                        Label("全部播放 (\(sortedSongs.count))", systemImage: "play.fill")
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(.borderedProminent)

                                    Button {
                                        appState.play(songs: sortedSongs.shuffled(), startIndex: 0)
                                    } label: {
                                        Label("随机播放", systemImage: "shuffle")
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(.bordered)
                                }
                                .padding(.horizontal, 18)
                            }

                            VStack(spacing: 0) {
                                ForEach(Array(sortedSongs.enumerated()), id: \.element.id) { idx, song in
                                    let isSelected = selectedSongIds.contains(song.id)
                                    HStack(spacing: 12) {
                                        if isMultiSelect {
                                            Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                                .foregroundStyle(isSelected ? appState.effectiveAccentColor : .secondary)
                                        }

                                        Button {
                                            if isMultiSelect {
                                                if isSelected { selectedSongIds.remove(song.id) }
                                                else { selectedSongIds.insert(song.id) }
                                            } else {
                                                appState.play(songs: sortedSongs, startIndex: idx)
                                            }
                                        } label: {
                                            HStack(spacing: 12) {
                                                CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 11)
                                                VStack(alignment: .leading, spacing: 2) {
                                                    Text(song.title)
                                                        .font(.body.weight(.medium))
                                                        .foregroundStyle(.primary)
                                                        .lineLimit(1)
                                                    Text("\(song.artist) · \(song.durationText)")
                                                        .font(.caption)
                                                        .foregroundStyle(.secondary)
                                                        .lineLimit(1)
                                                }
                                                Spacer()
                                            }
                                            .contentShape(Rectangle())
                                        }
                                        .buttonStyle(.plain)

                                        if !isMultiSelect {
                                            Button {
                                                actionSong = song
                                            } label: {
                                                Image(systemName: "ellipsis")
                                                    .foregroundStyle(.secondary)
                                                    .frame(width: 30, height: 30)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 10)
                                    .id(song.id)
                                    .contextMenu {
                                        Button {
                                            actionSong = song
                                        } label: {
                                            Label("歌曲操作", systemImage: "ellipsis.circle")
                                        }
                                        Button(role: .destructive) {
                                            appState.deleteLocalSong(song)
                                        } label: {
                                            Label("删除本地文件", systemImage: "trash")
                                        }
                                    }
                                }
                            }
                            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                            .padding(.horizontal, 18)
                        }
                    }
                    .padding(.top, 8)
                    .padding(.bottom, appState.currentSong != nil ? 156 : 96)
                }

                // A-Z 快速索引条（按歌名排序且歌曲数 >= 6 时出现）
                if sortOrder == .title && sortedSongs.count >= 6 {
                    let letters = ["A", "D", "G", "J", "M", "P", "S", "W", "Z"]
                    VStack(spacing: 2) {
                        ForEach(letters, id: \.self) { ch in
                            Button {
                                ClioHaptics.selection()
                                if let target = sortedSongs.first(where: { $0.title.uppercased().hasPrefix(ch) }) ?? sortedSongs.first {
                                    withAnimation(.easeOut(duration: 0.2)) {
                                        proxy.scrollTo(target.id, anchor: .top)
                                    }
                                }
                            } label: {
                                Text(ch)
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundStyle(.secondary)
                                    .frame(width: 18, height: 16)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 6)
                    .padding(.horizontal, 2)
                    .background(.ultraThinMaterial, in: Capsule())
                    .padding(.trailing, 4)
                }
            }
        }
    }

    // MARK: - 专辑分栏
    private var albumsTab: some View {
        ScrollView {
            if albums.isEmpty {
                emptyLocalView
            } else {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 148), spacing: 14)], spacing: 16) {
                    ForEach(albums, id: \.name) { album in
                        NavigationLink {
                            SongCollectionDetailView(
                                title: album.name,
                                subtitle: "\(album.songs.count) 首本地曲目",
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
                .padding(.horizontal, 18)
                .padding(.top, 8)
                .padding(.bottom, appState.currentSong != nil ? 156 : 96)
            }
        }
    }

    // MARK: - 艺术家分栏
    private var artistsTab: some View {
        ScrollView {
            if artists.isEmpty {
                emptyLocalView
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(artists.enumerated()), id: \.element.name) { idx, artist in
                        NavigationLink {
                            SongCollectionDetailView(
                                title: artist.name,
                                subtitle: "\(artist.songs.count) 首本地曲目",
                                songs: artist.songs
                            )
                        } label: {
                            HStack(spacing: 12) {
                                CoverArtworkView(urlString: artist.artwork, size: 46, cornerRadius: 23)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(artist.name).font(.body.weight(.medium)).foregroundStyle(.primary)
                                    Text("\(artist.songs.count) 首歌曲").font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .padding(.horizontal, 18)
                .padding(.top, 8)
                .padding(.bottom, appState.currentSong != nil ? 156 : 96)
            }
        }
    }

    // MARK: - 歌单分栏
    private var playlistsTab: some View {
        ScrollView {
            VStack(spacing: 14) {
                VStack(spacing: 0) {
                    NavigationLink {
                        SongCollectionDetailView(
                            title: "我的喜欢",
                            subtitle: "\(appState.favoriteSongs.count) 首歌曲",
                            songs: appState.favoriteSongs
                        )
                    } label: {
                        HStack(spacing: 12) {
                            ZStack {
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(
                                        LinearGradient(
                                            colors: [Color.pink, Color.red.opacity(0.85)],
                                            startPoint: .topLeading,
                                            endPoint: .bottomTrailing
                                        )
                                    )
                                Image(systemName: "heart.fill")
                                    .font(.system(size: 19, weight: .semibold))
                                    .foregroundStyle(.white)
                            }
                            .frame(width: 46, height: 46)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("我的喜欢").font(.body.weight(.medium)).foregroundStyle(.primary)
                                Text("\(appState.favoriteSongs.count) 首歌曲").font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                    }
                    .buttonStyle(.plain)

                    if !appState.userPlaylists.isEmpty {
                        Divider().padding(.leading, 72)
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
                        }
                    }
                }
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .padding(.horizontal, 18)

                if appState.userPlaylists.isEmpty {
                    Button {
                        showNewPlaylistAlert = true
                    } label: {
                        Label("新建歌单", systemImage: "plus.circle.fill")
                            .font(.subheadline.weight(.medium))
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(.top, 8)
            .padding(.bottom, appState.currentSong != nil ? 156 : 96)
        }
    }

    private var emptyLocalView: some View {
        VStack(spacing: 14) {
            Image(systemName: "music.note.list")
                .font(.system(size: 44))
                .foregroundStyle(.secondary)
            Text("暂无本地音频")
                .font(.headline)
            Text("点击右上角「+」通过系统文件导入 FLAC / MP3 / M4A / WAV")
                .font(.caption)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button {
                showImporter = true
            } label: {
                Label("导入本地音频", systemImage: "folder.badge.plus")
            }
            .buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 64)
        .padding(.horizontal, 24)
    }
}
