import SwiftUI

struct PlayerView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @State private var showLyrics = false
    @State private var showQueue = false
    @State private var isScrubbing = false
    @State private var scrubTimeMs: Double = 0

    var body: some View {
        if let song = appState.currentSong {
            ZStack {
                LinearGradient(
                    colors: [Color.accentColor.opacity(0.28), Color(.systemBackground)],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea()

                VStack(spacing: 18) {
                    // Top grabber & dismiss
                    HStack {
                        Button {
                            dismiss()
                        } label: {
                            Image(systemName: "chevron.down")
                                .font(.title3.weight(.semibold))
                                .frame(width: 36, height: 36)
                        }
                        .buttonStyle(.plain)
                        Spacer()
                        Text(song.provider.displayName)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button {
                            showLyrics.toggle()
                        } label: {
                            Image(systemName: showLyrics ? "photo" : "quote.bubble")
                                .font(.title3)
                                .frame(width: 36, height: 36)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 12)

                    if showLyrics {
                        LyricsScrollView(lyrics: appState.lyrics, currentTimeMs: appState.audio.currentTimeMs) { ms in
                            appState.audio.seek(toMs: ms)
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else {
                        Spacer(minLength: 4)
                        CoverArtworkView(urlString: song.artworkURL, size: 280, cornerRadius: 24)
                            .shadow(color: .black.opacity(0.18), radius: 18, y: 10)
                        Spacer(minLength: 4)
                    }

                    // Title + Artist + Favorite
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(song.title)
                                .font(.title3.bold())
                                .lineLimit(1)
                            Text(song.artist)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button {
                            appState.toggleFavorite(song)
                        } label: {
                            Image(systemName: appState.isFavorite(song) ? "heart.fill" : "heart")
                                .font(.title2)
                                .foregroundStyle(appState.isFavorite(song) ? .red : .secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 24)

                    // Progress Scrubber + Quality Menu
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
                        HStack {
                            Text(formatMs(Int64(isScrubbing ? scrubTimeMs : Double(appState.audio.currentTimeMs))))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                            Spacer()
                            if !song.isLocal {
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
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 3)
                                        .background(Color.secondary.opacity(0.15), in: Capsule())
                                }
                            }
                            Spacer()
                            Text(formatMs(Int64(totalMs)))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 24)

                    // Transport Controls
                    HStack(spacing: 34) {
                        Button {
                            appState.repeatMode.cycle()
                        } label: {
                            Image(systemName: appState.repeatMode.iconName)
                                .font(.title3)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)

                        Button {
                            appState.playPrevious()
                        } label: {
                            Image(systemName: "backward.fill")
                                .font(.title)
                        }
                        .buttonStyle(.plain)

                        Button {
                            appState.audio.togglePlayPause()
                        } label: {
                            Image(systemName: appState.audio.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                                .font(.system(size: 62))
                        }
                        .buttonStyle(.plain)

                        Button {
                            appState.playNext()
                        } label: {
                            Image(systemName: "forward.fill")
                                .font(.title)
                        }
                        .buttonStyle(.plain)

                        Button {
                            showQueue = true
                        } label: {
                            Image(systemName: "list.bullet")
                                .font(.title3)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.bottom, 26)
                }
            }
            .sheet(isPresented: $showQueue) {
                NavigationStack {
                    List {
                        ForEach(Array(appState.queue.enumerated()), id: \.element.id) { idx, item in
                            Button {
                                appState.playAt(index: idx)
                                showQueue = false
                            } label: {
                                HStack {
                                    VStack(alignment: .leading) {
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

    private func formatMs(_ ms: Int64) -> String {
        let total = max(0, Int(ms / 1000))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

struct LyricsScrollView: View {
    let lyrics: [LyricLine]
    let currentTimeMs: Int64
    let onSeek: (Int64) -> Void

    private var activeIndex: Int {
        lyrics.lastIndex(where: { $0.timeMs <= currentTimeMs }) ?? 0
    }

    var body: some View {
        if lyrics.isEmpty {
            VStack {
                Spacer()
                Text("暂无歌词")
                    .foregroundStyle(.secondary)
                Spacer()
            }
        } else {
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 16) {
                        ForEach(Array(lyrics.enumerated()), id: \.element.id) { idx, line in
                            VStack(spacing: 4) {
                                Text(line.text)
                                    .font(idx == activeIndex ? .title3.bold() : .body)
                                    .foregroundStyle(idx == activeIndex ? .primary : .secondary)
                                    .multilineTextAlignment(.center)
                                if let trans = line.translation, !trans.isEmpty {
                                    Text(trans)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .multilineTextAlignment(.center)
                                }
                            }
                            .id(idx)
                            .onTapGesture { onSeek(line.timeMs) }
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 32)
                }
                .onChange(of: activeIndex) { newIdx in
                    withAnimation(.easeInOut(duration: 0.25)) {
                        proxy.scrollTo(newIdx, anchor: .center)
                    }
                }
            }
        }
    }
}
