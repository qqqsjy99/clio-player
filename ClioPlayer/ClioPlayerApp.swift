import SwiftUI
import UIKit

@main
struct ClioPlayerApp: App {
    @StateObject private var appState = AppState()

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
