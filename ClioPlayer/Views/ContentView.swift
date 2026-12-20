import Combine
import CoreImage
import ImageIO
import SwiftUI
import UIKit

private struct ClioBottomChromeHeightKey: PreferenceKey {
    static var defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = max(value, nextValue())
    }
}

struct ContentView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var visitedTabs: Set<Int> = [0]
    @State private var searchOpen = false
    @State private var showSettings = false
    @State private var showFullPlayer = false
    @State private var viewportSize: CGSize = .zero
    @State private var bottomChromeHeight: CGFloat = 0
    /// 迷你播放器 → 全屏播放页的连续形变状态（封面锚点 + 进度）。
    ///
    /// 刻意用 `@State` 而不是 `@StateObject`：根视图绝不能订阅这个模型。
    /// 几何锚点在布局期高频上报，如果根视图也跟着重算，会形成
    /// 「布局 → 上报 → 根视图重算 → 再布局」的 100% CPU 死循环，
    /// 并把迷你播放器的入场过渡卡死在半途。真正需要跟随进度的只有
    /// 播放页宿主和底栏淡出层，它们各自用 `@ObservedObject` 局部订阅。
    @State private var morph = PlayerMorphModel()
    /// 播放页顶部 chrome 状态（状态栏明暗），由播放页按封面亮度写入。
    @StateObject private var playerChrome = PlayerChromeModel()

    var body: some View {
        GeometryReader { geo in
            let viewport = viewportSize == .zero ? geo.size : viewportSize
            let landscape = ClioAdaptive.isLandscapeWide(viewport)
            let isIPad = UIDevice.current.userInterfaceIdiom == .pad

            ZStack {
                Group {
                    if isIPad || landscape {
                        adaptiveLayout(width: geo.size.width, landscape: landscape, reservesBottomChrome: isIPad)
                    } else {
                        portraitLayout
                    }
                }
                .clioAdaptiveTint()
                // 播放页展开时底层 Tab 不参与无障碍枚举，避免 VoiceOver 焦点泄漏（P2-10）。
                .accessibilityHidden(showFullPlayer)

                // 零 Transition 僵尸层独立形变宿主：
                // 1) 绝对不使用 SwiftUI .transition(.move) 移除含 TimelineView(.animation) 的视图树（SwiftUI 6.2 会卡在移除态拦截全屏触控！）
                // 2) 封面从底栏锚点连续生长到全屏封面；收起瞬间第 0 帧立刻 allowsHitTesting(false)，
                //    动画完成回调里再以 disablesAnimations=true 原子卸载，100% 零卡死！
                if showFullPlayer {
                    PlayerSurfaceHost(isPresented: $showFullPlayer, morph: morph)
                        .environmentObject(appState)
                        .environmentObject(playerChrome)
                        .clioAdaptiveTint()
                        .zIndex(100)
                }
            }
            // 播放页展开时按封面亮度切换状态栏明暗；收起后恢复 App 主题模式。
            .preferredColorScheme(
                showFullPlayer ? playerChrome.statusBarScheme : appState.settings.themeMode.colorScheme
            )
            .environment(\.clioLandscapeWide, landscape)
            .environment(\.clioAdaptIrregularCovers, appState.settings.adaptIrregularCovers)
            .background {
                // Measure the same window with its keyboard safe area removed. Typing in
                // portrait must not switch an iPad to its sidebar layout.
                GeometryReader { viewport in
                    Color.clear
                        .onAppear { viewportSize = viewport.size }
                        .onChange(of: viewport.size) { viewportSize = $0 }
                }
                .ignoresSafeArea(.keyboard)
            }
            // 提前分析当前封面亮度（迷你条阶段就完成），打开播放页时状态栏无需再等异步结果，
            // 避免在展开形变过程中触发根视图重算而影响已验收的动画手感。
            .task(id: appState.currentSong?.artworkURL) {
                guard let url = appState.currentSong?.artworkURL, !url.isEmpty else {
                    if playerChrome.coverIsLight { playerChrome.coverIsLight = false }
                    return
                }
                let light = await CoverTone.isLight(urlString: url) ?? false
                if !Task.isCancelled, playerChrome.coverIsLight != light {
                    playerChrome.coverIsLight = light
                }
            }
            .onChange(of: selectedTab) { newTab in
                visitedTabs.insert(newTab)
            }
            .onChange(of: appState.settings.cloudDisabled) { disabled in
                if disabled && selectedTab == 1 {
                    selectedTab = 0
                }
            }
            .onChange(of: appState.currentSong?.id) { newId in
                if newId == nil && showFullPlayer {
                    var tx = Transaction()
                    tx.disablesAnimations = true
                    withTransaction(tx) {
                        showFullPlayer = false
                    }
                    morph.finishPresentation()
                }
            }
            .sheet(isPresented: $showSettings) {
                SettingsView()
                    .environmentObject(appState)
                    .clioAdaptiveTint()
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

    /// 统一的展开入口：若已在收起途中则直接打断并重新展开；
    /// 否则先把形变进度复位到 0，再无动画插入全屏页，避免首帧闪一下旧进度。
    private func openPlayer() {
        if showFullPlayer {
            morph.requestReopen()
            return
        }
        // 在插入全屏表面之前先定好状态栏明暗：打开动画期间不再异步改 scheme，避免根视图中途重算。
        refreshPlayerStatusBarScheme()
        morph.prepareForPresentation()
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            showFullPlayer = true
        }
    }

    /// 与播放页内部 `syncPlayerChrome` 相同的判定：仅沉浸式封面 + 浅色封面使用深色状态栏文字。
    private func refreshPlayerStatusBarScheme() {
        let settings = appState.settings
        let landscape = currentWindowIsLandscapeWide()
        let immersive = settings.immersiveCover
            && settings.playerBackground != .fullscreen
            && settings.coverTheme == .square
            && !landscape
        playerChrome.statusBarScheme = (immersive && playerChrome.coverIsLight) ? .light : .dark
    }

    private func currentWindowIsLandscapeWide() -> Bool {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first(where: { $0.activationState == .foregroundActive }) ?? scenes.first
        let window = scene?.windows.first(where: { $0.isKeyWindow }) ?? scene?.windows.first
        return ClioAdaptive.isLandscapeWide(window?.bounds.size ?? UIScreen.main.bounds.size)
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

    // The navigation stacks and search field stay in the same view tree as the
    // sidebar and bottom navigation trade places.
    private func adaptiveLayout(width: CGFloat, landscape: Bool, reservesBottomChrome: Bool) -> some View {
        let sidebarWidth = min(280, max(210, width * 0.22))
        let isFloating = appState.settings.navigationStyle.isFloating
        let bottomPad: CGFloat = isFloating ? max(0, 10 + CGFloat(appState.settings.navigationOffsetPt)) : (landscape ? 6 : 0)

        return HStack(spacing: 0) {
            if landscape {
                ClioLandscapeSidebar(
                    selectedTab: $selectedTab,
                    searchOpen: $searchOpen,
                    onOpenSettings: { showSettings = true }
                )
                .frame(width: sidebarWidth)
            }

            ZStack(alignment: .bottom) {
                ZStack {
                    persistentTabPages
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .scaleEffect(searchOpen ? 0.97 : 1.0)
                        .animation(ClioSpring.snappy, value: searchOpen)
                        .allowsHitTesting(!searchOpen)
                        .accessibilityHidden(searchOpen)

                    if searchOpen {
                        HomeSearchOverlayView(search: appState.search)
                            .transition(.opacity.combined(with: .scale(scale: 0.98)))
                            .zIndex(2)
                    }
                }
                .environment(\.clioReservesBottomChrome, reservesBottomChrome)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if reservesBottomChrome && bottomChromeHeight > 0 {
                        Color.clear.frame(height: bottomChromeHeight)
                            .allowsHitTesting(false)
                    }
                }

                VStack(spacing: isFloating ? 10 : 6) {
                    if let song = appState.currentSong {
                        ClioMiniPlayerBar(audio: appState.audio, song: song, morph: morph, onExpand: openPlayer)
                            .frame(maxWidth: landscape || isFloating ? 520 : .infinity)
                            .padding(.horizontal, landscape ? 18 : 0)
                    }

                    if !landscape {
                        ClioFloatingBottomBar(selectedTab: $selectedTab, searchOpen: $searchOpen)
                            .frame(maxWidth: isFloating ? 520 : .infinity)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.bottom, bottomPad)
                .background {
                    GeometryReader { chrome in
                        Color.clear.preference(key: ClioBottomChromeHeightKey.self, value: chrome.size.height)
                    }
                }
                .zIndex(3)
            }
            .onPreferenceChange(ClioBottomChromeHeightKey.self) { height in
                if reservesBottomChrome { bottomChromeHeight = height }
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
                NativeSearchTabView(search: appState.search)
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .modifier(
            LiquidTabBottomAccessoryModifier(
                isEnabled: appState.currentSong != nil,
                song: appState.currentSong,
                audio: appState.audio,
                appState: appState,
                morph: morph,
                onExpand: openPlayer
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
        let morph: PlayerMorphModel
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
                NativeAppleMusicAccessoryBar(
                    song: song,
                    audio: audio,
                    morph: morph,
                    onExpand: onExpand
                )
                .environmentObject(appState)
            }
        }
    }
    #endif

    /// 保活已访问 Tab 的内容堆栈：切页时零重建、零滚动位置丢失，同时未访问页面按需懒挂载。
    @ViewBuilder
    private var persistentTabPages: some View {
        let effectiveTab = (selectedTab == 1 && appState.settings.cloudDisabled) ? 2 : selectedTab
        ZStack {
            if visitedTabs.contains(0) || effectiveTab == 0 {
                HomeView(onOpenSettings: { showSettings = true })
                    .opacity(effectiveTab == 0 ? 1 : 0)
                    .allowsHitTesting(effectiveTab == 0)
                    .accessibilityHidden(effectiveTab != 0)
                    .zIndex(effectiveTab == 0 ? 1 : 0)
            }
            if !appState.settings.cloudDisabled && (visitedTabs.contains(1) || effectiveTab == 1) {
                CloudHubView(isActive: effectiveTab == 1)
                    .opacity(effectiveTab == 1 ? 1 : 0)
                    .allowsHitTesting(effectiveTab == 1)
                    .accessibilityHidden(effectiveTab != 1)
                    .zIndex(effectiveTab == 1 ? 1 : 0)
            }
            if visitedTabs.contains(2) || effectiveTab == 2 {
                LibraryView()
                    .opacity(effectiveTab == 2 ? 1 : 0)
                    .allowsHitTesting(effectiveTab == 2)
                    .accessibilityHidden(effectiveTab != 2)
                    .zIndex(effectiveTab == 2 ? 1 : 0)
            }
        }
    }

    // MARK: - HyperOS / HarmonyOS / Material / One 或低版本系统悬浮底栏
    private var legacyFloatingLayout: some View {
        adaptiveLayout(width: 0, landscape: false, reservesBottomChrome: false)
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

    @State private var isPlaying: Bool

    init(
        audio: AudioPlayerManager,
        iconSize: CGFloat = 19,
        weight: Font.Weight = .semibold,
        frame: CGSize? = nil,
        scale: CGFloat = 0.84
    ) {
        self.audio = audio
        self.iconSize = iconSize
        self.weight = weight
        self.frame = frame
        self.scale = scale
        _isPlaying = State(initialValue: audio.isPlaying)
    }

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
    @Environment(\.colorScheme) private var inheritedColorScheme
    let song: Song
    let audio: AudioPlayerManager
    @ObservedObject var morph: PlayerMorphModel
    let onExpand: () -> Void
    @State private var artworkLuminance: Double?

    /// 折叠态液态玻璃迷你条压在浅色 / 彩色封面上时，系统可能仍按深色内容渲染白字。
    /// 这里按封面平均亮度切换局部配色方案：浅封面用深色文字，深封面用白色文字。
    private var contrastScheme: ColorScheme {
        guard let artworkLuminance else { return inheritedColorScheme }
        return artworkLuminance > 0.56 ? .light : .dark
    }

    /// 与配色方案同向的轻量底色：即使玻璃后方是任意彩色封面，文字仍有稳定对比度。
    private var contrastScrim: Color {
        contrastScheme == .light ? Color.white.opacity(0.68) : Color.black.opacity(0.58)
    }

    /// 与形变表面 `SurfaceMiniContent` 完全一致的横滑切歌手势：
    /// 62pt 阈值 + medium 触感反馈。原生液态玻璃配件此前只挂了点击展开，导致横滑失效（P1-5）。
    private var miniSwipeGesture: some Gesture {
        DragGesture(minimumDistance: 14)
            .onEnded { value in
                let dx = value.translation.width
                let dy = value.translation.height
                if dy < -40 && abs(dy) > abs(dx) * 1.2 {
                    onExpand()
                } else if dx < -62 {
                    ClioHaptics.medium()
                    appState.playNext()
                } else if dx > 62 {
                    ClioHaptics.medium()
                    appState.playPrevious()
                }
            }
    }

    var body: some View {
        HStack(spacing: 12) {
            HStack(spacing: 10) {
                CoverArtworkView(urlString: song.artworkURL, size: 36, cornerRadius: 8)
                    .reportMiniCoverFrame(to: morph, cornerRadius: 8)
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
            .simultaneousGesture(miniSwipeGesture)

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
        .background(contrastScrim, in: Capsule())
        .reportMiniBarFrame(to: morph, cornerRadius: 22, style: .nativeLiquidAccessory)
        .opacity(morph.miniBarOpacity)
        .allowsHitTesting(!morph.isPresenting)
        .environment(\.colorScheme, contrastScheme)
        .task(id: song.artworkURL) {
            artworkLuminance = await ArtworkPaletteCache.shared.artworkLuminance(for: song.artworkURL)
        }
    }
}

/// 播放页的单一形变表面宿主。
///
/// 与 Android `PlayerHost` 一致：播放页自身就是那张从迷你条长到全屏的卡片，
/// 而不是「形变封面层 + 底下完整播放页」两套视图。`progress` 只驱动四样东西：
/// 容器 frame（宽/高/位置）、圆角、背景透明度、内容分段淡入。播放页视图树本身
/// 以固定全屏尺寸排版、只被容器裁切，因此展开过程中不会逐帧重排歌词 / 封面。
private struct PlayerPageContainer: View, Equatable {
    let appState: AppState
    let morph: PlayerMorphModel
    let forcedLandscape: Bool
    let windowInsets: EdgeInsets
    let onDismiss: () -> Void
    let onDragChanged: (CGFloat) -> Void
    let onDragEnded: (CGFloat, CGFloat) -> Void

    static func == (lhs: PlayerPageContainer, rhs: PlayerPageContainer) -> Bool {
        lhs.appState === rhs.appState
            && lhs.morph === rhs.morph
            && lhs.forcedLandscape == rhs.forcedLandscape
            && lhs.windowInsets == rhs.windowInsets
    }

    var body: some View {
        PlayerView(
            onDismiss: onDismiss,
            onDragChanged: onDragChanged,
            onDragEnded: onDragEnded,
            morph: morph,
            forcedLandscape: forcedLandscape,
            windowInsets: windowInsets
        )
        .environmentObject(appState)
    }
}

private struct PlayerSurfaceHost: View {
    @EnvironmentObject var appState: AppState
    @Binding var isPresented: Bool
    let morph: PlayerMorphModel
    @ObservedObject var progressState: MorphProgressState

    init(isPresented: Binding<Bool>, morph: PlayerMorphModel) {
        _isPresented = isPresented
        self.morph = morph
        _progressState = ObservedObject(wrappedValue: morph.progressState)
    }

    /// 迷你态点击表面 = 展开（对齐底栏的 onExpand 行为）。
    private func expandFromMini() {
        guard !isClosing else { return }
        morph.animate(to: 1)
    }

    @State private var isClosing = false
    @State private var isDragging = false

    /// 拖拽时 progress 的完整行程（与 75 / 170 的阈值手感匹配）。
    private let dragDistance: CGFloat = 420

    var body: some View {
        GeometryReader { geo in
            let hostGlobal = geo.frame(in: .global)
            let hostSize = geo.size
            let forcedLandscape = ClioAdaptive.isLandscapeWide(hostSize)
            let p = clioClamp01(progressState.progress)

            // 卡片起点 = 整条迷你条（而不是其中的封面），终点 = 整块窗口。
            let miniGlobal = resolvedMiniBar(hostGlobal: hostGlobal)
            let cardOriginLocal = CGPoint(
                x: clioLerp(miniGlobal.minX - hostGlobal.minX, 0, p),
                y: clioLerp(miniGlobal.minY - hostGlobal.minY, 0, p)
            )

            // 播放页以固定全屏尺寸排版；裁切形状在它自己的局部坐标里变化。
            // p = 0 时裁切到迷你条大小，p = 1 时扩到整个窗口（含状态栏 / Home 条），
            // 这样全屏播放器原有的整屏背景不会被裁掉。
            let insets = resolvedWindowInsets(geoInsets: geo.safeAreaInsets)
            let shapeStart = CGRect(origin: .zero, size: miniGlobal.size)
            let shapeEnd = CGRect(
                x: -insets.leading,
                y: -insets.top,
                width: hostSize.width + insets.leading + insets.trailing,
                height: hostSize.height + insets.top + insets.bottom
            )
            let shapeRect = clioLerpRect(shapeStart, shapeEnd, p)
            let radius = clioCardCornerRadius(mini: morph.miniBarCornerRadius, progress: p)

            ZStack(alignment: .topLeading) {
                PlayerPageContainer(
                    appState: appState,
                    morph: morph,
                    forcedLandscape: forcedLandscape,
                    windowInsets: insets,
                    onDismiss: performClose,
                    onDragChanged: handleDragChanged,
                    onDragEnded: handleDragEnded
                )
                .equatable()
                .frame(width: hostSize.width, height: hostSize.height)
                .clipShape(MorphCardShape(rect: shapeRect, cornerRadius: radius))
                .offset(x: cardOriginLocal.x, y: cardOriginLocal.y)
                .allowsHitTesting(!isClosing)

                // 迷你态内容：在表面内接管底栏的标题 / 播控，随 progress 淡出。
                // 方图 / 沉浸主题的封面由播放页内部同一条形变封面负责，这里不再画，
                // 避免小尺寸时两张封面叠在一起。
                if p < 0.42, let song = appState.currentSong {
                    SurfaceMiniContent(
                        song: song,
                        audio: appState.audio,
                        drawsCover: !usesInternalMorphCover(landscape: forcedLandscape),
                        style: morph.miniBarStyle,
                        progress: p,
                        barSize: miniGlobal.size,
                        onExpand: expandFromMini
                    )
                    .frame(width: miniGlobal.width, height: miniGlobal.height)
                    .offset(x: cardOriginLocal.x, y: cardOriginLocal.y)
                    .allowsHitTesting(p < 0.30 && !isClosing)
                }
            }
            // 把迷你封面在卡片（= 播放页命名空间）坐标中的起点交给形变封面：
            // 卡片以全屏尺寸排版、整体被位移 / 裁切，封面在卡片内的起点就是
            // 它在迷你条内的偏移，与卡片当前位移无关——表面带着内容一起形变。
            .onAppear {
                let cover = resolvedMiniCoverInBar()
                PlayerSurfaceGeometry.miniCoverInCard = cover
                PlayerSurfaceGeometry.miniCoverCornerRadius = max(6, morph.miniCoverCornerRadius)
                startPresenting()
            }
            .onReceive(morph.$reopenSignal.dropFirst()) { _ in
                isClosing = false
                morph.animate(to: 1)
            }
            .onDisappear {
                if !isPresented {
                    morph.finishPresentation()
                }
            }
        }
    }

    // MARK: - 几何

    /// 底栏锚点缺失时（极少数：系统配件尚未挂载）退回到屏幕底部居中的合成迷你条，
    /// 保证任何情况下都能正常展开 / 收起。
    private func resolvedMiniBar(hostGlobal: CGRect) -> CGRect {
        if let bar = morph.miniBarFrame, bar.width > 1, bar.height > 1 {
            return bar
        }
        let width = min(420, max(1, hostGlobal.width - 36))
        let height: CGFloat = 62
        return CGRect(
            x: hostGlobal.midX - width / 2,
            y: hostGlobal.maxY - 10 - height,
            width: width,
            height: height
        )
    }

    /// 迷你条封面相对整条迷你条左上角的位置。
    private func resolvedMiniCoverInBar() -> CGRect {
        guard let bar = morph.miniBarFrame, let cover = morph.miniCoverFrame,
              bar.width > 1, cover.width > 1 else {
            let side = min(46, max(28, (morph.miniBarFrame?.height ?? 62) - 16))
            return CGRect(x: 12, y: 8, width: side, height: side)
        }
        return CGRect(
            x: cover.minX - bar.minX,
            y: cover.minY - bar.minY,
            width: cover.width,
            height: cover.height
        )
    }

    /// 优先取当前窗口稳定安全区（避免卡片位移跨越底部 Home 条安全区时 `geo.safeAreaInsets`
    /// 短暂返回 `top == 0, bottom > 0` 导致展开末段 59pt 顶边跳变与封面抖动）。
    private func resolvedWindowInsets(geoInsets: EdgeInsets) -> EdgeInsets {
        #if canImport(UIKit)
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first(where: { $0.activationState == .foregroundActive }) ?? scenes.first
        if let window = scene?.windows.first(where: { $0.isKeyWindow }) ?? scene?.windows.first {
            let insets = window.safeAreaInsets
            if insets.top > 0.5 || insets.bottom > 0.5 || insets.left > 0.5 || insets.right > 0.5 {
                return EdgeInsets(
                    top: insets.top,
                    leading: insets.left,
                    bottom: insets.bottom,
                    trailing: insets.right
                )
            }
        }
        #endif
        return geoInsets
    }

    /// 普通方图主题（居中圆角卡片）与沉浸封面主题（上半屏全宽羽化画布）均由播放页内部
    /// 单一形变封面负责绘制（从迷你封面连续长大，p = 0 时与迷你封面完全重合）；
    /// 全屏封面背景、横屏或非方图主题下，由表面内的迷你内容负责绘制迷你封面。
    private func usesInternalMorphCover(landscape: Bool) -> Bool {
        guard !landscape else { return false }
        let settings = appState.settings
        guard settings.coverTheme == .square else { return false }
        guard settings.playerBackground != .fullscreen else { return false }
        return true
    }

    // MARK: - 生命周期

    private func startPresenting() {
        morph.beginPresenting()
        // 等一个布局周期：让卡片先以 0 进度贴合迷你条提交，再启动弹簧。
        DispatchQueue.main.async {
            morph.animate(to: 1)
        }
    }

    // MARK: - 拖拽

    private func handleDragChanged(_ dy: CGFloat) {
        guard !isClosing else { return }
        isDragging = true
        morph.setProgress(1 - max(0, dy) / max(1, dragDistance))
    }

    private func handleDragEnded(_ dy: CGFloat, _ predictedY: CGFloat) {
        isDragging = false
        guard !isClosing else { return }

        if dy > 75 || predictedY > 170 {
            performClose()
            return
        }

        morph.animate(to: 1)
    }

    // MARK: - 收起

    private func performClose() {
        guard !isClosing else { return }
        isClosing = true
        isDragging = false
        morph.animate(to: 0, completion: {
            finishClose()
        })
    }

    private func finishClose() {
        // 先原子卸载表面并同步恢复底栏显隐，同处无动画事务中，
        // 避免交接瞬间出现 1 帧闪烁或隐式过渡。
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            isPresented = false
            morph.finishPresentation()
        }
    }
}

/// 卡片的裁切形状：矩形可以比视图自身 bounds 大（甚至为负原点）。
/// 这样 progress = 1 时能保留播放页 `ignoresSafeArea` 铺到状态栏 / Home 条的背景，
/// 不会在全屏那一帧把顶部渐变裁掉。
private struct MorphCardShape: Shape {
    var rect: CGRect
    var cornerRadius: CGFloat

    func path(in bounds: CGRect) -> Path {
        Path(
            roundedRect: rect,
            cornerRadius: max(0, cornerRadius),
            style: .continuous
        )
    }
}

/// 表面内的小尺寸迷你内容：标题 / 歌手 / 播控。
/// 按真实底栏风格（iOS 26 原生液态玻璃配件 vs 悬浮卡片底栏）1:1 同构排版，
/// 确保 `progress -> 0` 到交接回真实底栏全程像素级对齐、零横向左闪与字号跳变。
private struct SurfaceMiniContent: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    let audio: AudioPlayerManager
    let drawsCover: Bool
    let style: MiniBarStyle
    let progress: CGFloat
    let barSize: CGSize
    let onExpand: () -> Void

    private var opacity: Double {
        let disappear = 1 - clioSmoothstep(0.04, 0.22, progress)
        return Double(max(0, min(1, disappear)))
    }

    private var miniSwipeGesture: some Gesture {
        // 迷你态手势（对齐原底栏）：上滑展开、横滑切歌。
        DragGesture(minimumDistance: 14)
            .onEnded { value in
                let dx = value.translation.width
                let dy = value.translation.height
                if dy < -40 && abs(dy) > abs(dx) * 1.2 {
                    onExpand()
                } else if dy > 75 || value.predictedEndTranslation.height > 170 {
                    // 已在迷你态：无需收起
                } else if dx < -62 {
                    ClioHaptics.medium()
                    appState.playNext()
                } else if dx > 62 {
                    ClioHaptics.medium()
                    appState.playPrevious()
                }
            }
    }

    var body: some View {
        Group {
            switch style {
            case .nativeLiquidAccessory:
                nativeAccessoryContent
            case .floatingCard:
                floatingCardContent
            }
        }
        .frame(width: barSize.width, height: barSize.height)
        .opacity(opacity)
    }

    /// 1:1 镜像 `NativeAppleMusicAccessoryBar` 排版，确保歌名 / 歌手 / 播控与真实配件严格重合。
    private var nativeAccessoryContent: some View {
        HStack(spacing: 12) {
            HStack(spacing: 10) {
                if drawsCover {
                    CoverArtworkView(urlString: song.artworkURL, size: 36, cornerRadius: 8)
                } else {
                    Color.clear.frame(width: 36, height: 36)
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(song.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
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
            .simultaneousGesture(miniSwipeGesture)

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

    /// 1:1 镜像 `ClioMiniPlayerBar` 排版，确保歌名 / 歌手 / 播控与悬浮底栏严格重合。
    private var floatingCardContent: some View {
        HStack(spacing: 12) {
            HStack(spacing: 12) {
                if drawsCover {
                    CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 12)
                } else {
                    Color.clear.frame(width: 46, height: 46)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(song.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Text(song.artist)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .clipped()
            }
            .contentShape(Rectangle())
            .onTapGesture(perform: onExpand)
            .simultaneousGesture(miniSwipeGesture)

            HStack(spacing: 6) {
                ClioPlayPauseButton(
                    audio: audio,
                    iconSize: 19,
                    weight: .semibold,
                    frame: CGSize(width: 40, height: 40)
                )
                Button {
                    ClioHaptics.light()
                    appState.playNext()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 36, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.84))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }
}

/// 高性能分级图片缓存：
/// 1) 基于 ImageIO 硬件降采样（按显示尺寸直接解码为缩略图/卡片/全屏三档，杜绝 46pt 列表行解码 2000px 大图）；
/// 2) 精确按实际解码像素字节（bytesPerRow * height）计费，避免内存暴涨引发掉帧或 Jetsam；
/// 3) 提供 CoreImage 预渲染模糊缓存（144px 低分模糊一次算完常驻内存），彻底取代播放页 72pt/28pt 实时 GPU 模糊；
/// 4) 命中低档缓存时同步先行上屏，后台无缝升级高档分辨率，0 灰块闪烁。
final class ClioImageCache {
    static let shared = ClioImageCache()

    enum SizeTier: String, CaseIterable {
        case thumb  // 列表小图 / 头像（<= 68pt @3x）
        case card   // 歌单卡片 / 横幅 / 锁屏封面（<= 190pt @3x）
        case hero   // 播放页主封面 / 全屏背景（> 190pt @3x）

        var maxPixelSize: CGFloat {
            switch self {
            case .thumb: return 180
            case .card: return 480
            case .hero: return 1080
            }
        }

        static func forPointSize(_ pt: CGFloat) -> SizeTier {
            if pt <= 68 { return .thumb }
            if pt <= 190 { return .card }
            return .hero
        }
    }

    private let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 320
        c.totalCostLimit = 96 * 1024 * 1024
        return c
    }()

    private let blurCache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 64
        c.totalCostLimit = 16 * 1024 * 1024
        return c
    }()

    private let ciContext = CIContext(options: [.useSoftwareRenderer: false])

    private let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.urlCache = URLCache.shared
        cfg.requestCachePolicy = .returnCacheDataElseLoad
        cfg.httpMaximumConnectionsPerHost = 8
        return URLSession(configuration: cfg)
    }()

    private var inflight: [String: Task<UIImage?, Never>] = [:]
    private var blurInflight: [String: Task<UIImage?, Never>] = [:]
    private let lock = NSLock()

    private func cacheKey(url: String, tier: SizeTier) -> NSString {
        "\(tier.rawValue)|\(url)" as NSString
    }

    private func blurKey(url: String, radiusBucket: Int, satBucket: Int) -> NSString {
        "blur|\(radiusBucket)|\(satBucket)|\(url)" as NSString
    }

    func image(for urlString: String, tier: SizeTier = .hero) -> UIImage? {
        guard !urlString.isEmpty else { return nil }
        return cache.object(forKey: cacheKey(url: urlString, tier: tier))
    }

    /// 优先返回目标档位；若尚未就绪则返回同 URL 已缓存的更高或更低档位，确保第 0 帧零闪烁。
    func bestCachedImage(for urlString: String, preferredTier: SizeTier) -> UIImage? {
        guard !urlString.isEmpty else { return nil }
        if let exact = cache.object(forKey: cacheKey(url: urlString, tier: preferredTier)) {
            return exact
        }
        let fallbacks: [SizeTier]
        switch preferredTier {
        case .thumb: fallbacks = [.card, .hero]
        case .card: fallbacks = [.hero, .thumb]
        case .hero: fallbacks = [.card, .thumb]
        }
        for tier in fallbacks {
            if let hit = cache.object(forKey: cacheKey(url: urlString, tier: tier)) {
                return hit
            }
        }
        return nil
    }

    func load(_ urlString: String, tier: SizeTier = .hero) async -> UIImage? {
        guard !urlString.isEmpty, let url = URL(string: urlString) else { return nil }
        let key = cacheKey(url: urlString, tier: tier)
        if let hit = cache.object(forKey: key) {
            return hit
        }

        let keyStr = key as String
        lock.lock()
        if let existing = inflight[keyStr] {
            lock.unlock()
            return await existing.value
        }
        let task = Task.detached(priority: .userInitiated) { [weak self] () -> UIImage? in
            guard let self else { return nil }
            defer {
                self.lock.lock()
                self.inflight.removeValue(forKey: keyStr)
                self.lock.unlock()
            }
            guard let data = await self.fetchRawData(for: url) else { return nil }
            guard let decoded = Self.downsample(data: data, maxPixelSize: tier.maxPixelSize) else {
                return nil
            }
            let cost = Self.bitmapCost(of: decoded)
            self.cache.setObject(decoded, forKey: key, cost: cost)
            return decoded
        }
        inflight[keyStr] = task
        lock.unlock()
        return await task.value
    }

    func prefetch(_ urlStrings: [String], tier: SizeTier = .card) {
        for s in urlStrings where !s.isEmpty {
            if cache.object(forKey: cacheKey(url: s, tier: tier)) != nil { continue }
            Task.detached(priority: .utility) {
                _ = await self.load(s, tier: tier)
            }
        }
    }

    // MARK: - 预计算高斯模糊封面（0 实时 GPU 模糊开销）

    func blurredImage(for urlString: String, radius: CGFloat, saturation: Double = 1.15) -> UIImage? {
        guard !urlString.isEmpty else { return nil }
        let rBucket = max(4, Int((radius / 2.0).rounded()) * 2)
        let sBucket = Int((saturation * 10.0).rounded())
        return blurCache.object(forKey: blurKey(url: urlString, radiusBucket: rBucket, satBucket: sBucket))
    }

    func loadBlurred(_ urlString: String, radius: CGFloat, saturation: Double = 1.15) async -> UIImage? {
        guard !urlString.isEmpty, let url = URL(string: urlString) else { return nil }
        let rBucket = max(4, Int((radius / 2.0).rounded()) * 2)
        let sBucket = Int((saturation * 10.0).rounded())
        let key = blurKey(url: urlString, radiusBucket: rBucket, satBucket: sBucket)
        if let hit = blurCache.object(forKey: key) {
            return hit
        }

        let keyStr = key as String
        lock.lock()
        if let existing = blurInflight[keyStr] {
            lock.unlock()
            return await existing.value
        }
        let task = Task.detached(priority: .utility) { [weak self] () -> UIImage? in
            guard let self else { return nil }
            defer {
                self.lock.lock()
                self.blurInflight.removeValue(forKey: keyStr)
                self.lock.unlock()
            }
            let baseImage: UIImage?
            if let cached = self.bestCachedImage(for: urlString, preferredTier: .thumb) {
                baseImage = cached
            } else if let data = await self.fetchRawData(for: url) {
                baseImage = Self.downsample(data: data, maxPixelSize: 160)
            } else {
                baseImage = nil
            }
            guard let baseImage,
                  let rendered = self.renderBlurred(image: baseImage, radius: CGFloat(rBucket), saturation: Double(sBucket) / 10.0) else {
                return nil
            }
            let cost = Self.bitmapCost(of: rendered)
            self.blurCache.setObject(rendered, forKey: key, cost: cost)
            return rendered
        }
        blurInflight[keyStr] = task
        lock.unlock()
        return await task.value
    }

    private func fetchRawData(for url: URL) async -> Data? {
        if url.isFileURL {
            return try? Data(contentsOf: url, options: .mappedIfSafe)
        }
        var req = URLRequest(url: url)
        req.setValue(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148",
            forHTTPHeaderField: "User-Agent"
        )
        // 网易云 / QQ 音乐 CDN 会校验 Referer，缺失时偶发返回 403 导致封面灰块。
        if let host = url.host {
            if host.hasSuffix("music.126.net") || host.hasSuffix("126.net") {
                req.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
            } else if host.hasSuffix("gtimg.cn") || host.hasSuffix("qq.com") {
                req.setValue("https://y.qq.com/", forHTTPHeaderField: "Referer")
            }
        }
        guard let (data, _) = try? await session.data(for: req), !data.isEmpty else {
            return nil
        }
        return data
    }

    private static func downsample(data: Data, maxPixelSize: CGFloat) -> UIImage? {
        let sourceOpts: [CFString: Any] = [kCGImageSourceShouldCache: false]
        guard let source = CGImageSourceCreateWithData(data as CFData, sourceOpts as CFDictionary) else {
            return UIImage(data: data)
        }
        let thumbOpts: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOpts as CFDictionary) else {
            return UIImage(data: data)
        }
        return UIImage(cgImage: cgImage, scale: 1.0, orientation: .up)
    }

    private func renderBlurred(image: UIImage, radius: CGFloat, saturation: Double) -> UIImage? {
        guard let cg = image.cgImage else { return nil }
        // 在 144px 低分图上做 CIGaussianBlur，既与全屏重度模糊数学等价，又只需极低显存与毫秒级耗时。
        let maxSide: CGFloat = 144
        let scale = min(1.0, maxSide / max(1, CGFloat(max(cg.width, cg.height))))
        var ciImage = CIImage(cgImage: cg)
        if scale < 0.99 {
            ciImage = ciImage.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        }
        let extent = ciImage.extent
        if abs(saturation - 1.0) > 0.02,
           let satFilter = CIFilter(name: "CIColorControls") {
            satFilter.setValue(ciImage, forKey: kCIInputImageKey)
            satFilter.setValue(saturation, forKey: kCIInputSaturationKey)
            if let out = satFilter.outputImage {
                ciImage = out
            }
        }
        guard let blurFilter = CIFilter(name: "CIGaussianBlur") else { return image }
        // 边缘 clampedToExtent 防止高斯模糊在画布四边产生黑边漏底。
        blurFilter.setValue(ciImage.clampedToExtent(), forKey: kCIInputImageKey)
        blurFilter.setValue(radius, forKey: kCIInputRadiusKey)
        guard let output = blurFilter.outputImage?.cropped(to: extent),
              let outCG = ciContext.createCGImage(output, from: extent) else {
            return image
        }
        return UIImage(cgImage: outCG, scale: 1.0, orientation: .up)
    }

    private static func bitmapCost(of image: UIImage) -> Int {
        if let cg = image.cgImage {
            return cg.bytesPerRow * cg.height
        }
        return Int(image.size.width * image.size.height * image.scale * image.scale * 4)
    }
}

/// 预渲染高斯模糊图片视图：零实时 GPU `.blur()`，直接渲染后台预模糊的轻量纹理。
struct ClioBlurredImageView: View {
    let urlString: String
    var blurRadius: CGFloat = 16
    var saturation: Double = 1.18

    @State private var loadedKey: String = ""
    @State private var loadedImage: UIImage?

    private var requestKey: String {
        "\(Int((blurRadius / 2).rounded()) * 2)|\(Int((saturation * 10).rounded()))|\(urlString)"
    }

    var body: some View {
        let cached = ClioImageCache.shared.blurredImage(for: urlString, radius: blurRadius, saturation: saturation)
        let img = cached ?? (loadedKey == requestKey ? loadedImage : nil)
        GeometryReader { geo in
            if let img {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFill()
                    .frame(width: geo.size.width, height: geo.size.height)
                    .clipped()
            } else {
                Color.clear
            }
        }
        .task(id: requestKey) {
            guard !urlString.isEmpty else { return }
            if ClioImageCache.shared.blurredImage(for: urlString, radius: blurRadius, saturation: saturation) != nil {
                return
            }
            let rendered = await ClioImageCache.shared.loadBlurred(urlString, radius: blurRadius, saturation: saturation)
            if !Task.isCancelled, let rendered {
                loadedKey = requestKey
                loadedImage = rendered
            }
        }
    }
}

/// 零闪烁远程图片视图：按目标档位降采样解码，命中内存缓存时同步渲染且不触发额外 @State 重绘。
struct ClioRemoteImage<Placeholder: View>: View {
    let urlString: String
    var contentMode: ContentMode = .fill
    var tier: ClioImageCache.SizeTier = .hero
    @ViewBuilder let placeholder: () -> Placeholder

    @State private var loadedKey: String = ""
    @State private var loadedImage: UIImage?

    private var taskKey: String { "\(tier.rawValue)|\(urlString)" }

    var body: some View {
        let exact = ClioImageCache.shared.image(for: urlString, tier: tier)
        let img = exact
            ?? (loadedKey == taskKey ? loadedImage : nil)
            ?? ClioImageCache.shared.bestCachedImage(for: urlString, preferredTier: tier)
        Group {
            if let img {
                Image(uiImage: img)
                    .resizable()
                    .aspectRatio(contentMode: contentMode)
                    .transition(.opacity)
            } else {
                placeholder()
                    .transition(.opacity)
            }
        }
        .task(id: taskKey) {
            guard !urlString.isEmpty else { return }
            // 目标档位已命中内存缓存，跳过冗余 @State 写入，避免列表滚动出现二次刷新。
            if ClioImageCache.shared.image(for: urlString, tier: tier) != nil {
                return
            }
            // 弱网 / CDN 偶发失败时最多重试两次；成功后淡入，避免灰块长时间停留。
            for attempt in 0..<3 {
                if attempt > 0 {
                    try? await Task.sleep(nanoseconds: UInt64(attempt) * 600_000_000)
                    guard !Task.isCancelled else { return }
                }
                if let fetched = await ClioImageCache.shared.load(urlString, tier: tier) {
                    guard !Task.isCancelled else { return }
                    withAnimation(.easeOut(duration: 0.18)) {
                        loadedKey = taskKey
                        loadedImage = fetched
                    }
                    return
                }
            }
        }
    }
}

struct CoverArtworkView: View {
    @Environment(\.clioAdaptIrregularCovers) private var keepAspect
    let urlString: String
    let size: CGFloat
    var cornerRadius: CGFloat = 12
    var showsBorder: Bool = true

    var body: some View {
        ClioRemoteImage(
            urlString: urlString,
            contentMode: keepAspect ? .fit : .fill,
            tier: .forPointSize(size)
        ) {
            placeholder
        }
        .frame(width: size, height: size)
        .background(keepAspect ? Color.black.opacity(0.08) : Color.clear)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .overlay {
            if showsBorder {
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
            }
        }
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
