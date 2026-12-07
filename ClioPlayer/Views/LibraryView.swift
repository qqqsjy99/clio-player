import SwiftUI
import UniformTypeIdentifiers

struct LibraryView: View {
    @EnvironmentObject var appState: AppState
    @State private var showImporter = false

    var body: some View {
        NavigationStack {
            List {
                if appState.localSongs.isEmpty {
                    VStack(spacing: 12) {
                        Image(systemName: "music.note.house")
                            .font(.system(size: 40))
                            .foregroundStyle(.secondary)
                        Text("暂无本地歌曲")
                            .font(.headline)
                        Text("点击右上角“导入”可从“文件”导入 MP3 / FLAC / M4A / WAV")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 40)
                    .listRowSeparator(.hidden)
                } else {
                    ForEach(Array(appState.localSongs.enumerated()), id: \.element.id) { idx, song in
                        Button {
                            appState.play(songs: appState.localSongs, startIndex: idx)
                        } label: {
                            HStack(spacing: 12) {
                                CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 10)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(song.title)
                                        .font(.body.weight(.medium))
                                        .lineLimit(1)
                                    Text("\(song.artist) · \(song.durationText)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                            }
                        }
                        .swipeActions(edge: .trailing) {
                            Button(role: .destructive) {
                                appState.deleteLocalSong(song)
                            } label: {
                                Label("删除", systemImage: "trash")
                            }
                        }
                    }
                }
            }
            .listStyle(.plain)
            .navigationTitle("本地曲库")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showImporter = true
                    } label: {
                        Label("导入", systemImage: "plus")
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
