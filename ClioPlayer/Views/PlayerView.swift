import SwiftUI

struct PlayerView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        if let song = appState.currentSong {
            PlayerContentStage(song: song, audio: appState.audio, dismissAction: { dismiss() })
                .environmentObject(appState)
        }
    }
}

/// 直接观察 AudioPlayerManager，确保 50ms 逐字进度与 isPlaying 状态 100% 实时响应
private struct PlayerContentStage: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    @ObservedObject var audio: AudioPlayerManager
    let dismissAction: () -> Void

    @State private var showLyrics = false
    @State private var showQueue = false
    @State private var showActions = false
    @State private var isScrubbing = false
    @State private var scrubTimeMs: Double = 0
    @State private var dismissDragY: CGFloat = 0
    @State private var coverDragX: CGFloat = 0
    @State private var copiedLyricTip: String?

    var body: some View {
        let settings = appState.settings

        GeometryReader { geo in
            let isWide = geo.size.width > 680

            ZStack {
                playerBackgroundView(
                    song: song,
                    style: settings.playerBackground,
                    lyricTheme: settings.lyricTheme,
                    showLyrics: showLyrics || isWide,
                    blurAmount: settings.playerBlurAmount
                )

                if settings.playerEffect != .none {
                    WeatherParticleOverlay(effect: settings.playerEffect)
                        .allowsHitTesting(false)
                }

                VStack(spacing: 12) {
                    topBar(song: song, settings: settings, isWide: isWide)

                    if isWide {
                        // Mac / iPad 宽屏自适应双栏：左封面控制区 + 右全高逐字歌词
                        HStack(spacing: 32) {
                            VStack(spacing: 16) {
                                Spacer(minLength: 4)
                                coverSwipeStage(song: song, settings: settings, size: min(320, geo.size.height * 0.44), isWide: true)
                                titleRow(song: song)
                                progressSection(song: song, settings: settings)
                                transportControls(settings: settings)
                                if settings.showVolumeControl {
                                    volumeBar
                                }
                                bottomToolbar(isWide: true)
                            }
                            .frame(maxWidth: 440)

                            lyricsStage(settings: settings)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                        .padding(.horizontal, 28)
                        .padding(.bottom, 12)
                    } else {
                        // iPhone 竖屏单栏：封面 ↔ 逐字歌词切换
                        ZStack(alignment: .bottomLeading) {
                            if showLyrics {
                                lyricsStage(settings: settings)
                                    .transition(.opacity.combined(with: .scale(scale: 0.96)))
                            } else {
                                coverSwipeStage(
                                    song: song,
                                    settings: settings,
                                    size: min(300, geo.size.width - 64),
                                    isWide: false
                                )
                                .transition(.opacity.combined(with: .scale(scale: 0.94)))
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)

                        titleRow(song: song)
                        progressSection(song: song, settings: settings)
                        transportControls(settings: settings)
                        if settings.showVolumeControl {
                            volumeBar
                        }
                        bottomToolbar(isWide: false)
                    }
                }
                .offset(y: max(0, dismissDragY))
            }
        }
        .gesture(
            DragGesture(minimumDistance: 24)
                .onChanged { value in
                    if value.translation.height > abs(value.translation.width) && !showLyrics {
                        dismissDragY = value.translation.height
                    }
                }
                .onEnded { value in
                    if value.translation.height > 120 && !showLyrics {
                        dismissAction()
                    } else {
                        withAnimation(ClioSpring.snappy) { dismissDragY = 0 }
                    }
                }
        )
        .onChange(of: showLyrics) { open in
            if appState.settings.keepScreenOnLyrics {
                UIApplication.shared.isIdleTimerDisabled = open
            }
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
        }
        .sheet(isPresented: $showQueue) {
            queueSheet
        }
        .sheet(isPresented: $showActions) {
            PlayerActionsSheet(song: song)
                .environmentObject(appState)
        }
        .alert("已复制歌词", isPresented: Binding(
            get: { copiedLyricTip != nil },
            set: { if !$0 { copiedLyricTip = nil } }
        )) {
            Button("确定", role: .cancel) { copiedLyricTip = nil }
        } message: {
            Text(copiedLyricTip ?? "")
        }
    }

    // MARK: - 顶部栏
    private func topBar(song: Song, settings: AuraSettings, isWide: Bool) -> some View {
        VStack(spacing: 8) {
            if !isWide {
                Capsule()
                    .fill(Color.white.opacity(0.38))
                    .frame(width: 40, height: 5)
                    .padding(.top, 10)
            } else {
                Spacer().frame(height: 8)
            }

            HStack {
                Button {
                    dismissAction()
                } label: {
                    Image(systemName: "chevron.down")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.90))
                        .frame(width: 38, height: 38)
                        .background(Color.white.opacity(0.12), in: Circle())
                }
                .buttonStyle(ClioPressScaleButtonStyle())

                Spacer()

                HStack(spacing: 6) {
                    Text(song.provider.displayName)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.86))
                    if abs(settings.playbackSpeed - 1.0) > 0.01 {
                        Text(String(format: "· %.2gx", settings.playbackSpeed))
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.75))
                    }
                    if appState.sleepRemainingSeconds > 0 {
                        Text("· \(appState.sleepRemainingSeconds / 60)m")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.75))
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(Color.white.opacity(0.14), in: Capsule())

                Spacer()

                Button {
                    showActions = true
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.90))
                        .frame(width: 38, height: 38)
                        .background(Color.white.opacity(0.12), in: Circle())
                }
                .buttonStyle(ClioPressScaleButtonStyle())
            }
            .padding(.horizontal, 22)
        }
    }

    // MARK: - 封面左右滑切歌舞台
    private func coverSwipeStage(song: Song, settings: AuraSettings, size: CGFloat, isWide: Bool) -> some View {
        let previewForward = coverDragX < -15
        let adjacent = coverDragX == 0 ? nil : appState.adjacentSong(forward: previewForward)
        let swipeProgress = min(1.0, abs(coverDragX) / 140.0)

        return ZStack {
            if let adj = adjacent {
                CoverArtworkView(
                    urlString: adj.artworkURL,
                    size: size * 0.96,
                    cornerRadius: CGFloat(settings.coverCornerRadius)
                )
                .scaleEffect(0.86 + 0.14 * swipeProgress)
                .opacity(swipeProgress * 0.92)
                .offset(x: (previewForward ? 90 : -90) * (1.0 - swipeProgress))
            }

            CoverArtworkView(
                urlString: song.artworkURL,
                size: size,
                cornerRadius: CGFloat(settings.coverCornerRadius)
            )
            .scaleEffect(audio.isPlaying ? (1.0 - swipeProgress * 0.08) : 0.92)
            .rotationEffect(.degrees(Double(coverDragX) * 0.025))
            .offset(x: coverDragX * 0.75)
            .opacity(1.0 - swipeProgress * 0.35)
            .shadow(
                color: .black.opacity(audio.isPlaying ? 0.38 : 0.22),
                radius: audio.isPlaying ? 26 : 12,
                y: 14
            )
            .animation(ClioSpring.bouncy, value: audio.isPlaying)
        }
        .frame(maxWidth: .infinity, maxHeight: isWide ? size + 24 : .infinity)
        .contentShape(Rectangle())
        .onTapGesture {
            if !isWide {
                withAnimation(ClioSpring.snappy) { showLyrics = true }
            }
        }
        .gesture(
            DragGesture(minimumDistance: 16)
                .onChanged { value in
                    guard settings.swipeCoverToSwitch else { return }
                    if abs(value.translation.width) > abs(value.translation.height) {
                        coverDragX = max(-180, min(180, value.translation.width))
                    }
                }
                .onEnded { value in
                    guard settings.swipeCoverToSwitch else { return }
                    if value.translation.width < -75 {
                        ClioHaptics.medium()
                        appState.playNext()
                    } else if value.translation.width > 75 {
                        ClioHaptics.medium()
                        appState.playPrevious()
                    }
                    withAnimation(ClioSpring.liquid) {
                        coverDragX = 0
                    }
                }
        )
    }

    // MARK: - 逐字歌词舞台 + 左下角悬浮玻璃歌词选项菜单
    private func lyricsStage(settings: AuraSettings) -> some View {
        ZStack(alignment: .bottomLeading) {
            ImmersiveLyricsView(
                lyrics: appState.lyrics,
                currentTimeMs: audio.currentTimeMs,
                immersiveBlur: settings.immersiveLyrics,
                showTranslation: settings.showLyricTranslation,
                baseFontSize: settings.lyricFontSize,
                translationScale: settings.lyricTranslationScale,
                lyricTheme: settings.lyricTheme,
                onSeek: { ms in audio.seek(toMs: ms) },
                onCopy: { text in
                    UIPasteboard.general.string = text
                    copiedLyricTip = text
                }
            )

            Menu {
                Button {
                    appState.updateSettings { $0.showLyricTranslation.toggle() }
                } label: {
                    Label(
                        settings.showLyricTranslation ? "隐藏歌词翻译" : "显示歌词翻译",
                        systemImage: "character.book.closed"
                    )
                }
                Button {
                    appState.updateSettings { $0.immersiveLyrics.toggle() }
                } label: {
                    Label(
                        settings.immersiveLyrics ? "关闭沉浸柔焦" : "开启沉浸柔焦",
                        systemImage: "sparkles"
                    )
                }
                Menu("歌词字号") {
                    ForEach([(16.0, "极小"), (19.0, "小"), (22.0, "常规"), (26.0, "大"), (30.0, "极大")], id: \.0) { size, label in
                        Button {
                            appState.updateSettings { $0.lyricFontSize = size }
                        } label: {
                            HStack {
                                Text(label)
                                if abs(settings.lyricFontSize - size) < 1.0 {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                }
                Menu("歌词主题") {
                    ForEach(LyricThemeStyle.allCases) { theme in
                        Button {
                            appState.updateSettings { $0.lyricTheme = theme }
                        } label: {
                            HStack {
                                Text(theme.rawValue)
                                if settings.lyricTheme == theme {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                }
            } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white.opacity(0.92))
                    .frame(width: 38, height: 38)
                    .background(Color.white.opacity(0.16), in: Circle())
                    .overlay(Circle().strokeBorder(Color.white.opacity(0.38), lineWidth: 0.7))
            }
            .padding(.leading, 20)
            .padding(.bottom, 10)
        }
    }

    // MARK: - 标题 + 歌手 + 红心
    private func titleRow(song: Song) -> some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 4) {
                Text(song.title)
                    .font(.title2.bold())
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Text(song.artist)
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.76))
                    .lineLimit(1)
            }
            Spacer()
            Button {
                ClioHaptics.light()
                withAnimation(ClioSpring.bouncy) {
                    appState.toggleFavorite(song)
                }
            } label: {
                Image(systemName: appState.isFavorite(song) ? "heart.fill" : "heart")
                    .font(.title2)
                    .foregroundStyle(appState.isFavorite(song) ? Color(red: 1.0, green: 0.32, blue: 0.42) : .white.opacity(0.86))
                    .frame(width: 40, height: 40)
                    .background(Color.white.opacity(0.14), in: Circle())
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))
        }
        .padding(.horizontal, 26)
    }

    // MARK: - 无圆点胶囊炫光进度条 + 音质胶囊
    private func progressSection(song: Song, settings: AuraSettings) -> some View {
        let totalMs = max(1.0, Double(max(audio.durationMs, song.durationMs)))
        let currentMs = isScrubbing ? scrubTimeMs : Double(audio.currentTimeMs)
        let ratio = max(0, min(1, currentMs / totalMs))
        let hasGlow = settings.glowProgressStyle != .off

        return VStack(spacing: 8) {
            GeometryReader { geo in
                let barHeight: CGFloat = isScrubbing ? 10 : (settings.interfaceStyle == .material ? 7 : 5)
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.22))
                        .frame(height: barHeight)

                    Capsule()
                        .fill(Color.white.opacity(0.95))
                        .frame(width: max(barHeight, geo.size.width * ratio), height: barHeight)
                        .shadow(
                            color: hasGlow ? Color.white.opacity(0.75) : .clear,
                            radius: hasGlow ? (isScrubbing ? 11 : 6) : 0
                        )
                }
                .frame(maxHeight: .infinity, alignment: .center)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            isScrubbing = true
                            let pct = max(0, min(1, value.location.x / max(1, geo.size.width)))
                            scrubTimeMs = pct * totalMs
                        }
                        .onEnded { value in
                            let pct = max(0, min(1, value.location.x / max(1, geo.size.width)))
                            audio.seek(toMs: Int64(pct * totalMs))
                            isScrubbing = false
                        }
                )
                .animation(.easeOut(duration: 0.16), value: isScrubbing)
            }
            .frame(height: 24)

            HStack {
                Text(formatMs(Int64(currentMs)))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.white.opacity(0.75))
                Spacer()
                if settings.showAudioInfoBadge && !song.isLocal {
                    Menu {
                        ForEach(StreamQuality.allCases) { q in
                            Button {
                                appState.switchQuality(q)
                            } label: {
                                HStack {
                                    Text("\(q.displayName) (\(q.badgeText))")
                                    if q == audio.activeQuality {
                                        Image(systemName: "checkmark")
                                    }
                                }
                            }
                        }
                    } label: {
                        Text(appState.isResolvingStream ? "解析中…" : audio.activeQuality.badgeText)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.94))
                            .padding(.horizontal, 11)
                            .padding(.vertical, 3)
                            .background(Color.white.opacity(0.16), in: Capsule())
                    }
                }
                Spacer()
                Text(formatMs(Int64(totalMs)))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.white.opacity(0.75))
            }
        }
        .padding(.horizontal, 26)
    }

    // MARK: - 主播放控制区（响应 Hyper / Material / One 界面风格）
    private func transportControls(settings: AuraSettings) -> some View {
        let isMaterial = settings.interfaceStyle == .material
        let playCorner: CGFloat = isMaterial ? (audio.isPlaying ? 20 : 34) : 34

        return HStack(spacing: 42) {
            Button {
                ClioHaptics.light()
                appState.playPrevious()
            } label: {
                Image(systemName: "backward.fill")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 48, height: 48)
                    .contentShape(Rectangle())
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))

            Button {
                ClioHaptics.medium()
                audio.togglePlayPause()
            } label: {
                Image(systemName: audio.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 34, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: isMaterial ? 76 : 68, height: 68)
                    .background(
                        RoundedRectangle(cornerRadius: playCorner, style: .continuous)
                            .fill(Color.white.opacity(isMaterial ? 0.24 : 0.18))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: playCorner, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.32), lineWidth: 0.8)
                    )
                    .animation(ClioSpring.snappy, value: audio.isPlaying)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))

            Button {
                ClioHaptics.light()
                appState.playNext()
            } label: {
                Image(systemName: "forward.fill")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 48, height: 48)
                    .contentShape(Rectangle())
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))
        }
        .padding(.vertical, 2)
    }

    // MARK: - 可选音量滑块（对应设置：显示音量控件）
    private var volumeBar: some View {
        HStack(spacing: 12) {
            Image(systemName: "speaker.fill")
                .font(.caption)
                .foregroundStyle(.white.opacity(0.72))
            Slider(
                value: Binding(
                    get: { Double(audio.volume) },
                    set: { audio.setVolume(Float($0)) }
                ),
                in: 0...1
            )
            .tint(.white.opacity(0.88))
            Image(systemName: "speaker.wave.3.fill")
                .font(.caption)
                .foregroundStyle(.white.opacity(0.72))
        }
        .padding(.horizontal, 28)
    }

    // MARK: - 底部工具栏（歌词 / 循环模式 / 队列）
    private func bottomToolbar(isWide: Bool) -> some View {
        HStack {
            if !isWide {
                Button {
                    withAnimation(ClioSpring.snappy) { showLyrics.toggle() }
                } label: {
                    Image(systemName: showLyrics ? "quote.bubble.fill" : "quote.bubble")
                        .font(.title3)
                        .foregroundStyle(showLyrics ? .white : .white.opacity(0.70))
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(ClioPressScaleButtonStyle())
                Spacer()
            }

            Button {
                ClioHaptics.selection()
                appState.repeatMode.cycle()
            } label: {
                Image(systemName: appState.repeatMode.iconName)
                    .font(.title3)
                    .foregroundStyle(.white.opacity(0.84))
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(ClioPressScaleButtonStyle())

            Spacer()

            Button {
                showQueue = true
            } label: {
                Image(systemName: "list.bullet")
                    .font(.title3)
                    .foregroundStyle(.white.opacity(0.84))
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(ClioPressScaleButtonStyle())
        }
        .padding(.horizontal, 36)
        .padding(.bottom, 14)
    }

    // MARK: - 播放队列弹窗
    private var queueSheet: some View {
        NavigationStack {
            List {
                ForEach(Array(appState.queue.enumerated()), id: \.element.id) { idx, item in
                    Button {
                        appState.playAt(index: idx)
                        showQueue = false
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.title)
                                    .fontWeight(idx == appState.currentIndex ? .bold : .regular)
                                    .foregroundStyle(idx == appState.currentIndex ? appState.effectiveAccentColor : .primary)
                                Text(item.artist)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if idx == appState.currentIndex {
                                Image(systemName: "waveform")
                                    .foregroundStyle(appState.effectiveAccentColor)
                            }
                        }
                    }
                }
                .onDelete { offsets in
                    for idx in offsets.sorted(by: >) {
                        appState.removeFromQueue(at: idx)
                    }
                }
            }
            .navigationTitle("播放队列 (\(appState.queue.count))")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(role: .destructive) {
                        appState.clearQueue()
                        showQueue = false
                    } label: {
                        Text("清空")
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { showQueue = false }
                }
            }
        }
    }

    @ViewBuilder
    private func playerBackgroundView(
        song: Song,
        style: PlayerBackgroundStyle,
        lyricTheme: LyricThemeStyle,
        showLyrics: Bool,
        blurAmount: Double
    ) -> some View {
        ZStack {
            switch style {
            case .fluid, .fluidBlur:
                FluidArtworkBackground(
                    artworkURL: song.artworkURL,
                    blurScale: style == .fluidBlur ? blurAmount * 1.45 : blurAmount
                )
            case .blur, .fullscreen:
                ZStack {
                    Color(red: 0.08, green: 0.09, blue: 0.13)
                    if let url = URL(string: song.artworkURL), !song.artworkURL.isEmpty {
                        AsyncImage(url: url) { phase in
                            if case .success(let img) = phase {
                                img.resizable()
                                    .scaledToFill()
                                    .blur(radius: style == .fullscreen ? 16 * blurAmount : 52 * blurAmount)
                                    .scaleEffect(1.25)
                                    .opacity(0.78)
                            }
                        }
                    }
                    Color.black.opacity(style == .fullscreen ? 0.44 : 0.36)
                }
                .ignoresSafeArea()
            case .solid, .material, .one:
                LinearGradient(
                    colors: [
                        style == .material ? Color(red: 0.16, green: 0.18, blue: 0.28) : Color(red: 0.10, green: 0.12, blue: 0.18),
                        Color(red: 0.05, green: 0.06, blue: 0.10)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea()
            }

            if showLyrics && lyricTheme != .blur {
                lyricTheme.overlayGradient
                    .ignoresSafeArea()
            }
        }
    }

    private func formatMs(_ ms: Int64) -> String {
        let total = max(0, Int(ms / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

private extension LyricThemeStyle {
    var highlightColor: Color {
        switch self {
        case .blur: return .white
        case .deepStar: return Color(red: 0.56, green: 0.84, blue: 1.0)
        case .afterglow: return Color(red: 1.0, green: 0.78, blue: 0.56)
        case .fluidShard: return Color(red: 0.86, green: 0.78, blue: 1.0)
        case .lightYear: return Color(red: 0.75, green: 0.94, blue: 1.0)
        case .neonCity: return Color(red: 1.0, green: 0.48, blue: 0.86)
        case .windLetter: return Color(red: 0.98, green: 0.92, blue: 0.80)
        case .starMoon: return Color(red: 0.84, green: 0.88, blue: 1.0)
        case .limeSoda: return Color(red: 0.70, green: 1.0, blue: 0.78)
        case .monetGarden: return Color(red: 0.88, green: 0.84, blue: 1.0)
        case .fadedFilm: return Color(red: 0.96, green: 0.88, blue: 0.72)
        case .tokyo3d: return Color(red: 0.44, green: 0.90, blue: 1.0)
        }
    }

    var overlayGradient: LinearGradient {
        let colors: [Color]
        switch self {
        case .blur:
            colors = [.clear, .clear]
        case .deepStar:
            colors = [Color(red: 0.04, green: 0.08, blue: 0.24).opacity(0.45), Color.black.opacity(0.35)]
        case .afterglow:
            colors = [Color(red: 0.42, green: 0.16, blue: 0.20).opacity(0.38), Color(red: 0.14, green: 0.08, blue: 0.18).opacity(0.42)]
        case .neonCity:
            colors = [Color(red: 0.28, green: 0.06, blue: 0.34).opacity(0.42), Color(red: 0.04, green: 0.16, blue: 0.28).opacity(0.45)]
        case .tokyo3d:
            colors = [Color(red: 0.04, green: 0.14, blue: 0.26).opacity(0.46), Color(red: 0.16, green: 0.06, blue: 0.24).opacity(0.42)]
        case .limeSoda:
            colors = [Color(red: 0.06, green: 0.22, blue: 0.16).opacity(0.40), Color.black.opacity(0.32)]
        default:
            colors = [highlightColor.opacity(0.16), Color.black.opacity(0.32)]
        }
        return LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
    }
}

/// 60fps 降雪 / 降雨粒子特效层
struct WeatherParticleOverlay: View {
    let effect: PlayerEffectStyle

    var body: some View {
        TimelineView(.animation) { timeline in
            Canvas { context, size in
                let t = timeline.date.timeIntervalSinceReferenceDate
                let count = effect == .snow ? 42 : 55
                for i in 0..<count {
                    let seed = Double(i) * 1.6180339
                    let speed = effect == .snow ? (24.0 + Double(i % 5) * 8.0) : (260.0 + Double(i % 4) * 45.0)
                    let xBase = (seed.truncatingRemainder(dividingBy: 1.0)) * size.width
                    let drift = effect == .snow ? sin(t * 1.4 + seed * 6.0) * 18.0 : -(t * 40.0)
                    let x = (xBase + drift).truncatingRemainder(dividingBy: max(1, size.width))
                    let y = (t * speed + seed * 190.0).truncatingRemainder(dividingBy: max(1, size.height))
                    let drawX = x < 0 ? x + size.width : x

                    if effect == .snow {
                        let r = 2.0 + Double(i % 3)
                        context.fill(
                            Path(ellipseIn: CGRect(x: drawX, y: y, width: r, height: r)),
                            with: .color(.white.opacity(0.42))
                        )
                    } else {
                        var path = Path()
                        path.move(to: CGPoint(x: drawX, y: y))
                        path.addLine(to: CGPoint(x: drawX - 3, y: y + 14))
                        context.stroke(path, with: .color(.white.opacity(0.28)), lineWidth: 1.1)
                    }
                }
            }
        }
        .ignoresSafeArea()
    }
}

// MARK: - 播放器更多操作表单
struct PlayerActionsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let song: Song

    @State private var showPlaylistPicker = false
    @State private var showAudioInfo = false
    @State private var switchingSource = false

    var body: some View {
        NavigationStack {
            List {
                Section("快捷播放控制") {
                    HStack {
                        Label("播放倍速", systemImage: "gauge.with.needle")
                        Spacer()
                        Menu(String(format: "%.2gx", appState.settings.playbackSpeed)) {
                            ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0], id: \.self) { spd in
                                Button(String(format: "%.2gx", spd)) {
                                    appState.updateSettings { $0.playbackSpeed = spd }
                                }
                            }
                        }
                    }

                    HStack {
                        Label("定时关闭", systemImage: "timer")
                        Spacer()
                        Menu(appState.sleepRemainingSeconds > 0 ? "剩余 \(appState.sleepRemainingSeconds / 60) 分" : "未开启") {
                            Button("关闭") { appState.setSleepTimer(minutes: 0) }
                            ForEach([5, 10, 15, 30, 45, 60, 90, 120], id: \.self) { m in
                                Button("\(m) 分钟") { appState.setSleepTimer(minutes: m) }
                            }
                        }
                    }

                    HStack {
                        Label("音效预设", systemImage: "slider.vertical.3")
                        Spacer()
                        Menu(appState.settings.eqPreset.rawValue) {
                            ForEach(EqPreset.allCases) { preset in
                                Button(preset.rawValue) {
                                    appState.updateSettings { $0.eqPreset = preset }
                                }
                            }
                        }
                    }
                }

                Section("歌曲与音源") {
                    if !song.isLocal {
                        Button {
                            switchingSource = true
                            Task {
                                let ok = await appState.smartSwitchSource(for: song)
                                switchingSource = false
                                if ok { dismiss() }
                            }
                        } label: {
                            HStack {
                                Label("智能换源", systemImage: "arrow.triangle.swap")
                                Spacer()
                                if switchingSource { ProgressView() }
                            }
                        }
                    }

                    Button {
                        showPlaylistPicker = true
                    } label: {
                        Label("收藏到歌单", systemImage: "plus.rectangle.on.folder")
                    }

                    Button {
                        showAudioInfo = true
                    } label: {
                        Label("音频详细信息", systemImage: "info.circle")
                    }

                    Button {
                        UIPasteboard.general.string = "\(song.title) - \(song.artist)"
                        dismiss()
                    } label: {
                        Label("复制歌曲名称", systemImage: "doc.on.doc")
                    }
                }
            }
            .navigationTitle("更多操作")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
            .sheet(isPresented: $showPlaylistPicker) {
                AddToPlaylistSheet(song: song)
                    .environmentObject(appState)
            }
            .alert("音频详细信息", isPresented: $showAudioInfo) {
                Button("确定", role: .cancel) {}
            } message: {
                Text("""
                曲目：\(song.title)
                艺人：\(song.artist)
                专辑：\(song.album.isEmpty ? "未知专辑" : song.album)
                时长：\(song.durationText)
                平台：\(song.provider.displayName)
                当前音质：\(appState.audio.activeQuality.displayName) (\(appState.audio.activeQuality.badgeText))
                """)
            }
        }
    }
}

/// 沉浸式逐字卡拉OK歌词页：支持 YRC 逐字高亮、LRC 自动滚动居中、柔焦模糊、长按复制与点击跳转
struct ImmersiveLyricsView: View {
    let lyrics: [LyricLine]
    let currentTimeMs: Int64
    let immersiveBlur: Bool
    let showTranslation: Bool
    let baseFontSize: Double
    let translationScale: Double
    let lyricTheme: LyricThemeStyle
    let onSeek: (Int64) -> Void
    let onCopy: (String) -> Void

    private var activeIndex: Int {
        lyrics.lastIndex(where: { $0.timeMs <= currentTimeMs }) ?? 0
    }

    var body: some View {
        if lyrics.isEmpty {
            VStack {
                Spacer()
                Text("暂无歌词")
                    .font(.headline)
                    .foregroundStyle(.white.opacity(0.62))
                Spacer()
            }
        } else {
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: 22) {
                        ForEach(Array(lyrics.enumerated()), id: \.element.id) { idx, line in
                            let isActive = idx == activeIndex
                            let distance = abs(idx - activeIndex)
                            VStack(alignment: .leading, spacing: 5) {
                                renderedLineText(line: line, isActive: isActive)
                                    .shadow(
                                        color: isActive ? lyricTheme.highlightColor.opacity(0.35) : .clear,
                                        radius: isActive ? 8 : 0
                                    )

                                if showTranslation, let trans = line.translation, !trans.isEmpty {
                                    Text(trans)
                                        .font(.system(
                                            size: CGFloat(max(11, baseFontSize * translationScale)),
                                            weight: .medium
                                        ))
                                        .foregroundStyle(
                                            isActive
                                                ? lyricTheme.highlightColor.opacity(0.84)
                                                : Color.white.opacity(0.34)
                                        )
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .scaleEffect(isActive ? 1.03 : 0.96, anchor: .leading)
                            .blur(radius: (!immersiveBlur || isActive) ? 0 : min(2.2, Double(distance) * 0.65))
                            .animation(ClioSpring.snappy, value: activeIndex)
                            .id(idx)
                            .contentShape(Rectangle())
                            .onTapGesture { onSeek(line.timeMs) }
                            .onLongPressGesture {
                                let copyText = (showTranslation && !(line.translation ?? "").isEmpty)
                                    ? "\(line.text)\n\(line.translation ?? "")"
                                    : line.text
                                onCopy(copyText)
                            }
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 80)
                }
                .onChange(of: activeIndex) { newIdx in
                    withAnimation(.spring(response: 0.45, dampingFraction: 0.84)) {
                        proxy.scrollTo(newIdx, anchor: .center)
                    }
                }
            }
        }
    }

    /// 逐字卡拉OK渲染：有 YRC words 时按毫秒逐字点亮，无 YRC 时当前行整体高亮
    private func renderedLineText(line: LyricLine, isActive: Bool) -> Text {
        let size = CGFloat(isActive ? baseFontSize + 2 : max(14, baseFontSize - 2))
        let weight: Font.Weight = isActive ? .bold : .semibold

        guard isActive && !line.words.isEmpty else {
            return Text(line.text)
                .font(.system(size: size, weight: weight))
                .foregroundColor(isActive ? lyricTheme.highlightColor : Color.white.opacity(0.38))
        }

        var combined = Text("")
        for word in line.words {
            let elapsed = currentTimeMs - word.startMs
            let progress = max(0.0, min(1.0, Double(elapsed) / Double(max(1, word.durationMs))))
            let wordColor: Color
            if progress >= 0.99 {
                wordColor = lyricTheme.highlightColor
            } else if progress > 0.01 {
                wordColor = lyricTheme.highlightColor.opacity(0.55 + 0.45 * progress)
            } else {
                wordColor = Color.white.opacity(0.42)
            }
            combined = combined + Text(word.text)
                .font(.system(size: size, weight: weight))
                .foregroundColor(wordColor)
        }
        return combined
    }
}
