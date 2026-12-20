import SwiftUI

struct ClioFloatingBottomBar: View {
    @EnvironmentObject var appState: AppState
    @Binding var selectedTab: Int
    @Binding var searchOpen: Bool
    @Namespace private var tabNamespace
    @State private var dragDeltaX: CGFloat = 0
    @State private var isDraggingPill = false

    private var visibleTabs: [(id: Int, icon: String, label: String)] {
        if appState.settings.cloudDisabled {
            return [
                (0, "house.fill", "首页"),
                (2, "music.note.list", "本地")
            ]
        }
        return [
            (0, "house.fill", "首页"),
            (1, "square.grid.2x2.fill", "云端"),
            (2, "music.note.list", "本地")
        ]
    }

    var body: some View {
        let style = appState.settings.navigationStyle
        if style.isFloating {
            floatingBar(style: style)
        } else {
            dockedBar(style: style)
        }
    }

    private func floatingBar(style: NavigationBarStyle) -> some View {
        let mat = appState.settings.activeNavMaterial
        let disableMat = appState.settings.disableAdvancedMaterial
        let corner = style == .harmonyOsFloating ? min(22, mat.cornerRadius) : mat.cornerRadius
        let shape = RoundedRectangle(cornerRadius: corner, style: .continuous)

        return ClioGlassContainer(spacing: 12) {
            HStack(spacing: 12) {
                // 左侧：支持点击 + 左右拖动水滴切换的液态玻璃胶囊导航栏
                GeometryReader { barGeo in
                    let count = max(1, visibleTabs.count)
                    let tabW = (barGeo.size.width - 10) / CGFloat(count)
                    let currentIdx = visibleTabs.firstIndex(where: { $0.id == selectedTab }) ?? 0

                    ZStack(alignment: .leading) {
                        // 悬浮跟手液态玻璃选中水滴（拖动时拉伸透明放大折射）
                        if !searchOpen {
                            Capsule()
                                .fill(
                                    LinearGradient(
                                        colors: [
                                            Color.white.opacity(isDraggingPill ? 0.55 : 0.38),
                                            Color.primary.opacity(mat.selectedPillAlpha)
                                        ],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )
                                .overlay(
                                    Capsule()
                                        .strokeBorder(
                                            LinearGradient(
                                                colors: [Color.white.opacity(0.85), Color.white.opacity(0.18)],
                                                startPoint: .topLeading,
                                                endPoint: .bottomTrailing
                                            ),
                                            lineWidth: 1.0
                                        )
                                )
                                .shadow(color: Color.black.opacity(0.10), radius: isDraggingPill ? 8 : 4, y: 2)
                                .frame(width: tabW, height: 48)
                                .scaleEffect(x: isDraggingPill ? 1.08 : 1.0, y: isDraggingPill ? 1.06 : 1.0)
                                .offset(x: max(0, min(barGeo.size.width - 10 - tabW, CGFloat(currentIdx) * tabW + dragDeltaX)))
                                .animation(ClioSpring.liquid, value: selectedTab)
                                .animation(ClioSpring.snappy, value: isDraggingPill)
                        }

                        HStack(spacing: 0) {
                            ForEach(visibleTabs, id: \.id) { tab in
                                tabButton(tab: tab, isDocked: false)
                            }
                        }
                    }
                    .padding(5)
                    .contentShape(shape)
                    .simultaneousGesture(
                        DragGesture(minimumDistance: 10)
                            .onChanged { value in
                                isDraggingPill = true
                                dragDeltaX = value.translation.width
                            }
                            .onEnded { value in
                                let predicted = CGFloat(currentIdx) * tabW + value.predictedEndTranslation.width
                                let targetIdx = max(0, min(count - 1, Int(round(predicted / max(1, tabW)))))
                                if visibleTabs.indices.contains(targetIdx) {
                                    ClioHaptics.selection()
                                    withAnimation(ClioSpring.liquid) {
                                        searchOpen = false
                                        selectedTab = visibleTabs[targetIdx].id
                                    }
                                }
                                withAnimation(ClioSpring.liquid) {
                                    dragDeltaX = 0
                                    isDraggingPill = false
                                }
                            }
                    )
                }
                .frame(height: 58)
                .clioLiquidGlass(
                    shape,
                    config: mat,
                    style: style,
                    disableAdvancedMaterial: disableMat,
                    shadowRadius: 18,
                    isPressed: isDraggingPill
                )

                // 右侧：独立悬浮圆形搜索 / 关闭按钮
                Button {
                    ClioHaptics.light()
                    withAnimation(ClioSpring.liquid) {
                        searchOpen.toggle()
                    }
                } label: {
                    Image(systemName: searchOpen ? "xmark" : "magnifyingglass")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(.primary)
                        .rotationEffect(.degrees(searchOpen ? 90 : 0))
                        .frame(width: 58, height: 58)
                        .contentShape(Circle())
                        .clioLiquidGlass(
                            Circle(),
                            config: mat,
                            style: style,
                            disableAdvancedMaterial: disableMat,
                            shadowRadius: 18
                        )
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                .accessibilityLabel(searchOpen ? "关闭搜索" : "搜索")
                .accessibilityIdentifier("bottom-search")
            }
        }
        .frame(maxWidth: 420)
        .padding(.horizontal, 18)
    }

    private func dockedBar(style: NavigationBarStyle) -> some View {
        HStack(spacing: 6) {
            ForEach(visibleTabs, id: \.id) { tab in
                tabButton(tab: tab, isDocked: true, pillAlpha: 0.14)
            }
            Button {
                ClioHaptics.light()
                withAnimation(ClioSpring.snappy) {
                    searchOpen.toggle()
                }
            } label: {
                VStack(spacing: 2) {
                    Image(systemName: searchOpen ? "xmark" : "magnifyingglass")
                        .font(.system(size: 18, weight: searchOpen ? .semibold : .regular))
                    if appState.settings.navigationLabels != .iconOnly {
                        Text(searchOpen ? "关闭" : "搜索")
                            .font(.system(size: 10, weight: .medium))
                    }
                }
                .foregroundStyle(searchOpen ? Color.accentColor : .secondary)
                .frame(maxWidth: .infinity)
                .frame(height: 50)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.94))
            .accessibilityLabel(searchOpen ? "关闭搜索" : "搜索")
            .accessibilityIdentifier("bottom-search")
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity)
        .background {
            if appState.settings.disableAdvancedMaterial || style == .one {
                Color(.secondarySystemGroupedBackground)
                    .ignoresSafeArea(edges: .bottom)
            } else {
                Rectangle()
                    .fill(.ultraThinMaterial)
                    .ignoresSafeArea(edges: .bottom)
            }
        }
        .overlay(alignment: .top) {
            Divider().opacity(0.5)
        }
    }

    private func tabButton(tab: (id: Int, icon: String, label: String), isDocked: Bool, pillAlpha: Double = 0.14) -> some View {
        let isSelected = selectedTab == tab.id && !searchOpen
        let labelMode = appState.settings.navigationLabels

        return Button {
            ClioHaptics.selection()
            withAnimation(ClioSpring.liquid) {
                searchOpen = false
                selectedTab = tab.id
            }
        } label: {
            VStack(spacing: 2) {
                if labelMode != .textOnly {
                    Image(systemName: tab.icon)
                        .font(.system(size: labelMode == .iconOnly ? 21 : 18, weight: isSelected ? .semibold : .regular))
                }
                if labelMode != .iconOnly {
                    Text(tab.label)
                        .font(.system(size: labelMode == .textOnly ? 14 : 10, weight: isSelected ? .semibold : .medium))
                }
            }
            .foregroundStyle(isSelected ? (isDocked ? Color.accentColor : .primary) : .secondary)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .contentShape(Rectangle())
            .background {
                if isSelected && isDocked {
                    Capsule()
                        .fill(Color.accentColor.opacity(pillAlpha))
                        .matchedGeometryEffect(id: "active-tab-pill", in: tabNamespace)
                }
            }
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.93))
        .accessibilityLabel(tab.label)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

// MARK: - 横屏 / 宽屏左侧分栏导航
// 与底栏完全分离：导航固定在左栏，迷你播放条只悬浮在右栏内容底部，两者不会重叠。
struct ClioLandscapeSidebar: View {
    @EnvironmentObject var appState: AppState
    @Binding var selectedTab: Int
    @Binding var searchOpen: Bool
    let onOpenSettings: () -> Void
    @Namespace private var tabNamespace

    private var visibleTabs: [(id: Int, icon: String, label: String)] {
        if appState.settings.cloudDisabled {
            return [
                (0, "house.fill", "首页"),
                (2, "music.note.list", "本地")
            ]
        }
        return [
            (0, "house.fill", "首页"),
            (1, "square.grid.2x2.fill", "云端"),
            (2, "music.note.list", "本地")
        ]
    }

    var body: some View {
        let mat = appState.settings.activeNavMaterial
        let style = appState.settings.navigationStyle
        let disableMat = appState.settings.disableAdvancedMaterial
        let labelMode = appState.settings.navigationLabels

        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 10) {
                Image("clio_logo")
                    .resizable()
                    .scaledToFill()
                    .frame(width: 34, height: 34)
                    .clipShape(Circle())
                    .overlay(Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 1))
                VStack(alignment: .leading, spacing: 1) {
                    Text("Clio Player")
                        .font(.headline)
                        .lineLimit(1)
                    Text("音乐播放器")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 6)
            .padding(.top, 2)

            VStack(spacing: 4) {
                ForEach(visibleTabs, id: \.id) { tab in
                    sidebarButton(
                        icon: tab.icon,
                        label: tab.label,
                        selected: selectedTab == tab.id && !searchOpen,
                        labelMode: labelMode
                    ) {
                        ClioHaptics.selection()
                        withAnimation(ClioSpring.liquid) {
                            searchOpen = false
                            selectedTab = tab.id
                        }
                    }
                }
            }
            .padding(6)
            .clioLiquidGlass(
                RoundedRectangle(cornerRadius: 22, style: .continuous),
                config: mat,
                style: style,
                disableAdvancedMaterial: disableMat,
                shadowRadius: 14
            )

            sidebarButton(
                icon: searchOpen ? "xmark" : "magnifyingglass",
                label: searchOpen ? "关闭搜索" : "搜索",
                selected: searchOpen,
                labelMode: labelMode,
                action: {
                    ClioHaptics.light()
                    withAnimation(ClioSpring.liquid) {
                        searchOpen.toggle()
                    }
                }
            )
            .accessibilityIdentifier("sidebar-search")
            .padding(6)
            .clioLiquidGlass(
                RoundedRectangle(cornerRadius: 22, style: .continuous),
                config: mat,
                style: style,
                disableAdvancedMaterial: disableMat,
                shadowRadius: 14
            )

            Spacer(minLength: 12)

            Button(action: onOpenSettings) {
                HStack(spacing: 10) {
                    Image(systemName: "gearshape.fill")
                        .font(.system(size: 16, weight: .medium))
                        .frame(width: 26)
                    if labelMode != .iconOnly {
                        Text("设置")
                            .font(.subheadline.weight(.medium))
                    }
                    Spacer(minLength: 0)
                }
                .foregroundStyle(.secondary)
                .padding(.horizontal, 12)
                .frame(height: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
            .accessibilityLabel("设置")
            .accessibilityIdentifier("sidebar-settings")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 12)
        .frame(maxHeight: .infinity)
        .background {
            if disableMat {
                Color(.secondarySystemGroupedBackground)
                    .ignoresSafeArea()
            } else {
                Rectangle()
                    .fill(.ultraThinMaterial)
                    .ignoresSafeArea()
            }
        }
        .overlay(alignment: .trailing) {
            Divider().opacity(0.5)
        }
    }

    private func sidebarButton(
        icon: String,
        label: String,
        selected: Bool,
        labelMode: NavigationLabelMode,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 18, weight: selected ? .semibold : .regular))
                    .frame(width: 26, alignment: .center)
                if labelMode != .iconOnly {
                    Text(label)
                        .font(.system(size: labelMode == .textOnly ? 15 : 14, weight: selected ? .semibold : .medium))
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .foregroundStyle(selected ? Color.primary : Color.secondary)
            .padding(.horizontal, 12)
            .frame(height: 46)
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .background {
                if selected {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(Color.primary.opacity(0.11))
                        .matchedGeometryEffect(id: "landscape-active-pill", in: tabNamespace)
                }
            }
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

struct ClioMiniPlayerBar: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.colorScheme) private var inheritedColorScheme
    let audio: AudioPlayerManager
    let song: Song
    @ObservedObject var morph: PlayerMorphModel
    let onExpand: () -> Void

    @State private var dragX: CGFloat = 0
    @State private var artworkLuminance: Double?

    /// 与原生液态玻璃配件一致：按当前封面亮度切换局部配色，保证迷你条文字对比度。
    private var contrastScheme: ColorScheme {
        guard let artworkLuminance else { return inheritedColorScheme }
        return artworkLuminance > 0.56 ? .light : .dark
    }

    private var contrastScrim: Color {
        contrastScheme == .light ? Color.white.opacity(0.68) : Color.black.opacity(0.58)
    }

    var body: some View {
        let previewForward = dragX < -10
        let previewSong = dragX == 0 ? nil : appState.adjacentSong(forward: previewForward)
        let progress = min(1.0, abs(dragX) / 110.0)
        let mat = appState.settings.activeNavMaterial
        let disableMat = appState.settings.disableAdvancedMaterial

        HStack(spacing: 12) {
            HStack(spacing: 12) {
                ZStack {
                    CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 12)
                        .reportMiniCoverFrame(to: morph, cornerRadius: 12)
                        .opacity(1.0 - progress * 0.65)
                        .offset(x: dragX * 0.25)

                    if let next = previewSong {
                        CoverArtworkView(urlString: next.artworkURL, size: 46, cornerRadius: 12)
                            .opacity(progress)
                            .scaleEffect(0.88 + 0.12 * progress)
                    }
                }
                .frame(width: 46, height: 46)

                ZStack(alignment: .leading) {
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
                    .opacity(1.0 - progress * 0.85)
                    .offset(x: dragX * 0.35)

                    if let next = previewSong {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(next.title)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Text(next.artist)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        .opacity(progress)
                        .offset(x: (previewForward ? 26 : -26) * (1.0 - progress))
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .clipped()
            }
            .contentShape(Rectangle())
            .onTapGesture {
                ClioHaptics.light()
                onExpand()
            }
            .gesture(
                DragGesture(minimumDistance: 14)
                    .onChanged { value in
                        dragX = max(-140, min(140, value.translation.width))
                    }
                    .onEnded { value in
                        if value.translation.width < -62 {
                            ClioHaptics.medium()
                            appState.playNext()
                        } else if value.translation.width > 62 {
                            ClioHaptics.medium()
                            appState.playPrevious()
                        }
                        withAnimation(ClioSpring.liquid) {
                            dragX = 0
                        }
                    }
            )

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
        .background(contrastScrim, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .clioLiquidGlass(
            RoundedRectangle(cornerRadius: 26, style: .continuous),
            config: mat,
            style: appState.settings.navigationStyle,
            disableAdvancedMaterial: disableMat,
            shadowRadius: 16
        )
        .frame(maxWidth: 420)
        .reportMiniBarFrame(to: morph, cornerRadius: 26, style: .floatingCard)
        .padding(.horizontal, 18)
        .opacity(morph.miniBarOpacity)
        .allowsHitTesting(!morph.isPresenting)
        .environment(\.colorScheme, contrastScheme)
        .task(id: song.artworkURL) {
            artworkLuminance = await ArtworkPaletteCache.shared.artworkLuminance(for: song.artworkURL)
        }
    }
}
