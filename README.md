<p align="center">
  <img src="app/src/phone/res/mipmap-xxxhdpi/ic_launcher.png" alt="Clio Player 图标" width="128">
</p>

<h1 align="center"><strong>Clio Player</strong></h1>

<p align="center">本地优先的 Android 音乐播放器：只扫描你指定的文件夹，同时支持多平台音源、智能换源、DLNA 投屏与状态栏歌词。</p>

<p align="center">
  <strong>简体中文</strong> |
  <a href="README_en.md">English</a> |
  <a href="README_ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://github.com/qqqsjy99/clio-player/releases">发布版本</a> |
  <a href="https://github.com/qqqsjy99/clio-player/issues">问题反馈</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android-green?style=flat-square&logo=android" alt="平台">
  <img src="https://img.shields.io/badge/minSdk-33-blue?style=flat-square" alt="最低 SDK">
  <img src="https://img.shields.io/badge/License-AGPL--3.0--or--later-yellow?style=flat-square" alt="许可证">
</p>

## 项目简介

Clio Player 面向 Android 13（API 33）及以上设备，基于 Compose 与 Media3 构建。它把「本地音乐库」放在第一位：媒体库严格来自用户手动指定的扫描文件夹，不会自动把整台手机的音频都塞进列表；在线能力则通过可插拔的 Provider 模块接入，用于搜索、换源与下载。

当前版本以 [app/build.gradle.kts](app/build.gradle.kts) 中的 `versionName` 为准，安装包与更新说明见 [Releases](https://github.com/qqqsjy99/clio-player/releases)。

## 功能

### 本地音乐（指定文件夹）

- 通过系统文件选择器指定一个或多个音乐文件夹，媒体库只收录这些目录内的音频，其余文件不参与扫描。
- 本地页直接展示歌曲列表，支持按名称 / 艺术家 / 专辑 / 添加时间排序，英文标题按字母序正确排列。
- 右侧 A–Z 快速索引栏与定位按钮，长列表快速跳转；下拉刷新立即返回已有缓存结果，再后台增量更新。
- 下载完成的歌曲自动写入本地库并刷新列表，无需手动重新扫描。
- 文件夹新增/移除、扫描进度、失效授权提示与重新授权入口集中管理。

### 多平台 Provider 与搜索

- Provider 以独立 Gradle 模块实现：`provider-core`（协议与匹配）、`provider-http`（内置音源）、`local-library`（本地索引）、`folder-scan`（目录扫描）、`cast-dlna`（投屏）。
- 内置网易云、QQ 音乐、酷狗、酷我音源，并支持导入 LX 格式的 `.js` 音源脚本，导入后可查看音源诊断信息。
- 统一搜索界面跨平台聚合结果，支持按平台筛选、分页加载与单曲操作菜单。

### 智能换源与下载

- 播放失败或版权受限时自动在其它 Provider 中匹配同名曲目（标题、艺术家、时长、专辑综合评分），匹配成功即切换播放地址。
- 搜索结果与播放页均可手动触发换源，并显示当前实际生效的音源。
- 下载走音源解析出的完整音频地址，完成后写入标题、艺术家、专辑、封面等标签与 `.lrc` 歌词，默认保存到已指定的扫描文件夹，下载结束自动入库。

### 播放、歌词与投屏

- Media3 播放内核，支持后台播放、媒体通知、倍速、定时关闭、播放队列拖动排序、左右滑切歌与预测性返回。
- 状态栏歌词（词幕）：在系统状态栏 / 灵动岛区域显示当前歌词行，支持开关、样式与刷新策略设置。
- 多源歌词（网易云、QQ、酷我、酷狗、LrcLib、AMLL、TTML Hub），支持逐字、翻译、对唱与点击跳转。
- DLNA 投屏：SSDP 发现局域网设备，投送当前播放音频，支持停止投送与多设备切换。
- 本地标签查看与编辑（标题、艺术家、专辑、封面等），音效引擎含均衡器、预设导入导出。

### 界面

- 提供 Hyper / Material / One 三套界面风格，支持浅色、深色、跟随系统与动态取色。
- 底部导航支持点击与滑动切换，配合轻量触感反馈；页面过渡与返回动画遵循同一动效规范。
- 内置简体中文、English、日本語界面与对应法律文档。

## 兼容性与要求

| 项目 | 说明 |
| --- | --- |
| 最低版本 | Android 13（API 33） |
| 编译 / 目标 SDK | API 37 |
| 支持架构 | `arm64-v8a` |
| 主要权限 | `READ_MEDIA_AUDIO`、`INTERNET`、`MODIFY_AUDIO_SETTINGS`、`POST_NOTIFICATIONS`、前台媒体服务、局域网访问（DLNA） |

## 从源码构建

环境要求：JDK 21、Android SDK 37，以及可用的 Gradle Wrapper。在 `local.properties` 配置 `sdk.dir` 后运行：

```bash
git clone https://github.com/qqqsjy99/clio-player.git
cd clio-player
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

发布包（Craft 渠道）必须指定仓库地址，关于页、问题反馈与更新检查都读取该配置；缺少该参数时构建会直接失败，避免产出缺少入口的包：

```bash
./gradlew :app:assembleCraft \
  -PclioOptimizeCraft=true \
  -PclioCraftDebuggable=false \
  -PclioGithubRepository=qqqsjy99/clio-player \
  --max-workers=2
```

产物位于 `app/build/outputs/apk/craft/app-craft.apk`。发布流程、`update.json` 字段与校验规则见 [RELEASING.md](RELEASING.md)。

## 目录结构

```text
clio-player/
|-- app/                 应用、播放内核、歌词、音源接入与界面
|-- provider-core/       Provider 协议、曲目匹配与智能换源
|-- provider-http/       内置 HTTP 音源（酷狗、酷我等）
|-- folder-scan/         指定文件夹索引与授权管理
|-- local-library/       本地媒体库与排序
|-- cast-dlna/           DLNA 发现、控制与本地中转
|-- server/              可选自建网易云 API 启动配置
|-- gradle/              Gradle Wrapper
|-- NOTICE.md            上游来源与许可说明
`-- LICENSE
```

## 反馈

请通过 [GitHub Issues](https://github.com/qqqsjy99/clio-player/issues) 提交问题，附上机型、系统版本、应用版本与复现步骤；崩溃类问题请附带 Logcat。请勿在公开 Issue 中粘贴账号凭证、音源脚本内的私有密钥或其它个人数据。

## 许可证

本项目以 [GNU AGPL-3.0-or-later](LICENSE) 分发。第三方组件、移植模块与上游项目的版权归属、许可证及修改说明见 [NOTICE.md](NOTICE.md)；分发修改版时请同时保留这些声明与完整源码。
