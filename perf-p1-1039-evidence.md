# perf-p1-1039 复现证据

采样设备为 Orca 模拟器 `clio_plk110`（`emulator-5554`，Android 17/API 37，1272×2772）。通过 `orca emulator attach clio_plk110 --json` 连接，未使用 `--focus`，手势全部由 `orca emulator gesture` 注入。对照安装包是工作区已有的 06044cf 构建产物 [app-craft.apk](app/build/outputs/apk/craft/app-craft.apk)，SHA-256 为 `8d10b6cc53b511d8bff0ecc6ac5c058a80b5a2faa7fa170c0619a140a777b736`，版本 `1.0.39 Clio-craft`。

固定上滑数据为 17 点，起点 `(0.50, 0.82)`，终点 `(0.50, 0.18)`，中间每点纵向移动 `0.04`。统计来自 `dumpsys gfxinfo btm.m.auraplayer.craft framestats`，`p99` 是 Android gfxinfo 桶值，`complete_ms` 为 `FrameCompleted - IntendedVsync`。

## 历史对照结果（06044cf，供复现基线参考）

| 条件 | 轮次 | 总帧 | Janky | p50/p90/p95/p99 | Slow UI | Slow bitmap | Slow issue draw |
| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: |
| 进程重启，启动后首页稳定约 1 s 再上滑 | 1 | 59 | 19 (32.2%) | 36/121/133/250 ms | 13 | 10 | 19 |
| 进程重启，启动后首页稳定约 1 s 再上滑 | 2 | 61 | 26 (42.6%) | 53/101/121/150 ms | 20 | 10 | 26 |
| 进程重启，启动后首页稳定约 1 s 再上滑 | 3 | 60 | 22 (36.7%) | 29/125/150/250 ms | 15 | 11 | 22 |
| 同进程熄屏 0.8 s、亮屏后立即上滑 | 1 | 65 | 24 (36.9%) | 31/81/117/200 ms | 17 | 9 | 24 |
| 已展开后收起 | 1 | 62 | 23 (37.1%) | 32/81/81/97 ms | 14 | 12 | 22 |
| 已收起后再次展开 | 1 | 74 | 21 (28.4%) | 34/69/85/121 ms | 15 | 6 | 21 |

熄屏/亮屏只模拟短暂停留与系统回收路径，不能代表真实长时间闲置或系统回收。长时间闲置未在此次环境中验证。

## 历史逐帧摘录

以下是进程重启后固定手势的一次 framestats 逐帧摘录。`intent_ms` 从滑动采样窗口的首个统计帧开始，`anim_to_draw_ms` 是动画开始到 DrawStart，`issue_to_gpu_ms` 是 IssueDrawCommandsStart 到 GpuCompleted，`complete_ms` 是 IntendedVsync 到 FrameCompleted。

```text
frame intent_ms anim_to_draw_ms issue_to_gpu_ms complete_ms deadline_miss_ms
0       0.0          5.7           89.5        100.4        83.8
1      16.7          1.3           45.9        118.3         1.6
2      33.3          8.9           83.5        183.7        50.4
3     100.0          1.6           42.0        149.7         0.0
4     150.0          1.5           29.8        117.3         0.7
5     216.7          1.5           28.4         67.4         0.0
6     250.0          1.3           26.6         54.6         0.0
7     266.7          1.1           31.2         67.1         0.5
8     283.3          1.8           23.8         72.0         0.0
9     316.7          1.4           71.5        108.5        41.8
10    333.3          1.7           20.7        121.2         4.5
```

## 前序候选评估

- `f79035d`（暂停释放隐藏背景预热树、恢复前台重新预热）：进程重启 3 轮 janky `24.7% / 30.9% / 28.4%`，对照 `06044cf` 为 `25.7% / 20.0% / 29.7%`；熄屏/亮屏 3 轮 janky `23% / 26% / 22%`，对照为 `19% / 20% / 22%`。没有稳定收益，部分轮次更差。
- 预热隐藏背景实验包（`candidate-prewarm.apk`）：进程重启 3 轮 janky `25.7% / 30.9% / 37.5%`，同样无稳定收益；atrace 显示只降低首帧 shader 编译峰值，未减少 Cover 每帧整图纹理上传，已回退该实验。

## 根因确认（atrace，`clio_plk110` 冷启动固定上滑）

在 17 点固定上滑的展开形变期间，`RenderThread` 每帧 `DrawFrames` 内出现 3 次 Cover 尺寸的 `Texture upload`（尺寸随形变从 `867x1188` 增至 `1271x1773`），每次都在 `flush layers` 中；首帧同时存在 `shader_compile` / `cache_miss`。

