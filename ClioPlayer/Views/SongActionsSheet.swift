import SwiftUI

struct SongActionsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let song: Song

    @State private var showPlaylistPicker = false
    @State private var showAudioInfo = false
    @State private var showTagEditor = false
    @State private var isSwitchingSource = false
    @State private var toastMessage: String?

    var body: some View {
        NavigationStack {
            List {
                // 歌曲头部信息
                Section {
                    HStack(spacing: 12) {
                        CoverArtworkView(urlString: song.artworkURL, size: 54, cornerRadius: 12)
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(song.title)
                                    .font(.headline)
                                    .lineLimit(1)
                                if song.isVip {
                                    Text("VIP")
                                        .font(.system(size: 9, weight: .bold))
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 2)
                                        .background(Color.orange, in: Capsule())
                                }
                            }
                            Text(song.artist)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            if !song.album.isEmpty {
                                Text("专辑：\(song.album) · \(song.provider.displayName)")
                                    .font(.caption2)
                                    .foregroundStyle(.tertiary)
                                    .lineLimit(1)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }

                // 播放与队列操作
                Section {
                    Button {
                        appState.toggleFavorite(song)
                        ClioHaptics.light()
                    } label: {
                        Label(
                            appState.isFavorite(song) ? "取消喜欢" : "喜欢这首歌",
                            systemImage: appState.isFavorite(song) ? "heart.fill" : "heart"
                        )
                        .foregroundStyle(appState.isFavorite(song) ? .red : .primary)
                    }

                    Button {
                        appState.playNext(song: song)
                        dismiss()
                    } label: {
                        Label("下一首播放", systemImage: "text.line.first.and.arrowtriangle.forward")
                    }

                    Button {
                        appState.addToQueue(song: song)
                        dismiss()
                    } label: {
                        Label("添加到播放队列", systemImage: "text.append")
                    }

                    Button {
                        showPlaylistPicker = true
                    } label: {
                        Label("收藏到歌单", systemImage: "plus.rectangle.on.folder")
                    }
                }

                // 导航与标签
                Section {
                    if !song.album.isEmpty {
                        NavigationLink {
                            SongCollectionDetailView(
                                title: song.album,
                                subtitle: "专辑 · \(appState.songsInAlbum(song.album).count) 首曲目",
                                songs: appState.songsInAlbum(song.album)
                            )
                        } label: {
                            Label("查看专辑：\(song.album)", systemImage: "square.stack")
                        }
                    }

                    if !song.artist.isEmpty {
                        NavigationLink {
                            SongCollectionDetailView(
                                title: song.artist,
                                subtitle: "艺术家 · \(appState.songsByArtist(song.artist).count) 首曲目",
                                songs: appState.songsByArtist(song.artist)
                            )
                        } label: {
                            Label("查看艺术家：\(song.artist)", systemImage: "person.wave.2")
                        }
                    }

                    if song.isLocal {
                        Button {
                            showTagEditor = true
                        } label: {
                            Label("标签编辑器", systemImage: "tag")
                        }
                    }
                }

                // 音源与详情
                Section {
                    if !song.isLocal {
                        Button {
                            isSwitchingSource = true
                            Task {
                                let ok = await appState.smartSwitchSource(for: song)
                                isSwitchingSource = false
                                if ok { dismiss() }
                            }
                        } label: {
                            HStack {
                                Label("智能换源", systemImage: "arrow.triangle.swap")
                                Spacer()
                                if isSwitchingSource {
                                    ProgressView()
                                }
                            }
                        }
                    }

                    Button {
                        showAudioInfo = true
                    } label: {
                        Label("音频详细信息", systemImage: "info.circle")
                    }

                    Button {
                        UIPasteboard.general.string = "\(song.title) - \(song.artist)"
                        toastMessage = "已复制歌曲名称"
                    } label: {
                        Label("复制歌曲信息", systemImage: "doc.on.doc")
                    }

                    Button(role: .destructive) {
                        appState.toggleBlockSong(song)
                        dismiss()
                    } label: {
                        Label(
                            appState.blockedSongIds.contains(song.id) ? "取消屏蔽此歌曲" : "屏蔽此歌曲",
                            systemImage: "nosign"
                        )
                    }
                }
            }
            .navigationTitle("歌曲操作")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
            .sheet(isPresented: $showPlaylistPicker) {
                AddToPlaylistSheet(song: song)
                    .environmentObject(appState)
            }
            .sheet(isPresented: $showTagEditor) {
                TagEditorSheet(song: song)
                    .environmentObject(appState)
            }
            .alert("音频详细信息", isPresented: $showAudioInfo) {
                Button("确定", role: .cancel) {}
            } message: {
                Text("""
                标题：\(song.title)
                艺人：\(song.artist)
                专辑：\(song.album.isEmpty ? "未知专辑" : song.album)
                时长：\(song.durationText)
                来源：\(song.provider.displayName)
                默认音质：\(appState.preferredQuality.badgeText)
                """)
            }
            .alert("提示", isPresented: Binding(
                get: { toastMessage != nil },
                set: { if !$0 { toastMessage = nil } }
            )) {
                Button("确定", role: .cancel) { toastMessage = nil }
            } message: {
                Text(toastMessage ?? "")
            }
        }
    }
}

struct TagEditorSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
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
        NavigationStack {
            Form {
                Section("音频元数据") {
                    TextField("歌曲名称", text: $title)
                    TextField("艺术家", text: $artist)
                    TextField("专辑名称", text: $album)
                }
            }
            .navigationTitle("标签编辑器")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("保存") {
                        appState.updateLocalSongMetadata(song: song, title: title, artist: artist, album: album)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
    }
}

struct AddToPlaylistSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let song: Song
    @State private var newPlaylistName = ""

    var body: some View {
        NavigationStack {
            List {
                Section("新建歌单") {
                    HStack {
                        TextField("输入新歌单名称", text: $newPlaylistName)
                        Button("创建") {
                            let name = newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !name.isEmpty else { return }
                            appState.createUserPlaylist(name: name)
                            if let created = appState.userPlaylists.first {
                                appState.addSong(song, toPlaylist: created.id)
                            }
                            newPlaylistName = ""
                            dismiss()
                        }
                        .disabled(newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }

                Section("已有歌单") {
                    if appState.userPlaylists.isEmpty {
                        Text("暂无自建歌单，请在上方创建")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(appState.userPlaylists) { pl in
                            Button {
                                appState.addSong(song, toPlaylist: pl.id)
                                dismiss()
                            } label: {
                                HStack {
                                    Text(pl.name)
                                    Spacer()
                                    Text("\(pl.songIds.count) 首")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("收藏到歌单")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("取消") { dismiss() }
                }
            }
        }
    }
}
