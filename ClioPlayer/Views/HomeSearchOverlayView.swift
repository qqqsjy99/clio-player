import SwiftUI

struct HomeSearchOverlayView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Environment(\.clioReservesBottomChrome) private var reservesBottomChrome
    @ObservedObject var search: SearchState
    @FocusState private var isFocused: Bool
    @State private var submittedQuery: String?
    @State private var selectedCategory = "综合"
    @State private var actionSong: Song?
    @Namespace private var scopeNamespace
    @Namespace private var catNamespace

    private let categories = ["综合", "单曲", "专辑", "艺术家"]
    private var prompt: String {
        search.isCloud ? "搜索云端歌曲、歌手" : "搜索本地歌曲、歌手、专辑"
    }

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
                    TextField(prompt, text: $search.query)
                        .accessibilityIdentifier("clio-search-field")
                        .focused($isFocused)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                        .submitLabel(.search)
                        .onSubmit {
                            submittedQuery = trimmedQuery
                            appState.performSearch()
                            search.recordHistory(search.query)
                        }
                    if !search.query.isEmpty {
                        Button {
                            search.query = ""
                            submittedQuery = nil
                            appState.performSearch()
                        } label: {
                            Image(systemName: "xmark")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .frame(width: 24, height: 24)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("清除搜索词")
                    }
                }
                .padding(.horizontal, 16)
                .frame(height: 46)
                .clioGlass(Capsule(), shadowRadius: 10, tintOpacity: 0.16)
                .padding(.horizontal, 18)

                // 本地 / 云端 胶囊筛选
                if !appState.settings.cloudDisabled {
                    HStack(spacing: 4) {
                        filterPill(title: "本地", selected: !search.isCloud, ns: scopeNamespace, id: "scope") {
                            selectSearchMode(isCloud: false)
                        }
                        .accessibilityIdentifier("search-mode-local")
                        filterPill(title: "云端", selected: search.isCloud, ns: scopeNamespace, id: "scope") {
                            selectSearchMode(isCloud: true)
                        }
                        .accessibilityIdentifier("search-mode-cloud")
                    }
                    .padding(4)
                    .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                    .padding(.horizontal, 18)
                }

                // 云端平台筛选胶囊（网易云 / QQ音乐 / 酷我音乐 / 酷狗音乐 / 全部平台）
                // 支持按住拖动预览、松手切换。
                if search.isCloud && !appState.settings.cloudDisabled {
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

                HStack(spacing: 4) {
                    ForEach(categories, id: \.self) { category in
                        filterPill(title: category, selected: selectedCategory == category, ns: catNamespace, id: "category") {
                            withAnimation(ClioSpring.snappy) { selectedCategory = category }
                        }
                    }
                }
                .padding(4)
                .clioGlass(Capsule(), shadowRadius: 8, tintOpacity: 0.12)
                .padding(.horizontal, 18)

                // 输入联想建议：仅在搜索框聚焦且输入内容与已提交关键词不同时展示，避免遮挡搜索结果。
                if isShowingSuggestions {
                    suggestionPanel(suggestionList)
                    Spacer(minLength: 0)
                } else if search.isSearching {
                    Spacer()
                    ProgressView("搜索中…")
                    Spacer()
                } else if search.results.isEmpty {
                    Spacer()
                    if trimmedQuery.isEmpty {
                        emptySearchHint
                    } else {
                        Text("没有找到匹配歌曲")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(Array(search.results.enumerated()), id: \.element.id) { idx, song in
                                HStack(spacing: 8) {
                                    // 行主体可播放；「...」作为同级独立按钮，避免被外层按钮吞掉点击。
                                    Button {
                                        search.recordHistory(search.query)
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
                                            Spacer(minLength: 4)
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .contentShape(Rectangle())
                                    }
                                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.97))

                                    Button {
                                        actionSong = song
                                    } label: {
                                        Image(systemName: "ellipsis")
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(.secondary)
                                            .frame(width: 34, height: 34)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel("歌曲操作")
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
                        }
                        .padding(.horizontal, 18)
                        .padding(.top, 12)
                        .padding(.bottom, ClioAdaptive.contentBottomPadding(
                            landscape: isLandscapeWide,
                            hasMiniPlayer: appState.currentSong != nil,
                            reservesBottomChrome: reservesBottomChrome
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
            if appState.settings.cloudDisabled { selectSearchMode(isCloud: false) }
            isFocused = true
        }
        .onChange(of: appState.settings.cloudDisabled) { disabled in
            if disabled { selectSearchMode(isCloud: false) }
        }
        .onChange(of: search.query) { _ in
            appState.performSearch()
        }
        .sheet(item: $actionSong) { song in
            SongActionsSheet(song: song)
                .environmentObject(appState)
        }
    }

    private func selectSearchMode(isCloud: Bool) {
        guard search.isCloud != isCloud else { return }
        withAnimation(ClioSpring.snappy) { search.isCloud = isCloud }
        appState.performSearch()
    }

    private var trimmedQuery: String {
        search.query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 搜索框聚焦且尚未提交当前关键词时展示联想建议。
    private var isShowingSuggestions: Bool {
        guard isFocused, !trimmedQuery.isEmpty, submittedQuery != trimmedQuery else { return false }
        return !suggestionList.isEmpty
    }

    /// 优先使用云端联想结果；接口暂无结果时回退展示与输入匹配的本地搜索历史。
    private var suggestionList: [SearchSuggestion] {
        guard !trimmedQuery.isEmpty else { return [] }
        if !search.suggestions.isEmpty {
            return Array(search.suggestions.prefix(6))
        }
        return search.history
            .filter { $0.localizedCaseInsensitiveContains(trimmedQuery) }
            .prefix(6)
            .map {
                SearchSuggestion(
                    id: "history:\($0)",
                    keyword: $0,
                    title: $0,
                    subtitle: "最近搜索",
                    kind: .history
                )
            }
    }

    private func applySuggestion(_ suggestion: SearchSuggestion) {
        search.query = suggestion.keyword
        submittedQuery = suggestion.keyword
        search.recordHistory(suggestion.keyword)
        appState.performSearch()
        isFocused = true
    }

    private func suggestionPanel(_ items: [SearchSuggestion]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.element.id) { idx, suggestion in
                Button {
                    applySuggestion(suggestion)
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: suggestion.kind.iconName)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(Color.accentColor)
                            .frame(width: 20)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(suggestion.title)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            if !suggestion.subtitle.isEmpty {
                                Text(suggestion.subtitle)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                        Spacer(minLength: 4)
                        Image(systemName: "arrow.up.left")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if idx < items.count - 1 {
                    Divider().padding(.leading, 44)
                }
            }
        }
        .background(
            Color(.secondarySystemGroupedBackground).opacity(0.88),
            in: RoundedRectangle(cornerRadius: 16, style: .continuous)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.6)
        )
        .padding(.horizontal, 18)
    }

    /// 搜索空态：展示最近搜索标签（可清除），没有历史时给出输入提示。
    private var emptySearchHint: some View {
        VStack(spacing: 16) {
            if !search.history.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("最近搜索")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button {
                            withAnimation(ClioSpring.snappy) { search.clearHistory() }
                        } label: {
                            Text("清除")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(Color.accentColor)
                        }
                        .buttonStyle(.plain)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(search.history, id: \.self) { keyword in
                                Button {
                                    search.query = keyword
                                    submittedQuery = keyword
                                    search.recordHistory(keyword)
                                    appState.performSearch()
                                    isFocused = true
                                } label: {
                                    Text(keyword)
                                        .font(.footnote.weight(.medium))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 7)
                                        .background(Color.primary.opacity(0.08), in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 18)
            }

            Text(search.isCloud ? "输入歌名或歌手开始搜索" : "输入歌名、歌手或专辑搜索本地曲库")
                .font(.subheadline)
                .foregroundStyle(.secondary)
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
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// 配合苹果原生 `Tab(role: .search)` 的独立搜索页（1:1 适配 Apple Music 原生 Liquid Glass 搜索流）
struct NativeSearchTabView: View {
    @EnvironmentObject var appState: AppState
    @ObservedObject var search: SearchState
    @State private var actionSong: Song?

    private var nativeSuggestions: [SearchSuggestion] {
        let query = search.query.trimmingCharacters(in: .whitespacesAndNewlines)
        if query.isEmpty {
            return search.history.prefix(6).map {
                SearchSuggestion(id: "history:\($0)", keyword: $0, title: $0, subtitle: "最近搜索", kind: .history)
            }
        }
        if !search.suggestions.isEmpty {
            return Array(search.suggestions.prefix(6))
        }
        return search.history
            .filter { $0.localizedCaseInsensitiveContains(query) }
            .prefix(6)
            .map {
                SearchSuggestion(id: "history:\($0)", keyword: $0, title: $0, subtitle: "最近搜索", kind: .history)
            }
    }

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
                    VStack(spacing: 14) {
                        if search.query.isEmpty && !search.history.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Text("最近搜索")
                                        .font(.footnote.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    Button("清除") {
                                        withAnimation(ClioSpring.snappy) { search.clearHistory() }
                                    }
                                    .font(.caption.weight(.medium))
                                    .buttonStyle(.plain)
                                }
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        ForEach(search.history, id: \.self) { keyword in
                                            Button(keyword) {
                                                search.query = keyword
                                                search.recordHistory(keyword)
                                                appState.performSearch()
                                            }
                                            .font(.footnote.weight(.medium))
                                            .buttonStyle(.bordered)
                                            .buttonBorderShape(.capsule)
                                        }
                                    }
                                }
                            }
                            .padding(.horizontal, 18)
                        }
                        Text(search.query.isEmpty ? "输入歌名或歌手开始搜索" : "没有找到匹配歌曲")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                } else {
                    List {
                        ForEach(Array(search.results.enumerated()), id: \.element.id) { idx, song in
                            HStack(spacing: 12) {
                                Button {
                                    search.recordHistory(search.query)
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
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 38, height: 38)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("歌曲操作")
                            }
                            .listRowSeparator(.hidden)
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("搜索")
            .searchable(text: $search.query, prompt: "搜索歌曲、歌手")
            .searchSuggestions {
                ForEach(nativeSuggestions) { suggestion in
                    Button {
                        search.query = suggestion.keyword
                        search.recordHistory(suggestion.keyword)
                        appState.performSearch()
                    } label: {
                        Label("\(suggestion.title)  \(suggestion.subtitle)", systemImage: suggestion.kind.iconName)
                    }
                    .searchCompletion(suggestion.keyword)
                }
            }
            .onSubmit(of: .search) {
                appState.performSearch()
                search.recordHistory(search.query)
            }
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
