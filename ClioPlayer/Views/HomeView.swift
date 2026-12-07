import SwiftUI

struct HomeView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedPlaylist: CloudPlaylist?

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 22) {
                    // 推荐单曲槽位（固定高度骨架，避免冷启动乱跳）
                    VStack(alignment: .leading, spacing: 12) {
                        Text("推荐单曲")
                            .font(.title3.bold())
                            .padding(.horizontal, 16)

                        if appState.recommendedSongs.isEmpty && appState.isLoadingHome {
                            VStack(spacing: 10) {
                                ForEach(0..<4, id: \.self) { _ in
                                    RoundedRectangle(cornerRadius: 12)
                                        .fill(Color.secondary.opacity(0.12))
                                        .frame(height: 54)
                                }
                            }
                            .padding(.horizontal, 16)
                        } else {
                            VStack(spacing: 4) {
                                ForEach(Array(appState.recommendedSongs.enumerated()), id: \.element.id) { idx, song in
                                    Button {
                                        appState.play(songs: appState.recommendedSongs, startIndex: idx)
                                    } label: {
                                        HStack(spacing: 12) {
                                            CoverArtworkView(urlString: song.artworkURL, size: 48, cornerRadius: 10)
                                            VStack(alignment: .leading, spacing: 3) {
                                                Text(song.title)
                                                    .font(.body.weight(.medium))
                                                    .foregroundStyle(.primary)
                                                    .lineLimit(1)
                                                Text(song.artist)
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                            }
                                            Spacer()
                                            Image(systemName: "play.circle")
                                                .foregroundStyle(.secondary)
                                        }
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 6)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    // 推荐歌单槽位
                    VStack(alignment: .leading, spacing: 12) {
                        Text("推荐歌单")
                            .font(.title3.bold())
                            .padding(.horizontal, 16)

                        if appState.recommendedPlaylists.isEmpty && appState.isLoadingHome {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 14) {
                                    ForEach(0..<4, id: \.self) { _ in
                                        RoundedRectangle(cornerRadius: 14)
                                            .fill(Color.secondary.opacity(0.12))
                                            .frame(width: 136, height: 170)
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        } else {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 14) {
                                    ForEach(appState.recommendedPlaylists) { playlist in
                                        Button {
                                            selectedPlaylist = playlist
                                        } label: {
                                            VStack(alignment: .leading, spacing: 6) {
                                                CoverArtworkView(urlString: playlist.artworkURL, size: 136, cornerRadius: 14)
                                                Text(playlist.title)
                                                    .font(.caption.weight(.medium))
                                                    .foregroundStyle(.primary)
                                                    .lineLimit(2)
                                                    .frame(width: 136, alignment: .leading)
                                            }
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        }
                    }
                }
                .padding(.vertical, 12)
                .padding(.bottom, appState.currentSong != nil ? 76 : 16)
            }
            .navigationTitle("Clio Player")
            .refreshable {
                await appState.refreshHome()
            }
            .sheet(item: $selectedPlaylist) { playlist in
                PlaylistDetailSheet(playlist: playlist)
                    .environmentObject(appState)
            }
        }
    }
}

struct PlaylistDetailSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let playlist: CloudPlaylist
    @State private var tracks: [Song] = []
    @State private var loading = true

    var body: some View {
        NavigationStack {
            List {
                if loading {
                    ProgressView("加载歌单曲目…")
                } else {
                    ForEach(Array(tracks.enumerated()), id: \.element.id) { idx, song in
                        Button {
                            appState.play(songs: tracks, startIndex: idx)
                            dismiss()
                        } label: {
                            HStack(spacing: 12) {
                                CoverArtworkView(urlString: song.artworkURL, size: 44, cornerRadius: 8)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(song.title).lineLimit(1)
                                    Text(song.artist)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(playlist.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
            .task {
                tracks = await CloudMusicService.shared.fetchPlaylistSongs(
                    playlist: playlist,
                    cookie: appState.neteaseCookie
                )
                loading = false
            }
        }
    }
}
