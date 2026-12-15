import AVKit
import Combine
import CoreText
import SwiftUI

struct PlayerView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    var onDismiss: (() -> Void)? = nil
    var onDragChanged: ((CGFloat) -> Void)? = nil
    var onDragEnded: ((CGFloat, CGFloat) -> Void)? = nil
    /// 单一形变表面状态：封面从迷你位置连续长大、内容按 progress 分段淡入。
    var morph: PlayerMorphModel? = nil
    /// 由表面宿主根据整块窗口决定的布局方向，避免展开途中卡片尺寸跨过横屏阈值时
    /// 内容在竖屏 / 双栏之间来回切换。
    var forcedLandscape: Bool? = nil
    /// 由表面宿主透传的稳定窗口安全区，保证形变全程与裁切形状共享完全一致的顶部出血量，
    /// 避免展开最后 5% 跨越底部安全区时 `geo.safeAreaInsets` 抖动导致 59pt 顶边跳变。
    var windowInsets: EdgeInsets? = nil

    var body: some View {
        if let song = appState.currentSong {
            PlayerContentStage(
                song: song,
                audio: appState.audio,
                dismissAction: {
                    if let onDismiss {
                        onDismiss()
                    } else {
                        dismiss()
                    }
                },
                onDragChanged: { dy in
                    onDragChanged?(dy)
                },
                onDragEnded: { dy, predictedY in
                    if let onDragEnded {
                        onDragEnded(dy, predictedY)
                    } else if dy > 80 || predictedY > 180 {
                        if let onDismiss { onDismiss() } else { dismiss() }
                    }
                },
                morph: morph,
                forcedLandscape: forcedLandscape,
                windowInsets: windowInsets
            )
            .environmentObject(appState)
        }
    }
}

/// 播放页内部命名坐标空间。
/// 封面静止态 frame 在这里测量：外层的卡片位移 / 裁切不会改变测量结果，
/// 从而保证展开动画期间锚点稳定、不会每帧触发播放页重算。
enum ClioPlayerSurfaceSpace {
    static let name = "clioPlayerSurfaceRoot"
}

/// 直接观察 AudioPlayerManager，确保 50ms 逐字进度与 isPlaying 状态 100% 实时响应
private struct PlayerContentStage: View {
    @EnvironmentObject var appState: AppState
    /// 播放页顶层 chrome（状态栏样式）共享给宿主，按封面亮度自适应。
    @EnvironmentObject var playerChrome: PlayerChromeModel
    let song: Song
    @ObservedObject var audio: AudioPlayerManager
    let dismissAction: () -> Void
    let onDragChanged: (CGFloat) -> Void
    let onDragEnded: (CGFloat, CGFloat) -> Void
    let morph: PlayerMorphModel?
    let forcedLandscape: Bool?
    let windowInsets: EdgeInsets?

    @State private var showLyrics = false
    @State private var activeSheet: PlayerSheet?
    @State private var isScrubbing = false
    @State private var scrubTimeMs: Double = 0
    @State private var hasDismissed = false
    @State private var coverDragX: CGFloat = 0
    @State private var copiedLyricTip: String?
    @State private var controlsHiddenByImmerse = false
    @State private var autoImmerseTask: Task<Void, Never>?
    @State private var lyricOffsetMs: Int64 = 0
    /// 竖屏舞台在播放页命名坐标空间中的原点（供形变封面精确计算静止态 Hero rect）。
    @State private var stageOriginInSurface: CGRect = .zero
    @Namespace private var lyricTransitionNS

    /// morph 缺省时的恒全屏模型（正常路径不会用到）。
    private static let fullMorphProgress: PlayerMorphModel = {
        let model = PlayerMorphModel()
        model.setProgress(1)
        return model
    }()

    /// 播放器同一时间只挂一个 sheet。之前并列 4 个 `.sheet` 时，
    /// iOS 只会响应其中一部分，导致「歌词设置」点击后没有反应。
    private enum PlayerSheet: String, Identifiable {
        case queue, actions, lyricShare, lyricsOptions
        var id: String { rawValue }
    }

