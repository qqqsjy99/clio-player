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
        case .hyper: return "Hyper"
        case .material: return "Material"
        case .one: return "One"
        }
    }
}

enum ColorExtractionMode: String, Codable, CaseIterable, Identifiable {
    case off
    case oklab
    case monet

    var id: String { rawValue }

    var title: String {
        switch self {
        case .off: return "关闭"
        case .oklab: return "Oklab 颜色"
        case .monet: return "Monet 颜色"
        }
    }
}

enum AccentThemeColor: String, Codable, CaseIterable, Identifiable {
    case system
    case cover
    case custom
    case ocean
    case sakura
    case forest
    case amber
    case twilight
    case crimson

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: return "跟随系统"
        case .cover: return "跟随封面"
        case .custom: return "自定义颜色"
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
        case .system: return .accentColor
        case .cover, .custom: return Color(red: 0.22, green: 0.48, blue: 0.96)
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

enum HomeBannerStyle: String, Codable, CaseIterable, Identifiable {
    case hidden
    case roundedCard
    case immersive
    case immersiveGlass
    case frostedPoster
    case fluidGlow

    var id: String { rawValue }

    var title: String {
        switch self {
        case .hidden: return "不显示"
        case .roundedCard: return "简洁标题栏"
        case .immersive: return "沉浸式"
        case .immersiveGlass: return "沉浸玻璃"
        case .frostedPoster: return "毛玻璃海报"
        case .fluidGlow: return "流光氛围"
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
    case fluidBlur
    case blur
    case solid
    case fullscreen
    case material
    case one

    var id: String { rawValue }

    var title: String {
        switch self {
        case .fluid: return "流光"
        case .fluidBlur: return "流光模糊"
        case .blur: return "模糊"
        case .solid: return "颜色"
        case .fullscreen: return "全屏"
        case .material: return "Material"
        case .one: return "One"
        }
    }
}

enum GlowProgressStyle: String, Codable, CaseIterable, Identifiable {
    case off
    case hyper
    case one

    var id: String { rawValue }

    var title: String {
        switch self {
        case .off: return "不开启"
        case .hyper: return "Hyper"
        case .one: return "One"
        }
    }
}

enum PlayerEffectStyle: String, Codable, CaseIterable, Identifiable {
    case none
    case snow
    case rain

    var id: String { rawValue }

    var title: String {
        switch self {
        case .none: return "不显示"
        case .snow: return "降雪"
        case .rain: return "降雨"
        }
    }
}

enum LyricThemeStyle: String, Codable, CaseIterable, Identifiable {
    case blur = "模糊"
    case deepStar = "深潜星海"
    case afterglow = "余晖漫岸"
    case fluidShard = "流光碎影"
    case lightYear = "光年漫溯"
    case neonCity = "霓虹城市"
    case windLetter = "风起信笺"
    case starMoon = "碎星揽月"
    case limeSoda = "青柠苏打"
    case monetGarden = "莫奈花园"
    case fadedFilm = "褪色胶片"
    case tokyo3d = "3D 东京"

    var id: String { rawValue }
}

enum CoverThemeStyle: String, Codable, CaseIterable, Identifiable {
    case square = "square"
    case coverflow = "coverflow"
    case tiled = "tiled"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .square: return "方形"
        case .coverflow: return "Coverflow"
        case .tiled: return "平铺"
        }
    }
}

enum CoverAnimationStyle: String, Codable, CaseIterable, Identifiable {
    case `default` = "default"
    case card = "card"
    case blur = "blur"
    case cover = "cover"
    case page = "page"
    case stack = "stack"
    case verticalFlip = "vertical_flip"
    case horizontalFlip = "horizontal_flip"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .default: return "默认"
        case .card: return "卡片"
        case .blur: return "模糊"
        case .cover: return "覆盖"
        case .page: return "翻页"
        case .stack: return "堆叠"
        case .verticalFlip: return "垂直翻转"
        case .horizontalFlip: return "水平翻转"
        }
    }
}

