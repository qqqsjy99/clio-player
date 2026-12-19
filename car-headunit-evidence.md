# 车机版（Clio 车机版）实现与验证证据

> 分支：`feat/car-headunit`（基线 `5dc9bb5`，`perf/p1-queue-search-scan-lyrics` HEAD）；仅本地验证与交付，未 push 仓库、未创建 Release。
> 交付 APK 位于本机目录 `/Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/`，不入库。

## 1. 目标与产物

- 独立构建类型与任务：`:app:assembleCar`（`car` 构建类型，`initWith(release)`，`isDebuggable=false`，R8 + `shrinkResources=true`）。
- 独立包名/标签：`btm.m.auraplayer.car` / `Clio 车机版`（`versionName = 1.0.39 Clio-car`，`versionCode = 1010081`，minSdk 33 / targetSdk 37 / compileSdk 37，arm64-v8a）。
- 可与手机版 `btm.m.auraplayer.craft` 同机共存，未改动手机版默认行为与构建任务。

## 2. 红线（个人音源脚本）处理

- 个人脚本 `/Users/Zhuanz/Desktop/lx-music-source-paid-1796011651531.js`（8790 bytes，MD5 `ebeaf3cd10ebd1bf5cb0147452887e8e`）**从未进入仓库工作区**；构建时由 `scripts/build-car-headunit.sh` 通过 `CLIO_CAR_SOURCE_JS` 指定本地文件，拷贝到仓库外的 `mktemp -d` 临时目录，以 Gradle 属性 `-PclioCarSourceAssetsDir=<外部目录>` 作为 `car` 变体的额外 assets 源目录。
- `.gitignore` 增加 `car-source/`、`app/src/main/assets/car-source/`、`app/src/car/assets/car-source/` 兜底；脚本退出时的 `trap cleanup` 同时删除外部临时目录和 Gradle 复制到 `app/build/intermediates/**/car-source` 的构建中间副本，确保脚本不会留在工作区。
- 最终构建后已确认：
  - `git status --short` 不含任何 `lx-source.js`、个人脚本或 `car-source` 文件；
  - `find . -path './.git' -prune -o -path '*car-source*' -print` 无输出（外部 `/tmp/clio-car-source*` 亦无残留）；
  - 只有车机版 APK 内含 `assets/car-source/lx-source.js`（8790 bytes，APK 内 MD5 `ebeaf3cd10ebd1bf5cb0147452887e8e`）；
  - 手机 craft 包 `unzip -l | grep -c 'assets/preset'` = `0`，且 `assets/car-source/` 计数为 `0`；
  - 车机版 APK 同样不含 `assets/preset`（计数 `0`）。
- 内嵌脚本只包含源脚本本身；`CarBuiltinSourceInstaller` 仅写入脚本文件与 `aura.lx.sources` 元数据（名称/版本/sourceIds/enabled），未包含个人头像、个人 shared_prefs、Cookie、登录态或其他个人设置。

## 3. 车机版实现要点

### 3.1 构建与清单

- `app/build.gradle.kts`：
  - `defaultConfig` 新增 `buildConfigField("boolean", "CLIO_CAR_EDITION", "false")`；`car` 中设为 `true`，并清空 GitHub 仓库/更新 feed、`default_cloud_search_source="all"`；脚本共享代码通过 R8 常量折叠剔除手机专属路径。
  - `car` 变体：`packaging.dex.useLegacyPackaging=true`（`classes.dex` 以 deflate 压缩存储）、`androidResources.localeFilters = zh/en`；非 car 变体继续通过 `variant.sources.assets.addStaticSourceDirectory("src/phone/assets")` 获得日语资源（原 `src/main/assets` 下 `languages/ja.json` 与 `legal/ja/**` 用 `git mv` 移至 `app/src/phone/assets/`，car 包不含 ja assets 与 `values-ja`）。
  - `build-car-headunit.sh` 构建需显式提供 `-PclioAllowDebugSigning=true` 才允许 debug 签名兜底；正式 release 签名路径保持原有要求。
