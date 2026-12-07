import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @EnvironmentObject var appState: AppState
    @State private var showNeteaseLogin = false
    @State private var showQqLogin = false
    @State private var showLxImporter = false
    @State private var statusBanner: String?

    var body: some View {
        NavigationStack {
            List {
                Section("账号与登录") {
                    Button {
                        showNeteaseLogin = true
                    } label: {
                        HStack {
                            Text("网易云音乐")
                                .foregroundStyle(.primary)
                            Spacer()
                            Text(appState.neteaseCookie.isEmpty ? "未登录" : "已登录")
                                .foregroundStyle(.secondary)
                        }
                    }
                    Button {
                        showQqLogin = true
                    } label: {
                        HStack {
                            Text("QQ音乐")
                                .foregroundStyle(.primary)
                            Spacer()
                            Text(appState.qqCookie.isEmpty ? "未登录" : "已登录")
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Section("音源与音质") {
                    Button {
                        showLxImporter = true
                    } label: {
                        HStack {
                            Text("导入 LX 音源脚本 (.js)")
                                .foregroundStyle(.primary)
                            Spacer()
                            Text(appState.lxScriptName.isEmpty ? "未导入" : appState.lxScriptName)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    if !appState.lxScriptName.isEmpty {
                        Button("清除已导入音源", role: .destructive) {
                            LxSourceEngine.shared.clearScript()
                            appState.lxScriptName = ""
                        }
                    }
                    Picker("默认在线音质", selection: Binding(
                        get: { appState.preferredQuality },
                        set: { appState.switchQuality($0) }
                    )) {
                        ForEach(StreamQuality.allCases) { q in
                            Text(q.displayName).tag(q)
                        }
                    }
                }

                Section("关于") {
                    NavigationLink("关于与反馈") {
                        AboutView()
                    }
                }

                Section("赞赏") {
                    NavigationLink {
                        DonateView()
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("赞赏作者")
                            Text("请作者喝杯咖啡")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("设置")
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
        List {
            Section("应用信息") {
                HStack {
                    Text("版本")
                    Spacer()
                    Text("1.0.28 (iOS)")
                        .foregroundStyle(.secondary)
                }
                HStack {
                    Text("作者")
                    Spacer()
                    Text("十减一")
                        .foregroundStyle(.secondary)
                }
            }

            Section("反馈与联系") {
                Button {
                    openMailClient()
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("邮箱反馈")
                            .foregroundStyle(.primary)
                        Text(feedbackEmail)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Link("GitHub 仓库", destination: URL(string: "https://github.com/qqqsjy99/clio-player")!)
            }
        }
        .navigationTitle("关于")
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
