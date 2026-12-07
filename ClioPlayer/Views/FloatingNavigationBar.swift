import SwiftUI

struct ClioFloatingBottomBar: View {
    @EnvironmentObject var appState: AppState
    @Binding var selectedTab: Int
    @Binding var searchOpen: Bool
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
        let style = appState.settings.navigationStyle
        if style.isFloating {
            floatingBar(style: style)
        } else {
            dockedBar(style: style)
        }
    }

    private func floatingBar(style: NavigationBarStyle) -> some View {
        let mat = appState.settings.navMaterial
        let disableMat = appState.settings.disableAdvancedMaterial
        let corner = style == .harmonyOsFloating ? min(20, mat.cornerRadius) : mat.cornerRadius
        let tintAlpha = disableMat ? 0.92 : mat.surfaceAlpha

        return HStack(spacing: 12) {
            // 左侧：悬浮胶囊导航栏
            HStack(spacing: 4) {
                ForEach(visibleTabs, id: \.id) { tab in
                    tabButton(tab: tab, isDocked: false)
                }
            }
            .padding(5)
            .frame(height: 58)
            .background {
                if disableMat {
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .fill(Color(.secondarySystemGroupedBackground))
                        .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
                } else {
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .fill(.ultraThinMaterial)
                        .overlay(
                            RoundedRectangle(cornerRadius: corner, style: .continuous)
                                .fill(Color(.systemBackground).opacity(tintAlpha))
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: corner, style: .continuous)
                                .strokeBorder(
                                    LinearGradient(
                                        colors: [
                                            Color.white.opacity(mat.highlightAlpha),
                                            Color.white.opacity(mat.highlightAlpha * 0.25)
                                        ],
                                        startPoint: .topLeading,
                                        endPoint: .bottomTrailing
                                    ),
                                    lineWidth: style == .liquidGlass ? 0.9 : 0.6
                                )
                        )
                        .shadow(color: .black.opacity(0.14), radius: 16, y: 6)
                }
            }

            // 右侧：独立悬浮圆形搜索 / 关闭按钮
            Button {
                withAnimation(ClioSpring.snappy) {
                    searchOpen.toggle()
                }
            } label: {
                Image(systemName: searchOpen ? "xmark" : "magnifyingglass")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(.primary)
                    .rotationEffect(.degrees(searchOpen ? 90 : 0))
                    .frame(width: 58, height: 58)
                    .background {
                        if disableMat {
                            Circle()
                                .fill(Color(.secondarySystemGroupedBackground))
                                .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
                        } else {
                            Circle()
                                .fill(.ultraThinMaterial)
                                .overlay(Circle().fill(Color(.systemBackground).opacity(tintAlpha)))
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color.white.opacity(mat.highlightAlpha * 0.8), lineWidth: 0.8)
                                )
                                .shadow(color: .black.opacity(0.14), radius: 16, y: 6)
                        }
                    }
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
        }
        .frame(maxWidth: 420)
        .padding(.horizontal, 18)
    }

    private func dockedBar(style: NavigationBarStyle) -> some View {
        HStack(spacing: 6) {
            ForEach(visibleTabs, id: \.id) { tab in
                tabButton(tab: tab, isDocked: true)
            }
            Button {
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

    private func tabButton(tab: (id: Int, icon: String, label: String), isDocked: Bool) -> some View {
        let isSelected = selectedTab == tab.id && !searchOpen
        let labelMode = appState.settings.navigationLabels

        return Button {
            withAnimation(ClioSpring.snappy) {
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
            .background {
                if isSelected {
                    Capsule()
                        .fill(isDocked ? Color.accentColor.opacity(0.14) : Color.primary.opacity(0.11))
                        .matchedGeometryEffect(id: "active-tab-pill", in: tabNamespace)
                }
            }
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.94))
    }
}

struct ClioMiniPlayerBar: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    let onExpand: () -> Void

    @State private var dragX: CGFloat = 0

    var body: some View {
        let previewForward = dragX < -10
        let previewSong = dragX == 0 ? nil : appState.adjacentSong(forward: previewForward)
        let progress = min(1.0, abs(dragX) / 110.0)
        let disableMat = appState.settings.disableAdvancedMaterial

        HStack(spacing: 12) {
            ZStack {
                CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 12)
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

            HStack(spacing: 6) {
                Button {
                    appState.audio.togglePlayPause()
                } label: {
                    Image(systemName: appState.audio.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 38, height: 38)
                        .contentShape(Rectangle())
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.86))

                Button {
                    appState.playNext()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 34, height: 38)
                        .contentShape(Rectangle())
                }
                .buttonStyle(ClioPressScaleButtonStyle(scale: 0.86))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background {
            if disableMat {
                RoundedRectangle(cornerRadius: 26, style: .continuous)
                    .fill(Color(.secondarySystemGroupedBackground))
                    .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
            } else {
                RoundedRectangle(cornerRadius: 26, style: .continuous)
                    .fill(.ultraThinMaterial)
                    .overlay(
                        RoundedRectangle(cornerRadius: 26, style: .continuous)
                            .fill(Color(.systemBackground).opacity(appState.settings.navMaterial.surfaceAlpha))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 26, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.32), lineWidth: 0.7)
                    )
                    .shadow(color: .black.opacity(0.14), radius: 16, y: 6)
            }
        }
        .frame(maxWidth: 420)
        .padding(.horizontal, 18)
        .contentShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
        .onTapGesture(perform: onExpand)
        .gesture(
            DragGesture(minimumDistance: 12)
                .onChanged { value in
                    dragX = max(-140, min(140, value.translation.width))
                }
                .onEnded { value in
                    if value.translation.width < -62 {
                        appState.playNext()
                    } else if value.translation.width > 62 {
                        appState.playPrevious()
                    }
                    withAnimation(ClioSpring.snappy) {
                        dragX = 0
                    }
                }
        )
    }
}
