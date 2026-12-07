import SwiftUI

struct CloudHubView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var hasInitializedTab = false
    @State private var selectedPlaylist: CloudPlaylist?
    @Namespace private var hubNamespace

    private let titles = ["通用", "网易云音乐", "QQ音乐"]

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                // 顶部三栏液态玻璃分段切换
                HStack(spacing: 4) {
                    ForEach(0..<titles.count, id: \.self) { idx in
                        let selected = selectedTab == idx
                        Button {
                            withAnimation(ClioSpring.snappy) {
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

                TabView(selection: $selectedTab) {
                    generalCloudTab.tag(0)
                    neteaseCloudTab.tag(1)
                    qqCloudTab.tag(2)
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("云端")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $selectedPlaylist) { pl in
                PlaylistDetailSheet(playlist: pl)
                    .environmentObject(appState)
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

    // MARK: - 通用资料库（合并最近播放 & 我喜欢）
    private var generalCloudTab: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                // 我喜欢的音乐卡片
                VStack(alignment: .leading, spacing: 10) {
                    Text("我的收藏")
                        .font(.title3.bold())
                        .padding(.horizontal, 18)

                    if appState.favoriteSongs.isEmpty {
                        Text("在播放器点亮红心即可收藏歌曲到这里")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 18)
                    } else {
                        VStack(spacing: 0) {
                            ForEach(Array(appState.favoriteSongs.prefix(8).enumerated()), id: \.element.id) { idx, song in
                                Button {
                                    appState.play(songs: appState.favoriteSongs, startIndex: idx)
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: song.artworkURL, size: 44, cornerRadius: 10)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(song.title).font(.body.weight(.medium)).lineLimit(1)
                                            Text(song.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                        }
                                        Spacer()
                                        Image(systemName: "heart.fill")
                                            .font(.caption)
                                            .foregroundStyle(.red)
                                    }
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 10)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .padding(.horizontal, 18)
                    }
                }

                // 最近播放
                VStack(alignment: .leading, spacing: 10) {
                    Text("最近播放")
                        .font(.title3.bold())
                        .padding(.horizontal, 18)

                    if appState.recentSongs.isEmpty {
                        Text("暂无最近播放记录")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 18)
                    } else {
                        VStack(spacing: 0) {
                            ForEach(Array(appState.recentSongs.prefix(12).enumerated()), id: \.element.id) { idx, song in
                                Button {
                                    appState.play(songs: appState.recentSongs, startIndex: idx)
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: song.artworkURL, size: 44, cornerRadius: 10)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(song.title).font(.body.weight(.medium)).lineLimit(1)
                                            Text("\(song.artist) · \(song.provider.displayName)")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                    }
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 10)
                                }
                                .buttonStyle(.plain)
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

    // MARK: - 网易云音乐分栏
    private var neteaseCloudTab: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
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
                                            .foregroundStyle(.white.opacity(0.82))
                                        Spacer()
                                        Image(systemName: "chart.bar.fill")
                                            .font(.title2)
                                            .foregroundStyle(.white.opacity(0.65))
                                    }
                                    .padding(16)
                                    .frame(width: 152, height: 146, alignment: .leading)
                                    .background(chartGradient(idx), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                                }
                                .buttonStyle(ClioPressScaleButtonStyle())
                            }
                        }
                        .padding(.horizontal, 18)
                    }
                }

                VStack(alignment: .leading, spacing: 10) {
                    Text("推荐歌单")
                        .font(.title3.bold())
                        .padding(.horizontal, 18)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 14) {
                            ForEach(appState.recommendedPlaylists) { pl in
                                Button {
                                    selectedPlaylist = pl
                                } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        CoverArtworkView(urlString: pl.artworkURL, size: 136, cornerRadius: 16)
                                        Text(pl.title)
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
            .padding(.top, 8)
            .padding(.bottom, appState.currentSong != nil ? 156 : 96)
        }
    }

    // MARK: - QQ 音乐分栏
    private var qqCloudTab: some View {
        ScrollView {
            VStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 8) {
                    Text("QQ 音乐")
                        .font(.title3.bold())
                    Text(appState.qqCookie.isEmpty ? "当前未登录 QQ 音乐，可在「设置 → 账号与登录」扫码/网页登录，或直接使用顶部搜索与 LX 音源播放在线歌曲。" : "QQ 音乐已登录")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(18)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .padding(.horizontal, 18)
            }
            .padding(.top, 8)
            .padding(.bottom, appState.currentSong != nil ? 156 : 96)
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
