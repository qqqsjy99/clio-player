import XCTest

/// 仅用于 CI 截图的 UI 测试。
///
/// 该 target 不参与 App 业务逻辑，也不会修改任何 App 代码；它只是在模拟器里
/// 启动 ClioPlayer，切换底部/侧栏导航并保存截图。截图通过 XCTAttachment
/// 附加到 xcresult，再由 workflow 用 xcresulttool 导出为 PNG。
final class ScreenshotTests: XCTestCase {

    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = true
        app = XCUIApplication()
        app.launch()
        XCTAssertTrue(
            app.wait(for: .runningForeground, timeout: 90),
            "ClioPlayer 未能在 90 秒内进入前台"
        )
        // 留出 AppState.bootstrap() 的网络请求与首屏渲染时间。
        sleep(8)
    }

    override func tearDownWithError() throws {
        app = nil
    }

    // MARK: - iPhone 竖屏：首页 / 云端 / 本地 / 设置

    func testIPhonePortraitScreenshots() throws {
        try XCTSkipUnless(
            UIDevice.current.userInterfaceIdiom == .phone,
            "该用例只在 iPhone 模拟器上执行"
        )

        XCUIDevice.shared.orientation = .portrait
        sleep(2)
        attachScreenshot(named: "iphone-home")

        // 设置页从首页头图右上角的齿轮进入。
        if openSettings() {
            sleep(2)
            attachScreenshot(named: "iphone-settings")
            dismissSettings()
        } else {
            XCTContext.runActivity(named: "无法打开设置页") { _ in
                attachUITree(named: "iphone-settings-not-found")
            }
        }

        if tapTab("云端") {
            sleep(3)
            attachScreenshot(named: "iphone-cloud")
        }

        if tapTab("本地") {
            sleep(3)
            attachScreenshot(named: "iphone-local")
        }
    }

    // MARK: - iPhone 竖屏：滚动到底部，确认内容没有被 Tab 栏永久遮挡

    func testIPhonePortraitBottomContent() throws {
        try XCTSkipUnless(
            UIDevice.current.userInterfaceIdiom == .phone,
            "该用例只在 iPhone 模拟器上执行"
        )

        XCUIDevice.shared.orientation = .portrait
        sleep(2)
        scrollToBottom()
        attachScreenshot(named: "iphone-home-bottom")

        if tapTab("云端") {
            sleep(3)
            scrollToBottom()
            attachScreenshot(named: "iphone-cloud-bottom")
        }
    }

    // MARK: - iPad 横屏：左侧分栏导航的首页与本地列表

    func testIPadLandscapeScreenshots() throws {
        try XCTSkipUnless(
            UIDevice.current.userInterfaceIdiom == .pad,
            "该用例只在 iPad 模拟器上执行"
        )

        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(3)
        attachScreenshot(named: "ipad-landscape-home")

        if tapTab("本地") {
            sleep(3)
            attachScreenshot(named: "ipad-landscape-local")
        }

        if tapTab("云端") {
            sleep(3)
            attachScreenshot(named: "ipad-landscape-cloud")
        }
    }

    // MARK: - iPad：同一会话竖屏 / 横屏切换、搜索焦点与导航栈保留

    func testIPadPortraitLandscapeSession() throws {
        try XCTSkipUnless(
            UIDevice.current.userInterfaceIdiom == .pad,
            "该用例只在 iPad 模拟器上执行"
        )

        XCUIDevice.shared.orientation = .portrait
        sleep(2)
        attachScreenshot(named: "ipad-portrait-session-home")

        // 在竖屏先进入本地页，再旋转，确认页面仍由同一会话承载。
        XCTAssertTrue(tapTab("本地"), "竖屏本地导航入口不可用")
        sleep(2)
        attachScreenshot(named: "ipad-portrait-session-local")

        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(3)
        attachScreenshot(named: "ipad-landscape-session-local")

        XCTAssertTrue(tapTab("首页"), "横屏首页导航入口不可用")
        sleep(2)
        let search = app.buttons["sidebar-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: 5), "横屏侧栏搜索入口不可用")
        search.tap()
        let field = app.textFields["clio-search-field"].firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5), "横屏搜索输入框不可用")
        field.tap()
        field.typeText("test")
        attachScreenshot(named: "ipad-landscape-search-focused")

        // 恢复同一会话的横屏首页，检查焦点关闭后导航仍可用。
        app.buttons["sidebar-search"].firstMatch.tap()
        XCTAssertTrue(tapTab("首页"), "关闭搜索后首页导航栈不可用")
        attachScreenshot(named: "ipad-landscape-session-restored")
    }

    // MARK: - Helpers

    /// 连续上滑到页面底部，用于检查最后一行内容能否完整滚出 Tab 栏。
    private func scrollToBottom() {
        for _ in 0..<6 {
            app.swipeUp()
            Thread.sleep(forTimeInterval: 0.6)
        }
        sleep(1)
    }

    private func attachScreenshot(named name: String) {
        let screenshot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func attachUITree(named name: String) {
        let attachment = XCTAttachment(string: app.debugDescription)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// 点击底部导航栏或 iPad 左侧分栏里的 tab。
    private func tapTab(_ label: String) -> Bool {
        let exact = app.buttons.matching(NSPredicate(format: "label == %@", label)).firstMatch
        if exact.waitForExistence(timeout: 6) {
            exact.tap()
            return true
        }

        let contains = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
        if contains.waitForExistence(timeout: 4) {
            contains.tap()
            return true
        }

        // 某些系统版本上 SwiftUI 会把 tab 暴露成非 button 的可点击元素。
        let any = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label == %@", label))
            .firstMatch
        if any.waitForExistence(timeout: 2) {
            any.tap()
            return true
        }

        attachUITree(named: "tab-not-found-\(label)")
        return false
    }

    /// 打开设置 sheet。优先使用可访问性标签，失败时回退到首页头图或坐标。
    private func openSettings() -> Bool {
        let settingsButton = app.buttons
            .matching(NSPredicate(format: "label == %@", "设置"))
            .firstMatch
        if settingsButton.waitForExistence(timeout: 3) {
            settingsButton.tap()
            return true
        }

        let gearButton = app.buttons
            .matching(NSPredicate(
                format: "label CONTAINS[c] %@ OR label CONTAINS[c] %@ OR identifier CONTAINS[c] %@",
                "设置", "settings", "gearshape"
            ))
            .firstMatch
        if gearButton.waitForExistence(timeout: 2) {
            gearButton.tap()
            return true
        }

        let gearImage = app.images
            .matching(NSPredicate(
                format: "label CONTAINS[c] %@ OR label CONTAINS[c] %@ OR identifier CONTAINS[c] %@",
                "设置", "settings", "gearshape"
            ))
            .firstMatch
        if gearImage.waitForExistence(timeout: 2) {
            gearImage.tap()
            return true
        }

        // 首页头图整体绑定了 onTapGesture，点昵称文字也能打开设置。
        for title in ["Clio Player", "Clio 听众"] {
            let banner = app.staticTexts[title].firstMatch
            if banner.waitForExistence(timeout: 2) {
                banner.tap()
                return true
            }
        }

        // 最后兜底：右上角齿轮的大致位置。
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.90, dy: 0.09)).tap()
        sleep(1)
        return app.navigationBars["设置"].exists || app.staticTexts["设置"].firstMatch.exists
    }

    private func dismissSettings() {
        let done = app.buttons["完成"].firstMatch
        if done.waitForExistence(timeout: 3) {
            done.tap()
            sleep(1)
            return
        }

        // 下拉关闭 sheet。
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.10))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.92))
        start.press(forDuration: 0.1, thenDragTo: end)
        sleep(1)
    }
}
