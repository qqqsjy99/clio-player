import SwiftUI

private struct ClioOptionalTapModifier: ViewModifier {
    let enabled: Bool
    let action: () -> Void

    @ViewBuilder
    func body(content: Content) -> some View {
        if enabled {
            content.onTapGesture(perform: action)
        } else {
            content
        }
    }
}

struct HomeView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Environment(\.clioReservesBottomChrome) private var reservesBottomChrome
    let onOpenSettings: () -> Void
    @State private var selectedPlaylist: CloudPlaylist?
    @State private var actionSong: Song?
    @State private var showReport = false
    @State private var showAllCharts = false
    @State private var splitPlatform = 0
    @State private var albumPageOffset = 0
    @State private var selectedAlbum: CloudAlbum?
    @State private var showSectionEditor = false

    var body: some View {
        let mode: HomeContentMode = appState.settings.cloudDisabled ? .local : appState.settings.homeContent

        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 22) {
                    // 顶部标题与设置按钮；只有沉浸式横幅样式才显示完整头图
                    switch appState.settings.homeBannerStyle {
                    case .immersive, .immersiveGlass, .frostedPoster, .fluidGlow:
                        homeProfileHeader
                    case .hidden, .roundedCard:
                        compactTopBar
                    }

                    if mode == .split {
                        splitSwitcher
                    }

                    switch mode {
                    case .netease:
                        neteaseHomeSections
                    case .qq:
                        qqHomeSections
                    case .split:
                        if splitPlatform == 0 {
                            neteaseHomeSections
                        } else {
                            qqHomeSections
                        }
                    case .local:
                        localHomeSections
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, ClioAdaptive.contentBottomPadding(
                    landscape: isLandscapeWide,
                    hasMiniPlayer: appState.currentSong != nil,
                    reservesBottomChrome: reservesBottomChrome
                ))
            }
            .overlay(alignment: .top) {
                statusBarFadeMask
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
            .sheet(item: $actionSong) { song in
                SongActionsSheet(song: song)
                    .environmentObject(appState)
            }
            .sheet(isPresented: $showReport) {
                ListeningReportSheet()
                    .environmentObject(appState)
            }
            .sheet(isPresented: $showAllCharts) {
                AllChartsSheet { chart in
                    showAllCharts = false
                    selectedPlaylist = chart
                }
                .environmentObject(appState)
            }
            .sheet(item: $selectedAlbum) { album in
                NavigationStack {
                    CloudAlbumDetailLoader(album: album)
                }
                .environmentObject(appState)
                .clioSheetPresentation(detents: [.large])
            }
            .sheet(isPresented: $showSectionEditor) {
                NavigationStack {
                    HomeSectionOrderView(isQq: activeSectionEditorIsQq, isModal: true)
                }
                .environmentObject(appState)
                .clioSheetPresentation(detents: [.large])
            }
        }
    }

    private var activeSectionEditorIsQq: Bool {
        switch appState.settings.homeContent {
        case .qq: return true
        case .split: return splitPlatform == 1
        default: return false
        }
    }

    /// 首页副标题只展示音源名称，去掉脚本头部里的过期时间，避免单行截断。
    private func headerSourceName(_ raw: String) -> String {
        let stripped = raw.replacingOccurrences(
            of: #"\s*\[过期[^\]]*\]\s*$"#,
            with: "",
            options: .regularExpression
        )
        let trimmed = stripped.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? raw : trimmed
    }

    /// 顶部状态栏渐变遮罩：滚动内容经过状态栏时淡出，避免文字与时间 / 灵动岛重叠。
    private var statusBarFadeMask: some View {
        LinearGradient(
            stops: [
                .init(color: Color(.systemGroupedBackground), location: 0.0),
                .init(color: Color(.systemGroupedBackground).opacity(0.92), location: 0.55),
                .init(color: Color(.systemGroupedBackground).opacity(0.0), location: 1.0)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        .frame(height: ClioAdaptive.windowTopSafeAreaInset + 14)
        .frame(maxWidth: .infinity)
        .ignoresSafeArea(edges: .top)
        .allowsHitTesting(false)
    }

    // MARK: - 顶部精简标题栏（当横幅设置为「不显示」时）
    private var compactTopBar: some View {
        let isLocal = appState.settings.cloudDisabled || appState.settings.homeContent == .local
        return HStack(spacing: 8) {
            Text("Clio Player")
                .font(.largeTitle.bold())
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Spacer(minLength: 4)
            if !isLocal {
                Button {
                    showSectionEditor = true
                } label: {
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 40, height: 40)
                        .clioGlass(Circle(), shadowRadius: 8, tintOpacity: 0.16)
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                .accessibilityLabel("首页板块排序")
            }
            if !isLandscapeWide { settingsButton }
        }
        .padding(.horizontal, 18)
        .padding(.top, 4)
    }

    // MARK: - 顶部个性化头图（对齐 Android：大标题 + 头像欢迎行 + 板块管理）
    private var homeProfileHeader: some View {
        let bannerStyle = appState.settings.homeBannerStyle
        let accent = appState.effectiveAccentColor
        let metrics = ClioStyleMetrics.forStyle(appState.settings.interfaceStyle)
        let isLocal = appState.settings.cloudDisabled || appState.settings.homeContent == .local
        let nickname = isLocal
            ? appState.settings.localNickname
            : (appState.neteaseProfile?.nickname ?? "")
        let avatarURL = isLocal ? "" : (appState.neteaseProfile?.avatarURL ?? "")
        let subtitle: String = {
            if isLocal { return appState.settings.localSignature }
            if let sig = appState.neteaseProfile?.signature, !sig.isEmpty { return sig }
            var parts: [String] = []
            if !appState.neteaseCookie.isEmpty { parts.append("网易云已登录") }
            if !appState.qqCookie.isEmpty { parts.append("QQ音乐已登录") }
            if !appState.lxScriptName.isEmpty { parts.append("音源：\(headerSourceName(appState.lxScriptName))") }
            if !parts.isEmpty { return parts.joined(separator: " · ") }
            return isLandscapeWide ? "在侧栏设置中管理账号与音源" : "点击右上角管理账号与音源"
        }()
        let hasNickname = !nickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty

        return VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .center, spacing: 8) {
                Text("Clio Player")
                    .font(isLandscapeWide ? .title.bold() : .largeTitle.bold())
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)

                Spacer(minLength: 4)

                if !isLocal {
                    Button {
                        showSectionEditor = true
                    } label: {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.primary)
                            .frame(width: 40, height: 40)
                            .clioGlass(Circle(), shadowRadius: 8, tintOpacity: 0.16)
                    }
                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                    .accessibilityLabel("首页板块排序")
                }

                if !isLandscapeWide { settingsButton }
            }

            HStack(spacing: 12) {
                if !avatarURL.isEmpty {
                    CoverArtworkView(urlString: avatarURL, size: 46, cornerRadius: 23)
                        .overlay(Circle().strokeBorder(Color.white.opacity(0.45), lineWidth: 1.5))
                        .shadow(color: .black.opacity(0.14), radius: 6, y: 3)
                } else {
                    Image("clio_logo")
                        .resizable()
                        .scaledToFill()
                        .frame(width: 46, height: 46)
                        .clipShape(Circle())
                        .overlay(Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 1))
                        .shadow(color: Color.black.opacity(0.10), radius: 6, y: 3)
                }

                VStack(alignment: .leading, spacing: 2) {
                    if hasNickname {
                        Text("欢迎，")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text(nickname)
                            .font(.headline)
                            .lineLimit(1)
                    } else {
                        Text("欢迎回来")
                            .font(.subheadline.weight(.semibold))
                    }
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
                Spacer(minLength: 0)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            bannerBackground(style: bannerStyle, accent: accent, corner: metrics.cardCorner)
        }
        .padding(.horizontal, (bannerStyle == .immersive || bannerStyle == .immersiveGlass) ? 0 : 18)
        .contentShape(Rectangle())
        .modifier(ClioOptionalTapModifier(enabled: !isLandscapeWide, action: onOpenSettings))
    }

    private var settingsButton: some View {
        Button(action: onOpenSettings) {
            Image(systemName: "gearshape.fill")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(.primary)
                .frame(width: 40, height: 40)
                .clioGlass(Circle(), shadowRadius: 8, tintOpacity: 0.16)
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
        .accessibilityLabel("设置")
        .accessibilityIdentifier("home-settings")
    }

    @ViewBuilder
    private func bannerBackground(style: HomeBannerStyle, accent: Color, corner: CGFloat) -> some View {
        switch style {
        case .hidden:
            Color.clear
        case .roundedCard:
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [
                            accent.opacity(0.20),
                            accent.opacity(0.07),
                            Color(.secondarySystemGroupedBackground)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .overlay(
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.22), lineWidth: 0.8)
                )
        case .immersive:
            LinearGradient(
                colors: [accent.opacity(0.22), Color(.systemGroupedBackground)],
                startPoint: .top,
                endPoint: .bottom
            )
        case .immersiveGlass:
            Rectangle()
                .fill(.ultraThinMaterial)
                .overlay(
                    LinearGradient(
                        colors: [accent.opacity(0.18), .clear],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
        case .frostedPoster:
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(.thinMaterial)
                .overlay(
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.32), lineWidth: 0.8)
                )
        case .fluidGlow:
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [
                            accent.opacity(0.24),
                            Color(.secondarySystemGroupedBackground),
                            accent.opacity(0.12)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
        }
    }

    // MARK: - 分栏模式顶部切换器（按住拖动预览、松手切换）
    private var splitSwitcher: some View {
        ClioDragSegmentedControl(
            items: [0, 1],
            title: { $0 == 0 ? "网易云音乐" : "QQ音乐" },
            selection: $splitPlatform,
            height: 34
        )
        .padding(4)
        .clioGlass(Capsule(), shadowRadius: 6, tintOpacity: 0.12)
        .padding(.horizontal, 18)
    }

    // MARK: - 网易云首页（第一行官方海报轮播栏 + 1:1 对齐 APK 板块顺序）
    @ViewBuilder
    private var neteaseHomeSections: some View {
        let hidden = Set(appState.settings.neteaseHomeHidden)
        // 若仍为旧默认顺序，自动将官方海报轮播栏置顶为第一行
        let rawOrder: [String] = {
            let saved = appState.settings.neteaseHomeOrder
            if saved == ["daily_radar", "singles", "recent", "banners", "recommend", "charts", "discover_albums"] {
                return ["banners", "daily_radar", "singles", "recent", "recommend", "charts", "discover_albums"]
            }
            return saved
        }()
        let visibleIds = rawOrder.filter { !hidden.contains($0) }

        ForEach(visibleIds, id: \.self) { sectionId in
            switch sectionId {
            case "banners":
                bannerCarouselSection
            case "daily_radar":
                spotlightSection
            case "singles":
                recommendedSinglesSection(
                    title: "为你推荐的单曲",
                    songs: appState.recommendedSongs,
                    refresh: { Task { await appState.refreshRecommendedSingles() } }
                )
            case "recent":
                if !appState.recentSongs.isEmpty {
                    recentSongsSection
                }
            case "recommend":
                recommendedPlaylistsSection(
                    playlists: appState.recommendedPlaylists,
                    refresh: { Task { await appState.refreshRecommendedPlaylists() } }
                )
            case "charts":
                chartsSection
            case "discover_albums":
                discoverAlbumsSection
            default:
                EmptyView()
            }
        }
    }

    // MARK: - QQ 音乐真实首页板块（对齐 Android CloudHomePage QQ 布局）
    @ViewBuilder
    private var qqHomeSections: some View {
        let hidden = Set(appState.settings.qqHomeHidden)
        let defaultOrder = ["singles", "banners", "new_songs", "hot_playlists", "new_albums", "charts", "playlists"]
        // 兼容旧版本保存的顺序：旧默认值补齐为 Android 1.0.28 的完整顺序，
        // 其余自定义顺序仅把新增板块按默认位置追加，保留用户已有排序。
        let saved = appState.settings.qqHomeOrder
        let rawOrder: [String] = {
            if saved == ["singles", "new_songs", "hot_playlists", "charts"] {
                return defaultOrder
            }
            let known = saved.filter { defaultOrder.contains($0) }
            return known + defaultOrder.filter { !known.contains($0) }
        }()
        let visibleIds = rawOrder.filter { !hidden.contains($0) }

        let hasAnyContent = !appState.qqBanners.isEmpty
            || !appState.qqRecommendedSongs.isEmpty
            || !appState.qqNewSongs.isEmpty
            || !appState.qqHotPlaylists.isEmpty
            || !appState.qqNewAlbums.isEmpty
            || !appState.qqCharts.isEmpty
            || !appState.qqRecommendedPlaylists.isEmpty

        if appState.qqCookie.isEmpty {
            // 对齐 Android QqHomePage：未登录仍展示公开内容，仅个人歌单需要登录。
            HStack(spacing: 12) {
                Image(systemName: "person.crop.circle.badge.exclamationmark")
                    .font(.title2)
                    .foregroundStyle(Color.accentColor)
                VStack(alignment: .leading, spacing: 2) {
                    Text("未登录 QQ 音乐 · 正在展示公开内容")
                        .font(.subheadline.weight(.semibold))
                    Text("新歌、热门歌单与排行榜可直接浏览；登录后可同步个人歌单")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                Button {
                    onOpenSettings()
                } label: {
                    Text("登录")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Color.accentColor.opacity(0.14), in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(14)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .padding(.horizontal, 18)
        }

        ForEach(visibleIds, id: \.self) { sectionId in
            switch sectionId {
            case "singles":
                if !appState.qqRecommendedSongs.isEmpty {
                    recommendedSinglesSection(
                        title: "推荐单曲",
                        songs: appState.qqRecommendedSongs,
                        refresh: { Task { await appState.refreshQqHome() } }
                    )
                }
            case "banners":
                qqBannerCarouselSection
            case "new_songs":
                if !appState.qqNewSongs.isEmpty {
                    songStripSection(
                        title: "新歌速递",
                        songs: Array(appState.qqNewSongs.prefix(15)),
                        refresh: { Task { await appState.refreshQqHome() } }
                    )
                }
            case "hot_playlists":
                if !appState.qqHotPlaylists.isEmpty {
                    recommendedPlaylistsSection(
                        title: "精选热门歌单",
                        playlists: Array(appState.qqHotPlaylists.prefix(12)),
                        refresh: { Task { await appState.refreshQqHome() } }
                    )
                }
            case "new_albums":
                albumCardsSection(
                    title: "新碟上架",
                    albums: Array(appState.qqNewAlbums.prefix(12)),
                    refresh: { Task { await appState.refreshQqHome() } }
                )
            case "charts":
                if !appState.qqCharts.isEmpty {
                    qqChartsSection
                }
            case "playlists":
                if !appState.qqRecommendedPlaylists.isEmpty {
                    recommendedPlaylistsSection(
                        title: "推荐歌单",
                        playlists: Array(appState.qqRecommendedPlaylists.prefix(12)),
                        refresh: { Task { await appState.refreshQqHome() } }
                    )
                }
            default:
                EmptyView()
            }
        }

        if !visibleIds.isEmpty && !hasAnyContent {
            if appState.isLoadingHome {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("正在加载 QQ 音乐公开内容…")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(18)
            } else {
                VStack(alignment: .leading, spacing: 4) {
                    Text("QQ 音乐公开内容暂未加载")
                        .font(.subheadline.weight(.semibold))
                    Text("请下拉刷新重试；登录后可同步个人歌单")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(14)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .padding(.horizontal, 18)
            }
        }
    }

    // MARK: - QQ 官方焦点图海报（2.5:1，对齐 Android CloudHomeBannerStack）
    @ViewBuilder
    private var qqBannerCarouselSection: some View {
        if !appState.qqBanners.isEmpty {
            HomeBannerCarouselView(banners: appState.qqBanners, aspectRatio: 2.5) { banner in
                if banner.targetType == 10002 && !banner.targetId.isEmpty {
                    selectedAlbum = CloudAlbum(
                        id: "qq:album:\(banner.targetId)",
                        title: banner.typeTitle.isEmpty ? "QQ 音乐新碟" : banner.typeTitle,
                        artist: "",
                        artworkURL: banner.imageURL,
                        provider: .qq
                    )
                } else if !banner.urlString.isEmpty, let url = URL(string: banner.urlString) {
                    UIApplication.shared.open(url)
                } else if let first = appState.qqRecommendedPlaylists.first {
                    selectedPlaylist = first
                }
            }
            .padding(.horizontal, 18)
        }
    }

    // MARK: - QQ 排行榜（紧凑海报卡，点开复用歌单详情）
    private var qqChartsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("QQ音乐排行榜")
                    .font(.title3.bold())
                Spacer()
                sectionRefreshButton { Task { await appState.refreshQqHome() } }
            }
            .padding(.horizontal, 18)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(appState.qqCharts) { chart in
                        Button {
                            selectedPlaylist = chart
                        } label: {
                            VStack(alignment: .leading, spacing: 7) {
                                CoverArtworkView(urlString: chart.artworkURL, size: 160, cornerRadius: 16)
                                Text(chart.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                Text(chart.subtitle)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            .frame(width: 160, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(ClioPressScaleButtonStyle())
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    // MARK: - 本地首页视图
    @ViewBuilder
    private var localHomeSections: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("本地曲库概览")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            HStack(spacing: 12) {
                localStatCard(title: "本地歌曲", value: "\(appState.localSongs.count)", icon: "music.note")
                localStatCard(title: "我的收藏", value: "\(appState.localFavoriteSongs.count)", icon: "heart.fill")
                localStatCard(title: "最近播放", value: "\(appState.recentSongs.count)", icon: "clock.fill")
            }
            .padding(.horizontal, 18)
        }

        if !appState.recentSongs.isEmpty {
            recentSongsSection
        }

        if !appState.localSongs.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text("本地全部曲目")
                    .font(.title3.bold())
                    .padding(.horizontal, 18)
                threeRowSongStrip(songs: Array(appState.localSongs.prefix(24)))
            }
        }
    }

    private func localStatCard(title: String, value: String, icon: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Image(systemName: icon)
                .font(.headline)
                .foregroundStyle(Color.accentColor)
            Text(value)
                .font(.title2.bold().monospacedDigit())
            Text(title)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    // MARK: - 今日精选（1:1 还原 Android SeamlessCard：上封面 + 下文字与独立圆形播放按钮）
    private var spotlightSection: some View {
        let firstSong = appState.recommendedSongs.first
        let roamSong = appState.recommendedSongs.dropFirst().first
        let radarPl = appState.recommendedPlaylists.first
        let pickPl = appState.recommendedPlaylists.dropFirst().first

        return VStack(alignment: .leading, spacing: 10) {
            Text("今日精选")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 14) {
                    seamlessSpotlightCard(
                        title: "每日推荐",
                        subtitle: firstSong?.title ?? "根据听歌口味精选",
                        tint: Color(red: 0.90, green: 0.30, blue: 0.44),
                        artwork: firstSong?.artworkURL ?? ""
                    ) {
                        if !appState.recommendedSongs.isEmpty {
                            appState.play(songs: appState.recommendedSongs, startIndex: 0)
                        }
                    }

                    seamlessSpotlightCard(
                        title: "私人漫游",
                        subtitle: roamSong.map { "下一首：\($0.title)" } ?? "随机发现好声音",
                        tint: Color(red: 0.18, green: 0.48, blue: 0.92),
                        artwork: roamSong?.artworkURL ?? ""
                    ) {
                        if !appState.recommendedSongs.isEmpty {
                            appState.play(songs: appState.recommendedSongs.shuffled(), startIndex: 0)
                        }
                    }

                    if let radarPl {
                        seamlessSpotlightCard(
                            title: "雷达歌单",
                            subtitle: radarPl.title,
                            tint: Color(red: 0.12, green: 0.64, blue: 0.56),
                            artwork: radarPl.artworkURL
                        ) {
                            selectedPlaylist = radarPl
                        }
                    }

                    if let pickPl {
                        seamlessSpotlightCard(
                            title: "精选歌单",
                            subtitle: pickPl.title,
                            tint: Color(red: 0.56, green: 0.36, blue: 0.86),
                            artwork: pickPl.artworkURL
                        ) {
                            selectedPlaylist = pickPl
                        }
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    private func seamlessSpotlightCard(
        title: String,
        subtitle: String,
        tint: Color,
        artwork: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(spacing: 0) {
                ZStack {
                    LinearGradient(
                        colors: [tint.opacity(0.85), tint.opacity(0.55)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    if !artwork.isEmpty {
                        CoverArtworkView(urlString: artwork, size: 174, cornerRadius: 0)
                    } else {
                        Image(systemName: "sparkles")
                            .font(.largeTitle)
                            .foregroundStyle(.white.opacity(0.8))
                    }
                }
                .frame(width: 174, height: 130)
                .clipped()

                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(.subheadline.bold())
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Text(subtitle)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: "play.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 30)
                        .background(tint, in: Capsule())
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(tint.opacity(0.12))
            }
            .frame(width: 174)
            .background(Color(.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .shadow(color: Color.black.opacity(0.06), radius: 8, y: 4)
        }
        .buttonStyle(ClioPressScaleButtonStyle())
    }

    // MARK: - 顶部第一行：官方海报来回切换轮播栏（1:1 复原 APK CloudHomeBannerStack）
    @ViewBuilder
    private var bannerCarouselSection: some View {
        let banners = appState.homeBanners
        if !banners.isEmpty {
            HomeBannerCarouselView(banners: banners) { banner in
                if banner.targetType == 1000 && !banner.targetId.isEmpty {
                    selectedPlaylist = CloudPlaylist(
                        id: "netease:\(banner.targetId)",
                        title: banner.typeTitle.isEmpty ? "精选歌单" : banner.typeTitle,
                        subtitle: "网易云音乐推荐",
                        artworkURL: banner.imageURL,
                        provider: .netease,
                        trackCount: 0
                    )
                } else if !banner.urlString.isEmpty, let url = URL(string: banner.urlString) {
                    UIApplication.shared.open(url)
                } else if let firstPl = appState.recommendedPlaylists.first {
                    selectedPlaylist = firstPl
                }
            }
            .padding(.horizontal, 18)
        } else if appState.isLoadingHome {
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(Color.secondary.opacity(0.12))
                .frame(height: 148)
                .padding(.horizontal, 18)
        }
    }

    // MARK: - 推荐单曲 & 最近常听（带刷新按钮与听歌报告入口）
    private func recommendedSinglesSection(
        title: String,
        songs: [Song],
        refresh: (() -> Void)? = nil
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title)
                    .font(.title3.bold())
                Spacer()
                if let refresh {
                    sectionRefreshButton(action: refresh)
                }
            }
            .padding(.horizontal, 18)

            if songs.isEmpty && appState.isLoadingHome {
                VStack(spacing: 10) {
                    ForEach(0..<3, id: \.self) { _ in
                        RoundedRectangle(cornerRadius: 14)
                            .fill(Color.secondary.opacity(0.12))
                            .frame(height: 54)
                    }
                }
                .padding(.horizontal, 18)
            } else {
                threeRowSongStrip(songs: songs)
            }
        }
    }

    /// 通用「3 行歌曲条 + 刷新」板块，用于 QQ 新歌速递等。
    private func songStripSection(
        title: String,
        songs: [Song],
        refresh: (() -> Void)? = nil
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title)
                    .font(.title3.bold())
                Spacer()
                if let refresh {
                    sectionRefreshButton(action: refresh)
                }
            }
            .padding(.horizontal, 18)
            threeRowSongStrip(songs: songs)
        }
    }

    // MARK: - 新碟上架（QQ 新专辑）
    @ViewBuilder
    private func albumCardsSection(
        title: String,
        albums: [CloudAlbum],
        refresh: (() -> Void)? = nil
    ) -> some View {
        if !albums.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(title)
                        .font(.title3.bold())
                    Spacer()
                    if let refresh {
                        sectionRefreshButton(action: refresh)
                    }
                }
                .padding(.horizontal, 18)

                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(albums) { album in
                            Button {
                                selectedAlbum = album
                            } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    CoverArtworkView(urlString: album.artworkURL, size: 122, cornerRadius: 14)
                                    Text(album.title)
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    Text(album.artist.isEmpty ? " " : album.artist)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                .frame(width: 122, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(ClioPressScaleButtonStyle())
                        }
                    }
                    .padding(.horizontal, 18)
                }
            }
        }
    }

    private var recentSongsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("最近常听")
                    .font(.title3.bold())
                Spacer()
                Button {
                    showReport = true
                } label: {
                    Text("报告")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Color.accentColor.opacity(0.14), in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 18)
            threeRowSongStrip(songs: Array(appState.recentSongs.prefix(12)))
        }
    }

    /// 1:1 复原 APK PopularSongStrip：无外框清爽 3 行一列横向歌曲滑动条
    private func threeRowSongStrip(songs: [Song]) -> some View {
        let chunks = stride(from: 0, to: songs.count, by: 3).map { start in
            Array(songs[start..<min(start + 3, songs.count)])
        }
        return ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 20) {
                ForEach(Array(chunks.enumerated()), id: \.offset) { colIdx, column in
                    VStack(spacing: 0) {
                        ForEach(Array(column.enumerated()), id: \.element.id) { rowIdx, song in
                            let globalIdx = colIdx * 3 + rowIdx
                            HStack(spacing: 12) {
                                Button {
                                    appState.play(songs: songs, startIndex: globalIdx)
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: song.artworkURL, size: 52, cornerRadius: 12)
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(song.title)
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundStyle(.primary)
                                                .lineLimit(1)
                                            Text(song.artist)
                                                .font(.system(size: 12.5))
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                        Spacer(minLength: 4)
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Button {
                                    actionSong = song
                                } label: {
                                    Image(systemName: "ellipsis")
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(.secondary.opacity(0.85))
                                        .frame(width: 30, height: 30)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.vertical, 7)
                            .frame(width: 292)
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
        }
    }

    // MARK: - 推荐歌单
    private func recommendedPlaylistsSection(
        title: String = "推荐歌单",
        playlists: [CloudPlaylist],
        refresh: (() -> Void)? = nil
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title)
                    .font(.title3.bold())
                Spacer()
                if let refresh {
                    sectionRefreshButton(action: refresh)
                }
            }
            .padding(.horizontal, 18)

            if playlists.isEmpty && appState.isLoadingHome {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 14) {
                        ForEach(0..<4, id: \.self) { _ in
                            RoundedRectangle(cornerRadius: 14)
                                .fill(Color.secondary.opacity(0.12))
                                .frame(width: 124, height: 158)
                        }
                    }
                    .padding(.horizontal, 18)
                }
            } else {
                playlistCardsRow(playlists)
            }
        }
    }

    /// 横向歌单卡片行，供网易云推荐歌单 / QQ 推荐歌单 / QQ 热门歌单复用。
    private func playlistCardsRow(_ playlists: [CloudPlaylist]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 15) {
                ForEach(playlists) { playlist in
                    Button {
                        selectedPlaylist = playlist
                    } label: {
                        VStack(alignment: .leading, spacing: 8) {
                            CoverArtworkView(urlString: playlist.artworkURL, size: 124, cornerRadius: 14)
                            Text(playlist.title)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(2)
                                .frame(width: 124, alignment: .leading)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(ClioPressScaleButtonStyle())
                }
            }
            .padding(.horizontal, 18)
        }
    }

    /// 板块标题右侧的刷新按钮，仅用于支持真实刷新的板块。
    private func sectionRefreshButton(action: @escaping () -> Void) -> some View {
        Button {
            ClioHaptics.light()
            action()
        } label: {
            Label("刷新", systemImage: "arrow.clockwise")
                .font(.caption.weight(.medium))
                .foregroundStyle(Color.accentColor)
        }
        .buttonStyle(.plain)
    }

    // MARK: - 排行榜（1:1 还原 Android 3 轨预览卡 + 全部榜单入口）
    private var chartsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("排行榜")
                    .font(.title3.bold())
                Spacer()
                Button {
                    showAllCharts = true
                } label: {
                    HStack(spacing: 3) {
                        Text("全部榜单")
                        Image(systemName: "chevron.right")
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 18)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 14) {
                    ForEach(Array(appState.cloudCharts.enumerated()), id: \.element.id) { idx, chart in
                        chartThreeTrackCard(chart: chart, idx: idx)
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    private func chartThreeTrackCard(chart: CloudPlaylist, idx: Int) -> some View {
        let tint = chartAccent(idx)
        return VStack(alignment: .leading, spacing: 12) {
            // 卡片头部：榜单封面 + 榜名 + 更新频率 + 播放按钮
            HStack(spacing: 10) {
                CoverArtworkView(urlString: chart.artworkURL, size: 46, cornerRadius: 12)
                VStack(alignment: .leading, spacing: 2) {
                    Text(chart.title)
                        .font(.headline.bold())
                        .foregroundStyle(.primary)
                    Text(chart.subtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button {
                    if !chart.previewTracks.isEmpty {
                        appState.play(songs: chart.previewTracks, startIndex: 0)
                    } else {
                        selectedPlaylist = chart
                    }
                } label: {
                    Image(systemName: "play.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 30)
                        .background(tint, in: Capsule())
                        .contentShape(Capsule())
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))
            }
            .contentShape(Rectangle())
            .onTapGesture { selectedPlaylist = chart }

            Divider().opacity(0.4)

            // Top 3 预览歌曲列表
            if chart.previewTracks.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(1...3, id: \.self) { rank in
                        HStack(spacing: 8) {
                            Text("\(rank)")
                                .font(.caption.bold().monospacedDigit())
                                .foregroundStyle(tint)
                                .frame(width: 16)
                            RoundedRectangle(cornerRadius: 4)
                                .fill(Color.secondary.opacity(0.14))
                                .frame(height: 12)
                        }
                    }
                }
                .onTapGesture { selectedPlaylist = chart }
            } else {
                VStack(spacing: 8) {
                    ForEach(Array(chart.previewTracks.prefix(3).enumerated()), id: \.element.id) { rankIdx, song in
                        Button {
                            appState.play(songs: chart.previewTracks, startIndex: rankIdx)
                        } label: {
                            HStack(spacing: 8) {
                                Text("\(rankIdx + 1)")
                                    .font(.caption.bold().monospacedDigit())
                                    .foregroundStyle(rankIdx == 0 ? tint : .secondary)
                                    .frame(width: 16)
                                CoverArtworkView(urlString: song.artworkURL, size: 30, cornerRadius: 7)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(song.title)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    Text(song.artist)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(14)
        .frame(width: 286)
        .background(
            LinearGradient(
                colors: [tint.opacity(0.13), Color(.secondarySystemGroupedBackground)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            ),
            in: RoundedRectangle(cornerRadius: 18, style: .continuous)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(tint.opacity(0.18), lineWidth: 0.7)
        )
    }

    // MARK: - 发现专辑（真实网易云新碟 + 换一批）
    private var discoverAlbumsSection: some View {
        let albums = appState.discoverAlbums
        let pageSize = 8
        let rotated: [CloudAlbum] = {
            guard !albums.isEmpty else { return [] }
            let start = (albumPageOffset * pageSize) % albums.count
            return Array(albums[start...] + albums[..<start]).prefix(pageSize).map { $0 }
        }()

        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("发现专辑")
                    .font(.title3.bold())
                Spacer()
                Button {
                    ClioHaptics.light()
                    withAnimation(ClioSpring.snappy) {
                        albumPageOffset += 1
                    }
                    // 轮完当前批次后向服务端取下一批新碟，避免长期只在同一批里打转。
                    if !albums.isEmpty && albumPageOffset % max(1, (albums.count + pageSize - 1) / pageSize) == 0 {
                        Task { await appState.refreshDiscoverAlbums(offset: albumPageOffset * pageSize) }
                    }
                } label: {
                    Label("换一批", systemImage: "arrow.triangle.2.circlepath")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(Color.accentColor)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 18)

            if rotated.isEmpty {
                if appState.isLoadingHome {
                    HStack(spacing: 14) {
                        ForEach(0..<3, id: \.self) { _ in
                            RoundedRectangle(cornerRadius: 16)
                                .fill(Color.secondary.opacity(0.12))
                                .frame(width: 124, height: 158)
                        }
                    }
                    .padding(.horizontal, 18)
                } else {
                    Text("暂无新碟，下拉刷新试试")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 18)
                }
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 14) {
                        ForEach(rotated) { album in
                            Button {
                                selectedAlbum = album
                            } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    CoverArtworkView(urlString: album.artworkURL, size: 124, cornerRadius: 16)
                                    Text(album.title)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                        .frame(width: 124, alignment: .leading)
                                    Text(album.artist.isEmpty ? " " : album.artist)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                        .frame(width: 124, alignment: .leading)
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

    private func chartAccent(_ idx: Int) -> Color {
        let colors: [Color] = [
            Color(red: 0.90, green: 0.28, blue: 0.42),
            Color(red: 0.14, green: 0.65, blue: 0.62),
            Color(red: 0.28, green: 0.46, blue: 0.92),
            Color(red: 0.92, green: 0.54, blue: 0.20)
        ]
        return colors[idx % colors.count]
    }
}

// MARK: - 听歌报告弹窗
struct ListeningReportSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    private var topArtists: [(name: String, count: Int)] {
        var counts: [String: Int] = [:]
        for song in appState.recentSongs {
            let name = song.artist.isEmpty ? "未知艺人" : song.artist
            counts[name, default: 0] += 1
        }
        return counts.sorted { lhs, rhs in
            if lhs.value != rhs.value { return lhs.value > rhs.value }
            // 曲目数并列时按艺人名稳定排序，避免 SwiftUI 每次重绘随机跳序。
            return lhs.key.localizedStandardCompare(rhs.key) == .orderedAscending
        }.prefix(5).map { ($0.key, $0.value) }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    HStack(spacing: 12) {
                        statTile("最近播放", "\(appState.recentSongs.count)", "music.note")
                        statTile("我喜欢", "\(appState.totalFavoriteCount)", "heart.fill")
                        statTile("本地曲库", "\(appState.localSongs.count)", "folder.fill")
                    }

                    if !topArtists.isEmpty {
                        ClioSettingsGroup(title: "常听艺人排行") {
                            ForEach(Array(topArtists.enumerated()), id: \.offset) { idx, item in
                                HStack {
                                    Text("#\(idx + 1)")
                                        .font(.headline.monospacedDigit())
                                        .foregroundStyle(Color.accentColor)
                                        .frame(width: 30, alignment: .leading)
                                    Text(item.name)
                                        .font(.body)
                                    Spacer()
                                    Text("\(item.count) 首")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                                if idx < topArtists.count - 1 {
                                    Divider().padding(.leading, 16)
                                }
                            }
                        }
                    }
                }
                .padding(18)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("听歌报告")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .clioSheetPresentation(detents: [.large])
    }

    private func statTile(_ title: String, _ value: String, _ icon: String) -> some View {
        VStack(spacing: 6) {
            Image(systemName: icon)
                .font(.title3)
                .foregroundStyle(Color.accentColor)
            Text(value)
                .font(.title2.bold().monospacedDigit())
            Text(title)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 14)
        .frame(maxWidth: .infinity)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

// MARK: - 全部榜单页
struct AllChartsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let onSelect: (CloudPlaylist) -> Void

    /// 曲风 / 全球榜的固定榜单 ID（封面由官方 toplist 元数据补齐）。
    private let baseExtraCharts: [CloudPlaylist] = [
        CloudPlaylist(id: "netease:5453912201", title: "黑胶 VIP 爱听榜", subtitle: "每周更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:991319590", title: "云音乐说唱榜", subtitle: "每周五更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:71385702", title: "云音乐ACG榜", subtitle: "每周四更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:1978921795", title: "云音乐电音榜", subtitle: "每周五更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:60198", title: "美国 Billboard 榜", subtitle: "每周三更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:60131", title: "日本 Oricon 榜", subtitle: "每周三更新", artworkURL: "", provider: .netease, trackCount: 100)
    ]

    @State private var extraCharts: [CloudPlaylist] = []

    var body: some View {
        NavigationStack {
            List {
                Section("精选官方榜") {
                    ForEach(appState.cloudCharts) { chart in
                        chartRow(chart)
                    }
                }
                Section("曲风与全球榜") {
                    ForEach(extraCharts.isEmpty ? baseExtraCharts : extraCharts) { chart in
                        chartRow(chart)
                    }
                }
            }
            .task {
                extraCharts = await CloudMusicService.shared.enrichNeteaseChartCovers(
                    baseCharts: baseExtraCharts,
                    cookie: appState.neteaseCookie
                )
            }
            .navigationTitle("全部排行榜")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
        }
        .clioSheetPresentation(detents: [.large])
    }

    private func chartRow(_ chart: CloudPlaylist) -> some View {
        Button {
            onSelect(chart)
        } label: {
            HStack(spacing: 12) {
                CoverArtworkView(urlString: chart.artworkURL, size: 48, cornerRadius: 12)
                VStack(alignment: .leading, spacing: 2) {
                    Text(chart.title).font(.body.weight(.semibold))
                    Text(chart.subtitle).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
            }
        }
        .buttonStyle(.plain)
    }
}

struct PlaylistDetailSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    @Environment(\.colorScheme) private var colorScheme
    let playlist: CloudPlaylist
    @State private var tracks: [Song] = []
    @State private var loading = true
    @State private var filterText = ""
    @State private var actionSong: Song?

    private var displayTracks: [Song] {
        if appState.isNeteaseLikedPlaylist(playlist) {
            // 当前账号的「我喜欢的音乐」优先与实时红心列表保持同步。
            if !appState.neteaseLikedSongs.isEmpty || !loading {
                return appState.neteaseLikedSongs
            }
        }
        return tracks
    }

    private var filteredTracks: [Song] {
        let q = filterText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let base = displayTracks
        guard !q.isEmpty else { return base }
        return base.filter {
            $0.title.lowercased().contains(q) || $0.artist.lowercased().contains(q)
        }
    }

    var body: some View {
        let fillColor = appState.effectiveAccentColor
        let onFill = fillColor.clioOnFilledColor(in: colorScheme)
        let fillBorder = fillColor.clioFilledBorderColor(in: colorScheme)
        return NavigationStack {
            List {
                if !displayTracks.isEmpty {
                    if isLandscapeWide {
                        // 横屏：压缩封面头图，操作按钮并入同一行。
                        Section {
                            HStack(spacing: 14) {
                                CoverArtworkView(urlString: playlist.artworkURL, size: 72, cornerRadius: 14)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(playlist.title)
                                        .font(.title3.bold())
                                        .lineLimit(1)
                                    Text(playlist.subtitle)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 8)

                                Button {
                                    appState.play(songs: filteredTracks, startIndex: 0)
                                    dismiss()
                                } label: {
                                    Image(systemName: "play.fill")
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(onFill)
                                        .frame(width: 42, height: 42)
                                        .background(Circle().fill(fillColor))
                                        .overlay(Circle().strokeBorder(fillBorder, lineWidth: 0.8))
                                }
                                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                                .accessibilityLabel("播放全部")

                                Button {
                                    appState.play(songs: filteredTracks.shuffled(), startIndex: 0)
                                    dismiss()
                                } label: {
                                    Image(systemName: "shuffle")
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(.primary)
                                        .frame(width: 42, height: 42)
                                        .background(Circle().fill(Color.primary.opacity(0.08)))
                                }
                                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                                .accessibilityLabel("随机播放")
                            }
                            .listRowBackground(Color.clear)
                            .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 6, trailing: 0))
                        }
                    } else {
                        Section {
                            ClioCollectionActionBar(
                                playTitle: "播放全部",
                                count: filteredTracks.count,
                                onPlayAll: {
                                    appState.play(songs: filteredTracks, startIndex: 0)
                                    dismiss()
                                },
                                onShuffle: {
                                    appState.play(songs: filteredTracks.shuffled(), startIndex: 0)
                                    dismiss()
                                }
                            )
                            .listRowBackground(Color.clear)
                            .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
                        }
                    }
                }

                if loading {
                    ProgressView("加载歌单曲目…")
                } else {
                    ForEach(Array(filteredTracks.enumerated()), id: \.element.id) { idx, song in
                        HStack(spacing: 12) {
                            Button {
                                appState.play(songs: filteredTracks, startIndex: idx)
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
                                    .frame(width: 28, height: 28)
                            }
                            .buttonStyle(.plain)
                        }
                        .listRowSeparator(.hidden)
                    }
                }
            }
            .modifier(ClioWideCollectionBackground(artworkURL: playlist.artworkURL))
            .searchable(text: $filterText, prompt: "在歌单内搜索")
            .navigationTitle(isLandscapeWide && !displayTracks.isEmpty ? "" : playlist.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
            .sheet(item: $actionSong) { song in
                SongActionsSheet(song: song)
                    .environmentObject(appState)
            }
            .task {
                if appState.isNeteaseLikedPlaylist(playlist) {
                    if !appState.neteaseLikedSongs.isEmpty {
                        tracks = appState.neteaseLikedSongs
                        loading = false
                    }
                    await appState.refreshCloudLibrary()
                    tracks = appState.neteaseLikedSongs
                    loading = false
                    return
                }
                tracks = await CloudMusicService.shared.fetchPlaylistSongs(
                    playlist: playlist,
                    cookie: appState.neteaseCookie,
                    qqCookie: appState.qqCookie
                )
                loading = false
            }
        }
        .clioSheetPresentation(detents: [.large])
    }
}

/// 1:1 复原 Android APK CloudHomeBannerStack：
/// 严格 2.7:1 比例自适应 + 4 层景深扇形堆叠 + 渐进高斯模糊 + 拖飞晋升动画 + 5 秒自动收起指示器
private struct HomeBannerCarouselView: View {
    let banners: [CloudBanner]
    /// 海报宽高比：网易云官方海报 2.7:1，QQ 音乐官方焦点图 2.5:1（对齐 Android CloudHomePage）。
    var aspectRatio: CGFloat = 2.7
    let onTap: (CloudBanner) -> Void

    @State private var index: Int = 0
    @State private var dragX: CGFloat = 0
    @State private var promote: CGFloat = 0
    @State private var isDragging: Bool = false
    @State private var isTransitioning: Bool = false
    @State private var recentlySwitched: Bool = true
    @State private var hidePeekTask: Task<Void, Never>?
    @State private var autoSwitchTask: Task<Void, Never>?

    private let swipeThreshold: CGFloat = 56

    private func lerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat {
        a + (b - a) * t
    }

    private func resolvedCardSize(availableWidth: CGFloat) -> CGSize {
        let safeW = max(240, availableWidth)
        let screen = UIScreen.main.bounds
        let isLandscape = screen.width > screen.height
        // 横屏/iPad 宽屏按屏幕高度合理收敛，同时严格锁定 2.7:1 原生海报比例不裁切变形
        let maxAllowedH: CGFloat = isLandscape
            ? min(230, screen.height * 0.29)
            : min(260, screen.height * 0.25)
        let cardW = min(safeW, maxAllowedH * aspectRatio)
        let cardH = cardW / aspectRatio
        return CGSize(width: cardW, height: cardH)
    }

    var body: some View {
        let count = banners.count
        let safeIndex = count > 0 ? (index % count + count) % count : 0
        let peek: CGFloat = (count > 1 && (recentlySwitched || isDragging)) ? 1.0 : 0.0
        let dragFan: CGFloat = (count > 1 && isDragging) ? 1.0 : 0.0

        // 1:1 对齐 CloudHomePage.kt 第 1215-1228 行的扇形堆叠基准参数
        let rot1Base = lerp(2.6, 4.5, dragFan) * peek
        let tx1Base = lerp(5, 10, dragFan) * peek
        let ty1Base = lerp(-2, 13, dragFan) * peek
        let scale1Base = lerp(0.97, 0.965, dragFan)
        let alpha1Base = lerp(0.90, 0.94, dragFan) * peek
        let blur1Base = lerp(2.5, 2.2, dragFan)

        let rot2Base = lerp(-3.2, -5.5, dragFan) * peek
        let tx2Base = lerp(-6, -10, dragFan) * peek
        let ty2Base = lerp(-3, 17, dragFan) * peek
        let scale2Base = lerp(0.94, 0.935, dragFan)
        let alpha2Base = lerp(0.76, 0.84, dragFan) * peek
        let blur2Base = lerp(7.5, 6.8, dragFan)

        // 圆点指示器只在切换后短暂出现；容器高度必须恒定保留这块空间，
        // 否则 peek 归零时高度收缩 30pt，会让整个首页内容周期性上下跳动并导致误触。
        let reservedTop: CGFloat = count > 1 ? 4 : 0
        let reservedBottom: CGFloat = count > 1 ? 6 : 0
        let topBuffer = reservedTop + 8 * dragFan
        let bottomBuffer = reservedBottom + 18 * dragFan

        GeometryReader { geo in
            let cardSize = resolvedCardSize(availableWidth: geo.size.width)
            let cardW = cardSize.width
            let cardH = cardSize.height
            let dragPromote: CGFloat = (count > 1 && isDragging) ? min(0.85, abs(dragX) / max(1, cardW * 0.85)) : 0
            let effectivePromote = max(0, min(1, max(promote, dragPromote)))
            let dragRatio = max(-1, min(1, dragX / max(1, cardW)))

            VStack(spacing: 0) {
                let visibleSlots: [(slot: Int, banner: CloudBanner)] = {
                    guard count > 0 else { return [] }
                    var list: [(Int, CloudBanner)] = []
                    if count >= 4 && effectivePromote > 0.01 && peek > 0.01 {
                        list.append((3, banners[(safeIndex + 3) % count]))
                    }
                    if count >= 3 && peek > 0.01 {
                        list.append((2, banners[(safeIndex + 2) % count]))
                    }
                    if count >= 2 && (peek > 0.01 || effectivePromote > 0.01) {
                        list.append((1, banners[(safeIndex + 1) % count]))
                    }
                    list.append((0, banners[safeIndex]))
                    return list
                }()

                ZStack {
                    ForEach(visibleSlots, id: \.banner.id) { entry in
                        let slot = entry.slot
                        let banner = entry.banner
                        switch slot {
                        case 3:
                            // 去除后景堆叠卡片的实时 .blur() 与多层阴影，改用轻度暗化与缩放景深，消除首页滚动掉帧。
                            bannerCardView(banner, width: cardW, height: cardH)
                                .overlay(Color.black.opacity(0.18).clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous)))
                                .scaleEffect(scale2Base)
                                .rotationEffect(.degrees(Double(rot2Base)))
                                .offset(x: tx2Base, y: ty2Base)
                                .opacity(alpha2Base * effectivePromote)
                                .zIndex(0)
                        case 2:
                            let rot2 = lerp(rot2Base, rot1Base, effectivePromote)
                            let tx2 = lerp(tx2Base, tx1Base, effectivePromote)
                            let ty2 = lerp(ty2Base, ty1Base, effectivePromote)
                            let sc2 = lerp(scale2Base, scale1Base, effectivePromote)
                            let al2 = lerp(alpha2Base, alpha1Base, effectivePromote)
                            let dim2 = lerp(0.16, 0.08, effectivePromote)
                            bannerCardView(banner, width: cardW, height: cardH)
                                .overlay(Color.black.opacity(dim2).clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous)))
                                .scaleEffect(sc2)
                                .rotationEffect(.degrees(Double(rot2)))
                                .offset(x: tx2, y: ty2)
                                .opacity(al2)
                                .zIndex(1)
                        case 1:
                            let rot1 = lerp(rot1Base, 0, effectivePromote)
                            let tx1 = lerp(tx1Base, 0, effectivePromote)
                            let ty1 = lerp(ty1Base, 0, effectivePromote)
                            let sc1 = lerp(scale1Base, 1.0, effectivePromote)
                            let al1 = lerp(alpha1Base, 1.0, effectivePromote)
                            let dim1 = lerp(0.08, 0.0, effectivePromote)
                            bannerCardView(banner, width: cardW, height: cardH)
                                .overlay(Color.black.opacity(dim1).clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous)))
                                .scaleEffect(sc1)
                                .rotationEffect(.degrees(Double(rot1)))
                                .offset(x: tx1, y: ty1)
                                .opacity(al1)
                                .zIndex(2)
                        default:
                            let activeScale = 1.0 + 0.012 * dragFan
                            bannerCardView(banner, width: cardW, height: cardH)
                                .scaleEffect(activeScale)
                                .rotationEffect(.degrees(Double(dragRatio * 5.5)))
                                .offset(x: dragX, y: -7 * dragFan)
                                .opacity(1.0 - abs(dragRatio) * 0.14)
                                .shadow(color: .black.opacity(0.14), radius: 8, y: 4)
                                .zIndex(3)
                                .onTapGesture {
                                    if !isDragging && !isTransitioning && abs(dragX) < 6 {
                                        onTap(banner)
                                    }
                                }
                        }
                    }
                }
                .frame(maxWidth: .infinity)
                .frame(height: cardH)
                .padding(.top, topBuffer)
                .padding(.bottom, bottomBuffer)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 10)
                        .onChanged { value in
                            guard count > 1, !isTransitioning else { return }
                            if abs(value.translation.width) > abs(value.translation.height) * 0.7 {
                                if !isDragging {
                                    withAnimation(.easeOut(duration: 0.16)) {
                                        isDragging = true
                                        recentlySwitched = true
                                    }
                                    hidePeekTask?.cancel()
                                }
                                let maxExit = cardW * 1.15
                                dragX = max(-maxExit, min(maxExit, value.translation.width))
                            }
                        }
                        .onEnded { _ in
                            guard count > 1, !isTransitioning else { return }
                            let dx = dragX
                            withAnimation(.easeOut(duration: 0.24)) {
                                isDragging = false
                            }
                            scheduleHidePeek()
                            if abs(dx) > swipeThreshold {
                                let exitSign: CGFloat = dx < 0 ? -1 : 1
                                flyOutAndPromote(exitSign: exitSign, exitDistance: cardW * 1.15)
                            } else {
                                withAnimation(.spring(response: 0.30, dampingFraction: 0.84)) {
                                    dragX = 0
                                    promote = 0
                                }
                            }
                        }
                )

                // 底部圆点指示器：拖动或切换后显示 5 秒，静默时平滑收起
                if count > 1 && peek > 0.01 {
                    let compact = count > 8
                    HStack(spacing: compact ? 5 : 6) {
                        ForEach(0..<count, id: \.self) { dotIdx in
                            let active = dotIdx == safeIndex
                            let dotSize: CGFloat = active ? (compact ? 6 : 7) : (compact ? 4.5 : 5)
                            Circle()
                                .fill(active ? Color.primary.opacity(0.85) : Color.primary.opacity(0.22))
                                .frame(width: dotSize, height: dotSize)
                                .animation(.easeInOut(duration: 0.18), value: safeIndex)
                                .onTapGesture {
                                    if dotIdx != safeIndex {
                                        ClioHaptics.light()
                                        withAnimation(.easeInOut(duration: 0.22)) {
                                            index = dotIdx
                                        }
                                    }
                                    recentlySwitched = true
                                    scheduleHidePeek()
                                }
                        }
                    }
                    .frame(height: 20)
                    .opacity(peek)
                    .allowsHitTesting(peek > 0.01)
                }
            }
            .frame(maxWidth: .infinity)
            .onChange(of: geo.size.width) { _ in
                // 横竖屏旋转或分屏缩放时立刻归位，防止残留拖动偏移
                dragX = 0
                promote = 0
                isDragging = false
            }
        }
        .frame(height: {
            let screen = UIScreen.main.bounds
            let estimatedW = max(240, screen.width - 36)
            let cardH = resolvedCardSize(availableWidth: estimatedW).height
            return cardH + topBuffer + bottomBuffer + (count > 1 ? 20 : 0)
        }())
        .animation(.easeInOut(duration: 0.28), value: recentlySwitched)
        .animation(.easeInOut(duration: 0.18), value: isDragging)
        .onAppear {
            ClioImageCache.shared.prefetch(banners.map(\.imageURL))
            scheduleHidePeek()
            startAutoSwitch()
        }
        .onChange(of: banners.count) { _ in
            ClioImageCache.shared.prefetch(banners.map(\.imageURL))
        }
        .onDisappear {
            hidePeekTask?.cancel()
            autoSwitchTask?.cancel()
        }
    }

    private func bannerCardView(_ banner: CloudBanner, width: CGFloat, height: CGFloat) -> some View {
        ZStack(alignment: .bottomTrailing) {
            ClioRemoteImage(urlString: banner.imageURL, contentMode: .fill, tier: .card) {
                Color.secondary.opacity(0.14)
            }
            .frame(width: width, height: height)
            .clipped()

            if !banner.typeTitle.isEmpty {
                Text(banner.typeTitle)
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3.5)
                    .background(Color.black.opacity(0.52), in: Capsule())
                    .padding(10)
            }
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func flyOutAndPromote(exitSign: CGFloat, exitDistance: CGFloat) {
        guard !isTransitioning, banners.count > 1 else { return }
        isTransitioning = true
        ClioHaptics.light()
        withAnimation(.easeInOut(duration: 0.22)) {
            dragX = exitSign * exitDistance
            promote = 1.0
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.23) {
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                index = (index + 1) % max(1, banners.count)
                dragX = 0
                promote = 0
                isTransitioning = false
            }
        }
    }

    private func scheduleHidePeek() {
        hidePeekTask?.cancel()
        hidePeekTask = Task {
            try? await Task.sleep(nanoseconds: 5_000_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                if !isDragging {
                    withAnimation(.easeInOut(duration: 0.42)) {
                        recentlySwitched = false
                    }
                }
            }
        }
    }

    private func startAutoSwitch() {
        autoSwitchTask?.cancel()
        guard banners.count > 1 else { return }
        autoSwitchTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 6_000_000_000)
                guard !Task.isCancelled else { break }
                await MainActor.run {
                    if !isDragging && abs(dragX) < 1 {
                        recentlySwitched = true
                        scheduleHidePeek()
                        let exitW = resolvedCardSize(availableWidth: UIScreen.main.bounds.width - 36).width * 1.15
                        flyOutAndPromote(exitSign: -1, exitDistance: exitW)
                    }
                }
            }
        }
    }
}
