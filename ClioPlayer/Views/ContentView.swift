import Combine
import SwiftUI
import UIKit

struct ContentView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var searchOpen = false
    @State private var showSettings = false
    @State private var showFullPlayer = false
    /// 迷你播放器 → 全屏播放页的连续形变状态（封面锚点 + 进度）。
    ///
    /// 刻意用 `@State` 而不是 `@StateObject`：根视图绝不能订阅这个模型。
    /// 几何锚点在布局期高频上报，如果根视图也跟着重算，会形成
    /// 「布局 → 上报 → 根视图重算 → 再布局」的 100% CPU 死循环，
    /// 并把迷你播放器的入场过渡卡死在半途。真正需要跟随进度的只有
    /// 播放页宿主和底栏淡出层，它们各自用 `@ObservedObject` 局部订阅。
    @State private var morph = PlayerMorphModel()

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

                // 零 Transition 僵尸层独立形变宿主：
                // 1) 绝对不使用 SwiftUI .transition(.move) 移除含 TimelineView(.animation) 的视图树（SwiftUI 6.2 会卡在移除态拦截全屏触控！）
                // 2) 封面从底栏锚点连续生长到全屏封面；收起瞬间第 0 帧立刻 allowsHitTesting(false)，
                //    动画完成回调里再以 disablesAnimations=true 原子卸载，100% 零卡死！
                if showFullPlayer {
                    PlayerSurfaceHost(isPresented: $showFullPlayer, morph: morph)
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

    /// 统一的展开入口：若已在收起途中则直接打断并重新展开；
    /// 否则先把形变进度复位到 0，再无动画插入全屏页，避免首帧闪一下旧进度。
    private func openPlayer() {
        if showFullPlayer {
            morph.requestReopen()
            return
        }
        morph.prepareForPresentation()
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            showFullPlayer = true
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
                    ClioMiniPlayerBar(audio: appState.audio, song: song, morph: morph, onExpand: openPlayer)
                    .frame(maxWidth: 520)
                    .padding(.horizontal, 18)
                    .padding(.bottom, bottomPad)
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
                    ClioMiniPlayerBar(audio: appState.audio, song: song, morph: morph, onExpand: openPlayer)
                    .frame(maxWidth: isFloating ? 520 : .infinity)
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
    @ObservedObject var morph: PlayerMorphModel
    let onExpand: () -> Void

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
        .reportMiniBarFrame(to: morph, cornerRadius: 22)
        .opacity(morph.miniBarOpacity)
        .allowsHitTesting(!morph.isPresenting)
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
    let onDismiss: () -> Void
    let onDragChanged: (CGFloat) -> Void
    let onDragEnded: (CGFloat, CGFloat) -> Void

    static func == (lhs: PlayerPageContainer, rhs: PlayerPageContainer) -> Bool {
        lhs.appState === rhs.appState && lhs.morph === rhs.morph && lhs.forcedLandscape == rhs.forcedLandscape
    }

    var body: some View {
        PlayerView(
            onDismiss: onDismiss,
            onDragChanged: onDragChanged,
            onDragEnded: onDragEnded,
            morph: morph,
            forcedLandscape: forcedLandscape
        )
        .environmentObject(appState)
    }
}

private struct PlayerSurfaceHost: View {
    @EnvironmentObject var appState: AppState
    @Binding var isPresented: Bool
    @ObservedObject var morph: PlayerMorphModel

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
            let p = clioClamp01(morph.progress)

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
                        progress: p,
                        barSize: miniGlobal.size,
                        coverInBar: resolvedMiniCoverInBar(),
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
            .onChange(of: morph.reopenSignal) { _ in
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

    private func resolvedWindowInsets(geoInsets: EdgeInsets) -> EdgeInsets {
        if geoInsets.top > 0.5 || geoInsets.bottom > 0.5
            || geoInsets.leading > 0.5 || geoInsets.trailing > 0.5 {
            return geoInsets
        }
        #if canImport(UIKit)
        if let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
           let window = scene.windows.first(where: { $0.isKeyWindow }) ?? scene.windows.first {
            let insets = window.safeAreaInsets
            return EdgeInsets(
                top: insets.top,
                leading: insets.left,
                bottom: insets.bottom,
                trailing: insets.right
            )
        }
        #endif
        return EdgeInsets()
    }

    /// 普通主题与沉浸主题均由播放页内部那条形变封面负责绘制（Apple Music 式圆角卡片，
    /// 从迷你封面连续长大，p = 0 时与迷你封面完全重合）；全屏封面背景或非方图主题下，
    /// 播放页内部的形变封面不可见，由表面内的迷你内容负责绘制封面。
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
        // 先原子卸载表面，再清理形变状态：即使两次更新被拆到相邻帧，
        // 也始终是「表面先消失」，不会出现卡片闪回全屏的末帧。
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            isPresented = false
        }
        morph.finishPresentation()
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
/// 与底栏同样的排版，在 progress 很小时接管底栏内容，避免卡片长大时中间出现空档。
private struct SurfaceMiniContent: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    let audio: AudioPlayerManager
    let drawsCover: Bool
    let progress: CGFloat
    let barSize: CGSize
    let coverInBar: CGRect
    let onExpand: () -> Void

    private var opacity: Double {
        let disappear = 1 - clioSmoothstep(0.16, 0.34, progress)
        return Double(max(0, min(1, disappear)))
    }

    var body: some View {
        let cover = coverInBar
        let side = max(1, min(cover.height, barSize.height - 8))
        let textX = cover.maxX + 12
        let textW = max(40, barSize.width - textX - 96)

        return ZStack(alignment: .topLeading) {
            if drawsCover {
                CoverArtworkView(
                    urlString: song.artworkURL,
                    size: side,
                    cornerRadius: max(8, side * 0.26)
                )
                .offset(x: cover.minX, y: (barSize.height - side) / 2)
            }

            VStack(alignment: .leading, spacing: 1) {
                Text(song.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Text(song.artist)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(width: textW, height: max(1, side), alignment: .center)
            .contentShape(Rectangle())
            .onTapGesture(perform: onExpand)
            .simultaneousGesture(
                // 迷你态手势（对齐原底栏）：
                // - 上滑展开；下滑幅度超过阈值直接收起关闭（收起即反向形变）；
                // - 横滑切歌。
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
            )
            .offset(x: textX, y: (barSize.height - side) / 2)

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
            .frame(width: barSize.width, height: barSize.height, alignment: .trailing)
            .padding(.trailing, 12)
        }
        .frame(width: barSize.width, height: barSize.height, alignment: .topLeading)
        .opacity(opacity)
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
