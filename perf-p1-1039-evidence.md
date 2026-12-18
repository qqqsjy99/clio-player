# perf-p1-1039 复现证据

> 最新一轮（`ce4459a`，item 72 快速上滑 fling 展开过渡动画丢失修复）见下方「最新一轮：ce4459a」；其后为 4a392b3、d2b8c14、b81bf35、7291182 与 06044cf 的历史记录。

## 最新一轮：ce4459a（快速上滑 fling 展开过渡动画丢失修复，item 72）

> Owner 反馈原话：「上滑小播放底栏回归上位时滑动过快会导致这个过渡动画丢失的问题，会直接闪上来，慢滑就不会」。仅使用 Orca 模拟器 `clio_plk110`（`emulator-5554`）；未 push 仓库、未创建 Release。修复提交 `ce4459a`（分支 `perf/p1-queue-search-scan-lyrics`）。

### 1. 复现与根因确认（先取证后改代码）

在 4a392b3 源码上临时加入 `Clio72` logcat 探针（仅本地验证，未提交，最终源码已还原并从 APK dex 确认无 `Clio72` 字符串）确认快滑/慢滑路径：

- 点击展开、慢滑、快滑、冷/热启动、短滑取消、下滑收起均未出现 `anim SKIPPED`、动画被取消或重复 `settle`；`endDrag` 目标判定与既有测试一致。快滑 fling 命中 `playerDragOpens` 的 `velocity >= 1000f` 分支，`releaseVelocity = (-velocityY / travel).coerceIn(-3.4f, 3.4f)` 取到接近上限 `3.4/s`，`playerSwipeSpring()`（`.61/255`）把剩余展开在 ~140–160ms 内跑完。
- 热滑 25ms 快 flick（`adb shell input swipe 636 2300 636 1900 25`）：`pos=0.06`、`target=true`、`relVel=3.376/s`；动画帧 24ms `0.133` → 47ms `0.243` → 71ms `0.490` → 91ms `0.615` → 109ms `0.729` → 133ms `0.905` → 167ms `1.016`，其中 47→71ms 一帧跨了 ~25% morph。
- 冷启动（force-stop 后启动 2.5s 再发同一 25ms flick）：`settle open=true pos=0.19680586 initVel=3.4`；`LaunchedEffect(open=true)` 在 +70ms 才执行（open 状态翻转触发重组合/FullPlayer 首帧组合造成 70ms 帧间隔）；下一帧 `anim t=70ms value=0.5803338`，随后 95ms `.783`、120ms `.861`、139ms `.983`、165ms `1.021`。**首帧直接从 0.197 跳到 0.580（一帧跨过 38% 形变）**，只看到 ~4 帧就全屏——即 Owner 看到的「直接闪上来」。
- 慢滑（Orca 12 点 0.84→0.30）：拖拽阶段 `pos=0.6497` 持续 ~580ms，松手 `relVel=1.415/s` 后 ~160ms 归位到 1.0，全程 ~650ms 平滑，因此慢滑正常。

根因：`PlayerExpansionMotion.settle` 使用 Compose `animate()`，它按墙钟帧时间差推进弹簧。快滑释放后起始进度浅（冷启动约 0.2）且初始速度接近上限，恰好又撞上 open 状态变化引发的首帧卡顿（冷启动实测 70ms），单帧把弹簧推进整个卡顿间隔，跳过一大段形变轨迹，视觉上等同于动画丢失/闪上去。慢滑拖拽本身已把形变推进大半且帧间隔正常，所以不受影响。

### 2. 最小修复（提交 `ce4459a`）

- `app/src/main/java/btm/m/auraplayer/ui/player/PlayerExpansionMotion.kt`：
  - 新增 `PlayerSettleMaxFrameNanos = 20_000_000L` 与 `playerPacedFrameNanos(frameDeltaNanos, durationScale)`。
  - `settle` 的动画改走 `animatePaced`：用 `spec.vectorize(Float.VectorConverter)` 与 `withFrameNanos` 按渲染帧采样弹簧；每帧动画时间推进 `min(实际帧间隔, 20ms) × MotionDurationScale`，并保留 `MotionDurationScale`（含 0x 立即到位）、infinite spec 回退、`animatorsEnabled()`、初始速度、`position/velocity/destination/animation/onFinish` 状态语义。
  - 20ms 上限高于 50–120Hz 正常帧间隔（20/16.7/8.3ms），正常帧采样值与原有 `animate()` 完全一致；只有卡顿帧被拉伸，不再跳过整段形变。弹簧参数（`.61/255`、collapse 尾段 `.68/560`）、释放速度、拖拽跟手、过冲回弹、布局与视觉终态均未改动。
- `app/src/test/java/btm/m/auraplayer/ui/player/PlayerExpansionMotionTest.kt`：新增 4 项单测——帧间隔上限与 durationScale 换算、冷启动 70ms 卡顿帧只推进 20ms 弹簧且后续每帧有界并播放完整中间帧、正常 16.67ms 帧与未节流弹簧逐帧采样一致、durationScale 0.5x/0x 行为。

