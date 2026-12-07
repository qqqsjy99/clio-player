import SwiftUI
import WebKit

enum LoginPlatform {
    case netease
    case qq

    var title: String {
        switch self {
        case .netease: return "登录网易云音乐"
        case .qq: return "登录 QQ 音乐"
        }
    }

    var loginURL: URL {
        switch self {
        case .netease: return URL(string: "https://music.163.com/m/login")!
        case .qq: return URL(string: "https://y.qq.com/n/ryqq/profile")!
        }
    }
}

struct LoginWebView: View {
    @Environment(\.dismiss) private var dismiss
    let platform: LoginPlatform
    let onCookieCaptured: (String) -> Void

    var body: some View {
        NavigationStack {
            CookieWebView(platform: platform, onCookieCaptured: onCookieCaptured)
                .navigationTitle(platform.title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("取消") { dismiss() }
                    }
                }
        }
    }
}

private struct CookieWebView: UIViewRepresentable {
    let platform: LoginPlatform
    let onCookieCaptured: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(platform: platform, onCookieCaptured: onCookieCaptured)
    }

    func makeUIView(context: Context) -> WKWebView {
        let webView = WKWebView()
        webView.navigationDelegate = context.coordinator
        webView.load(URLRequest(url: platform.loginURL))
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let platform: LoginPlatform
        let onCookieCaptured: (String) -> Void
        private var captured = false

        init(platform: LoginPlatform, onCookieCaptured: @escaping (String) -> Void) {
            self.platform = platform
            self.onCookieCaptured = onCookieCaptured
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            checkCookies(webView)
        }

        private func checkCookies(_ webView: WKWebView) {
            guard !captured else { return }
            webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { cookies in
                let relevant = cookies.filter { cookie in
                    switch self.platform {
                    case .netease: return cookie.domain.contains("163.com")
                    case .qq: return cookie.domain.contains("qq.com")
                    }
                }
                let map = Dictionary(relevant.map { ($0.name, $0.value) }, uniquingKeysWith: { _, new in new })
                let ready: Bool
                switch self.platform {
                case .netease:
                    ready = !(map["MUSIC_U"] ?? "").isEmpty
                case .qq:
                    let hasUin = !(map["uin"] ?? "").isEmpty || !(map["p_uin"] ?? "").isEmpty
                    let hasKey = !(map["qqmusic_key"] ?? "").isEmpty
                        || !(map["qm_keyst"] ?? "").isEmpty
                        || !(map["musickey"] ?? "").isEmpty
                    ready = hasUin && hasKey
                }
                if ready {
                    self.captured = true
                    let cookieHeader = relevant.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
                    DispatchQueue.main.async {
                        self.onCookieCaptured(cookieHeader)
                    }
                }
            }
        }
    }
}
