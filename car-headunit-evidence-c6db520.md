# 车机沉浸式播放页重构证据

提交为 `c6db520`，基于 `b081376` 继续优化车机版。改动仅在车机条件分支生效，手机版播放器和 OOBE 流程保持原路径。

## 播放页改动

- 车机播放页使用左侧完整方形封面，保留安全边距和 10–20dp 圆角，封面尺寸受可用宽高和 480dp 上限约束。
- 歌曲信息、进度、播放控制和音量位于右侧独立列。矮屏会按可用高度缩放，音量控件在空间不足时隐藏。
- 背景改为基于封面色板的低饱和渐变，不再显示清晰的全屏大图，也不增加实时模糊。
- 歌词布局沿用左侧紧凑封面和右侧歌词，方屏车机也进入横屏分栏。封面从迷你条到展开页沿用原拖拽快滑动画并对准新方形位置。
- 车机版本号提升到 `1.0.40 Clio-car`，版本号为 `1010082`。

## 实测截图

截图在 `clio_plk110` 的 `orca emulator attach` 会话中取得，未聚焦设备窗口。

- 普通播放页 `player-1280x720.png`、`player-1600x600.png`、`player-1920x1080.png`
- 方屏和超矮屏 `player-800x800.png`、`player-1024x768.png`、`player-1024x360.png`
- 歌词模式 `lyrics-1280x720.png`、`lyrics-800x800.png`、`lyrics-1024x360.png`
- 快滑收起和展开 `after-collapse-swipe.png`、`expand-swipe2.png`
- 冷启动 `cold-0p2.png`、`cold-2s.png`。0.2 秒仍是启动图，约 2 秒直接进入主页，未出现欢迎/OOBE 页面。
- `old-light.png`、`old-wide.png`、`old-43.png`、`old-short.png` 保留为 b081376 改前对照。

## 音源和播放

新包保留 24 首已有队列数据。新包媒体会话实测从 `PLAYING` 的位置 `16901` 增长到 `30945`，缓冲位置从 `65201` 增长到 `82390`。点击下一曲后媒体会话仍为 `PLAYING`，活动条目从 1 变为 2，元数据切换为 `Hello, 金海心, 金海心`。b081376 补测中的在线解析诊断见 `diagnostic.png`，包含聆澜音源初始化成功和 `Hello` 的 LX 解析及播放记录。

冷启动、收起、点击迷你条展开和超宽/方屏/超矮截图均已完成。没有在实体车机或多种物理分辨率上复测，当前尺寸验证来自 clio_plk110 模拟器的窗口尺寸覆盖。

## 产物和签名

车机 APK 位于 `/Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/ClioPlayer-1.0.40-car-c6db520.apk`。

- SHA-256 `ab95a3770085517346ca2fb8595d06b1908a5f3c0cc4e59b57279c148a02ffe9`
- 文件大小 6,898,352 字节
- 签名证书 SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`
- APK 签名校验通过 V2，`debuggable=false`
- 车机 APK 只有 `classes.dex`，`assets/preset` 为空，`assets/car-source/lx-source.js` 仅作为临时注入后的内置音源存在

手机 craft 回归包为 `app/build/outputs/apk/craft/app-craft.apk`，版本 `1.0.39 Clio-craft`，签名证书相同，SHA-256 为 `e78767eb43aefa16a4157922810f7fca8cd059f9c7c062878ee3a35895e0fa7d`，其中 `assets/preset` 和 `assets/car-source` 均为空。构建后的工作区没有残留 `car-source` 或 `lx-source.js` 文件，个人注入脚本未入库。

## 稳定性

本次设备 logcat 未发现 `FATAL EXCEPTION`、`ANR in`、`am_anr` 或 `AndroidRuntime` 记录。没有在实体车机上验证触控手感、实时音频输出和不同系统字体缩放。