- `AnimatedPlayerArtwork` 的 `Modifier.frame` 自带 `graphicsLayer { shape; clip=true }`，且 `miuixLayerBackdrop` 的 `LayerBackdropNode` 会再次录制/绘制同一内容，使该裁剪层在同一帧贡献 2 次整图上传。
- 羽化分支的 progressive blur 容器另外带 `.clip(coverShape)` 与 `Offscreen` 层，贡献第 3 次整图上传。
- 展开形变期间 `animate=false`、`t=1f`，这些帧上的形变参数均为恒等变换，但每帧仍重复建立/上传整张 Cover 纹理；收起与热展开同样存在（收起 trace 帧 38-45 也可见 3 次 Cover 尺寸上传）。

## 最小修复（提交 `7291182`）

- `PlayerHost.kt`：把 `coverShape` 提前到 `featherMask` 之前；在羽化时已有的 `featherMask` `graphicsLayer` 上统一设置 `shape = coverShape; clip = true`；去掉 progressive blur 容器上重复的 `.clip(coverShape)`。
- `PlayerAppearance.kt`：`AnimatedPlayerArtwork` 新增 `clipToShape: Boolean = true`。仅在 `incoming && t >= 0.999f && !clipToShape`（封面处于羽化分支且动画已到恒等终态）时跳过恒等的 `frame` 图形层，同时保留 `then` 修饰符链和原有占位背景；`t < 0.999`、上一张封面、迷你播放器/无羽化场景（`clipToShape=true`）全部保持原路径。
- 未改变布局尺寸、圆角半径、羽化渐变、模糊半径、动画时长/缓动、点击与手势逻辑。

修复后 atrace（最终 R8 包 `7291182`）逐帧确认 Cover 尺寸上传由每帧 3 次降为 1 次，且展开态截图与基线顶部区域逐像素一致（见下）。

### 修复前后 atrace 对比

固定手势冷启动单次 trace；`cover_uploads` 为 `DrawFrames` 内宽高均 ≥600 的 `Texture upload` 次数。

| 指标 | 基线 `06044cf` | 修复 `7291182` |
| --- | ---: | ---: |
| 出现 Cover 上传的帧数 | 6 | 8 |
| 每帧 Cover 上传次数（最大） | 3 | 1 |
| 这些帧的 Cover 上传像素总量 | 32,682,786 | 13,921,503 |
| 这些帧 `flush layers` 平均耗时 | 36.4 ms | 24.7 ms |
| 该次 trace gfxinfo janky | 59/79 (74.7%) | 52/89 (58.4%) |
| 该次 trace gfxinfo p50/p90/p95/p99 | 81/200/250/450 ms | 48/200/300/450 ms |