### 3. 修复前后逐帧证据（R8 最终包，`screenrecord --size 636x1386` 30fps 模拟器录屏 + 逐帧 diff）

完整指标与逐帧明细见 [transition_metrics.json](file:///Users/Zhuanz/Documents/ChatGPT/产品线/clio/快速上滑动画丢失修复/证据/本次-ce4459a/transition_metrics.json)；录屏抽帧拼图见 `证据/本次-ce4459a/` 下 `before-*.png` / `after-*.png`。`max_progress_step_pct` 为单帧相对完整过渡的最大进度增量（以展开终态与首页基线帧的平均像素差归一）。

| 场景（同机同法录屏） | 包 | 过渡时长 | 过渡帧数 | 单帧最大进度增量 | 现象 |
| --- | --- | ---: | ---: | ---: | --- |
| 热启动 25ms 快 flick（adb，诊断用） | 4a392b3 修复前 | 203ms | 9 | 23.9% | 7 帧即全屏，存在大跨帧 |
| 热启动 25ms 快 flick（adb） | ce4459a 修复后 | 301ms | 12 | 16.7% | 连续 10 帧形变 |
| 冷启动 25ms 快 flick（adb） | 4a392b3 修复前 | 203ms | 9 | 23.9%（探针实测首帧 0.197→0.580=38%） | 首帧闪过，~4 帧 |
| 冷启动 25ms 快 flick（adb） | ce4459a 修复后 | 399ms | 13 | 15.5% | 连续 11 帧形变，无首帧跳跃 |
| Orca 快速上滑 #1（4 点 0.85→0.34） | ce4459a 修复后 | 685ms | 22 | 9.8% | 拖拽+松手全过程平滑 |
| Orca 快速上滑 #2 | ce4459a 修复后 | 669ms | 23 | 9.4% | 平滑 |
| Orca 冷启动快速上滑 | ce4459a 修复后 | 648ms | 19 | 16.4% | 平滑，无闪跳 |
| Orca 中速上滑 (6 点) | ce4459a 修复后 | 649ms | 21 | 14.9% | 平滑 |
| Orca 慢速上滑 (12 点) | 4a392b3 修复前 | 621ms | 21 | 14.0% | 基线平滑 |
| Orca 慢速上滑 (12 点) | ce4459a 修复后 | 765ms | 22 | 14.1% | 与修复前同量级平滑 |

> 说明：Orca 固定手势最短 2–4 点（命令 0.5s，实际点间隔 ~30ms），无法产生 25ms 级瞬时 flick，故超短快 flick 用 adb `input swipe ... 25` 作诊断对比（修复前后同命令同录屏参数）；Orca 固定坐标快速/中速/慢速上滑均另行验证。模拟器录屏 30fps 与同步 `screenrecord` 负载使绝对毫秒数略高于真机，但同机同法可对比。

### 4. 回归与界面

- Orca 交互回归 19 项全部通过（`证据/本次-ce4459a/regress-summary.json` 与 `logcat_all.txt`）：热启动快滑×3、慢滑×2、中速滑、展开后立刻返回、点击展开、返回收起、短滑取消回弹、下滑收起、下一首、冷启动快滑×2；每次以截图/像素特征判定收起/展开终态。`logcat` 无 `FATAL EXCEPTION`、`AndroidRuntime`、`ANR in btm.m.auraplayer.craft`。
- 展开终态截图与 4a392b3 基线 `new-expanded.png` 对比（`regress-warm-fast-1-expanded.png`、`regress-cold-fast-1-expanded.png`、`regress-tap-expand.png`）：顶部封面区 y=150..900 平均差 `0.000`、最大差 `0`；中部 y=900..1400 平均差 `0.25–0.30`、最大差 `18`（进度时间/背景粒子）。冷启动快滑后的封面羽化/路径遮罩无回归。
- 下一首：当前持久化队列仅 1 首（`aura.playback.queue.xml` count=1），点击迷你栏下一首无可见切歌且无异常，未能在本轮验证多曲队列切歌（本次改动不涉及 track 逻辑）。
- 相关单测：`./gradlew :app:testDebugUnitTest --tests 'btm.m.auraplayer.ui.player.*' -PclioGithubRepository=qqqsjy99/clio-player --offline` → `BUILD SUCCESSFUL`；`btm.m.auraplayer.ui.player.*` 8 个测试类共 56 项全通过（`PlayerExpansionMotionTest` 17/17，含新增 4 项）。

### 5. 构建产物与交付

- 构建命令（R8、不可调试、同 Android Debug 签名）：
  `JAVA_HOME=/Users/Zhuanz/.local/jdk-21/jdk-21.0.13.1+2/Contents/Home ANDROID_HOME=/Users/Zhuanz/Documents/ChatGPT/产品线/共用/android-sdk-37 ./gradlew :app:assembleCraft -PclioOptimizeCraft=true -PclioCraftDebuggable=false -PclioAllowDebugSigning=true -PclioGithubRepository=qqqsjy99/clio-player --offline`
- 交付目录：`/Users/Zhuanz/Documents/ChatGPT/产品线/clio/快速上滑动画丢失修复/`
  - APK：`Clio-craft-ce4459a-fastfling-anim.apk`
  - 大小：13,756,519 bytes
  - SHA-256：`2623c354c34421d51b001b31614c4f7e65fd966e74b705b1b104790a655dd205`
  - 版本：`1.0.39 Clio-craft`（versionCode `1010081`）
  - dex：1 个 `classes.dex`（10,259,408 bytes，stored）
  - 签名：V2 Android Debug 证书，SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`
  - `AndroidManifest.xml` `debuggable` 属性计数：0（不可调试）
  - 校验文件：`SHA-256-ce4459a.txt`、`证书核验-ce4459a.txt`

### 6. 遗留风险与未验证项

- 仅在 Orca 模拟器 `clio_plk110`（API 37）验证；真机不同刷新率（60/120Hz 正常帧 <20ms 不触发节流，理论行为与原动画一致）及长时间/真实卡顿下观感未在真机实测。
- 帧节流方案保留原弹簧参数，只防止卡顿帧跳过形变；极快 fling 在真机无卡顿时仍会在 ~150ms 内完成（与既有手感一致），主观「够不够慢/够不够顺」未做真人验收。
- 下一首多曲队列切歌未验证（当前模拟器队列仅 1 首）。
- 冷启动首帧 shader 编译/重组合掉帧的根因仍由前几轮（4a392b3/b81bf35/d2b8c14/7291182）处理；本修复只保证已产生的卡顿不再吞掉过渡轨迹，不承诺首帧耗时下降。
- 未重新运行完整测试套件（存在 8 项既有网络/音频环境相关失败）；仅运行 `btm.m.auraplayer.ui.player.*` 56 项。
- 横屏/旋转、桌面小组件路径未改动也未重测。

### 7. 提交记录

- 修复提交：`ce4459a perf(player): pace expansion settle frames to keep fast-fling morph`（分支 `perf/p1-queue-search-scan-lyrics`，未 push，未创建 Release）。
- 前序 `b8b06f9`/`4a392b3`/`d2b8c14`/`b81bf35`/`7291182` 等提交未改写。

## 上一轮：4a392b3（装后首开 RenderThread shader 根因确认 + 补齐展开场景 Baseline Profile）

### 反馈与新根因证据

Owner 在一加 15 覆盖安装 `Clio-craft-d2b8c14-expand-prewarm.apk` 后反馈：「第一次还会卡一下」，之后冷启动不再卡。在 `clio_plk110` 用覆盖安装后首开/第二冷启动 atrace 验证：

- 覆盖安装清除 ART profile/app image，安装期 dexopt回退 `verify`（`Merge skipped ... no existing profiles` → `Adjusting ... from 'speed-profile' to 'verify'`，`dex2oat took 169.9ms`，`actualCompilerFilter=verify`）；APK 内 `baseline.prof` 安装期不被使用。装后首开 `Displayed +545ms`，`ProfileInstaller: Installing profile` 于启动后约 +5.1s；第二冷启动不再写 profile 并加载 app image。模拟器无 app 磁盘 shader cache（每次冷启动 shader-cold）。
- d2b8c14 展开窗口 0–0.5s RenderThread：首开 `DrawFrames 8/486ms`、`shader_compile 31/268ms`（driver 62/63ms）；第二 `15/468ms`、`31/140ms`（driver 62/39ms）；旧 b81bf35 首开 `9/442ms`、`31/158ms`；第二 `14/463ms`、`37/181ms`。**d2b8c14 没有减少展开 shader 编译次数/耗时**。首帧主线程 `postAndWait` 72.4/68.3/32.2ms 主要在等 RenderThread shader 编译 fence。
- 展开 op 细分（new_c3_second）：`FillRectOp` 28/141.6ms、`TextureOp` 7/24.3ms、`FillRRectOp` 4/27.4ms、`CircularRRectOp` 2/14.2ms、`CircleOp` 2/9.8ms；`driver_link_program` 13/43.6ms；展开动画存在 `alpha caused saveLayer 1272x1148` 等中间态离屏层。
- 主线程：d2b8c14 在 pre-swipe 多出隐藏组合（new_c3_second pre-swipe recompose 30/102ms、JIT 24/155ms；old 25/69、23/83），但 swipe 窗口主线程无明显下降（new second recompose 194/62ms、JIT 87/190ms；old 197/65、89/159ms）。mapping 显示 swipe 仍 JIT `PlayerHostKt.d`（FullPlayerChromeAndLyricsLayer，12.7ms）、`PlayerHostKt.a`（Cover composable，6.2ms）及 SyntheticLambda10/26/145（12.6/8.1/8.0ms）；预热只执行一次未过 baseline JIT 阈值，且 `clearAndSetSemantics` + 只 measure 不 place/draw 使 draw/RenderThread 路径完全未执行。
- 预热时序：prewarm 组合 0.96–1.03s、draw 1.13s，swipe 1.889s，间隔约 0.8s；最快上滑可能撞上。

### 隐藏真实绘制实验（未交付，源码已回退）

临时把 prewarm 分支改为真实 place/draw：root `graphicsLayer alpha=1f; scaleX=scaleY=0.01f; TopLeft; translationX=40.dp; translationY=30.dp`，`drawWithContent` 内 `saveLayer(fullRect, Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().setToScale(0,0,0,0)) })` 输出透明，并保留 `clearAndSetSemantics{}`。R8 构建 `exp1.apk`：

- 确实触发 RenderThread shader 编译（例如第二冷启动 prewarm `shader_compile` 13/585ms、RT `DrawFrames` 10/848ms；第三 pre-swipe 58/383ms），但 swipe 0–0.5s 仍 17–28 次 / 153–271ms（与基线 31–37 次/140–268ms 同量级）——chrome 层只贡献约 3 个 pipeline，theme background/cover feather/stage/metadata/动画中间 `saveLayer` 等未预热。
- 预热成本前移到主页：首页显示期出现 249–585ms RenderThread 编译与 69–209ms traversal/postAndWait，造成明显主页卡顿（gfxinfo p50 150/65ms，Displayed 2.1/1.6s），违反不影响主页/动画约束；多帧重复预热过 JIT 阈值代价更大且不解决 shader 主因。
- 结论：隐藏 draw 技术可行但无法安全覆盖所有展开层/中间态且会卡主页，不交付；`git checkout -- PlayerHost.kt` 回退，最终代码仅 baseline profile 改动。

### 可消除 vs 系统固有成本

- 系统固有（app 不可消除）：覆盖安装删除 profile/app image → 安装期 verify；baseline.prof 安装期不使用；首开解释+首次 JIT；ProfileInstaller 约 +5s 写 profile、后台 dexopt 才编译；runtime image 约 +5s 首次生成；覆盖安装后 GPU shader 缓存冷。
- app 可安全改进：仅 baseline profile 对展开热类的覆盖，使后续 ProfileInstaller/后台 dexopt/speed-profile 覆盖更完整；不能改变安装期 verify 与首次 shader 编译。

### 修复（提交 `4a392b3`）

- `app/src/main/baseline-prof.txt` 新增 78 行（39 类各 `Class;->**` + `Class$**;->**`）：`AmbientAuroraShaderRenderer`、`LyricThemeShaderRenderer`、`LyricThemeSpec`、`PlayerLyricThemeShadersKt`、`AnimatedMotionCoverVideoKt`、`AuraSingControlKt`、`ComposableSingletons`、`BackdropParticle`、`Camera3D`、`CityWalkBillboardStyle`、`PosterPalette`、`PosterRenderProps`、`TokyoBuildingStyle`、`TokyoCityBlueprint`、`TokyoFarTowerSpec`、`TokyoLightingKeyframe`、`TokyoLightingState`、`TokyoRenderScratch`、`TokyoWalkBlend`、`WeatherParticle`、`CoverThemeDockLayout`、`CoverThemeStageParams`、`CoverflowCardTransform`、`CoverflowMetrics`、`TiledGridCell`、`TiledWallMetrics`、`ImmersiveCoverGeometry`、`LandscapePlayerGeometry`、`PlayerSurfaceStyle`、`PlayerExpressiveColors`、`PlayerOneUiColors`、`CatalogPlayerThemeTokens`、`FullscreenPlayerCard`、`MiniTrackPreview`、`PlayerDragAxis`、`PlayerBackAction`、`LyricShareTransitionState`、`QueueDisplayItem`、`PlayerMiniGestureKt`。
- R8 expanded profile 12,870 行/2,915 类（d2b8c14 12,629/2,869，+46）；39 类中 30 类落入（`LyricThemeSpec`、`BackdropParticle`、`Camera3D`、`CityWalkBillboardStyle`、`PosterPalette`、`PosterRenderProps`、`TokyoBuildingStyle`、`TokyoFarTowerSpec`、`TokyoLightingKeyframe`、`TokyoLightingState`、`TokyoWalkBlend`、`WeatherParticle`、`CoverThemeDockLayout`、`CoverThemeStageParams`、`CoverflowCardTransform`、`CoverflowMetrics`、`TiledGridCell`、`TiledWallMetrics`、`ImmersiveCoverGeometry`、`LandscapePlayerGeometry`、`PlayerSurfaceStyle`、`PlayerExpressiveColors`、`PlayerOneUiColors`、`CatalogPlayerThemeTokens`、`FullscreenPlayerCard`、`MiniTrackPreview`、`PlayerDragAxis`、`PlayerBackAction`、`LyricShareTransitionState`、`QueueDisplayItem`），其余字段类/被裁剪无害忽略。APK `baseline.prof` 13,387→13,513B，`baseline.profm` 1,652→1,660B。无 Kotlin/UI/动画/交互改动。

### 复测（交错 A/B 2 轮 + 3 次后续冷启动）

| 轮次/场景 | 包 | Displayed (s) | framestats p50/p90/p95 (ms) | >33ms 帧数 |
| --- | --- | ---: | --- | ---: |
| c1 first | d2b8c14 | 1.821 | 21.4/34.2/48.9 | 12 |
| c1 first | 4a392b3 | 0.827 | 21.7/31.4/33.9 | 7 |
| c1 second | d2b8c14 | 0.860 | 37.1/76.7/92.7 | 92 |
| c1 second | 4a392b3 | 0.947 | 29.5/79.7/105.7 | 56 |
| c2 first | d2b8c14 | 0.859 | 20.8/48.3/60.3 | 37 |
| c2 first | 4a392b3 | 0.774 | 27.0/56.9/68.9 | 47 |
| c2 second | d2b8c14 | 0.804 | 31.8/56.1/62.7 | 57 |
| c2 second | 4a392b3 | 1.097 | 23.2/95.3/137.8 | 38 |

- new_extra3/4/5 冷启动：Displayed 0.783/0.786/0.791s；framestats p50/p90/p95 38.9/100.4/134.2、28.7/104.1/119.0、37.2/84.7/117.0；>33ms 47/40/46。
- c2 atrace new vs old 基本一致：swipe recompose new 179/52、175/57ms vs old 196/52、182/70ms；JIT new 89/141、83/111ms vs old 97/139、90/141ms；RT swipe0–0.5s new 34/216、37/206ms vs old 33/177、38/217ms。4a392b3 向后再补 profile，不改变安装期 verify；帧数据无显著差异/噪声内。
- 回归：`regress_result` 全部通过（点击展开出现「收起播放器」、next true、点击把手收起恢复播放、快速返回仍在 MainActivity、播放中进度推进、下一曲重置 0:02/0:37 并保持展开，无 FATAL/ANR）；`swipe_result` 首页 collapse false/folders true → 上滑 true → 下滑 false → 再上滑 true → 点把手 false；展开截图 old/new 视觉一致（>16 差 4,900px≈0.14%，背景粒子/动画帧）；单测 `btm.m.auraplayer.ui.player.*` BUILD SUCCESSFUL（up-to-date，此前 52 项通过）。
- 交付：`Clio-craft-4a392b3-player-profile.apk`，13,756,519 bytes，SHA-256 `a30254c29f9278533e155574395e0039d9e6f12f44f1435a2dd2321cd521b5b0`；V2 Android Debug 证书 SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`（同签名），debuggable 属性计数 0；校验文件 `SHA-256-4a392b3.txt`、`证书核验-4a392b3.txt`。
- 未验证：真机一加 15 覆盖安装首开、真机 GPU 持久 shader cache 冷路径（模拟器每次冷启动都 shader-cold）；完整单测套件未全量重跑；横屏/旋转、桌面小组件未复验；真机后台 dexopt speed-profile 实际收益未验证。证据目录 `证据/本次-4a392b3/`、交付文档 `冷启动开合播放页掉帧-4a392b3-证据.md`。

