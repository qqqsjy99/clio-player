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
                var song = await extractMetadata(from: destURL, fileName: fileName)
                song.addedAt = song.addedAt ?? Date()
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
            let lrcName = (name as NSString).deletingPathExtension + ".lrc"
            try? fileManager.removeItem(at: musicDir.appendingPathComponent(lrcName))
        }
    }

    func saveLyrics(_ lines: [LyricLine], for fileName: String) {
        guard !lines.isEmpty else { return }
        let body = lines.map { line -> String in
            let total = max(0, Double(line.timeMs) / 1000.0)
            let minutes = Int(total) / 60
            let seconds = Int(total) % 60
            let centis = Int((total - floor(total)) * 100)
            return String(format: "[%02d:%02d.%02d]%@", minutes, seconds, centis, line.text)
        }.joined(separator: "\n")
        let lrcName = (fileName as NSString).deletingPathExtension + ".lrc"
        try? body.write(
            to: musicDir.appendingPathComponent(lrcName),
            atomically: true,
            encoding: .utf8
        )
    }

    func saveDownloadedTrack(
        from tempURL: URL,
        song: Song,
        quality: StreamQuality,
        fileExtension: String
    ) throws -> Song {
        let invalid = CharacterSet(charactersIn: "/\\:?%*|\"<>")
        let cleanTitle = song.title.components(separatedBy: invalid).joined(separator: "_").trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanArtist = song.artist.components(separatedBy: invalid).joined(separator: "_").trimmingCharacters(in: .whitespacesAndNewlines)
        let baseName = [cleanArtist, cleanTitle].filter { !$0.isEmpty }.joined(separator: " - ")
        let safeBase = baseName.isEmpty ? song.trackId : baseName
        let ext = fileExtension.isEmpty ? "mp3" : fileExtension.lowercased()
        let fileName = "\(safeBase) [\(quality.badgeText)].\(ext)"
        let destURL = musicDir.appendingPathComponent(fileName)

        if fileManager.fileExists(atPath: destURL.path) {
            try fileManager.removeItem(at: destURL)
        }
        try fileManager.moveItem(at: tempURL, to: destURL)

        let asset = AVURLAsset(url: destURL)
        let durSec = CMTimeGetSeconds(asset.duration)
        let resolvedDur = (durSec.isFinite && durSec > 1) ? Int64(durSec * 1000) : song.durationMs

        return Song(
            id: "local:\(fileName)",
            trackId: fileName,
            title: song.title,
            artist: song.artist,
            album: song.album.isEmpty ? "已下载音乐" : song.album,
            durationMs: resolvedDur,
            artworkURL: song.artworkURL,
            provider: .local,
            localFileName: fileName,
            addedAt: Date()
        )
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
