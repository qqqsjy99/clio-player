import SwiftUI

struct SearchView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(SearchScope.allCases) { scope in
                            Button {
                                appState.searchScope = scope
                                appState.performSearch()
                            } label: {
                                Text(scope.title)
                                    .font(.subheadline.weight(appState.searchScope == scope ? .semibold : .regular))
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(
                                        appState.searchScope == scope
                                            ? Color.accentColor.opacity(0.16)
                                            : Color.secondary.opacity(0.1),
                                        in: Capsule()
                                    )
                                    .foregroundStyle(appState.searchScope == scope ? Color.accentColor : .primary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }

                if appState.isSearching {
                    Spacer()
                    ProgressView("搜索中…")
                    Spacer()
                } else if appState.searchResults.isEmpty {
                    Spacer()
                    Text(appState.searchQuery.isEmpty ? "输入歌名或歌手开始搜索" : "没有找到匹配歌曲")
                        .foregroundStyle(.secondary)
                    Spacer()
                } else {
                    List {
                        ForEach(Array(appState.searchResults.enumerated()), id: \.element.id) { idx, song in
                            Button {
                                appState.play(songs: appState.searchResults, startIndex: idx)
                            } label: {
                                HStack(spacing: 12) {
                                    CoverArtworkView(urlString: song.artworkURL, size: 46, cornerRadius: 10)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(song.title)
                                            .font(.body.weight(.medium))
                                            .lineLimit(1)
                                        Text("\(song.artist) · \(song.provider.displayName)")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    Text(song.durationText)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    .listStyle(.plain)
                    .padding(.bottom, appState.currentSong != nil ? 64 : 0)
                }
            }
            .navigationTitle("搜索")
            .searchable(text: $appState.searchQuery, prompt: "搜索歌曲、歌手")
            .onChange(of: appState.searchQuery) { _ in
                appState.performSearch()
            }
        }
    }
}
