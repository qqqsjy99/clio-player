import SwiftUI

struct ContentView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var searchOpen = false
    @State private var showSettings = false
    @State private var showFullPlayer = false

    var body: some View {
        Group {
            #if compiler(>=6.2)
            if #available(iOS 26.0, macCatalyst 26.0, *),
               appState.settings.navigationStyle == .liquidGlass && !appState.settings.disableAdvancedMaterial {
                appleMusicNativeLiquidTabView
            } else {
                legacyFloatingLayout
            }
            #else
            legacyFloatingLayout
            #endif
        }
        .tint(appState.effectiveAccentColor)
        .preferredColorScheme(appState.settings.themeMode.colorScheme)
        .onChange(of: appState.settings.cloudDisabled) { disabled in
            if disabled && selectedTab == 1 {
                selectedTab = 0
            }
        }
        .fullScreenCover(isPresented: $showFullPlayer) {
            PlayerView()
                .environmentObject(appState)
                .tint(appState.effectiveAccentColor)
                .preferredColorScheme(appState.settings.themeMode.colorScheme)
        }
        .sheet(isPresented: $showSettings) {
            SettingsView()
                .environmentObject(appState)
                .tint(appState.effectiveAccentColor)
                .preferredColorScheme(appState.settings.themeMode.colorScheme)
        }
        .alert("播放提示", isPresented: Binding(
            get: { appState.playbackError != nil },
            set: { if !$0 { appState.playbackError = nil } }
        )) {
            Button("确定", role: .cancel) { appState.playbackError = nil }
        } message: {
            Text(appState.playbackError ?? "")
        }
    }

    // MARK: - 100% 苹果自带音乐 (Apple Music) 原生液态玻璃底栏架构
    #if compiler(>=6.2)
    @available(iOS 26.0, macCatalyst 26.0, *)
    private var appleMusicNativeLiquidTabView: some View {
        TabView(selection: $selectedTab) {
            Tab("首页", systemImage: "house.fill", value: 0) {
                HomeView(onOpenSettings: { showSettings = true })
            }

            if !appState.settings.cloudDisabled {
                Tab("云端", systemImage: "square.grid.2x2.fill", value: 1) {
                    CloudHubView()
                }
            }

            Tab("本地", systemImage: "music.note.list", value: 2) {
                LibraryView()
            }

            Tab("搜索", systemImage: "magnifyingglass", value: 3, role: .search) {
                NativeSearchTabView()
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .tabViewBottomAccessory {
            if let song = appState.currentSong {
                NativeAppleMusicAccessoryBar(song: song, audio: appState.audio) {
                    showFullPlayer = true
                }
                .environmentObject(appState)
            }
        }
    }
    #endif

    // MARK: - HyperOS / HarmonyOS / Material / One 或低版本系统悬浮底栏
    private var legacyFloatingLayout: some View {
        let isFloating = appState.settings.navigationStyle.isFloating
        let bottomPad: CGFloat = isFloating ? max(0, 10 + CGFloat(appState.settings.navigationOffsetPt)) : 0

        return ZStack(alignment: .bottom) {
            Group {
                switch selectedTab {
                case 0:
                    HomeView(onOpenSettings: { showSettings = true })
                case 1:
                    if appState.settings.cloudDisabled {
                        LibraryView()
                    } else {
                        CloudHubView()
                    }
                default:
                    LibraryView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .blur(radius: searchOpen ? 10 : 0)
            .scaleEffect(searchOpen ? 0.97 : 1.0)
            .animation(ClioSpring.snappy, value: searchOpen)

            if searchOpen {
                HomeSearchOverlayView(isPresented: $searchOpen)
                    .transition(.opacity.combined(with: .scale(scale: 0.98)))
                    .zIndex(2)
            }

            VStack(spacing: isFloating ? 10 : 6) {
                if let song = appState.currentSong {
                    ClioMiniPlayerBar(audio: appState.audio, song: song) {
                        withAnimation(ClioSpring.playerExpand) {
                            showFullPlayer = true
                        }
                    }
                    .frame(maxWidth: isFloating ? 520 : .infinity)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                ClioFloatingBottomBar(selectedTab: $selectedTab, searchOpen: $searchOpen)
                    .frame(maxWidth: isFloating ? 520 : .infinity)
            }
            .frame(maxWidth: .infinity)
            .padding(.bottom, bottomPad)
            .zIndex(3)
        }
    }
}

/// 苹果自带音乐同款 `.tabViewBottomAccessory` 原生迷你播放器配件
private struct NativeAppleMusicAccessoryBar: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    @ObservedObject var audio: AudioPlayerManager
    let onExpand: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            HStack(spacing: 10) {
                CoverArtworkView(urlString: song.artworkURL, size: 36, cornerRadius: 8)
                VStack(alignment: .leading, spacing: 1) {
                    Text(song.title)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    Text(song.artist)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
            }
            .contentShape(Rectangle())
            .onTapGesture(perform: onExpand)

            HStack(spacing: 14) {
                Button {
                    audio.togglePlayPause()
                } label: {
                    Image(systemName: audio.isPlaying ? "pause.fill" : "play.fill")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(.primary)
                }
                .buttonStyle(.plain)

                Button {
                    appState.playNext()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 6)
    }
}

struct CoverArtworkView: View {
    @EnvironmentObject private var appState: AppState
    let urlString: String
    let size: CGFloat
    var cornerRadius: CGFloat = 12

    var body: some View {
        let keepAspect = appState.settings.adaptIrregularCovers
        Group {
            if let url = URL(string: urlString), !urlString.isEmpty {
                AsyncImage(url: url, transaction: Transaction(animation: .easeInOut(duration: 0.22))) { phase in
                    switch phase {
                    case .success(let image):
                        if keepAspect {
                            image
                                .resizable()
                                .scaledToFit()
                                .transition(.opacity)
                        } else {
                            image
                                .resizable()
                                .scaledToFill()
                                .transition(.opacity)
                        }
                    default:
                        placeholder
                    }
                }
            } else {
                placeholder
            }
        }
        .frame(width: size, height: size)
        .background(keepAspect ? Color.black.opacity(0.08) : Color.clear)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
        )
    }

    private var placeholder: some View {
        ZStack {
            Color.secondary.opacity(0.12)
            if urlString.isEmpty {
                Image(systemName: "music.note")
                    .font(.system(size: size * 0.34, weight: .light))
                    .foregroundStyle(.secondary.opacity(0.65))
            }
        }
    }
}
