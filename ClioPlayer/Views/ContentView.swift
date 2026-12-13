import Combine
import SwiftUI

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
                    PlayerOverlayHost(isPresented: $showFullPlayer, morph: morph)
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

    /// 统一的展开入口：先把形变进度复位到 0，再无动画插入全屏页，
    /// 避免 PlayerView 首帧以旧进度闪一下。
    private func openPlayer() {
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
        .opacity(morph.miniBarOpacity)
    }
}

/// 播放页独立 GPU 位移宿主：把拖拽位移与进退场完全隔离在播放页重型视图树之外。
///
/// 展开时不再整页硬滑：封面从底栏小图的位置 / 尺寸 / 圆角连续插值到全屏封面，
/// 页面其余内容与模糊背景随进度淡入并轻微上移；收起时用同一条弹簧反向播回。
/// 若底栏或全屏封面锚点缺失（例如系统配件未挂载），自动退回原来的整页滑动。
///
/// 收起结束时仍然以 `disablesAnimations` 原子卸载，且第 0 帧立即
/// `allowsHitTesting(false)`，保留原先规避 TimelineView 过渡死锁的安全逻辑。
/// 播放页的 Equatable 包装：把「随形变进度逐帧变化」的透明度 / 位移留在
/// 外层宿主，播放页本身只在真正的结构输入（隐藏 Hero、宿主原点）变化时重建。
private struct PlayerPageContainer: View, Equatable {
    let appState: AppState
    let onDismiss: () -> Void
    let onDragChanged: (CGFloat) -> Void
    let onDragEnded: (CGFloat, CGFloat) -> Void
    let hideHeroCover: Bool
    let coordinateSpaceOrigin: CGPoint
    let onCoverFrameChange: (CGRect, CGFloat, Bool) -> Void

    static func == (lhs: PlayerPageContainer, rhs: PlayerPageContainer) -> Bool {
        lhs.appState === rhs.appState
            && lhs.hideHeroCover == rhs.hideHeroCover
            && lhs.coordinateSpaceOrigin == rhs.coordinateSpaceOrigin
    }

    var body: some View {
        PlayerView(
            onDismiss: onDismiss,
            onDragChanged: onDragChanged,
            onDragEnded: onDragEnded,
            hideHeroCover: hideHeroCover,
            coordinateSpaceOrigin: coordinateSpaceOrigin,
            onCoverFrameChange: onCoverFrameChange
        )
        .environmentObject(appState)
    }
}

private struct PlayerOverlayHost: View {
    @EnvironmentObject var appState: AppState
    @Binding var isPresented: Bool
    @ObservedObject var morph: PlayerMorphModel

    @State private var usesMorph = false
    @State private var overlayVisible = false
    @State private var isClosing = false
    @State private var isDragging = false
    @State private var dragOffset: CGFloat = 0
    /// 无锚点时的整页滑动位移（回退路径）。初始放在屏幕外，避免首帧闪一下整页。
    @State private var fallbackOffset: CGFloat = 4000

    /// 展开 / 收起共用同一条弹簧；收起即它的反向播放。
    private let morphSpring = Animation.spring(response: 0.46, dampingFraction: 0.86)
    /// 拖拽时 progress 的完整行程（与 75 / 170 的阈值手感匹配）。
    private let dragDistance: CGFloat = 420
    /// 页面内容随进度上移的距离。
    private let introShift: CGFloat = 18

    private var pageOpacity: Double {
        usesMorph ? Double(max(0, min(1, morph.progress))) : 1
    }

    private var pageTranslationY: CGFloat {
        if usesMorph {
            return dragOffset + (1 - morph.progress) * introShift
        }
        return fallbackOffset
    }

