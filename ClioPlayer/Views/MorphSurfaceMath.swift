import CoreGraphics

/// 单一形变表面共用的插值 / 缓动工具。

func clioClamp01(_ value: CGFloat) -> CGFloat {
    max(0, min(1, value))
}

func clioLerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat {
    a + (b - a) * t
}

func clioLerpRect(_ a: CGRect, _ b: CGRect, _ t: CGFloat) -> CGRect {
    CGRect(
        x: clioLerp(a.minX, b.minX, t),
        y: clioLerp(a.minY, b.minY, t),
        width: clioLerp(a.width, b.width, t),
        height: clioLerp(a.height, b.height, t)
    )
}

func clioSmoothstep(_ edge0: CGFloat, _ edge1: CGFloat, _ x: CGFloat) -> CGFloat {
    guard edge1 > edge0 else { return x >= edge1 ? 1 : 0 }
    let t = clioClamp01((x - edge0) / (edge1 - edge0))
    return t * t * (3 - 2 * t)
}

/// 卡片圆角：前半程保持迷你条的圆角，后半程用 smoothstep 平滑收敛到 0。
/// 刻意不在最后一帧 snap 成直角——末端导数为 0，到位时不会「啪」地变硬。
func clioCardCornerRadius(mini: CGFloat, progress: CGFloat) -> CGFloat {
    let p = clioClamp01(progress)
    return max(0, mini) * (1 - clioSmoothstep(0.45, 0.96, p))
}

/// 封面圆角：从迷你条小圆角平滑插值到全屏圆角（Apple Music 风格卡片圆角，不收成 0 直角）。
func clioCoverCornerRadius(mini: CGFloat, resting: CGFloat, progress: CGFloat) -> CGFloat {
    let p = clioClamp01(progress)
    return clioLerp(max(0, mini), max(0, resting), clioSmoothstep(0.12, 0.88, p))
}

/// 全屏内容分段淡入：progress < 0.34 时完全不显示（迷你条内容接管），
/// 0.34 → 0.55 之间淡入。对齐 Android 的 showMiniControls 阈值。
func clioSurfaceContentAlpha(_ p: CGFloat) -> CGFloat {
    if p < 0.34 { return 0 }
    return clioClamp01((p - 0.34) / 0.21)
}
