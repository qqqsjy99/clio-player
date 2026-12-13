# Clio Player v1.0.37

## 软件更新：下载不再卡在 0%

- 修复「查到新版本、点下载后一直 0%」：应用内更新包下载改为**镜像优先、直连兜底**（gh-proxy.com / ghfast.top / github.com 依次尝试），和检查更新用的是同一套加速。
- 新增**停滞检测**：开始下载后 15 秒内没有新增字节，自动取消当前源、清理半成品并切换下一个源，最多尝试三个。
- 下载过程显示真实进度、当前下载源与速度；准备中、切换源、连接中都有明确文案，不再出现「很久没反应」。
- 取消下载会真正停止并清理临时文件；所有源都失败时给出明确错误与「重试下载」。

## 软件更新：安装环节走通

- 下载完成后能正确拉起系统安装器完成覆盖安装；首次安装会引导到「安装未知应用」权限页，不再静默失败。

## English

### Software update: downloads no longer stay at 0%

- Fixed "new version found, but the download sits at 0%": in-app update packages now download through the mirrors first with a direct fallback (gh-proxy.com / ghfast.top / github.com), the same acceleration used for the update check.
- Added stall detection: if no new bytes arrive for 15 seconds, the current source is cancelled, the partial file removed, and the next source tried, up to three sources.
- The download shows real progress, the active source and the speed; preparing, switching and connecting states all have explicit text instead of a silent wait.
- Cancelling actually stops the download and cleans up; when every source fails, a clear error and "Retry download" are shown.

### Software update: install step works

- A finished download now opens the system installer and completes an in-place upgrade; on first use the "install unknown apps" permission page is opened instead of failing silently.
