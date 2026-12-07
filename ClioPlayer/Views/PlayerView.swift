import SwiftUI

struct PlayerView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @State private var showLyrics = false
    @State private var showQueue = false
    @State private var showActions = false
    @State private var showLyricMenu = false
    @State private var isScrubbing = false
    @State private var scrubTimeMs: Double = 0
    @State private var dismissDragY: CGFloat = 0
    @State private var coverDragX: CGFloat = 0
    @State private var copiedLyricTip: String?

    var body: some View {
        if let song = appState.currentSong {
            let settings = appState.settings
            ZStack {
                playerBackgroundView(song: song, style: settings.playerBackground, blurAmount: settings.playerBlurAmount)

                VStack(spacing: 14) {
                    topBar(song: song, settings: settings)
                    centerStage(song: song, settings: settings)
                    titleRow(song: song)
                    progressSection(song: song, settings: settings)
                    transportControls
                    bottomToolbar
                }
                .offset(y: max(0, dismissDragY))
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
                            dismiss()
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
    }

    // MARK: - 顶部栏
    private func topBar(song: Song, settings: AuraSettings) -> some View {
        VStack(spacing: 10) {
            Capsule()
                .fill(Color.white.opacity(0.38))
                .frame(width: 40, height: 5)
                .padding(.top, 10)

            HStack {
                Button {
                    dismiss()
                } label: {
                    Image(systemName: "chevron.down")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.88))
                        .frame(width: 36, height: 36)
                }
                .buttonStyle(ClioPressScaleButtonStyle())

                Spacer()

                HStack(spacing: 6) {
                    Text(song.provider.displayName)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.82))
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
                .padding(.vertical, 4)
                .background(Color.white.opacity(0.14), in: Capsule())

                Spacer()

                Button {
                    showActions = true
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.88))
                        .frame(width: 36, height: 36)
                }
                .buttonStyle(ClioPressScaleButtonStyle())
            }
            .padding(.horizontal, 20)
        }
    }

    // MARK: - 中央舞台：封面（支持左右滑动切歌） ↔ 沉浸式歌词（含悬浮玻璃选项菜单）
    private func centerStage(song: Song, settings: AuraSettings) -> some View {
        ZStack(alignment: .bottomLeading) {
            if showLyrics {
                ImmersiveLyricsView(
                    lyrics: appState.lyrics,
                    currentTimeMs: appState.audio.currentTimeMs,
                    immersiveBlur: settings.immersiveLyrics,
                    showTranslation: settings.showLyricTranslation,
                    baseFontSize: settings.lyricFontSize,
                    translationScale: settings.lyricTranslationScale,
                    onSeek: { ms in appState.audio.seek(toMs: ms) },
                    onCopy: { text in
                        UIPasteboard.general.string = text
                        copiedLyricTip = text
                    }
                )
                .transition(.opacity.combined(with: .scale(scale: 0.96)))

                // 左下角悬浮液态玻璃歌词选项按钮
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
                } label: {
                    Image(systemName: "slider.horizontal.3")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.92))
                        .frame(width: 38, height: 38)
                        .background(Color.white.opacity(0.18), in: Circle())
                        .overlay(Circle().strokeBorder(Color.white.opacity(0.35), lineWidth: 0.7))
                }
                .padding(.leading, 24)
                .padding(.bottom, 10)
            } else {
                let previewForward = coverDragX < -15
                let adjacent = coverDragX == 0 ? nil : appState.adjacentSong(forward: previewForward)
                let swipeProgress = min(1.0, abs(coverDragX) / 140.0)

                ZStack {
                    if let adj = adjacent {
                        CoverArtworkView(
                            urlString: adj.artworkURL,
                            size: 288,
                            cornerRadius: CGFloat(settings.coverCornerRadius)
                        )
                        .scaleEffect(0.86 + 0.14 * swipeProgress)
                        .opacity(swipeProgress * 0.92)
                        .offset(x: (previewForward ? 90 : -90) * (1.0 - swipeProgress))
                    }

                    CoverArtworkView(
                        urlString: song.artworkURL,
                        size: 296,
                        cornerRadius: CGFloat(settings.coverCornerRadius)
                    )
                    .scaleEffect(appState.audio.isPlaying ? (1.0 - swipeProgress * 0.08) : 0.91)
                    .rotationEffect(.degrees(Double(coverDragX) * 0.025))
                    .offset(x: coverDragX * 0.75)
                    .opacity(1.0 - swipeProgress * 0.35)
                    .shadow(
                        color: .black.opacity(appState.audio.isPlaying ? 0.38 : 0.22),
                        radius: appState.audio.isPlaying ? 26 : 12,
                        y: 14
                    )
                    .animation(ClioSpring.bouncy, value: appState.audio.isPlaying)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
                .onTapGesture {
                    withAnimation(ClioSpring.snappy) { showLyrics = true }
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
                .transition(.opacity.combined(with: .scale(scale: 0.94)))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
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
                    .foregroundStyle(appState.isFavorite(song) ? Color(red: 1.0, green: 0.32, blue: 0.42) : .white.opacity(0.84))
                    .frame(width: 40, height: 40)
                    .background(Color.white.opacity(0.14), in: Circle())
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))
        }
        .padding(.horizontal, 26)
    }

    // MARK: - 自定义无圆点胶囊炫光进度条 + 居中音质胶囊
    private func progressSection(song: Song, settings: AuraSettings) -> some View {
        let totalMs = max(1.0, Double(max(appState.audio.durationMs, song.durationMs)))
        let currentMs = isScrubbing ? scrubTimeMs : Double(appState.audio.currentTimeMs)
        let ratio = max(0, min(1, currentMs / totalMs))
        let hasGlow = settings.glowProgressStyle != .off

        return VStack(spacing: 8) {
            GeometryReader { geo in
                let barHeight: CGFloat = isScrubbing ? 10 : 5
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.22))
                        .frame(height: barHeight)

                    Capsule()
                        .fill(Color.white.opacity(0.95))
                        .frame(width: max(barHeight, geo.size.width * ratio), height: barHeight)
                        .shadow(
                            color: hasGlow ? Color.white.opacity(0.70) : .clear,
                            radius: hasGlow ? (isScrubbing ? 10 : 6) : 0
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
                            appState.audio.seek(toMs: Int64(pct * totalMs))
                            isScrubbing = false
                        }
                )
                .animation(.easeOut(duration: 0.16), value: isScrubbing)
            }
            .frame(height: 24)

            HStack {
                Text(formatMs(Int64(currentMs)))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.white.opacity(0.72))
                Spacer()
                if settings.showAudioInfoBadge && !song.isLocal {
                    Menu {
                        ForEach(StreamQuality.allCases) { q in
                            Button {
                                appState.switchQuality(q)
                            } label: {
                                HStack {
                                    Text("\(q.displayName) (\(q.badgeText))")
                                    if q == appState.audio.activeQuality {
                                        Image(systemName: "checkmark")
                                    }
                                }
                            }
                        }
                    } label: {
                        Text(appState.isResolvingStream ? "解析中…" : appState.audio.activeQuality.badgeText)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.92))
                            .padding(.horizontal, 11)
                            .padding(.vertical, 3)
                            .background(Color.white.opacity(0.16), in: Capsule())
                    }
                }
                Spacer()
                Text(formatMs(Int64(totalMs)))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.white.opacity(0.72))
            }
        }
        .padding(.horizontal, 26)
    }

    // MARK: - 主播放控制区
    private var transportControls: some View {
        HStack(spacing: 42) {
            Button {
                ClioHaptics.light()
                appState.playPrevious()
            } label: {
                Image(systemName: "backward.fill")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(.white)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))

            Button {
                ClioHaptics.medium()
                appState.audio.togglePlayPause()
            } label: {
                Image(systemName: appState.audio.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 36, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 68, height: 68)
                    .background(Color.white.opacity(0.18), in: Circle())
                    .overlay(Circle().strokeBorder(Color.white.opacity(0.32), lineWidth: 0.8))
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))

            Button {
                ClioHaptics.light()
                appState.playNext()
            } label: {
                Image(systemName: "forward.fill")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(.white)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))
        }
        .padding(.vertical, 4)
    }

    // MARK: - 底部工具栏（歌词 / 循环模式 / 队列）
    private var bottomToolbar: some View {
        HStack {
            Button {
                withAnimation(ClioSpring.snappy) { showLyrics.toggle() }
            } label: {
                Image(systemName: showLyrics ? "quote.bubble.fill" : "quote.bubble")
                    .font(.title3)
                    .foregroundStyle(showLyrics ? .white : .white.opacity(0.68))
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(ClioPressScaleButtonStyle())

            Spacer()

            Button {
                ClioHaptics.selection()
                appState.repeatMode.cycle()
            } label: {
                Image(systemName: appState.repeatMode.iconName)
                    .font(.title3)
                    .foregroundStyle(.white.opacity(0.82))
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(ClioPressScaleButtonStyle())

            Spacer()

            Button {
                showQueue = true
            } label: {
                Image(systemName: "list.bullet")
                    .font(.title3)
                    .foregroundStyle(.white.opacity(0.82))
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(ClioPressScaleButtonStyle())
        }
        .padding(.horizontal, 36)
        .padding(.bottom, 16)
    }

    // MARK: - 播放队列弹窗（含移除、清空、循环模式）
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
                                    .foregroundStyle(idx == appState.currentIndex ? Color.accentColor : .primary)
                                Text(item.artist)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if idx == appState.currentIndex {
                                Image(systemName: "waveform")
                                    .foregroundStyle(Color.accentColor)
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
    private func playerBackgroundView(song: Song, style: PlayerBackgroundStyle, blurAmount: Double) -> some View {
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
                    style == .material ? Color(red: 0.15, green: 0.17, blue: 0.24) : Color(red: 0.10, green: 0.12, blue: 0.18),
                    Color(red: 0.05, green: 0.06, blue: 0.10)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()
        }
    }

    private func formatMs(_ ms: Int64) -> String {
        let total = max(0, Int(ms / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

// MARK: - 播放器更多操作表单（1:1 还原 Android PlayerActionsSheet）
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

/// 沉浸式歌词页：当前行放大锐利高亮，非当前行轻微柔焦模糊，点击跳转、长按复制
struct ImmersiveLyricsView: View {
    let lyrics: [LyricLine]
    let currentTimeMs: Int64
    let immersiveBlur: Bool
    let showTranslation: Bool
    let baseFontSize: Double
    let translationScale: Double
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
                                Text(line.text)
                                    .font(.system(
                                        size: isActive ? CGFloat(baseFontSize + 2) : CGFloat(max(14, baseFontSize - 2)),
                                        weight: isActive ? .bold : .semibold
                                    ))
                                    .foregroundStyle(.white.opacity(isActive ? 0.98 : 0.42))
                                if showTranslation, let trans = line.translation, !trans.isEmpty {
                                    Text(trans)
                                        .font(.system(
                                            size: CGFloat(max(11, baseFontSize * translationScale)),
                                            weight: .medium
                                        ))
                                        .foregroundStyle(.white.opacity(isActive ? 0.78 : 0.34))
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .scaleEffect(isActive ? 1.02 : 0.96, anchor: .leading)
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
                    .padding(.horizontal, 28)
                    .padding(.vertical, 64)
                }
                .onChange(of: activeIndex) { newIdx in
                    withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
                        proxy.scrollTo(newIdx, anchor: .center)
                    }
                }
            }
        }
    }
}
