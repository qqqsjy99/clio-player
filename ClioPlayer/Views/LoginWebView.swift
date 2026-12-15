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

    /// 移动端 Safari UA：QQ 音乐网页登录页据此渲染移动端布局，避免桌面端按钮/文字过小。
    var mobileUserAgent: String {
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    }
}

/// 清理指定平台的 WebKit Cookie 与站点数据（退出登录 / 切换账号时使用）。
enum ClioWebCookieCleaner {
    static func clear(platform: LoginPlatform) {
        let store = WKWebsiteDataStore.default()
        let cookieStore = store.httpCookieStore
        let domainNeedle = platform == .netease ? "163.com" : "qq.com"
        cookieStore.getAllCookies { cookies in
            for cookie in cookies where cookie.domain.contains(domainNeedle) {
                cookieStore.delete(cookie)
            }
        }
        store.removeData(
            ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince: .distantPast,
            completionHandler: {}
        )
    }
}

struct LoginWebView: View {
    @Environment(\.dismiss) private var dismiss
    let platform: LoginPlatform
    var clearCookiesOnAppear: Bool = false
    let onCookieCaptured: (String) -> Void

    var body: some View {
        NavigationStack {
            CookieWebView(
                platform: platform,
                clearCookiesOnAppear: clearCookiesOnAppear,
                onCookieCaptured: onCookieCaptured
            )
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
    let clearCookiesOnAppear: Bool
    let onCookieCaptured: (String) -> Void

    private static let mobileViewportScript = """
    (function() {
        var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
        var meta = document.querySelector('meta[name="viewport"]');
        if (!meta) {
            meta = document.createElement('meta');
            meta.name = 'viewport';
            head.appendChild(meta);
        }
        meta.content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no, viewport-fit=cover';
        document.documentElement.style.webkitTextSizeAdjust = '100%';
    })();
    """

    func makeCoordinator() -> Coordinator {
        Coordinator(platform: platform, onCookieCaptured: onCookieCaptured)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        if platform == .qq {
            let script = WKUserScript(
                source: Self.mobileViewportScript,
                injectionTime: .atDocumentEnd,
                forMainFrameOnly: false
            )
            config.userContentController.addUserScript(script)
        }
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.customUserAgent = platform.mobileUserAgent
        if clearCookiesOnAppear {
            let store = webView.configuration.websiteDataStore
            store.removeData(
                ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
                modifiedSince: .distantPast
            ) {
                DispatchQueue.main.async {
                    webView.load(URLRequest(url: platform.loginURL))
                }
            }
        } else {
            webView.load(URLRequest(url: platform.loginURL))
        }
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
            // 部分重定向落地页可能覆盖/忽略 viewport，完成加载后再兜底一次。
            if platform == .qq {
                webView.evaluateJavaScript(CookieWebView.mobileViewportScript, completionHandler: nil)
            }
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
                // 更具体（域名/path 更长）的 Cookie 排在后面，重复键以更具体者为准。
                let ordered = relevant.sorted { lhs, rhs in
                    if lhs.domain.count != rhs.domain.count { return lhs.domain.count < rhs.domain.count }
                    return lhs.path.count < rhs.path.count
                }
                let rawCookie = ordered.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
                let cookieHeader = ClioCookieUtil.deduplicated(rawCookie)
                let map = ClioCookieUtil.map(cookieHeader)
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
                    DispatchQueue.main.async {
                        self.onCookieCaptured(cookieHeader)
                    }
                }
            }
        }
    }
}