    var body: some View {
        let settings = appState.settings

        // 前景 GeometryReader 严格占据可见安全区，绝不被背景大图撑爆溢出屏幕！
        GeometryReader { geo in
            // 形变表面始终在场；没有传入时用一份恒为全屏的模型，行为等同原静止态。
            // 注意：这里绝不读取 morph.progress——进度只允许在叶子 modifier 内订阅，
            // 否则会让 Equatable 播放页子树逐帧重建（歌词 TimelineView 跟着重建）。
            let morphModel = morph ?? Self.fullMorphProgress
            // 1:1 对齐 Android PlayerLayoutGeometry.isLandscapePlayerLayout：仅真正横屏宽屏才走双栏。
            // 展开途中卡片尺寸会跨过横屏阈值，方向由宿主按最终窗口决定，避免中途换布局。
            let isLandscape = forcedLandscape ?? (geo.size.width > geo.size.height && geo.size.width >= 600)
            let effectiveCoverTheme: CoverThemeStyle = {
                if settings.coverTheme == .square && !settings.immersiveCover && isLandscape && settings.landscapeAutoCoverflow {
                    return .coverflow
                }
                return settings.coverTheme
            }()
            // 沉浸式大封面仅在未选“全屏封面”背景且开启沉浸式大封面时铺顶，避免与全屏背景双重叠加
            let showImmersiveCover = settings.immersiveCover && settings.playerBackground != .fullscreen && !isLandscape && effectiveCoverTheme == .square
            let insets = windowInsets ?? Self.resolvedWindowInsets(geo.safeAreaInsets)
            let safeTop = max(0, insets.top)
            let fullW = geo.size.width + insets.leading + insets.trailing
            let fullH = geo.size.height + insets.top + insets.bottom
            let portraitLayout = Self.portraitMetrics(
                size: geo.size,
                controlsHidden: controlsHiddenByImmerse,
                showVolumeControl: settings.showVolumeControl
            )
            let stageTopInSurface: CGFloat = controlsHiddenByImmerse ? 0 : 69
            let titleTopFromScreenTop = safeTop + stageTopInSurface + portraitLayout.expandedTitleY
            let immersiveTotalH = min(fullH * 0.65, max(fullW * 1.15, titleTopFromScreenTop + 12))
            let immersiveTargetRect = CGRect(
                x: -insets.leading,
                y: -insets.top,
                width: fullW,
                height: immersiveTotalH
            )

            ZStack(alignment: .top) {
                VStack(spacing: isLandscape ? 6 : 8) {
                    if !controlsHiddenByImmerse {
                        topBar(
                            song: song,
                            settings: settings,
                            isWide: isLandscape,
                            onLightCover: playerOnLightCover(
                                settings: settings,
                                immersiveActive: showImmersiveCover
                            )
                        )
                            .contentShape(Rectangle())
                            .highPriorityGesture(headerDismissGesture)
                            .modifier(SurfaceContentRevealModifier(morph: morphModel))
                            .transition(.opacity.combined(with: .move(edge: .top)))
                    }

                    if isLandscape {
                        let leftWidth = min(420, max(280, geo.size.width * 0.44))
                        let coverSize = min(230, max(130, geo.size.height * 0.32))
                        HStack(spacing: 28) {
                            VStack(spacing: 10) {
                                Spacer(minLength: 0)
                                coverStageRouter(
                                    theme: effectiveCoverTheme,
                                    song: song,
                                    settings: settings,
                                    size: coverSize,
                                    isWide: true
                                )
                                .modifier(SurfaceContentRevealModifier(morph: morphModel))
                                titleRow(song: song)
                                    .contentShape(Rectangle())
                                    .simultaneousGesture(headerDismissGesture)
                                PlayerProgressBar(song: song, settings: settings, audio: audio, clock: audio.clock)
                                transportControls(settings: settings)
                                if settings.showVolumeControl && geo.size.height >= 580 {
                                    volumeBar
                                }
                                bottomToolbar(isWide: true)
                                Spacer(minLength: 0)
                            }
                            .frame(width: leftWidth)

                            lyricsStage(settings: settings, isVisible: true, timelineActive: activeSheet == nil)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                        .padding(.horizontal, 24)
                        .padding(.bottom, 6)
                    } else {
                        portraitContinuousStage(
                            geo: geo,
                            settings: settings,
                            effectiveCoverTheme: effectiveCoverTheme,
                            morph: morphModel
                        )
                    }
                }
                .frame(width: geo.size.width, height: geo.size.height)
            }
            .frame(width: geo.size.width, height: geo.size.height)
            // 顶部 chrome（状态栏样式）跟随封面亮度：浅色封面用深色文字，深色封面保持浅色文字。
            // 进入歌词页后背景变为深色模糊层，状态栏恢复浅色文字。
            .onAppear { syncPlayerChrome(immersiveActive: showImmersiveCover) }
            .onChange(of: showLyrics) { _ in syncPlayerChrome(immersiveActive: showImmersiveCover) }
            .onChange(of: controlsHiddenByImmerse) { _ in syncPlayerChrome(immersiveActive: showImmersiveCover) }
            .onChange(of: playerChrome.coverIsLight) { _ in syncPlayerChrome(immersiveActive: showImmersiveCover) }
            // 挂载在 .background(alignment: .topLeading) 中：绝不影响前景安全区排版与原点，
            // 同时以显式全出血尺寸铺满状态栏与底部 Home 条，彻底消除形变途中的顶部淡色割裂带与末帧突变。
            .background(alignment: .topLeading) {
                ZStack(alignment: .topLeading) {
                    ZStack {
                        playerBackgroundView(
                            song: song,
                            style: settings.playerBackground,
                            lyricTheme: settings.lyricTheme,
                            showLyrics: showLyrics,
                            blurAmount: settings.playerBlurAmount,
                            backgroundPaused: activeSheet != nil
                        )
                        if settings.playerEffect != .none {
                            WeatherParticleOverlay(effect: settings.playerEffect, isPaused: activeSheet != nil)
                                .allowsHitTesting(false)
                        }
                    }
                    .frame(width: fullW, height: fullH)
                    .clipped()
                    .offset(x: -insets.leading, y: -insets.top)
                    .modifier(SurfaceBackdropFadeModifier(morph: morphModel, hideForLyrics: false))

                    if showImmersiveCover && !controlsHiddenByImmerse {
                        // 单一沉浸式形变封面：由迷你条小封面直接连续形变到全宽上半屏画布
                        //（顶边延伸至安全区顶部以上物理屏顶、全宽铺满、底部平滑羽化融入背景），
                        // 零两层交接、零顶部 59pt 割裂带、零末帧跳变。
                        ImmersiveMorphCoverView(
                            urlString: song.artworkURL,
                            morph: morphModel,
                            targetRect: immersiveTargetRect,
                            safeTop: safeTop,
                            hideForLyrics: showLyrics
                        )
                    }
                }
                .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
                .allowsHitTesting(false)
            }
            .contentShape(Rectangle())
            .onTapGesture {
                if controlsHiddenByImmerse {
                    withAnimation(ClioSpring.snappy) { controlsHiddenByImmerse = false }
                    scheduleAutoImmerse()
                }
            }
        }
        .statusBarHidden(false)
        .onChange(of: song.id) { _ in
            lyricOffsetMs = 0
        }
        .onChange(of: activeSheet) { sheet in
            // 弹窗出现时取消自动沉浸计时，关闭后重新开始；避免弹窗期间底层控件布局变化。
            if sheet != nil {
                autoImmerseTask?.cancel()
            } else if showLyrics {
                scheduleAutoImmerse()
            }
        }
        .onChange(of: showLyrics) { open in
            if appState.settings.keepScreenOnLyrics {
                UIApplication.shared.isIdleTimerDisabled = open
            }
            if open {
                scheduleAutoImmerse()
            } else {
                autoImmerseTask?.cancel()
                controlsHiddenByImmerse = false
            }
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            autoImmerseTask?.cancel()
        }
        .sheet(item: $activeSheet) { sheet in
            switch sheet {
            case .queue:
                queueSheet
            case .actions:
                PlayerActionsSheet(song: song, audio: audio, onOpenLyricShare: {
                    activeSheet = nil
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                        activeSheet = .lyricShare
                    }
                })
                .environmentObject(appState)
            case .lyricShare:
                LyricShareSheet(song: song, lyrics: appState.lyrics, accent: appState.effectiveAccentColor)
                    .environmentObject(appState)
            case .lyricsOptions:
                LyricsOptionsSheet(lyricOffsetMs: $lyricOffsetMs, song: song, onShare: {
                    activeSheet = nil
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                        activeSheet = .lyricShare
                    }
                })
                .environmentObject(appState)
            }
        }
        .alert("已复制歌词", isPresented: Binding(
            get: { copiedLyricTip != nil },
            set: { if !$0 { copiedLyricTip = nil } }
        )) {
            Button("确定", role: .cancel) { copiedLyricTip = nil }
        } message: {
            Text(copiedLyricTip ?? "")
        }
        // 单一形变表面专用坐标空间：位于外层卡片位移内部，测量结果不受裁切 / 弹簧位移影响。
        .coordinateSpace(name: ClioPlayerSurfaceSpace.name)
    }

    private static func resolvedWindowInsets(_ geoInsets: EdgeInsets) -> EdgeInsets {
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

    /// 顶部按钮是否应切换为深色前景：仅当沉浸式封面正铺在顶部且封面本身为浅色时。
    /// 歌词页 / 收起态 / 普通深色背景均保持白色前景，避免误伤既有视觉。
    private func playerOnLightCover(settings: AuraSettings, immersiveActive: Bool) -> Bool {
        immersiveActive && !showLyrics && !controlsHiddenByImmerse && playerChrome.coverIsLight
    }

    /// 把状态栏明暗同步给宿主。浅色封面 + 沉浸式封面 → 深色文字（.light scheme）；
    /// 其余情况（深色封面 / 歌词页 / 普通模式）→ 浅色文字（.dark scheme）。
    private func syncPlayerChrome(immersiveActive: Bool) {
        let onLight = immersiveActive && !showLyrics && !controlsHiddenByImmerse && playerChrome.coverIsLight
        if playerChrome.statusBarScheme != (onLight ? .light : .dark) {
            playerChrome.statusBarScheme = onLight ? .light : .dark
        }
    }

    private func triggerSafeDismiss() {
        guard !hasDismissed else { return }
        hasDismissed = true
        dismissAction()
    }

    /// 独立的下滑收起手势：位移完全上抛给父层 PlayerOverlayHost，当前播放页与歌词视图树在拖拽期间 0 重绘！
    private var headerDismissGesture: some Gesture {
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .onChanged { value in
                guard !hasDismissed, activeSheet == nil else { return }
                let dx = value.translation.width
                let dy = value.translation.height
                if dy > abs(dx) && dy > 0 {
                    onDragChanged(dy)
                }
            }
            .onEnded { value in
                guard !hasDismissed, activeSheet == nil else { return }
                let dx = value.translation.width
                let dy = value.translation.height
                let predicted = value.predictedEndTranslation.height
                if dy > abs(dx) && dy > 0 {
                    if dy > 75 || predicted > 170 {
                        hasDismissed = true
                    }
                    onDragEnded(dy, predicted)
                } else {
                    onDragEnded(0, 0)
                }
            }
    }

    private func scheduleAutoImmerse() {
        autoImmerseTask?.cancel()
        guard appState.settings.lyricAutoImmerse && showLyrics && activeSheet == nil else { return }
        let delayNs = UInt64(max(2.0, appState.settings.lyricAutoImmerseSeconds) * 1_000_000_000)
        autoImmerseTask = Task {
            try? await Task.sleep(nanoseconds: delayNs)
            guard !Task.isCancelled, showLyrics, activeSheet == nil else { return }
            await MainActor.run {
                withAnimation(ClioSpring.snappy) {
                    controlsHiddenByImmerse = true
                }
            }
        }
    }

    private struct PortraitLayoutMetrics {
        let colW: CGFloat
        let stageH: CGFloat
        let controlsH: CGFloat
        let titleH: CGFloat
        let availCoverH: CGFloat
        let bigSize: CGFloat
        let bigX: CGFloat
        let bigY: CGFloat
        let expandedTitleY: CGFloat
    }

    private static func portraitMetrics(
        size: CGSize,
        controlsHidden: Bool,
        showVolumeControl: Bool
    ) -> PortraitLayoutMetrics {
        let colW = min(size.width, 560)
        let stageH = max(420, size.height - (controlsHidden ? 12 : 68))
        let controlsH: CGFloat = controlsHidden ? 0 : (showVolumeControl ? 236 : 196)
        let titleH: CGFloat = 54
        let availCoverH = max(180, stageH - controlsH - titleH - 22)
        let bigSize = min(336, colW - 56, max(180, availCoverH - 18))
        let bigX = (colW - bigSize) / 2
        let bigY = max(8, (availCoverH - bigSize) * 0.44)
        let expandedTitleY = bigY + bigSize + 14
        return PortraitLayoutMetrics(
            colW: colW,
            stageH: stageH,
            controlsH: controlsH,
            titleH: titleH,
            availCoverH: availCoverH,
            bigSize: bigSize,
            bigX: bigX,
            bigY: bigY,
            expandedTitleY: expandedTitleY
        )
    }

    private func coverStageDragGesture(
        isSquareHero: Bool,
        isImmersive: Bool,
        settings: AuraSettings,
        springAnim: Animation
    ) -> some Gesture {
        DragGesture(minimumDistance: 14, coordinateSpace: .global)
            .onChanged { value in
                guard !hasDismissed, activeSheet == nil else { return }
                let dx = value.translation.width
                let dy = value.translation.height
                if showLyrics {
                    if dy > abs(dx) && dy > 0 {
                        onDragChanged(dy)
                    }
                    return
                }
                guard isSquareHero else { return }
                if settings.swipeCoverToSwitch && abs(dx) > abs(dy) * 1.15 {
                    if !isImmersive {
                        coverDragX = max(-180, min(180, dx))
                    }
                } else if dy > abs(dx) * 1.2 && dy > 0 {
                    onDragChanged(dy)
                }
            }
            .onEnded { value in
                guard !hasDismissed, activeSheet == nil else { return }
                let dx = value.translation.width
                let dy = value.translation.height
                let predictedY = value.predictedEndTranslation.height
                if showLyrics {
                    if dy > abs(dx) && dy > 0 {
                        if dy > 75 || predictedY > 170 { hasDismissed = true }
                        onDragEnded(dy, predictedY)
                    } else {
                        onDragEnded(0, 0)
                    }
                    return
                }
                guard isSquareHero else { return }
                if settings.swipeCoverToSwitch && abs(dx) > abs(dy) * 1.15 {
                    if dx < -65 {
                        ClioHaptics.medium()
                        appState.playNext()
                    } else if dx > 65 {
                        ClioHaptics.medium()
                        appState.playPrevious()
                    }
                    onDragEnded(0, 0)
                } else if dy < -55 && abs(dy) > abs(dx) * 1.2 {
                    // 在封面上直接向上推也能丝滑推入歌词页！
                    withAnimation(springAnim) { showLyrics = true }
                    onDragEnded(0, 0)
                } else if dy > abs(dx) * 1.2 && dy > 0 {
                    if dy > 75 || predictedY > 170 { hasDismissed = true }
                    onDragEnded(dy, predictedY)
                } else {
                    onDragEnded(0, 0)
                }
                if !isImmersive {
                    withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) {
                        coverDragX = 0
                    }
                }
            }
    }

    // MARK: - 100% 原生 CoreAnimation 120fps 竖屏上推缩小封面 + 上推歌名 + 上推歌词（所有元素常驻视图树，绝不跳变！）
    private func portraitContinuousStage(
        geo: GeometryProxy,
        settings: AuraSettings,
        effectiveCoverTheme: CoverThemeStyle,
        morph: PlayerMorphModel
    ) -> some View {
        let metrics = Self.portraitMetrics(
            size: geo.size,
            controlsHidden: controlsHiddenByImmerse,
            showVolumeControl: settings.showVolumeControl
        )
        let colW = metrics.colW
        let stageH = metrics.stageH
        let controlsH = metrics.controlsH
        let titleH = metrics.titleH

        let smallSize: CGFloat = 52
        let smallX: CGFloat = 24
        let smallY: CGFloat = 4

        let bigSize = metrics.bigSize
        let bigX = metrics.bigX
        let bigY = metrics.bigY

        let compactScale = smallSize / max(1, bigSize)

        let expandedTitleX: CGFloat = 24
        let expandedTitleY = metrics.expandedTitleY
        let compactTitleX = smallX + smallSize + 12
        let compactTitleY = smallY + (smallSize - titleH) / 2
        let titleW = max(120, colW - 48)

        let lyricsTop = controlsHiddenByImmerse ? 8 : (smallY + smallSize + 14)
        let lyricsH = max(120, stageH - controlsH - lyricsTop - 6)
        let springAnim = Animation.spring(response: 0.48, dampingFraction: 0.86)
        let isSquareHero = (effectiveCoverTheme == .square)
        // 与 body 中 showImmersiveCover 保持一致（这里必然是竖屏）。
        let immersiveBackdrop = settings.immersiveCover
            && settings.playerBackground != .fullscreen
            && effectiveCoverTheme == .square

        return ZStack(alignment: .topLeading) {
            // 1. 歌词舞台常驻视图树：切歌词时从下方 200pt 顺滑上推并淡入，关闭时向下推回
            // 底部预留 52pt 给悬浮「歌词设置」按钮：滚动列表的可点区域不再与按钮重叠，
            // 杜绝滚动手势/歌词行抢走按钮点击（P1-3）。
            lyricsStage(
                settings: settings,
                isVisible: showLyrics,
                timelineActive: activeSheet == nil,
                showsOptionsButton: false
            )
                .frame(width: colW, height: max(120, lyricsH - 52))
                .offset(x: 0, y: lyricsTop + (showLyrics ? 0 : 200))
                .opacity(showLyrics ? 1.0 : 0.0)
                .allowsHitTesting(showLyrics)
                .animation(springAnim, value: showLyrics)

            // 2. 非方形主题（3D Coverflow / 平铺墙）仅在未开歌词时显示
            if !isSquareHero {
                coverStageRouter(
                    theme: effectiveCoverTheme,
                    song: song,
                    settings: settings,
                    size: bigSize,
                    isWide: false
                )
                .modifier(SurfaceContentRevealModifier(morph: morph))
                .frame(width: colW, height: bigSize + 24)
                .offset(x: 0, y: bigY - 12 - (showLyrics ? 80 : 0))
                .scaleEffect(showLyrics ? 0.84 : 1.0)
                .opacity(showLyrics ? 0.0 : 1.0)
                .allowsHitTesting(!showLyrics)
                .animation(springAnim, value: showLyrics)
            }

            // 2b. 沉浸式大封面交互热区：未切歌词时承接整块上半屏的点击切歌词、左右滑切歌与下滑收起。
            if immersiveBackdrop && !showLyrics && !controlsHiddenByImmerse {
                Color.clear
                    .frame(width: colW, height: max(180, expandedTitleY))
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(springAnim) {
                            showLyrics = true
                        }
                    }
                    .gesture(coverStageDragGesture(
                        isSquareHero: isSquareHero,
                        isImmersive: true,
                        settings: settings,
                        springAnim: springAnim
                    ))
            }

            // 3. 常驻唯一 Hero 封面（普通方图主题的单一形变封面 / 歌词态左上角缩略封面）：
            // 普通方图主题保持 Apple Music 式居中圆角卡片；开启「沉浸式封面」且未切歌词时隐藏居中方图，
            // 由背景层单一全宽 ImmersiveMorphCoverView 承接形变与全宽羽化呈现，杜绝圆角方块叠加。
            if !controlsHiddenByImmerse {
                let hideBigSquareCover = immersiveBackdrop || settings.playerBackground == .fullscreen
                let showHeroCover = showLyrics || (isSquareHero && !hideBigSquareCover)
                let heroTargetCorner = showLyrics
                    ? 12
                    : max(12, CGFloat(settings.coverCornerRadius))
                // 首帧在 surfaceRestingAnchor 上报前即用精确排版公式兜底，杜绝第 0→1 帧 69pt 纵跳。
                let estimatedStageOrigin = CGRect(
                    x: (geo.size.width - colW) / 2,
                    y: controlsHiddenByImmerse ? 0 : 69,
                    width: colW,
                    height: stageH
                )
                let resolvedStageOrigin = stageOriginInSurface.width > 1 ? stageOriginInSurface : estimatedStageOrigin
                let restingHeroRect = CGRect(
                    x: resolvedStageOrigin.minX + bigX,
                    y: resolvedStageOrigin.minY + bigY,
                    width: bigSize,
                    height: bigSize
                )

                CoverArtworkView(
                    urlString: song.artworkURL,
                    size: bigSize,
                    cornerRadius: 0,
                    showsBorder: false
                )
                .modifier(SurfaceMorphCoverModifier(
                    morph: morph,
                    restingFrame: restingHeroRect,
                    cornerRadius: heroTargetCorner,
                    fadeAtFullSize: settings.playerBackground == .fullscreen,
                    isPausedInCover: !showLyrics && !audio.isPlaying,
                    shadowOpacity: showLyrics ? 0.28 : (audio.isPlaying ? 0.36 : 0.22),
                    shadowRadius: showLyrics ? 10 : 20,
                    shadowY: showLyrics ? 6 : 12
                ))
                .scaleEffect(
                    showLyrics ? compactScale : 1.0,
                    anchor: .topLeading
                )
                .offset(
                    x: (showLyrics ? smallX : bigX) + (showLyrics ? 0 : coverDragX * 0.65),
                    y: showLyrics ? smallY : bigY
                )
                .opacity(showHeroCover ? 1.0 : 0.0)
                // 歌词态封面被 scaleEffect 缩到左上角 52pt，但 SwiftUI 的手势命中区域
                // 仍按未缩放的原始 336pt 方框计算，会盖住上半屏歌词、把点击定位吞成「退出歌词」。
                // 歌词态禁用这块大热区，改由下方独立的小缩略图热区承接退出 / 下滑手势。
                // 注意：.allowsHitTesting 必须挂在手势链最外层（.contentShape/.onTapGesture/.gesture 之后），
                // 否则外层手势仍会参与命中测试，继续拦截歌词区点击（P1-2）。
                .contentShape(Rectangle())
                .animation(springAnim, value: showLyrics)
                .onTapGesture {
                    withAnimation(springAnim) {
                        showLyrics.toggle()
                    }
                }
                .gesture(coverStageDragGesture(
                    isSquareHero: isSquareHero,
                    isImmersive: false,
                    settings: settings,
                    springAnim: springAnim
                ))
                .allowsHitTesting(showHeroCover && !showLyrics)
                .accessibilityHidden(showLyrics)
            }

            // 3b. 歌词态左上角缩略封面的独立小热区：只占 52pt，点击退出歌词、
            // 下滑收起播放页；歌词文字区（其余整块）完全交还给 ImmersiveLyricsView 定位。
            if showLyrics && !controlsHiddenByImmerse {
                Color.clear
                    .frame(width: smallSize, height: smallSize)
                    .contentShape(Rectangle())
                    .offset(x: smallX, y: smallY)
                    .onTapGesture {
                        withAnimation(springAnim) { showLyrics = false }
                    }
                    .gesture(coverStageDragGesture(
                        isSquareHero: isSquareHero,
                        isImmersive: false,
                        settings: settings,
                        springAnim: springAnim
                    ))
                    .accessibilityLabel("收起歌词")
                    .accessibilityAddTraits(.isButton)
            }

            // 4. 常驻唯一歌名 / 歌手 / 收藏行：与封面同步连续上推到缩小封面右侧！
            if !controlsHiddenByImmerse {
                HStack(spacing: 10) {
                    HStack(spacing: 0) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(song.title)
                                .font(.system(size: 22, weight: .bold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                            Text(song.artist)
                                .font(.system(size: 15))
                                .foregroundStyle(.white.opacity(0.76))
                                .lineLimit(1)
                        }
                        .scaleEffect(showLyrics ? 0.84 : 1.0, anchor: .leading)
                        Spacer(minLength: 8)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if showLyrics {
                            withAnimation(springAnim) { showLyrics = false }
                        }
                    }

                    let isFav = appState.isFavorite(song)
                    Button {
                        ClioHaptics.light()
                        withAnimation(ClioSpring.bouncy) {
                            appState.toggleFavorite(song)
                        }
                    } label: {
                        Image(systemName: isFav ? "heart.fill" : "heart")
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(isFav ? Color.red : Color.white.opacity(0.86))
                            .frame(width: 40, height: 40)
                            .background(Color.white.opacity(0.14), in: Circle())
                            .contentShape(Circle())
                    }
                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))
                    .accessibilityLabel(isFav ? "取消喜欢" : "喜欢")
                    .accessibilityIdentifier("player.favorite.button")
                }
                .frame(width: showLyrics ? max(120, colW - compactTitleX - 24) : titleW, height: titleH)
                .offset(
                    x: showLyrics ? compactTitleX : expandedTitleX,
                    y: showLyrics ? compactTitleY : expandedTitleY
                )
                .modifier(SurfaceContentRevealModifier(morph: morph))
                .animation(springAnim, value: showLyrics)
                .simultaneousGesture(headerDismissGesture)
            }

            // 5. 底部控制区固定承托（支持下滑收起）
            if !controlsHiddenByImmerse {
                VStack(spacing: 12) {
                    PlayerProgressBar(song: song, settings: settings, audio: audio, clock: audio.clock)
                    transportControls(settings: settings)
                    if settings.showVolumeControl {
                        volumeBar
                    }
                    bottomToolbar(isWide: false)
                }
                .frame(width: colW)
                .frame(maxHeight: .infinity, alignment: .bottom)
                .modifier(SurfaceContentRevealModifier(morph: morph))
            }

        }
        .frame(width: colW, height: stageH)
        // 6. 歌词设置按钮：挂到整个舞台最外层的 overlay（位于所有叠层与滚动手势之上），
        // 避免被歌词 ScrollView / 底部控制区吞掉点击（P1-3）。
        .overlay(alignment: .topTrailing) {
            if showLyrics && !controlsHiddenByImmerse {
                lyricsOptionsButton
                    .padding(.top, lyricsTop + lyricsH - 48)
                    .padding(.trailing, 20)
                    .transition(.opacity)
            }
        }
        .surfaceRestingAnchor(
            spaceName: ClioPlayerSurfaceSpace.name,
            frame: $stageOriginInSurface,
            isEnabled: true
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - 封面舞台路由（方形 / Coverflow 3D / 平铺墙）
    @ViewBuilder
    private func coverStageRouter(
        theme: CoverThemeStyle,
        song: Song,
        settings: AuraSettings,
        size: CGFloat,
        isWide: Bool
    ) -> some View {
        switch theme {
        case .square:
            coverSwipeStage(song: song, settings: settings, size: size, isWide: isWide)
        case .coverflow:
            coverflowStage(size: size)
        case .tiled:
            tiledWallStage()
        }
    }

    // MARK: - 3D Coverflow 封面舞台（零闪烁连续物理弹簧翻页 + 稳定曲目 ID + 镜面倒影 + 纵向直通下滑收起）
    private func coverflowStage(size: CGFloat) -> some View {
        CoverflowCarouselView(
            queue: appState.queue.isEmpty ? [song] : appState.queue,
            currentIndex: appState.queue.isEmpty ? 0 : max(0, min(appState.currentIndex, appState.queue.count - 1)),
            size: size,
            cornerRadius: CGFloat(appState.settings.coverCornerRadius),
            onSelectIndex: { targetIdx in
                if targetIdx != appState.currentIndex {
                    appState.playAt(index: targetIdx)
                }
            },
            onTapCurrent: {
                withAnimation(.spring(response: 0.44, dampingFraction: 0.86)) { showLyrics = true }
            },
            onDismissChanged: { _ in },
            onDismissEnded: { _ in }
        )
    }

    // MARK: - 平铺封面墙舞台
    private func tiledWallStage() -> some View {
        let items = appState.queue.isEmpty ? [song] : Array(appState.queue.prefix(18))
        return ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 94), spacing: 10)], spacing: 10) {
                ForEach(Array(items.enumerated()), id: \.element.id) { idx, item in
                    let isCurrent = idx == appState.currentIndex || (appState.queue.isEmpty && item.id == song.id)
                    Button {
                        appState.playAt(index: idx)
                    } label: {
                        CoverArtworkView(urlString: item.artworkURL, size: 96, cornerRadius: 16)
                            .overlay {
                                if isCurrent {
                                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                                        .strokeBorder(Color.white, lineWidth: 2.5)
                                }
                            }
                            .scaleEffect(isCurrent ? 1.04 : 0.96)
                            .animation(ClioSpring.snappy, value: appState.currentIndex)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 10)
        }
    }

    // MARK: - 顶部栏（横竖屏均保留下拉手势条，随时可下滑收起播放页）
    private func topBar(song: Song, settings: AuraSettings, isWide: Bool, onLightCover: Bool) -> some View {
        // 白底封面下白色按钮会完全融进背景：按封面亮度统一切换前景色，
        // 深色封面保持原白色样式，浅色封面改用深色前景 + 淡黑玻璃底。
        let primaryInk = onLightCover ? Color.black.opacity(0.82) : Color.white.opacity(0.90)
        let secondaryInk = onLightCover ? Color.black.opacity(0.74) : Color.white.opacity(0.86)
        let tertiaryInk = onLightCover ? Color.black.opacity(0.60) : Color.white.opacity(0.75)
        let chromeFill = onLightCover ? Color.black.opacity(0.08) : Color.white.opacity(0.12)
        let pillFill = onLightCover ? Color.black.opacity(0.08) : Color.white.opacity(0.14)
        let grabberFill = onLightCover ? Color.black.opacity(0.26) : Color.white.opacity(0.38)

        return VStack(spacing: isWide ? 4 : 8) {
            Capsule()
                .fill(grabberFill)
                .frame(width: 40, height: 5)
                .padding(.top, isWide ? 6 : 10)

            HStack {
                Button {
                    triggerSafeDismiss()
                } label: {
                    Image(systemName: "chevron.down")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(primaryInk)
                        .frame(width: 38, height: 38)
                        .background(chromeFill, in: Circle())
                }
                .buttonStyle(ClioPressScaleButtonStyle())

                Spacer()

                HStack(spacing: 6) {
                    Text(song.provider.displayName)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(secondaryInk)
                    if abs(settings.playbackSpeed - 1.0) > 0.01 {
                        Text(String(format: "· %.2gx", settings.playbackSpeed))
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(tertiaryInk)
                    }
                    SleepTimerTopPill(sleepTimer: appState.sleepTimer, onLightCover: onLightCover)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(pillFill, in: Capsule())

                Spacer()

                Button {
                    activeSheet = .actions
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(primaryInk)
                        .frame(width: 38, height: 38)
                        .background(chromeFill, in: Circle())
                }
                .buttonStyle(ClioPressScaleButtonStyle())
            }
            .padding(.horizontal, 22)
        }
        .frame(height: isWide ? 54 : 61, alignment: .top)
    }

    // MARK: - 方形封面连续轮播舞台（零闪烁物理弹簧滑切 + 预加载邻曲封面 + 纵向直通下滑收起）
    private func coverSwipeStage(song: Song, settings: AuraSettings, size: CGFloat, isWide: Bool) -> some View {
        let queue = appState.queue.isEmpty ? [song] : appState.queue
        let curIdx = appState.queue.isEmpty ? 0 : max(0, min(appState.currentIndex, queue.count - 1))
        return SquareCoverCarouselView(
            queue: queue,
            currentIndex: curIdx,
            size: size,
            cornerRadius: CGFloat(settings.coverCornerRadius),
            isPlaying: audio.isPlaying,
            swipeEnabled: settings.swipeCoverToSwitch,
            isWide: isWide,
            onSelectIndex: { targetIdx in
                if targetIdx != appState.currentIndex {
                    appState.playAt(index: targetIdx)
                }
            },
            onTapCurrent: {
                if !isWide {
                    withAnimation(.spring(response: 0.44, dampingFraction: 0.86)) { showLyrics = true }
                }
            },
            onDismissChanged: { _ in },
            onDismissEnded: { _ in }
        )
    }

    private func coverTransition(for anim: CoverAnimationStyle) -> AnyTransition {
        switch anim {
        case .default:
            return .opacity
        case .card, .cover:
            return .asymmetric(
                insertion: .move(edge: .trailing).combined(with: .opacity),
                removal: .move(edge: .leading).combined(with: .opacity)
            )
        case .blur:
            return .opacity.combined(with: .scale(scale: 0.90))
        case .page, .horizontalFlip:
            return .asymmetric(
                insertion: .scale(scale: 0.85, anchor: .leading).combined(with: .opacity),
                removal: .scale(scale: 0.85, anchor: .trailing).combined(with: .opacity)
            )
        case .stack:
            return .asymmetric(
                insertion: .scale(scale: 0.88).combined(with: .opacity),
                removal: .move(edge: .top).combined(with: .opacity)
            )
        case .verticalFlip:
            return .asymmetric(
                insertion: .move(edge: .bottom).combined(with: .opacity),
                removal: .move(edge: .top).combined(with: .opacity)
            )
        }
    }

    // MARK: - 逐字歌词舞台 + 右下角悬浮玻璃歌词选项菜单
    private func lyricsStage(
        settings: AuraSettings,
        isVisible: Bool,
        timelineActive: Bool = true,
        showsOptionsButton: Bool = true
    ) -> some View {
        ZStack(alignment: .bottomTrailing) {
            ImmersiveLyricsView(
                lyrics: appState.lyrics,
                clock: audio.clock,
                lyricOffsetMs: lyricOffsetMs,
                isPlaying: audio.isPlaying,
                isVisible: isVisible,
                timelineActive: timelineActive,
                liveTimeMs: { max(0, audio.livePlaybackTimeMs() + lyricOffsetMs) },
                immersiveBlur: settings.immersiveLyrics,
                showTranslation: settings.showLyricTranslation,
                baseFontSize: settings.lyricFontSize,
                translationScale: settings.lyricTranslationScale,
                lyricTheme: settings.lyricTheme,
                onSeek: { ms in
                    audio.seek(toMs: ms)
                    scheduleAutoImmerse()
                },
                onCopy: { text in
                    UIPasteboard.general.string = text
                    copiedLyricTip = text
                }
            )

            if showsOptionsButton && !controlsHiddenByImmerse {
                lyricsOptionsButton
                    .padding(.trailing, 20)
                    .padding(.bottom, 10)
                    .transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// 歌词设置按钮。竖屏时悬浮在歌词舞台右下角，歌词滚动列表底部已预留避让空间（P1-3）。
    private var lyricsOptionsButton: some View {
        Button {
            activeSheet = .lyricsOptions
        } label: {
            Image(systemName: "slider.horizontal.3")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.white.opacity(0.92))
                .frame(width: 38, height: 38)
                .background(Color.white.opacity(0.16), in: Circle())
                .overlay(Circle().strokeBorder(Color.white.opacity(0.38), lineWidth: 0.7))
                .contentShape(Circle())
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.92))
        .accessibilityLabel("歌词设置")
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
                    .foregroundStyle(.white.opacity(0.78))
                    .lineLimit(1)
            }
            Spacer()
            Button {
                ClioHaptics.light()
                withAnimation(ClioSpring.bouncy) {
                    appState.toggleFavorite(song)
                }
            } label: {
                let isFav = appState.isFavorite(song)
                Image(systemName: isFav ? "heart.fill" : "heart")
                    .font(.title2)
                    .foregroundStyle(isFav ? Color(red: 1.0, green: 0.32, blue: 0.42) : .white.opacity(0.86))
                    .frame(width: 40, height: 40)
                    .background(Color.white.opacity(0.14), in: Circle())
                    .contentShape(Circle())
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.85))
            .accessibilityLabel(appState.isFavorite(song) ? "取消喜欢" : "喜欢")
            .accessibilityIdentifier("player.favorite.button")
        }
        .padding(.horizontal, 26)
    }

    // MARK: - 炫光进度条（独立订阅 20Hz clock，父视图树不受高频进度影响）
    private struct PlayerProgressBar: View {
        let song: Song
        let settings: AuraSettings
        @ObservedObject var audio: AudioPlayerManager
        @ObservedObject var clock: PlaybackClock
        @EnvironmentObject var appState: AppState
        @State private var isScrubbing = false
        @State private var scrubTimeMs: Double = 0

        var body: some View {
            let totalMs = max(1.0, Double(max(audio.durationMs, song.durationMs)))
            let currentMs = isScrubbing ? scrubTimeMs : Double(clock.timeMs)
            let ratio = max(0, min(1, currentMs / totalMs))
            let glowStyle = settings.glowProgressStyle

            VStack(spacing: 8) {
                GeometryReader { geo in
                    let baseHeight: CGFloat = glowStyle == .one ? 8 : (settings.interfaceStyle == .material ? 7 : 5)
                    let barHeight: CGFloat = isScrubbing ? baseHeight + 4 : baseHeight
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(Color.white.opacity(0.22))
                            .frame(height: barHeight)

                        Capsule()
                            .fill(glowStyle == .one ? appState.effectiveAccentColor : Color.white.opacity(0.95))
                            .frame(width: max(barHeight, geo.size.width * ratio), height: barHeight)
                            .shadow(
                                color: glowStyle == .off ? .clear : (glowStyle == .one ? appState.effectiveAccentColor.opacity(0.85) : Color.white.opacity(0.75)),
                                radius: glowStyle == .off ? 0 : (isScrubbing ? 12 : 7)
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
                    Text(Self.formatMs(Int64(currentMs)))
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
                                        Text(q.parenthesizedTitle)
                                        if q == audio.activeQuality {
                                            Image(systemName: "checkmark")
                                        }
                                    }
                                }
                            }
                        } label: {
                            let sourcePrefix = appState.activeSourceLabel.isEmpty ? "" : "\(appState.activeSourceLabel) · "
                            Text(appState.isResolvingStream ? "解析音源中…" : "\(sourcePrefix)\(audio.activeQuality.badgeText)")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white.opacity(0.94))
                                .padding(.horizontal, 11)
                                .padding(.vertical, 3)
                                .background(Color.white.opacity(0.16), in: Capsule())
                        }
                    }
                    Spacer()
                    Text(Self.formatMs(Int64(totalMs)))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.75))
                }
            }
            .padding(.horizontal, 26)
        }

        private static func formatMs(_ ms: Int64) -> String {
            let total = max(0, Int(ms / 1000))
            return String(format: "%d:%02d", total / 60, total % 60)
        }
    }

    // MARK: - 主播放控制区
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
                Group {
                    if appState.isResolvingStream {
                        ProgressView()
                            .tint(.white)
                            .scaleEffect(1.15)
                    } else if #available(iOS 17.0, *) {
                        Image(systemName: audio.isPlaying ? "pause.fill" : "play.fill")
                            .contentTransition(.symbolEffect(.replace))
                    } else {
                        Image(systemName: audio.isPlaying ? "pause.fill" : "play.fill")
                    }
                }
                .font(.system(size: 32, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: isMaterial ? 76 : 68, height: 68)
                .background(
                    RoundedRectangle(cornerRadius: playCorner, style: .continuous)
                        .fill(Color.white.opacity(isMaterial ? 0.24 : 0.18))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: playCorner, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.30), lineWidth: 0.7)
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
        .contentShape(Rectangle())
        .simultaneousGesture(headerDismissGesture)
    }

    // MARK: - 可选音量滑块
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

    // MARK: - 底部工具栏
    private func bottomToolbar(isWide: Bool) -> some View {
        HStack {
            if !isWide {
                Button {
                    withAnimation(.spring(response: 0.44, dampingFraction: 0.86)) { showLyrics.toggle() }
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

            AirPlayRoutePickerButton()
                .frame(width: 44, height: 44)

            Spacer()

            Button {
                activeSheet = .queue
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
        .contentShape(Rectangle())
        .simultaneousGesture(headerDismissGesture)
    }

    // MARK: - 播放队列弹窗（1:1 大圆角深色磨砂）
    private var queueSheet: some View {
        ClioSheetContainer(
            title: "播放队列",
            subtitle: "共 \(appState.queue.count) 首曲目",
            headerTrailing: {
                HStack(spacing: 8) {
                    Button {
                        ClioHaptics.light()
                        appState.repeatMode.cycle()
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: appState.repeatMode.iconName)
                                .font(.system(size: 12, weight: .semibold))
                            Text(appState.repeatMode.title)
                                .font(.system(size: 12, weight: .semibold))
                        }
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(Capsule().fill(Color.white.opacity(0.10)))
                    }
                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.92))

                    if !appState.queue.isEmpty {
                        Button {
                            ClioHaptics.medium()
                            appState.clearQueue()
                            activeSheet = nil
                        } label: {
                            Image(systemName: "trash")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(.red.opacity(0.9))
                                .frame(width: 32, height: 32)
                                .background(Circle().fill(Color.red.opacity(0.14)))
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                    }
                }
            }
        ) {
            if appState.queue.isEmpty {
                VStack(spacing: 12) {
                    Spacer()
                    Image(systemName: "music.note.list")
                        .font(.system(size: 36))
                        .foregroundStyle(.secondary)
                    Text("播放队列为空")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                }
            } else {
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(Array(appState.queue.enumerated()), id: \.offset) { idx, item in
                            let isCurrent = idx == appState.currentIndex
                            let queueAccent = appState.readableAccentColor(for: .dark)
                            HStack(spacing: 12) {
                                Button {
                                    ClioHaptics.light()
                                    appState.playAt(index: idx)
                                    activeSheet = nil
                                } label: {
                                    HStack(spacing: 12) {
                                        CoverArtworkView(urlString: item.artworkURL, size: 46, cornerRadius: 12)
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(item.title)
                                                .font(.system(size: 15, weight: isCurrent ? .bold : .medium))
                                                .foregroundStyle(isCurrent ? queueAccent : .primary)
                                                .lineLimit(1)
                                            Text([item.artist, item.album].filter { !$0.isEmpty }.joined(separator: " · "))
                                                .font(.system(size: 12))
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                        Spacer(minLength: 4)
                                        if isCurrent {
                                            Image(systemName: "waveform")
                                                .font(.system(size: 14, weight: .semibold))
                                                .foregroundStyle(queueAccent)
                                        }
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Button {
                                    ClioHaptics.light()
                                    appState.removeFromQueue(at: idx)
                                } label: {
                                    Image(systemName: "xmark")
                                        .font(.system(size: 11, weight: .bold))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 28, height: 28)
                                        .background(Circle().fill(Color.white.opacity(0.08)))
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .background(
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .fill(isCurrent ? queueAccent.opacity(0.16) : Color.white.opacity(0.06))
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .strokeBorder(isCurrent ? queueAccent.opacity(0.35) : Color.white.opacity(0.08), lineWidth: 0.6)
                            )
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 24)
                }
            }
        }
        .clioSheetPresentation(detents: [.medium, .large], preferDark: true)
    }

    @ViewBuilder
    private func playerBackgroundView(
        song: Song,
        style: PlayerBackgroundStyle,
        lyricTheme: LyricThemeStyle,
        showLyrics: Bool,
        blurAmount: Double,
        backgroundPaused: Bool = false
    ) -> some View {
        ZStack {
            switch style {
            case .fluid:
                FluidArtworkBackground(
                    artworkURL: song.artworkURL,
                    blurScale: blurAmount,
                    showArtworkBlurBase: false,
                    isPaused: !audio.isPlaying || backgroundPaused
                )
            case .fluidBlur:
                FluidArtworkBackground(
                    artworkURL: song.artworkURL,
                    blurScale: blurAmount,
                    showArtworkBlurBase: true,
                    isPaused: !audio.isPlaying || backgroundPaused
                )
            case .blur:
                ZStack {
                    Color(red: 0.06, green: 0.07, blue: 0.10)
                    if !song.artworkURL.isEmpty {
                        ClioBlurredImageView(
                            urlString: song.artworkURL,
                            blurRadius: 18 * max(0.4, blurAmount),
                            saturation: 1.30
                        )
                        .scaleEffect(1.18)
                        .opacity(0.86)
                    }
                    LinearGradient(
                        colors: [
                            Color.black.opacity(0.20),
                            Color.black.opacity(0.32),
                            Color.black.opacity(0.52)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
                .ignoresSafeArea()
            case .fullscreen:
                GeometryReader { bgGeo in
                    ZStack {
                        Color(red: 0.06, green: 0.07, blue: 0.10)
                        if !song.artworkURL.isEmpty {
                            ClioRemoteImage(urlString: song.artworkURL, contentMode: .fill, tier: .hero) {
                                Color.clear
                            }
                            .frame(width: bgGeo.size.width, height: bgGeo.size.height)
                            .scaleEffect(1.02)
                            .saturation(1.06)
                            .opacity(showLyrics ? 0.0 : 0.96)
                            .clipped()

                            // 切到歌词态时直接淡入预渲染模糊层，避免全屏大图实时 .blur(radius: 26) 掉帧。
                            if showLyrics {
                                ClioBlurredImageView(
                                    urlString: song.artworkURL,
                                    blurRadius: 12 * max(0.4, blurAmount),
                                    saturation: 1.08
                                )
                                .frame(width: bgGeo.size.width, height: bgGeo.size.height)
                                .scaleEffect(1.10)
                                .opacity(0.94)
                                .transition(.opacity)
                            }
                        }
                        LinearGradient(
                            colors: [
                                Color.black.opacity(0.32),
                                Color.black.opacity(0.42),
                                Color.black.opacity(0.64)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    }
                    .frame(width: bgGeo.size.width, height: bgGeo.size.height)
                    .clipped()
                    .animation(.easeInOut(duration: 0.30), value: showLyrics)
                }
                .ignoresSafeArea()
            case .solid:
                LinearGradient(
                    colors: [
                        appState.effectiveAccentColor.opacity(0.45),
                        Color(red: 0.06, green: 0.07, blue: 0.10)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea()
            case .material:
                LinearGradient(
                    colors: [
                        appState.effectiveAccentColor.opacity(0.32),
                        Color(red: 0.12, green: 0.14, blue: 0.22)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                .ignoresSafeArea()
            case .one:
                Color(red: 0.06, green: 0.06, blue: 0.08)
                    .ignoresSafeArea()
            }

            if showLyrics && lyricTheme != .blur {
                ClioLyricThemeBackdrop(theme: lyricTheme, isPlaying: audio.isPlaying && !backgroundPaused)
                    .allowsHitTesting(false)
            }
        }
    }

}

private extension LyricThemeStyle {
    var highlightColor: Color {
        LyricThemeSpec.spec(for: self).accent
    }
}

/// 3D 东京歌词主题底部城市天际线轮廓
struct TokyoSkylineSilhouette: View {
    var body: some View {
        GeometryReader { geo in
            VStack {
                Spacer()
                Canvas { ctx, size in
                    let heights: [CGFloat] = [55, 95, 70, 140, 82, 118, 65, 165, 90, 112, 74, 130, 62]
                    let w = size.width / CGFloat(heights.count)
                    for (i, h) in heights.enumerated() {
                        let rect = CGRect(x: CGFloat(i) * w + 2, y: size.height - h, width: w - 4, height: h)
                        ctx.fill(Path(rect), with: .color(Color.black.opacity(0.42)))
                    }
                }
                .frame(height: min(190, geo.size.height * 0.28))
            }
        }
        .ignoresSafeArea()
    }
}

/// 顶部状态胶囊内的独立定时关闭叶子视图（避免每秒倒计时触发整个播放页重绘）。
private struct SleepTimerTopPill: View {
    @ObservedObject var sleepTimer: SleepTimerState
    var onLightCover: Bool = false

    var body: some View {
        if sleepTimer.remainingSeconds > 0 {
            Text("· \(sleepTimer.remainingSeconds / 60)m")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(onLightCover ? Color.black.opacity(0.60) : Color.white.opacity(0.75))
        }
    }
}

/// 播放操作菜单内的独立定时关闭行（隔离每秒倒计时刷新）。
private struct PlayerActionsSleepRow: View {
    @ObservedObject var sleepTimer: SleepTimerState
    let accent: Color
    let onSelectMinutes: (Int) -> Void

    var body: some View {
        Menu {
            Button("取消定时关闭") { onSelectMinutes(0) }
            ForEach([5, 10, 15, 30, 45, 60, 90, 120], id: \.self) { m in
                Button("\(m) 分钟") {
                    ClioHaptics.light()
                    onSelectMinutes(m)
                }
            }
        } label: {
            let sleepText: String = {
                if sleepTimer.remainingSeconds > 0 {
                    let m = sleepTimer.remainingSeconds / 60
                    let s = sleepTimer.remainingSeconds % 60
                    return String(format: "%d:%02d", m, s)
                }
                return "未开启"
            }()
            ClioSheetActionRow(
                icon: "timer",
                title: "定时关闭",
                tint: accent,
                showChevron: true,
                trailing: {
                    ClioValuePill(
                        text: sleepText,
                        tint: sleepTimer.remainingSeconds > 0 ? accent : .secondary
                    )
                }
            )
        }
        .buttonStyle(.plain)
    }
}

/// 星海闪烁背景粒子（24fps 节流）
struct StarfieldOverlay: View {
    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 24.0)) { timeline in
            Canvas { ctx, size in
                let t = timeline.date.timeIntervalSinceReferenceDate
                for i in 0..<38 {
                    let seed = Double(i) * 2.319
                    let x = (seed.truncatingRemainder(dividingBy: 1.0)) * size.width
                    let y = ((seed * 1.7).truncatingRemainder(dividingBy: 1.0)) * size.height
                    let alpha = 0.2 + 0.55 * abs(sin(t * 1.3 + seed * 5.0))
                    ctx.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 2.2, height: 2.2)), with: .color(.white.opacity(alpha)))
                }
            }
        }
        .ignoresSafeArea()
    }
}

struct AirPlayRoutePickerButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.tintColor = UIColor.white.withAlphaComponent(0.84)
        picker.activeTintColor = UIColor.white
        picker.prioritizesVideoDevices = false
        return picker
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

/// 30fps 降雪 / 降雨粒子特效层（降低 ProMotion 设备全屏 Canvas 过绘开销）
struct WeatherParticleOverlay: View {
    let effect: PlayerEffectStyle
    var isPaused: Bool = false

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: isPaused)) { timeline in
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

// MARK: - 歌词分享海报弹窗（大圆角磨砂样式）
struct LyricShareSheet: View {
    @Environment(\.dismiss) private var dismiss
    let song: Song
    let lyrics: [LyricLine]
    let accent: Color
    @State private var selectedIds = Set<UUID>()
    @State private var copiedTip = false

    var body: some View {
        let readableAccent = accent.clioReadableForeground(in: .dark)
        let onAccent = accent.clioOnFilledColor(in: .dark)
        return ClioSheetContainer(
            title: "歌词分享卡片",
            subtitle: selectedIds.isEmpty ? "选择最多 6 行歌词生成卡片" : "已选择 \(selectedIds.count) / 6 行",
            headerTrailing: {
                Button {
                    let picked = lyrics.filter { selectedIds.contains($0.id) }.map(\.text).joined(separator: "\n")
                    UIPasteboard.general.string = "\(picked)\n—— \(song.title) · \(song.artist)"
                    ClioHaptics.medium()
                    withAnimation { copiedTip = true }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
                        withAnimation { copiedTip = false }
                    }
                } label: {
                    Text(copiedTip ? "已复制" : "复制文案")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(selectedIds.isEmpty ? Color.white.opacity(0.9) : onAccent)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(
                            Capsule().fill(selectedIds.isEmpty ? Color.white.opacity(0.14) : accent)
                        )
                        .overlay(
                            Capsule().strokeBorder(
                                selectedIds.isEmpty ? Color.clear : accent.clioFilledBorderColor(in: .dark),
                                lineWidth: 0.8
                            )
                        )
                }
                .disabled(selectedIds.isEmpty)
            }
        ) {
            VStack(spacing: 14) {
                // 实时海报卡片预览
                VStack(alignment: .leading, spacing: 12) {
                    HStack(spacing: 12) {
                        CoverArtworkView(urlString: song.artworkURL, size: 50, cornerRadius: 14)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(song.title).font(.headline).foregroundStyle(.white).lineLimit(1)
                            Text(song.artist).font(.caption).foregroundStyle(.white.opacity(0.8)).lineLimit(1)
                        }
                        Spacer()
                    }
                    Divider().overlay(Color.white.opacity(0.2))
                    let picked = lyrics.filter { selectedIds.contains($0.id) }
                    if picked.isEmpty {
                        Text("点击下方歌词行以添加到海报卡片")
                            .font(.subheadline)
                            .foregroundStyle(.white.opacity(0.75))
                    } else {
                        ForEach(picked.prefix(6)) { line in
                            Text(line.text)
                                .font(.body.weight(.semibold))
                                .foregroundStyle(.white)
                        }
                    }
                }
                .padding(18)
                .background(
                    LinearGradient(
                        colors: [accent.opacity(0.88), Color(red: 0.12, green: 0.14, blue: 0.22)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    in: RoundedRectangle(cornerRadius: 24, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.22), lineWidth: 0.8)
                )
                .padding(.horizontal, 16)

                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(lyrics.enumerated()), id: \.element.id) { idx, line in
                            if idx > 0 { ClioSheetDivider() }
                            let checked = selectedIds.contains(line.id)
                            Button {
                                ClioHaptics.light()
                                if checked { selectedIds.remove(line.id) }
                                else if selectedIds.count < 6 { selectedIds.insert(line.id) }
                            } label: {
                                HStack(spacing: 12) {
                                    Text(line.text)
                                        .font(.system(size: 14, weight: checked ? .semibold : .regular))
                                        .foregroundStyle(checked ? .primary : .secondary)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    Image(systemName: checked ? "checkmark.circle.fill" : "circle")
                                        .font(.system(size: 18))
                                        .foregroundStyle(checked ? readableAccent : .secondary)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .background(
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .fill(Color.white.opacity(0.08))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.12), lineWidth: 0.6)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .padding(.horizontal, 16)
                    .padding(.bottom, 24)
                }
            }
        }
        .clioSheetPresentation(detents: [.large], preferDark: true)
    }
}

private struct CollectionSheetTarget: Identifiable {
    let id = UUID()
    let title: String
    let subtitle: String
    let songs: [Song]
}

// MARK: - 播放器更多操作表单（1:1 复刻 Android PlayerActionsSheet.kt）
struct PlayerActionsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.clioLandscapeWide) private var isLandscapeWide
    let song: Song
    @ObservedObject var audio: AudioPlayerManager
    var onOpenLyricShare: (() -> Void)? = nil

    @State private var showPlaylistPicker = false
    @State private var showAudioInfo = false
    @State private var showTagEditor = false
    @State private var showComments = false
    @State private var switchingSource = false
    @State private var collectionTarget: CollectionSheetTarget?
    @State private var toastText: String?
    @State private var showDeleteConfirm = false

    private var parsedArtists: [String] {
        song.artist
            .components(separatedBy: CharacterSet(charactersIn: "/、,&"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    private var activeBadgeText: String {
        let source = appState.activeSourceLabel.isEmpty ? "" : "\(appState.activeSourceLabel) · "
        return "\(source)\(audio.activeQuality.badgeText)"
    }

    var body: some View {
        // 更多菜单固定深色磨砂弹窗：按深色背景推导可读主题前景色，保留用户主题色作为按钮填充。
        let accent = appState.readableAccentColor(for: .dark)

        ClioSheetContainer(title: nil, showCloseButton: true) {
            ScrollView {
                Group {
                    if isLandscapeWide {
                        // 横屏 / 宽屏：左右双列，压缩纵向滚动距离。
                        HStack(alignment: .top, spacing: 14) {
                            VStack(spacing: 14) {
                                headerSection(accent: accent)
                                quickActionsSection(accent: accent)
                                toastSection(accent: accent)
                                sourceSection(accent: accent)
                                communitySection(accent: accent)
                            }
                            .frame(maxWidth: .infinity, alignment: .top)

                            VStack(spacing: 14) {
                                playbackSection(accent: accent)
                                detailsSection(accent: accent)
                                destructiveSection(accent: accent)
                            }
                            .frame(maxWidth: .infinity, alignment: .top)
                        }
                    } else {
                        VStack(spacing: 14) {
                            headerSection(accent: accent)
                            quickActionsSection(accent: accent)
                            toastSection(accent: accent)
                            sourceSection(accent: accent)
                            communitySection(accent: accent)
                            playbackSection(accent: accent)
                            detailsSection(accent: accent)
                            destructiveSection(accent: accent)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 28)
            }
        }
        .clioSheetPresentation(detents: [.large], preferDark: true)
        .sheet(isPresented: $showPlaylistPicker) {
            AddToPlaylistSheet(song: song)
                .environmentObject(appState)
        }
        .sheet(isPresented: $showTagEditor) {
            TagEditorSheet(song: song)
                .environmentObject(appState)
        }
        .sheet(isPresented: $showAudioInfo) {
            AudioInfoSheet(song: song, audio: audio)
                .environmentObject(appState)
        }
        .sheet(isPresented: $showComments) {
            SongCommentsSheet(song: song)
                .environmentObject(appState)
        }
        .sheet(item: $collectionTarget) { target in
            NavigationStack {
                SongCollectionDetailView(
                    title: target.title,
                    subtitle: target.subtitle,
                    songs: target.songs
                )
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("关闭") { collectionTarget = nil }
                    }
                }
            }
            .environmentObject(appState)
            .clioSheetPresentation(detents: [.large], preferDark: true)
        }
        .confirmationDialog(
            "删除本地文件？",
            isPresented: $showDeleteConfirm,
            titleVisibility: .visible
        ) {
            Button("删除", role: .destructive) {
                ClioHaptics.medium()
                appState.deleteLocalSong(song)
                dismiss()
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("将从本地音乐库与设备存储中永久删除「\(song.title)」，此操作无法撤销。")
        }
    }

    // MARK: - 弹窗分区（竖屏单列 / 横屏双列复用）

    @ViewBuilder
    private func headerSection(accent: Color) -> some View {
        // 1. 歌曲大圆角头部卡片（含封面 + 红心收藏）
        ClioSheetSongHeader(song: song, badgeText: activeBadgeText)
    }

    @ViewBuilder
    private func quickActionsSection(accent: Color) -> some View {
        // 2. 快捷操作：竖屏保持原 4 格单行；横屏双列时改为 2×2，避免每格过窄。
        if isLandscapeWide {
            Grid(horizontalSpacing: 10, verticalSpacing: 10) {
                GridRow {
                    favoriteTile
                    playlistTile(accent: accent)
                }
                GridRow {
                    shareTile(accent: accent)
                    copyTile(accent: accent)
                }
            }
        } else {
            HStack(spacing: 10) {
                favoriteTile
                playlistTile(accent: accent)
                shareTile(accent: accent)
                copyTile(accent: accent)
            }
        }
    }

    private var favoriteTile: some View {
        let isFav = appState.isFavorite(song)
        return ClioQuickActionTile(
            icon: isFav ? "heart.fill" : "heart",
            title: isFav ? "已喜欢" : "喜欢",
            isActive: isFav,
            activeColor: .red
        ) {
            ClioHaptics.light()
            appState.toggleFavorite(song)
        }
    }

    private func playlistTile(accent: Color) -> some View {
        ClioQuickActionTile(
            icon: "plus.rectangle.on.folder",
            title: "收藏歌单",
            activeColor: accent
        ) {
            showPlaylistPicker = true
        }
    }

    private func shareTile(accent: Color) -> some View {
        ClioQuickActionTile(
            icon: "quote.bubble",
            title: "分享歌词",
            activeColor: accent
        ) {
            onOpenLyricShare?()
        }
    }

    private func copyTile(accent: Color) -> some View {
        ClioQuickActionTile(
            icon: "doc.on.doc",
            title: "复制信息",
            activeColor: accent
        ) {
            UIPasteboard.general.string = "\(song.title) - \(song.artist)"
            ClioHaptics.light()
            showToast("已复制：\(song.title) - \(song.artist)")
        }
    }

    @ViewBuilder
    private func communitySection(accent: Color) -> some View {
        // 歌曲评论入口（P1-7）：只读热门 + 最新评论，按网易云接口分页。
        ClioSheetCardGroup(title: "社区") {
            ClioSheetActionRow(
                icon: "text.bubble",
                title: "歌曲评论",
                subtitle: "查看网易云热门评论与最新评论",
                tint: accent,
                showChevron: true,
                action: { showComments = true }
            )
        }
    }

    @ViewBuilder
    private func toastSection(accent: Color) -> some View {
        if let toastText {
            Text(toastText)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(accent)
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .background(accent.opacity(0.16), in: Capsule())
                .transition(.opacity.combined(with: .scale(scale: 0.94)))
        }
    }

    @ViewBuilder
    private func sourceSection(accent: Color) -> some View {
        // 3. 音源、下载与音质
        if !song.isLocal {
            let isDownloading = appState.downloadingSongIds.contains(song.id)
            let downloaded = appState.isSongDownloaded(song)
            ClioSheetCardGroup(title: "音源与下载") {
                Menu {
                    ForEach([StreamQuality.standard, .higher, .exhigh, .lossless, .hires]) { q in
                        Button(q.menuTitle) {
                            ClioHaptics.medium()
                            showToast("开始下载（\(q.displayName)）…")
                            Task {
                                let res = await appState.downloadSong(song, quality: q)
                                showToast(res.message)
                            }
                        }
                    }
                } label: {
                    ClioSheetActionRow(
                        icon: downloaded ? "checkmark.circle" : "arrow.down.circle",
                        title: isDownloading ? "正在下载…" : (downloaded ? "重新下载到本地" : "下载歌曲到本地"),
                        subtitle: downloaded ? "已保存到本地音乐库，可离线播放" : "选择音质下载至「本地」与系统「文件」",
                        tint: accent,
                        showChevron: !isDownloading,
                        trailing: {
                            if isDownloading {
                                ProgressView().controlSize(.small)
                            } else if downloaded {
                                ClioValuePill(text: "已下载", tint: .green)
                            }
                        }
                    )
                }
                .buttonStyle(.plain)
                .disabled(isDownloading)

                ClioSheetDivider()

                Menu {
                    ForEach(StreamQuality.allCases) { q in
                        Button {
                            ClioHaptics.light()
                            appState.switchQuality(q)
                            showToast("已切换音质：\(q.displayName)")
                        } label: {
                            if appState.preferredQuality == q {
                                Label(q.menuTitle, systemImage: "checkmark")
                            } else {
                                Text(q.menuTitle)
                            }
                        }
                    }
                } label: {
                    ClioSheetActionRow(
                        icon: "hifispeaker.2",
                        title: "选择音质",
                        subtitle: activeBadgeText,
                        tint: accent,
                        showChevron: true,
                        trailing: {
                            ClioValuePill(text: appState.preferredQuality.displayName, tint: accent)
                        }
                    )
                }
                .buttonStyle(.plain)

                ClioSheetDivider()

                ClioSheetActionRow(
                    icon: "arrow.triangle.swap",
                    title: "智能换源",
                    subtitle: "在已配置平台中匹配同名、同歌手版本",
                    tint: accent
                ) {
                    if switchingSource {
                        ProgressView().controlSize(.small)
                    } else {
                        Image(systemName: "chevron.right")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.tertiary)
                    }
                } action: {
                    guard !switchingSource else { return }
                    switchingSource = true
                    Task {
                        let ok = await appState.smartSwitchSource(for: song)
                        switchingSource = false
                        if ok {
                            showToast("已切换到可用音源")
                        } else {
                            showToast("未找到其他平台可用音源")
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func playbackSection(accent: Color) -> some View {
        // 4. 播放控制
        ClioSheetCardGroup(title: "播放控制") {
            Menu {
                ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0], id: \.self) { spd in
                    Button {
                        ClioHaptics.light()
                        appState.updateSettings { $0.playbackSpeed = spd }
                    } label: {
                        let label = String(format: "%.2g×", spd)
                        if abs(appState.settings.playbackSpeed - spd) < 0.01 {
                            Label(label, systemImage: "checkmark")
                        } else {
                            Text(label)
                        }
                    }
                }
            } label: {
                ClioSheetActionRow(
                    icon: "gauge.with.needle",
                    title: "倍速播放",
                    tint: accent,
                    showChevron: true,
                    trailing: {
                        ClioValuePill(text: String(format: "%.2g×", appState.settings.playbackSpeed), tint: accent)
                    }
                )
            }
            .buttonStyle(.plain)

            ClioSheetDivider()

            PlayerActionsSleepRow(
                sleepTimer: appState.sleepTimer,
                accent: accent,
                onSelectMinutes: { m in appState.setSleepTimer(minutes: m) }
            )

            ClioSheetDivider()

            Menu {
                ForEach(EqPreset.allCases) { preset in
                    Button {
                        ClioHaptics.light()
                        appState.updateSettings { $0.eqPreset = preset }
                    } label: {
                        if appState.settings.eqPreset == preset {
                            Label(preset.rawValue, systemImage: "checkmark")
                        } else {
                            Text(preset.rawValue)
                        }
                    }
                }
            } label: {
                ClioSheetActionRow(
                    icon: "slider.vertical.3",
                    title: "音效预设",
                    tint: accent,
                    showChevron: true,
                    trailing: {
                        ClioValuePill(text: appState.settings.eqPreset.rawValue)
                    }
                )
            }
            .buttonStyle(.plain)
        }
    }

    @ViewBuilder
    private func detailsSection(accent: Color) -> some View {
        // 5. 曲目、专辑、艺术家与详情
        ClioSheetCardGroup(title: "曲目与详情") {
            if !song.album.isEmpty {
                ClioSheetActionRow(
                    icon: "square.stack",
                    title: "专辑",
                    subtitle: song.album,
                    tint: accent,
                    showChevron: true
                ) {
                    let tracks = appState.songsInAlbum(song.album)
                    collectionTarget = CollectionSheetTarget(
                        title: song.album,
                        subtitle: "专辑 · \(tracks.count) 首曲目",
                        songs: tracks.isEmpty ? [song] : tracks
                    )
                }
                ClioSheetDivider()
            }

            if parsedArtists.count > 1 {
                Menu {
                    ForEach(parsedArtists, id: \.self) { artist in
                        Button(artist) {
                            let tracks = appState.songsByArtist(artist)
                            collectionTarget = CollectionSheetTarget(
                                title: artist,
                                subtitle: "艺术家 · \(tracks.count) 首曲目",
                                songs: tracks.isEmpty ? [song] : tracks
                            )
                        }
                    }
                } label: {
                    ClioSheetActionRow(
                        icon: "person.2",
                        title: "艺术家",
                        subtitle: song.artist,
                        tint: accent,
                        showChevron: true
                    )
                }
                .buttonStyle(.plain)
                ClioSheetDivider()
            } else if !song.artist.isEmpty {
                ClioSheetActionRow(
                    icon: "person.wave.2",
                    title: "艺术家",
                    subtitle: song.artist,
                    tint: accent,
                    showChevron: true
                ) {
                    let tracks = appState.songsByArtist(song.artist)
                    collectionTarget = CollectionSheetTarget(
                        title: song.artist,
                        subtitle: "艺术家 · \(tracks.count) 首曲目",
                        songs: tracks.isEmpty ? [song] : tracks
                    )
                }
                ClioSheetDivider()
            }

            if song.isLocal {
                ClioSheetActionRow(
                    icon: "tag",
                    title: "标签编辑器",
                    subtitle: "修改歌曲标题、艺人、专辑信息",
                    tint: accent,
                    showChevron: true
                ) {
                    showTagEditor = true
                }
                ClioSheetDivider()
            }

            ClioSheetActionRow(
                icon: "info.circle",
                title: "音频详细信息",
                subtitle: "查看码率、采样率、编码格式与音源",
                tint: accent,
                showChevron: true
            ) {
                showAudioInfo = true
            }
        }
    }

    @ViewBuilder
    private func destructiveSection(accent: Color) -> some View {
        let isBlocked = appState.blockedSongIds.contains(song.id)

        // 6. 本地文件删除（二次确认）
        if song.isLocal {
            ClioSheetCardGroup {
                ClioSheetActionRow(
                    icon: "trash",
                    title: "删除本地文件",
                    subtitle: "从本地音乐库与设备存储中永久删除",
                    destructive: true
                ) {
                    ClioHaptics.medium()
                    showDeleteConfirm = true
                }
            }
        }

        // 7. 屏蔽歌曲
        ClioSheetCardGroup {
            ClioSheetActionRow(
                icon: "nosign",
                title: isBlocked ? "取消屏蔽此歌曲" : "屏蔽此歌曲",
                subtitle: isBlocked ? "已从推荐与播放列表中隐藏" : "不再自动播放或推荐此歌曲",
                destructive: true
            ) {
                ClioHaptics.medium()
                appState.toggleBlockSong(song)
                dismiss()
            }
        }
    }

    private func showToast(_ msg: String) {
        withAnimation(.spring(response: 0.25, dampingFraction: 0.82)) {
            toastText = msg
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
            withAnimation { toastText = nil }
        }
    }
}

/// 沉浸式逐字卡拉OK歌词页：60/120fps TimelineView 实时采样 AVPlayer 毫秒进度，支持真 YRC 逐字与 LRC 连续柔光扫过
struct ImmersiveLyricsView: View {
    let lyrics: [LyricLine]
    /// 20Hz 位置时钟：只在「当前行发生变化」时才写 @State，避免整段歌词 ForEach 每帧重建。
    let clock: PlaybackClock
    let lyricOffsetMs: Int64
    let isPlaying: Bool
    /// 歌词舞台是否可见：未进入歌词页时暂停逐字动画，避免后台空转 120fps。
    let isVisible: Bool
    /// 是否有半屏弹窗覆盖在播放页上。弹窗交互式下拉期间必须冻结 60fps `TimelineView`
    /// 与 20Hz 行切换 / 自动滚动，否则 SwiftUI 6.2 会在 sheet 拖拽与底层持续重排之间死锁。
    var timelineActive: Bool = true
    let liveTimeMs: () -> Int64
    let immersiveBlur: Bool
    let showTranslation: Bool
    let baseFontSize: Double
    let translationScale: Double
    let lyricTheme: LyricThemeStyle
    let onSeek: (Int64) -> Void
    let onCopy: (String) -> Void

    @State private var activeIndex: Int = 0
    /// 暂停 / 不可见时用于静态渲染的时间点，避免 TimelineView 空转。
    @State private var pausedNowMs: Int64 = 0

    /// 二分查找当前时间对应的歌词行索引，O(log N) 避免每 tick 全量线性扫描。
    private func resolvedActiveIndex() -> Int {
        guard !lyrics.isEmpty else { return 0 }
        let t = max(0, clock.timeMs + lyricOffsetMs)
        var lo = 0
        var hi = lyrics.count - 1
        var ans = 0
        while lo <= hi {
            let mid = (lo + hi) >> 1
            if lyrics[mid].timeMs <= t {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    private var spec: LyricThemeSpec {
        LyricThemeSpec.spec(for: lyricTheme)
    }

    var body: some View {
        if !isVisible {
            // 封面态不挂载歌词长列表与数十个 .blur() 离屏节点，
            // 彻底消除打开播放页第 0 帧批量布局/模糊 80+ 行歌词导致的卡顿。
            Color.clear
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if lyrics.isEmpty {
            VStack {
                Spacer()
                Text("暂无歌词")
                    .font(.headline)
                    .foregroundStyle(.white.opacity(0.62))
                Spacer()
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: 22) {
                        ForEach(Array(lyrics.enumerated()), id: \.element.id) { idx, line in
                            let isActive = idx == activeIndex
                            let distance = abs(idx - activeIndex)
                            VStack(alignment: .leading, spacing: 5) {
                                if isActive {
                                    // 始终用同一 TimelineView 结构（60fps 节流兼顾丝滑逐字与低 CPU 占比），
                                    // 暂停或不可见时时钟自动停转。
                                    TimelineView(.animation(minimumInterval: 1.0 / 60.0, paused: !(isPlaying && isVisible && timelineActive))) { timeline in
                                        let nowMs = (isPlaying && isVisible && timelineActive) ? liveTimeMs() : pausedNowMs
                                        let phase = timeline.date.timeIntervalSinceReferenceDate
                                        activeLineView(line: line, nowMs: nowMs)
                                            .rotation3DEffect(
                                                .degrees(sin(phase * 0.55) * 0.55),
                                                axis: (x: 0, y: 1, z: 0),
                                                perspective: 0.22
                                            )
                                            .offset(y: sin(phase * 0.82) * 1.1)
                                    }
                                } else {
                                    Text(line.text)
                                        .font(inactiveFont)
                                        .tracking(spec.letterSpacing * CGFloat(max(14, baseFontSize - 2)))
                                        .foregroundStyle(spec.secondaryInk.opacity(0.40))
                                }

                                if showTranslation, let trans = line.translation, !trans.isEmpty {
                                    Text(trans)
                                        .font(translationFont)
                                        .foregroundStyle(
                                            isActive
                                                ? spec.secondaryInk.opacity(0.88)
                                                : spec.secondaryInk.opacity(0.36)
                                        )
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .scaleEffect(isActive ? min(1.10, spec.heroScale) : 0.96, anchor: .leading)
                            .blur(radius: (!immersiveBlur || isActive) ? 0 : min(2.0, Double(min(distance, 4)) * 0.55))
                            .animation(ClioSpring.snappy, value: activeIndex)
                            .id(idx)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                onSeek(line.timeMs)
                                withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) {
                                    proxy.scrollTo(idx, anchor: .center)
                                }
                            }
                            .onLongPressGesture {
                                let copyText = (showTranslation && !(line.translation ?? "").isEmpty)
                                    ? "\(line.text)\n\(line.translation ?? "")"
                                    : line.text
                                onCopy(copyText)
                            }
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 120)
                }
                .mask(
                    LinearGradient(
                        stops: [
                            .init(color: .clear, location: 0.0),
                            .init(color: .white, location: 0.10),
                            .init(color: .white, location: 0.88),
                            .init(color: .clear, location: 1.0)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )
                .onAppear {
                    let idx = resolvedActiveIndex()
                    if idx != activeIndex { activeIndex = idx }
                    pausedNowMs = max(0, clock.timeMs + lyricOffsetMs)
                    DispatchQueue.main.async {
                        proxy.scrollTo(idx, anchor: .center)
                    }
                }
                .onChange(of: lyrics) { _ in
                    let idx = resolvedActiveIndex()
                    if idx != activeIndex { activeIndex = idx }
                    pausedNowMs = max(0, clock.timeMs + lyricOffsetMs)
                    DispatchQueue.main.async {
                        proxy.scrollTo(idx, anchor: .center)
                    }
                }
                .onChange(of: activeIndex) { newIdx in
                    withAnimation(.spring(response: 0.45, dampingFraction: 0.84)) {
                        proxy.scrollTo(newIdx, anchor: .center)
                    }
                }
                // 20Hz 进度只在「当前行改变」或「暂停拖动」时才更新 UI，
                // 播放中由逐字 TimelineView 自己按帧采样，避免整段 ForEach 高频重建。
                .onReceive(clock.$timeMs.removeDuplicates()) { t in
                    // 半屏弹窗展示期间彻底停止底层歌词状态更新与自动滚动：
                    // 这是 P0「队列弹窗下拉卡死」的根因之一（sheet 交互式关闭 + 底层持续 scrollTo 死锁）。
                    guard timelineActive else { return }
                    if !isPlaying {
                        let newPaused = max(0, t + lyricOffsetMs)
                        if newPaused != pausedNowMs { pausedNowMs = newPaused }
                    }
                    let idx = resolvedActiveIndex()
                    if idx != activeIndex { activeIndex = idx }
                }
                .onChange(of: timelineActive) { active in
                    // 弹窗出现瞬间把逐字扫光冻结在当前真实进度，避免回跳到旧 pausedNowMs。
                    if !active {
                        pausedNowMs = max(0, clock.timeMs + lyricOffsetMs)
                    }
                }
                .onChange(of: isPlaying) { playing in
                    if !playing {
                        // 暂停瞬间冻结到当前进度，随后拖动进度条仍能同步扫光位置
                        pausedNowMs = max(0, clock.timeMs + lyricOffsetMs)
                    }
                }
            }
        }
    }

    private var inactiveFont: Font {
        let base = Font.system(
            size: CGFloat(max(14, baseFontSize - 2)),
            weight: spec.subWeight,
            design: spec.fontDesign
        )
        return spec.italicSub ? base.italic() : base
    }

    private var translationFont: Font {
        let base = Font.system(
            size: CGFloat(max(11, baseFontSize * translationScale)),
            weight: .medium,
            design: spec.fontDesign
        )
        return spec.italicSub ? base.italic() : base
    }

    @ViewBuilder
    private func activeLineView(line: LyricLine, nowMs: Int64) -> some View {
        let size = CGFloat(baseFontSize + 2)
        ClioWordLyricRowView(
            line: line,
            nowMs: nowMs,
            fontSize: size,
            highlightColor: spec.accent,
            spec: spec
        )
    }
}

/// 1:1 复原 Android 原版 LyricWordRenderer.java：
/// 使用 CoreText 将歌词按实际容器宽度拆分为精确视觉折行，严格按「第 1 行扫完 → 第 2 行开始」顺序逐视觉行渐变扫过，
/// 杜绝多行同时读字，配合真实 QRC/YRC 逐字时间戳实现 60/120fps 精准连贯高亮！
private struct ClioWordLyricRowView: View {
    let line: LyricLine
    let nowMs: Int64
    let fontSize: CGFloat
    let highlightColor: Color
    let spec: LyricThemeSpec

    @State private var measuredWidth: CGFloat = 320

    private var swiftUIFont: Font {
        let base = Font.system(size: fontSize, weight: spec.mainWeight, design: spec.fontDesign)
        return spec.italicMain ? base.italic() : base
    }

    private var uiWeight: UIFont.Weight {
        switch spec.mainWeight {
        case .ultraLight: return .ultraLight
        case .thin: return .thin
        case .light: return .light
        case .regular: return .regular
        case .medium: return .medium
        case .semibold: return .semibold
        case .heavy: return .heavy
        case .black: return .black
        default: return .bold
        }
    }

    private var uiFont: UIFont {
        let base = UIFont.systemFont(ofSize: fontSize, weight: uiWeight)
        let design: UIFontDescriptor.SystemDesign
        switch spec.typeFace {
        case .serif: design = .serif
        case .rounded: design = .rounded
        case .monospaced: design = .monospaced
        case .standard: design = .default
        }
        var descriptor = base.fontDescriptor.withDesign(design) ?? base.fontDescriptor
        if spec.italicMain,
           let italic = descriptor.withSymbolicTraits(.traitItalic) {
            descriptor = italic
        }
        return UIFont(descriptor: descriptor, size: fontSize)
    }

    private var glowShadow: Color {
        spec.glow.opacity(0.38)
    }

    /// 逐字扫光每帧只做「读缓存」：CoreText 布局仅在行标识 / 容器宽度 / 字号变化时重建一次。
    private struct RowKey: Equatable {
        let lineID: UUID
        let width: CGFloat
        let fontSize: CGFloat
    }

    private struct VisualRow: Identifiable {
        let id: Int
        let text: String
        let startUtf16: Int
        let endUtf16: Int
        let width: CGFloat
        /// 该视觉行每个 UTF-16 字符的前沿像素偏移（含末尾 = 行宽），构建时一次性算好，
        /// 扫光帧直接查表，杜绝每帧调用 CTLineGetOffsetForStringIndex。
        let offsets: [CGFloat]
    }

    private struct CachedLayout {
        let key: RowKey
        let rows: [VisualRow]
        let wordCharCounts: [Double]
    }

    @State private var cachedLayout: CachedLayout?

    var body: some View {
        // 宽度量化到整点，避免 GeometryReader 亚像素抖动触发无谓重排。
        let width = max(120, measuredWidth).rounded()
        let key = RowKey(lineID: line.id, width: width, fontSize: fontSize)
        let layout = (cachedLayout?.key == key) ? cachedLayout! : makeLayout(key: key)
        let rows = layout.rows
        let totalUtf16 = (line.text as NSString).length
        let sung = sungUtf16Position(totalUtf16: totalUtf16, wordCharCounts: layout.wordCharCounts)
        let feather = max(8.0, fontSize * 0.45) // 对齐原版 LyricWordRenderer.FEATHER_EM = 0.45f

        VStack(alignment: .leading, spacing: 4) {
            ForEach(rows) { row in
                visualRowView(row: row, sung: sung, feather: feather)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            GeometryReader { geo in
                Color.clear
                    .onAppear {
                        if abs(measuredWidth - geo.size.width) > 1 {
                            measuredWidth = geo.size.width
                        }
                    }
                    .onChange(of: geo.size.width) { w in
                        if abs(measuredWidth - w) > 1 {
                            measuredWidth = w
                        }
                    }
            }
        )
        // 首帧同步构建一次后写入 @State；此后 120fps 渲染帧只读 cachedLayout。
        .onAppear {
            if cachedLayout?.key != key {
                cachedLayout = makeLayout(key: key)
            }
        }
        .onChange(of: key) { newKey in
            cachedLayout = makeLayout(key: newKey)
        }
    }

    private func makeLayout(key: RowKey) -> CachedLayout {
        CachedLayout(
            key: key,
            rows: buildVisualRows(maxWidth: key.width),
            wordCharCounts: line.words.map { Double(($0.text as NSString).length) }
        )
    }

    @ViewBuilder
    private func visualRowView(row: VisualRow, sung: Double, feather: CGFloat) -> some View {
        let rs = Double(row.startUtf16)
        let re = Double(row.endUtf16)
        let baseText = Text(row.text)
            .font(swiftUIFont)
            .tracking(spec.letterSpacing * fontSize)
            .fixedSize(horizontal: true, vertical: false)

        if sung >= re {
            // 该视觉行已全部唱完（仅在主题真正带发光半径时才启用离屏阴影，避免默认模糊主题白白多一次 GPU pass）
            if spec.glowRadius > 0.1 {
                baseText
                    .foregroundStyle(highlightColor)
                    .shadow(color: glowShadow, radius: max(2, spec.glowRadius * 0.7))
            } else {
                baseText
                    .foregroundStyle(highlightColor)
            }
        } else if sung <= rs {
            // 该视觉行尚未唱到（绝不提前亮，彻底解决两行同时读字！）
            baseText
                .foregroundStyle(spec.ink.opacity(0.38))
        } else {
            // 当前正在唱的唯一视觉行：按精确字符像素位置 rowAt + 0.45em 羽化过渡带扫过
            let ch = min(row.endUtf16 - 1, max(row.startUtf16, Int(floor(sung))))
            let frac = max(0.0, min(1.0, sung - Double(ch)))
            // 直接查构建期预算好的字符像素偏移，扫光帧零 CoreText 调用。
            let local = min(row.offsets.count - 2, max(0, ch - row.startUtf16))
            let xa = row.offsets[local]
            let xb = (ch + 1 < row.endUtf16) ? row.offsets[local + 1] : row.width
            let rowAt = xa + (xb - xa) * CGFloat(frac)
            let safeW = max(1.0, row.width)
            let lead = max(0.0, min(1.0, (rowAt - feather * 0.5) / safeW))
            let tail = max(lead + 0.001, min(1.0, (rowAt + feather * 0.5) / safeW))

            baseText
                .foregroundStyle(spec.ink.opacity(0.38))
                .overlay(alignment: .leading) {
                    Group {
                        if spec.glowRadius > 0.1 {
                            baseText
                                .foregroundStyle(highlightColor)
                                .shadow(color: glowShadow, radius: max(2, spec.glowRadius * 0.7))
                        } else {
                            baseText
                                .foregroundStyle(highlightColor)
                        }
                    }
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .white, location: 0.0),
                                .init(color: .white, location: lead),
                                .init(color: .clear, location: tail),
                                .init(color: .clear, location: 1.0)
                            ],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    )
                }
        }
    }

    /// 精确计算当前时间对应的 UTF-16 字符浮点位置（对齐原版 LyricLine.sungChars(ms)）
    /// 每个词的字符长度已在构建期预算，逐帧只做纯数值累加，不再桥接 NSString。
    private func sungUtf16Position(totalUtf16: Int, wordCharCounts: [Double]) -> Double {
        guard totalUtf16 > 0 else { return 0 }
        if !line.words.isEmpty, wordCharCounts.count == line.words.count {
            var cursor = 0.0
            for (idx, word) in line.words.enumerated() {
                let wLen = wordCharCounts[idx]
                let wEnd = word.startMs + max(1, word.durationMs)
                if nowMs >= wEnd {
                    cursor += wLen
                } else if nowMs <= word.startMs {
                    break
                } else {
                    let frac = Double(nowMs - word.startMs) / Double(max(1, word.durationMs))
                    cursor += wLen * max(0.0, min(1.0, frac))
                    break
                }
            }
            return min(Double(totalUtf16), cursor)
        } else {
            let effectiveDur = max(600.0, Double(line.durationMs) * 0.90)
            let frac = max(0.0, min(1.0, Double(nowMs - line.timeMs) / effectiveDur))
            return Double(totalUtf16) * frac
        }
    }

    /// 使用 CoreText CTTypesetter 将歌词按实际容器宽度拆成精确视觉折行
    private func buildVisualRows(maxWidth: CGFloat) -> [VisualRow] {
        let ns = line.text as NSString
        let totalLen = ns.length
        guard totalLen > 0 else { return [] }

        let attr = NSAttributedString(string: line.text, attributes: [
            .font: uiFont,
            .kern: spec.letterSpacing * fontSize
        ])
        let typesetter = CTTypesetterCreateWithAttributedString(attr)

        var rows: [VisualRow] = []
        var offset = 0
        var rowIdx = 0
        while offset < totalLen {
            let count = CTTypesetterSuggestLineBreak(typesetter, offset, Double(maxWidth))
            let len = max(1, count)
            let ctLine = CTTypesetterCreateLine(typesetter, CFRange(location: offset, length: len))
            let rawWidth = CGFloat(CTLineGetTypographicBounds(ctLine, nil, nil, nil))
            let width = max(1, rawWidth)
            let sub = ns.substring(with: NSRange(location: offset, length: len))
            // 预算每个字符的前沿像素位置（末尾补行宽），供 60/120fps 扫光帧直接查表。
            var offsets = [CGFloat](repeating: 0, count: len + 1)
            for i in 0..<len {
                offsets[i] = CGFloat(CTLineGetOffsetForStringIndex(ctLine, offset + i, nil))
            }
            offsets[len] = width
            rows.append(VisualRow(
                id: rowIdx,
                text: sub,
                startUtf16: offset,
                endUtf16: offset + len,
                width: width,
                offsets: offsets
            ))
            offset += len
            rowIdx += 1
        }
        return rows
    }
}

/// 1:1 复刻 Android APK PlayerHost.kt 的 Animatable 连续上推容器：
/// 通过 animatableData 逐帧驱动 60/120fps 连续插值，实现“大图缩小上推左上角 + 歌名歌手同步上推 + 歌词自下而上平滑推入”。
private struct PortraitLyricsMorphView<CoverCarousel: View, LyricsContent: View, BottomControls: View>: View, Animatable {
    var progress: CGFloat
    let song: Song
    let isFavorite: Bool
    let colW: CGFloat
    let stageH: CGFloat
    let controlsH: CGFloat
    let bigSize: CGFloat
    let coverCornerRadius: CGFloat
    let controlsHidden: Bool
    let onToggleFavorite: () -> Void
    let onCloseLyrics: () -> Void
    @ViewBuilder let coverCarousel: () -> CoverCarousel
    @ViewBuilder let lyricsContent: () -> LyricsContent
    @ViewBuilder let bottomControls: () -> BottomControls

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        let p = max(0, min(1, progress))
        let titleH: CGFloat = 54
        let smallSize: CGFloat = 52
        let smallX: CGFloat = 24
        let smallY: CGFloat = 4

        let availCoverH = max(180, stageH - controlsH - titleH - 22)
        let bigX = (colW - bigSize) / 2
        let bigY = max(8, (availCoverH - bigSize) * 0.44)

        let coverScale = 1.0 + ((smallSize / max(1, bigSize)) - 1.0) * p
        let curCoverX = bigX + (smallX - bigX) * p
        let curCoverY = bigY + (smallY - bigY) * p

        let expandedTitleX: CGFloat = 24
        let expandedTitleY = bigY + bigSize + 14
        let expandedTitleW = max(120, colW - 48)

        let compactTitleX = smallX + smallSize + 12
        let compactTitleY = smallY + (smallSize - 46) / 2
        let compactTitleW = max(120, colW - compactTitleX - 24)

        let curTitleX = expandedTitleX + (compactTitleX - expandedTitleX) * p
        let curTitleY = expandedTitleY + (compactTitleY - expandedTitleY) * p
        let curTitleW = expandedTitleW + (compactTitleW - expandedTitleW) * p
        let titleScale = 1.0 - 0.16 * p

        let lyricsTop = controlsHidden ? 8 : (smallY + smallSize + 12)
        let lyricsH = max(120, stageH - controlsH - lyricsTop - 6)
        let lyricsAlpha = max(0, min(1, (p - 0.08) / 0.72))
        let lyricsOffsetY = (1.0 - p) * 150
        let lyricsBlur = (1.0 - p) * 8

        ZStack(alignment: .topLeading) {
            // 1. 歌词舞台：随 p 逐帧从下方 150pt 顺滑上推并去模糊淡入
            if p > 0.02 {
                lyricsContent()
                    .frame(width: colW, height: lyricsH)
                    .offset(x: 0, y: lyricsTop + lyricsOffsetY)
                    .opacity(Double(lyricsAlpha))
                    .blur(radius: lyricsBlur > 0.2 ? lyricsBlur : 0)
                    .allowsHitTesting(p > 0.5)
            }

            // 2. 交互式封面轮播（静止封面态显示，开始上推瞬间无缝交棒给 Hero 封面，零重影）
            coverCarousel()
                .frame(width: colW, height: bigSize + 24)
                .offset(x: 0, y: bigY - 12)
                .opacity(p <= 0.01 ? 1.0 : 0.0)
                .allowsHitTesting(p <= 0.01)

            // 3. GPU 120fps 连续缩小上推 Hero 封面（固定 bigSize + topLeading scaleEffect，丝滑不跳帧）
            if !controlsHidden && p > 0.01 {
                CoverArtworkView(
                    urlString: song.artworkURL,
                    size: bigSize,
                    cornerRadius: coverCornerRadius
                )
                .scaleEffect(coverScale, anchor: .topLeading)
                .shadow(color: .black.opacity(0.32), radius: 10 + (1.0 - p) * 14, y: 6 + (1.0 - p) * 8)
                .offset(x: curCoverX, y: curCoverY)
                .allowsHitTesting(p > 0.5)
                .onTapGesture {
                    onCloseLyrics()
                }
            }

            // 4. 同一行歌名 / 歌手 / 收藏按钮：从封面正下方一路逐帧上推到缩小封面右侧
            if !controlsHidden {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(song.title)
                            .font(.system(size: 22, weight: .bold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                        Text(song.artist)
                            .font(.system(size: 15))
                            .foregroundStyle(.white.opacity(0.76))
                            .lineLimit(1)
                    }
                    .scaleEffect(titleScale, anchor: .leading)

                    Spacer(minLength: 8)

                    Button(action: onToggleFavorite) {
                        Image(systemName: isFavorite ? "heart.fill" : "heart")
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(isFavorite ? Color.red : Color.white.opacity(0.86))
                            .frame(width: 38, height: 38)
                            .background(Color.white.opacity(0.14), in: Circle())
                    }
                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))
                }
                .frame(width: curTitleW, height: titleH)
                .contentShape(Rectangle())
                .offset(x: curTitleX, y: curTitleY)
                .onTapGesture {
                    if p > 0.5 {
                        onCloseLyrics()
                    }
                }
            }

            // 5. 底部控制区固定承托
            if !controlsHidden {
                bottomControls()
                    .frame(width: colW)
                    .frame(maxHeight: .infinity, alignment: .bottom)
            }
        }
        .frame(width: colW, height: stageH)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// 零闪烁方形封面连续轮播舞台：3 卡连续物理弹簧跟手切歌 + 邻曲封面内存预热 + 纵向手势透传下滑收起
private struct SquareCoverCarouselView: View {
    let queue: [Song]
    let currentIndex: Int
    let size: CGFloat
    let cornerRadius: CGFloat
    let isPlaying: Bool
    let swipeEnabled: Bool
    let isWide: Bool
    let onSelectIndex: (Int) -> Void
    let onTapCurrent: () -> Void
    let onDismissChanged: (CGFloat) -> Void
    let onDismissEnded: (Bool) -> Void

    @State private var animatedIndex: Double = 0
    @State private var dragDelta: CGFloat = 0
    @State private var dragAxis: Int = 0 // 0=未定 1=横向切歌 2=纵向下滑收起

    var body: some View {
        let count = queue.count
        let stepW = max(180, size * 1.12)
        let activeFloat = animatedIndex - Double(dragDelta / stepW)
        let centerInt = Int(round(activeFloat))
        let low = max(0, centerInt - 1)
        let high = min(max(0, count - 1), centerInt + 1)
        let visibleIndices = low <= high ? Array(low...high) : []

        ZStack {
            ForEach(visibleIndices, id: \.self) { idx in
                let item = queue[idx]
                let pos = CGFloat(Double(idx) - activeFloat)
                let absPos = abs(pos)
                let playScale: CGFloat = (idx == currentIndex && absPos < 0.15) ? (isPlaying ? 1.0 : 0.93) : 1.0
                let cardScale = max(0.84, (1.0 - min(1.0, absPos) * 0.12) * playScale)
                let opacity = max(0.0, 1.0 - min(1.0, absPos) * 0.35)
                let tilt = Double(max(-1.0, min(1.0, -pos))) * 3.2

                CoverArtworkView(
                    urlString: item.artworkURL,
                    size: size,
                    cornerRadius: cornerRadius
                )
                .scaleEffect(cardScale)
                .rotationEffect(.degrees(tilt))
                .offset(x: pos * stepW)
                .opacity(opacity)
                .shadow(
                    color: .black.opacity(absPos < 0.35 ? (isPlaying ? 0.38 : 0.22) : 0.16),
                    radius: absPos < 0.35 ? (isPlaying ? 26 : 12) : 10,
                    y: 12
                )
                .zIndex(10.0 - Double(absPos) * 5.0)
                .animation(ClioSpring.bouncy, value: isPlaying)
                .onTapGesture {
                    if idx == currentIndex {
                        onTapCurrent()
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: isWide ? size + 24 : .infinity)
        .contentShape(Rectangle())
        .clipped()
        .onAppear {
            animatedIndex = Double(currentIndex)
            prefetchNeighbors(around: currentIndex)
        }
        .onChange(of: currentIndex) { newVal in
            prefetchNeighbors(around: newVal)
            if abs(animatedIndex - Double(newVal)) > 0.01 {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                    animatedIndex = Double(newVal)
                }
            }
        }
        .gesture(
            DragGesture(minimumDistance: 10)
                .onChanged { value in
                    let dx = value.translation.width
                    let dy = value.translation.height
                    if dragAxis == 0 {
                        if abs(dx) >= abs(dy) * 0.9 && swipeEnabled && count > 1 {
                            dragAxis = 1
                        } else if dy > abs(dx) * 1.1 && dy > 0 {
                            dragAxis = 2
                        }
                    }
                    if dragAxis == 1 {
                        dragDelta = max(-stepW * 1.05, min(stepW * 1.05, dx))
                    } else if dragAxis == 2 {
                        onDismissChanged(max(0, dy))
                    }
                }
                .onEnded { value in
                    let axis = dragAxis
                    dragAxis = 0
                    if axis == 2 {
                        let dy = value.translation.height
                        let predicted = value.predictedEndTranslation.height
                        onDismissEnded(dy > 100 || predicted > 210)
                        return
                    }
                    guard axis == 1 else { return }
                    let dx = value.translation.width
                    let predicted = value.predictedEndTranslation.width
                    var target = currentIndex
                    if (dx < -55 || predicted < -120) && currentIndex + 1 < count {
                        target = currentIndex + 1
                    } else if (dx > 55 || predicted > 120) && currentIndex - 1 >= 0 {
                        target = currentIndex - 1
                    }
                    if target != currentIndex {
                        ClioHaptics.medium()
                        let startFloat = animatedIndex - Double(dragDelta / stepW)
                        var tx = Transaction()
                        tx.disablesAnimations = true
                        withTransaction(tx) {
                            animatedIndex = startFloat
                            dragDelta = 0
                        }
                        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                            animatedIndex = Double(target)
                        }
                        onSelectIndex(target)
                    } else {
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.82)) {
                            dragDelta = 0
                        }
                    }
                }
        )
    }

    private func prefetchNeighbors(around idx: Int) {
        guard !queue.isEmpty else { return }
        let lo = max(0, idx - 2)
        let hi = min(queue.count - 1, idx + 2)
        ClioImageCache.shared.prefetch(queue[lo...hi].map(\.artworkURL), tier: .hero)
    }
}

/// 零闪烁 3D Coverflow 轮播舞台：以歌曲队列索引+ID作为稳定视图身份，单次物理弹簧过渡，彻底消除切歌末帧闪烁
private struct CoverflowCarouselView: View {
    let queue: [Song]
    let currentIndex: Int
    let size: CGFloat
    let cornerRadius: CGFloat
    let onSelectIndex: (Int) -> Void
    let onTapCurrent: () -> Void
    let onDismissChanged: (CGFloat) -> Void
    let onDismissEnded: (Bool) -> Void

    @State private var animatedIndex: Double = 0
    @State private var dragDelta: CGFloat = 0
    @State private var dragAxis: Int = 0 // 0=未定 1=横向 2=纵向下滑收起

    var body: some View {
        let count = queue.count
        let cardSize = size * 0.82
        let sideStep = cardSize * 0.64
        let reflectionH = max(24, cardSize * 0.20)
        let activeFloat = animatedIndex - Double(dragDelta / max(1, sideStep))
        let centerInt = Int(round(activeFloat))
        let low = max(0, centerInt - 2)
        let high = min(max(0, count - 1), centerInt + 2)
        let visibleIndices = low <= high ? Array(low...high) : []

        ZStack {
            ForEach(visibleIndices, id: \.self) { idx in
                let item = queue[idx]
                let pos = CGFloat(Double(idx) - activeFloat)
                let absPos = abs(pos)
                let scale = max(0.62, 1.0 - min(1.0, absPos) * 0.22 - max(0, absPos - 1.0) * 0.12)
                let angle = Double(max(-1.0, min(1.0, -pos))) * 42.0
                let opacity = max(0.0, 1.0 - min(1.0, absPos) * 0.30 - max(0, absPos - 1.0) * 0.55)
                let xOffset = pos * sideStep
                let z = 10.0 - Double(absPos) * 4.0

                VStack(spacing: 4) {
                    CoverArtworkView(urlString: item.artworkURL, size: cardSize, cornerRadius: cornerRadius)
                        .shadow(color: .black.opacity(absPos < 0.4 ? 0.42 : 0.22), radius: absPos < 0.4 ? 22 : 10, y: 10)

                    CoverArtworkView(urlString: item.artworkURL, size: cardSize, cornerRadius: cornerRadius)
                        .scaleEffect(y: -1)
                        .frame(width: cardSize, height: reflectionH, alignment: .top)
                        .clipped()
                        .opacity(0.24)
                        .mask(
                            LinearGradient(
                                colors: [.white, .clear],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .allowsHitTesting(false)
                }
                .scaleEffect(scale)
                .rotation3DEffect(.degrees(angle), axis: (x: 0, y: 1, z: 0), perspective: 0.48)
                .offset(x: xOffset)
                .opacity(opacity)
                .zIndex(z)
                .onTapGesture {
                    if idx == currentIndex {
                        onTapCurrent()
                    } else {
                        ClioHaptics.light()
                        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                            animatedIndex = Double(idx)
                        }
                        onSelectIndex(idx)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: cardSize + reflectionH + 24)
        .contentShape(Rectangle())
        .clipped()
        .onAppear {
            animatedIndex = Double(currentIndex)
            prefetchNeighbors(around: currentIndex)
        }
        .onChange(of: currentIndex) { newVal in
            prefetchNeighbors(around: newVal)
            if abs(animatedIndex - Double(newVal)) > 0.01 {
                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                    animatedIndex = Double(newVal)
                }
            }
        }
        .gesture(
            DragGesture(minimumDistance: 8)
                .onChanged { value in
                    let dx = value.translation.width
                    let dy = value.translation.height
                    if dragAxis == 0 {
                        if abs(dx) >= abs(dy) * 0.85 {
                            dragAxis = 1
                        } else if dy > abs(dx) * 1.1 && dy > 0 {
                            dragAxis = 2
                        }
                    }
                    if dragAxis == 1 {
                        dragDelta = dx
                    } else if dragAxis == 2 {
                        onDismissChanged(max(0, dy))
                    }
                }
                .onEnded { value in
                    let axis = dragAxis
                    dragAxis = 0
                    if axis == 2 {
                        let dy = value.translation.height
                        let predicted = value.predictedEndTranslation.height
                        onDismissEnded(dy > 100 || predicted > 210)
                        return
                    }
                    guard axis == 1 else { return }
                    let dx = value.translation.width
                    let predicted = value.predictedEndTranslation.width
                    var target = currentIndex
                    if (dx < -46 || predicted < -95) && currentIndex + 1 < count {
                        target = currentIndex + 1
                    } else if (dx > 46 || predicted > 95) && currentIndex - 1 >= 0 {
                        target = currentIndex - 1
                    }
                    if target != currentIndex {
                        ClioHaptics.light()
                        // 把当前已拖动的浮点位置合入 animatedIndex，然后单次弹簧直达 target，彻底零闪烁！
                        let startFloat = animatedIndex - Double(dragDelta / max(1, sideStep))
                        var tx = Transaction()
                        tx.disablesAnimations = true
                        withTransaction(tx) {
                            animatedIndex = startFloat
                            dragDelta = 0
                        }
                        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                            animatedIndex = Double(target)
                        }
                        onSelectIndex(target)
                    } else {
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.82)) {
                            dragDelta = 0
                        }
                    }
                }
        )
    }

    private func prefetchNeighbors(around idx: Int) {
        guard !queue.isEmpty else { return }
        let lo = max(0, idx - 2)
        let hi = min(queue.count - 1, idx + 2)
        ClioImageCache.shared.prefetch(queue[lo...hi].map(\.artworkURL), tier: .hero)
    }
}

// MARK: - 单一形变表面（surface morph）辅助

/// 单一形变表面的几何交接（全部是**卡片局部坐标**，即播放页命名空间坐标）：
/// 卡片以全屏尺寸排版、整体被外层容器位移 / 裁切，所以封面在卡片内的起点
/// 就是它在迷你条内的偏移，与卡片当前位移无关——表面带着内容一起形变。
/// 宿主 onAppear 一次性写入，形变封面只在展开动画里读，
/// 避免把几何上报变成 @Published 触发播放页重建。
enum PlayerSurfaceGeometry {
    /// 迷你封面在迷你条（= 卡片起点）内的偏移 rect。
    static var miniCoverInCard: CGRect = CGRect(x: 12, y: 8, width: 46, height: 46)
    static var miniCoverCornerRadius: CGFloat = 12
    /// morph 缺省时的恒全屏进度状态。
    static let fullProgressState = MorphProgressState(initial: 1)
}

/// 全屏内容分段淡入：progress < 0.34 时完全不显示（迷你条内容接管），
/// 0.34 → 0.55 之间淡入。对齐 Android 的 showMiniControls 阈值。
/// 直接订阅 `MorphProgressState`，与宿主卡片严格同帧同步、零 Combine 延迟。
struct SurfaceContentRevealModifier: ViewModifier {
    @ObservedObject var progressState: MorphProgressState

    init(morph: PlayerMorphModel?) {
        _progressState = ObservedObject(wrappedValue: morph?.progressState ?? PlayerSurfaceGeometry.fullProgressState)
    }

    func body(content: Content) -> some View {
        content.opacity(Double(clioSurfaceContentAlpha(progressState.progress)))
    }
}

/// 背景淡入叶子：单一表面的背景（含沉浸画布）整体 alpha 跟随 progress 平滑淡入。
/// 在 progress = 0.90 处即以零斜率收尾，避免最后 10% 行程出现背景突然闪现。
struct SurfaceBackdropFadeModifier: ViewModifier {
    @ObservedObject var progressState: MorphProgressState
    let hideForLyrics: Bool

    init(morph: PlayerMorphModel?, hideForLyrics: Bool) {
        _progressState = ObservedObject(wrappedValue: morph?.progressState ?? PlayerSurfaceGeometry.fullProgressState)
        self.hideForLyrics = hideForLyrics
    }

    func body(content: Content) -> some View {
        let alpha = clioSmoothstep(0.02, 0.90, progressState.progress)
        content.opacity(Double(alpha) * (hideForLyrics ? 0 : 1))
    }
}

/// 形变封面叶子：位置 / 尺寸 / 圆角 / 暂停缩放 / 投影 / 透明度全部由 progress 连续插值，
/// 与外层卡片共享同一 `MorphProgressState` 实现 100% 同帧步进；
/// 阴影采用固定半径 + 透明度渐显，避免 120fps 逐帧重算动态半径离屏模糊阴影。
struct SurfaceMorphCoverModifier: ViewModifier {
    @ObservedObject var progressState: MorphProgressState
    /// 静止态 Hero 在命名空间中的 frame。
    let restingFrame: CGRect
    /// 静止态 Hero 圆角（Apple Music 式圆角卡片，不收成 0 直角）。
    let cornerRadius: CGFloat
    /// 到位后是否需要淡出交给底层呈现（仅全屏封面背景）。
    let fadeAtFullSize: Bool
    /// 是否处于封面态暂停（仅在展开到全屏附近平滑微缩至 0.94，保证 p=0 严格贴合迷你封面）。
    let isPausedInCover: Bool
    let shadowOpacity: Double
    let shadowRadius: CGFloat
    let shadowY: CGFloat

    init(
        morph: PlayerMorphModel?,
        restingFrame: CGRect,
        cornerRadius: CGFloat,
        fadeAtFullSize: Bool,
        isPausedInCover: Bool,
        shadowOpacity: Double,
        shadowRadius: CGFloat,
        shadowY: CGFloat
    ) {
        _progressState = ObservedObject(wrappedValue: morph?.progressState ?? PlayerSurfaceGeometry.fullProgressState)
        self.restingFrame = restingFrame
        self.cornerRadius = cornerRadius
        self.fadeAtFullSize = fadeAtFullSize
        self.isPausedInCover = isPausedInCover
        self.shadowOpacity = shadowOpacity
        self.shadowRadius = shadowRadius
        self.shadowY = shadowY
    }

    func body(content: Content) -> some View {
        let progress = clioClamp01(progressState.progress)
        let resting = restingFrame.width > 1 ? restingFrame : CGRect(origin: .zero, size: CGSize(width: 280, height: 280))
        let mini = miniFrame
        // 位置 / 尺寸：从迷你条封面连续插值到静止 Hero。
        let morphFrame = clioLerpRect(mini, resting, progress)
        let scale = max(0.01, morphFrame.width / max(1, resting.width))
        // 暂停态 0.94 微缩按展开进度权重混入，杜绝暂停时 p=0 偏移错位。
        let pauseWeight = clioSmoothstep(0.25, 0.95, progress)
        let pauseScale: CGFloat = isPausedInCover ? (1.0 - 0.06 * pauseWeight) : 1.0
        // 圆角：从迷你封面小圆角全程平滑插值到全屏封面圆角，反算未缩放坐标系圆角并在 scaleEffect 之前裁切。
        let miniRadius = max(0, PlayerSurfaceGeometry.miniCoverCornerRadius)
        let restRadius = max(8, cornerRadius)
        let morphRadius = clioCoverCornerRadius(mini: miniRadius, resting: restRadius, progress: progress)
        let unscaledRadius = morphRadius / scale
        // 全屏封面背景模式下提前且平缓地交叉淡出（0.55→0.94），避免末段 10% 突然消失。
        let fadeOut = fadeAtFullSize ? 1 - clioSmoothstep(0.55, 0.94, progress) : 1
        let shadowFactor = Double(clioSmoothstep(0.08, 0.92, progress))

        return content
            .clipShape(
                RoundedRectangle(cornerRadius: unscaledRadius, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: unscaledRadius, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.12 * shadowFactor), lineWidth: 0.6 / scale)
            )
            .scaleEffect(pauseScale, anchor: .center)
            .animation(ClioSpring.bouncy, value: isPausedInCover)
            .shadow(
                color: .black.opacity(shadowOpacity * shadowFactor),
                radius: shadowRadius,
                y: shadowY
            )
            .scaleEffect(scale, anchor: .topLeading)
            .offset(
                x: morphFrame.minX - resting.minX,
                y: morphFrame.minY - resting.minY
            )
            .opacity(Double(fadeOut))
    }

    /// 迷你封面在卡片（命名空间）坐标中的起点：封面在迷你条内的偏移。
    private var miniFrame: CGRect {
        PlayerSurfaceGeometry.miniCoverInCard
    }
}

/// 沉浸式封面顶部状态栏过渡式模糊层（Progressive Blur）：
/// 使用与清晰封面严格 1:1 同尺寸对齐的两档预渲染高斯模糊纹理（中度过渡模糊 + 顶部状态栏强模糊），
/// 配合单段连续垂直渐变遮罩跨过 `safeTop` 平滑衰减至 0，零实时 GPU `.blur()` 开销、
/// 零 59pt 硬切线，并在 `morphProgress` 后半段平滑淡入。
private struct ImmersiveTopProgressiveBlurLayer: View {
    let urlString: String
    let width: CGFloat
    let height: CGFloat
    let safeTop: CGFloat
    let opacity: Double

    static let mediumBlurRadius: CGFloat = 6
    static let mediumSaturation: Double = 1.16
    static let deepBlurRadius: CGFloat = 12
    static let deepSaturation: Double = 1.18

    @State private var loadedKey: String = ""
    @State private var mediumImage: UIImage?
    @State private var deepImage: UIImage?

    var body: some View {
        let cachedMed = ClioImageCache.shared.blurredImage(
            for: urlString,
            radius: Self.mediumBlurRadius,
            saturation: Self.mediumSaturation
        )
        let cachedDeep = ClioImageCache.shared.blurredImage(
            for: urlString,
            radius: Self.deepBlurRadius,
            saturation: Self.deepSaturation
        )
        let medImg = cachedMed ?? (loadedKey == urlString ? mediumImage : nil)
        let deepImg = cachedDeep ?? (loadedKey == urlString ? deepImage : nil)

        let safeH = max(1, height)
        let safeBand = max(safeTop, 24)

        // 中度过渡模糊：覆盖状态栏至顶部按钮下方，柔化清晰封面的入场过渡。
        let medEnd = min(0.56, (safeBand + 78) / safeH)
        let medMid = min(medEnd * 0.72, (safeBand + 38) / safeH)
        let medHold = min(medMid * 0.78, (safeBand + 8) / safeH)

        // 顶部状态栏强模糊：聚焦灵动岛与状态栏文字区域，向下无缝汇入中度模糊层。
        let deepEnd = min(0.42, (safeBand + 44) / safeH)
        let deepMid = min(deepEnd * 0.70, (safeBand + 12) / safeH)
        let deepHold = min(deepMid * 0.72, (safeBand * 0.80) / safeH)

        ZStack(alignment: .top) {
            if opacity > 0.004 {
                if let medImg {
                    Image(uiImage: medImg)
                        .resizable()
                        .aspectRatio(contentMode: .fill)
                        .frame(width: width, height: height)
                        .clipped()
                        .mask {
                            LinearGradient(
                                stops: [
                                    .init(color: .white, location: 0.0),
                                    .init(color: .white.opacity(0.94), location: max(0.001, medHold)),
                                    .init(color: .white.opacity(0.48), location: max(medHold + 0.001, medMid)),
                                    .init(color: .clear, location: max(medMid + 0.001, medEnd))
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        }
                        .opacity(opacity)
                }

                if let deepImg {
                    Image(uiImage: deepImg)
                        .resizable()
                        .aspectRatio(contentMode: .fill)
                        .frame(width: width, height: height)
                        .clipped()
                        .mask {
                            LinearGradient(
                                stops: [
                                    .init(color: .white, location: 0.0),
                                    .init(color: .white, location: max(0.001, deepHold)),
                                    .init(color: .white.opacity(0.56), location: max(deepHold + 0.001, deepMid)),
                                    .init(color: .clear, location: max(deepMid + 0.001, deepEnd))
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        }
                        .opacity(opacity)
                }
            }
        }
        .frame(width: width, height: height, alignment: .top)
        .allowsHitTesting(false)
        .task(id: urlString) {
            guard !urlString.isEmpty else { return }
            let hasMed = ClioImageCache.shared.blurredImage(
                for: urlString,
                radius: Self.mediumBlurRadius,
                saturation: Self.mediumSaturation
            ) != nil
            let hasDeep = ClioImageCache.shared.blurredImage(
                for: urlString,
                radius: Self.deepBlurRadius,
                saturation: Self.deepSaturation
            ) != nil
            if hasMed && hasDeep { return }
            async let medTask = ClioImageCache.shared.loadBlurred(
                urlString,
                radius: Self.mediumBlurRadius,
                saturation: Self.mediumSaturation
            )
            async let deepTask = ClioImageCache.shared.loadBlurred(
                urlString,
                radius: Self.deepBlurRadius,
                saturation: Self.deepSaturation
            )
            let (m, d) = await (medTask, deepTask)
            if !Task.isCancelled {
                loadedKey = urlString
                if let m { mediumImage = m }
                if let d { deepImage = d }
            }
        }
    }
}

/// 沉浸式封面单层形变叶子视图：
/// 直接从迷你条小封面（`PlayerSurfaceGeometry.miniCoverInCard`）连续形变到
/// 全宽上半屏画布（顶边延伸至安全区顶缘以上物理屏顶、全宽铺满、顶部过渡式模糊、底部平滑羽化融入背景）。
/// 与外层卡片共享同一 `MorphProgressState` 实现 120fps 同帧步进，全程零双层交接、
/// 零顶部 59pt 半透明割裂带、圆角与羽化遮罩均随 `progress` 平滑收敛。
struct ImmersiveMorphCoverView: View {
    let urlString: String
    @ObservedObject var progressState: MorphProgressState
    let targetRect: CGRect
    let safeTop: CGFloat
    let hideForLyrics: Bool

    init(
        urlString: String,
        morph: PlayerMorphModel?,
        targetRect: CGRect,
        safeTop: CGFloat,
        hideForLyrics: Bool
    ) {
        self.urlString = urlString
        _progressState = ObservedObject(wrappedValue: morph?.progressState ?? PlayerSurfaceGeometry.fullProgressState)
        self.targetRect = targetRect
        self.safeTop = safeTop
        self.hideForLyrics = hideForLyrics
    }

    var body: some View {
        let p = clioClamp01(progressState.progress)
        let mini = PlayerSurfaceGeometry.miniCoverInCard
        let currentRect = clioLerpRect(mini, targetRect, p)
        let w = max(1, currentRect.width)
        let h = max(1, currentRect.height)
        let miniRadius = max(0, PlayerSurfaceGeometry.miniCoverCornerRadius)
        let coverRadius = clioImmersiveCoverCornerRadius(mini: miniRadius, progress: p)
        // 底部羽化遮罩：迷你态（p <= 0.30）保持 100% 实心，后半程平滑羽化融入播放页背景。
        let feather = clioSmoothstep(0.30, 0.94, p)
        // 顶部过渡式模糊与轻柔对比度压暗：随 progress 后半段平滑淡入并在 0.92 前完成收敛，
        // 单段连续梯度跨越 safeTop，杜绝 59pt 水平断层与末帧闪变。
        let topBlurAlpha = Double(clioSmoothstep(0.45, 0.92, p))

        ZStack(alignment: .top) {
            ClioRemoteImage(urlString: urlString, contentMode: .fill, tier: .hero) {
                Color.secondary.opacity(0.14)
            }
            .frame(width: w, height: h)
            .clipped()

            ImmersiveTopProgressiveBlurLayer(
                urlString: urlString,
                width: w,
                height: h,
                safeTop: safeTop,
                opacity: topBlurAlpha
            )

            LinearGradient(
                stops: [
                    .init(color: Color.black.opacity(0.28 * topBlurAlpha), location: 0.0),
                    .init(color: Color.black.opacity(0.11 * topBlurAlpha), location: 0.52),
                    .init(color: .clear, location: 1.0)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(width: w, height: min(h, max(safeTop, 24) + 92))
        }
        .frame(width: w, height: h, alignment: .top)
        .clipShape(RoundedRectangle(cornerRadius: coverRadius, style: .continuous))
        .mask {
            // 底部羽化：白底专辑封面（如「?」）自带一圈约 9% 高的黑白人群边框，
            // 白底与深色边框在封面高度 91% 处形成硬边；旧曲线在该处仍残留约 0.04~0.20
            // 的 alpha，因此把封面自身硬边透成一条水平切缝（并非视图底边/背景接缝）。
            // 把羽化终点提前到 0.88（位于素材硬边 0.91 之上），并保持长连续渐变，
            // 让封面内容在自带边框出现前已完全融入背景；p=0 时所有停靠点仍为白色 100% 实心，
            // 几何、圆角、顶部过渡模糊与 p=0/1 端点均保持不变。
            LinearGradient(
                stops: [
                    .init(color: .white, location: 0.00),
                    .init(color: .white, location: 0.44),
                    .init(color: .white.opacity(Double(clioLerp(1.0, 0.62, feather))), location: 0.62),
                    .init(color: .white.opacity(Double(clioLerp(1.0, 0.24, feather))), location: 0.76),
                    .init(color: .white.opacity(Double(clioLerp(1.0, 0.05, feather))), location: 0.84),
                    .init(color: .white.opacity(Double(clioLerp(1.0, 0.00, feather))), location: 0.88)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        .offset(x: currentRect.minX, y: currentRect.minY)
        .opacity(hideForLyrics ? 0.0 : 1.0)
        .animation(.easeOut(duration: 0.28), value: hideForLyrics)
    }
}

/// 静止态封面锚点：把 GeometryReader 测到的命名空间 frame 写给 @State。
/// 放在 scale / offset 之前，测得的是布局 frame，不会随形变位移漂移。
private struct SurfaceRestingAnchorModifier: ViewModifier {
    let spaceName: String
    @Binding var frame: CGRect
    let isEnabled: Bool

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                let rect = proxy.frame(in: .named(spaceName))
                Color.clear
                    .onAppear {
                        if isEnabled { frame = rect }
                    }
                    .onChange(of: rect) { newRect in
                        if isEnabled { frame = newRect }
                    }
                    .onChange(of: isEnabled) { enabled in
                        if enabled { frame = rect }
                    }
            }
        )
    }
}

extension View {
    func surfaceRestingAnchor(
        spaceName: String,
        frame: Binding<CGRect>,
        isEnabled: Bool
    ) -> some View {
        modifier(SurfaceRestingAnchorModifier(
            spaceName: spaceName,
            frame: frame,
            isEnabled: isEnabled
        ))
    }
}

