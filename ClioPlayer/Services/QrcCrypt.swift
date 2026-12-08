import Foundation
import zlib

/// 1:1 移植自 Android 原版 QrcCrypt.java 与 QqLyrics.java：
/// 解密 QQ 音乐官方逐字 QRC 歌词（自定义位序 Triple-DES + zlib 解压）
enum QrcCrypt {
    private static let keyBytes: [UInt8] = Array("!@#)(*$%123ZXC!@!@#)(NHL".utf8)
    private static let modeEncrypt = 1
    private static let modeDecrypt = 0

    private static let sbox: [[Int]] = [
        [14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7,
         0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
         4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0,
         15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13],
        [15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10,
         3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
         0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15,
         13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9],
        [10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8,
         13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
         13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7,
         1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12],
        [7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15,
         13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
         10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4,
         3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14],
        [2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9,
         14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
         4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14,
         11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3],
        [12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11,
         10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
         9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6,
         4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13],
        [4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1,
         13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
         1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2,
         6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12],
        [13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7,
         1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
         7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8,
         2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11],
    ]

    private static let byteOf = [4, 5, 6, 7, 0, 1, 2, 3]
    private static let pTable = [
        15, 6, 19, 20, 28, 11, 27, 16, 0, 14, 22, 25, 4, 17, 30, 9,
        1, 7, 23, 13, 31, 26, 2, 8, 18, 12, 29, 5, 21, 10, 3, 24
    ]
    private static let keyRndShift = [1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1]
    private static let keyPermC = [
        56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17,
        9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35
    ]
    private static let keyPermD = [
        62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21,
        13, 5, 60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3
    ]
    private static let keyCompression = [
        13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3,
        25, 7, 15, 6, 26, 19, 12, 1, 40, 51, 30, 36, 46, 54, 29, 39,
        50, 44, 32, 47, 43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31
    ]

    private static let schedules: [[[UInt32]]] = [
        keySchedule(Array(keyBytes[16..<24]), mode: modeDecrypt),
        keySchedule(Array(keyBytes[8..<16]), mode: modeEncrypt),
        keySchedule(Array(keyBytes[0..<8]), mode: modeDecrypt),
    ]

    static func decrypt(_ rawHex: String) -> String {
        guard !rawHex.isEmpty else { return "" }
        var hexChars: [UInt8] = []
        hexChars.reserveCapacity(rawHex.count)
        for byte in rawHex.utf8 {
            if let nibble = hexValue(byte) {
                hexChars.append(nibble)
            }
        }
        guard hexChars.count >= 16 else { return "" }
        let byteCount = hexChars.count / 2
        guard byteCount % 8 == 0 else { return "" }

        var data = [UInt8](repeating: 0, count: byteCount)
        for i in 0..<byteCount {
            data[i] = (hexChars[i * 2] << 4) | hexChars[i * 2 + 1]
        }

        var plain = [UInt8](repeating: 0, count: byteCount)
        var i = 0
        while i + 8 <= byteCount {
            var block = Array(data[i..<(i + 8)])
            for k in 0..<3 {
                block = cryptBlock(block, key: schedules[k])
            }
            for j in 0..<8 {
                plain[i + j] = block[j]
            }
            i += 8
        }
        return zlibInflate(plain)
    }

    private static func hexValue(_ b: UInt8) -> UInt8? {
        switch b {
        case 48...57: return b - 48
        case 65...70: return b - 55
        case 97...102: return b - 87
        default: return nil
        }
    }

    private static func bitnum(_ a: [UInt8], _ b: Int, _ c: Int) -> UInt32 {
        let byteIndex = (b / 32) * 4 + 3 - (b % 32) / 8
        guard byteIndex >= 0 && byteIndex < a.count else { return 0 }
        let bit = UInt32((a[byteIndex] >> (7 - (b % 8))) & 1)
        return bit << UInt32(c)
    }

    private static func bitnumIntr(_ a: UInt32, _ b: Int, _ c: Int) -> UInt32 {
        return ((a >> UInt32(31 - b)) & 1) << UInt32(c)
    }

    private static func bitnumIntl(_ a: UInt32, _ b: Int, _ c: Int) -> UInt32 {
        return ((a &<< UInt32(b)) & 0x8000_0000) >> UInt32(c)
    }

    private static func sboxBit(_ a: UInt32) -> Int {
        return Int((a & 32) | ((a & 31) >> 1) | ((a & 1) << 4))
    }

    private static func cryptBlock(_ input: [UInt8], key: [[UInt32]]) -> [UInt8] {
        var s0: UInt32 = 0
        var s1: UInt32 = 0
        var pos = 31
        for row in 0..<4 {
            for k in 0..<8 {
                s0 |= bitnum(input, 57 + 2 * row - 8 * k, pos)
                s1 |= bitnum(input, 56 + 2 * row - 8 * k, pos)
                pos -= 1
            }
        }
        for idx in 0..<15 {
            let prev = s1
            s1 = roundF(s1, key: key[idx]) ^ s0
            s0 = prev
        }
        s0 = roundF(s1, key: key[15]) ^ s0

        var out = [UInt8](repeating: 0, count: 8)
        for k in 0..<8 {
            var v: UInt32 = 0
            for m in 0..<4 {
                v |= bitnumIntr(s1, k + 8 * m, 7 - 2 * m) | bitnumIntr(s0, k + 8 * m, 6 - 2 * m)
            }
            out[byteOf[k]] = UInt8(v & 0xFF)
        }
        return out
    }