---

## 上一轮：d2b8c14（覆盖安装后首次展开预热 + 补齐 Baseline Profile）

### 反馈与时间线证据

Owner 在一加 15 覆盖安装 `Clio-craft-b81bf35-path-mask.apk` 后反馈：装完第一次快速打开播放界面时会卡一下，之后就正常了——后面反复冷启动不再出现。在 `clio_plk110` 用 `adb install -r` 模拟覆盖安装（保留 `shared_prefs`/`cache/artwork`），证据如下：

- **覆盖安装清除 ART 状态**：安装后 `/data/misc/profiles/cur/0/btm.m.auraplayer.craft/primary.prof` 与 `/data/user/0/btm.m.auraplayer.craft/cache/oat_primary/arm64/base.art`（ART runtime app image）均不存在；`cache/artwork`、`shared_prefs` 保留。
- **安装期 dexopt 回退 verify**：`artd: Merge skipped because there are no existing profiles` → `ArtService: Adjusting the compiler filter ... from 'speed-profile' to 'verify' because there is no valid profile` → `dex2oat64 --compiler-filter=verify --compilation-reason=install --no-allow-profile-code`（394.5ms，`status=PERFORMED`）；APK 内 `baseline.prof` 安装期不被使用。
- **装后首开一次性任务**：`Displayed +717ms`；`ProfileInstaller: Installing profile` 于启动后约 +4.8s 写 `primary.prof`（16,247 bytes，v015，`profman` 可解析）；HeapTaskDaemon 于 +5.05s `Generating runtime image`（49.2ms）→ `Writing runtime image to disk`（14.9ms）生成 `base.art`（约 937KB）。第二次冷启动 `AppImage:Loading` 5.87ms（首开无 image 0.15ms 快速失败）、无 runtime image 生成。
- **首次展开路径**：`FullPlayerChromeAndLyricsLayer` 仅在 `chromeVisible`（expansion > 0.12）组合；旧 `baseline-prof.txt` 17 条 wildcard 规则 R8 后仅覆盖 2,805 类（app 341 类），player 311 类中 200 类未覆盖（`PlayerCoverflowKt`、`PlayerTiledWallKt`、`PlayerGlowProgressKt`、`PlayerMaterialExpressiveKt`、`PlayerTokyoCitySceneKt`、`FullPlayerMetrics` 等）。
- 边界：宿主机 loadavg 19–32，gfxinfo/framestats 噪声大；模拟器每次冷启动都 `shader_compile` ~42 次（无真机 GPU 持久 shader cache），无法稳定复现“装后首开单帧尖峰”；真机首次安装场景仍由 Owner 验收。

