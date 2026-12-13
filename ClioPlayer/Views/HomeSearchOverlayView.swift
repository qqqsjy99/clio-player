import SwiftUI

struct HomeSearchOverlayView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Binding var isPresented: Bool
    @ObservedObject var search: SearchState
    @FocusState private var isFocused: Bool
    @State private var selectedCategory = "综合"
    @State private var actionSong: Song?
    @Namespace private var scopeNamespace
    @Namespace private var catNamespace

    private let categories = ["综合", "单曲", "专辑", "艺术家"]

    var body: some View {
        ZStack {
            // 全屏毛玻璃遮罩背景
            Rectangle()
                .fill(.ultraThinMaterial)
                .ignoresSafeArea(edges: isLandscapeWide ? Edge.Set() : Edge.Set.all)

            VStack(spacing: 12) {
                Text("搜索")
                    .font(.headline.weight(.semibold))
                    .padding(.top, 8)

                // 悬浮玻璃搜索框
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                    TextField("搜索歌曲、歌手", text: $search.query)
                        .focused($isFocused)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                        .submitLabel(.search)
                        .onSubmit { appState.performSearch() }
                    if !search.query.isEmpty {
                        Button {
                            search.query = ""
                            appState.performSearch()
                        } label: {
                            Image(systemName: "xmark")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .frame(width: 24, height: 24)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
                .frame(height: 46)
                .clioGlass(Capsule(), shadowRadius: 10, tintOpacity: 0.16)
                .padding(.horizontal, 18)

                // 本地 / 云端 胶囊筛选
                HStack(spacing: 4) {
                    filterPill(title: "本地", selected: !search.isCloud, ns: scopeNamespace, id: "scope") {
                        withAnimation(ClioSpring.snappy) {
                            search.isCloud = false
                            appState.performSearch()
                        }
                    }
                    filterPill(title: "云端", selected: search.isCloud, ns: scopeNamespace, id: "scope") {
                        withAnimation(ClioSpring.snappy) {
                            search.isCloud = true
                            appState.performSearch()
                        }
                    }
                }
                .padding(4)
                .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                .padding(.horizontal, 18)

                // 云端平台筛选胶囊（网易云 / QQ音乐 / 酷我音乐 / 酷狗音乐 / 全部平台）
                // 支持按住拖动预览、松手切换。
                if search.isCloud {
                    ClioDragSegmentedControl(
                        items: [SearchScope.netease, .qq, .kuwo, .kugou, .all],
                        title: { $0.title },
                        selection: $search.scope,
                        height: 34,
                        font: .footnote,
                        onChange: { appState.performSearch() }
                    )
                    .padding(4)
                    .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                    .padding(.horizontal, 18)
                }

                // 搜索分类胶囊（综合 / 单曲 / 专辑 / 艺术家）
                HStack(spacing: 4) {
                    ForEach(categories, id: \.self) { cat in
                        filterPill(title: cat, selected: selectedCategory == cat, ns: catNamespace, id: "cat") {
                            withAnimation(ClioSpring.snappy) { selectedCategory = cat }
                        }
                    }
                }
                .padding(4)
                .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                .padding(.horizontal, 18)

                // 搜索结果卡片流（外层已有全屏 .ultraThinMaterial，每行用轻量半透底板替代逐行实时液态玻璃模糊，确保长列表 120fps 滑动）
                if search.isSearching {
                    Spacer()
                    ProgressView("搜索中…")
                    Spacer()
                } else if search.results.isEmpty {
                    Spacer()
                    Text(search.query.isEmpty ? "输入歌名或歌手开始搜索" : "没有找到匹配歌曲")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(Array(search.results.enumerated()), id: \.element.id) { idx, song in
                                Button {
                                    appState.play(songs: search.results, startIndex: idx)
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 12)
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(song.title)
                                                .font(.body.weight(.semibold))
                                                .foregroundStyle(.primary)
                                                .lineLimit(1)
                                            Text("\(song.artist) · \(song.provider.displayName)")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                        Button {
                                            actionSong = song
                                        } label: {
                                            Image(systemName: "ellipsis")
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(.secondary)
                                                .frame(width: 32, height: 32)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 10)
                                    .background(
                                        Color(.secondarySystemGroupedBackground).opacity(0.80),
                                        in: RoundedRectangle(cornerRadius: 20, style: .continuous)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.6)
                                    )
                                }
                                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.97))
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.top, 12)
                        .padding(.bottom, ClioAdaptive.contentBottomPadding(
                            landscape: isLandscapeWide,
                            hasMiniPlayer: appState.currentSong != nil
                        ))
                    }
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .clear, location: 0.0),
                                .init(color: .white, location: 0.04),
                                .init(color: .white, location: 1.0)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                }
            }
        }
        .onAppear {
            isFocused = true
        }
        .onChange(of: search.query) { _ in
            appState.performSearch()
        }
        .sheet(item: $actionSong) { song in
            SongActionsSheet(song: song)
                .environmentObject(appState)
        }
    }

    private func filterPill(
        title: String,
        selected: Bool,
        ns: Namespace.ID,
        id: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(selected ? .semibold : .medium))
                .foregroundStyle(selected ? .primary : .secondary)
                .frame(maxWidth: .infinity)
                .frame(height: 34)
                .background {
                    if selected {
                        Capsule()
                            .fill(Color.primary.opacity(0.11))
                            .matchedGeometryEffect(id: id, in: ns)
                    }
                }
        }
        .buttonStyle(.plain)
    }
}

/// 配合苹果原生 `Tab(role: .search)` 的独立搜索页（1:1 适配 Apple Music 原生 Liquid Glass 搜索流）
struct NativeSearchTabView: View {
    @EnvironmentObject var appState: AppState
    @ObservedObject var search: SearchState
    @State private var actionSong: Song?

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                // 本地 / 云端切换
                Picker("范围", selection: $search.isCloud) {
                    Text("云端").tag(true)
                    Text("本地").tag(false)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 18)
                .onChange(of: search.isCloud) { _ in
                    appState.performSearch()
                }

                if search.isCloud {
                    // 支持按住拖动预览、松手切换
                    ClioDragSegmentedControl(
                        items: [SearchScope.netease, .qq, .kuwo, .kugou, .all],
                        title: { $0.title },
                        selection: $search.scope,
                        height: 34,
                        font: .caption,
                        onChange: { appState.performSearch() }
                    )
                    .padding(.horizontal, 18)
                }

                if search.isSearching {
                    Spacer()
                    ProgressView("搜索中…")
                    Spacer()
                } else if search.results.isEmpty {
                    Spacer()
                    Text(search.query.isEmpty ? "输入歌名或歌手开始搜索" : "没有找到匹配歌曲")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                } else {
                    List {
                        ForEach(Array(search.results.enumerated()), id: \.element.id) { idx, song in
                            HStack(spacing: 12) {
                                Button {
                                    appState.play(songs: search.results, startIndex: idx)
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 11)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(song.title).font(.body.weight(.medium)).lineLimit(1)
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
                                        .frame(width: 30, height: 30)
                                }
                                .buttonStyle(.plain)
                            }
                            .listRowSeparator(.hidden)
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("搜索")
            .searchable(text: $search.query, prompt: "搜索歌曲、歌手")
            .onChange(of: search.query) { _ in
                appState.performSearch()
            }
            .sheet(item: $actionSong) { song in
                SongActionsSheet(song: song)
                    .environmentObject(appState)
            }
        }
    }
}
