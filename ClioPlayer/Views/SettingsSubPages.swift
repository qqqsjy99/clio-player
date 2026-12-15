import SwiftUI
import UniformTypeIdentifiers

// MARK: - 主题与颜色
struct ThemeSettingsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.colorScheme) private var colorScheme

    /// 调色盘快捷选色仅展示互不重复的 6 个预设主题色（跟随系统/封面/自定义已由上方菜单提供）。
    private let presetThemes: [AccentThemeColor] = [
        .ocean, .sakura, .forest, .amber, .twilight, .crimson
    ]

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "主题") {
                    pickerRow("界面风格", selection: Binding(
                        get: { appState.settings.interfaceStyle },
                        set: { val in appState.updateSettings { $0.interfaceStyle = val } }
                    )) {
                        ForEach(AppInterfaceStyle.allCases) { item in
                            Text(item.title).tag(item)
                        }
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("主题模式", selection: Binding(
                        get: { appState.settings.themeMode },
                        set: { val in appState.updateSettings { $0.themeMode = val } }
                    )) {
                        ForEach(AppThemeMode.allCases) { item in
                            Text(item.title).tag(item)
                        }
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("取色模式", selection: Binding(
                        get: { appState.settings.colorExtractionMode },
                        set: { val in appState.updateSettings { $0.colorExtractionMode = val } }
                    )) {
                        ForEach(ColorExtractionMode.allCases) { item in
                            Text(item.title).tag(item)
                        }
                    }
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "关闭高级材质",
                        summary: "开启后，液态玻璃、流光等高级材质自动回退为纯色",
                        isOn: Binding(
                            get: { appState.settings.disableAdvancedMaterial },
                            set: { val in appState.updateSettings { $0.disableAdvancedMaterial = val } }
                        )
                    )
                }

                ClioSettingsGroup(title: "颜色") {
                    pickerRow("颜色主题", selection: Binding(
                        get: { appState.settings.accentColor },
                        set: { val in appState.updateSettings { $0.accentColor = val } }
                    )) {
                        ForEach(AccentThemeColor.allCases) { item in
                            Text(item.title).tag(item)
                        }
                    }
                    if appState.settings.accentColor == .custom {
                        Divider().padding(.leading, 16)
                        HStack {
                            Text("自定义主题色")
                            Spacer()
                            ColorPicker(
                                "",
                                selection: Binding(
                                    get: { Color(hexString: appState.settings.customAccentHex) ?? AccentThemeColor.ocean.color },
                                    set: { newColor in
                                        appState.updateSettings { $0.customAccentHex = newColor.toHexString() }
                                    }
                                ),
                                supportsOpacity: false
                            )
                            .labelsHidden()
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("调色盘风格", selection: Binding(
                        get: { appState.settings.themePaletteStyle },
                        set: { val in appState.updateSettings { $0.themePaletteStyle = val } }
                    )) {
                        ForEach(["柔和彩调", "中性", "鲜艳", "丰富表现", "彩虹", "水果沙拉", "单色", "保真", "内容"], id: \.self) { p in
                            Text(p).tag(p)
                        }
                    }
                    Divider().padding(.leading, 16)
                    HStack(spacing: 0) {
                        ForEach(presetThemes) { theme in
                            Button {
                                ClioHaptics.selection()
                                appState.updateSettings { $0.accentColor = theme }
                            } label: {
                                Circle()
                                    .fill(theme.color)
                                    .frame(width: 34, height: 34)
                                    .overlay {
                                        if appState.settings.accentColor == theme {
                                            Image(systemName: "checkmark")
                                                .font(.caption.bold())
                                                .foregroundStyle(theme.color.clioOnFilledColor(in: colorScheme))
                                        }
                                    }
                                    .frame(maxWidth: .infinity)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                            .accessibilityLabel(theme.title)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 14)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("主题与颜色")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 底部导航栏材质参数调整（3 风格独立配置 + 真实彩色背景实时预览）
struct NavigationMaterialSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var editingStyle: NavigationBarStyle = .liquidGlass
    @State private var showResetConfirm = false

    private var configBinding: Binding<NavMaterialConfig> {
        Binding(
            get: {
                switch editingStyle {
                case .hyperOsFloating: return appState.settings.hyperOsMaterial
                case .harmonyOsFloating: return appState.settings.harmonyOsMaterial
                default: return appState.settings.liquidGlassMaterial
                }
            },
            set: { newVal in
                appState.updateSettings { s in
                    switch editingStyle {
                    case .hyperOsFloating: s.hyperOsMaterial = newVal
                    case .harmonyOsFloating: s.harmonyOsMaterial = newVal
                    default: s.liquidGlassMaterial = newVal
                    }
                }
            }
        )
    }

    var body: some View {
        let cfg = configBinding.wrappedValue
        ScrollView {
            VStack(spacing: 18) {
                // 顶部 3 风格独立配置切换
                Picker("配置风格", selection: $editingStyle) {
                    Text("HyperOS").tag(NavigationBarStyle.hyperOsFloating)
                    Text("HarmonyOS").tag(NavigationBarStyle.harmonyOsFloating)
                    Text("液态玻璃").tag(NavigationBarStyle.liquidGlass)
                }
                .pickerStyle(.segmented)

                // 真实背景 + 悬浮迷你播放器 + 底部导航栏 + 搜索按钮实时预览
                ZStack(alignment: .bottom) {
                    LinearGradient(
                        colors: [
                            Color(red: 0.92, green: 0.34, blue: 0.52),
                            Color(red: 0.28, green: 0.48, blue: 0.94),
                            Color(red: 0.14, green: 0.72, blue: 0.62)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    .overlay {
                        VStack(spacing: 14) {
                            HStack(spacing: 12) {
                                RoundedRectangle(cornerRadius: 16).fill(Color.white.opacity(0.28)).frame(height: 68)
                                RoundedRectangle(cornerRadius: 16).fill(Color.black.opacity(0.22)).frame(height: 68)
                            }
                            RoundedRectangle(cornerRadius: 16).fill(Color.white.opacity(0.20)).frame(height: 54)
                            Spacer()
                        }
                        .padding(16)
                    }

                    VStack(spacing: 10) {
                        // 预览迷你播放器
                        HStack(spacing: 10) {
                            RoundedRectangle(cornerRadius: 10).fill(Color.white.opacity(0.75)).frame(width: 38, height: 38)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Clio Liquid Glass 预览").font(.caption.bold())
                                Text("实时渲染模糊 · 折射 · 色散 · 高光").font(.caption2).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Image(systemName: "play.fill").font(.subheadline)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .clioLiquidGlass(
                            RoundedRectangle(cornerRadius: 24, style: .continuous),
                            config: cfg,
                            style: editingStyle,
                            disableAdvancedMaterial: appState.settings.disableAdvancedMaterial,
                            shadowRadius: 12
                        )

                        // 预览底部导航栏 + 搜索圆钮
                        HStack(spacing: 10) {
                            HStack(spacing: 0) {
                                previewTab("house.fill", "首页", selected: true, pillAlpha: cfg.selectedPillAlpha)
                                previewTab("square.grid.2x2.fill", "云端", selected: false, pillAlpha: cfg.selectedPillAlpha)
                                previewTab("music.note.list", "本地", selected: false, pillAlpha: cfg.selectedPillAlpha)
                            }
                            .padding(4)
                            .frame(height: 54)
                            .clioLiquidGlass(
                                RoundedRectangle(cornerRadius: cfg.cornerRadius, style: .continuous),
                                config: cfg,
                                style: editingStyle,
                                disableAdvancedMaterial: appState.settings.disableAdvancedMaterial,
                                shadowRadius: 14
                            )

                            Image(systemName: "magnifyingglass")
                                .font(.headline)
                                .frame(width: 54, height: 54)
                                .clioLiquidGlass(
                                    Circle(),
                                    config: cfg,
                                    style: editingStyle,
                                    disableAdvancedMaterial: appState.settings.disableAdvancedMaterial,
                                    shadowRadius: 14
                                )
                        }
                    }
                    .padding(14)
                }
                .frame(height: 240)
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))

                ClioSettingsGroup(title: "\(editingStyle.title) 光学参数") {
                    sliderRow(
                        title: "模糊度",
                        valueText: "\(Int(cfg.blurStrength * 100))%",
                        value: Binding(get: { cfg.blurStrength }, set: { configBinding.wrappedValue.blurStrength = $0 }),
                        range: 0.2...2.5
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "背景不透明度",
                        valueText: "\(Int(cfg.surfaceAlpha * 100))%",
                        value: Binding(get: { cfg.surfaceAlpha }, set: { configBinding.wrappedValue.surfaceAlpha = $0 }),
                        range: 0.02...0.60
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "折射强度",
                        valueText: "\(Int(cfg.refraction))%",
                        value: Binding(get: { cfg.refraction }, set: { configBinding.wrappedValue.refraction = $0 }),
                        range: 0...200
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "折射厚度",
                        valueText: "\(Int(cfg.thickness))%",
                        value: Binding(get: { cfg.thickness }, set: { configBinding.wrappedValue.thickness = $0 }),
                        range: 10...180
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "高光强度",
                        valueText: "\(Int(cfg.highlightAlpha * 100))%",
                        value: Binding(get: { cfg.highlightAlpha }, set: { configBinding.wrappedValue.highlightAlpha = $0 }),
                        range: 0.1...1.5
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "选中胶囊不透明度",
                        valueText: "\(Int(cfg.selectedPillAlpha * 100))%",
                        value: Binding(get: { cfg.selectedPillAlpha }, set: { configBinding.wrappedValue.selectedPillAlpha = $0 }),
                        range: 0.04...0.45
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "圆角大小",
                        valueText: "\(Int(cfg.cornerRadius)) pt",
                        value: Binding(get: { cfg.cornerRadius }, set: { configBinding.wrappedValue.cornerRadius = $0 }),
                        range: 14...32
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "色散棱镜微光",
                        summary: "在玻璃边缘渲染红蓝棱镜折射微边",
                        isOn: Binding(get: { cfg.dispersion }, set: { configBinding.wrappedValue.dispersion = $0 })
                    )
                    Divider().padding(.leading, 16)
                    ClioSettingsRow(title: "恢复默认参数", showChevron: false) {
                        showResetConfirm = true
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("底部导航栏材质参数调整")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if appState.settings.navigationStyle.isFloating {
                editingStyle = appState.settings.navigationStyle
            }
        }
        .alert("恢复默认参数", isPresented: $showResetConfirm) {
            Button("取消", role: .cancel) {}
            Button("恢复默认", role: .destructive) {
                switch editingStyle {
                case .hyperOsFloating: configBinding.wrappedValue = .hyperOsDefault
                case .harmonyOsFloating: configBinding.wrappedValue = .harmonyOsDefault
                default: configBinding.wrappedValue = .liquidGlassDefault
                }
            }
        } message: {
            Text("确定将「\(editingStyle.title)」的材质参数恢复为出厂推荐值吗？")
        }
    }

    private func previewTab(_ icon: String, _ label: String, selected: Bool, pillAlpha: Double) -> some View {
        VStack(spacing: 2) {
            Image(systemName: icon).font(.subheadline)
            Text(label).font(.system(size: 9, weight: .medium))
        }
        .foregroundStyle(selected ? .primary : .secondary)
        .frame(maxWidth: .infinity)
        .frame(height: 44)
        .background {
            if selected {
                Capsule().fill(Color.primary.opacity(pillAlpha))
            }
        }
    }
}

// MARK: - 云端设置（通用 / 网易云音乐 / QQ音乐 三栏 1:1 还原）
struct CloudSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var tab = 0
    @State private var showNeteaseLogin = false
    @State private var showQqLogin = false
    @State private var cacheCleared = false

    var body: some View {
        VStack(spacing: 12) {
            Picker("云端分组", selection: $tab) {
                Text("通用").tag(0)
                Text("网易云音乐").tag(1)
                Text("QQ音乐").tag(2)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 18)
            .padding(.top, 8)

            ScrollView {
                VStack(spacing: 18) {
                    if tab == 0 {
                        generalTab
                    } else if tab == 1 {
                        neteaseTab
                    } else {
                        qqTab
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 10)
            }
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("云端")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showNeteaseLogin) {
            LoginWebView(platform: .netease, clearCookiesOnAppear: true) { cookie in
                appState.saveNeteaseCookie(cookie)
                showNeteaseLogin = false
                Task { await appState.refreshHome() }
            }
        }
        .sheet(isPresented: $showQqLogin) {
            LoginWebView(platform: .qq, clearCookiesOnAppear: true) { cookie in
                appState.saveQqCookie(cookie)
                showQqLogin = false
                Task { await appState.refreshHome() }
            }
        }
        .alert("已清除缓存", isPresented: $cacheCleared) {
            Button("确定", role: .cancel) {}
        } message: {
            Text("已清理首页快照与临时缓存")
        }
    }

    private var generalTab: some View {
        Group {
            ClioSettingsGroup(title: "页面与搜索") {
                pickerRow("首页内容", selection: Binding(
                    get: { appState.settings.homeContent },
                    set: { v in appState.updateSettings { $0.homeContent = v } }
                )) {
                    ForEach(HomeContentMode.allCases) { mode in
                        Text(mode.title).tag(mode)
                    }
                }
                Divider().padding(.leading, 16)
                pickerRow("云端默认页面", selection: Binding(
                    get: { appState.settings.cloudDefaultTab },
                    set: { v in appState.updateSettings { $0.cloudDefaultTab = v } }
                )) {
                    ForEach(CloudDefaultTab.allCases) { item in
                        Text(item.title).tag(item)
                    }
                }
                Divider().padding(.leading, 16)
                pickerRow("默认搜索平台", selection: Binding(
                    get: { appState.settings.cloudDefaultSearchScope },
                    set: { v in appState.updateSettings { $0.cloudDefaultSearchScope = v } }
                )) {
                    ForEach(SearchScope.allCases) { s in
                        Text(s.title).tag(s.rawValue)
                    }
                }
            }

            ClioSettingsGroup(title: "网络与缓存") {
                switchRow(
                    title: "移动网络跟随默认音质",
                    isOn: Binding(
                        get: { appState.settings.cellularFollowDefault },
                        set: { v in appState.updateSettings { $0.cellularFollowDefault = v } }
                    )
                )
                if !appState.settings.cellularFollowDefault {
                    Divider().padding(.leading, 16)
                    pickerRow("移动网络音质", selection: Binding(
                        get: { appState.settings.cellularQuality },
                        set: { v in appState.updateSettings { $0.cellularQuality = v } }
                    )) {
                        ForEach(StreamQuality.allCases) { q in
                            Text(q.displayName).tag(q)
                        }
                    }
                }
                Divider().padding(.leading, 16)
                pickerRow("音频缓存上限", selection: Binding(
                    get: { appState.settings.audioCacheMaxMb },
                    set: { v in appState.updateSettings { $0.audioCacheMaxMb = v } }
                )) {
                    Text("512 MB").tag(512)
                    Text("1 GB").tag(1024)
                    Text("2 GB").tag(2048)
                    Text("4 GB").tag(4096)
                    Text("无限制").tag(0)
                }
                Divider().padding(.leading, 16)
                switchRow(
                    title: "仅 Wi-Fi 加载动态封面",
                    isOn: Binding(
                        get: { appState.settings.wifiOnlyMotionCover },
                        set: { v in appState.updateSettings { $0.wifiOnlyMotionCover = v } }
                    )
                )
                Divider().padding(.leading, 16)
                ClioSettingsRow(title: "清除云端缓存", showChevron: false) {
                    appState.clearHomeCache()
                    cacheCleared = true
                }
            }
        }
    }

    private var neteaseTab: some View {
        Group {
            ClioSettingsGroup(title: "账号") {
                ClioSettingsRow(
                    title: appState.neteaseProfile?.nickname ?? "网易云音乐账号",
                    summary: appState.neteaseProfile.map { "UID: \($0.userId)" } ?? "点击网页登录以同步歌单、红心与日推",
                    trailingText: appState.neteaseCookie.isEmpty ? "未登录" : "已登录"
                ) { showNeteaseLogin = true }
                if !appState.neteaseCookie.isEmpty {
                    Divider().padding(.leading, 16)
                    ClioSettingsRow(title: "退出登录", showChevron: false) {
                        appState.logoutNetease()
                    }
                }
            }

            ClioSettingsGroup(title: "播放与展示") {
                pickerRow("网易云默认音质", selection: Binding(
                    get: { appState.preferredQuality },
                    set: { appState.switchQuality($0) }
                )) {
                    ForEach(StreamQuality.allCases) { q in
                        Text(q.displayName).tag(q)
                    }
                }
                Divider().padding(.leading, 16)
                switchRow(
                    title: "同步听歌数据至网易云音乐",
                    summary: "播放完成后上报听歌记录用于精准日推",
                    isOn: Binding(
                        get: { appState.settings.scrobbleNetease },
                        set: { v in appState.updateSettings { $0.scrobbleNetease = v } }
                    )
                )
                Divider().padding(.leading, 16)
                switchRow(
                    title: "显示 VIP 歌曲标识",
                    isOn: Binding(
                        get: { appState.settings.showNeteaseVip },
                        set: { v in appState.updateSettings { $0.showNeteaseVip = v } }
                    )
                )
                Divider().padding(.leading, 16)
                pickerRow("首页横幅", selection: Binding(
                    get: { appState.settings.homeBannerStyle },
                    set: { v in appState.updateSettings { $0.homeBannerStyle = v } }
                )) {
                    ForEach(HomeBannerStyle.allCases) { st in
                        Text(st.title).tag(st)
                    }
                }
                Divider().padding(.leading, 16)
                NavigationLink {
                    HomeSectionOrderView(isQq: false)
                } label: {
                    ClioSettingsRow(title: "网易云首页排序", summary: "自定义首页板块显示顺序与开关")
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var qqTab: some View {
        Group {
            ClioSettingsGroup(title: "账号") {
                ClioSettingsRow(
                    title: "QQ 音乐账号",
                    summary: "点击网页登录以同步个人歌单与高品音质",
                    trailingText: appState.qqCookie.isEmpty ? "未登录" : "已登录"
                ) { showQqLogin = true }
                if !appState.qqCookie.isEmpty {
                    Divider().padding(.leading, 16)
                    ClioSettingsRow(title: "退出登录", showChevron: false) {
                        appState.logoutQq()
                    }
                }
            }

            ClioSettingsGroup(title: "播放与展示") {
                pickerRow("QQ 音乐默认音质", selection: Binding(
                    get: { appState.settings.qqQuality },
                    set: { v in appState.updateSettings { $0.qqQuality = v } }
                )) {
                    ForEach(StreamQuality.allCases) { q in
                        Text(q.displayName).tag(q)
                    }
                }
                Divider().padding(.leading, 16)
                switchRow(
                    title: "显示 VIP 歌曲标识",
                    isOn: Binding(
                        get: { appState.settings.showQqVip },
                        set: { v in appState.updateSettings { $0.showQqVip = v } }
                    )
                )
                Divider().padding(.leading, 16)
                NavigationLink {
                    HomeSectionOrderView(isQq: true)
                } label: {
                    ClioSettingsRow(title: "QQ 首页排序", summary: "自定义 QQ 音乐首页板块顺序")
                }
                .buttonStyle(.plain)
            }
        }
    }
}

// MARK: - 首页板块排序与显隐（同时支持网易云 & QQ）
struct HomeSectionOrderView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    let isQq: Bool
    var isModal: Bool = false

    private var order: [String] {
        isQq ? appState.settings.qqHomeOrder : appState.settings.neteaseHomeOrder
    }

    private var hidden: [String] {
        isQq ? appState.settings.qqHomeHidden : appState.settings.neteaseHomeHidden
    }

    var body: some View {
        List {
            Section {
                Text("拖动右侧把手调整顺序，关闭开关可隐藏板块；修改会立即生效。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            ForEach(order, id: \.self) { id in
                let isHidden = hidden.contains(id)
                HStack {
                    Text(HomeSectionMeta.title(for: id))
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { !isHidden },
                        set: { show in
                            appState.updateSettings { s in
                                if isQq {
                                    if show { s.qqHomeHidden.removeAll { $0 == id } }
                                    else if !s.qqHomeHidden.contains(id) { s.qqHomeHidden.append(id) }
                                } else {
                                    if show { s.neteaseHomeHidden.removeAll { $0 == id } }
                                    else if !s.neteaseHomeHidden.contains(id) { s.neteaseHomeHidden.append(id) }
                                }
                            }
                        }
                    ))
                    .labelsHidden()
                }
            }
            .onMove { from, to in
                appState.updateSettings { s in
                    if isQq {
                        s.qqHomeOrder.move(fromOffsets: from, toOffset: to)
                    } else {
                        s.neteaseHomeOrder.move(fromOffsets: from, toOffset: to)
                    }
                }
            }
        }
        .environment(\.editMode, .constant(.active))
        .navigationTitle(isQq ? "QQ 首页排序" : "网易云首页排序")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if isModal {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

// MARK: - 音源管理（含加载状态指示、一键测速测试与实时解析诊断日志）
struct SourcesSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var showImporter = false
    @State private var banner: String?
    @State private var isTesting = false
    @State private var testResult: String?
    @State private var logs: [String] = []

    private var lxVersionText: String {
        let version = LxSourceEngine.shared.scriptVersion
        guard !version.isEmpty else { return "未知版本" }
        return version.hasPrefix("v") ? version : "v\(version)"
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                // 音源状态概览卡
                ClioSettingsGroup(title: "当前音源状态") {
                    HStack(spacing: 12) {
                        Circle()
                            .fill(LxSourceEngine.shared.isLoaded ? Color.green : Color.orange)
                            .frame(width: 10, height: 10)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(LxSourceEngine.shared.isLoaded
                                 ? "\(appState.lxScriptIsBuiltin ? "内置音源" : "自定义音源")：\(LxSourceEngine.shared.scriptName) (\(lxVersionText))"
                                 : (LxSourceEngine.shared.hasBuiltinScript
                                    ? "未启用音源脚本（可在下方恢复内置音源）"
                                    : "未导入自定义 LX 音源"))
                                .font(.subheadline.weight(.semibold))
                            if LxSourceEngine.shared.isLoaded {
                                Text("支持平台：\(LxSourceEngine.shared.supportedSourceList.joined(separator: " / "))")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            } else if !LxSourceEngine.shared.lastError.isEmpty {
                                Text("错误：\(LxSourceEngine.shared.lastError)")
                                    .font(.caption)
                                    .foregroundStyle(.red)
                            }
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 14)

                    if let testResult {
                        Divider().padding(.leading, 16)
                        Text(testResult)
                            .font(.caption)
                            .foregroundStyle(testResult.hasPrefix("✅") ? .green : .orange)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                    }

                    if LxSourceEngine.shared.isLoaded {
                        Divider().padding(.leading, 16)
                        ClioSettingsRow(
                            title: isTesting ? "正在测试解析…" : "一键测试音源解析",
                            summary: "实测当前脚本能否成功返回播放直链并测算耗时",
                            showChevron: false
                        ) {
                            guard !isTesting else { return }
                            isTesting = true
                            Task {
                                let res = await LxSourceEngine.shared.testActiveSource()
                                testResult = (res.success ? "✅ " : "❌ ") + res.message
                                logs = LxSourceEngine.shared.diagnosticLogs()
                                isTesting = false
                            }
                        }
                    }
                }

                ClioSettingsGroup(title: "内置平台开关") {
                    switchRow(title: "网易云音乐", isOn: Binding(
                        get: { appState.settings.enableNeteaseSource },
                        set: { v in appState.updateSettings { $0.enableNeteaseSource = v } }
                    ))
                    Divider().padding(.leading, 16)
                    switchRow(title: "QQ 音乐", isOn: Binding(
                        get: { appState.settings.enableQqSource },
                        set: { v in appState.updateSettings { $0.enableQqSource = v } }
                    ))
                    Divider().padding(.leading, 16)
                    switchRow(title: "酷我音乐", isOn: Binding(
                        get: { appState.settings.enableKuwoSource },
                        set: { v in appState.updateSettings { $0.enableKuwoSource = v } }
                    ))
                    Divider().padding(.leading, 16)
                    switchRow(title: "酷狗音乐", isOn: Binding(
                        get: { appState.settings.enableKugouSource },
                        set: { v in appState.updateSettings { $0.enableKugouSource = v } }
                    ))
                }

                ClioSettingsGroup(title: "LX 音源脚本 (.js)") {
                    ClioSettingsRow(
                        title: "导入 LX 音源脚本",
                        summary: "支持标准 LX Music v2 自定义音源 .js 文件",
                        trailingText: appState.lxScriptName.isEmpty ? "未导入" : appState.lxScriptName
                    ) { showImporter = true }

                    if !appState.lxScriptName.isEmpty {
                        Divider().padding(.leading, 16)
                        ClioSettingsRow(
                            title: "移除当前音源脚本",
                            summary: appState.lxScriptIsBuiltin
                                ? "移除后不会在下次启动时自动恢复，可随时重新恢复内置音源"
                                : "移除后将回落至平台直连解析",
                            showChevron: false
                        ) {
                            appState.removeCurrentLxSource()
                            testResult = nil
                            logs = LxSourceEngine.shared.diagnosticLogs()
                        }
                    }

                    if LxSourceEngine.shared.hasBuiltinScript,
                       !(appState.lxScriptIsBuiltin && !appState.lxScriptName.isEmpty) {
                        Divider().padding(.leading, 16)
                        ClioSettingsRow(
                            title: "恢复内置音源",
                            summary: "重新启用随 App 打包的聆澜音源脚本（无需导入文件）",
                            showChevron: false
                        ) {
                            let ok = appState.restoreBuiltinLxSource()
                            testResult = nil
                            logs = LxSourceEngine.shared.diagnosticLogs()
                            banner = ok
                                ? "已恢复内置音源：\(LxSourceEngine.shared.scriptName)（\(lxVersionText)）"
                                : "内置音源恢复失败：\(LxSourceEngine.shared.lastError)"
                        }
                    }
                }

                // 实时解析诊断日志
                ClioSettingsGroup(title: "音源诊断日志") {
                    HStack {
                        Button("刷新日志") {
                            logs = LxSourceEngine.shared.diagnosticLogs()
                        }
                        .font(.caption.weight(.medium))
                        Spacer()
                        Button("清空") {
                            LxSourceEngine.shared.clearLogs()
                            logs = []
                        }
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)

                    Divider().padding(.leading, 16)

                    if logs.isEmpty {
                        Text("暂无解析记录，点播任意歌曲或点击上方「一键测试」后将在此显示详细耗时与结果。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(16)
                    } else {
                        VStack(alignment: .leading, spacing: 6) {
                            ForEach(Array(logs.prefix(20).enumerated()), id: \.offset) { _, line in
                                Text(line)
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundStyle(line.contains("成功") ? .green : (line.contains("异常") || line.contains("失败") ? .red : .secondary))
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                        .padding(14)
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("音源管理")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            logs = LxSourceEngine.shared.diagnosticLogs()
        }
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.item, .data, .javaScript, .sourceCode, .plainText],
            allowsMultipleSelection: false
        ) { result in
            switch result {
            case .success(let urls):
                guard let first = urls.first else { return }
                let ok = appState.importLxScript(from: first)
                logs = LxSourceEngine.shared.diagnosticLogs()
                banner = ok
                    ? "LX 音源导入成功：\(LxSourceEngine.shared.scriptName)（支持：\(LxSourceEngine.shared.supportedSourceList.joined(separator: ","))）"
                    : "脚本加载异常：\(LxSourceEngine.shared.lastError)"
            case .failure(let error):
                banner = "无法打开所选文件：\(error.localizedDescription)"
            }
        }
        .alert("提示", isPresented: Binding(get: { banner != nil }, set: { if !$0 { banner = nil } })) {
            Button("确定", role: .cancel) { banner = nil }
        } message: {
            Text(banner ?? "")
        }
    }
}

// MARK: - 正在播放界面设置
struct NowPlayingSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "背景与视觉") {
                    pickerRow("界面主题", selection: Binding(
                        get: { appState.settings.playerBackground },
                        set: { v in appState.updateSettings { $0.playerBackground = v } }
                    )) {
                        ForEach(PlayerBackgroundStyle.allCases) { st in
                            Text(st.title).tag(st)
                        }
                    }
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "背景模糊程度",
                        valueText: "\(Int(appState.settings.playerBlurAmount * 100))%",
                        value: Binding(
                            get: { appState.settings.playerBlurAmount },
                            set: { v in appState.updateSettings { $0.playerBlurAmount = v } }
                        ),
                        range: 0.4...1.8
                    )
                    Divider().padding(.leading, 16)
                    pickerRow("炫光进度条", selection: Binding(
                        get: { appState.settings.glowProgressStyle },
                        set: { v in appState.updateSettings { $0.glowProgressStyle = v } }
                    )) {
                        ForEach(GlowProgressStyle.allCases) { st in
                            Text(st.title).tag(st)
                        }
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("特殊效果", selection: Binding(
                        get: { appState.settings.playerEffect },
                        set: { v in appState.updateSettings { $0.playerEffect = v } }
                    )) {
                        ForEach(PlayerEffectStyle.allCases) { st in
                            Text(st.title).tag(st)
                        }
                    }
                }

                ClioSettingsGroup(title: "封面与交互") {
                    pickerRow("封面主题", selection: Binding(
                        get: { appState.settings.coverTheme },
                        set: { v in appState.updateSettings { $0.coverTheme = v } }
                    )) {
                        ForEach(CoverThemeStyle.allCases) { st in
                            Text(st.title).tag(st)
                        }
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("切歌时的封面动画", selection: Binding(
                        get: { appState.settings.coverAnimation },
                        set: { v in appState.updateSettings { $0.coverAnimation = v } }
                    )) {
                        ForEach(CoverAnimationStyle.allCases) { st in
                            Text(st.title).tag(st)
                        }
                    }
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "沉浸式封面",
                        summary: "全高铺开封面并柔化边缘融入背景，还原沉浸视觉",
                        isOn: Binding(
                            get: { appState.settings.immersiveCover },
                            set: { v in appState.updateSettings { $0.immersiveCover = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "横屏自动进入 Coverflow",
                        isOn: Binding(
                            get: { appState.settings.landscapeAutoCoverflow },
                            set: { v in appState.updateSettings { $0.landscapeAutoCoverflow = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "封面圆角",
                        valueText: "\(Int(appState.settings.coverCornerRadius)) pt",
                        value: Binding(
                            get: { appState.settings.coverCornerRadius },
                            set: { v in appState.updateSettings { $0.coverCornerRadius = v } }
                        ),
                        range: 8...36
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "左右滑动切歌",
                        summary: "在播放页左右滑动封面即可切换上一首/下一首",
                        isOn: Binding(
                            get: { appState.settings.swipeCoverToSwitch },
                            set: { v in appState.updateSettings { $0.swipeCoverToSwitch = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "显示音质信息徽章",
                        isOn: Binding(
                            get: { appState.settings.showAudioInfoBadge },
                            set: { v in appState.updateSettings { $0.showAudioInfoBadge = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "显示音量控件",
                        isOn: Binding(
                            get: { appState.settings.showVolumeControl },
                            set: { v in appState.updateSettings { $0.showVolumeControl = v } }
                        )
                    )
                }

                ClioSettingsGroup(title: "歌词") {
                    pickerRow("歌词主题", selection: Binding(
                        get: { appState.settings.lyricTheme },
                        set: { v in appState.updateSettings { $0.lyricTheme = v } }
                    )) {
                        ForEach(LyricThemeStyle.allCases) { st in
                            Text(st.rawValue).tag(st)
                        }
                    }
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "沉浸柔焦歌词",
                        summary: "当前行锐利高亮，非当前行轻微柔焦模糊",
                        isOn: Binding(
                            get: { appState.settings.immersiveLyrics },
                            set: { v in appState.updateSettings { $0.immersiveLyrics = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "歌词自动沉浸",
                        summary: "进入歌词页无操作一段时间后自动隐藏顶部与底部控件",
                        isOn: Binding(
                            get: { appState.settings.lyricAutoImmerse },
                            set: { v in appState.updateSettings { $0.lyricAutoImmerse = v } }
                        )
                    )
                    if appState.settings.lyricAutoImmerse {
                        Divider().padding(.leading, 16)
                        sliderRow(
                            title: "沉浸等待时间",
                            valueText: "\(Int(appState.settings.lyricAutoImmerseSeconds)) 秒",
                            value: Binding(
                                get: { appState.settings.lyricAutoImmerseSeconds },
                                set: { v in appState.updateSettings { $0.lyricAutoImmerseSeconds = v } }
                            ),
                            range: 2...20
                        )
                    }
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "显示歌词翻译",
                        isOn: Binding(
                            get: { appState.settings.showLyricTranslation },
                            set: { v in appState.updateSettings { $0.showLyricTranslation = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "显示歌词时屏幕常亮",
                        isOn: Binding(
                            get: { appState.settings.keepScreenOnLyrics },
                            set: { v in appState.updateSettings { $0.keepScreenOnLyrics = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "主歌词字号",
                        valueText: "\(Int(appState.settings.lyricFontSize)) pt",
                        value: Binding(
                            get: { appState.settings.lyricFontSize },
                            set: { v in appState.updateSettings { $0.lyricFontSize = v } }
                        ),
                        range: 16...32
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "翻译字号缩放",
                        valueText: "\(Int(appState.settings.lyricTranslationScale * 100))%",
                        value: Binding(
                            get: { appState.settings.lyricTranslationScale },
                            set: { v in appState.updateSettings { $0.lyricTranslationScale = v } }
                        ),
                        range: 0.5...1.0
                    )
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("正在播放界面")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 音效（20 种内置精细预设 + 10 段频率响应曲线 + 自定义均衡器）
struct AudioEffectsSettingsView: View {
    @EnvironmentObject var appState: AppState
    private let freqLabels = ["31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"]

    private var activeBands: [Double] {
        AudioPlayerManager.eqBands(for: appState.settings.eqPreset, custom: appState.settings.customEqBands)
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                // 频率响应曲线实时预览
                ClioSettingsGroup(title: "频率响应预览") {
                    HStack(alignment: .bottom, spacing: 8) {
                        ForEach(0..<10, id: \.self) { idx in
                            let val = activeBands[idx]
                            let norm = max(0.08, min(1.0, (val + 6.0) / 14.0))
                            VStack(spacing: 4) {
                                Text(String(format: "%+.0f", val))
                                    .font(.system(size: 9).monospacedDigit())
                                    .foregroundStyle(.secondary)
                                RoundedRectangle(cornerRadius: 4, style: .continuous)
                                    .fill(appState.effectiveAccentColor.gradient)
                                    .frame(height: 86 * norm)
                                Text(freqLabels[idx])
                                    .font(.system(size: 9))
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                    .frame(height: 126, alignment: .bottom)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 14)
                }

                ClioSettingsGroup(title: "均衡器与风格") {
                    pickerRow("内置音效预设", selection: Binding(
                        get: { appState.settings.eqPreset },
                        set: { v in appState.updateSettings { $0.eqPreset = v } }
                    )) {
                        ForEach(EqPreset.allCases) { preset in
                            Text(preset.rawValue).tag(preset)
                        }
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("声音整体风格", selection: Binding(
                        get: { appState.settings.soundOverallStyle },
                        set: { v in appState.updateSettings { $0.soundOverallStyle = v } }
                    )) {
                        Text("经典").tag("经典")
                        Text("均衡").tag("均衡")
                        Text("原声").tag("原声")
                    }
                }

                if appState.settings.eqPreset == .smart {
                    ClioSettingsGroup(title: "自定义 10 段均衡器 (dB)") {
                        ForEach(0..<10, id: \.self) { idx in
                            sliderRow(
                                title: "\(freqLabels[idx]) Hz",
                                valueText: String(format: "%+.1f dB", appState.settings.customEqBands[idx]),
                                value: Binding(
                                    get: {
                                        appState.settings.customEqBands.indices.contains(idx)
                                            ? appState.settings.customEqBands[idx] : 0
                                    },
                                    set: { val in
                                        appState.updateSettings { s in
                                            if s.customEqBands.count != 10 { s.customEqBands = Array(repeating: 0, count: 10) }
                                            s.customEqBands[idx] = val
                                        }
                                    }
                                ),
                                range: -6...8
                            )
                            if idx < 9 { Divider().padding(.leading, 16) }
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("音效")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 音频（淡入淡出 / 智能混音 / 倍速 / 上一首行为 / 混音 / 防爆音）
struct AudioSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "过渡与混音") {
                    switchRow(
                        title: "淡入淡出过渡",
                        summary: "播放、暂停与切歌时自动平滑渐变音量",
                        isOn: Binding(
                            get: { appState.settings.fadeEnabled },
                            set: { v in appState.updateSettings { $0.fadeEnabled = v } }
                        )
                    )
                    if appState.settings.fadeEnabled {
                        Divider().padding(.leading, 16)
                        switchRow(
                            title: "智能混音自动计算衔接时长",
                            isOn: Binding(
                                get: { appState.settings.auraMixAutoCrossfade },
                                set: { v in appState.updateSettings { $0.auraMixAutoCrossfade = v } }
                            )
                        )
                        Divider().padding(.leading, 16)
                        sliderRow(
                            title: "过渡时长",
                            valueText: "\(Int(appState.settings.fadeMs)) ms",
                            value: Binding(
                                get: { appState.settings.fadeMs },
                                set: { v in appState.updateSettings { $0.fadeMs = v } }
                            ),
                            range: 100...3000
                        )
                    }
                }

                ClioSettingsGroup(title: "播放控制与保护") {
                    sliderRow(
                        title: "播放倍速",
                        valueText: String(format: "%.2gx", appState.settings.playbackSpeed),
                        value: Binding(
                            get: { appState.settings.playbackSpeed },
                            set: { v in appState.updateSettings { $0.playbackSpeed = v } }
                        ),
                        range: 0.5...2.0
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "原生上一首行为",
                        summary: "播放超过 3 秒时点击上一首回到本曲开头",
                        isOn: Binding(
                            get: { appState.settings.nativePreviousBehavior },
                            set: { v in appState.updateSettings { $0.nativePreviousBehavior = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "始终播放",
                        summary: "允许与其他应用的音频混合播放",
                        isOn: Binding(
                            get: { appState.settings.audioMixAlwaysPlay },
                            set: { v in appState.updateSettings { $0.audioMixAlwaysPlay = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "防爆音削波保护",
                        isOn: Binding(
                            get: { appState.settings.clippingProtection },
                            set: { v in appState.updateSettings { $0.clippingProtection = v } }
                        )
                    )
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("音频")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 本地设置（首页展示资料 + 系统文件导入）
struct LocalSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var showImporter = false

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "首页展示") {
                    textFieldRow("用户名", text: Binding(
                        get: { appState.settings.localNickname },
                        set: { v in appState.updateSettings { $0.localNickname = v } }
                    ))
                    Divider().padding(.leading, 16)
                    textFieldRow("首页签名", text: Binding(
                        get: { appState.settings.localSignature },
                        set: { v in appState.updateSettings { $0.localSignature = v } }
                    ))
                    Divider().padding(.leading, 16)
                    pickerRow("首页横幅", selection: Binding(
                        get: { appState.settings.homeBannerStyle },
                        set: { v in appState.updateSettings { $0.homeBannerStyle = v } }
                    )) {
                        ForEach(HomeBannerStyle.allCases) { st in
                            Text(st.title).tag(st)
                        }
                    }
                }

                ClioSettingsGroup(title: "本地音频库") {
                    ClioSettingsRow(
                        title: "通过系统「文件」导入音频",
                        summary: "支持 FLAC / MP3 / M4A / WAV 等格式",
                        trailingText: "\(appState.localSongs.count) 首"
                    ) { showImporter = true }
                    Divider().padding(.leading, 16)
                    NavigationLink {
                        BlockedSongsView()
                    } label: {
                        ClioSettingsRow(
                            title: "已屏蔽的歌曲",
                            trailingText: "\(appState.blockedSongIds.count) 首"
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("本地")
        .navigationBarTitleDisplayMode(.inline)
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.audio],
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                appState.importLocalAudio(urls: urls)
            }
        }
    }
}

// MARK: - 艺术家与专辑（1:1 还原 5 项 Apple Music 增强开关）
struct ArtistAlbumSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "艺术家") {
                    switchRow(
                        title: "从 Apple Music 获取艺术家图片",
                        isOn: Binding(
                            get: { appState.settings.appleMusicArtistArt },
                            set: { v in appState.updateSettings { $0.appleMusicArtistArt = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "动态艺术家图片",
                        isOn: Binding(
                            get: { appState.settings.appleMusicDynamicArtist },
                            set: { v in appState.updateSettings { $0.appleMusicDynamicArtist = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "歌手艺术字",
                        isOn: Binding(
                            get: { appState.settings.appleMusicArtistLogo },
                            set: { v in appState.updateSettings { $0.appleMusicArtistLogo = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    textFieldRow("多艺人分隔符", text: Binding(
                        get: { appState.settings.artistSeparator },
                        set: { v in appState.updateSettings { $0.artistSeparator = v } }
                    ))
                }

                ClioSettingsGroup(title: "专辑") {
                    switchRow(
                        title: "专辑页面显示动态封面",
                        isOn: Binding(
                            get: { appState.settings.appleMusicMotionAlbum },
                            set: { v in appState.updateSettings { $0.appleMusicMotionAlbum = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "从 Apple Music 获取唱片公司信息",
                        isOn: Binding(
                            get: { appState.settings.appleMusicAlbumLabel },
                            set: { v in appState.updateSettings { $0.appleMusicAlbumLabel = v } }
                        )
                    )
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("艺术家与专辑")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 大模型翻译
struct LlmTranslationSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var fetchedModels: [String] = []
    @State private var isFetchingModels = false
    @State private var statusMessage: String?

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "服务商与接口") {
                    switchRow(
                        title: "启用大模型歌词翻译",
                        isOn: Binding(
                            get: { appState.settings.llmEnabled },
                            set: { v in appState.updateSettings { $0.llmEnabled = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    pickerRow("服务商类型", selection: Binding(
                        get: { appState.settings.llmProvider },
                        set: { v in appState.updateSettings { $0.llmProvider = v } }
                    )) {
                        Text("OpenAI 兼容").tag("openai")
                        Text("Anthropic 兼容").tag("anthropic")
                    }
                    Divider().padding(.leading, 16)
                    pickerRow("目标语言", selection: Binding(
                        get: { appState.settings.llmTargetLanguage },
                        set: { v in appState.updateSettings { $0.llmTargetLanguage = v } }
                    )) {
                        Text("简体中文").tag("简体中文")
                        Text("繁體中文").tag("繁體中文")
                        Text("English").tag("English")
                        Text("日本語").tag("日本語")
                    }
                    Divider().padding(.leading, 16)
                    textFieldRow("API Base URL", text: Binding(
                        get: { appState.settings.llmBaseUrl },
                        set: { v in appState.updateSettings { $0.llmBaseUrl = v } }
                    ))
                    Divider().padding(.leading, 16)
                    textFieldRow("API Key", text: Binding(
                        get: { appState.settings.llmApiKey },
                        set: { v in appState.updateSettings { $0.llmApiKey = v } }
                    ))
                    Divider().padding(.leading, 16)
                    textFieldRow("模型名称", text: Binding(
                        get: { appState.settings.llmModel },
                        set: { v in appState.updateSettings { $0.llmModel = v } }
                    ))
                    if !fetchedModels.isEmpty {
                        Divider().padding(.leading, 16)
                        pickerRow("快速选择模型", selection: Binding(
                            get: { appState.settings.llmModel },
                            set: { v in appState.updateSettings { $0.llmModel = v } }
                        )) {
                            ForEach(fetchedModels, id: \.self) { m in
                                Text(m).tag(m)
                            }
                        }
                    }
                    Divider().padding(.leading, 16)
                    textFieldRow("系统提示词", text: Binding(
                        get: { appState.settings.llmSystemPrompt },
                        set: { v in appState.updateSettings { $0.llmSystemPrompt = v } }
                    ))
                }

                ClioSettingsGroup(title: "工具与缓存") {
                    ClioSettingsRow(
                        title: isFetchingModels ? "正在拉取模型列表…" : "在线拉取可用模型列表",
                        showChevron: false
                    ) {
                        guard !isFetchingModels else { return }
                        isFetchingModels = true
                        Task {
                            let models = await LlmTranslator.shared.fetchModels(
                                baseUrl: appState.settings.llmBaseUrl,
                                apiKey: appState.settings.llmApiKey
                            )
                            fetchedModels = models
                            isFetchingModels = false
                            statusMessage = models.isEmpty ? "未能拉取到模型列表，请检查 Base URL 与 API Key" : "已拉取 \(models.count) 个可用模型"
                        }
                    }
                    Divider().padding(.leading, 16)
                    ClioSettingsRow(title: "清空翻译缓存", showChevron: false) {
                        Task {
                            await LlmTranslator.shared.clearCache()
                            statusMessage = "已清空大模型翻译缓存"
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("大模型翻译")
        .navigationBarTitleDisplayMode(.inline)
        .alert("提示", isPresented: Binding(get: { statusMessage != nil }, set: { if !$0 { statusMessage = nil } })) {
            Button("确定", role: .cancel) { statusMessage = nil }
        } message: {
            Text(statusMessage ?? "")
        }
    }
}

struct BlockedSongsView: View {
    @EnvironmentObject var appState: AppState

    private var blockedSongs: [Song] {
        appState.allKnownSongs().filter { appState.blockedSongIds.contains($0.id) }
    }

    var body: some View {
        List {
            if appState.blockedSongIds.isEmpty {
                Text("暂无已屏蔽歌曲")
                    .foregroundStyle(.secondary)
            } else {
                ForEach(Array(appState.blockedSongIds), id: \.self) { id in
                    let song = blockedSongs.first(where: { $0.id == id })
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(song?.title ?? id).font(.body.weight(.medium))
                            if let artist = song?.artist {
                                Text(artist).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        Button("恢复") {
                            if let song {
                                appState.toggleBlockSong(song)
                            } else {
                                appState.blockedSongIds.remove(id)
                                UserDefaults.standard.set(Array(appState.blockedSongIds), forKey: "clio.blockedSongs")
                            }
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                    }
                }
            }
        }
        .navigationTitle("已屏蔽的歌曲")
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct LegalDocumentView: View {
    let title: String
    let content: String

    var body: some View {
        ScrollView {
            Text(content)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(18)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                .padding(18)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Shared Setting Row Helpers
func switchRow(title: String, summary: String? = nil, isOn: Binding<Bool>) -> some View {
    HStack(spacing: 12) {
        VStack(alignment: .leading, spacing: 3) {
            Text(title).font(.body)
            if let summary, !summary.isEmpty {
                Text(summary).font(.caption).foregroundStyle(.secondary)
            }
        }
        Spacer()
        Toggle("", isOn: isOn).labelsHidden()
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 12)
}

func sliderRow(title: String, valueText: String, value: Binding<Double>, range: ClosedRange<Double>) -> some View {
    VStack(alignment: .leading, spacing: 6) {
        HStack {
            Text(title).font(.body)
            Spacer()
            Text(valueText).font(.subheadline.monospacedDigit()).foregroundStyle(.secondary)
        }
        Slider(value: value, in: range)
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 12)
}

func pickerRow<SelectionValue: Hashable, Content: View>(
    _ title: String,
    selection: Binding<SelectionValue>,
    @ViewBuilder content: () -> Content
) -> some View {
    HStack {
        Text(title).font(.body)
        Spacer()
        Picker(title, selection: selection, content: content)
            .pickerStyle(.menu)
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 10)
}

func textFieldRow(_ title: String, text: Binding<String>) -> some View {
    VStack(alignment: .leading, spacing: 4) {
        Text(title).font(.caption).foregroundStyle(.secondary)
        TextField(title, text: text)
            .textInputAutocapitalization(.never)
            .disableAutocorrection(true)
            .font(.subheadline)
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 10)
}
