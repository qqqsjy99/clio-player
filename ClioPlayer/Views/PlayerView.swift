import SwiftUI

struct PlayerView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @State private var showLyrics = false
    @State private var showQueue = false
    @State private var isScrubbing = false
    @State private var scrubTimeMs: Double = 0
    @State private var dismissDragY: CGFloat = 0

    var body: some View {
        if let song = appState.currentSong {
            let settings = appState.settings
            ZStack {
                // 背景样式（跟随「正在播放界面 → 背景样式」设置）
                playerBackgroundView(song: song, style: settings.playerBackground)

                VStack(spacing: 16) {
                    // 顶部手势指示条 + 关闭 / 平台标识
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
                                    .foregroundStyle(.white.opacity(0.76))
                                if abs(settings.playbackSpeed - 1.0) > 0.01 {
                                    Text(String(format: "· %.2gx", settings.playbackSpeed))
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.white.opacity(0.72))
                                }
                                if let remaining = appState.sleepRemainingSeconds, remaining > 0 {
                                    Text("· \(remaining / 60)m")
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.white.opacity(0.72))
                                }
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 4)
                            .background(Color.white.opacity(0.12), in: Capsule())
                            Spacer()
                            Button {
                                withAnimation(ClioSpring.snappy) {
                                    showLyrics.toggle()
                                }
                            } label: {
                                Image(systemName: showLyrics ? "photo.fill" : "quote.bubble.fill")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(.white.opacity(0.88))
                                    .frame(width: 36, height: 36)
                            }
                            .buttonStyle(ClioPressScaleButtonStyle())
                        }
                        .padding(.horizontal, 20)
                    }

                    // 封面视图 ↔ 沉浸式模糊歌词视图
                    ZStack {
                        if showLyrics {
                            ImmersiveLyricsView(
                                lyrics: appState.lyrics,
                                currentTimeMs: appState.audio.currentTimeMs,
                                immersiveBlur: settings.immersiveLyrics,
                                showTranslation: settings.showLyricTranslation,
                                baseFontSize: settings.lyricFontSize
                            ) { ms in
                                appState.audio.seek(toMs: ms)
                            }
                            .transition(.opacity.combined(with: .scale(scale: 0.96)))
                        } else {
                            CoverArtworkView(
                                urlString: song.artworkURL,
                                size: 300,
                                cornerRadius: CGFloat(settings.coverCornerRadius)
                            )
                            .scaleEffect(appState.audio.isPlaying ? 1.0 : 0.91)
                            .shadow(
                                color: .black.opacity(appState.audio.isPlaying ? 0.36 : 0.20),
                                radius: appState.audio.isPlaying ? 26 : 12,
                                y: 14
                            )
                            .animation(ClioSpring.bouncy, value: appState.audio.isPlaying)
                            .onTapGesture {
                                withAnimation(ClioSpring.snappy) { showLyrics = true }
                            }
                            .transition(.opacity.combined(with: .scale(scale: 0.94)))
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                    // 标题 + 歌手 + 红心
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

                    // 进度条 + 居中音质胶囊（与 APK 布局 1:1 对齐）
                    let totalMs = max(1.0, Double(max(appState.audio.durationMs, song.durationMs)))
                    VStack(spacing: 6) {
                        Slider(
                            value: Binding(
                                get: { isScrubbing ? scrubTimeMs : Double(appState.audio.currentTimeMs) },
                                set: { newVal in
                                    isScrubbing = true
                                    scrubTimeMs = newVal
                                }
                            ),
                            in: 0...totalMs,
                            onEditingChanged: { editing in
                                if !editing {
                                    appState.audio.seek(toMs: Int64(scrubTimeMs))
                                    isScrubbing = false
                                }
                            }
                        )
                        .tint(.white)

                        HStack {
                            Text(formatMs(Int64(isScrubbing ? scrubTimeMs : Double(appState.audio.currentTimeMs))))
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
                                                Text(q.displayName)
                                                if q == appState.audio.activeQuality {
                                                    Image(systemName: "checkmark")
                                                }
                                            }
                                        }
                                    }
                                } label: {
                                    Text(appState.isResolvingStream ? "解析中…" : appState.audio.activeQuality.displayName)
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

                    // 主播放控制区
                    HStack(spacing: 42) {
                        Button {
                            appState.playPrevious()
                        } label: {
                            Image(systemName: "backward.fill")
                                .font(.system(size: 30, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))

                        Button {
                            appState.audio.togglePlayPause()
                        } label: {
                            Image(systemName: appState.audio.isPlaying ? "pause.fill" : "play.fill")
                                .font(.system(size: 36, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 68, height: 68)
                                .background(Color.white.opacity(0.18), in: Circle())
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))

                        Button {
                            appState.playNext()
                        } label: {
                            Image(systemName: "forward.fill")
                                .font(.system(size: 30, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))
                    }
                    .padding(.vertical, 6)

                    // 底部辅助工具栏（歌词 / 循环模式 / 队列）
                    HStack {
                        Button {
                            withAnimation(ClioSpring.snappy) { showLyrics.toggle() }
                        } label: {
                            Image(systemName: "quote.bubble")
                                .font(.title3)
                                .foregroundStyle(showLyrics ? .white : .white.opacity(0.65))
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(ClioPressScaleButtonStyle())

                        Spacer()

                        Button {
                            appState.repeatMode.cycle()
                        } label: {
                            Image(systemName: appState.repeatMode.iconName)
                                .font(.title3)
                                .foregroundStyle(.white.opacity(0.78))
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(ClioPressScaleButtonStyle())

                        Spacer()

                        Button {
                            showQueue = true
                        } label: {
                            Image(systemName: "list.bullet")
                                .font(.title3)
                                .foregroundStyle(.white.opacity(0.78))
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(ClioPressScaleButtonStyle())
                    }
                    .padding(.horizontal, 36)
                    .padding(.bottom, 18)
                }
                .offset(y: max(0, dismissDragY))
            }
            .gesture(
                DragGesture(minimumDistance: 20)
                    .onChanged { value in
                        if value.translation.height > 0 && !showLyrics {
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
            .sheet(isPresented: $showQueue) {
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
                    }
                    .navigationTitle("播放队列 (\(appState.queue.count))")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) {
                            Button("完成") { showQueue = false }
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func playerBackgroundView(song: Song, style: PlayerBackgroundStyle) -> some View {
        switch style {
        case .fluid:
            FluidArtworkBackground(artworkURL: song.artworkURL)
        case .blur:
            ZStack {
                Color(red: 0.08, green: 0.09, blue: 0.13)
                if let url = URL(string: song.artworkURL), !song.artworkURL.isEmpty {
                    AsyncImage(url: url) { phase in
                        if case .success(let img) = phase {
                            img.resizable()
                                .scaledToFill()
                                .blur(radius: 52)
                                .scaleEffect(1.25)
                                .opacity(0.75)
                        }
                    }
                }
                Color.black.opacity(0.36)
            }
            .ignoresSafeArea()
        case .solid:
            LinearGradient(
                colors: [
                    Color(red: 0.11, green: 0.13, blue: 0.20),
                    Color(red: 0.06, green: 0.07, blue: 0.11)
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

/// 沉浸式歌词页：当前行放大锐利高亮，非当前行轻微柔焦模糊，点击任意行跳转
struct ImmersiveLyricsView: View {
    let lyrics: [LyricLine]
    let currentTimeMs: Int64
    let immersiveBlur: Bool
    let showTranslation: Bool
    let baseFontSize: Double
    let onSeek: (Int64) -> Void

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
                                            size: isActive ? CGFloat(max(12, baseFontSize - 7)) : CGFloat(max(11, baseFontSize - 9)),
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
