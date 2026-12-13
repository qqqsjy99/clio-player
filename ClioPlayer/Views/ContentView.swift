import Combine
import SwiftUI

struct ContentView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var searchOpen = false
    @State private var showSettings = false
    @State private var showFullPlayer = false

    var body: some View {
        GeometryReader { geo in
            let landscape = ClioAdaptive.isLandscapeWide(geo.size)

            ZStack {
                Group {
                    if landscape {
                        landscapeWideLayout(size: geo.size)
                    } else {
                        portraitLayout
                    }
                }
                .tint(appState.effectiveAccentColor)
                .preferredColorScheme(appState.settings.themeMode.colorScheme)

                // 零 Transition 僵尸层独立位移宿主：
                // 1) 绝对不使用 SwiftUI .transition(.move) 移除含 TimelineView(.animation) 的视图树（SwiftUI 6.2 会卡在移除态拦截全屏触控！）
                // 2) 收起瞬间第 0 帧立刻 allowsHitTesting(false)，纯 GPU offset 滑出屏幕后以 disablesAnimations=true 原子卸载，100% 零卡死！
                if showFullPlayer {
                    PlayerOverlayHost(isPresented: $showFullPlayer)
                        .environmentObject(appState)
                        .tint(appState.effectiveAccentColor)
                        .preferredColorScheme(appState.settings.themeMode.colorScheme)
                        .zIndex(100)
                }
            }
            .environment(\.clioLandscapeWide, landscape)
            .environment(\.clioAdaptIrregularCovers, appState.settings.adaptIrregularCovers)
            .onChange(of: appState.settings.cloudDisabled) { disabled in
                if disabled && selectedTab == 1 {
                    selectedTab = 0
                }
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

    @ViewBuilder
    private var portraitLayout: some View {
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

    // MARK: - 横屏 / 宽屏：左侧分栏导航 + 右侧内容区
    // 底部导航固定在左栏，迷你播放条悬浮在右栏底部，两者天然不重叠。
    private func landscapeWideLayout(size: CGSize) -> some View {
        let sidebarWidth = min(280, max(210, size.width * 0.22))
        let isFloating = appState.settings.navigationStyle.isFloating
        let bottomPad: CGFloat = isFloating ? max(0, 10 + CGFloat(appState.settings.navigationOffsetPt)) : 6

        return HStack(spacing: 0) {
            ClioLandscapeSidebar(
                selectedTab: $selectedTab,
                searchOpen: $searchOpen,
                onOpenSettings: { showSettings = true }
            )
            .frame(width: sidebarWidth)

            ZStack(alignment: .bottom) {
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

                if let song = appState.currentSong {
                    ClioMiniPlayerBar(audio: appState.audio, song: song) {
                        var tx = Transaction()
                        tx.disablesAnimations = true
                        withTransaction(tx) {
                            showFullPlayer = true
                        }
                    }
                    .frame(maxWidth: 520)
                    .padding(.horizontal, 18)
                    .padding(.bottom, bottomPad)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .zIndex(3)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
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
        .modifier(
            LiquidTabBottomAccessoryModifier(
                isEnabled: appState.currentSong != nil,
                song: appState.currentSong,
                audio: appState.audio,
                appState: appState,
                onExpand: {
                    var tx = Transaction()
                    tx.disablesAnimations = true
                    withTransaction(tx) {
                        showFullPlayer = true
                    }
                }
            )
        )
    }
    #endif

    // MARK: - 液态玻璃底栏的迷你播放器配件
    #if compiler(>=6.2)
    /// iOS 26.1 起，`tabViewBottomAccessory { }` 即使闭包返回空内容，系统仍会保留
    /// 一个空的液态玻璃胶囊。必须改用 `tabViewBottomAccessory(isEnabled:content:)`，
    /// 用 `isEnabled` 真正隐藏整条配件；26.0 没有该重载，只能沿用旧行为。
    ///
    /// 这里把 TabView 作为 `content` 传入，播放状态变化时只更新 modifier 参数，
    /// TabView 的结构身份保持不变，选中 Tab 与各页滚动位置不会被重置。
    @available(iOS 26.0, macCatalyst 26.0, *)
    private struct LiquidTabBottomAccessoryModifier: ViewModifier {
        let isEnabled: Bool
        let song: Song?
        /// 这里只持有引用，不订阅播放进度；进度刷新交给配件内部的
        /// `NativeAppleMusicAccessoryBar`，避免整个 TabView 随进度高频重算。
        let audio: AudioPlayerManager
        let appState: AppState
        let onExpand: () -> Void

        @ViewBuilder
        func body(content: Content) -> some View {
            if #available(iOS 26.1, macCatalyst 26.1, *) {
                content.tabViewBottomAccessory(isEnabled: isEnabled) {
                    accessory
                }
            } else {
                content.tabViewBottomAccessory {
                    accessory
                }
            }
        }

        @ViewBuilder
        private var accessory: some View {
            if let song {
                NativeAppleMusicAccessoryBar(song: song, audio: audio, onExpand: onExpand)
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
                        var tx = Transaction()
                        tx.disablesAnimations = true
                        withTransaction(tx) {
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

/// 仅订阅 isPlaying 的播放/暂停按钮。
/// AudioPlayerManager 以 10–20Hz 刷新 currentTimeMs，迷你播放器如果直接 @ObservedObject audio，
/// 会让整条液态玻璃栏与封面以 20fps 重算；这里只按播放状态变化刷新一个图标。
struct ClioPlayPauseButton: View {
    let audio: AudioPlayerManager
    var iconSize: CGFloat = 19
    var weight: Font.Weight = .semibold
    var frame: CGSize? = nil
    var scale: CGFloat = 0.84

    @State private var isPlaying = false

    var body: some View {
        Button {
            ClioHaptics.light()
            audio.togglePlayPause()
        } label: {
            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                .font(.system(size: iconSize, weight: weight))
                .foregroundStyle(.primary)
                .frame(width: frame?.width, height: frame?.height)
                .contentShape(Rectangle())
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: scale))
        .onAppear { isPlaying = audio.isPlaying }
        .onReceive(audio.$isPlaying.removeDuplicates()) { isPlaying = $0 }
    }
}

/// 苹果自带音乐同款 `.tabViewBottomAccessory` 原生迷你播放器配件
private struct NativeAppleMusicAccessoryBar: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    let audio: AudioPlayerManager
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
                ClioPlayPauseButton(audio: audio, iconSize: 17, weight: .semibold, scale: 0.9)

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

/// 播放页独立 GPU 位移宿主：把拖拽位移与进退场完全隔离在播放页重型视图树之外，
/// 收起瞬间第 0 帧立刻释放触控焦点（allowsHitTesting(false)），滑出后无动画原子卸载，彻底杜绝 TimelineView 过渡死锁卡死。
private struct PlayerOverlayHost: View {
    @Binding var isPresented: Bool
    @State private var offsetY: CGFloat = max(UIScreen.main.bounds.height, UIScreen.main.bounds.width)
    @State private var isClosing: Bool = false

    private var offscreenY: CGFloat {
        max(UIScreen.main.bounds.height, UIScreen.main.bounds.width) + 120
    }

    var body: some View {
        PlayerView(
            onDismiss: {
                performClose()
            },
            onDragChanged: { dy in
                guard !isClosing else { return }
                offsetY = max(0, dy)
            },
            onDragEnded: { dy, predictedY in
                guard !isClosing else { return }
                if dy > 75 || predictedY > 170 {
                    performClose()
                } else {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.88)) {
                        offsetY = 0
                    }
                }
            }
        )
        .offset(y: offsetY)
        .allowsHitTesting(!isClosing)
        .onAppear {
            offsetY = offscreenY
            DispatchQueue.main.async {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.90)) {
                    offsetY = 0
                }
            }
        }
    }

    private func performClose() {
        guard !isClosing else { return }
        isClosing = true
        withAnimation(.easeOut(duration: 0.22)) {
            offsetY = offscreenY
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.24) {
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                isPresented = false
            }
        }
    }
}

/// 同步内存图片缓存：海报与专辑封面一旦加载即驻留内存，切换/滑动/重排时第 0 帧直接渲染，彻底根治 AsyncImage 灰块闪烁
final class ClioImageCache {
    static let shared = ClioImageCache()

    private let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 180
        c.totalCostLimit = 120 * 1024 * 1024
        return c
    }()

    private let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.urlCache = URLCache.shared
        cfg.requestCachePolicy = .returnCacheDataElseLoad
        cfg.httpMaximumConnectionsPerHost = 8
        return URLSession(configuration: cfg)
    }()

    private var inflight: [String: Task<UIImage?, Never>] = [:]
    private let lock = NSLock()

    func image(for urlString: String) -> UIImage? {
        guard !urlString.isEmpty else { return nil }
        return cache.object(forKey: urlString as NSString)
    }

    func load(_ urlString: String) async -> UIImage? {
        guard !urlString.isEmpty, let url = URL(string: urlString) else { return nil }
        if let hit = cache.object(forKey: urlString as NSString) {
            return hit
        }

        lock.lock()
        if let existing = inflight[urlString] {
            lock.unlock()
            return await existing.value
        }
        let task = Task<UIImage?, Never> {
            defer {
                self.lock.lock()
                self.inflight.removeValue(forKey: urlString)
                self.lock.unlock()
            }
            guard let (data, _) = try? await self.session.data(from: url),
                  let uiImage = UIImage(data: data) else {
                return nil
            }
            // 在后台线程完成首次解码，避免大图第一次渲染时在主线程同步解码造成掉帧。
            let displayImage = await uiImage.byPreparingForDisplay() ?? uiImage
            let cost = data.count
            self.cache.setObject(displayImage, forKey: urlString as NSString, cost: cost)
            return displayImage
        }
        inflight[urlString] = task
        lock.unlock()
        return await task.value
    }

    func prefetch(_ urlStrings: [String]) {
        for s in urlStrings where !s.isEmpty {
            if cache.object(forKey: s as NSString) != nil { continue }
            Task.detached(priority: .utility) {
                _ = await self.load(s)
            }
        }
    }
}

/// 零闪烁远程图片视图：命中内存缓存时同步渲染，绝不出现占位图闪动或淡入跳帧
struct ClioRemoteImage<Placeholder: View>: View {
    let urlString: String
    var contentMode: ContentMode = .fill
    @ViewBuilder let placeholder: () -> Placeholder

    @State private var loadedURL: String = ""
    @State private var loadedImage: UIImage?

    var body: some View {
        let img = ClioImageCache.shared.image(for: urlString) ?? (loadedURL == urlString ? loadedImage : nil)
        Group {
            if let img {
                Image(uiImage: img)
                    .resizable()
                    .aspectRatio(contentMode: contentMode)
            } else {
                placeholder()
            }
        }
        .task(id: urlString) {
            guard !urlString.isEmpty else { return }
            if let hit = ClioImageCache.shared.image(for: urlString) {
                loadedURL = urlString
                loadedImage = hit
                return
            }
            let fetched = await ClioImageCache.shared.load(urlString)
            if !Task.isCancelled {
                loadedURL = urlString
                loadedImage = fetched
            }
        }
    }
}

struct CoverArtworkView: View {
    @Environment(\.clioAdaptIrregularCovers) private var keepAspect
    let urlString: String
    let size: CGFloat
    var cornerRadius: CGFloat = 12

    var body: some View {
        ClioRemoteImage(
            urlString: urlString,
            contentMode: keepAspect ? .fit : .fill
        ) {
            placeholder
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
