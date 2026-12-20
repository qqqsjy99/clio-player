import SwiftUI
import UniformTypeIdentifiers

private struct SongTitleSection: Identifiable {
    let letter: String
    let songs: [Song]
    var id: String { letter }
}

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
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Environment(\.clioReservesBottomChrome) private var reservesBottomChrome
    @Environment(\.colorScheme) private var colorScheme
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
    @State private var pendingDeleteSongs: [Song] = []
    @State private var showDeleteConfirm = false
    @State private var tabDragOffset: CGFloat = 0
    @State private var swipeAxisLocked: Bool?
    @State private var swipePreviewTab: Int?
    /// 缓存排序、A-Z 分组、专辑与艺术家聚合结果，仅在 localSongs 或 sortOrder 变更时重建，
    /// 彻底杜绝滑动切页、多选或重绘期间在主线程反复执行 ICU CFStringTransform 与全量排序。
    @State private var cachedSortedSongs: [Song] = []
    @State private var cachedTitleSections: [SongTitleSection] = []
    @State private var cachedAvailableLetters: Set<String> = []
    @State private var cachedAlbums: [(name: String, artwork: String, songs: [Song])] = []
    @State private var cachedArtists: [(name: String, artwork: String, songs: [Song])] = []
    @State private var cachedSongsSignature: Int = -1
    @State private var cachedSortOrder: LocalSortOrder?
    @Namespace private var libNamespace

    private let tabs = ["歌曲", "专辑", "艺术家", "歌单"]

    private struct TitleSortEntry {
        let song: Song
        let letter: String
        let rank: Int
        let key: String
    }

    private func songsSignature(_ songs: [Song]) -> Int {
        var hasher = Hasher()
        hasher.combine(songs.count)
        for song in songs {
            hasher.combine(song.id)
            hasher.combine(song.title)
            hasher.combine(song.artist)
            hasher.combine(song.album)
            hasher.combine(song.durationMs)
        }
        return hasher.finalize()
    }

    private func rebuildLibraryCacheIfNeeded() {
        let sig = songsSignature(appState.localSongs)
        guard sig != cachedSongsSignature || cachedSortOrder != sortOrder else { return }
        let songsChanged = sig != cachedSongsSignature
        cachedSongsSignature = sig
        cachedSortOrder = sortOrder

        let local = appState.localSongs
        switch sortOrder {
        case .title:
            let entries: [TitleSortEntry] = local
                .map { song in
                    let key = SongTitleIndex.sortKey(for: song.title)
                    let letter = SongTitleIndex.letter(forSortKey: key)
                    return TitleSortEntry(
                        song: song,
                        letter: letter,
                        rank: SongTitleIndex.letterRank(letter),
                        key: key
                    )
                }
                .sorted { lhs, rhs in
                    if lhs.rank != rhs.rank { return lhs.rank < rhs.rank }
                    if lhs.key != rhs.key {
                        return lhs.key.localizedStandardCompare(rhs.key) == .orderedAscending
                    }
                    return lhs.song.title.localizedCompare(rhs.song.title) == .orderedAscending
                }
            cachedSortedSongs = entries.map(\.song)
            let grouped = Dictionary(grouping: entries) { $0.letter }
            let sections = SongTitleIndex.letters.compactMap { letter -> SongTitleSection? in
                guard let list = grouped[letter], !list.isEmpty else { return nil }
                return SongTitleSection(letter: letter, songs: list.map(\.song))
            }
            cachedTitleSections = sections
            cachedAvailableLetters = Set(sections.map(\.letter))
        case .artist:
            cachedSortedSongs = local.sorted { $0.artist.localizedCompare($1.artist) == .orderedAscending }
        case .album:
            cachedSortedSongs = local.sorted { $0.album.localizedCompare($1.album) == .orderedAscending }
        case .duration:
            cachedSortedSongs = local.sorted { $0.durationMs > $1.durationMs }
        case .added:
            cachedSortedSongs = local.sorted { ($0.addedAt ?? .distantPast) > ($1.addedAt ?? .distantPast) }
        }

        if songsChanged {
            let groupedAlbums = Dictionary(grouping: local) { $0.album.isEmpty ? "未知专辑" : $0.album }
            cachedAlbums = groupedAlbums
                .map { ($0.key, $0.value.first?.artworkURL ?? "", $0.value) }
                .sorted { lhs, rhs in
                    let lhsKey = SongTitleIndex.sortKey(for: lhs.name)
                    let rhsKey = SongTitleIndex.sortKey(for: rhs.name)
                    let lhsRank = SongTitleIndex.letterRank(SongTitleIndex.letter(forSortKey: lhsKey))
                    let rhsRank = SongTitleIndex.letterRank(SongTitleIndex.letter(forSortKey: rhsKey))
                    if lhsRank != rhsRank { return lhsRank < rhsRank }
                    if lhsKey != rhsKey {
                        return lhsKey.localizedStandardCompare(rhsKey) == .orderedAscending
                    }
                    return lhs.name.localizedCompare(rhs.name) == .orderedAscending
                }

            let groupedArtists = Dictionary(grouping: local) { $0.artist.isEmpty ? "未知艺术家" : $0.artist }
            cachedArtists = groupedArtists
                .map { ($0.key, $0.value.first?.artworkURL ?? "", $0.value) }
                .sorted { lhs, rhs in
                    let lhsKey = SongTitleIndex.sortKey(for: lhs.name)
                    let rhsKey = SongTitleIndex.sortKey(for: rhs.name)
                    let lhsRank = SongTitleIndex.letterRank(SongTitleIndex.letter(forSortKey: lhsKey))
                    let rhsRank = SongTitleIndex.letterRank(SongTitleIndex.letter(forSortKey: rhsKey))
                    if lhsRank != rhsRank { return lhsRank < rhsRank }
                    if lhsKey != rhsKey {
                        return lhsKey.localizedStandardCompare(rhsKey) == .orderedAscending
                    }
                    return lhs.name.localizedCompare(rhs.name) == .orderedAscending
                }
        }
    }

    private var titleSections: [SongTitleSection] { cachedTitleSections }
    private var sortedSongs: [Song] { cachedSortedSongs }

    private var deleteConfirmTitle: String {
        pendingDeleteSongs.count > 1 ? "删除 \(pendingDeleteSongs.count) 首本地歌曲？" : "删除本地文件？"
    }

    private var deleteConfirmMessage: String {
        if pendingDeleteSongs.count > 1 {
            return "将从本地音乐库与设备存储中永久删除这 \(pendingDeleteSongs.count) 首音频，此操作无法撤销。"
        }
        let name = pendingDeleteSongs.first?.title ?? "该歌曲"
        return "将从本地音乐库与设备存储中永久删除「\(name)」，此操作无法撤销。"
    }

    private var albums: [(name: String, artwork: String, songs: [Song])] { cachedAlbums }
    private var artists: [(name: String, artwork: String, songs: [Song])] { cachedArtists }

    private var albumAvailableLetters: Set<String> {
        Set(albums.map { SongTitleIndex.letter(for: $0.name) })
    }

    private var artistAvailableLetters: Set<String> {
        Set(artists.map { SongTitleIndex.letter(for: $0.name) })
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
                            swipePreviewTab = nil
                            tabDragOffset = 0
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
                .simultaneousGesture(tabSwipeGesture)

                Group {
                    switch selectedTab {
                    case 0: songsTab
                    case 1: albumsTab
                    case 2: artistsTab
                    default: playlistsTab
                    }
                }
                .offset(x: tabDragOffset)
                .simultaneousGesture(tabSwipeGesture)
                .animation(ClioSpring.snappy, value: selectedTab)
            }
            .overlay(alignment: .bottom) {
                if let target = swipePreviewTab, tabs.indices.contains(target) {
                    Text("松开切换到「\(tabs[target])」")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(.ultraThinMaterial, in: Capsule())
                        .overlay(
                            Capsule().strokeBorder(Color.primary.opacity(0.06), lineWidth: 0.5)
                        )
                        .padding(.bottom, 12)
                        .transition(.opacity.combined(with: .scale(scale: 0.94)))
                        .allowsHitTesting(false)
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("本地")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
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
                    .accessibilityLabel("排序")
                }

                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showImporter = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel("导入本地音乐")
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
            .confirmationDialog(
                deleteConfirmTitle,
                isPresented: $showDeleteConfirm,
                titleVisibility: .visible
            ) {
                Button("删除", role: .destructive) {
                    confirmDeleteSongs()
                }
                Button("取消", role: .cancel) {
                    pendingDeleteSongs = []
                }
            } message: {
                Text(deleteConfirmMessage)
            }
            .onAppear {
                rebuildLibraryCacheIfNeeded()
            }
            .onChange(of: appState.localSongs) { _ in
                rebuildLibraryCacheIfNeeded()
            }
            .onChange(of: sortOrder) { _ in
                rebuildLibraryCacheIfNeeded()
            }
        }
    }

    private var tabSwipeGesture: some Gesture {
        DragGesture(minimumDistance: 14)
            .onChanged { value in
                if swipeAxisLocked == nil {
                    let dx = abs(value.translation.width)
                    let dy = abs(value.translation.height)
                    guard dx > 6 || dy > 6 else { return }
                    swipeAxisLocked = dx > dy * 1.2
                    if swipeAxisLocked == false { return }
                }
                guard swipeAxisLocked == true else { return }

                let direction = value.translation.width < 0 ? 1 : -1
                let target = selectedTab + direction
                let inRange = tabs.indices.contains(target)
                swipePreviewTab = inRange ? target : nil
                let resisted = inRange ? value.translation.width : value.translation.width * 0.22
                tabDragOffset = max(-96, min(96, resisted * 0.30))
            }
            .onEnded { value in
                let wasHorizontal = swipeAxisLocked == true
                let projectedX = value.predictedEndTranslation.width
                let projectedHorizontal = abs(projectedX) > abs(value.predictedEndTranslation.height)

                if wasHorizontal, projectedHorizontal {
                    let direction = projectedX < 0 ? 1 : -1
                    let target = selectedTab + direction
                    if tabs.indices.contains(target), abs(projectedX) > 68 {
                        ClioHaptics.selection()
                        withAnimation(ClioSpring.liquid) {
                            selectedTab = target
                            tabDragOffset = 0
                        }
                    } else {
                        withAnimation(ClioSpring.liquid) {
                            tabDragOffset = 0
                        }
                    }
                } else {
                    tabDragOffset = 0
                }
                swipePreviewTab = nil
                swipeAxisLocked = nil
            }
    }

    private func confirmDeleteSongs() {
        for song in pendingDeleteSongs {
            appState.deleteLocalSong(song)
        }
        pendingDeleteSongs = []
        if isMultiSelect {
            isMultiSelect = false
            selectedSongIds.removeAll()
        }
    }

    private var actionFillColor: Color { appState.effectiveAccentColor }
    private var actionOnFillColor: Color { actionFillColor.clioOnFilledColor(in: colorScheme) }
    private var actionFillBorderColor: Color { actionFillColor.clioFilledBorderColor(in: colorScheme) }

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
                                        pendingDeleteSongs = sortedSongs.filter { selectedSongIds.contains($0.id) }
                                        showDeleteConfirm = true
                                    }
                                    .buttonStyle(.bordered)
                                    .disabled(selectedSongIds.isEmpty)
                                    Button("完成") {
                                        withAnimation(ClioSpring.snappy) {
                                            isMultiSelect = false
                                            selectedSongIds.removeAll()
                                        }
                                    }
                                    .buttonStyle(.bordered)
                                }
                                .padding(.horizontal, 18)
                            } else {
                                HStack(spacing: 10) {
                                    Button {
                                        appState.play(songs: sortedSongs, startIndex: 0)
                                    } label: {
                                        HStack(spacing: 6) {
                                            Image(systemName: "play.fill")
                                                .font(.system(size: 12, weight: .semibold))
                                            Text("全部播放 (\(sortedSongs.count))")
                                                .font(.subheadline.weight(.semibold))
                                                .lineLimit(1)
                                                .minimumScaleFactor(0.75)
                                        }
                                        .foregroundStyle(actionOnFillColor)
                                        .padding(.horizontal, 14)
                                        .frame(height: 36)
                                        .background(Capsule().fill(actionFillColor))
                                        .overlay(Capsule().strokeBorder(actionFillBorderColor, lineWidth: 0.8))
                                    }
                                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))

                                    Button {
                                        appState.play(songs: sortedSongs.shuffled(), startIndex: 0)
                                    } label: {
                                        Image(systemName: "shuffle")
                                            .font(.subheadline.weight(.semibold))
                                            .frame(width: 36, height: 36)
                                    }
                                    .buttonStyle(.bordered)
                                    .clipShape(Circle())
                                    .accessibilityLabel("随机播放")

                                    Spacer(minLength: 4)

                                    Button("选择") {
                                        withAnimation(ClioSpring.snappy) {
                                            isMultiSelect.toggle()
                                            selectedSongIds.removeAll()
                                        }
                                    }
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.secondary)
                                }
                                .padding(.horizontal, 18)
                            }

                            LazyVStack(spacing: 0) {
                                if sortOrder == .title {
                                    ForEach(titleSections, id: \.letter) { section in
                                        Text(section.letter)
                                            .font(.caption2.weight(.bold))
                                            .foregroundStyle(.secondary)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                            .padding(.horizontal, 16)
                                            .padding(.top, 12)
                                            .padding(.bottom, 2)
                                            .id("letter-\(section.letter)")
                                            .accessibilityHidden(true)

                                        ForEach(section.songs) { song in
                                            songRow(song)
                                        }
                                    }
                                } else {
                                    ForEach(sortedSongs) { song in
                                        songRow(song)
                                    }
                                }
                            }
                            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                            .padding(.leading, 18)
                            // 竖屏按歌名排序时右侧保留 A-Z 索引条净空，卡片圆角不被索引条压住。
                            .padding(.trailing, sortOrder == .title && !isLandscapeWide ? 32 : 18)
                        }
                    }
                    .padding(.top, 8)
                    .padding(.bottom, ClioAdaptive.contentBottomPadding(
                        landscape: isLandscapeWide,
                        hasMiniPlayer: appState.currentSong != nil,
                        reservesBottomChrome: reservesBottomChrome
                    ))
                    .padding(.trailing, isLandscapeWide ? 34 : 0)
                }

                // 完整 A-Z 快速索引条：按歌名排序时始终显示，便于拖动定位。
                if sortOrder == .title && !sortedSongs.isEmpty {
                    if isLandscapeWide {
                        landscapeAlphabetRail(proxy: proxy)
                    } else {
                        GeometryReader { geo in
                            let barHeight = min(
                                CGFloat(SongTitleIndex.letters.count) * 12 + 12,
                                max(120, geo.size.height - 32)
                            )
                            AlphabetIndexBar(
                                letters: SongTitleIndex.letters,
                                availableLetters: cachedAvailableLetters,
                                onCommit: { letter in
                                    jumpToLetter(letter, proxy: proxy)
                                }
                            )
                            .frame(width: 22, height: barHeight)
                            .position(x: geo.size.width - 16, y: geo.size.height / 2)
                        }
                    }
                }
            }
        }
    }

    private func songRow(_ song: Song) -> some View {
        let isSelected = selectedSongIds.contains(song.id)

        return HStack(spacing: 12) {
            if isMultiSelect {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isSelected ? appState.readableAccentColor(for: colorScheme) : .secondary)
            }

            Button {
                if isMultiSelect {
                    if isSelected { selectedSongIds.remove(song.id) }
                    else { selectedSongIds.insert(song.id) }
                } else {
                    let startIndex = sortedSongs.firstIndex(where: { $0.id == song.id }) ?? 0
                    appState.play(songs: sortedSongs, startIndex: startIndex)
                }
            } label: {
                HStack(spacing: 12) {
                    CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 11)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(song.title)
                            .font(.body.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Text(isLandscapeWide ? song.artist : "\(song.artist) · \(song.durationText)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            // 横屏单列时把时长拆成独立尾列，与「更多」按钮分开排布，避免副标题被挤压。
            if isLandscapeWide && !isMultiSelect {
                Text(song.durationText)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
            }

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
                pendingDeleteSongs = [song]
                showDeleteConfirm = true
            } label: {
                Label("删除本地文件", systemImage: "trash")
            }
        }
    }

    private func jumpToLetter(_ letter: String, proxy: ScrollViewProxy) {
        let rank = SongTitleIndex.letterRank(letter)
        let target = titleSections.first(where: { $0.letter == letter })
            ?? titleSections.first(where: { SongTitleIndex.letterRank($0.letter) > rank })
            ?? titleSections.last
        guard let target else { return }
        withAnimation(.easeOut(duration: 0.2)) {
            proxy.scrollTo("letter-\(target.letter)", anchor: .top)
        }
    }

    /// 横屏字母栏：完整 A-Z 轨道与「定位当前播放」圆形按键上下分离，
    /// 并结合容器高度计算顶部 / 底部安全留白，避免压到刘海与 Home 指示条。
    private func landscapeAlphabetRail(proxy: ScrollViewProxy) -> some View {
        GeometryReader { geo in
            let topInset: CGFloat = 10
            let bottomInset: CGFloat = 12
            let locateSize: CGFloat = 38
            let gap: CGFloat = 10
            let maxBarHeight = CGFloat(SongTitleIndex.letters.count) * 12 + 12
            let available = max(120, geo.size.height - topInset - bottomInset - locateSize - gap)
            let barHeight = min(maxBarHeight, available)

            VStack(spacing: gap) {
                AlphabetIndexBar(
                    letters: SongTitleIndex.letters,
                    availableLetters: cachedAvailableLetters,
                    onCommit: { letter in
                        jumpToLetter(letter, proxy: proxy)
                    }
                )
                .frame(width: 24, height: barHeight)

                Button {
                    jumpToNowPlaying(proxy: proxy)
                } label: {
                    Image(systemName: "location.fill")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: locateSize, height: locateSize)
                        .background(.ultraThinMaterial, in: Circle())
                        .overlay(
                            Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                        )
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                .accessibilityLabel("定位当前播放")
            }
            .position(
                x: geo.size.width - 18,
                y: topInset + (barHeight + gap + locateSize) / 2
            )
        }
    }

    private func jumpToNowPlaying(proxy: ScrollViewProxy) {
        guard let current = appState.currentSong else { return }
        let exact = sortedSongs.first(where: { $0.id == current.id })
        let fallback = sortedSongs.first(where: {
            $0.title == current.title && $0.artist == current.artist
        })
        guard let target = exact ?? fallback else { return }
        ClioHaptics.selection()
        withAnimation(.easeOut(duration: 0.22)) {
            proxy.scrollTo(target.id, anchor: .center)
        }
    }

    // MARK: - 专辑分栏
    private var albumsTab: some View {
        ScrollViewReader { proxy in
            ZStack(alignment: .trailing) {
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
                                        songs: album.songs,
                                        artworkURL: album.artwork
                                    )
                                } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        CoverArtworkView(urlString: album.artwork, size: 152, cornerRadius: 16)
                                        Text(album.name).font(.subheadline.weight(.semibold)).foregroundStyle(.primary).lineLimit(1)
                                        Text("\(album.songs.count) 首").font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                .buttonStyle(.plain)
                                .id("album-\(album.name)")
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.top, 8)
                        .padding(.bottom, ClioAdaptive.contentBottomPadding(
                                landscape: isLandscapeWide,
                                hasMiniPlayer: appState.currentSong != nil,
                                reservesBottomChrome: reservesBottomChrome
                            ))
                        .padding(.trailing, isLandscapeWide ? 34 : 30)
                    }
                }

                if !albums.isEmpty {
                    collectionAlphabetRail(
                        proxy: proxy,
                        availableLetters: albumAvailableLetters,
                        onCommit: { letter in
                            jumpToCollectionLetter(letter, names: albums.map(\.name), idPrefix: "album", proxy: proxy)
                        }
                    )
                }
            }
        }
    }

    // MARK: - 艺术家分栏
    private var artistsTab: some View {
        ScrollViewReader { proxy in
            ZStack(alignment: .trailing) {
                ScrollView {
                    if artists.isEmpty {
                        emptyLocalView
                    } else {
                        LazyVStack(spacing: 0) {
                            ForEach(Array(artists.enumerated()), id: \.element.name) { _, artist in
                                NavigationLink {
                                    SongCollectionDetailView(
                                        title: artist.name,
                                        subtitle: "\(artist.songs.count) 首本地曲目",
                                        songs: artist.songs,
                                        artworkURL: artist.artwork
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
                                .id("artist-\(artist.name)")
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                        .padding(.top, 8)
                        .padding(.bottom, ClioAdaptive.contentBottomPadding(
                                landscape: isLandscapeWide,
                                hasMiniPlayer: appState.currentSong != nil,
                                reservesBottomChrome: reservesBottomChrome
                            ))
                        .padding(.trailing, isLandscapeWide ? 34 : 30)
                    }
                }

                if !artists.isEmpty {
                    collectionAlphabetRail(
                        proxy: proxy,
                        availableLetters: artistAvailableLetters,
                        onCommit: { letter in
                            jumpToCollectionLetter(letter, names: artists.map(\.name), idPrefix: "artist", proxy: proxy)
                        }
                    )
                }
            }
        }
    }

    private func jumpToCollectionLetter(
        _ letter: String,
        names: [String],
        idPrefix: String,
        proxy: ScrollViewProxy
    ) {
        let rank = SongTitleIndex.letterRank(letter)
        let target = names.first(where: { SongTitleIndex.letter(for: $0) == letter })
            ?? names.first(where: { SongTitleIndex.letterRank(SongTitleIndex.letter(for: $0)) > rank })
            ?? names.last
        guard let target else { return }
        withAnimation(.easeOut(duration: 0.2)) {
            proxy.scrollTo("\(idPrefix)-\(target)", anchor: .top)
        }
    }

    private func collectionAlphabetRail(
        proxy: ScrollViewProxy,
        availableLetters: Set<String>,
        onCommit: @escaping (String) -> Void
    ) -> some View {
        GeometryReader { geo in
            let topInset: CGFloat = 10
            let bottomInset: CGFloat = 12
            let locateSize: CGFloat = 38
            let gap: CGFloat = 10
            let maxBarHeight = CGFloat(SongTitleIndex.letters.count) * 12 + 12
            let available = max(120, geo.size.height - topInset - bottomInset - locateSize - gap)
            let barHeight = min(maxBarHeight, available)
            VStack(spacing: gap) {
                AlphabetIndexBar(
                    letters: SongTitleIndex.letters,
                    availableLetters: availableLetters,
                    onCommit: onCommit
                )
                .frame(width: 24, height: barHeight)
            }
            .padding(.trailing, 6)
            .position(x: geo.size.width - 18, y: geo.size.height / 2)
        }
        .allowsHitTesting(true)
    }

    // MARK: - 歌单分栏
    private var playlistsTab: some View {
        ScrollView {
            VStack(spacing: 14) {
                VStack(spacing: 0) {
                    NavigationLink {
                        SongCollectionDetailView(
                            title: "我的喜欢",
                            subtitle: "\(appState.localFavoriteSongs.count) 首歌曲",
                            songs: appState.localFavoriteSongs,
                            liveSource: .localFavorites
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
                                Text("\(appState.localFavoriteSongs.count) 首歌曲").font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                    }
                    .buttonStyle(.plain)

                    if !appState.userPlaylists.isEmpty {
                        let songLookup = appState.songsMapById()
                        Divider().padding(.leading, 72)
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
            .padding(.bottom, ClioAdaptive.contentBottomPadding(
                        landscape: isLandscapeWide,
                        hasMiniPlayer: appState.currentSong != nil,
                        reservesBottomChrome: reservesBottomChrome
                    ))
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

// MARK: - 完整 A-Z 索引条（按住拖动实时高亮，松手跳转）

private struct AlphabetIndexBar: View {
    let letters: [String]
    let availableLetters: Set<String>
    let onCommit: (String) -> Void

    @State private var activeLetter: String?
    @State private var isDragging = false

    var body: some View {
        GeometryReader { geo in
            let rowHeight = geo.size.height / CGFloat(max(letters.count, 1))
            let fontSize = max(7.0, min(10.0, rowHeight * 0.74))

            VStack(spacing: 0) {
                ForEach(letters, id: \.self) { letter in
                    Text(letter)
                        .font(.system(size: fontSize, weight: activeLetter == letter ? .heavy : .bold))
                        .foregroundStyle(letterColor(letter))
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0, coordinateSpace: .local)
                    .onChanged { value in
                        guard rowHeight > 0 else { return }
                        isDragging = true
                        let letter = letters[clampedIndex(value.location.y, rowHeight: rowHeight)]
                        guard activeLetter != letter else { return }
                        activeLetter = letter
                        ClioHaptics.selection()
                    }
                    .onEnded { value in
                        guard rowHeight > 0 else { return }
                        let letter = letters[clampedIndex(value.location.y, rowHeight: rowHeight)]
                        onCommit(letter)
                        isDragging = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                            guard !isDragging else { return }
                            withAnimation(.easeOut(duration: 0.2)) {
                                activeLetter = nil
                            }
                        }
                    }
            )
            .overlay(alignment: .leading) {
                if isDragging, let activeLetter {
                    Text(activeLetter)
                        .font(.system(size: 24, weight: .bold))
                        .foregroundStyle(.primary)
                        .frame(width: 48, height: 48)
                        .background(.ultraThinMaterial, in: Circle())
                        .overlay(
                            Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                        )
                        .offset(x: -56)
                        .transition(.opacity.combined(with: .scale(scale: 0.86)))
                        .allowsHitTesting(false)
                }
            }
        }
        .padding(.vertical, 4)
        .padding(.horizontal, 2)
        .background(.ultraThinMaterial, in: Capsule())
    }

    private func letterColor(_ letter: String) -> Color {
        if activeLetter == letter { return .accentColor }
        if availableLetters.contains(letter) { return .secondary }
        return Color.secondary.opacity(0.25)
    }

    private func clampedIndex(_ y: CGFloat, rowHeight: CGFloat) -> Int {
        max(0, min(letters.count - 1, Int(y / rowHeight)))
    }
}
