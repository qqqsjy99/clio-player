# Clio Player v1.0.49

## 应用图标与品牌 Logo：方案 C · 极简几何

- 手机版桌面启动图标与软件内品牌 Logo 换新为「方案 C · 极简几何」叠放黑胶样式，主体收紧至 Android Adaptive Icon 约 65% 安全区，纯 `#FBFBFB` 无缝底板，圆形、圆角矩形与关于页观感统一。
- 同步更新通知栏小图标、关于页/桌面小组件品牌图与 Android 13+ 主题单色图标。
- 车机版图标与播放/暂停、切歌、导航等功能图标保持不变。

## 关于页：白灰 / 深岩灰光影背景

- 手机版关于页光影背景改为白灰色系，深色模式为深岩灰系，保留原有光影律动。

## 播放页动效与手势

- 手机版上拉展开去掉末端弹性过冲，下滑收起保留原有弹性回弹；拖动跟手与松手惯性速度不变。
- 修复上滑展开回弹时封面四角闪现直角。
- 修复打开播放页瞬间与展开动画期间按系统返回键会穿透退出应用。

## 性能优化

- 冷启动首帧落定后预热顶栏/封面渐进模糊、液态玻璃、播放页着色器等，降低首次滑动掉帧。
- 减少播放页展开收起、列表滚动、底栏与播放期间的逐帧重组、整图上传与离屏绘制开销。
- 拆分播放队列持久化与检查点写入，裁剪曲库重复遍历与序列化工作。
- 将 4x2 歌词小组件的冷启动检查移出主线程，减少偶发卡顿。

## 4x2 歌词桌面小组件

- 新增 4x2 逐字歌词桌面小组件，跟随当前播放与歌词偏移，支持逐字高亮（无逐字时间戳时按行高亮）。
- 仅在存在小组件时调度，按字/行时间点唤醒；支持暂停/继续、拖动进度、切歌、无歌词与多实例。

## 可选悬浮胶囊底栏

- 新增可选 Clio 悬浮胶囊底栏：三区布局与居中迷你播放器，液态玻璃材质与弹性回弹动效。

## 主题配色

- 手机版关闭取色模式时，默认主色/强调色改为岩灰，保留白色背景与其他中性色；动态取色、预设和车机版不受影响。

## 车机版

- 新增横屏车机版构建（独立包名 `btm.m.auraplayer.car`）：移除首次欢迎引导，直接进入横屏主界面；内置音源；精简手机端专属入口；完善横屏适配，沉浸式播放页封面改为方形卡片。

## English

### App icon and brand logo: Plan C · Minimal Geometry

- The phone edition's launcher icon and in-app brand logo now use the "Plan C · Minimal Geometry" stacked-vinyl design, tightened to about 65% of the Android Adaptive Icon safe zone on a clean `#FBFBFB` seamless background for consistent circle, squircle and About page presentation.
- Updated the notification small icon, About/widget brand artwork and Android 13+ themed monochrome icon to match.
- Car edition icons and functional icons (play/pause, skip, navigation, etc.) are unchanged.

### About page: white-gray / deep-rock-gray light background

- The phone edition About page now uses a neutral white-gray light background (deep-rock-gray in dark mode), keeping the original flowing light motion.

### Player motion and gestures

- Removed the elastic overshoot when expanding the player upward on phone; the collapse rebound is kept, with drag tracking and release inertia unchanged.
- Fixed square corners flashing on the cover during the expand rebound.
- Fixed the system back gesture exiting the app right after opening the player or during the expand animation.

### Performance

- Prewarm top bar/cover progressive blur, liquid glass and player shaders after the cold-start first frame to reduce first-swipe jank.
- Cut per-frame recomposition, full-cover texture uploads and offscreen drawing during player expand/collapse, list scrolling, dock and playback.
- Split queue persistence from checkpoint writes and trimmed repeated library scans and serialization.
- Moved cold-start checks for the 4x2 lyric widget off the main thread to avoid occasional stalls.

### 4x2 lyric home screen widget

- New 4x2 word-by-word lyric widget that follows current playback and lyric offsets, with word-level highlighting (line-level fallback when word timestamps are unavailable).
- Scheduled only when a widget exists; wakes on word/line boundaries and supports pause/resume, seeking, track changes, no-lyrics state and multiple instances.

### Optional floating capsule dock

- Added an optional Clio floating capsule dock with a three-zone layout and centered mini player, liquid glass material and elastic rebound motion.

### Theme colors

- When dynamic color is off on phone, the default primary/accent color now uses rock gray while keeping white backgrounds and other neutrals; dynamic color, presets and the car edition are unaffected.

### Car edition

- New landscape car head-unit build (package `btm.m.auraplayer.car`): skips the first-run welcome guide and opens directly into the landscape home; built-in music source; phone-only entries trimmed; landscape layouts refined, with the immersive player cover constrained to a square card.
