import Foundation

/// 无第三方依赖的 MP3 / FLAC 标签写入器。
///
/// AVFoundation 的 `AVAssetExportSession` 只能为 MPEG-4 / QuickTime 容器写入
/// `AVMutableMetadataItem` 元数据，无法直接给 MP3（ID3）与 FLAC（Vorbis Comment）
/// 打标签。这里作为兜底实现：只重写标签区，音频帧原样复制，不重新编码，
/// 因此下载音质与原始码流完全一致。
enum AudioTagWriter {
    struct Tags {
        var title: String
        var artist: String
        var album: String
        var trackNumber: Int
        var artwork: Data?
    }

    enum WriteError: LocalizedError {
        case unsupportedFormat
        case malformedFile

        var errorDescription: String? {
            switch self {
            case .unsupportedFormat: return "不支持的标签格式"
            case .malformedFile: return "音频文件结构异常，无法写入标签"
            }
        }
    }

    static func write(tags: Tags, to url: URL) throws {
        switch url.pathExtension.lowercased() {
        case "mp3":
            try writeID3(tags: tags, to: url)
        case "flac":
            try writeFLAC(tags: tags, to: url)
        default:
            throw WriteError.unsupportedFormat
        }
    }

    // MARK: - ID3v2.4 (MP3)

    private static func writeID3(tags: Tags, to url: URL) throws {
        let data = try Data(contentsOf: url)
        guard data.count >= 10 else { throw WriteError.malformedFile }

        var audioStart = 0
        if data[0] == 0x49, data[1] == 0x44, data[2] == 0x33 {
            let size = syncSafeSize(data, offset: 6)
            let flags = data[5]
            let footer = (flags & 0x10) != 0 ? 10 : 0
            let total = 10 + size + footer
            guard total <= data.count else { throw WriteError.malformedFile }
            audioStart = total
        }

        var frames = Data()
        func appendFrame(_ identifier: String, _ payload: Data) {
            frames.append(contentsOf: identifier.utf8)
            frames.append(contentsOf: syncSafeBytes(payload.count))
            frames.append(contentsOf: [0, 0])
            frames.append(payload)
        }
        func appendText(_ identifier: String, _ value: String) {
            guard !value.isEmpty else { return }
            var payload = Data([3]) // UTF-8
            payload.append(contentsOf: value.utf8)
            appendFrame(identifier, payload)
        }

        appendText("TIT2", tags.title)
        appendText("TPE1", tags.artist)
        appendText("TALB", tags.album)
        if tags.trackNumber > 0 {
            appendText("TRCK", "\(tags.trackNumber)")
        }
        if let artwork = tags.artwork, !artwork.isEmpty {
            var payload = Data([3]) // UTF-8
            payload.append(contentsOf: coverMIME(artwork).utf8)
            payload.append(0)
            payload.append(3) // 封面（Front Cover）
            payload.append(0) // 空描述
            payload.append(artwork)
            appendFrame("APIC", payload)
        }

        var output = Data("ID3".utf8)
        output.append(contentsOf: [4, 0, 0])
        output.append(contentsOf: syncSafeBytes(frames.count))
        output.append(frames)
        output.append(data.subdata(in: audioStart..<data.count))
        try output.write(to: url, options: .atomic)
    }

    // MARK: - Vorbis Comment + Picture (FLAC)

