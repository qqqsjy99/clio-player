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

    /// 网易云移动端 Safari UA：其 /m/login 页面按移动端布局渲染。
    var mobileUserAgent: String {
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    }

    /// QQ 音乐桌面 Chrome UA：QQ 的扫码登录页只对桌面 UA 输出完整可用的登录/二维码布局，
    /// 移动 UA 会被它强制套入不完整的移动壳并裁切；与 Android 侧 `OfficialLoginActivity`
    /// 的桌面 UA + 桌面视口缩放适配保持一致。
    static let desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    var userAgent: String {
        switch self {
        case .netease: return mobileUserAgent
        case .qq: return Self.desktopUserAgent
        }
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

    /// 与 Android `OfficialLoginActivity.FORCE_DESKTOP_JS` 对齐：
    /// 1) 覆盖 navigator/screen/matchMedia 暴露的移动端特征，避免 QQ 前端脚本嗅探到
    ///    iPhone / 触摸设备后跳回被裁切的移动登录壳；
    /// 2) 把视口固定为 1280 CSS px 桌面宽度并按设备逻辑宽度等比缩小（避免 393pt 屏上
    ///    0.32 固定缩放造成右侧 16pt 被裁切），再强制 html/body 最小宽度 1280。
    private static let forceDesktopScript = #"""
    (function() {
        try {
            var ua = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
            var logicalWidth = (window.screen && window.screen.width) ? window.screen.width : 393;
            var def = function(obj, prop, val) {
                try {
                    Object.defineProperty(obj, prop, { get: function() { return val; }, configurable: true });
                } catch (e) {}
            };
            def(Navigator.prototype, 'userAgent', ua);
            def(Navigator.prototype, 'appVersion', ua.replace('Mozilla/', ''));
            def(Navigator.prototype, 'platform', 'Win32');
            def(Navigator.prototype, 'maxTouchPoints', 0);
            def(Navigator.prototype, 'userAgentData', {
                brands: [{ brand: 'Chromium', version: '131' }, { brand: 'Not_A Brand', version: '24' }],
                mobile: false,
                platform: 'Windows',
                getHighEntropyValues: function() {
                    return Promise.resolve({ platform: 'Windows', mobile: false, architecture: 'x86', bitness: '64' });
                }
            });
            def(Screen.prototype, 'width', 1920);
            def(Screen.prototype, 'height', 1080);
            def(Screen.prototype, 'availWidth', 1920);
            def(Screen.prototype, 'availHeight', 1040);
            if ('ontouchstart' in window) {
                try { delete window.ontouchstart; } catch (e) {}
            }
            var origMM = window.matchMedia;
            if (origMM) {
                window.matchMedia = function(q) {
                    if (/pointer\s*:\s*coarse|hover\s*:\s*none/i.test(q)) {
                        return {
                            matches: false,
                            media: q,
                            onchange: null,
                            addListener: function() {},
                            removeListener: function() {},
                            addEventListener: function() {},
                            removeEventListener: function() {},
                            dispatchEvent: function() { return false; }
                        };
                    }
                    return origMM.call(window, q);
                };
            }
            var applyViewport = function() {
                var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                if (!head) return;
                var scale = Math.min(0.32, logicalWidth / 1280);
                var vp = document.querySelector('meta[name="viewport"]');
                if (!vp) {
                    vp = document.createElement('meta');
                    vp.name = 'viewport';
                    head.appendChild(vp);
                }
                vp.content = 'width=1280, initial-scale=' + scale
                    + ', minimum-scale=0.2, maximum-scale=3.0, user-scalable=yes';
                document.documentElement.style.webkitTextSizeAdjust = '100%';
                if (!document.getElementById('aura-force-desktop-style')) {
                    var style = document.createElement('style');
                    style.id = 'aura-force-desktop-style';
                    style.textContent = 'html,body{min-width:1280px !important;overflow-x:auto !important;}';
                    head.appendChild(style);
                }
            };
            applyViewport();
            document.addEventListener('DOMContentLoaded', applyViewport, { once: true });
            window.addEventListener('load', applyViewport, { once: true });
        } catch (e) {}
    })();
    """#

    func makeCoordinator() -> Coordinator {
        Coordinator(platform: platform, onCookieCaptured: onCookieCaptured)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        if platform == .qq {
            // 文档开始即注入桌面特征覆盖，文档结束再兜底一次，确保页面脚本和
            // 重定向落地页都无法把视口改回移动端；didFinish 里还会再执行一次。
            let startScript = WKUserScript(
                source: Self.forceDesktopScript,
                injectionTime: .atDocumentStart,
                forMainFrameOnly: false
            )
            let endScript = WKUserScript(
                source: Self.forceDesktopScript,
                injectionTime: .atDocumentEnd,
                forMainFrameOnly: false
            )
            config.userContentController.addUserScript(startScript)
            config.userContentController.addUserScript(endScript)
        }
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.customUserAgent = platform.userAgent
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
                webView.evaluateJavaScript(CookieWebView.forceDesktopScript, completionHandler: nil)
            }
            checkCookies(webView)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            // 与 Android 侧一致：QQ 桌面流程若被重定向到 i.y.qq.com 或 /m/、/n2/m/
            // 移动落地页，直接拉回桌面版 profile；其余（含 OAuth / 微信扫码）放行。
            guard platform == .qq,
                  navigationAction.targetFrame?.isMainFrame != false,
                  let url = navigationAction.request.url
            else {
                decisionHandler(.allow)
                return
            }
            let host = (url.host ?? "").lowercased()
            let path = url.path
            if url.scheme == "https",
               (host == "i.y.qq.com"
                || (host == "y.qq.com" && (path.hasPrefix("/m/") || path.hasPrefix("/n2/m/")))) {
                decisionHandler(.cancel)
                webView.load(URLRequest(url: platform.loginURL))
                return
            }
            decisionHandler(.allow)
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
