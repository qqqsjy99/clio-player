# Clio 车机版横屏优化证据 b081376

分支 feat/car-headunit，提交 b081376。代码未 push，未创建 Release。

## 改动

- BuildConfig.CLIO_CAR_EDITION 直接进入 AuraShell，车机不渲染 OOBE 欢迎、语言、功能、协议、完成页。关于页隐藏“进入 OOBE”，手机分支保持原流程。
- 车机横屏安全区使用系统栏和 display cutout，侧栏、主页分栏和底部播放条保留安全距离。
- 主页匿名欢迎行不再单独占位，宽屏快捷操作单行排列，矮屏空状态改为横排。
- 搜索把输入、范围、类别和音源筛选压到一行，宽屏结果改双列或三列，搜索卡片和触控热区增大。
- 设置和音源管理在宽屏使用多栏，详情搜索栏限制最大宽度。播放器歌词展开的封面收缩只在车机强制保持，手机版原动画逻辑不变。
- 车机内置音源仍由 CarBuiltinSourceInstaller 启动时幂等安装。

## 构建

车机 R8 包路径为 /Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/ClioPlayer-1.0.39-car-b081376.apk。大小 6,898,356 bytes，SHA-256 8857e02d097af120bd8290b4f15db4827feae7327a921662b49c24a45d1561e9。包名 btm.m.auraplayer.car，版本名 1.0.39 Clio-car，单 classes.dex，v1=false、v2=true、debuggable=false。证书 SHA-256 052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea。

车机包 assets/car-source/lx-source.js 计数 1，脚本 MD5 ebeaf3cd10ebd1bf5cb0147452887e8e，assets/preset 计数 0。临时音源目录和构建中间副本已清理，git status 无残留。

手机 craft R8 回归包由 assembleCraft 生成，app/build/outputs/apk/craft/app-craft.apk，大小 13,756,519 bytes，SHA-256 e78767eb43aefa16a4157922810f7fca8cd059f9c7c062878ee3a35895e0fa7d，v1=false、v2=true，同证书，assets/preset 和 assets/car-source 均为 0。

## 运行证据

交付截图目录为 /Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/证据/b081376。改前清数据首启欢迎页是 before-oobe-1280x720.png。新包 pm clear 后首启截图是 after-1024x600-home.png，AX 树显示主页权限卡和快捷操作，未出现 OOBE。主页、云端、本地、设置分别保留 1024x600、1280x720、1920x1080 改前对照图。搜索、专辑详情、歌曲菜单、播放器展开、歌词和音源详情有 1280x720 图。

采样 clio_plk110 日志未发现 FATAL EXCEPTION、ANR in 或 SecurityException。受限项是未在真实车机硬件、真实网络音源解析和真实音频输出上验证。模拟器当前 UI 操作采集依赖已有内置歌曲状态，音源脚本内容仅验证 APK MD5 和安装逻辑。
