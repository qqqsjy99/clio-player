import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @State private var showNeteaseLogin = false
    @State private var showQqLogin = false
    @State private var showLxImporter = false
    @State private var statusBanner: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    ClioSettingsGroup(title: "云端账号") {
                        ClioSettingsRow(
                            title: "网易云音乐",
                            trailingText: appState.neteaseCookie.isEmpty ? "未登录" : "已登录"
                        ) { showNeteaseLogin = true }
                        Divider().padding(.leading, 16)
                        ClioSettingsRow(
                            title: "QQ 音乐",
                            trailingText: appState.qqCookie.isEmpty ? "未登录" : "已登录"
                        ) { showQqLogin = true }
                    }

                    ClioSettingsGroup(title: "音源与音质") {
                        ClioSettingsRow(
                            title: "音源管理（导入 LX .js）",
                            summary: "支持导入 LX Music 自定义音源脚本",
                            trailingText: appState.lxScriptName.isEmpty ? "未导入" : appState.lxScriptName
                        ) { showLxImporter = true }

                        if !appState.lxScriptName.isEmpty {
                            Divider().padding(.leading, 16)
                            ClioSettingsRow(
                                title: "清除已导入音源",
                                showChevron: false
                            ) {
                                LxSourceEngine.shared.clearScript()
                                appState.lxScriptName = ""
                            }
                        }

                        Divider().padding(.leading, 16)
                        HStack {
                            Text("默认在线音质")
                                .font(.body)
                            Spacer()
                            Picker("默认在线音质", selection: Binding(
                                get: { appState.preferredQuality },
                                set: { appState.switchQuality($0) }
                            )) {
                                ForEach(StreamQuality.allCases) { q in
                                    Text(q.displayName).tag(q)
                                }
                            }
                            .pickerStyle(.menu)
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                    }

                    ClioSettingsGroup(title: "信息") {
                        NavigationLink {
                            AboutView()
                        } label: {
                            ClioSettingsRow(title: "关于")
                        }
                        .buttonStyle(.plain)
                    }

                    // 独立赞赏卡片（与 APK 版位置一致）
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
            .fileImporter(
                isPresented: $showLxImporter,
                allowedContentTypes: [.javaScript, .sourceCode, .plainText],
                allowsMultipleSelection: false
            ) { result in
                if case .success(let urls) = result, let first = urls.first {
                    let ok = appState.importLxScript(from: first)
                    statusBanner = ok ? "LX 音源导入成功：\(first.lastPathComponent)" : "未能识别该 JS 脚本"
                }
            }
            .alert("提示", isPresented: Binding(
                get: { statusBanner != nil },
                set: { if !$0 { statusBanner = nil } }
            )) {
                Button("确定", role: .cancel) { statusBanner = nil }
            } message: {
                Text(statusBanner ?? "")
            }
        }
    }
}

struct AboutView: View {
    @State private var copiedTip = false
    private let feedbackEmail = "shaojunyuan52@gmail.com"

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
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
                    Text("v1.0.28 · iOS / macOS")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(.top, 16)

                ClioSettingsGroup(title: "反馈与支持") {
                    ClioSettingsRow(
                        title: "邮箱反馈",
                        summary: feedbackEmail
                    ) { openMailClient() }
                    Divider().padding(.leading, 16)
                    Link(destination: URL(string: "https://github.com/qqqsjy99/clio-player")!) {
                        ClioSettingsRow(
                            title: "GitHub 仓库",
                            summary: "qqqsjy99/clio-player"
                        )
                    }
                    .buttonStyle(.plain)
                }

                Text("© 2026 Clio Player · 十减一")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .padding(.top, 8)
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
