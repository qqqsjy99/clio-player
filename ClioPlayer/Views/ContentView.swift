import SwiftUI

struct ContentView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var searchOpen = false
    @State private var showSettings = false
    @State private var showFullPlayer = false

    var body: some View {
        let isFloating = appState.settings.navigationStyle.isFloating
        let bottomPad: CGFloat = isFloating ? max(0, 10 + CGFloat(appState.settings.navigationOffsetPt)) : 0

        ZStack(alignment: .bottom) {
            // 主页面容器（不使用系统原生 TabView，彻底还原 Clio 沉浸全屏 + 悬浮底栏）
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

            // 全局悬浮毛玻璃搜索层
            if searchOpen {
                HomeSearchOverlayView(isPresented: $searchOpen)
                    .transition(.opacity.combined(with: .scale(scale: 0.98)))
                    .zIndex(2)
            }

            // 底部悬浮组件：液态玻璃迷你播放器 + 悬浮三栏胶囊导航 + 搜索圆钮
            VStack(spacing: isFloating ? 10 : 6) {
                if let song = appState.currentSong {
                    ClioMiniPlayerBar(song: song) {
                        withAnimation(ClioSpring.playerExpand) {
                            showFullPlayer = true
                        }
                    }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                ClioFloatingBottomBar(selectedTab: $selectedTab, searchOpen: $searchOpen)
            }
            .padding(.bottom, bottomPad)
            .zIndex(3)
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
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let image):
                        if keepAspect {
                            image
                                .resizable()
                                .scaledToFit()
                        } else {
                            image
                                .resizable()
                                .scaledToFill()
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
    }

    private var placeholder: some View {
        ZStack {
            LinearGradient(
                colors: [Color.accentColor.opacity(0.22), Color.secondary.opacity(0.14)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            if urlString.isEmpty {
                Image(systemName: "music.note")
                    .font(.system(size: size * 0.36))
                    .foregroundStyle(.secondary)
            }
        }
    }
}
