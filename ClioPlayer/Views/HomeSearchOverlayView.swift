import SwiftUI

struct HomeSearchOverlayView: View {
    @EnvironmentObject var appState: AppState
    @Binding var isPresented: Bool
    @FocusState private var isFocused: Bool
    @State private var selectedCategory = "综合"
    @State private var actionSong: Song?
    @Namespace private var scopeNamespace
    @Namespace private var sourceNamespace
    @Namespace private var catNamespace

    private let categories = ["综合", "单曲", "专辑", "艺术家"]

    var body: some View {
        ZStack {
            // 全屏毛玻璃遮罩背景
            Rectangle()
                .fill(.ultraThinMaterial)
                .ignoresSafeArea()

            VStack(spacing: 12) {
                Text("搜索")
                    .font(.headline.weight(.semibold))
                    .padding(.top, 8)

                // 悬浮玻璃搜索框
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                    TextField("搜索歌曲、歌手", text: $appState.searchQuery)
                        .focused($isFocused)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                        .submitLabel(.search)
                        .onSubmit { appState.performSearch() }
                    if !appState.searchQuery.isEmpty {
                        Button {
                            appState.searchQuery = ""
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
                    filterPill(title: "本地", selected: !appState.searchIsCloud, ns: scopeNamespace, id: "scope") {
                        withAnimation(ClioSpring.snappy) {
                            appState.searchIsCloud = false
                            appState.performSearch()
                        }
                    }
                    filterPill(title: "云端", selected: appState.searchIsCloud, ns: scopeNamespace, id: "scope") {
                        withAnimation(ClioSpring.snappy) {
                            appState.searchIsCloud = true
                            appState.performSearch()
                        }
                    }
                }
                .padding(4)
                .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                .padding(.horizontal, 18)

                // 云端平台筛选胶囊（网易云 / QQ音乐 / 酷我音乐 / 酷狗音乐 / 全部平台）
                if appState.searchIsCloud {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 4) {
                            ForEach([SearchScope.netease, .qq, .kuwo, .kugou, .all]) { scope in
                                let selected = appState.searchScope == scope
                                Button {
                                    withAnimation(ClioSpring.snappy) {
                                        appState.searchScope = scope
                                        appState.performSearch()
                                    }
                                } label: {
                                    Text(scope.title)
                                        .font(.footnote.weight(selected ? .semibold : .medium))
                                        .foregroundStyle(selected ? .primary : .secondary)
                                        .padding(.horizontal, 14)
                                        .frame(height: 34)
                                        .background {
                                            if selected {
                                                Capsule()
                                                    .fill(Color.primary.opacity(0.11))
                                                    .matchedGeometryEffect(id: "source-pill", in: sourceNamespace)
                                            }
                                        }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(4)
                    }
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

                // 搜索结果毛玻璃卡片流
                if appState.isSearching {
                    Spacer()
                    ProgressView("搜索中…")
                    Spacer()
                } else if appState.searchResults.isEmpty {
                    Spacer()
                    Text(appState.searchQuery.isEmpty ? "输入歌名或歌手开始搜索" : "没有找到匹配歌曲")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(Array(appState.searchResults.enumerated()), id: \.element.id) { idx, song in
                                Button {
                                    appState.play(songs: appState.searchResults, startIndex: idx)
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
                                    .clioGlass(RoundedRectangle(cornerRadius: 20, style: .continuous), shadowRadius: 8, tintOpacity: 0.14)
                                }
                                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.97))
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.top, 12)
                        .padding(.bottom, appState.currentSong != nil ? 156 : 96)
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
        .onChange(of: appState.searchQuery) { _ in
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
    @State private var actionSong: Song?

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                // 本地 / 云端切换
                Picker("范围", selection: $appState.searchIsCloud) {
                    Text("云端").tag(true)
                    Text("本地").tag(false)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 18)
                .onChange(of: appState.searchIsCloud) { _ in
                    appState.performSearch()
                }

                if appState.searchIsCloud {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach([SearchScope.netease, .qq, .kuwo, .kugou, .all]) { scope in
                                let selected = appState.searchScope == scope
                                Button {
                                    appState.searchScope = scope
                                    appState.performSearch()
                                } label: {
                                    Text(scope.title)
                                        .font(.caption.weight(selected ? .semibold : .medium))
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .background(
                                            selected ? appState.effectiveAccentColor.opacity(0.18) : Color.secondary.opacity(0.12),
                                            in: Capsule()
                                        )
                                        .foregroundStyle(selected ? appState.effectiveAccentColor : .primary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 18)
                    }
                }

                if appState.isSearching {
                    Spacer()
                    ProgressView("搜索中…")
                    Spacer()
                } else if appState.searchResults.isEmpty {
                    Spacer()
                    Text(appState.searchQuery.isEmpty ? "输入歌名或歌手开始搜索" : "没有找到匹配歌曲")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                } else {
                    List {
                        ForEach(Array(appState.searchResults.enumerated()), id: \.element.id) { idx, song in
                            HStack(spacing: 12) {
                                Button {
                                    appState.play(songs: appState.searchResults, startIndex: idx)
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
            .searchable(text: $appState.searchQuery, prompt: "搜索歌曲、歌手")
            .onChange(of: appState.searchQuery) { _ in
                appState.performSearch()
            }
            .sheet(item: $actionSong) { song in
                SongActionsSheet(song: song)
                    .environmentObject(appState)
            }
        }
    }
}