    var body: some View {
        GeometryReader { geo in
            let hostOrigin = geo.frame(in: .global).origin
            let offscreen = max(geo.size.height, geo.size.width) + 120

            ZStack {
                // 形变进度每帧都会让宿主重算；把播放页钉成 Equatable 子树，
                // 只有「是否隐藏 Hero 封面 / 宿主原点」真正变化时才重建，
                // 保证 TimelineView 歌词与重型视图树不会随进度逐帧重建。
                PlayerPageContainer(
                    appState: appState,
                    onDismiss: performClose,
                    onDragChanged: handleDragChanged,
                    onDragEnded: handleDragEnded,
                    hideHeroCover: usesMorph && overlayVisible,
                    coordinateSpaceOrigin: hostOrigin,
                    onCoverFrameChange: { frame, radius, immersive in
                        morph.updateFullCoverFrame(frame, cornerRadius: radius, immersive: immersive)
                    }
                )
                .equatable()
                .opacity(pageOpacity)
                .offset(y: pageTranslationY)
                .allowsHitTesting(!isClosing)

                if usesMorph, overlayVisible, let song = appState.currentSong,
                   let coverFrame = morph.interpolatedCoverFrame {
                    MorphingCoverView(
                        urlString: song.artworkURL,
                        globalFrame: coverFrame,
                        hostOrigin: hostOrigin,
                        cornerRadius: morph.interpolatedCornerRadius,
                        progress: morph.progress,
                        immersive: morph.fullCoverIsImmersive
                    )
                    .allowsHitTesting(false)
                    .zIndex(1)
                }
            }
            .onAppear { startPresenting(offscreen: offscreen) }
        }
    }

    // MARK: - 生命周期

    private func startPresenting(offscreen: CGFloat) {
        morph.beginPresenting()
        morph.setProgress(0)
        dragOffset = 0
        fallbackOffset = offscreen

        // 等一个布局周期：让 PlayerView 的封面 GeometryReader 先把目标锚点报上来。
        DispatchQueue.main.async {
            let canMorph = morph.hasAnchors
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                usesMorph = canMorph
                overlayVisible = canMorph
                fallbackOffset = canMorph ? 0 : offscreen
            }

            if canMorph {
                animate(morphSpring, {
                    morph.setProgress(1)
                }, completion: {
                    finishOpenIfSettled()
                })
            } else {
                // 取不到锚点：沿用原来的整页滑入，保证任何设备 / 布局下都不会崩。
                withAnimation(morphSpring) {
                    fallbackOffset = 0
                }
            }
        }
    }

    private func finishOpenIfSettled() {
        guard !isDragging, !isClosing, morph.progress > 0.999 else { return }
        // 形变封面与播放页 Hero 封面此刻完全重合，无动画交换不会产生跳变。
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            overlayVisible = false
        }
    }

    // MARK: - 拖拽

    private func handleDragChanged(_ dy: CGFloat) {
        guard !isClosing else { return }
        isDragging = true
        if usesMorph {
            if !overlayVisible {
                // 从静止的全屏态开始下拉：让形变封面在同一帧接管（位置恰好与 Hero 重合）。
                var tx = Transaction()
                tx.disablesAnimations = true
                withTransaction(tx) {
                    overlayVisible = true
                }
            }
            dragOffset = max(0, dy)
            morph.setProgress(1 - max(0, dy) / dragDistance)
        } else {
            fallbackOffset = max(0, dy)
        }
    }

    private func handleDragEnded(_ dy: CGFloat, _ predictedY: CGFloat) {
        isDragging = false
        guard !isClosing else { return }

        if dy > 75 || predictedY > 170 {
            performClose()
            return
        }

        if usesMorph {
            animate(morphSpring, {
                dragOffset = 0
                morph.setProgress(1)
            }, completion: {
                finishOpenIfSettled()
            })
        } else {
            withAnimation(morphSpring) {
                fallbackOffset = 0
            }
        }
    }

    // MARK: - 收起

    private func performClose() {
        guard !isClosing else { return }
        isClosing = true
        isDragging = false
        if usesMorph {
            // 若从静止状态点关闭按钮，先把形变封面放回与 Hero 重合的位置；
            // 同时在第 0 帧把迷你条恢复为完全不透明（无动画），
            // 之后由播放页的淡出来揭开它，避免迷你条拖到最后才出现。
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                overlayVisible = true
                morph.beginCollapsing()
            }
            // 等这一帧先以「底栏恢复不透明 + 形变封面恰好盖住 Hero」提交，
            // 下一帧再启动弹簧，确保迷你条的出现不被打包进收起动画里二次淡入。
            DispatchQueue.main.async {
                animate(morphSpring, {
                    morph.setProgress(0)
                }, completion: {
                    finishClose()
                })
            }
        } else {
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                morph.beginCollapsing()
            }
            DispatchQueue.main.async {
                withAnimation(morphSpring) {
                    fallbackOffset = max(UIScreen.main.bounds.height, UIScreen.main.bounds.width) + 120
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.75) {
                    finishClose()
                }
            }
        }
    }

    private func finishClose() {
        // 先原子卸载 overlay，再清理形变状态：
        // 即使 SwiftUI 把两次更新拆到相邻帧，播放页也已经是先消失的那一个，
        // 不会出现「页面/大封面闪回全屏」的末帧。
        var tx = Transaction()
        tx.disablesAnimations = true
        withTransaction(tx) {
            isPresented = false
        }
        morph.finishPresentation()
    }

    // MARK: - 动画完成回调（iOS 17 之前退回按弹簧时长估算）

    private func animate(
        _ animation: Animation,
        _ changes: @escaping () -> Void,
        completion: @escaping () -> Void
    ) {
        if #available(iOS 17.0, *) {
            withAnimation(animation) {
                changes()
            } completion: {
                completion()
            }
        } else {
            withAnimation(animation) {
                changes()
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) {
                completion()
            }
        }
    }
}

