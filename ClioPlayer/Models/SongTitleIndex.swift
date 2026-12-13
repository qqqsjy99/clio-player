import CoreFoundation
import Foundation

/// 本地歌曲按名称排序时的 A-Z 分组与索引工具。
/// 中文（以及其他可转写的文字）通过 Foundation 的 CFStringTransform 转成拉丁字母，
/// 再取首字母归入 A-Z；数字、符号与无法转写的标题统一归入 “#”。
enum SongTitleIndex {
    /// 完整的 A-Z 索引，末尾追加 “#” 收纳非拉丁开头曲目。
    static let letters: [String] = (0..<26).compactMap { offset in
        UnicodeScalar(65 + offset).map(String.init)
    } + ["#"]

    /// 缓存标题转写后的排序键，避免长列表排序与重绘期间反复触发 ICU CFStringTransform。
    private static let sortKeyCache: NSCache<NSString, NSString> = {
        let c = NSCache<NSString, NSString>()
        c.countLimit = 4096
        return c
    }()

    static func letterRank(_ letter: String) -> Int {
        letters.firstIndex(of: letter) ?? (letters.count - 1)
    }

    /// 将标题转写为用于排序的拉丁字符串（保留空格，统一大写）。
    static func sortKey(for title: String) -> String {
        let cacheKey = title as NSString
        if let hit = sortKeyCache.object(forKey: cacheKey) {
            return hit as String
        }
        let key = latinTranscription(title)
            .folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX"))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        sortKeyCache.setObject(key as NSString, forKey: cacheKey)
        return key
    }

    /// 标题所属的索引字母；A-Z 之外返回 “#”。
    static func letter(for title: String) -> String {
        letter(forSortKey: sortKey(for: title))
    }

    /// 已经计算过 sortKey 时直接据此取索引字母，避免重复转写。
    static func letter(forSortKey key: String) -> String {
        let upper = key.uppercased()
        guard let first = upper.unicodeScalars.first else { return "#" }
        if first.value >= 65, first.value <= 90 {
            return String(first)
        }
        return "#"
    }

    private static func latinTranscription(_ text: String) -> String {
        guard !text.isEmpty else { return "" }
        let mutable = NSMutableString(string: text)
        CFStringTransform(mutable, nil, kCFStringTransformToLatin, false)
        CFStringTransform(mutable, nil, kCFStringTransformStripCombiningMarks, false)
        return (mutable as String).uppercased()
    }
}