    private static func roundF(_ state: UInt32, key: [UInt32]) -> UInt32 {
        let t1: UInt32 = bitnumIntl(state, 31, 0) | ((state & 0xF000_0000) >> 1) | bitnumIntl(state, 4, 5)
            | bitnumIntl(state, 3, 6) | ((state & 0x0F00_0000) >> 3) | bitnumIntl(state, 8, 11)
            | bitnumIntl(state, 7, 12) | ((state & 0x00F0_0000) >> 5) | bitnumIntl(state, 12, 17)
            | bitnumIntl(state, 11, 18) | ((state & 0x000F_0000) >> 7) | bitnumIntl(state, 16, 23)
        let t2: UInt32 = bitnumIntl(state, 15, 0) | ((state & 0x0000_F000) &<< 15) | bitnumIntl(state, 20, 5)
            | bitnumIntl(state, 19, 6) | ((state & 0x0000_0F00) &<< 13) | bitnumIntl(state, 24, 11)
            | bitnumIntl(state, 23, 12) | ((state & 0x0000_00F0) &<< 11) | bitnumIntl(state, 28, 17)
            | bitnumIntl(state, 27, 18) | ((state & 0x0000_000F) &<< 9) | bitnumIntl(state, 0, 23)

        let l: [UInt32] = [
            ((t1 >> 24) & 0xFF) ^ key[0],
            ((t1 >> 16) & 0xFF) ^ key[1],
            ((t1 >> 8) & 0xFF) ^ key[2],
            ((t2 >> 24) & 0xFF) ^ key[3],
            ((t2 >> 16) & 0xFF) ^ key[4],
            ((t2 >> 8) & 0xFF) ^ key[5],
        ]

        let res: UInt32 = (UInt32(sbox[0][sboxBit(l[0] >> 2)]) << 28)
            | (UInt32(sbox[1][sboxBit(((l[0] & 0x03) << 4) | (l[1] >> 4))]) << 24)
            | (UInt32(sbox[2][sboxBit(((l[1] & 0x0F) << 2) | (l[2] >> 6))]) << 20)
            | (UInt32(sbox[3][sboxBit(l[2] & 0x3F)]) << 16)
            | (UInt32(sbox[4][sboxBit(l[3] >> 2)]) << 12)
            | (UInt32(sbox[5][sboxBit(((l[3] & 0x03) << 4) | (l[4] >> 4))]) << 8)
            | (UInt32(sbox[6][sboxBit(((l[4] & 0x0F) << 2) | (l[5] >> 6))]) << 4)
            | UInt32(sbox[7][sboxBit(l[5] & 0x3F)])

        var out: UInt32 = 0
        for i in 0..<32 {
            out |= bitnumIntl(res, pTable[i], i)
        }
        return out
    }

    private static func keySchedule(_ key: [UInt8], mode: Int) -> [[UInt32]] {
        var schedule = Array(repeating: Array(repeating: UInt32(0), count: 6), count: 16)
        var c: UInt32 = 0
        var d: UInt32 = 0
        for i in 0..<28 { c = c &+ bitnum(key, keyPermC[i], 31 - i) }
        for i in 0..<28 { d = d &+ bitnum(key, keyPermD[i], 31 - i) }
        for i in 0..<16 {
            let s = UInt32(keyRndShift[i])
            c = ((c &<< s) | (c >> (28 - s))) & 0xFFFF_FFF0
            d = ((d &<< s) | (d >> (28 - s))) & 0xFFFF_FFF0
            let togen = (mode == modeDecrypt) ? (15 - i) : i
            for j in 0..<24 {
                schedule[togen][j / 8] |= bitnumIntr(c, keyCompression[j], 7 - (j % 8))
            }
            for j in 24..<48 {
                schedule[togen][j / 8] |= bitnumIntr(d, keyCompression[j] - 27, 7 - (j % 8))
            }
        }
        return schedule
    }

    private static func zlibInflate(_ input: [UInt8]) -> String {
        guard !input.isEmpty else { return "" }
        var stream = z_stream()
        let initStatus = inflateInit_(&stream, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initStatus == Z_OK else { return "" }
        defer { inflateEnd(&stream) }

        var output = Data()
        let chunkSize = 8192
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        let ok: Bool = input.withUnsafeBufferPointer { inPtr in
            guard let base = inPtr.baseAddress else { return false }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: base)
            stream.avail_in = uInt(input.count)

            while true {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { outPtr in
                    stream.next_out = outPtr.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(buffer, count: produced)
                }
                if status == Z_STREAM_END {
                    return true
                }
                if status != Z_OK {
                    return !output.isEmpty
                }
                if stream.avail_in == 0 && produced == 0 {
                    return !output.isEmpty
                }
            }
        }
        guard ok, !output.isEmpty else { return "" }
        return String(data: output, encoding: .utf8) ?? ""
    }
}