### 最小修复（提交 `d2b8c14`）

- `PlayerHost.kt`：新增 `shouldPrewarmPlayerChrome`；`FullPlayer` 在 `prepareStage && !chromeVisible` 时于首页首帧后等待一帧，将 `FullPlayerChromeAndLyricsLayer` 隐藏组合 2 帧后释放（`prewarmChrome`）。预热层 `clearAndSetSemantics { }` + 只 measure 不 place，不绘制、不占位、不接收点击，不改动画/交互/视觉，无常驻开销与后台耗电。
- `app/src/main/baseline-prof.txt`：补齐 `PlayerCoverflowKt`/`$**`、`PlayerTiledWallKt`/`$**`、`PlayerGlowProgressKt`/`$**`、`PlayerMaterialExpressiveKt`/`$**`、`PlayerOneUiKt`/`$**`、`PlayerLyricThemeKt`/`$**`、`PlayerTokyoCitySceneKt`/`$**`、`FullPlayerMetrics`。R8 expanded profile 12,629 条规则、2,869 类（app 850 类），覆盖 `Lpk4;`/`Lqp4;`/`Lfz1;`/`Ltn4;`。
- `PlayerLayoutGeometryTest`：新增 `chromePrewarmOnlyRunsWhileMiniStageIsPrepared`。

