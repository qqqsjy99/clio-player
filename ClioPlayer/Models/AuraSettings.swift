import SwiftUI

enum NavigationBarStyle: String, Codable, CaseIterable, Identifiable {
    case hyperOsFloating = "hyper_os_floating"
    case harmonyOsFloating = "harmony_os_floating"
    case liquidGlass = "liquid_glass"
    case material = "material"
    case one = "one"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .hyperOsFloating: return "HyperOS 悬浮导航栏"
        case .harmonyOsFloating: return "HarmonyOS 悬浮导航栏"
        case .liquidGlass: return "液态玻璃导航栏"
        case .material: return "Material 导航栏"
        case .one: return "One UI 导航栏"
        }
    }

    var isFloating: Bool {
        self != .material && self != .one
    }
}

enum NavigationLabelMode: String, Codable, CaseIterable, Identifiable {
    case iconAndText = "icon_and_text"
    case iconOnly = "icon_only"
    case textOnly = "text_only"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .iconAndText: return "图标和文本"
        case .iconOnly: return "仅图标"
        case .textOnly: return "仅文本"
        }
    }
}

enum AppThemeMode: String, Codable, CaseIterable, Identifiable {
    case system
    case light
    case dark

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: return "跟随系统"
        case .light: return "浅色模式"
        case .dark: return "深色模式"
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

enum AppInterfaceStyle: String, Codable, CaseIterable, Identifiable {
    case hyper
    case material
    case one

    var id: String { rawValue }

    var title: String {
        switch self {
        case .hyper: return "HyperOS"
        case .material: return "Material Expressive"
        case .one: return "One UI"
        }
    }
}

enum AccentThemeColor: String, Codable, CaseIterable, Identifiable {
    case ocean
    case sakura
    case forest
    case amber
    case twilight
    case crimson

    var id: String { rawValue }

    var title: String {
        switch self {
        case .ocean: return "默认海蓝"
        case .sakura: return "樱花粉"
        case .forest: return "松林绿"
        case .amber: return "琥珀金"
        case .twilight: return "暮光紫"
        case .crimson: return "绯红"
        }
    }

    var color: Color {
        switch self {
        case .ocean: return Color(red: 0.16, green: 0.47, blue: 0.98)
        case .sakura: return Color(red: 0.92, green: 0.36, blue: 0.56)
        case .forest: return Color(red: 0.10, green: 0.64, blue: 0.44)
        case .amber: return Color(red: 0.90, green: 0.56, blue: 0.14)
        case .twilight: return Color(red: 0.48, green: 0.36, blue: 0.88)
        case .crimson: return Color(red: 0.86, green: 0.22, blue: 0.28)
        }
    }
}

enum HomeContentMode: String, Codable, CaseIterable, Identifiable {
    case netease
    case qq
    case split
    case local

    var id: String { rawValue }

    var title: String {
        switch self {
        case .netease: return "网易云音乐"
        case .qq: return "QQ音乐"
        case .split: return "分栏显示"
        case .local: return "本地"
        }
    }
}

enum CloudDefaultTab: Int, Codable, CaseIterable, Identifiable {
    case general = 0
    case netease = 1
    case qq = 2

    var id: Int { rawValue }

    var title: String {
        switch self {
        case .general: return "通用"
        case .netease: return "网易云音乐"
        case .qq: return "QQ音乐"
        }
    }
}

enum PlayerBackgroundStyle: String, Codable, CaseIterable, Identifiable {
    case fluid
    case blur
    case solid

    var id: String { rawValue }

    var title: String {
        switch self {
        case .fluid: return "流体光晕"
        case .blur: return "封面高斯模糊"
        case .solid: return "纯色沉浸"
        }
    }
}

enum EqPreset: String, Codable, CaseIterable, Identifiable {
    case off = "关闭"
    case pop = "流行"
    case rock = "摇滚"
    case jazz = "爵士"
    case classical = "古典"
    case vocal = "人声增强"
    case bass = "重低音"

    var id: String { rawValue }
}

struct NavMaterialConfig: Codable, Equatable {
    var blurStrength: Double = 1.0
    var highlightAlpha: Double = 0.55
    var surfaceAlpha: Double = 0.14
    var cornerRadius: Double = 28.0
    var refraction: Double = 60.0
    var dispersion: Bool = true
}

struct AuraSettings: Codable, Equatable {
    // 外观
    var interfaceStyle: AppInterfaceStyle = .hyper
    var themeMode: AppThemeMode = .system
    var disableAdvancedMaterial: Bool = false
    var accentColor: AccentThemeColor = .ocean
    var navigationStyle: NavigationBarStyle = .liquidGlass
    var navMaterial: NavMaterialConfig = NavMaterialConfig()
    var navigationOffsetPt: Double = 0
    var navigationLabels: NavigationLabelMode = .iconAndText
    var predictiveBack: Bool = true
    var maxBackProgress: Double = 0.9
    var adaptIrregularCovers: Bool = false

    // 功能
    var cloudDisabled: Bool = false
    var language: String = "zh"

    // 云端设置
    var cloudDefaultTab: CloudDefaultTab = .general
    var cloudDefaultSearchScope: String = "all"
    var homeContent: HomeContentMode = .netease
    var cellularQuality: StreamQuality = .higher
    var wifiOnlyMotionCover: Bool = true
    var audioCacheMaxMb: Int = 2048
    var heartbeatEnabled: Bool = true
    var homeBannerStyle: String = "gradient"
    var neteaseHomeOrder: [String] = ["daily_radar", "singles", "recent", "recommend", "charts", "discover_albums"]
    var neteaseHomeHidden: [String] = []

    // 本地 / 艺人 / 翻译
    var artistSeparator: String = " / "
    var llmEnabled: Bool = false
    var llmBaseUrl: String = "https://api.openai.com/v1"
    var llmApiKey: String = ""
    var llmModel: String = "gpt-4o-mini"

    // 播放 & 正在播放界面 & 音效
    var fadeEnabled: Bool = true
    var fadeMs: Double = 260
    var eqPreset: EqPreset = .off
    var playbackSpeed: Double = 1.0
    var nativePreviousBehavior: Bool = false
    var playerBackground: PlayerBackgroundStyle = .fluid
    var showAudioInfoBadge: Bool = true
    var immersiveLyrics: Bool = true
    var showLyricTranslation: Bool = true
    var lyricFontSize: Double = 22
    var coverCornerRadius: Double = 26

    static let storageKey = "clio.aura.settings.v1"

    static func load() -> AuraSettings {
        guard let data = UserDefaults.standard.data(forKey: storageKey),
              let decoded = try? JSONDecoder().decode(AuraSettings.self, from: data) else {
            return AuraSettings()
        }
        return decoded
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(data, forKey: Self.storageKey)
        }
    }
}

enum HomeSectionMeta {
    static func title(for id: String) -> String {
        switch id {
        case "daily_radar": return "今日精选"
        case "singles": return "推荐单曲"
        case "recent": return "最近常听"
        case "recommend": return "推荐歌单"
        case "charts": return "排行榜"
        case "discover_albums": return "发现专辑"
        default: return id
        }
    }
}