- `app/src/car/AndroidManifest.xml`：
  - `MainActivity` 设置 `android:screenOrientation="sensorLandscape"`；运行时 `MainActivity` 在 `CLIO_CAR_EDITION` 下再设置 `requestedOrientation = SCREEN_ORIENTATION_SENSOR_LANDSCAPE`（已验证竖屏状态下启动车机版会强制切到横屏）。
  - 移除 `ACCESS_LOCAL_NETWORK`、`REQUEST_INSTALL_PACKAGES`、`SYSTEM_ALERT_WINDOW`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_MULTICAST_STATE` 权限及 `<queries>`。
  - 移除背屏 `RearPlayerActivity`/`RearScreenShellService`/`DLNA` 相关入口、全部桌面小组件/封面/歌词 widget receiver 与 provider、Shizuku provider、OPLUS 媒体历史/lyricon 等 meta-data。
- `proguard-rules.pro` 仅保留公共 keep；手机专属 `RearScreenShellService` 与 Media3 session/legacy keep 拆到 `app/proguard-phone-features.pro`，仅 release/craft 引入。

### 3.2 功能与界面裁剪（`BuildConfig.CLIO_CAR_EDITION` 门控，手机路径不变）

- `AuraApplication`：跳过背屏/挖孔光环/DLNA/小组件启动逻辑；首次启动在 PresetInstaller 后调用 `CarBuiltinSourceInstaller.installIfNeeded`。
- `AuraRoot`/`SettingsPages`/`InformationPages`/`Oobe`：隐藏 DLNA、状态栏歌词、挖孔光环、背屏、捐赠、GitHub 反馈/软件更新入口；标签编辑快捷入口隐藏；OOBE 语言仅保留 `zh/en`、功能页文案改为车载横屏描述；`I18n` 跳过 `ja.json`。
- `AuraViewModel`/`PlaybackService`/`NowPlayingSettings`/`AuraSettings`：跳过系统状态栏歌词、lyricon 桥、媒体通知歌词 provider、桌面歌词 controller、小组件/封面/歌词刷新与广播处理。
- `PlayerActionsSheet`/`SongActionsSheet`：隐藏标签编辑动作。
- 保留核心：首页（云端/本地切换 + 搜索）、播放队列、播放页（封面/歌词/进度/上一首/下一首/音量/播放模式等）、迷你播放器、内置/云/本地音源、设置、横屏分栏、现有动画与冷启动优化。

### 3.3 内置音源自动安装

- `app/src/main/java/btm/m/auraplayer/data/CarBuiltinSourceInstaller.kt`：
  - 启动时读取 APK 内 `assets/car-source/lx-source.js`，按内容生成 id 存入 `filesDir/lx-sources/lx-<id>.js`；在 `aura.lx.sources` 写入 `LxSourceScript` 元数据（名称 `聆澜音源(赞助版)`、版本 `v9.0.1`、`sourceIds=[kg,kw,tx,wy]`、`enabled=true`），并写 `.clio-car-source-installed` 标记保证幂等。
  - 首启即自动可用，无需手动导入。

## 4. 构建与体积对比

- 车机构建（最终包；个人脚本 MD5 `ebeaf3cd10ebd1bf5cb0147452887e8e`）：
  `CLIO_CAR_SOURCE_JS=/Users/Zhuanz/Desktop/lx-music-source-paid-1796011651531.js ./scripts/build-car-headunit.sh --offline`
  （等价于 `./gradlew :app:assembleCar -PclioCarSourceAssetsDir=<外部临时目录> -PclioAllowDebugSigning=true --offline`）
- 手机 craft 干净回归构建：
  `./gradlew :app:assembleCraft -PclioOptimizeCraft=true -PclioCraftDebuggable=false -PclioAllowDebugSigning=true -PclioGithubRepository=qqqsjy99/clio-player --offline` → `BUILD SUCCESSFUL`。

| 指标 | 手机版 craft（干净回归包） | 车机版 car | 对比 |
| --- | ---: | ---: | ---: |
| APK 大小（bytes） | 13,756,519（约 13.12 MiB） | 6,898,356（约 6.58 MiB） | 减少 6,858,163 bytes，-49.85% |
| `classes.dex` | 1 个，stored 10,258,992 | 1 个，stored 9,844,720 → deflated 4,876,391（-51%） | 单 dex |
| `resources.arsc` | 353,688 | 24,040 | 本地化/资源裁剪 |
| 原生库（arm64-v8a） | path 9952 + usb_audio 93968 + ffmpegJNI 1462200 | 同左 | 未变 |
| 语言资源 | zh / en / ja | zh / en（无 `values-ja`、无 `ja.json`/`legal/ja`） | 裁剪日语 |
| 权限数量 | 17（含本地网络、安装包、悬浮窗、Wi-Fi/组播等） | 12（移除 5 项；Shizuku 库 manifest 仍追加 API_V23 权限声明，provider 已移除） | 裁剪 |
| `assets/preset` | 0 | 0 | 均无 |

- 车机 APK 最终 SHA-256：`2b0fa75311d78109781a9cc5b1e3345b12f1843354f0a655942c867cd7b1ce46`，MD5 `fdb8bac590b4356f2cae65781649eadd`。
- 手机 craft APK SHA-256：`2ca3d06f40dac12715e68d8ecca49e441f52dfc4380c924c2bb1c18ff8b4b8a1`，大小与基线 13,756,519 bytes 一致。
- 签名：两者均为 Android Debug V2 证书（v1=false、v2=true），证书 SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`；`AndroidManifest.xml` 中 `debuggable` 属性计数为 0。
- 车机 manifest 已确认 `MainActivity screenOrientation=6 (sensorLandscape)`，未包含 widget/rear/DLNA/lyricon/Shizuku 组件。

