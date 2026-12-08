import SwiftUI

struct HomeView: View {
    @EnvironmentObject var appState: AppState
    let onOpenSettings: () -> Void
    @State private var selectedPlaylist: CloudPlaylist?
    @State private var actionSong: Song?
    @State private var showReport = false
    @State private var showAllCharts = false
    @State private var splitPlatform = 0
    @State private var albumPageOffset = 0
    @State private var singlesOffset = 0
    @Namespace private var splitNamespace

    var body: some View {
        let mode: HomeContentMode = appState.settings.cloudDisabled ? .local : appState.settings.homeContent

        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 22) {
                    // 顶部个性化横幅头图 + 右上角液态玻璃设置按钮
                    if appState.settings.homeBannerStyle != .hidden {
                        homeProfileHeader
                    } else {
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
        }
    }

    // MARK: - 顶部精简标题栏（当横幅设置为「不显示」时）
    private var compactTopBar: some View {
        HStack {
            Text("首页")
                .font(.largeTitle.bold())
            Spacer()
            Button(action: onOpenSettings) {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(.primary)
                    .frame(width: 40, height: 40)
                    .clioGlass(Circle(), shadowRadius: 8, tintOpacity: 0.16)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
        }
        .padding(.horizontal, 18)
        .padding(.top, 4)
    }

    // MARK: - 顶部个性化头图（支持 6 种横幅样式 & 真实账号资料）
    private var homeProfileHeader: some View {
        let bannerStyle = appState.settings.homeBannerStyle
        let accent = appState.effectiveAccentColor
        let metrics = ClioStyleMetrics.forStyle(appState.settings.interfaceStyle)
        let isLocal = appState.settings.cloudDisabled || appState.settings.homeContent == .local
        let displayName = isLocal
            ? appState.settings.localNickname
            : (appState.neteaseProfile?.nickname ?? "Clio Player")
        let avatarURL = isLocal ? "" : (appState.neteaseProfile?.avatarURL ?? "")
        let subtitle: String = {
            if isLocal { return appState.settings.localSignature }
            if let sig = appState.neteaseProfile?.signature, !sig.isEmpty { return sig }
            var parts: [String] = []
            if !appState.neteaseCookie.isEmpty { parts.append("网易云已登录") }
            if !appState.qqCookie.isEmpty { parts.append("QQ音乐已登录") }
            if !appState.lxScriptName.isEmpty { parts.append("音源：\(appState.lxScriptName)") }
            return parts.isEmpty ? "欢迎回来 · 点击右上角管理账号与音源" : parts.joined(separator: " · ")
        }()

        return ZStack(alignment: .topTrailing) {
            HStack(spacing: 14) {
                if !avatarURL.isEmpty {
                    CoverArtworkView(urlString: avatarURL, size: 54, cornerRadius: 27)
                        .overlay(Circle().strokeBorder(Color.white.opacity(0.45), lineWidth: 1.5))
                        .shadow(color: .black.opacity(0.16), radius: 8, y: 4)
                } else {
                    Image("clio_logo")
                        .resizable()
                        .scaledToFill()
                        .frame(width: 54, height: 54)
                        .clipShape(Circle())
                        .overlay(Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 1))
                        .shadow(color: Color.black.opacity(0.12), radius: 8, y: 4)
                }

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(displayName)
                            .font(.title2.bold())
                            .lineLimit(1)
                        if !appState.settings.cloudDisabled {
                            Text(appState.settings.homeContent.title)
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(accent)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 2)
                                .background(accent.opacity(0.14), in: Capsule())
                        }
                    }
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 48)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                bannerBackground(style: bannerStyle, accent: accent, corner: metrics.cardCorner)
            }
            .padding(.horizontal, (bannerStyle == .immersive || bannerStyle == .immersiveGlass) ? 0 : 18)
            .contentShape(Rectangle())
            .onTapGesture(perform: onOpenSettings)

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
            .padding(.trailing, (bannerStyle == .immersive || bannerStyle == .immersiveGlass) ? 18 : 30)
        }
    }

    @ViewBuilder
    private func bannerBackground(style: HomeBannerStyle, accent: Color, corner: CGFloat) -> some View {
        switch style {
        case .hidden:
            Color.clear
        case .roundedCard:
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Color(.secondarySystemGroupedBackground))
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

    // MARK: - 分栏模式顶部切换器
    private var splitSwitcher: some View {
        HStack(spacing: 4) {
            ForEach([(0, "网易云音乐"), (1, "QQ音乐")], id: \.0) { idx, title in
                let selected = splitPlatform == idx
                Button {
                    ClioHaptics.selection()
                    withAnimation(ClioSpring.liquid) { splitPlatform = idx }
                } label: {
                    Text(title)
                        .font(.subheadline.weight(selected ? .semibold : .medium))
                        .foregroundStyle(selected ? .primary : .secondary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 34)
                        .background {
                            if selected {
                                Capsule()
                                    .fill(Color.primary.opacity(0.11))
                                    .matchedGeometryEffect(id: "home-split-tab", in: splitNamespace)
                            }
                        }
                }
                .buttonStyle(.plain)
            }
        }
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
                recommendedSinglesSection(title: "为你推荐的单曲", songs: rotatedSingles(appState.recommendedSongs))
            case "recent":
                if !appState.recentSongs.isEmpty {
                    recentSongsSection
                }
            case "recommend":
                recommendedPlaylistsSection
            case "charts":
                chartsSection
            case "discover_albums":
                discoverAlbumsSection
            default:
                EmptyView()
            }
        }
    }

    // MARK: - QQ 音乐真实首页板块
    @ViewBuilder
    private var qqHomeSections: some View {
        let hidden = Set(appState.settings.qqHomeHidden)
        let visibleIds = appState.settings.qqHomeOrder.filter { !hidden.contains($0) }

        if appState.qqCookie.isEmpty {
            HStack(spacing: 12) {
                Image(systemName: "person.crop.circle.badge.checkmark")
                    .font(.title2)
                    .foregroundStyle(Color.accentColor)
                VStack(alignment: .leading, spacing: 2) {
                    Text("QQ 音乐云端已就绪")
                        .font(.subheadline.weight(.semibold))
                    Text("可在「设置 → 云端 → QQ音乐」登录账号同步个人歌单")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
            }
            .padding(14)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .padding(.horizontal, 18)
        }

        ForEach(visibleIds, id: \.self) { sectionId in
            switch sectionId {
            case "singles":
                recommendedSinglesSection(
                    title: "QQ 音乐为你推荐",
                    songs: appState.qqRecommendedSongs.isEmpty ? appState.recommendedSongs : appState.qqRecommendedSongs
                )
            case "new_songs":
                if !appState.qqNewSongs.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("新歌首发")
                            .font(.title3.bold())
                            .padding(.horizontal, 18)
                        threeRowSongStrip(songs: appState.qqNewSongs)
                    }
                }
            case "hot_playlists":
                recommendedPlaylistsSection
            case "charts":
                chartsSection
            default:
                EmptyView()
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
                localStatCard(title: "我的收藏", value: "\(appState.favoriteSongs.count)", icon: "heart.fill")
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
    private func rotatedSingles(_ source: [Song]) -> [Song] {
        guard !source.isEmpty else { return [] }
        let shift = (singlesOffset * 3) % source.count
        return Array(source[shift...] + source[..<shift])
    }

    private func recommendedSinglesSection(title: String, songs: [Song]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title)
                    .font(.title3.bold())
                Spacer()
                Button {
                    ClioHaptics.light()
                    withAnimation(ClioSpring.snappy) { singlesOffset += 1 }
                } label: {
                    Label("换一批", systemImage: "arrow.clockwise")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(Color.accentColor)
                }
                .buttonStyle(.plain)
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
            HStack(alignment: .top, spacing: 20) {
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

                            if rowIdx < column.count - 1 {
                                Divider()
                                    .opacity(0.45)
                                    .padding(.leading, 64)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
        }
    }

    // MARK: - 推荐歌单
    private var recommendedPlaylistsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("推荐歌单")
                .font(.title3.bold())
                .padding(.horizontal, 18)

            if appState.recommendedPlaylists.isEmpty && appState.isLoadingHome {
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
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 15) {
                        ForEach(appState.recommendedPlaylists) { playlist in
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
        }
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
                HStack(spacing: 14) {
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

    // MARK: - 发现专辑（含换一批按钮）
    private var discoverAlbumsSection: some View {
        let source = appState.recommendedSongs
        let rotated: [Song] = {
            guard !source.isEmpty else { return [] }
            let start = (albumPageOffset * 6) % source.count
            return Array(source[start...] + source[..<start]).prefix(8).map { $0 }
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
                } label: {
                    Label("换一批", systemImage: "arrow.triangle.2.circlepath")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(Color.accentColor)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 18)

            if !rotated.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 14) {
                        ForEach(Array(rotated.enumerated()), id: \.element.id) { idx, song in
                            Button {
                                appState.play(songs: rotated, startIndex: idx)
                            } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    CoverArtworkView(urlString: song.artworkURL, size: 124, cornerRadius: 16)
                                    Text(song.album.isEmpty ? song.title : song.album)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                        .frame(width: 124, alignment: .leading)
                                    Text(song.artist)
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
        return counts.sorted { $0.value > $1.value }.prefix(5).map { ($0.key, $0.value) }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    HStack(spacing: 12) {
                        statTile("最近播放", "\(appState.recentSongs.count)", "music.note")
                        statTile("我喜欢", "\(appState.favoriteSongs.count)", "heart.fill")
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

    private let extraCharts: [CloudPlaylist] = [
        CloudPlaylist(id: "netease:5453912201", title: "黑胶 VIP 爱听榜", subtitle: "每周更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:991319590", title: "云音乐说唱榜", subtitle: "每周五更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:71385702", title: "云音乐ACG榜", subtitle: "每周四更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:1978921795", title: "云音乐电音榜", subtitle: "每周五更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:60198", title: "美国 Billboard 榜", subtitle: "每周三更新", artworkURL: "", provider: .netease, trackCount: 100),
        CloudPlaylist(id: "netease:60131", title: "日本 Oricon 榜", subtitle: "每周三更新", artworkURL: "", provider: .netease, trackCount: 100)
    ]

    var body: some View {
        NavigationStack {
            List {
                Section("精选官方榜") {
                    ForEach(appState.cloudCharts) { chart in
                        chartRow(chart)
                    }
                }
                Section("曲风与全球榜") {
                    ForEach(extraCharts) { chart in
                        chartRow(chart)
                    }
                }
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
    let playlist: CloudPlaylist
    @State private var tracks: [Song] = []
    @State private var loading = true
    @State private var filterText = ""
    @State private var actionSong: Song?

    private var filteredTracks: [Song] {
        let q = filterText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return tracks }
        return tracks.filter {
            $0.title.lowercased().contains(q) || $0.artist.lowercased().contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if !tracks.isEmpty {
                    Section {
                        HStack(spacing: 12) {
                            Button {
                                appState.play(songs: filteredTracks, startIndex: 0)
                                dismiss()
                            } label: {
                                Label("播放全部 (\(filteredTracks.count))", systemImage: "play.fill")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.borderedProminent)

                            Button {
                                appState.play(songs: filteredTracks.shuffled(), startIndex: 0)
                                dismiss()
                            } label: {
                                Label("随机播放", systemImage: "shuffle")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)
                        }
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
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
                    }
                }
            }
            .searchable(text: $filterText, prompt: "在歌单内搜索")
            .navigationTitle(playlist.title)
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
                tracks = await CloudMusicService.shared.fetchPlaylistSongs(
                    playlist: playlist,
                    cookie: appState.neteaseCookie
                )
                loading = false
            }
        }
        .clioSheetPresentation(detents: [.large])
    }
}

/// 1:1 复原 APK 顶部官方海报轮播栏（支持手势左右来回切换 + 5 秒自动轮播 + 底部圆点指示器）
private struct HomeBannerCarouselView: View {
    let banners: [CloudBanner]
    let onTap: (CloudBanner) -> Void

    @State private var currentIndex: Int = 0
    @State private var autoTimer: Task<Void, Never>?

    var body: some View {
        let safeCount = banners.count
        VStack(spacing: 8) {
            TabView(selection: $currentIndex) {
                ForEach(Array(banners.enumerated()), id: \.element.id) { idx, banner in
                    Button {
                        onTap(banner)
                    } label: {
                        ZStack(alignment: .bottomTrailing) {
                            AsyncImage(url: URL(string: banner.imageURL), transaction: Transaction(animation: .easeInOut(duration: 0.25))) { phase in
                                switch phase {
                                case .success(let img):
                                    img.resizable().scaledToFill()
                                default:
                                    Color.secondary.opacity(0.14)
                                }
                            }
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .clipped()

                            if !banner.typeTitle.isEmpty {
                                Text(banner.typeTitle)
                                    .font(.system(size: 11, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 4)
                                    .background(Color.black.opacity(0.48), in: Capsule())
                                    .padding(10)
                            }
                        }
                        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .strokeBorder(Color.primary.opacity(0.06), lineWidth: 0.5)
                        )
                    }
                    .buttonStyle(.plain)
                    .tag(idx)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .frame(height: 156)
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))

            if safeCount > 1 {
                HStack(spacing: 5) {
                    ForEach(0..<safeCount, id: \.self) { idx in
                        Capsule()
                            .fill(idx == currentIndex ? Color.accentColor : Color.secondary.opacity(0.28))
                            .frame(width: idx == currentIndex ? 16 : 6, height: 5)
                            .animation(ClioSpring.snappy, value: currentIndex)
                    }
                }
            }
        }
        .onAppear { startAutoPlay() }
        .onDisappear { autoTimer?.cancel() }
        .onChange(of: banners.count) { _ in
            if currentIndex >= banners.count { currentIndex = 0 }
            startAutoPlay()
        }
    }

    private func startAutoPlay() {
        autoTimer?.cancel()
        guard banners.count > 1 else { return }
        autoTimer = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard !Task.isCancelled else { break }
                await MainActor.run {
                    withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) {
                        currentIndex = (currentIndex + 1) % max(1, banners.count)
                    }
                }
            }
        }
    }
}
