# perf-p1-1039 复现证据

采样设备为 Orca 模拟器 `clio_plk110`（`emulator-5554`，Android 17/API 37，1272×2772）。通过 `orca emulator attach clio_plk110 --json` 连接，未使用 `--focus`，手势全部由 `orca emulator gesture` 注入。对照安装包是工作区已有的 06044cf 构建产物 [app-craft.apk](app/build/outputs/apk/craft/app-craft.apk)，SHA-256 为 `8d10b6cc53b511d8bff0ecc6ac5c058a80b5a2faa7fa170c0619a140a777b736`，版本 `1.0.39 Clio-craft`。

固定上滑数据为 17 点，起点 `(0.50, 0.82)`，终点 `(0.50, 0.18)`，中间每点纵向移动 `0.04`。统计来自 `dumpsys gfxinfo btm.m.auraplayer.craft framestats`，`p99` 是 Android gfxinfo 桶值，`complete_ms` 为 `FrameCompleted - IntendedVsync`。

## 对照结果

| 条件 | 轮次 | 总帧 | Janky | p50/p90/p95/p99 | Slow UI | Slow bitmap | Slow issue draw |
| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: |
| 进程重启，启动后首页稳定约 1 s 再上滑 | 1 | 59 | 19 (32.2%) | 36/121/133/250 ms | 13 | 10 | 19 |
| 进程重启，启动后首页稳定约 1 s 再上滑 | 2 | 61 | 26 (42.6%) | 53/101/121/150 ms | 20 | 10 | 26 |
| 进程重启，启动后首页稳定约 1 s 再上滑 | 3 | 60 | 22 (36.7%) | 29/125/150/250 ms | 15 | 11 | 22 |
| 同进程熄屏 0.8 s、亮屏后立即上滑 | 1 | 65 | 24 (36.9%) | 31/81/117/200 ms | 17 | 9 | 24 |
| 已展开后收起 | 1 | 62 | 23 (37.1%) | 32/81/81/97 ms | 14 | 12 | 22 |
| 已收起后再次展开 | 1 | 74 | 21 (28.4%) | 34/69/85/121 ms | 15 | 6 | 21 |

熄屏/亮屏只模拟短暂停留与系统回收路径，不能代表真实长时间闲置或系统回收。长时间闲置未在此次环境中验证。

## 一次逐帧摘录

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

交互回归通过 Orca 输入验证。点击迷你播放器进入播放页，系统返回收起播放页，再次返回才回到启动器。固定手势收起与再次展开均命中，未观察到崩溃或状态卡死。

## 修复状态

`f79035d` 在播放器生命周期暂停时释放隐藏背景预热树，恢复到前台后按现有一帧策略重新预热，覆盖进程存活但系统可能回收 GPU 纹理与 shader 缓存的路径。当前终端没有 JDK，无法构建候选 APK、安装候选包或给出修复后帧数据，候选包签名、R8 与不可调试属性仍待具备构建环境后验证。