enum EqPreset: String, Codable, CaseIterable, Identifiable {
    case off = "关闭"
    case pure = "原声本真"
    case warm = "暖声入心"
    case clear = "清透澄澈"
    case deepBass = "深潜低鸣"
    case wideStage = "开阔声场"
    case jpop = "日系跃动"
    case vocaloid = "电子歌姬"
    case anime = "番剧原声"
    case edm = "电音脉冲"
    case rock = "摇滚狂潮"
    case acoustic = "原木清音"
    case classical = "古典交响"
    case jazz = "爵士微醺"
    case piano = "琴键独白"
    case live = "现场临境"
    case drum = "鼓点冲击"
    case bass = "贝斯律动"
    case guitar = "原声吉他"
    case electricGuitar = "电吉他"
    case smart = "智能调音"

    var id: String { rawValue }
}

struct NavMaterialConfig: Codable, Equatable {
    var blurStrength: Double = 0.85
    var surfaceAlpha: Double = 0.14
    var refraction: Double = 68.0
    var thickness: Double = 64.0
    var highlightAlpha: Double = 0.72
    var selectedPillAlpha: Double = 0.14
    var pressBoost: Double = 0.65
    var cornerRadius: Double = 28.0
    var dispersion: Bool = true

    static let hyperOsDefault = NavMaterialConfig(
        blurStrength: 1.85,
        surfaceAlpha: 0.32,
        refraction: 15.0,
        thickness: 40.0,
        highlightAlpha: 0.45,
        selectedPillAlpha: 0.18,
        pressBoost: 0.35,
        cornerRadius: 28.0,
        dispersion: false
    )

    static let harmonyOsDefault = NavMaterialConfig(
        blurStrength: 1.15,
        surfaceAlpha: 0.18,
        refraction: 52.0,
        thickness: 58.0,
        highlightAlpha: 0.62,
        selectedPillAlpha: 0.14,
        pressBoost: 0.55,
        cornerRadius: 22.0,
        dispersion: true
    )

    static let liquidGlassDefault = NavMaterialConfig(
        blurStrength: 0.75,
        surfaceAlpha: 0.11,
        refraction: 82.0,
        thickness: 72.0,
        highlightAlpha: 0.84,
        selectedPillAlpha: 0.13,
        pressBoost: 0.75,
        cornerRadius: 29.0,
        dispersion: true
    )
}

struct AuraSettings: Codable, Equatable {
    // 外观
    var interfaceStyle: AppInterfaceStyle = .hyper
    var themeMode: AppThemeMode = .system
    var colorExtractionMode: ColorExtractionMode = .monet
    var disableAdvancedMaterial: Bool = false
    var accentColor: AccentThemeColor = .ocean
    var navigationStyle: NavigationBarStyle = .liquidGlass
    var hyperOsMaterial: NavMaterialConfig = .hyperOsDefault
    var harmonyOsMaterial: NavMaterialConfig = .harmonyOsDefault
    var liquidGlassMaterial: NavMaterialConfig = .liquidGlassDefault
    var navigationOffsetPt: Double = 0
    var navigationLabels: NavigationLabelMode = .iconAndText
    var predictiveBack: Bool = true
    var maxBackProgress: Double = 0.9
    var adaptIrregularCovers: Bool = false

    // 功能
    var cloudDisabled: Bool = false
    var language: String = "zh"

    // 音源开关
    var enableNeteaseSource: Bool = true
    var enableQqSource: Bool = true
    var enableKuwoSource: Bool = true
    var enableKugouSource: Bool = true

    // 云端设置
    var cloudDefaultTab: CloudDefaultTab = .general
    var cloudDefaultSearchScope: String = "all"
    var homeContent: HomeContentMode = .netease
    var cellularFollowDefault: Bool = true
    var cellularQuality: StreamQuality = .higher
    var qqQuality: StreamQuality = .lossless
    var wifiOnlyMotionCover: Bool = true
    var audioCacheMaxMb: Int = 2048
    var heartbeatEnabled: Bool = true
    var scrobbleNetease: Bool = true
    var showNeteaseVip: Bool = true
    var showQqVip: Bool = true
    var homeBannerStyle: HomeBannerStyle = .roundedCard
    var neteaseHomeOrder: [String] = ["banners", "daily_radar", "singles", "recent", "recommend", "charts", "discover_albums"]
    var neteaseHomeHidden: [String] = []
    var qqHomeOrder: [String] = ["singles", "banners", "new_songs", "hot_playlists", "new_albums", "charts", "playlists"]
    var qqHomeHidden: [String] = []

    // 本地个人资料
    var localNickname: String = "Clio 听众"
    var localSignature: String = "静听每一首好歌"

