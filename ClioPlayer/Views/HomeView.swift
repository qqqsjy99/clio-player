import SwiftUI

struct HomeView: View {
    @EnvironmentObject var appState: AppState
    let onOpenSettings: () -> Void
    @State private var selectedPlaylist: CloudPlaylist?

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 22) {
                    // 顶部个性化横幅头图 + 右上角液态玻璃设置按钮
                    homeProfileHeader

                    // 今日精选（Daily Spotlight 横向大卡）
                    spotlightSection

                    // 推荐单曲（3 行一列横向滑动条，还原 APK PopularSongStrip）
                    recommendedSinglesSection

                    // 最近常听
                    if !appState.recentSongs.isEmpty {
                        recentSongsSection
                    }

                    // 推荐歌单
                    recommendedPlaylistsSection

                    // 排行榜
                    chartsSection
                }
                .padding(.top, 8)
                .padding(.bottom, appState.currentSong != nil ? 156 : 96)
            }
            .background(Color(.systemGroupedBackground))
            .navigationBarHidden(true)
            .refreshable {
                await appState.refreshHome()
            }
            .sheet(item: $selectedPlaylist) { playlist in
                PlaylistDetailSheet(playlist: playlist)
                    .environmentObject(appState)
            }
        }
    }

    private var homeProfileHeader: some View {
        ZStack(alignment: .topTrailing) {
            HStack(spacing: 14) {
                ZStack {
                    Circle()
                        .fill(
                            LinearGradient(
                                colors: [Color(red: 0.25, green: 0.45, blue: 0.85), Color(red: 0.16, green: 0.25, blue: 0.48)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    Image(systemName: "waveform")
                        .font(.title2.bold())
                        .foregroundStyle(.white)
                }
                .frame(width: 54, height: 54)
                .shadow(color: Color.accentColor.opacity(0.28), radius: 8, y: 4)

                VStack(alignment: .leading, spacing: 3) {
                    Text("Clio Player")
                        .font(.title2.bold())
                    Text(appState.neteaseCookie.isEmpty ? "欢迎回来 · 点击右上角管理账号与音源" : "已连接云端音乐库")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 48)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                LinearGradient(
                    colors: [
                        Color(.secondarySystemGroupedBackground),
                        Color.accentColor.opacity(0.08)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                ),
                in: RoundedRectangle(cornerRadius: 24, style: .continuous)
            )
            .padding(.horizontal, 18)

            // 右上角液态玻璃设置按钮
            Button(action: onOpenSettings) {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(.primary)
                    .frame(width: 40, height: 40)
                    .clioGlass(Circle(), shadowRadius: 8, tintOpacity: 0.16)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
            .padding(.top, 14)
            .padding(.trailing, 30)
        }
    }

    private var spotlightSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("今日精选")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    spotlightCard(
                        title: "每日推荐",
                        subtitle: "根据你的听歌口味精选",
                        colors: [Color(red: 0.92, green: 0.30, blue: 0.42), Color(red: 0.62, green: 0.14, blue: 0.36)],
                        artwork: appState.recommendedSongs.first?.artworkURL ?? ""
                    ) {
                        if !appState.recommendedSongs.isEmpty {
                            appState.play(songs: appState.recommendedSongs, startIndex: 0)
                        }
                    }

                    spotlightCard(
                        title: "私人漫游",
                        subtitle: "随机发现好声音",
                        colors: [Color(red: 0.18, green: 0.48, blue: 0.92), Color(red: 0.10, green: 0.24, blue: 0.58)],
                        artwork: appState.recommendedSongs.dropFirst().first?.artworkURL ?? ""
                    ) {
                        if !appState.recommendedSongs.isEmpty {
                            appState.play(songs: appState.recommendedSongs.shuffled(), startIndex: 0)
                        }
                    }

                    if let firstChart = appState.cloudCharts.first {
                        spotlightCard(
                            title: firstChart.title,
                            subtitle: "云端热度飙升单曲",
                            colors: [Color(red: 0.12, green: 0.66, blue: 0.58), Color(red: 0.06, green: 0.38, blue: 0.44)],
                            artwork: appState.recommendedPlaylists.first?.artworkURL ?? ""
                        ) {
                            selectedPlaylist = firstChart
                        }
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    private func spotlightCard(
        title: String,
        subtitle: String,
        colors: [Color],
        artwork: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            ZStack(alignment: .bottomLeading) {
                LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)

                if !artwork.isEmpty {
                    CoverArtworkView(urlString: artwork, size: 76, cornerRadius: 16)
                        .shadow(color: .black.opacity(0.25), radius: 8, y: 4)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                        .padding(14)
                }

                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.headline.bold())
                        .foregroundStyle(.white)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.84))
                        .lineLimit(1)
                }
                .padding(14)
            }
            .frame(width: 156, height: 186)
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .shadow(color: colors[0].opacity(0.24), radius: 10, y: 5)
        }
        .buttonStyle(ClioPressScaleButtonStyle())
    }

    private var recommendedSinglesSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("推荐单曲")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            if appState.recommendedSongs.isEmpty && appState.isLoadingHome {
                VStack(spacing: 10) {
                    ForEach(0..<3, id: \.self) { _ in
                        RoundedRectangle(cornerRadius: 14)
                            .fill(Color.secondary.opacity(0.12))
                            .frame(height: 54)
                    }
                }
                .padding(.horizontal, 18)
            } else {
                threeRowSongStrip(songs: appState.recommendedSongs)
            }
        }
    }

    private var recentSongsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("最近常听")
                .font(.title3.bold())
                .padding(.horizontal, 18)
            threeRowSongStrip(songs: Array(appState.recentSongs.prefix(12)))
        }
    }

    /// 还原 APK 的 3 行一列横向歌曲滑动条（PopularSongStrip）
    private func threeRowSongStrip(songs: [Song]) -> some View {
        let chunks = stride(from: 0, to: songs.count, by: 3).map { start in
            Array(songs[start..<min(start + 3, songs.count)])
        }
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 14) {
                ForEach(Array(chunks.enumerated()), id: \.offset) { colIdx, column in
                    VStack(spacing: 6) {
                        ForEach(Array(column.enumerated()), id: \.element.id) { rowIdx, song in
                            let globalIdx = colIdx * 3 + rowIdx
                            Button {
                                appState.play(songs: songs, startIndex: globalIdx)
                            } label: {
                                HStack(spacing: 10) {
                                    CoverArtworkView(urlString: song.artworkURL, size: 48, cornerRadius: 11)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(song.title)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        Text(song.artist)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                }
                                .padding(6)
                                .frame(width: 286)
                                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.97))
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
        }
    }

    private var recommendedPlaylistsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("推荐歌单")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            if appState.recommendedPlaylists.isEmpty && appState.isLoadingHome {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 14) {
                        ForEach(0..<4, id: \.self) { _ in
                            RoundedRectangle(cornerRadius: 16)
                                .fill(Color.secondary.opacity(0.12))
                                .frame(width: 136, height: 170)
                        }
                    }
                    .padding(.horizontal, 18)
                }
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 14) {
                        ForEach(appState.recommendedPlaylists) { playlist in
                            Button {
                                selectedPlaylist = playlist
                            } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    CoverArtworkView(urlString: playlist.artworkURL, size: 136, cornerRadius: 16)
                                    Text(playlist.title)
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(.primary)
                                        .lineLimit(2)
                                        .frame(width: 136, alignment: .leading)
                                }
                            }
                            .buttonStyle(ClioPressScaleButtonStyle())
                        }
                    }
                    .padding(.horizontal, 18)
                }
            }
        }
    }

    private var chartsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("排行榜")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(Array(appState.cloudCharts.enumerated()), id: \.element.id) { idx, chart in
                        Button {
                            selectedPlaylist = chart
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(chart.title)
                                    .font(.headline.bold())
                                    .foregroundStyle(.white)
                                Text(chart.subtitle)
                                    .font(.caption)
                                    .foregroundStyle(.white.opacity(0.84))
                                Spacer()
                                Image(systemName: "play.circle.fill")
                                    .font(.title2)
                                    .foregroundStyle(.white.opacity(0.88))
                            }
                            .padding(16)
                            .frame(width: 148, height: 138, alignment: .leading)
                            .background(chartGradient(idx), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                        }
                        .buttonStyle(ClioPressScaleButtonStyle())
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    private func chartGradient(_ idx: Int) -> LinearGradient {
        let palettes: [[Color]] = [
            [Color(red: 0.90, green: 0.28, blue: 0.42), Color(red: 0.65, green: 0.16, blue: 0.34)],
            [Color(red: 0.14, green: 0.65, blue: 0.62), Color(red: 0.08, green: 0.42, blue: 0.50)],
            [Color(red: 0.28, green: 0.46, blue: 0.92), Color(red: 0.16, green: 0.28, blue: 0.68)],
            [Color(red: 0.92, green: 0.54, blue: 0.20), Color(red: 0.72, green: 0.32, blue: 0.14)]
        ]
        return LinearGradient(colors: palettes[idx % palettes.count], startPoint: .topLeading, endPoint: .bottomTrailing)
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
                                CoverArtworkView(urlString: song.artworkURL, size: 44, cornerRadius: 10)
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
