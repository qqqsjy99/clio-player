# 播放底栏收回圆角证据

提交为 `4892d5f`，修复共享 `Cover` 层的圆角裁剪。feather 过渡使用 `DstIn` 路径时，路径外的像素不会被绘制覆盖，因此它不能单独承担裁剪职责。现在内层 artwork 容器始终使用当前 morph 的 `RoundedCornerShape`，收回、展开和取消手势每一帧都经过同一个裁剪层，未加入延迟遮罩。

## 实测范围

测试设备为 `clio_plk110`，通过 `orca emulator attach` 操作，未聚焦设备窗口，保留已有应用数据。

- 手机 craft 版本 `1.0.39 Clio-craft`
- 车机版本 `1.0.40 Clio-car`
- 手机收回逐帧截图为 `phone-collapse-live-00.png` 至 `phone-collapse-live-19.png`，汇总为 `phone-collapse-live-grid.jpg`
- 手机展开逐帧截图为 `phone-expand-live-00.png` 至 `phone-expand-live-19.png`，汇总为 `phone-expand-live-grid.jpg`
- 手机短滑取消为 `phone-short-cancel2-00.png` 至 `phone-short-cancel2-19.png`，汇总为 `phone-short-cancel2-grid.jpg`
- 最终非 debuggable craft APK 安装后再次完成收回和展开，逐帧文件为 `craft-final-collapse-00.png` 至 `craft-final-collapse-15.png` 与 `craft-final-expand-00.png` 至 `craft-final-expand-15.png`
- 手机冷启动截图为 `phone-cold-0p2.png` 和 `phone-cold-2s.png`，冷启动后首次展开为 `phone-cold-expand-live-00.png` 至 `phone-cold-expand-live-19.png`
- 车机收回逐帧截图为 `car-collapse-live-00.png` 至 `car-collapse-live-19.png`，汇总为 `car-collapse-live-grid.jpg`
- 车机冷启动截图为 `car-cold-0p2.png` 和 `car-cold-2s.png`，冷启动后首次展开为 `car-cold-expand-live-00.png` 至 `car-cold-expand-live-19.png`

手机和车机逐帧中封面四角均保持圆角，车机左侧沉浸式封面仍是完整方形面板，没有恢复手机版的全屏图层。短滑取消回到展开态，快滑收回回到迷你条。

## 构建产物

两个 APK 均为 R8、V2 签名并使用同一证书。证书 SHA-256 为 `052e2150d4afa968c2f9d33fa95c0a27b5581acb9dbd0aabb62423e1beb032ea`。

- 手机 APK `/Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/ClioPlayer-1.0.39-craft-4892d5f.apk`
  - SHA-256 `19aaf43bd8b237d78521804ab20cd1b59da6ff8bd2206c380d49685ca1ae2940`
  - 大小 51,751,527 字节
  - `debuggable=false`
  - `assets/preset` 和 `assets/car-source` 均为空
- 车机 APK `/Users/Zhuanz/Documents/ChatGPT/产品线/clio/车机版/ClioPlayer-1.0.40-car-4892d5f.apk`
  - SHA-256 `0011b4bd6edcd5676a304fa70e51b4090d2cef4912a837634937a9fa6283aaf9`
  - 大小 6,898,352 字节
  - `debuggable=false`
  - `assets/preset` 为空，`assets/car-source/lx-source.js` 仅来自构建时临时注入

构建结束后工作区没有残留 `car-source` 或 `lx-source.js` 文件。设备 logcat 没有 `FATAL EXCEPTION`、`ANR in`、`am_anr` 或 `AndroidRuntime` 记录。

未覆盖实体车机、实体手机、不同系统字体缩放和外接音频输出。当前逐帧结果来自单台 `clio_plk110` 模拟器。
