import SwiftUI
import UniformTypeIdentifiers

// MARK: - 主题与颜色
struct ThemeSettingsView: View {
    @EnvironmentObject var appState: AppState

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
                    switchRow(
                        title: "关闭高级材质",
                        summary: "开启后，玻璃、流光等高级材质自动回退为纯色",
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
                    Divider().padding(.leading, 16)
                    HStack(spacing: 12) {
                        ForEach(AccentThemeColor.allCases) { theme in
                            Button {
                                appState.updateSettings { $0.accentColor = theme }
                            } label: {
                                Circle()
                                    .fill(theme.color)
                                    .frame(width: 32, height: 32)
                                    .overlay {
                                        if appState.settings.accentColor == theme {
                                            Image(systemName: "checkmark")
                                                .font(.caption.bold())
                                                .foregroundStyle(.white)
                                        }
                                    }
                            }
                            .buttonStyle(.plain)
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 16)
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

// MARK: - 底部导航栏材质参数调整
struct NavigationMaterialSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                // 实时预览条
                HStack(spacing: 24) {
                    Image(systemName: "house.fill")
                    Image(systemName: "square.grid.2x2.fill")
                    Image(systemName: "music.note.list")
                }
                .font(.title3)
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity)
                .frame(height: 58)
                .clioGlass(
                    RoundedRectangle(cornerRadius: appState.settings.navMaterial.cornerRadius, style: .continuous),
                    shadowRadius: 14,
                    tintOpacity: appState.settings.navMaterial.surfaceAlpha
                )
                .padding(.vertical, 10)

                ClioSettingsGroup(title: "材质参数") {
                    sliderRow(
                        title: "表面透明度",
                        valueText: "\(Int(appState.settings.navMaterial.surfaceAlpha * 100))%",
                        value: Binding(
                            get: { appState.settings.navMaterial.surfaceAlpha },
                            set: { v in appState.updateSettings { $0.navMaterial.surfaceAlpha = v } }
                        ),
                        range: 0.02...0.45
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "高光强度",
                        valueText: "\(Int(appState.settings.navMaterial.highlightAlpha * 100))%",
                        value: Binding(
                            get: { appState.settings.navMaterial.highlightAlpha },
                            set: { v in appState.updateSettings { $0.navMaterial.highlightAlpha = v } }
                        ),
                        range: 0.0...1.0
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "折射强度",
                        valueText: "\(Int(appState.settings.navMaterial.refraction))",
                        value: Binding(
                            get: { appState.settings.navMaterial.refraction },
                            set: { v in appState.updateSettings { $0.navMaterial.refraction = v } }
                        ),
                        range: 0...100
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "胶囊圆角",
                        valueText: "\(Int(appState.settings.navMaterial.cornerRadius)) pt",
                        value: Binding(
                            get: { appState.settings.navMaterial.cornerRadius },
                            set: { v in appState.updateSettings { $0.navMaterial.cornerRadius = v } }
                        ),
                        range: 14...32
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "色散效果",
                        summary: "模拟液态玻璃边缘轻微色散高光",
                        isOn: Binding(
                            get: { appState.settings.navMaterial.dispersion },
                            set: { v in appState.updateSettings { $0.navMaterial.dispersion = v } }
                        )
                    )
                }

                ClioSettingsGroup(title: "重置") {
                    ClioSettingsRow(title: "恢复默认材质参数", showChevron: false) {
                        appState.updateSettings { $0.navMaterial = NavMaterialConfig() }
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("底部导航栏材质参数调整")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 云端设置（通用 / 网易云音乐 / QQ音乐 三栏）
struct CloudSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var tab = 0
    @State private var showNeteaseLogin = false
    @State private var showQqLogin = false
    @State private var clearedTip = false

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                Picker("云端分组", selection: $tab) {
                    Text("通用").tag(0)
                    Text("网易云音乐").tag(1)
                    Text("QQ音乐").tag(2)
                }
                .pickerStyle(.segmented)

                if tab == 0 {
                    ClioSettingsGroup(title: "内容与显示") {
                        pickerRow("云端默认分栏", selection: Binding(
                            get: { appState.settings.cloudDefaultTab },
                            set: { v in appState.updateSettings { $0.cloudDefaultTab = v } }
                        )) {
                            ForEach(CloudDefaultTab.allCases) { item in
                                Text(item.title).tag(item)
                            }
                        }
                        Divider().padding(.leading, 16)
                        pickerRow("云端默认搜索平台", selection: Binding(
                            get: { SearchScope(rawValue: appState.settings.cloudDefaultSearchScope) ?? .all },
                            set: { v in appState.updateSettings { $0.cloudDefaultSearchScope = v.rawValue } }
                        )) {
                            ForEach(SearchScope.allCases) { item in
                                Text(item.title).tag(item)
                            }
                        }
                        Divider().padding(.leading, 16)
                        pickerRow("首页内容", selection: Binding(
                            get: { appState.settings.homeContent },
                            set: { v in appState.updateSettings { $0.homeContent = v } }
                        )) {
                            ForEach(HomeContentMode.allCases) { item in
                                Text(item.title).tag(item)
                            }
                        }
                    }

                    ClioSettingsGroup(title: "流量与缓存") {
                        pickerRow("移动网络音质", selection: Binding(
                            get: { appState.settings.cellularQuality },
                            set: { v in appState.updateSettings { $0.cellularQuality = v } }
                        )) {
                            ForEach(StreamQuality.allCases) { q in
                                Text(q.displayName).tag(q)
                            }
                        }
                        Divider().padding(.leading, 16)
                        switchRow(
                            title: "仅在 Wi-Fi 下加载动态封面",
                            summary: "避免在移动网络下消耗过多流量",
                            isOn: Binding(
                                get: { appState.settings.wifiOnlyMotionCover },
                                set: { v in appState.updateSettings { $0.wifiOnlyMotionCover = v } }
                            )
                        )
                        Divider().padding(.leading, 16)
                        ClioSettingsRow(title: "清除云端缓存", summary: "清理主页快照与图片网络缓存", showChevron: false) {
                            appState.clearHomeCache()
                            clearedTip = true
                        }
                    }
                } else if tab == 1 {
                    ClioSettingsGroup(title: "账号") {
                        ClioSettingsRow(
                            title: "网易云音乐官方登录",
                            summary: "直接登录，无需配置服务器或 API 地址",
                            trailingText: appState.neteaseCookie.isEmpty ? "未登录" : "已登录"
                        ) { showNeteaseLogin = true }
                    }
                    ClioSettingsGroup(title: "播放与偏好") {
                        pickerRow("默认播放音质", selection: Binding(
                            get: { appState.preferredQuality },
                            set: { appState.switchQuality($0) }
                        )) {
                            ForEach(StreamQuality.allCases) { q in
                                Text(q.displayName).tag(q)
                            }
                        }
                        Divider().padding(.leading, 16)
                        switchRow(
                            title: "心动模式",
                            isOn: Binding(
                                get: { appState.settings.heartbeatEnabled },
                                set: { v in appState.updateSettings { $0.heartbeatEnabled = v } }
                            )
                        )
                    }
                    ClioSettingsGroup(title: "首页横幅与模块") {
                        NavigationLink {
                            HomeSectionOrderView()
                        } label: {
                            ClioSettingsRow(title: "首页排序", summary: "自定义首页各模块显示顺序与开关")
                        }
                        .buttonStyle(.plain)
                    }
                } else {
                    ClioSettingsGroup(title: "账号") {
                        ClioSettingsRow(
                            title: "QQ音乐官方登录",
                            summary: "直接登录，无需配置服务器或 API 地址",
                            trailingText: appState.qqCookie.isEmpty ? "未登录" : "已登录"
                        ) { showQqLogin = true }
                    }
                    ClioSettingsGroup(title: "播放与偏好") {
                        pickerRow("QQ音乐默认音质", selection: Binding(
                            get: { appState.preferredQuality },
                            set: { appState.switchQuality($0) }
                        )) {
                            ForEach(StreamQuality.allCases) { q in
                                Text(q.displayName).tag(q)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("云端")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showNeteaseLogin) {
            LoginWebView(platform: .netease) { cookie in
                appState.saveNeteaseCookie(cookie)
                showNeteaseLogin = false
            }
        }
        .sheet(isPresented: $showQqLogin) {
            LoginWebView(platform: .qq) { cookie in
                appState.saveQqCookie(cookie)
                showQqLogin = false
            }
        }
        .alert("已清理", isPresented: $clearedTip) {
            Button("确定", role: .cancel) {}
        } message: {
            Text("云端主页快照与图片缓存已清除")
        }
    }
}

// MARK: - 首页模块排序与显隐
struct HomeSectionOrderView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        List {
            ForEach(appState.settings.neteaseHomeOrder, id: \.self) { sectionId in
                let isVisible = !appState.settings.neteaseHomeHidden.contains(sectionId)
                Toggle(HomeSectionMeta.title(for: sectionId), isOn: Binding(
                    get: { isVisible },
                    set: { show in
                        appState.updateSettings { s in
                            if show {
                                s.neteaseHomeHidden.removeAll { $0 == sectionId }
                            } else if !s.neteaseHomeHidden.contains(sectionId) {
                                s.neteaseHomeHidden.append(sectionId)
                            }
                        }
                    }
                ))
            }
            .onMove { from, to in
                appState.updateSettings { s in
                    s.neteaseHomeOrder.move(fromOffsets: from, toOffset: to)
                }
            }
        }
        .environment(\.editMode, .constant(.active))
        .navigationTitle("首页排序")
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - 音源管理
struct SourcesSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var showLxImporter = false
    @State private var banner: String?

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "LX Music 自定义音源") {
                    ClioSettingsRow(
                        title: "导入 LX 音源脚本 (.js)",
                        summary: "支持导入本地 JS 音源脚本，自动通过 JavaScriptCore 解析",
                        trailingText: appState.lxScriptName.isEmpty ? "未导入" : appState.lxScriptName
                    ) { showLxImporter = true }

                    if !appState.lxScriptName.isEmpty {
                        Divider().padding(.leading, 16)
                        ClioSettingsRow(title: "移除当前音源脚本", showChevron: false) {
                            LxSourceEngine.shared.clearScript()
                            appState.lxScriptName = ""
                        }
                    }
                }

                ClioSettingsGroup(title: "内置支持平台") {
                    ClioSettingsRow(title: "网易云音乐 / QQ音乐 / 酷我音乐 / 酷狗音乐", summary: "支持自动音质向下回退与跨平台无感兜底", showChevron: false)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("音源管理")
        .navigationBarTitleDisplayMode(.inline)
        .fileImporter(
            isPresented: $showLxImporter,
            allowedContentTypes: [.javaScript, .sourceCode, .plainText],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result, let first = urls.first {
                let ok = appState.importLxScript(from: first)
                banner = ok ? "LX 音源导入成功：\(first.lastPathComponent)" : "未能识别该 JS 脚本"
            }
        }
        .alert("提示", isPresented: Binding(
            get: { banner != nil },
            set: { if !$0 { banner = nil } }
        )) {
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
                ClioSettingsGroup(title: "背景与封面") {
                    pickerRow("播放页背景样式", selection: Binding(
                        get: { appState.settings.playerBackground },
                        set: { v in appState.updateSettings { $0.playerBackground = v } }
                    )) {
                        ForEach(PlayerBackgroundStyle.allCases) { item in
                            Text(item.title).tag(item)
                        }
                    }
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
                        title: "显示音频与音质信息",
                        isOn: Binding(
                            get: { appState.settings.showAudioInfoBadge },
                            set: { v in appState.updateSettings { $0.showAudioInfoBadge = v } }
                        )
                    )
                }

                ClioSettingsGroup(title: "歌词显示") {
                    switchRow(
                        title: "沉浸式柔焦歌词",
                        summary: "非当前歌词行自动轻度模糊，聚焦当前演唱句",
                        isOn: Binding(
                            get: { appState.settings.immersiveLyrics },
                            set: { v in appState.updateSettings { $0.immersiveLyrics = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "显示歌词翻译",
                        isOn: Binding(
                            get: { appState.settings.showLyricTranslation },
                            set: { v in appState.updateSettings { $0.showLyricTranslation = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "歌词字号",
                        valueText: "\(Int(appState.settings.lyricFontSize)) pt",
                        value: Binding(
                            get: { appState.settings.lyricFontSize },
                            set: { v in appState.updateSettings { $0.lyricFontSize = v } }
                        ),
                        range: 16...30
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

// MARK: - 音效设置
struct AudioEffectsSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "过渡与淡入淡出") {
                    switchRow(
                        title: "播放/暂停淡入淡出",
                        isOn: Binding(
                            get: { appState.settings.fadeEnabled },
                            set: { v in appState.updateSettings { $0.fadeEnabled = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    sliderRow(
                        title: "淡入淡出时长",
                        valueText: "\(Int(appState.settings.fadeMs)) ms",
                        value: Binding(
                            get: { appState.settings.fadeMs },
                            set: { v in appState.updateSettings { $0.fadeMs = v } }
                        ),
                        range: 80...800
                    )
                }

                ClioSettingsGroup(title: "均衡器预设") {
                    pickerRow("均衡器风格", selection: Binding(
                        get: { appState.settings.eqPreset },
                        set: { v in appState.updateSettings { $0.eqPreset = v } }
                    )) {
                        ForEach(EqPreset.allCases) { p in
                            Text(p.rawValue).tag(p)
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

// MARK: - 音频设置
struct AudioSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "播放控制") {
                    sliderRow(
                        title: "播放倍速",
                        valueText: String(format: "%.2fx", appState.settings.playbackSpeed),
                        value: Binding(
                            get: { appState.settings.playbackSpeed },
                            set: { v in appState.updateSettings { $0.playbackSpeed = (v * 20).rounded() / 20 } }
                        ),
                        range: 0.5...2.0
                    )
                    Divider().padding(.leading, 16)
                    switchRow(
                        title: "原生上一首行为",
                        summary: "播放超过 3 秒时点击上一首优先回到本曲开头",
                        isOn: Binding(
                            get: { appState.settings.nativePreviousBehavior },
                            set: { v in appState.updateSettings { $0.nativePreviousBehavior = v } }
                        )
                    )
                }

                ClioSettingsGroup(title: "睡眠定时") {
                    let remain = appState.sleepRemainingSeconds
                    ClioSettingsRow(
                        title: "当前定时状态",
                        trailingText: remain > 0 ? "\(remain / 60) 分 \(remain % 60) 秒" : "未开启",
                        showChevron: false
                    )
                    Divider().padding(.leading, 16)
                    HStack(spacing: 8) {
                        ForEach([0, 15, 30, 45, 60], id: \.self) { mins in
                            Button {
                                appState.setSleepTimer(minutes: mins)
                            } label: {
                                Text(mins == 0 ? "关闭" : "\(mins)分")
                                    .font(.caption.weight(.medium))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                                    .background(Color.secondary.opacity(0.14), in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(14)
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

// MARK: - 本地 / 艺人 / 大模型翻译 / 协议
struct LocalSettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var showImporter = false

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "本地曲库") {
                    ClioSettingsRow(
                        title: "已导入本地歌曲",
                        trailingText: "\(appState.localSongs.count) 首",
                        showChevron: false
                    )
                    Divider().padding(.leading, 16)
                    ClioSettingsRow(title: "从系统“文件”导入音频", summary: "支持 MP3 / FLAC / M4A / WAV") {
                        showImporter = true
                    }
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
            allowedContentTypes: [.audio, .mp3, .mpeg4Audio, .wav, .aiff],
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                Task { await appState.importLocalFiles(urls) }
            }
        }
    }
}

struct ArtistAlbumSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "显示格式") {
                    HStack {
                        Text("多艺人分隔符")
                        Spacer()
                        TextField(" / ", text: Binding(
                            get: { appState.settings.artistSeparator },
                            set: { v in appState.updateSettings { $0.artistSeparator = v } }
                        ))
                        .multilineTextAlignment(.trailing)
                        .frame(width: 80)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 14)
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

struct LlmTranslationSettingsView: View {
    @EnvironmentObject var appState: AppState

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                ClioSettingsGroup(title: "大模型歌词翻译") {
                    switchRow(
                        title: "启用大模型翻译",
                        summary: "使用 OpenAI 兼容接口智能翻译外语歌词",
                        isOn: Binding(
                            get: { appState.settings.llmEnabled },
                            set: { v in appState.updateSettings { $0.llmEnabled = v } }
                        )
                    )
                    Divider().padding(.leading, 16)
                    textFieldRow("API Base URL", text: Binding(
                        get: { appState.settings.llmBaseUrl },
                        set: { v in appState.updateSettings { $0.llmBaseUrl = v } }
                    ))
                    Divider().padding(.leading, 16)
                    textFieldRow("模型名称", text: Binding(
                        get: { appState.settings.llmModel },
                        set: { v in appState.updateSettings { $0.llmModel = v } }
                    ))
                    Divider().padding(.leading, 16)
                    textFieldRow("API Key", text: Binding(
                        get: { appState.settings.llmApiKey },
                        set: { v in appState.updateSettings { $0.llmApiKey = v } }
                    ))
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 16)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("大模型翻译")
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
