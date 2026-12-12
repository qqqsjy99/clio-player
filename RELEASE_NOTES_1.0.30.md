# Clio Player v1.0.30

## 软件更新

- 检查更新与「了解更多」改为直连与镜像并行竞速：同时请求 github.com、gh-proxy.com、ghfast.top，哪个先返回有效内容就用哪个，并取消其余请求。正常网络与镜像可用时，进入软件更新页约 4 秒内出结果。
- 直连连接超时缩短到 3 秒、读取超时 5 秒；整轮请求设有 9 秒总预算，避免 DNS 或网络卡住时无限等待。
- 全部更新源不可用时，检查更新与更新说明都会在 20 秒内显示明确错误与「重试」按钮，不再无限转圈或停留在空白页。
- 修复「了解更多」白屏：更新说明直接复用首次检查拿到的 update.json 与 ReleaseNoteURL，不再重复请求 update.json；加载期间显示骨架占位，失败后可直接重试。
- 检查更新过程中显示「直连失败会自动切换镜像」的来源提示。
- 版本号更新为 1.0.30 / 1010072，继续由 version.properties 统一维护。

## English

### Software update

- Update checks and "Learn more" now race the direct GitHub connection and the mirrors in parallel: github.com, gh-proxy.com, and ghfast.top are requested at the same time, the first valid response wins, and the remaining requests are cancelled. On a working network the update page resolves in about 4 seconds.
- The direct connect timeout is now 3 seconds with a 5-second read timeout, and the whole round has a 9-second budget so DNS or network stalls cannot hang the page.
- When every source is unreachable, both the update check and the release notes show a clear error and a Retry button within 20 seconds instead of spinning forever or staying blank.
- Fixed the blank "Learn more" page: the release notes reuse the update.json and ReleaseNoteURL from the first check instead of fetching update.json again, show a skeleton placeholder while loading, and can be retried on failure.
- The checking state now shows that a failed direct connection will automatically fall back to a mirror.
- Version bumped to 1.0.30 / 1010072, still maintained in version.properties.
