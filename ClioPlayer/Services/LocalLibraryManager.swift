import AVFoundation
import Foundation

final class LocalLibraryManager {
    static let shared = LocalLibraryManager()

    private let fileManager = FileManager.default
    private var musicDir: URL {
        let dir = fileManager.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("LocalMusic", isDirectory: true)
        if !fileManager.fileExists(atPath: dir.path) {
            try? fileManager.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        return dir
    }

    private var indexURL: URL {
        fileManager.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("local_songs.json")
    }

    func loadSongs() -> [Song] {
        guard let data = try? Data(contentsOf: indexURL),
              let songs = try? JSONDecoder().decode([Song].self, from: data) else {
            return []
        }
        return songs.filter { song in
            guard let name = song.localFileName else { return false }
            return fileManager.fileExists(atPath: musicDir.appendingPathComponent(name).path)
        }
    }

    func saveSongs(_ songs: [Song]) {
        if let data = try? JSONEncoder().encode(songs) {
            try? data.write(to: indexURL, options: .atomic)
        }
    }

    func localFileURL(for song: Song) -> URL? {
        guard let name = song.localFileName else { return nil }
        let url = musicDir.appendingPathComponent(name)
        return fileManager.fileExists(atPath: url.path) ? url : nil
    }

    func importFiles(_ urls: [URL]) async -> [Song] {
        var imported: [Song] = []
        for sourceURL in urls {
            let accessing = sourceURL.startAccessingSecurityScopedResource()
            defer {
                if accessing { sourceURL.stopAccessingSecurityScopedResource() }
            }
            let fileName = sourceURL.lastPathComponent
            let destURL = musicDir.appendingPathComponent(fileName)
            do {
                if fileManager.fileExists(atPath: destURL.path) {
                    try fileManager.removeItem(at: destURL)
                }
                try fileManager.copyItem(at: sourceURL, to: destURL)
                let song = await extractMetadata(from: destURL, fileName: fileName)
                imported.append(song)
            } catch {
                print("[LocalImport] Failed for \(fileName):", error)
            }
        }
        return imported
    }

    func deleteSong(_ song: Song) {
        if let name = song.localFileName {
            try? fileManager.removeItem(at: musicDir.appendingPathComponent(name))
        }
    }

    private func extractMetadata(from url: URL, fileName: String) async -> Song {
        let asset = AVURLAsset(url: url)
        let durationSeconds = (try? await asset.load(.duration).seconds) ?? 0
        let durationMs = Int64(max(0, durationSeconds * 1000))
        var title = url.deletingPathExtension().lastPathComponent
        var artist = "未知歌手"
        var album = "本地音乐"
        var artworkPath = ""

        if let metadata = try? await asset.load(.commonMetadata) {
            for item in metadata {
                guard let key = item.commonKey else { continue }
                switch key {
                case .commonKeyTitle:
                    if let val = try? await item.load(.stringValue), !val.isEmpty { title = val }
                case .commonKeyArtist:
                    if let val = try? await item.load(.stringValue), !val.isEmpty { artist = val }
                case .commonKeyAlbumName:
                    if let val = try? await item.load(.stringValue), !val.isEmpty { album = val }
                case .commonKeyArtwork:
                    if let data = try? await item.load(.dataValue) {
                        let artURL = musicDir.appendingPathComponent("\(fileName).cover.jpg")
                        try? data.write(to: artURL, options: .atomic)
                        artworkPath = artURL.absoluteString
                    }
                default:
                    break
                }
            }
        }

        return Song(
            id: "local:\(fileName)",
            trackId: fileName,
            title: title,
            artist: artist,
            album: album,
            durationMs: durationMs,
            artworkURL: artworkPath,
            provider: .local,
            localFileName: fileName
        )
    }
}
