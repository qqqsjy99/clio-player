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
                    await appState.bootstrap()
                }
        }
        .defaultSize(width: 402, height: 874)
    }

    private func configurePhonePreviewWindow() {
        #if targetEnvironment(macCatalyst)
        DispatchQueue.main.async {
            for scene in UIApplication.shared.connectedScenes {
                guard let windowScene = scene as? UIWindowScene else { continue }
                windowScene.sizeRestrictions?.minimumSize = CGSize(width: 390, height: 760)
                windowScene.sizeRestrictions?.maximumSize = CGSize(width: 430, height: 932)
                if let titlebar = windowScene.titlebar {
                    titlebar.titleVisibility = .hidden
                }
            }
        }
        #endif
    }
}
