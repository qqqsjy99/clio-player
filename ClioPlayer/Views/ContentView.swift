import SwiftUI

struct ContentView: View {
    @EnvironmentObject var appState: AppState
    @State private var selectedTab = 0
    @State private var showFullPlayer = false

    var body: some View {
        ZStack(alignment: .bottom) {
            TabView(selection: $selectedTab) {
                HomeView()
                    .tabItem {
                        Label("首页", systemImage: "house.fill")
                    }
                    .tag(0)

                LibraryView()
                    .tabItem {
                        Label("曲库", systemImage: "music.note.list")
                    }
                    .tag(1)

                SearchView()
                    .tabItem {
                        Label("搜索", systemImage: "magnifyingglass")
                    }
                    .tag(2)

                SettingsView()
                    .tabItem {
                        Label("设置", systemImage: "gearshape.fill")
                    }
                    .tag(3)
            }

            if let song = appState.currentSong {
                MiniPlayerBar(song: song, onTap: { showFullPlayer = true })
                    .padding(.bottom, 54)
                    .padding(.horizontal, 12)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .sheet(isPresented: $showFullPlayer) {
            PlayerView()
                .environmentObject(appState)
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

struct MiniPlayerBar: View {
    @EnvironmentObject var appState: AppState
    let song: Song
    let onTap: () -> UnitWrapper
    @State private var dragOffsetX: CGFloat = 0

    typealias UnitWrapper = () -> Void

    var body: some View {
        HStack(spacing: 12) {
            CoverArtworkView(urlString: song.artworkURL, size: 42, cornerRadius: 10)
            VStack(alignment: .leading, spacing: 2) {
                Text(song.title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Text(song.artist)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer()
            Button {
                appState.audio.togglePlayPause()
            } label: {
                Image(systemName: appState.audio.isPlaying ? "pause.fill" : "play.fill")
                    .font(.title3)
                    .frame(width: 34, height: 34)
            }
            .buttonStyle(.plain)

            Button {
                appState.playNext()
            } label: {
                Image(systemName: "forward.fill")
                    .font(.body)
                    .frame(width: 30, height: 30)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
        .offset(x: dragOffsetX * 0.35)
        .onTapGesture(perform: onTap)
        .gesture(
            DragGesture(minimumDistance: 16)
                .onChanged { value in
                    dragOffsetX = value.translation.width
                }
                .onEnded { value in
                    if value.translation.width < -55 {
                        appState.playNext()
                    } else if value.translation.width > 55 {
                        appState.playPrevious()
                    }
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) {
                        dragOffsetX = 0
                    }
                }
        )
    }
}

struct CoverArtworkView: View {
    let urlString: String
    let size: CGFloat
    var cornerRadius: CGFloat = 12

    var body: some View {
        Group {
            if let url = URL(string: urlString), !urlString.isEmpty {
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let image):
                        image
                            .resizable()
                            .scaledToFill()
                    default:
                        placeholder
                    }
                }
            } else {
                placeholder
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }

    private var placeholder: some View {
        ZStack {
            LinearGradient(
                colors: [Color.accentColor.opacity(0.22), Color.secondary.opacity(0.14)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            Image(systemName: "music.note")
                .font(.system(size: size * 0.36))
                .foregroundStyle(.secondary)
        }
    }
}
