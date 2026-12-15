import SwiftUI

private struct SongCollectionTarget: Identifiable {
    let id = UUID()
    let title: String
    let subtitle: String
    let songs: [Song]
}

// MARK: - 歌曲操作弹窗（1:1 复刻 Android SongActionsSheet.kt）

struct SongActionsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    let song: Song

    @State private var showPlaylistPicker = false
    @State private var showAudioInfo = false
    @State private var showTagEditor = false
    @State private var isSwitchingSource = false
    @State private var collectionTarget: SongCollectionTarget?
    @State private var toastMessage: String?
    @State private var showDeleteConfirm = false

    private var parsedArtists: [String] {
        song.artist
            .components(separatedBy: CharacterSet(charactersIn: "/、,&"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    var body: some View {
        let accent = appState.readableAccentColor(for: colorScheme)
        let isFav = appState.isFavorite(song)
        let isBlocked = appState.blockedSongIds.contains(song.id)

        ClioSheetContainer(title: nil, showCloseButton: true) {
            ScrollView {
                VStack(spacing: 14) {
                    // 1. 歌曲大圆角头部卡片（24pt 圆角 + 58×58 封面 16pt 圆角 + 红心）
                    ClioSheetSongHeader(song: song, badgeText: song.durationText)

                    // 2. 4 格快捷操作
                    HStack(spacing: 10) {
                        ClioQuickActionTile(
                            icon: isFav ? "heart.fill" : "heart",
                            title: isFav ? "已喜欢" : "喜欢",
                            isActive: isFav,
                            activeColor: .red
                        ) {
                            ClioHaptics.light()
                            appState.toggleFavorite(song)
                        }

                        ClioQuickActionTile(
                            icon: "text.line.first.and.arrowtriangle.forward",
                            title: "下一首",
                            activeColor: accent
                        ) {
                            ClioHaptics.light()
                            appState.playNext(song: song)
                            dismiss()
                        }

                        ClioQuickActionTile(
                            icon: "text.append",
                            title: "加入队列",
                            activeColor: accent
                        ) {
                            ClioHaptics.light()
                            appState.addToQueue(song: song)
                            dismiss()
                        }

                        ClioQuickActionTile(
                            icon: "plus.rectangle.on.folder",
                            title: "收藏歌单",
                            activeColor: accent
                        ) {
                            showPlaylistPicker = true
                        }
                    }

                    if let toastMessage {
                        Text(toastMessage)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(accent)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 6)
                            .background(accent.opacity(0.14), in: Capsule())
                            .transition(.opacity.combined(with: .scale(scale: 0.94)))
                    }

                    // 3. 音源、下载与快捷操作
                    if !song.isLocal {
                        let isDownloading = appState.downloadingSongIds.contains(song.id)
                        let downloaded = appState.isSongDownloaded(song)
                        ClioSheetCardGroup(title: "音源与下载") {
                            Menu {
                                ForEach([StreamQuality.standard, .higher, .exhigh, .lossless, .hires]) { q in
                                    Button(q.menuTitle) {
                                        ClioHaptics.medium()
                                        showToast("开始下载（\(q.displayName)）…")
                                        Task {
                                            let res = await appState.downloadSong(song, quality: q)
                                            showToast(res.message)
                                        }
                                    }
                                }
                            } label: {
                                ClioSheetActionRow(
                                    icon: downloaded ? "checkmark.circle" : "arrow.down.circle",
                                    title: isDownloading ? "正在下载…" : (downloaded ? "重新下载到本地" : "下载歌曲到本地"),
                                    subtitle: downloaded ? "已保存到本地音乐库，可离线播放" : "选择音质下载至「本地」与系统「文件」",
                                    tint: accent,
                                    showChevron: !isDownloading,
                                    trailing: {
                                        if isDownloading {
                                            ProgressView().controlSize(.small)
                                        } else if downloaded {
                                            ClioValuePill(text: "已下载", tint: .green)
                                        }
                                    }
                                )
                            }
                            .buttonStyle(.plain)
                            .disabled(isDownloading)

                            ClioSheetDivider()

                            ClioSheetActionRow(
                                icon: "arrow.triangle.swap",
                                title: "智能换源",
                                subtitle: "在已配置平台中匹配同名、同歌手版本",
                                tint: accent
                            ) {
                                if isSwitchingSource {
                                    ProgressView().controlSize(.small)
                                } else {
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(.tertiary)
                                }
                            } action: {
                                guard !isSwitchingSource else { return }
                                isSwitchingSource = true
                                Task {
                                    let ok = await appState.smartSwitchSource(for: song)
                                    isSwitchingSource = false
                                    if ok {
                                        dismiss()
                                    } else {
                                        showToast("未找到其他平台可用音源")
                                    }
                                }
                            }
                        }
                    }

                    // 4. 专辑、艺术家、标签与音频信息
                    ClioSheetCardGroup(title: "曲目与详情") {
                        if !song.album.isEmpty {
                            ClioSheetActionRow(
                                icon: "square.stack",
                                title: "查看专辑",
                                subtitle: song.album,
                                tint: accent,
                                showChevron: true
                            ) {
                                let tracks = appState.songsInAlbum(song.album)
                                collectionTarget = SongCollectionTarget(
                                    title: song.album,
                                    subtitle: "专辑 · \(tracks.count) 首曲目",
                                    songs: tracks.isEmpty ? [song] : tracks
                                )
                            }
                            ClioSheetDivider()
                        }

                        if parsedArtists.count > 1 {
                            Menu {
                                ForEach(parsedArtists, id: \.self) { artist in
                                    Button(artist) {
                                        let tracks = appState.songsByArtist(artist)
                                        collectionTarget = SongCollectionTarget(
                                            title: artist,
                                            subtitle: "艺术家 · \(tracks.count) 首曲目",
                                            songs: tracks.isEmpty ? [song] : tracks
                                        )
                                    }
                                }
                            } label: {
                                ClioSheetActionRow(
                                    icon: "person.2",
                                    title: "查看艺术家",
                                    subtitle: song.artist,
                                    tint: accent,
                                    showChevron: true
                                )
                            }
                            .buttonStyle(.plain)
                            ClioSheetDivider()
                        } else if !song.artist.isEmpty {
                            ClioSheetActionRow(
                                icon: "person.wave.2",
                                title: "查看艺术家",
                                subtitle: song.artist,
                                tint: accent,
                                showChevron: true
                            ) {
                                let tracks = appState.songsByArtist(song.artist)
                                collectionTarget = SongCollectionTarget(
                                    title: song.artist,
                                    subtitle: "艺术家 · \(tracks.count) 首曲目",
                                    songs: tracks.isEmpty ? [song] : tracks
                                )
                            }
                            ClioSheetDivider()
                        }

                        if song.isLocal {
                            ClioSheetActionRow(
                                icon: "tag",
                                title: "标签编辑器",
                                subtitle: "修改歌曲标题、艺人、专辑信息",
                                tint: accent,
                                showChevron: true
                            ) {
                                showTagEditor = true
                            }
                            ClioSheetDivider()
                        }

                        ClioSheetActionRow(
                            icon: "info.circle",
                            title: "音频详细信息",
                            subtitle: "查看音质、时长、来源与编码参数",
                            tint: accent,
                            showChevron: true
                        ) {
                            showAudioInfo = true
                        }

                        ClioSheetDivider()

                        ClioSheetActionRow(
                            icon: "doc.on.doc",
                            title: "复制歌曲信息",
                            subtitle: "\(song.title) - \(song.artist)",
                            tint: accent
                        ) {
                            UIPasteboard.general.string = "\(song.title) - \(song.artist)"
                            ClioHaptics.light()
                            showToast("已复制歌曲信息")
                        }
                    }

                    // 5. 本地文件删除（二次确认）
                    if song.isLocal {
                        ClioSheetCardGroup {
                            ClioSheetActionRow(
                                icon: "trash",
                                title: "删除本地文件",
                                subtitle: "从本地音乐库与设备存储中永久删除",
                                destructive: true
                            ) {
                                ClioHaptics.medium()
                                showDeleteConfirm = true
                            }
                        }
                    }

                    // 6. 屏蔽操作
                    ClioSheetCardGroup {
                        ClioSheetActionRow(
                            icon: "nosign",
                            title: isBlocked ? "取消屏蔽此歌曲" : "屏蔽此歌曲",
                            subtitle: isBlocked ? "已从推荐与播放列表中隐藏" : "不再自动播放或推荐此歌曲",
                            destructive: true
                        ) {
                            ClioHaptics.medium()
                            appState.toggleBlockSong(song)
                            dismiss()
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 28)
            }
        }
        .clioSheetPresentation(detents: [.medium, .large])
        .sheet(isPresented: $showPlaylistPicker) {
            AddToPlaylistSheet(song: song)
                .environmentObject(appState)
        }
        .sheet(isPresented: $showTagEditor) {
            TagEditorSheet(song: song)
                .environmentObject(appState)
        }
        .sheet(isPresented: $showAudioInfo) {
            AudioInfoSheet(song: song, audio: appState.audio)
                .environmentObject(appState)
        }
        .sheet(item: $collectionTarget) { target in
            NavigationStack {
                SongCollectionDetailView(
                    title: target.title,
                    subtitle: target.subtitle,
                    songs: target.songs
                )
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("关闭") { collectionTarget = nil }
                    }
                }
            }
            .environmentObject(appState)
            .clioSheetPresentation(detents: [.large])
        }
        .confirmationDialog(
            "删除本地文件？",
            isPresented: $showDeleteConfirm,
            titleVisibility: .visible
        ) {
            Button("删除", role: .destructive) {
                ClioHaptics.medium()
                appState.deleteLocalSong(song)
                dismiss()
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将从本地音乐库与设备存储中永久删除「\(song.title)」，此操作无法撤销。")
        }
    }

    private func showToast(_ msg: String) {
        withAnimation(.spring(response: 0.25, dampingFraction: 0.82)) {
            toastMessage = msg
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
            withAnimation { toastMessage = nil }
        }
    }
}

// MARK: - 标签编辑器弹窗（大圆角磨砂样式）

struct TagEditorSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    let song: Song

    @State private var title: String
    @State private var artist: String
    @State private var album: String

    init(song: Song) {
        self.song = song
        _title = State(initialValue: song.title)
        _artist = State(initialValue: song.artist)
        _album = State(initialValue: song.album)
    }

    var body: some View {
        ClioSheetContainer(title: "标签编辑器", subtitle: "修改本地音频元数据") {
            ScrollView {
                VStack(spacing: 16) {
                    ClioSheetCardGroup(title: "音频元数据") {
                        VStack(spacing: 0) {
                            tagFieldRow(label: "歌曲名称", text: $title, placeholder: "输入歌曲名称")
                            ClioSheetDivider()
                            tagFieldRow(label: "艺术家", text: $artist, placeholder: "输入艺术家")
                            ClioSheetDivider()
                            tagFieldRow(label: "专辑名称", text: $album, placeholder: "输入专辑名称")
                        }
                    }

                    HStack(spacing: 12) {
                        Button {
                            dismiss()
                        } label: {
                            Text("取消")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(.primary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                                )
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))

                        Button {
                            ClioHaptics.medium()
                            appState.updateLocalSongMetadata(song: song, title: title, artist: artist, album: album)
                            dismiss()
                        } label: {
                            let fill = appState.effectiveAccentColor
                            let onFill = fill.clioOnFilledColor(in: colorScheme)
                            let border = fill.clioFilledBorderColor(in: colorScheme)
                            Text("保存修改")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(onFill)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .fill(fill)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .strokeBorder(border, lineWidth: 0.8)
                                )
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
            }
        }
        .clioSheetPresentation(detents: [.medium, .large])
    }

    private func tagFieldRow(label: String, text: Binding<String>, placeholder: String) -> some View {
        HStack(spacing: 12) {
            Text(label)
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 68, alignment: .leading)
            TextField(placeholder, text: text)
                .font(.system(size: 15))
                .multilineTextAlignment(.trailing)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
    }
}

// MARK: - 收藏到歌单弹窗（大圆角磨砂样式）

struct AddToPlaylistSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    let song: Song
    @State private var newPlaylistName = ""

    var body: some View {
        let accent = appState.readableAccentColor(for: colorScheme)

        ClioSheetContainer(title: "收藏到歌单", subtitle: song.title) {
            ScrollView {
                VStack(spacing: 16) {
                    ClioSheetCardGroup(title: "新建歌单") {
                        HStack(spacing: 10) {
                            TextField("输入新歌单名称", text: $newPlaylistName)
                                .font(.system(size: 15))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .background(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .fill(colorScheme == .dark ? Color.white.opacity(0.08) : Color.black.opacity(0.05))
                                )

                            let trimmed = newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines)
                            Button {
                                guard !trimmed.isEmpty else { return }
                                ClioHaptics.medium()
                                appState.createUserPlaylist(name: trimmed)
                                if let created = appState.userPlaylists.first {
                                    appState.addSong(song, toPlaylist: created.id)
                                }
                                newPlaylistName = ""
                                dismiss()
                            } label: {
                                let fill = trimmed.isEmpty ? Color.secondary.opacity(0.35) : appState.effectiveAccentColor
                                let onFill = trimmed.isEmpty ? Color.white : fill.clioOnFilledColor(in: colorScheme)
                                let border = trimmed.isEmpty ? Color.clear : fill.clioFilledBorderColor(in: colorScheme)
                                Text("创建")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(onFill)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 10)
                                    .background(
                                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                                            .fill(fill)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                                            .strokeBorder(border, lineWidth: 0.8)
                                    )
                            }
                            .disabled(trimmed.isEmpty)
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.94))
                        }
                        .padding(14)
                    }

                    ClioSheetCardGroup(title: "已有歌单 (\(appState.userPlaylists.count))") {
                        if appState.userPlaylists.isEmpty {
                            HStack {
                                Image(systemName: "folder.badge.plus")
                                    .foregroundStyle(.secondary)
                                Text("暂无自建歌单，请在上方创建")
                                    .font(.system(size: 14))
                                    .foregroundStyle(.secondary)
                                Spacer()
                            }
                            .padding(16)
                        } else {
                            ForEach(Array(appState.userPlaylists.enumerated()), id: \.element.id) { idx, pl in
                                if idx > 0 { ClioSheetDivider() }
                                ClioSheetActionRow(
                                    icon: "music.note.list",
                                    title: pl.name,
                                    subtitle: "\(pl.songIds.count) 首曲目",
                                    tint: accent,
                                    showChevron: true
                                ) {
                                    ClioHaptics.light()
                                    appState.addSong(song, toPlaylist: pl.id)
                                    dismiss()
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
            }
        }
        .clioSheetPresentation(detents: [.medium, .large])
    }
}