### 验证结果（交错 A/B 3 轮，b81bf35 vs d2b8c14）

| 中位数（各 3 轮） | b81bf35 first | d2b8c14 first | b81bf35 second | d2b8c14 second |
| --- | ---: | ---: | ---: | ---: |
| gfxinfo janky % | 8.6 | 8.2 | 42.2 | 34.5 |
| gfxinfo p50/p90/p95/p99 (ms) | 17/40/61/113 | 19/44/65/117 | 46/101/150/250 | 36/89/150/150 |
| framestats p50/p90/p95 (ms) | 27.9/53.5/68.5 | 21.5/47.1/50.8 | 34.8/73.6/101.7 | 21.7/72.1/134.8 |
| framestats >33ms 帧数 | 43 | 25 | 62 | 35 |
| swipe 窗口 recompose / measure (ms) | 52.6 / 38.6 | 57.9 / 42.9 | 59.9 / 48.1 | 114.2 / 37.9 |
| swipe 窗口 JIT 次数/耗时 (ms) | 78 / 130.7 | 86 / 150.8 | 86 / 151.6 | 79 / 253.7 |
| swipe 窗口 shader 次数/耗时 (ms) | 42 / 237.5 | 43 / 213.6 | 42 / 235.3 | 43 / 242.7 |
| 首页 pre-swipe JIT 次数/耗时 (ms) | 22 / 45.9 | 31 / 89.9 | 29 / 82.6 | 34 / 154.9 |
| 首页 pre-swipe recompose (ms) | 63.1 | 121.2 | 68.7 | 101.9 |
| AppImage:Loading (ms) | 0.15–0.23 | 0.15–0.19 | 4.0–10.8 | 5.9–8.3 |

