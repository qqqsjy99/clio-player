# Clio Player v1.0.38

## 软件更新：点下载立刻有反应

- 修复「点了下载好久才有反应」：应用内更新不再交给系统下载器排队，改为在应用内直接下载，点击当帧就进入「正在连接…」，不再出现按下后长时间毫无反馈。
- 三个下载源**同时连接**（gh-proxy.com / ghfast.top / github.com），谁先出数据用谁，其余立即取消；之前顺序尝试时碰到挂死的源要白等 15 秒，现在点一下 1～2 秒就开始下载。
- 连接阶段显示「正在连接 A / B / C … 已等待 Ns」；下载中每 300ms 刷新真实进度与速度。
- 传输中 15 秒没有新字节会自动换源重试；取消会停止连接并删掉所有半成品；全部失败时给出明确错误与「重试下载」。

## English

### Software update: tapping download responds immediately

- Fixed the long delay after tapping download: in-app updates are no longer queued through the system downloader. The download runs inside the app, and the UI switches to "Connecting…" the moment you tap.
- All three sources connect at once (gh-proxy.com / ghfast.top / github.com); the first one to deliver data wins and the others are cancelled. A hanging source no longer costs a 15-second wait before the download starts.
- While connecting, the screen lists the sources and the elapsed wait; during transfer, progress and speed refresh every 300 ms.
- If no new bytes arrive for 15 seconds, the app re-races the remaining sources; cancelling stops the connection and removes every partial file; when all sources fail, a clear error and "Retry download" are shown.