## 5. 运行时验证（Orca 模拟器 `clio_plk110` / `emulator-5554`，最终车机包）

截图与逐帧证据位于 `/Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/证据/`。

### 5.1 首次启动与内置音源

- `pm clear` 后首次启动进入 OOBE：欢迎页 → 准备/语言页 → 语言下拉仅显示“简体中文 / English”（`03-oobe-language-options-1280x720.png`）→ 功能页（`04-oobe-features-1280x720.png`）→ 协议勾选/完成 → 首页（`05-home-1280x720.png`）。
- logcat 出现 `ClioCarSource: Installed the embedded car audio source`；`/data/data/btm.m.auraplayer.car/files/lx-sources/lx-0b7527aadd78def6823e2416.js` 内容 MD5 与原始脚本一致；`aura.lx.sources.xml` 仅含 `name/version/sourceIds/enabled` 元数据。
- 音源管理页显示：`聆澜音源(赞助版)`、`LX Music JS · v9.0.1 · 4 个平台 · 已启用`（`10-sources-builtin-1280x720.png`）。
- 搜索 `hello` 可出结果并直接播放（`06-search-1280x720.png`、`07-playing-mini-1280x720.png`）；logcat `AuraProvider: LX 聆澜音源(赞助版) resolved wy:<id> as standard` 且播放进度持续推进。

### 5.2 横屏布局（逻辑尺寸覆盖 + 原生横屏）

使用 `wm size`/`wm density` 覆盖验证（后已 `wm size reset; wm density reset` 还原）；覆盖期间 Android Launcher 任务栏/系统手势属于模拟器 density 覆盖副作用，非应用布局问题。

- `1280×720@160`：OOBE、首页、搜索、迷你播放器、播放页、歌词页、设置页、音源页均无裁剪/重叠，核心按钮可点击（`01`–`10`）。
- `1024×600@160`：首页左侧队列栏 + 右侧卡片 + 底部迷你播放器/导航 Dock 同排完整显示（`11-home-1024x600.png`）。
- `1920×1080@160`：首页布局完整（`12-home-1920x1080.png`）。
- 原生 `2772×1272`（792×363dp）横屏：分栏首页/队列、迷你播放器、全屏播放页、歌词页（`13-player-native-landscape.png`、`14-lyrics-native-landscape.png`）可用；竖屏状态下启动车机版会被强制切换到 `ROTATION_90` 横屏。

### 5.3 播放页、歌词、切歌与收起

- 通过 Orca 手势从迷你播放器上滑展开全屏播放页成功（原生横屏下需避开系统底部手势区），显示封面、进度时间、上一首/暂停/下一首、音量、播放模式与歌词切换、列表按钮；歌词页显示 `Hello / Adele` 英文歌词与中文翻译（`14-lyrics-native-landscape.png`）。
- 最终包实测切歌：在歌词/分栏播放页点击下一首（坐标由截图定位到原始像素 `(1048,825)`）后，MediaSession `active item id` 由 `0` 变为 `1`，`AuraProvider` 解析新曲目 `wy:33211676` 并继续 `PLAYING`（`15-next-track-native.png`）；全屏封面布局下点击上一首（`(1590,700)`，在曲目开头 3 秒内）后 `active item id` 回到 `0` 并继续播放（`16-prev-track-native.png`）。注：应用沿用 Media3 默认 `seekToPrevious` 语义，播放超过 3 秒后点击上一首会先回到本曲开头。
- 两次系统返回可收起播放页回首页/退出；测试期间 logcat 无 `FATAL EXCEPTION`、`AndroidRuntime`、`ANR in`。