- 确定性证据：d2b8c14 首开在首页 pre-swipe 多出 JIT（22→31 次，46→90ms）与隐藏组合（recompose 63→121ms），预热层确实在首页空闲执行；装后首开 runtime image 生成固定在 +5.03–5.17s，第二次冷启动无生成并加载 app image。
- 帧指标：d2b8c14 first 的 framestats >33ms 帧数中位数 43→25、p50/p90/p95 27.9/53.5/68.5→21.5/47.1/50.8；但受宿主机 loadavg 19–32 影响波动大（c1 首开 new >33ms 帧数略高于 old），不能仅凭模拟器帧数据宣称彻底消除真机首开卡顿。
- Baseline Profile：APK 内 `assets/dexopt/baseline.prof` 13,387 bytes（旧 13,235）、`baseline.profm` 1,652 bytes（旧 1,644）；首开 logcat `ProfileInstaller: Installing profile`，`primary.prof` 16,247 bytes、`profman` 解析成功（v015）。
- 回归：点击迷你播放器展开、点击顶部把手收起、快速展开立即返回仍停留 `MainActivity`、上滑/下滑/再次上滑、展开态播放+下一曲（进度重置后继续播放）正常；`logcat` 无 `FATAL EXCEPTION`/`ANR`。展开态截图 old/new >10 像素差 7,839 px（约 0.22%，与旧包两轮间 6,742 px 相当，集中在下部发光进度/音量动画区），视觉一致。
- 单测：`btm.m.auraplayer.ui.player.*` 52 项全部通过（含 `PlayerLayoutGeometryTest` 14 项）。
- 交付：`Clio-craft-d2b8c14-expand-prewarm.apk`，13,756,519 bytes，SHA-256 `b72b4341ee7e6598bad5df48594986fd1621a18def345ca1eede926ad3b3d97e`，V2 Android Debug 证书 SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`，debuggable 属性计数 0。
- 未验证：真机一加 15 覆盖安装后首开；模拟器无法复现真机 GPU 持久 shader cache 路径；完整单测套件未全量重跑；横屏/旋转未复验；桌面小组件未改动。
- 原始证据：交付目录 `证据/本次-d2b8c14/`（`verify-summary.json`、`atrace-summary.txt`、`profile-installer.txt`、`regress-result.json`、old/new 截图）及 `冷启动开合播放页掉帧-d2b8c14-证据.md`。

---

## 上一轮：b81bf35（消除羽化层每帧 Cover 整图上传）

### 反馈与复现

Owner 在一加 15 真机覆盖安装 `Clio-craft-7291182-cover-clip.apk` 后反馈：长时间未打开 → 冷启动立刻上滑展开仍“会掉一帧/卡一下”。在 `clio_plk110` 按固定流程（进程重启、启动后 1.2 s、固定 17 点上滑）复现，并以轻量 atrace（categories `gfx view input`）+ `framestats` 分析 7291182 首帧/逐帧时间线：

- 7291182 首个 post-UP `Choreographer#doFrame` 约 52.8 ms：`animation` 20.8 ms（`Recomposer:recompose` 20.5 ms，5 个 `Compose:recompose` 合计约 16.9 ms，最大 10.0 ms；`Compose:applyChanges` 1.4 ms），`traversal` 31.5 ms（`Record View#draw` 14.6 ms，其中 measureAndLayout 6.0 ms、AndroidOwner:draw 8.2 ms；`postAndWait` 16.7 ms）；后续帧 recompose 约 3–5 ms。
- RenderThread 在首帧约 40.3 ms（含 1 次 Cover 1023x1414 上传 0.88 ms），第二帧约 77.1 ms（`cache_miss` 10.1 ms + `flush commands` 46.1 ms）；羽化展开期每帧仍有 1 次 Cover 尺寸 `Texture upload`（1023x1414 → 1271x1774，0.5–1.6 ms），并且多帧存在 `shader_compile`/`cache_miss` 4–11 ms。
- 逐层诊断实验（非 R8 诊断包 + 临时 `Settings.Global clio_exp` 开关，已回退源码，最终包不读取）：关闭 progressiveTextureBlur 仍 1 次/帧；关闭 miuixLayerBackdrop 仍 1 次/帧；关闭 AnimatedPlayerArtwork 为 3 次/帧；关闭 featherMask 仅 1 次 stray；**仅去掉 featherMask graphicsLayer 上的 RenderNode 圆角 `shape=coverShape; clip=true` 后 Cover 上传降为 0 次/帧**。

