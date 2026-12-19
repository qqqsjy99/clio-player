import Foundation

struct LyricTimingPreferences: Codable, Equatable {
    static let range: ClosedRange<Int64> = -10_000...10_000
    static let step: Int64 = 100
    private static let storageKey = "clio.lyricTiming"

    private(set) var globalOffsetMs: Int64 = 0
    private var songOffsetsMs: [String: Int64] = [:]

    func offset(for songID: String) -> Int64 {
        override(for: songID) ?? globalOffsetMs
    }

    func override(for songID: String) -> Int64? {
        songOffsetsMs[songID]
    }

    mutating func setGlobalOffset(_ value: Int64) {
        globalOffsetMs = Self.clamped(value)
    }

    mutating func setOffset(_ value: Int64?, for songID: String) {
        songOffsetsMs[songID] = value.map(Self.clamped)
    }

    static func clamped(_ value: Int64) -> Int64 {
        min(max(value, range.lowerBound), range.upperBound)
    }

    static func display(_ value: Int64) -> String {
        value == 0 ? "0.0s" : String(format: "%+.1fs", Double(value) / 1000)
    }

    static func load(from defaults: UserDefaults = .standard) -> Self {
        guard let data = defaults.data(forKey: storageKey),
              let saved = try? JSONDecoder().decode(Self.self, from: data) else { return Self() }
        return saved
    }

    func save(to defaults: UserDefaults = .standard) {
        if let data = try? JSONEncoder().encode(self) {
            defaults.set(data, forKey: Self.storageKey)
        }
    }
}