### 5.4 迷你播放器快滑展开动画（最终包重录）

`screenrecord --size 1272x582` 30fps + `adb shell input swipe 1400 1020 1400 300 25`（25ms 快 flick），逐帧 diff 与抽帧拼图：

- 热启动（`18-hot-fast-flick-frames.png`）：帧 16–26 连续形变，帧 16→25 为渐进放大/淡入（相邻帧平均差 9.05 / 26.45 / 16.38 / 17.68 / 17.97 / 17.05 / 15.50 / 4.57），无单帧闪跳。
- 冷启动（force-stop 后 `am start -W` 报告 `TotalTime: 2154ms`（含 screenrecord 负载），`19-cold-fast-flick-frames.png`）：帧 74–100 渐进过渡（约 13 个有效形变帧），逐帧进度平滑无首帧大跨帧，未复现快滑“直接闪上来”。
- 说明：录屏在 1280×582 等比缩小参数下采集（等价横屏画面），Orca 固定手势无法产生 25ms 瞬时 flick，故沿用前序诊断命令；最终包与基线共用 `PlayerExpansionMotion.animatePaced` 快滑修复逻辑，本次车机改动未触及动画参数。

## 6. 手机版回归

- 重新构建 clean 手机 craft 包（见 §4），APK 大小 13,756,519 bytes、包名 `btm.m.auraplayer.craft`、标签 `Clio Player`、`debuggable` 0、签名 `052e...` 与基线一致；`assets/languages/ja.json` 与 `legal/ja/*` 仍存在（4 项），`values-ja` 保留（`aapt2 dump resources` 可见）。
- 重建包 `adb install -r` 覆盖安装成功，与 `btm.m.auraplayer.car` 同机共存；启动手机版首页正常渲染（`17-phone-craft-coexist.png`），logcat 无崩溃/ANR；随后启动车机版仍强制横屏并正常恢复。

## 7. 未验证项与已知限制

- 仅在 Orca 模拟器 `clio_plk110`（API 37，host GPU/ANGLE）验证；真实车机/不同车机分辨率与 DPI、方屏/超宽屏（如 8:3、21:9）、物理旋转与车机系统栏未实测。
- 车机版使用 debug 签名兜底（`-PclioAllowDebugSigning=true`）仅用于本机交付验证；正式发布需配置 release 签名并去掉该参数，重新构建后 hash 会变化。
- 内嵌个人音源脚本依赖外部网络音源可用性与脚本有效期（脚本内标注版本 `v9.0.1`，有效期以脚本自身为准，本次未验证其服务端长期可用性）；正式对外分发需 owner 确认授权与合规。
- 原生 792×363dp 超矮横屏下 OOBE 协议页底部按钮与搜索筛选头部的滚动遮挡（内容可滚动、1280×720/1024×600 逻辑尺寸正常）为既有布局表现，本次未改。
- 手机 craft 干净回归包已核对静态属性与启动，但未重跑前序性能项或完整交互回归套件；本次车机门控只新增条件分支，手机路径默认值未改。

## 8. 变更文件

- 新增：`app/src/car/AndroidManifest.xml`、`app/proguard-phone-features.pro`、`app/src/main/java/btm/m/auraplayer/data/CarBuiltinSourceInstaller.kt`、`scripts/build-car-headunit.sh`、`car-headunit-evidence.md`。
- 修改：`.gitignore`、`app/build.gradle.kts`、`app/proguard-rules.pro`、`AuraApplication.kt`、`AuraViewModel.kt`、`MainActivity.kt`、`AuraSettings.kt`、`NowPlayingSettings.kt`、`PlaybackService.kt`、`AuraRoot.kt`、`I18n.kt`、`InformationPages.kt`、`Oobe.kt`、`SettingsPages.kt`、`PlayerActionsSheet.kt`、`SongActionsSheet.kt`。
- 移动：`app/src/main/assets/languages/ja.json`、`app/src/main/assets/legal/ja/*` → `app/src/phone/assets/`。
