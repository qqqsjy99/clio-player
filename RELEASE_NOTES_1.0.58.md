# Clio Player v1.0.58

## Apple Music 风格搜索动效与界面重构

- 手机版搜索按钮与顶部搜索栏采用连续形变展开与收起动效，搜索胶囊飞行过程与底栏、迷你播放器、顶部分栏协同避让，消除叠压、穿帮与末端闪烁。
- 顶部分栏升级为统一液态滑动轨道（左「云端」右「本地」、五大云端音源平台与分类筛选），支持弹性滑移指示器与按场景精简层级（云端空态清爽 2 层、输入后平滑展开分类轨）。
- 完善搜索全状态体验：支持本地搜索历史、实时输入联想、呼吸骨架屏、错误重试、分组卡片结果、原地分页加载与左右切换作用域。
- 彻底解决软键盘弹出时内容跳动与键盘存在时滑动列表的卡顿、拉扯与回弹问题：滚动容器高度稳定不随 IME 压缩，拖拽滑动时锁存底部缓冲并在停止后温和释放。
- 清除搜索结果页底部横切渐隐断层线，并以 1:1 真液态玻璃迷你播放底栏停靠于屏幕底部手势安全区黄金位，支持直接在搜索页控播、切歌及无缝往返全屏播放页；退出搜索时平滑上移归位主页。

## 主页 / 云端 / 本地二段式顶部下拉手势

- 主页、云端与本地三大主页面顶部新增精致静止微呼吸液态拉手提醒，下拉时原地连续生长为与迷你底栏同款的真液态玻璃提示胶囊。
- 支持二段式手势：短拉松手刷新当前页面，继续长拉越过阈值松手直接联动打开搜索，刷新与搜索严格互斥不误触发。
- 下拉期间页面列表同步向下让位，确保液态提示胶囊在专属留白带中舒展，与下方卡片和标题 100% 零重叠。

## 默认主页与首次引导精简

- 手机版全新安装默认主页调整为「云端分栏」，网易云音乐与 QQ 音乐同驻主界面，开箱即用。
- 移除首次启动引导（OOBE）中的「探索特色功能」页面，缩短进入主界面的步骤。
- 已有用户的主页偏好与车机版默认体验保持不变。

## 正在播放歌曲行样式统一

- 移除云端/本地搜索结果及曲库列表中正在播放歌曲名称前的状态圆点，保持歌名干净左对齐。
- 搜索结果分组白卡内的正在播放柔底采用严格同心几何（外卡 `22dp` 圆角配 `6dp` 等距内缩与 `16dp` 同心圆角），切歌时封面与文字基线零偏移，并自动隐去紧邻分割线。
- 本地音乐曲库单曲列表、排行榜、本地搜索及专辑/艺术家详情页同步加上一致的柔和加深底色与 `16dp` 和谐圆角，完整适配浅色、深色与关闭取色岩灰模式。

## English

### Apple Music-style search motion and interface overhaul

- Rebuilt phone search expand/collapse as a continuous morphing transition between the floating search button and top search bar, coordinated with the dock, mini player and header tabs to eliminate overlap, clipping and end-of-transition flicker.
- Upgraded header filters to unified liquid sliding pill tracks (Cloud on the left, Local on the right, 5 cloud providers and category filters) with elastic indicator gliding and clean scene-aware hierarchy.
- Completed end-to-end search states: local search history, live input suggestions, breathing skeleton loading, error retry, grouped result cards, in-place pagination and scope switching.
- Eliminated vertical content jumps when the IME opens and scroll stutter/rubber-banding while dismissing the keyboard: the list viewport stays fixed-height and latches bottom IME buffer during active drags before releasing gently at rest.
- Removed the bottom horizontal fade artifact on search results and docked the true liquid-glass mini player cleanly at the bottom gesture safe area for direct playback controls and seamless round-trips to the full player; closing search glides it back above the home dock.

### Two-stage pull gesture on Home, Cloud and Local

- Added a subtle resting liquid-glass pull handle at the top of Home, Cloud and Local tabs that continuously morphs into a true liquid-glass status capsule matching the mini player material.
- Supports two-stage gestures: a short pull refreshes the current page, while pulling past the second threshold opens search directly with strict mutual exclusion.
- Page content shifts downward in sync during pulls so the glass capsule sits in dedicated clearance with zero overlap over cards or headers.

### Default home layout and streamlined first-run onboarding

- Fresh phone installs now default to the Cloud Split home layout with NetEase Cloud Music and QQ Music together on the main screen.
- Removed the "Explore Features" page from first-run OOBE for a shorter setup flow.
- Existing user preferences and the car edition defaults remain unchanged.

### Unified now-playing song row styling

- Removed the leading dot before currently playing song titles across search results and library lists for clean left alignment.
- Aligned the highlight background inside grouped search cards with strict concentric corner geometry (`22dp` outer card with uniform `6dp` inset and `16dp` concentric corners), keeping artwork and text baselines rock-steady and hiding adjacent dividers.
- Added the same soft tinted background and `16dp` corners to playing tracks in Local Songs, rankings, local search and album/artist detail lists across light, dark and monochrome rock-gray themes.
