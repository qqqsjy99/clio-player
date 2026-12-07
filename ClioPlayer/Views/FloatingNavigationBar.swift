import SwiftUI

struct ClioFloatingBottomBar: View {
    @Binding var selectedTab: Int
    @Binding var searchOpen: Bool
    @Namespace private var tabNamespace

    private let tabs: [(id: Int, icon: String, label: String)] = [
        (0, "house.fill", "首页"),
        (1, "square.grid.2x2.fill", "云端"),
        (2, "music.note.list", "本地")
    ]

    var body: some View {
        HStack(spacing: 12) {
            // 左侧：悬浮液态玻璃三栏胶囊
            HStack(spacing: 4) {
                ForEach(tabs, id: \.id) { tab in
                    let isSelected = selectedTab == tab.id && !searchOpen
                    Button {
                        withAnimation(ClioSpring.snappy) {
                            searchOpen = false
                            selectedTab = tab.id
                        }
                    } label: {
                        VStack(spacing: 2) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 18, weight: isSelected ? .semibold : .regular))
                            Text(tab.label)
                                .font(.system(size: 10, weight: isSelected ? .semibold : .medium))
                        }
                        .foregroundStyle(isSelected ? .primary : .secondary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .background {
                            if isSelected {
                                Capsule()
                                    .fill(Color.primary.opacity(0.11))
                                    .matchedGeometryEffect(id: "active-tab-pill", in: tabNamespace)
                            }
                        }
                    }
                    .buttonStyle(ClioPressScaleButtonStyle(scale: 0.94))
                }
            }
            .padding(5)
            .frame(height: 58)
            .clioGlass(Capsule(), shadowRadius: 16, tintOpacity: 0.14)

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
                    .clioGlass(Circle(), shadowRadius: 16, tintOpacity: 0.14)
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
        }
        .frame(maxWidth: 420)
        .padding(.horizontal, 18)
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
        .clioGlass(RoundedRectangle(cornerRadius: 26, style: .continuous), shadowRadius: 16, tintOpacity: 0.16)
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
