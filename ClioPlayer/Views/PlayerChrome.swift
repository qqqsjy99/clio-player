import CoreGraphics
import SwiftUI
import UIKit

/// 播放页顶部 chrome 状态：由播放页按当前封面亮度写入，宿主据此切换状态栏明暗。
/// 与形变进度完全解耦，只在「打开播放页 / 切歌 / 进出歌词」时变化，不会参与逐帧动画。
final class PlayerChromeModel: ObservableObject {
    /// `.dark` = 浅色状态栏文字（深色封面）；`.light` = 深色状态栏文字（浅色封面）。
    @Published var statusBarScheme: ColorScheme = .dark
    /// 当前曲目封面是否为浅色。由宿主在切歌时提前分析好，打开播放页时无需再等异步结果。
    @Published var coverIsLight: Bool = false
}

/// 封面亮度分析：把封面缩略图绘制到 8×8 位图，只统计顶部区域的平均相对亮度，
/// 用来决定状态栏文字与顶部按钮前景色。结果只依赖图片内容，与主题模式无关。
enum CoverTone {
    static func isLight(urlString: String) async -> Bool? {
        guard !urlString.isEmpty else { return nil }
        if let cached = ClioImageCache.shared.image(for: urlString, tier: .thumb) {
            return isLight(image: cached)
        }
        guard let loaded = await ClioImageCache.shared.load(urlString, tier: .thumb) else {
            return nil
        }
        return isLight(image: loaded)
    }

    static func isLight(image: UIImage) -> Bool? {
        guard let cgImage = image.cgImage else { return nil }
        let side = 8
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        guard let context = CGContext(
            data: &pixels,
            width: side,
            height: side,
            bitsPerComponent: 8,
            bytesPerRow: side * 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }
        context.interpolationQuality = .medium
        context.draw(cgImage, in: CGRect(x: 0, y: 0, width: side, height: side))

        // 状态栏 / 顶部按钮位于封面上缘，只采样顶部 3 行（约 37.5%）更贴近真实观感。
        let sampleRows = max(1, Int(Double(side) * 0.375))
        var luminanceSum = 0.0
        var count = 0
        for row in 0..<sampleRows {
            for column in 0..<side {
                let index = (row * side + column) * 4
                let r = Double(pixels[index]) / 255.0
                let g = Double(pixels[index + 1]) / 255.0
                let b = Double(pixels[index + 2]) / 255.0
                luminanceSum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                count += 1
            }
        }
        guard count > 0 else { return nil }
        return (luminanceSum / Double(count)) > 0.60
    }
}