结论：剩余每帧整图上传不是 `CompositingStrategy.Offscreen`/DstIn 本身，而是 `featherMask` graphicsLayer 上同时设置的 RenderNode outline clip（圆角 shape clip）导致 Offscreen 层内容每帧重新录制/上传。

### 最小修复（提交 `b81bf35`）

- `PlayerHost.kt`：`featherMask` 去掉 `shape = coverShape; clip = true`，保留 `CompositingStrategy.Offscreen`；在 `drawWithContent` 中把原来的 `drawRect` 羽化渐变改为 `drawPath`：用与原先完全相同的四角半径构造 `RoundRect` path（`topLeft=radius`、`topRight=topEndRadius`、`bottomRight=bottomEndRadius`、`bottomLeft=bottomRadius`），以同一 DstIn 渐变 brush 一次完成圆角裁剪 + 羽化。
- 圆角半径、羽化 stops/alpha、模糊、动画时长/缓动、布局尺寸、点击/手势逻辑均未改变；`AnimatedPlayerArtwork` 的 `clipToShape` 路径保持 7291182 实现。

### 修复前后 atrace 对比（最终 R8 包，固定冷启动上滑）

| 指标 | 7291182（修复前） | b81bf35（修复后） |
| --- | ---: | ---: |
| DrawFrames 帧数 | 42 | 78 |
| 出现 Cover 尺寸上传的帧数 | 8 | 0 |
| 每帧 Cover 上传最大次数 | 1 | 0 |
| Cover 上传总次数 | 8 | 0 |
| 该次 trace gfxinfo janky | 52/89 (58.4%) | 29/105 (27.62%) |
| 该次 trace gfxinfo p50/p90/p95/p99 | 48/200/300/450 ms | 19/89/150/350 ms |

