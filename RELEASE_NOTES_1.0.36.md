# Clio Player v1.0.36

## 歌词偏移校准

- 播放页歌词选项菜单新增「歌词偏移」：拖动时实时预览，松手保存；支持 ±0.1s 微调、「跟随全局」和一键重置。
- 偏移按歌曲单独保存，切歌不会串到别的歌；设置 → 播放里另有「全局歌词偏移」，作为没单独调过的歌的默认值。
- 播放页逐行歌词、状态栏 / 锁屏媒体卡上的歌词行、桌面歌词一起平移，不会各走各的。

## 搜索

- 打开搜索默认落在云端结果；作用域按钮改为左「云端」、右「本地」。
- 搜索框下方的空态提示跟随当前源，不再在云端还写着「搜索本地」。

## 云端

- 《QQ 音乐》歌单在刷新失败时保留上一次成功的数据，不再整块消失；进入云端页会自动加载歌单，不需要先手动下拉。
- 修复歌单接口在多个分区全部失败时仍返回空页、被当成「真的没有歌单」的问题。

## 界面

- 横屏播放页与横屏分栏内容页（歌单 / 专辑 / 艺术家详情）的背景改为整窗连续绘制，左侧导航区不再出现一块纯色割裂。
- 出厂默认换成新配色：Monet 取色 + 澄空蓝主题 + 中性调色盘 + 经典 (2021) 色彩规范；界面主题流光模糊、Hyper 炫光进度条、降雪特效、沉浸式封面与 Apple Music 动态封面、方形封面主题；底部导航栏为液态玻璃、仅图标、12dp 偏移；开启适配不规则封面、歌词自动沉浸（2 秒）。
- 以上只改「没有设置过」时的默认值，已有用户保存的选择不会被覆盖。

## English

### Lyric offset

- The lyric options menu on the player page now has "Lyric offset": the preview updates while dragging, the value is saved on release, with ±0.1s nudges, "Follow global" and reset.
- The offset is stored per song, so switching tracks never carries it over, and Settings → Playback has a global offset used for songs without their own value.
- The on-screen lyrics, the lyric line in the notification / lock-screen media card, and the desktop lyrics all move together.

### Search

- Search now opens on cloud results by default, with the scope switch ordered "Cloud" on the left and "Local" on the right.
- The empty-state hint follows the active scope instead of always mentioning local files.

### Cloud

- QQ Music playlists keep the last successful data when a refresh fails instead of disappearing, and the cloud page loads playlists on entry without a manual pull-to-refresh.
- Fixed the playlist endpoint returning an empty page when every section failed, which was treated as a genuinely empty account.

### Interface

- Landscape playback and landscape two-pane pages (playlist, album and artist details) now draw one continuous backdrop across the whole window, so the left navigation area is no longer a separate solid block.
- The factory look changed: Monet color extraction with the Clear Sky Blue theme, neutral palette and Classic (2021) spec; Aurora Blur player theme, Hyper glow progress bar, snow effect, immersive and Apple Music animated covers, square cover theme; liquid-glass bottom bar with icon-only labels and 12dp offset; irregular covers adapt and lyrics auto-immerse after 2 seconds.
- Only defaults for unset keys changed; choices existing users already saved are kept.
