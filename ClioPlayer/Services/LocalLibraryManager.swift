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
        fileExtension: String,
        artworkData: Data?
    ) async throws -> Song {
        let invalid = CharacterSet(charactersIn: "/\\:?%*|\"<>")
        let cleanTitle = song.title.components(separatedBy: invalid).joined(separator: "_").trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanArtist = song.artist.components(separatedBy: invalid).joined(separator: "_").trimmingCharacters(in: .whitespacesAndNewlines)
        let baseName = [cleanArtist, cleanTitle].filter { !$0.isEmpty }.joined(separator: " - ")
        let safeBase = baseName.isEmpty ? song.trackId : baseName
        let ext = fileExtension.isEmpty ? "mp3" : fileExtension.lowercased()
        let fileName = "\(safeBase) [\(quality.badgeText)].\(ext)"
        let destURL = musicDir.appendingPathComponent(fileName)
        let resolvedAlbum = song.album.isEmpty ? "已下载音乐" : song.album

        if fileManager.fileExists(atPath: destURL.path) {
            try fileManager.removeItem(at: destURL)
        }
        try fileManager.moveItem(at: tempURL, to: destURL)

        // 将完整曲目信息写回音频文件；写入失败不影响下载本身。
        await writeMetadata(
            to: destURL,
            title: song.title,
            artist: song.artist,
            album: resolvedAlbum,
            trackNumber: song.trackNumber,
            artworkData: artworkData
        )

        let asset = AVURLAsset(url: destURL)
        let durSec = CMTimeGetSeconds(asset.duration)
        let resolvedDur = (durSec.isFinite && durSec > 1) ? Int64(durSec * 1000) : song.durationMs

        return Song(
            id: "local:\(fileName)",
            trackId: fileName,
            title: song.title,
            artist: song.artist,
            album: resolvedAlbum,
            durationMs: resolvedDur,
            artworkURL: song.artworkURL,
            provider: .local,
            localFileName: fileName,
            addedAt: Date(),
            trackNumber: song.trackNumber
        )
    }

    // MARK: - Audio Metadata

    private func writeMetadata(
        to url: URL,
        title: String,
        artist: String,
        album: String,
        trackNumber: Int,
        artworkData: Data?
    ) async {
        switch url.pathExtension.lowercased() {
        case "mp3", "flac":
            // AVAssetExportSession 无法为 MP3/FLAC 容器写标签，使用无依赖的标签区重写兜底，
            // 音频帧原样保留，不重新编码。
            let tags = AudioTagWriter.Tags(
                title: title,
                artist: artist,
                album: album,
                trackNumber: trackNumber,
                artwork: artworkData
            )
            do {
                try AudioTagWriter.write(tags: tags, to: url)
            } catch {
                print("[LocalMetadata] Tag write failed for \(url.lastPathComponent):", error)
            }
        default:
            // M4A / MP4 等容器交给 AVAssetExportSession passthrough 导出，
            // 配合 AVMutableMetadataItem 写入元数据，音轨保持原始码流。
            let ok = await exportAVMetadata(
                to: url,
                title: title,
                artist: artist,
                album: album,
                trackNumber: trackNumber,
                artworkData: artworkData
            )
            if !ok {
                print("[LocalMetadata] AV metadata export failed for \(url.lastPathComponent)")
            }
        }
    }

    private func exportAVMetadata(
        to url: URL,
        title: String,
        artist: String,
        album: String,
        trackNumber: Int,
        artworkData: Data?
    ) async -> Bool {
        guard ["m4a", "mp4"].contains(url.pathExtension.lowercased()) else { return false }
        let asset = AVURLAsset(url: url)
        guard let export = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetPassthrough),
              export.supportedFileTypes.contains(.m4a) else {
            return false
        }

        var items: [AVMetadataItem] = []
        let titleItem = AVMutableMetadataItem()
        titleItem.identifier = .commonIdentifierTitle
        titleItem.value = title as NSString
        items.append(titleItem)

        if !artist.isEmpty {
            let artistItem = AVMutableMetadataItem()
            artistItem.identifier = .commonIdentifierArtist
            artistItem.value = artist as NSString
            items.append(artistItem)
        }
        if !album.isEmpty {
            let albumItem = AVMutableMetadataItem()
            albumItem.identifier = .commonIdentifierAlbumName
            albumItem.value = album as NSString
            items.append(albumItem)
        }
        if trackNumber > 0 {
            let trackItem = AVMutableMetadataItem()
            trackItem.identifier = .iTunesMetadataTrackNumber
            trackItem.value = NSNumber(value: trackNumber)
            items.append(trackItem)
        }
        if let artworkData, !artworkData.isEmpty {
            let artworkItem = AVMutableMetadataItem()
            artworkItem.identifier = .commonIdentifierArtwork
            artworkItem.value = artworkData as NSData
            items.append(artworkItem)
        }

        let tempURL = url.deletingLastPathComponent()
            .appendingPathComponent(".clio-meta-\(UUID().uuidString).m4a")
        export.outputURL = tempURL
        export.outputFileType = .m4a
        export.shouldOptimizeForNetworkUse = false
        export.metadata = items

        do {
            try await runExport(export)
        } catch {
            print("[LocalMetadata] Export failed:", error)
            try? fileManager.removeItem(at: tempURL)
            return false
        }

        do {
            _ = try fileManager.replaceItemAt(url, withItemAt: tempURL)
        } catch {
            do {
                try fileManager.removeItem(at: url)
                try fileManager.moveItem(at: tempURL, to: url)
            } catch {
                print("[LocalMetadata] Replace failed:", error)
                try? fileManager.removeItem(at: tempURL)
                return false
            }
        }
        return true
    }

    private func runExport(_ export: AVAssetExportSession) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            export.exportAsynchronously {
                switch export.status {
                case .completed:
                    continuation.resume()
                case .cancelled:
                    continuation.resume(throwing: NSError(
                        domain: "ClioMetadata",
                        code: -2,
                        userInfo: [NSLocalizedDescriptionKey: "元数据导出已取消"]
                    ))
                default:
                    continuation.resume(throwing: export.error ?? NSError(
                        domain: "ClioMetadata",
                        code: -1,
                        userInfo: [NSLocalizedDescriptionKey: "元数据导出失败"]
                    ))
                }
            }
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
        var trackNumber = 0

        if let allMetadata = try? await asset.load(.metadata) {
            for item in allMetadata {
                guard item.identifier == .id3MetadataTrackNumber
                    || item.identifier == .iTunesMetadataTrackNumber else { continue }
                if let number = try? await item.load(.numberValue) {
                    trackNumber = number.intValue
                    break
                }
            }
        }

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
            localFileName: fileName,
            trackNumber: trackNumber
        )
    }
}
