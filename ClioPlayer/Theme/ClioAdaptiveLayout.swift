import SwiftUI
import UIKit

// MARK: - 横屏 / 宽屏统一判定
//
// 只依据容器几何尺寸判断，不按具体机型硬编码：
// - 宽 > 高，且可用宽度至少 600pt，才进入「横屏宽屏」布局。
// - iPad 分屏、Slide Over 等窄窗口即使横向放置也不会误触发。
enum ClioAdaptive {
    static let minimumLandscapeWidth: CGFloat = 600

    static func isLandscapeWide(_ size: CGSize) -> Bool {
        size.width > size.height && size.width >= minimumLandscapeWidth
    }

    /// 内容滚动视图底部留白：竖屏沿用原有迷你播放条 + 底栏高度；
    /// 横屏时底部导航已在左侧分栏，仅需给悬浮迷你播放条让位。
    static func contentBottomPadding(landscape: Bool, hasMiniPlayer: Bool, reservesBottomChrome: Bool) -> CGFloat {
        if reservesBottomChrome { return 16 }
        if landscape {
            return hasMiniPlayer ? 96 : 16
        }
        return hasMiniPlayer ? 156 : 96
    }

    /// 当前窗口顶部安全区高度（状态栏 / 灵动岛）。用于首页顶部渐变遮罩定位。
    static var windowTopSafeAreaInset: CGFloat {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let window = scenes.flatMap { $0.windows }.first { $0.isKeyWindow }
            ?? scenes.first?.windows.first
        return window?.safeAreaInsets.top ?? 47
    }
}

private struct ClioLandscapeWideKey: EnvironmentKey {
    static let defaultValue = false
}

private struct ClioReservesBottomChromeKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// 根容器是否处于横屏 / 宽屏分栏布局。由 ContentView 的 GeometryReader 统一注入，
    /// 子页面、NavigationStack 与 sheet 都可直接读取，避免各自重复判断方向。
    var clioLandscapeWide: Bool {
        get { self[ClioLandscapeWideKey.self] }
        set { self[ClioLandscapeWideKey.self] = newValue }
    }

    var clioReservesBottomChrome: Bool {
        get { self[ClioReservesBottomChromeKey.self] }
        set { self[ClioReservesBottomChromeKey.self] = newValue }
    }
}

private struct ClioAdaptIrregularCoversKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// 是否自动裁切非 1:1 专辑封面。以环境值下发，避免每个封面视图都订阅整个 AppState
    /// （否则播放状态、队列、下载进度等任何变化都会重算屏幕上所有封面）。
    var clioAdaptIrregularCovers: Bool {
        get { self[ClioAdaptIrregularCoversKey.self] }
        set { self[ClioAdaptIrregularCoversKey.self] = newValue }
    }
}
