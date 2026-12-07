import SwiftUI
import UniformTypeIdentifiers

struct LibraryView: View {
    @EnvironmentObject var appState: AppState
    @State private var showImporter = false

    var body: some View {
        NavigationStack {
            ScrollView {
                if appState.localSongs.isEmpty {
                    VStack(spacing: 14) {
                        ZStack {
                            Circle()
                                .fill(Color.accentColor.opacity(0.12))
                                .frame(width: 74, height: 74)
                            Image(systemName: "music.note.house.fill")
                                .font(.system(size: 32))
                                .foregroundStyle(Color.accentColor)
                        }
                        Text("暂无本地歌曲")
                            .font(.headline)
                        Text("点击右上角“+”从系统“文件”导入 MP3 / FLAC / M4A / WAV")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)

                        Button {
                            showImporter = true
                        } label: {
                            Text("导入本地音乐")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 22)
                                .padding(.vertical, 11)
                                .background(Color.accentColor, in: Capsule())
                        }
                        .buttonStyle(ClioPressScaleButtonStyle())
                        .padding(.top, 4)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 72)
                } else {
                    LazyVStack(spacing: 8) {
                        ForEach(Array(appState.localSongs.enumerated()), id: \.element.id) { idx, song in
                            Button {
                                appState.play(songs: appState.localSongs, startIndex: idx)
                            } label: {
                                HStack(spacing: 12) {
                                    CoverArtworkView(urlString: song.artworkURL, size: 48, cornerRadius: 12)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(song.title)
                                            .font(.body.weight(.semibold))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        Text("\(song.artist) · \(song.durationText)")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    Menu {
                                        Button(role: .destructive) {
                                            appState.deleteLocalSong(song)
                                        } label: {
                                            Label("删除歌曲", systemImage: "trash")
                                        }
                                    } label: {
                                        Image(systemName: "ellipsis")
                                            .foregroundStyle(.secondary)
                                            .frame(width: 32, height: 32)
                                    }
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 10)
                                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                            }
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.98))
                        }
                    }
                    .padding(.horizontal, 18)
                    .padding(.top, 8)
                    .padding(.bottom, appState.currentSong != nil ? 156 : 96)
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("本地")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showImporter = true
                    } label: {
                        Image(systemName: "plus")
                            .font(.body.weight(.semibold))
                    }
                }
            }
            .fileImporter(
                isPresented: $showImporter,
                allowedContentTypes: [.audio, .mp3, .mpeg4Audio, .wav, .aiff],
                allowsMultipleSelection: true
            ) { result in
                if case .success(let urls) = result {
                    Task { await appState.importLocalFiles(urls) }
                }
            }
        }
    }
}