    // 艺术家与专辑（Apple Music 增强）
    var artistSeparator: String = " / "
    var appleMusicArtistArt: Bool = true
    var appleMusicDynamicArtist: Bool = true
    var appleMusicArtistLogo: Bool = true
    var appleMusicMotionAlbum: Bool = true
    var appleMusicAlbumLabel: Bool = true

    // 大模型翻译
    var llmEnabled: Bool = false
    var llmProvider: String = "openai"
    var llmBaseUrl: String = "https://api.openai.com/v1"
    var llmApiKey: String = ""
    var llmModel: String = "gpt-4o-mini"
    var llmTargetLanguage: String = "简体中文"
    var llmSystemPrompt: String = "你是一位专业的歌词翻译专家，请保持韵律优美、忠实原意。"

    // 正在播放界面 & 歌词
    var playerBackground: PlayerBackgroundStyle = .fluid
    var playerColorTheme: AppThemeMode = .dark
    var playerBlurAmount: Double = 1.0
    var glowProgressStyle: GlowProgressStyle = .hyper
    var playerEffect: PlayerEffectStyle = .none
    var coverTheme: CoverThemeStyle = .square
    var coverAnimation: CoverAnimationStyle = .card
    var immersiveCover: Bool = false
    var appleMusicAnimatedCover: Bool = true
    var landscapeAutoCoverflow: Bool = false
    var showAudioInfoBadge: Bool = true
    var showVolumeControl: Bool = false
    var swipeCoverToSwitch: Bool = true
    var coverCornerRadius: Double = 26
    var lyricTheme: LyricThemeStyle = .blur
    var immersiveLyrics: Bool = true
    var showLyricTranslation: Bool = true
    var keepScreenOnLyrics: Bool = true
    var lyricAutoImmerse: Bool = false
    var lyricAutoImmerseSeconds: Double = 6
    var lyricFontSize: Double = 22
    var lyricTranslationScale: Double = 0.72
    var lyricCopyMode: String = "双语"

    // 主题自定义颜色（Hex）
    var customAccentHex: String = "#2979FF"
    var themePaletteStyle: String = "丰富表现"

    // 音效 & 音频
    var eqPreset: EqPreset = .off
    var customEqBands: [Double] = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
    var soundOverallStyle: String = "均衡"
    var fadeEnabled: Bool = true
    var auraMixAutoCrossfade: Bool = false
    var fadeMs: Double = 260
    var playbackSpeed: Double = 1.0
    var nativePreviousBehavior: Bool = false
    var audioMixAlwaysPlay: Bool = false
    var clippingProtection: Bool = true

    var activeNavMaterial: NavMaterialConfig {
        get {
            switch navigationStyle {
            case .hyperOsFloating: return hyperOsMaterial
            case .harmonyOsFloating: return harmonyOsMaterial
            default: return liquidGlassMaterial
            }
        }
        set {
            switch navigationStyle {
            case .hyperOsFloating: hyperOsMaterial = newValue
            case .harmonyOsFloating: harmonyOsMaterial = newValue
            default: liquidGlassMaterial = newValue
            }
        }
    }

    static let storageKey = "clio.aura.settings.v3"

    static func load() -> AuraSettings {
        guard let data = UserDefaults.standard.data(forKey: storageKey),
              let decoded = try? JSONDecoder().decode(AuraSettings.self, from: data) else {
            return AuraSettings()
        }
        var settings = decoded
        // 1.0.28 新增 QQ 海报 / 新碟 / 推荐歌单板块：旧默认顺序一次性迁移到完整默认顺序，
        // 用户自定义过的顺序保持不动（首页渲染时还会再次补齐缺失板块）。
        if settings.qqHomeOrder == ["singles", "new_songs", "hot_playlists", "charts"] {
            settings.qqHomeOrder = ["singles", "banners", "new_songs", "hot_playlists", "new_albums", "charts", "playlists"]
        }
        return settings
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
        case "singles": return "为你推荐的单曲"
        case "recent": return "最近常听"
        case "banners": return "官方推荐海报"
        case "recommend": return "推荐歌单"
        case "charts": return "排行榜"
        case "discover_albums": return "发现专辑"
        case "new_songs": return "新歌首发"
        case "hot_playlists": return "热门歌单"
        case "new_albums": return "新专辑"
        case "playlists": return "推荐歌单"
        default: return id
        }
    }
}