最终 R8 `b81bf35` trace 首帧时间线（宿主机 loadavg 约 14）：首个展开主线程 doFrame 8100.745 dur 29.2 ms（animation 14.7 ms，traversal 13.5 ms），后续帧受宿主机负载影响 RT 154–219 ms；宿主机负载较低时的诊断包 trace 首个 post-UP doFrame 90.1 ms（animation 17.3 ms / traversal 72.8 ms，其中 postAndWait 65.8 ms），Cover 上传 0 次。逐帧明细见 [证据/本次-b81bf35/atrace-comparison.txt](file:///Users/Zhuanz/Documents/ChatGPT/产品线/clio/冷启动开合播放页掉帧修复/证据/本次-b81bf35/atrace-comparison.txt)。

### 修复前后逐帧/统计对比（交错 A/B，最终 R8 包）

基线为 7291182，修复为 b81bf35；交替安装，各 3 轮进程重启冷启动上滑 + 3 轮熄屏 0.8 s 亮屏上滑（交错 A/B），取中位数。采样时宿主机 loadavg 13.8–31.6，单轮绝对值噪声很大，以中位数和确定性 atrace 指标共同判断；原始 JSON 见 [证据/本次-b81bf35/ab-interleaved-summary.json](file:///Users/Zhuanz/Documents/ChatGPT/产品线/clio/冷启动开合播放页掉帧修复/证据/本次-b81bf35/ab-interleaved-summary.json)。

| 场景（各 3 轮） | 包 | Janky 中位数 | gfx p50/p90/p95 中位数 | framestats complete p50/p90/p95/max 中位数 | Slow bitmap 中位数 |
| --- | --- | ---: | --- | --- | ---: |
| 进程重启冷启动上滑 | `7291182` | 45.3% | 38/121/200 ms | 56.0/120.3/301.5/550.3 ms | 13 |
| 进程重启冷启动上滑 | `b81bf35` | 32.2% | 32/89/101 ms | 44.4/118.9/202.0/350.9 ms | 8 |
| 熄屏 0.8 s 亮屏上滑 | `7291182` | 43.5% | 36/109/250 ms | 51.5/160.1/290.5/344.3 ms | 10 |
| 熄屏 0.8 s 亮屏上滑 | `b81bf35` | 24.7% | 27/93/150 ms | 33.2/133.7/184.5/476.7 ms | 11 |
| 两类合并（各 6 轮） | `7291182` | 44.4% | 37/115/225 ms | 53.8/140.2/296.0/447.3 ms | 11.5 |
| 两类合并（各 6 轮） | `b81bf35` | 28.5% | 30/91/141.5 ms | 42.4/126.3/193.2/367.8 ms | 9.5 |

### 界面/交互回归（最终 R8 b81bf35）

- 展开态截图逐像素对比（`baseline-expanded.png` vs `final-b81-expanded.png`）：顶部封面区域（y=150..900）平均差 `0.0`、最大差 `0`；中部（y=900..1400）平均差 `0.042`、最大差 `28`（背景粒子/时间相关）。圆角裁剪与羽化由同一 path DstIn 完成，终态视觉一致。
- Orca 交互回归（最终 R8 包）：点击迷你播放器（`0.5, 0.81`）展开、系统返回收起、快速展开后立即返回仍在首页迷你态、固定手势上滑展开/下滑收起/再次上滑、展开态播放后切换下一曲（进度重置为 0:00 且封面正常渲染）均正常；`logcat` 无 `FATAL EXCEPTION` / `ANR`。迷你播放器截图见 `final-b81-mini.png`。
- 相关单测（b81bf35 源码）：`PlayerLayoutGeometryTest` 13/13、`PlayerExpansionMotionTest` 13/13，共 26 项 0 失败。

### 交付 APK（b81bf35，R8 非 debuggable Craft）

- 路径：`/Users/Zhuanz/Documents/ChatGPT/产品线/clio/冷启动开合播放页掉帧修复/Clio-craft-b81bf35-path-mask.apk`
- 大小：13,740,135 bytes
- SHA-256：`1b47ac119f90cd8cb0cb52ebf47f4f2641899d44557309e3ea123569faedc059`
- 版本：`1.0.39 Clio-craft`（versionCode `1010081`）
- dex：1 个 `classes.dex`（10,256,592 bytes，stored）
- 签名：V2 Android Debug 证书，SHA-256 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`
- `AndroidManifest.xml` 中 `debuggable` 属性计数：0（不可调试）
- 校验文件：`SHA-256-b81bf35.txt`、`证书核验-b81bf35.txt`

### 本轮未验证/残留

- 仍只在 Orca 模拟器 `clio_plk110` 验证，未在真机复验“长时间未打开 → 冷启动立刻上滑”；真实设备/GPU 驱动未测。
- 首帧主线程 recomposition（约 15–26 ms）与 RenderThread `shader_compile`/`cache_miss`（多帧 4–17 ms）仍是冷启动展开首帧的残留抖动来源，本次最小修复只消除羽化层每帧 Cover 整图上传，不承诺首帧完全无掉帧。
- 交错 A/B 期间宿主机 loadavg 13.8–31.6，单轮 gfxinfo 波动大；以确定性 atrace（Cover 上传 1→0 次/帧）和交错中位数共同作为结论依据。
- 横屏/旋转未复验（模拟器 `orca rotate landscape` 未实际切换方向）；桌面小组件路径未改动；完整单测套件未重跑。

---

以下为 7291182 / 06044cf 历史记录。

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