    private static func writeFLAC(tags: Tags, to url: URL) throws {
        let data = try Data(contentsOf: url)
        guard data.count > 8, data.prefix(4) == Data("fLaC".utf8) else { throw WriteError.malformedFile }

        var position = 4
        var blocks: [(type: UInt8, payload: Data)] = []
        var reachedLastBlock = false

        while position + 4 <= data.count {
            let header = data[position]
            let isLast = (header & 0x80) != 0
            let type = header & 0x7f
            let length = (Int(data[position + 1]) << 16)
                | (Int(data[position + 2]) << 8)
                | Int(data[position + 3])
            guard position + 4 + length <= data.count else { throw WriteError.malformedFile }
            let payload = data.subdata(in: (position + 4)..<(position + 4 + length))
            // 丢弃旧的 VORBIS_COMMENT(4) 与 PICTURE(6)，用新内容替换。
            if type != 4, type != 6 {
                blocks.append((type, payload))
            }
            position += 4 + length
            if isLast {
                reachedLastBlock = true
                break
            }
        }
        guard reachedLastBlock, blocks.first?.type == 0 else { throw WriteError.malformedFile }
        let audio = data.subdata(in: position..<data.count)

        var comments: [String] = []
        if !tags.title.isEmpty { comments.append("TITLE=\(tags.title)") }
        if !tags.artist.isEmpty { comments.append("ARTIST=\(tags.artist)") }
        if !tags.album.isEmpty { comments.append("ALBUM=\(tags.album)") }
        if tags.trackNumber > 0 { comments.append("TRACKNUMBER=\(tags.trackNumber)") }

        let vendor = "ClioPlayer"
        var commentBlock = Data()
        appendLE32(&commentBlock, UInt32(vendor.utf8.count))
        commentBlock.append(contentsOf: vendor.utf8)
        appendLE32(&commentBlock, UInt32(comments.count))
        for comment in comments {
            let bytes = Data(comment.utf8)
            appendLE32(&commentBlock, UInt32(bytes.count))
            commentBlock.append(bytes)
        }

        var pictureBlock: Data?
        if let artwork = tags.artwork, !artwork.isEmpty {
            var picture = Data()
            appendBE32(&picture, 3) // 封面（Front Cover）
            let mime = Data(coverMIME(artwork).utf8)
            appendBE32(&picture, UInt32(mime.count))
            picture.append(mime)
            appendBE32(&picture, 0) // 空描述
            appendBE32(&picture, 0) // width
            appendBE32(&picture, 0) // height
            appendBE32(&picture, 0) // depth
            appendBE32(&picture, 0) // colors
            appendBE32(&picture, UInt32(artwork.count))
            picture.append(artwork)
            pictureBlock = picture
        }

        var outputBlocks: [(type: UInt8, payload: Data)] = []
        outputBlocks.append(blocks[0]) // STREAMINFO 必须保持第一块
        outputBlocks.append((4, commentBlock))
        if let pictureBlock {
            outputBlocks.append((6, pictureBlock))
        }
        outputBlocks.append(contentsOf: blocks.dropFirst())

        var output = Data("fLaC".utf8)
        for (index, block) in outputBlocks.enumerated() {
            let isLast = index == outputBlocks.count - 1
            let length = block.payload.count
            let header: [UInt8] = [
                (isLast ? 0x80 : 0x00) | (block.type & 0x7f),
                UInt8((length >> 16) & 0xff),
                UInt8((length >> 8) & 0xff),
                UInt8(length & 0xff)
            ]
            output.append(contentsOf: header)
            output.append(block.payload)
        }
        output.append(audio)
        try output.write(to: url, options: .atomic)
    }

    // MARK: - Helpers

    private static func syncSafeBytes(_ value: Int) -> [UInt8] {
        let clamped = max(0, min(value, 0x0FFF_FFFF))
        return [
            UInt8((clamped >> 21) & 0x7f),
            UInt8((clamped >> 14) & 0x7f),
            UInt8((clamped >> 7) & 0x7f),
            UInt8(clamped & 0x7f)
        ]
    }

    private static func syncSafeSize(_ data: Data, offset: Int) -> Int {
        guard offset + 4 <= data.count else { return 0 }
        return (Int(data[offset]) << 21)
            | (Int(data[offset + 1]) << 14)
            | (Int(data[offset + 2]) << 7)
            | Int(data[offset + 3])
    }

    private static func coverMIME(_ data: Data) -> String {
        if data.count >= 8, data[0] == 0x89, data[1] == 0x50, data[2] == 0x4E, data[3] == 0x47 {
            return "image/png"
        }
        return "image/jpeg"
    }

    private static func appendLE32(_ data: inout Data, _ value: UInt32) {
        data.append(UInt8(value & 0xff))
        data.append(UInt8((value >> 8) & 0xff))
        data.append(UInt8((value >> 16) & 0xff))
        data.append(UInt8((value >> 24) & 0xff))
    }

    private static func appendBE32(_ data: inout Data, _ value: UInt32) {
        data.append(UInt8((value >> 24) & 0xff))
        data.append(UInt8((value >> 16) & 0xff))
        data.append(UInt8((value >> 8) & 0xff))
        data.append(UInt8(value & 0xff))
    }
}
