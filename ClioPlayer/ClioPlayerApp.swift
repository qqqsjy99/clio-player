import SwiftUI
import UIKit

@main
struct ClioPlayerApp: App {
    @StateObject private var appState = AppState()

    init() {
        // 扩大全局 HTTP 缓存容量，减少封面与接口重复网络下载和重复解码。
        let cache = URLCache(
            memoryCapacity: 32 * 1024 * 1024,
            diskCapacity: 256 * 1024 * 1024,
            diskPath: "clio_url_cache"
        )
        URLCache.shared = cache
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(appState)
                .onAppear {
                    configurePhonePreviewWindow()
                }
                .task {
                    // 小组件播放控制：先注册处理器，再恢复播放器状态。
                    ClioPlaybackCommandListener.shared.start(appState: appState)
                    await appState.bootstrap()
                }
        }
    }

    private func configurePhonePreviewWindow() {
        #if targetEnvironment(macCatalyst)
        DispatchQueue.main.async {
            for scene in UIApplication.shared.connectedScenes {
                guard let windowScene = scene as? UIWindowScene else { continue }
                let phoneSize = CGSize(width: 402, height: 874)
                windowScene.sizeRestrictions?.minimumSize = CGSize(width: 390, height: 760)
                windowScene.sizeRestrictions?.maximumSize = CGSize(width: 430, height: 932)
                if let win = windowScene.windows.first {
                    let origin = win.frame.origin
                    let rect = CGRect(origin: origin, size: phoneSize)
                    windowScene.requestGeometryUpdate(.Mac(systemFrame: rect)) { _ in }
                }
                if let titlebar = windowScene.titlebar {
                    titlebar.titleVisibility = .hidden
                }
            }
        }
        #endif
    }
}