/// 连续形变的封面：位置 / 尺寸 / 圆角 / 阴影全部由 progress 插值驱动，
/// 只与 GeometryReader 上报的锚点发生关系，不会重建播放页的歌词 / 控制视图树。
private struct MorphingCoverView: View {
    @Environment(\.clioAdaptIrregularCovers) private var keepAspect
    let urlString: String
    /// 全局坐标下的当前插值 frame。
    let globalFrame: CGRect
    /// 宿主 ZStack 在全局坐标中的原点，用于把全局 frame 换到本地坐标。
    let hostOrigin: CGPoint
    let cornerRadius: CGFloat
    let progress: CGFloat
    /// 目标锚点是否为沉浸式封面的铺满画布。为 true 时，封面在收尾阶段
    /// 逐帧淡入与沉浸层完全相同的上下渐变遮罩，交接帧两层像素级重合。
    let immersive: Bool

    var body: some View {
        let localX = globalFrame.midX - hostOrigin.x
        let localY = globalFrame.midY - hostOrigin.y
        let radius = max(0, cornerRadius)
        // 只有最后 22% 行程才把边缘渐变拉起来：前半段仍是完整的方形封面，
        // 收尾时渐变越强，越接近静止态的沉浸式封面。
        let immersiveFade: Double = {
            guard immersive else { return 0 }
            let t = max(0, min(1, (Double(progress) - 0.78) / 0.22))
            return t * t * (3 - 2 * t)
        }()

        ClioRemoteImage(
            urlString: urlString,
            contentMode: immersive ? .fill : (keepAspect ? .fit : .fill)
        ) {
            ZStack {
                Color.secondary.opacity(0.35)
                Image(systemName: "music.note")
                    .font(.system(size: max(12, globalFrame.width * 0.34), weight: .light))
                    .foregroundStyle(.secondary.opacity(0.65))
            }
        }
        .frame(width: max(1, globalFrame.width), height: max(1, globalFrame.height))
        .background(immersive ? Color.clear : (keepAspect ? Color.black.opacity(0.08) : Color.clear))
        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: radius, style: .continuous)
                .strokeBorder(
                    Color.primary.opacity(0.07 * (1 - immersiveFade)),
                    lineWidth: 0.5
                )
        )
        .mask {
            // 收尾时把遮罩收敛到沉浸封面「完全不透明」的中段（16% ~ 53%），
            // 上下渐变区完全交给下面那层原生沉浸封面。上边界留一点余量，
            // 避免盖住顶部工具栏/状态栏模糊条。
            //
            // 不能在末帧保留与原生层相同的半透明渐变：两层同图叠乘会让渐变区
            // 变亮/变浓，撤掉上层时就会闪一道割裂色带。用 1 / 0 二元遮罩时，
            // 中段两层都是全不透明同像素、上下段上层完全透明，交接像素级重合。
            LinearGradient(
                stops: [
                    .init(color: .white.opacity(1 - immersiveFade), location: 0.0),
                    .init(color: .white.opacity(1 - immersiveFade), location: 0.159),
                    .init(color: .white, location: 0.161),
                    .init(color: .white, location: 0.529),
                    .init(color: .white.opacity(1 - immersiveFade), location: 0.531),
                    .init(color: .white.opacity(1 - immersiveFade), location: 1.0)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        .shadow(
            color: .black.opacity((0.10 + 0.24 * Double(progress)) * (1 - immersiveFade)),
            radius: 4 + 22 * progress,
            y: 6 + 8 * progress
        )
        .position(x: localX, y: localY)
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