逐帧明细见 [证据/本次-7291182/atrace-comparison.txt](file:///Users/Zhuanz/Documents/ChatGPT/产品线/clio/冷启动开合播放页掉帧修复/证据/本次-7291182/atrace-comparison.txt)。注意该次 trace 采样时宿主机 load average 约 15-22（共享机器上另有模拟器/索引进程），单次 gfxinfo 绝对值仅作同窗口参考；每帧上传次数和上传像素量是确定性差异。

### 修复前后逐帧/统计对比（交错 A/B，最终 R8 包）

由于宿主机负载波动明显，采用基线/修复包交替安装、各 6 轮进程重启冷启动上滑 + 6 轮熄屏 0.8 s 亮屏上滑（交错 A/B），取中位数并给出范围；原始 JSON 见 [证据/本次-7291182/ab-interleaved-summary.json](file:///Users/Zhuanz/Documents/ChatGPT/产品线/clio/冷启动开合播放页掉帧修复/证据/本次-7291182/ab-interleaved-summary.json)。

| 场景（各 6 轮） | 包 | Janky 中位数（范围） | gfx p50/p90/p95/p99 中位数 | framestats complete p50/p90/p95/p99 中位数 | 总帧中位数 |
| --- | --- | --- | --- | --- | ---: |
| 进程重启冷启动上滑 | `06044cf` 基线 | 38.3% (25.3-74.4%) | 34.5/105/200/300 ms | 45.0/126.2/217.4/417.7 ms | 76.0 |
| 进程重启冷启动上滑 | `7291182` 修复 | 26.4% (24.7-72.1%) | 32/93/113/300 ms | 45.4/119.7/167.4/317.8 ms | 78.5 |
| 熄屏 0.8 s 亮屏上滑 | `06044cf` 基线 | 36.2% (23.5-69.2%) | 33/150/200/425 ms | 42.3/176.6/303.2/545.3 ms | 57.0 |
| 熄屏 0.8 s 亮屏上滑 | `7291182` 修复 | 29.1% (21.6-33.3%) | 29.5/81/117/250 ms | 39.4/110.9/177.2/293.9 ms | 79.0 |

补充说明：

- `Slow bitmap uploads` 帧计数中位数基线冷启动 8.0、修复 10.5，熄屏 8.5→9.5。该计数按“帧内存在慢上传”计帧，不区分上传量；修复后每帧仍有 1 次羽化层整图上传（见下）以及若干小纹理上传，因此该计数不会随 3→1 同比下降，实际每帧上传像素量和 `flush layers` 耗时见 atrace 表。
- 个别轮次受宿主机负载尖峰影响出现 70%+ janky 的离群值（基线和修复都有），因此以交错中位数和确定性 atrace 指标共同判断。

## 界面/交互回归

- 展开态截图逐像素对比（`baseline-expanded.png` vs `final729-expanded.png`）：顶部封面区域（y=150..900）平均像素差 `0.0`、最大差 `0`；中部（y=900..1400）平均差 `0.02`、最大差 `18`（背景粒子/时间相关）。圆角裁剪由原来的内层 RenderNode outline clip 合并为外层同尺寸同形状 RenderNode outline clip，视觉一致。
- Orca 交互回归（最终 R8 包）：点击迷你播放器（`0.5, 0.81`）进入播放页、系统返回收起、快速展开后立即返回仍停留在 `MainActivity`、固定手势上滑展开/下滑收起/再次上滑、展开态切换下一曲均正常；`logcat` 未出现 `FATAL EXCEPTION`、`AndroidRuntime` 或 `ANR in btm.m.auraplayer.craft`。
- 迷你播放器截图（`final729-mini.png`）与基线一致。

## 单测与构建产物

- 相关单测：`./gradlew :app:testDebugUnitTest --offline --tests '*PlayerLayoutGeometryTest' --tests '*PlayerExpansionMotionTest'` 通过；`PlayerLayoutGeometryTest` 13/13、`PlayerExpansionMotionTest` 13/13，共 26 项。完整测试套件在基线环境存在 8 项既有网络/音频环境失败，本次未改动相关路径。
- 构建命令（R8、不可调试）：
  `JAVA_HOME=/Users/Zhuanz/.local/jdk-21/jdk-21.0.13.1+2/Contents/Home ANDROID_HOME=/Users/Zhuanz/Documents/ChatGPT/产品线/共用/android-sdk-37 ./gradlew :app:assembleCraft -PclioOptimizeCraft=true -PclioCraftDebuggable=false -PclioAllowDebugSigning=true -PclioGithubRepository=qqqsjy99/clio-player --offline`
- 交付 APK：`/Users/Zhuanz/Documents/ChatGPT/产品线/clio/冷启动开合播放页掉帧修复/Clio-craft-7291182-cover-clip.apk`
  - 大小：13,740,135 bytes
  - SHA-256：`4e0acbb088a6db4d74e2909de4c0b9b9d538784eae9c737281695a1d55646834`
  - 版本：`1.0.39 Clio-craft`（versionCode `1010081`）
  - dex：1 个 `classes.dex`（10,256,308 bytes，stored）
  - 签名：V2 Android Debug 证书，SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`
  - `AndroidManifest.xml` 中 `debuggable` 属性计数：0（不可调试）
  - 校验文件：`SHA-256-7291182.txt`、`证书核验-7291182.txt`

## 遗留风险与未验证项

- 仅在 Orca 模拟器 `clio_plk110`（API 37，host GPU/ANGLE）验证；真实设备、不同 GPU 驱动和真实“长时间未打开”冷启动路径未验证。
- 熄屏/亮屏只模拟短暂停留与系统回收路径，不能代表真实长时间闲置或系统回收。
- 修复后每帧仍保留 1 次 Cover 尺寸纹理上传，来源是羽化所需的 `featherMask` Offscreen/DstIn 层；若要进一步消除需要改羽化渲染方案，超出本次最小修复范围且会改变视觉实现，未做。
- 首帧 RenderThread shader 编译 / cache miss 与主线程 recomposition 仍是冷启动展开首帧抖动来源；本次修复只消除每帧重复整图上传，不承诺首帧完全无掉帧。
- 未做逐帧录屏动画手感的主观验收；已通过保持所有动画参数/变换不变、`t < 0.999` 保留原图层、展开终态逐像素对比和交互回归降低风险。
- 旋转/横屏：本次模拟器 `orca rotate landscape` 未实际改变屏幕方向（仍为 1272×2772 竖屏），横屏布局未在本轮重新验证；桌面小组件路径未改动。
- 完整测试套件未重新运行；相关 26 项单测通过。

## 提交记录

- 修复提交：`7291182 perf(player): collapse redundant cover clip layers during expansion`（分支 `perf/p1-1039-queue-search-scan-lyrics`，未 push，未创建 Release）。
- 基线提交：`309c877 test(player): record cold expansion frame evidence`；前序提交 `06044cf` / `d1a74d5` / `f79035d` 未改写。
