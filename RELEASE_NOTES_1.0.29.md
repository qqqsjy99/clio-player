# Clio Player v1.0.29

## 锁屏媒体卡歌词

- 新增息屏 / 锁屏媒体卡的当前歌词行显示（实验功能，默认关闭）。
- 开启路径：设置 → 词幕状态栏歌词 → 息屏 / 锁屏媒体卡歌词（实验） → 在媒体卡显示当前歌词行。
- 开启后把当前歌词写进媒体卡的展示字段，歌曲标题与歌手身份不变；是否生效取决于 ColorOS 版本，可能需要开关一次屏幕。
- 保留 Media3 会话与 legacy 兼容层的字段和方法名，避免 R8 压缩后反射失败导致歌词信息发不出去。

## 本地音乐

- 专辑与艺术家页新增 A-Z 字母栏，支持点按与拖动定位，目标行保持在内容顶部并同步高亮。
- 横屏下字母栏与定位键分离，专辑、艺术家网格与歌曲单列布局在合并后保持原有行为。

## 关于页

- 反馈、更新等分类不再重复出现：反馈只保留 GitHub Issues，更新只保留软件更新入口。
- 移除 HyperOS 版本行，保留设备型号、Android 版本、Clio Player 适配版本、法律入口与版权行。

## 微信扫一扫

- 赞赏页的微信入口直接打开扫一扫，不再先落在微信首页。

## 冷启动与列表滚动

- 发布包启用 R8 代码压缩、关闭 debuggable，包体从约 68 MB 降到约 14 MB，减少冷启动时的类校验与 JIT 开销。
- 列表滚动继续优化组合与图片解码路径，稳态滑动保持流畅；冷启动后头几秒的快速滑动仍受系统调度影响，本轮不做绝对承诺。

## 软件更新

- 版本号改为由 version.properties 统一维护，bumpVersion 保证 versionCode 单调递增，本次为 1.0.29 / 1010071。
- 发布流程自动生成并上传 update.json，APK 大小与实际字节数一致，tag 与 versionName 对应。
- 更新检查与 APK 下载优先直连 github.com，失败或超时后依次切换 gh-proxy.com、ghfast.top；下载前先探测可用源，进度与失败提示会显示当前来源。
- 全部更新源不可达时明确提示网络问题，不再和「已是最新版本」共用同一句提示。

## English

### Lockscreen media card lyrics

- Experimental live lyric line on the AOD / lockscreen media card, off by default.
- Enable it at Settings → Status bar lyrics → AOD / lockscreen media card lyrics (experimental) → Show the current lyric line on the media card.
- The current lyric is written into the media card display fields while track title and artist identity stay unchanged; behavior depends on the ColorOS version and may require toggling the screen.
- Media3 session and legacy field/method names are kept so R8 does not break the reflection path.

### Local library

- A-Z index rails for albums and artists with tap and drag navigation; the target row stays at the top and stays highlighted.
- Landscape keeps the rails separated from the locate button and preserves the album, artist, and song layouts.

### About page

- Duplicate feedback and update sections are gone: feedback lists only GitHub Issues and updates list only Software update.
- The HyperOS version row is removed; device model, Android version, supported version, legal entries, and the copyright line remain.

### WeChat scanner

- The support page opens the WeChat scanner directly instead of the WeChat home screen.

### Cold start and list scrolling

- The release build enables R8 code shrinking and disables debuggable, reducing the package from about 68 MB to about 14 MB and cutting class verification and JIT work during cold start.
- List scrolling keeps the composition and image decoding optimizations; the first few seconds of fast scrolling after cold start still depend on system scheduling and are not claimed as fully solved.

### Software update

- Versions are tracked in version.properties and bumpVersion keeps versionCode monotonic; this release is 1.0.29 / 1010071.
- The release workflow generates and uploads update.json with the exact APK byte size and a tag matching versionName.
- Update checks and APK downloads try github.com first, then gh-proxy.com and ghfast.top on failure or timeout; the APK source is probed before download and progress or failure messages show the active source.
- When every source is unreachable the app reports a network problem instead of reusing the "up to date" message.
