import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    // MARK: - 外观
                    ClioSettingsGroup(title: "外观") {
                        NavigationLink {
                            ThemeSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "主题与颜色",
                                trailingText: "\(appState.settings.interfaceStyle.title) · \(appState.settings.themeMode.title)"
                            )
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 16)
                        pickerRow("底部导航栏样式", selection: Binding(
                            get: { appState.settings.navigationStyle },
                            set: { v in appState.updateSettings { $0.navigationStyle = v } }
                        )) {
                            ForEach(NavigationBarStyle.allCases) { style in
                                Text(style.title).tag(style)
                            }
                        }

                        if appState.settings.navigationStyle.isFloating {
                            Divider().padding(.leading, 16)
                            NavigationLink {
                                NavigationMaterialSettingsView()
                            } label: {
                                ClioSettingsRow(
                                    title: "材质参数调整",
                                    summary: "调整悬浮导航栏透明度、圆角、高光与折射"
                                )
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 16)
                            sliderRow(
                                title: "底部导航栏垂直偏移",
                                valueText: "\(Int(appState.settings.navigationOffsetPt)) pt",
                                value: Binding(
                                    get: { appState.settings.navigationOffsetPt },
                                    set: { v in appState.updateSettings { $0.navigationOffsetPt = v } }
                                ),
                                range: -8...32
                            )
                        }

                        Divider().padding(.leading, 16)
                        pickerRow("底部导航栏标签", selection: Binding(
                            get: { appState.settings.navigationLabels },
                            set: { v in appState.updateSettings { $0.navigationLabels = v } }
                        )) {
                            ForEach(NavigationLabelMode.allCases) { mode in
                                Text(mode.title).tag(mode)
                            }
                        }

                        Divider().padding(.leading, 16)
                        switchRow(
                            title: "预测性返回手势",
                            summary: "在支持页面中启用平滑缩放返回过渡",
                            isOn: Binding(
                                get: { appState.settings.predictiveBack },
                                set: { v in appState.updateSettings { $0.predictiveBack = v } }
                            )
                        )

                        if appState.settings.predictiveBack {
                            Divider().padding(.leading, 16)
                            sliderRow(
                                title: "最大返回进度",
                                valueText: "\(Int(appState.settings.maxBackProgress * 100))%",
                                value: Binding(
                                    get: { appState.settings.maxBackProgress },
                                    set: { v in appState.updateSettings { $0.maxBackProgress = v } }
                                ),
                                range: 0.5...1.0
                            )
                        }

                        Divider().padding(.leading, 16)
                        switchRow(
                            title: "适配不规则封面",
                            summary: "自动裁切并适配非 1:1 比例的专辑封面",
                            isOn: Binding(
                                get: { appState.settings.adaptIrregularCovers },
                                set: { v in appState.updateSettings { $0.adaptIrregularCovers = v } }
                            )
                        )
                    }

                    // MARK: - 功能
                    ClioSettingsGroup(title: "功能") {
                        switchRow(
                            title: "彻底关闭云端功能",
                            summary: "隐藏云端入口，仅作为纯粹的本地音乐播放器使用",
                            isOn: Binding(
                                get: { appState.settings.cloudDisabled },
                                set: { v in appState.updateSettings { $0.cloudDisabled = v } }
                            )
                        )

                        if !appState.settings.cloudDisabled {
                            Divider().padding(.leading, 16)
                            NavigationLink {
                                CloudSettingsView()
                            } label: {
                                ClioSettingsRow(
                                    title: "云端设置",
                                    summary: "账号登录、首页内容、音质缓存与板块排序"
                                )
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 16)
                            NavigationLink {
                                SourcesSettingsView()
                            } label: {
                                ClioSettingsRow(
                                    title: "音源",
                                    summary: "管理自定义 LX Music (.js) 音源脚本",
                                    trailingText: appState.lxScriptName.isEmpty ? "未导入" : appState.lxScriptName
                                )
                            }
                            .buttonStyle(.plain)
                        }

                        Divider().padding(.leading, 16)
                        NavigationLink {
                            LocalSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "本地设置",
                                summary: "通过系统文件导入本地音频与管理曲库",
                                trailingText: "\(appState.localSongs.count) 首"
                            )
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 16)
                        pickerRow("语言", selection: Binding(
                            get: { appState.settings.language },
                            set: { v in appState.updateSettings { $0.language = v } }
                        )) {
                            Text("简体中文").tag("zh")
                            Text("English").tag("en")
                            Text("日本語").tag("ja")
                        }

                        Divider().padding(.leading, 16)
                        NavigationLink {
                            ArtistAlbumSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "艺人 / 专辑",
                                trailingText: appState.settings.artistSeparator
                            )
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 16)
                        NavigationLink {
                            LlmTranslationSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "大模型翻译",
                                trailingText: appState.settings.llmEnabled ? "已开启" : "未开启"
                            )
                        }
                        .buttonStyle(.plain)
                    }

                    // MARK: - 播放
                    ClioSettingsGroup(title: "播放") {
                        NavigationLink {
                            NowPlayingSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "正在播放界面",
                                trailingText: appState.settings.playerBackground.title
                            )
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 16)
                        NavigationLink {
                            AudioEffectsSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "音效",
                                trailingText: appState.settings.eqPreset.rawValue
                            )
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 16)
                        NavigationLink {
                            AudioSettingsView()
                        } label: {
                            ClioSettingsRow(
                                title: "音频",
                                trailingText: String(format: "%.2gx", appState.settings.playbackSpeed)
                            )
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 16)
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("定时关闭")
                                    .font(.body)
                                if let remaining = appState.sleepRemainingSeconds, remaining > 0 {
                                    Text("剩余 \(remaining / 60) 分 \(remaining % 60) 秒")
                                        .font(.caption)
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                            Spacer()
                            Menu {
                                Button("关闭") { appState.setSleepTimer(minutes: nil) }
                                Button("15 分钟") { appState.setSleepTimer(minutes: 15) }
                                Button("30 分钟") { appState.setSleepTimer(minutes: 30) }
                                Button("45 分钟") { appState.setSleepTimer(minutes: 45) }
                                Button("60 分钟") { appState.setSleepTimer(minutes: 60) }
                                Button("90 分钟") { appState.setSleepTimer(minutes: 90) }
                            } label: {
                                HStack(spacing: 4) {
                                    Text(appState.sleepRemainingSeconds == nil ? "未开启" : "已开启")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                    Image(systemName: "chevron.up.chevron.down")
                                        .font(.caption2)
                                        .foregroundStyle(.tertiary)
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                    }

                    // MARK: - 信息
                    ClioSettingsGroup(title: "信息") {
                        NavigationLink {
                            AboutView()
                        } label: {
                            ClioSettingsRow(
                                title: "关于",
                                trailingText: "v1.0.28"
                            )
                        }
                        .buttonStyle(.plain)
                    }

                    // MARK: - 独立赞赏卡片（与 APK 位置 1:1 对齐）
                    ClioSettingsGroup(title: "赞赏") {
                        NavigationLink {
                            DonateView()
                        } label: {
                            ClioSettingsRow(
                                title: "赞赏作者",
                                summary: "请作者喝杯咖啡"
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 16)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("设置")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

struct AboutView: View {
    @State private var copiedTip = false
    private let feedbackEmail = "shaojunyuan52@gmail.com"

    private var deviceSummary: String {
        let device = UIDevice.current
        #if targetEnvironment(macCatalyst)
        return "Mac Catalyst · \(device.systemName) \(device.systemVersion)"
        #else
        return "\(device.model) · \(device.systemName) \(device.systemVersion)"
        #endif
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                // 品牌头卡
                VStack(spacing: 10) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .fill(
                                LinearGradient(
                                    colors: [Color(red: 0.25, green: 0.45, blue: 0.85), Color(red: 0.14, green: 0.22, blue: 0.42)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                        Image(systemName: "waveform")
                            .font(.system(size: 38, weight: .bold))
                            .foregroundStyle(.white)
                    }
                    .frame(width: 82, height: 82)
                    .shadow(color: Color.accentColor.opacity(0.32), radius: 14, y: 6)

                    Text("Clio Player")
                        .font(.title2.bold())
                    Text("v1.0.28 · \(deviceSummary)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(.top, 16)

                // 项目与反馈
                ClioSettingsGroup(title: "反馈与支持") {
                    Link(destination: URL(string: "https://github.com/qqqsjy99/clio-player")!) {
                        ClioSettingsRow(
                            title: "GitHub 仓库",
                            summary: "qqqsjy99/clio-player"
                        )
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.leading, 16)
                    Link(destination: URL(string: "https://github.com/qqqsjy99/clio-player/issues")!) {
                        ClioSettingsRow(
                            title: "问题反馈 (Issues)",
                            summary: "提交 Bug 或功能建议"
                        )
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.leading, 16)
                    ClioSettingsRow(
                        title: "邮箱反馈",
                        summary: feedbackEmail
                    ) { openMailClient() }
                }

                // 法律与开源协议（1:1 还原 Android AboutPage）
                ClioSettingsGroup(title: "协议与声明") {
                    NavigationLink {
                        LegalDocumentView(
                            title: "LICENSE",
                            content: "Clio Player 基于开源协议发布。详细许可条款请参见项目 GitHub 仓库根目录 LICENSE 文件。"
                        )
                    } label: {
                        ClioSettingsRow(title: "开源许可证 (LICENSE)")
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.leading, 16)
                    NavigationLink {
                        LegalDocumentView(
                            title: "用户协议",
                            content: "欢迎使用 Clio Player。本软件为本地与个人云端音乐播放工具，仅提供音频播放、歌词展示与界面自定义能力。请遵守当地法律法规与第三方音乐平台的服务条款。"
                        )
                    } label: {
                        ClioSettingsRow(title: "用户协议")
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.leading, 16)
                    NavigationLink {
                        LegalDocumentView(
                            title: "免责声明",
                            content: "Clio Player 不托管、不分发任何受版权保护的音频内容。所有在线曲目、封面、歌词及自定义音源脚本均由用户自行配置或由第三方平台直接提供，相关版权归原作者及对应平台所有。"
                        )
                    } label: {
                        ClioSettingsRow(title: "免责声明")
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.leading, 16)
                    NavigationLink {
                        LegalDocumentView(
                            title: "隐私政策",
                            content: "Clio Player 尊重并保护您的隐私。您的登录凭据（Cookie）、收藏列表、自定义音源脚本与偏好设置仅存储在您的本机设备中，不会上传至作者服务器。"
                        )
                    } label: {
                        ClioSettingsRow(title: "隐私政策")
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.leading, 16)
                    NavigationLink {
                        LegalDocumentView(
                            title: "开源代码声明",
                            content: "Clio Player iOS / macOS 版本使用 SwiftUI、AVFoundation、WebKit 与 JavaScriptCore 等苹果原生框架构建，界面与交互设计 1:1 致敬 Clio Player Android 版本。"
                        )
                    } label: {
                        ClioSettingsRow(title: "开源代码声明")
                    }
                    .buttonStyle(.plain)
                }

                Text("© 2026 Clio Player · 十减一")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .padding(.top, 4)
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 24)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("关于")
        .navigationBarTitleDisplayMode(.inline)
        .alert("已复制邮箱", isPresented: $copiedTip) {
            Button("确定", role: .cancel) {}
        } message: {
            Text("未检测到默认邮件应用，已复制反馈邮箱：\(feedbackEmail)")
        }
    }

    private func openMailClient() {
        let subject = "Clio Player iOS Feedback (1.0.28)"
        let encodedSubject = subject.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        if let url = URL(string: "mailto:\(feedbackEmail)?subject=\(encodedSubject)"),
           UIApplication.shared.canOpenURL(url) {
            UIApplication.shared.open(url)
        } else {
            UIPasteboard.general.string = feedbackEmail
            copiedTip = true
        }
    }
}
