package btm.m.auraplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * 校验手机版「方案 C · 极简几何」图标资源尺寸、Adaptive 108dp→72dp 比例、
 * 通道纯净度以及车机版资源隔离的单元测试。
 */
class PhoneBrandIconAssetsTest {

    private fun resolveAppDir(): File {
        val direct = File("src/phone/res")
        if (direct.isDirectory) return File(".")
        val fromRoot = File("app/src/phone/res")
        if (fromRoot.isDirectory) return File("app")
        error("无法定位 app/src/phone/res 目录，当前工作目录: ${File(".").absolutePath}")
    }

    private fun phoneRes(relativePath: String): File =
        File(resolveAppDir(), "src/phone/res/$relativePath").also {
            assertTrue("缺少手机版图标资源: ${it.path}", it.isFile)
        }

    private fun mainRes(relativePath: String): File =
        File(resolveAppDir(), "src/main/res/$relativePath").also {
            assertTrue("缺少基础图标资源: ${it.path}", it.isFile)
        }

    private fun readPng(file: File): BufferedImage =
        requireNotNull(ImageIO.read(file)) { "无法读取 PNG: ${file.path}" }

    private data class BBox(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
        val centerX: Double get() = (minX + maxX) / 2.0
        val centerY: Double get() = (minY + maxY) / 2.0
    }

    private fun findBBox(image: BufferedImage, predicate: (r: Int, g: Int, b: Int, a: Int) -> Boolean): BBox {
        var minX = image.width
        var minY = image.height
        var maxX = -1
        var maxY = -1
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val argb = image.getRGB(x, y)
                val a = (argb ushr 24) and 0xFF
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                if (predicate(r, g, b, a)) {
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        assertTrue("未找到满足条件的像素区域", maxX >= minX && maxY >= minY)
        return BBox(minX, minY, maxX, maxY)
    }

    private fun assertTransparentCorners(image: BufferedImage, name: String) {
        val corners = listOf(
            0 to 0,
            image.width - 1 to 0,
            0 to image.height - 1,
            image.width - 1 to image.height - 1,
        )
        corners.forEach { (x, y) ->
            val alpha = (image.getRGB(x, y) ushr 24) and 0xFF
            assertEquals("$name 角落 ($x,$y) 应为完全透明", 0, alpha)
        }
    }

    @Test
    fun adaptiveForegroundMatchesGoldenRatioAndCleanliness() {
        val fg = readPng(phoneRes("drawable-xxxhdpi/ic_clio_foreground.png"))
        assertEquals(432, fg.width)
        assertEquals(432, fg.height)
        assertTransparentCorners(fg, "ic_clio_foreground")

        val bbox = findBBox(fg) { _, _, _, a -> a > 16 }
        val widthRatio108 = bbox.width.toDouble() / fg.width
        val widthRatio72 = bbox.width.toDouble() / (fg.width * (72.0 / 108.0))
        assertTrue("Adaptive 前景在 108dp 画布下宽占比需在 43.5%–44.5%，实际=${widthRatio108 * 100}%", widthRatio108 in 0.435..0.445)
        assertTrue("Adaptive 前景经 72dp 裁切后宽占比需在 65%–67%，实际=${widthRatio72 * 100}%", widthRatio72 in 0.65..0.67)
        assertTrue("Adaptive 前景需水平居中", abs(bbox.centerX - (fg.width - 1) / 2.0) <= 2.0)
        assertTrue("Adaptive 前景需垂直光学居中", abs(bbox.centerY - (fg.height - 1) / 2.0) <= 3.0)

        // 确认无彩色 JPEG 杂点（通道最大差值 <= 6）
        for (y in 0 until fg.height) {
            for (x in 0 until fg.width) {
                val argb = fg.getRGB(x, y)
                val a = (argb ushr 24) and 0xFF
                if (a > 16) {
                    val r = (argb ushr 16) and 0xFF
                    val g = (argb ushr 8) and 0xFF
                    val b = argb and 0xFF
                    val spread = maxOf(r, g, b) - minOf(r, g, b)
                    assertTrue("前景像素 ($x,$y) 存在彩色杂点 spread=$spread", spread <= 6)
                }
            }
        }
    }

    @Test
    fun adaptiveBackgroundIsSeamlessPureOffWhite() {
        val bg = readPng(phoneRes("drawable-xxxhdpi/ic_clio_background.png"))
        assertEquals(432, bg.width)
        assertEquals(432, bg.height)

        val expected = (0xFF shl 24) or (251 shl 16) or (251 shl 8) or 251 // #FBFBFB
        val sampleCoords = listOf(0, 64, 216, 368, 431)
        for (y in sampleCoords) {
            for (x in sampleCoords) {
                assertEquals("背景 ($x,$y) 必须为纯净 #FBFBFB 无灰边无渐变", expected, bg.getRGB(x, y))
            }
        }
    }

    @Test
    fun adaptiveMonochromeMatchesForegroundGeometryAndPureWhiteMask() {
        val fg = readPng(phoneRes("drawable-xxxhdpi/ic_clio_foreground.png"))
        val mono = readPng(phoneRes("drawable-xxxhdpi/ic_clio_monochrome.png"))
        assertEquals(432, mono.width)
        assertEquals(432, mono.height)
        assertTransparentCorners(mono, "ic_clio_monochrome")

        val fgBox = findBBox(fg) { _, _, _, a -> a > 16 }
        val monoBox = findBBox(mono) { _, _, _, a -> a > 16 }
        val monoRatio = monoBox.width.toDouble() / mono.width
        assertTrue("单色图标宽占比需在 43.5%–44.5%，实际=${monoRatio * 100}%", monoRatio in 0.435..0.445)
        assertTrue("单色图标需与前景几何对齐", abs(monoBox.width - fgBox.width) <= 2)
        assertTrue("单色图标中心需与前景对齐", abs(monoBox.centerX - fgBox.centerX) <= 1.5)

        for (y in 0 until mono.height) {
            for (x in 0 until mono.width) {
                val argb = mono.getRGB(x, y)
                val a = (argb ushr 24) and 0xFF
                if (a > 0) {
                    val r = (argb ushr 16) and 0xFF
                    val g = (argb ushr 8) and 0xFF
                    val b = argb and 0xFF
                    assertEquals("单色图标非透明像素必须为纯白 R", 255, r)
                    assertEquals("单色图标非透明像素必须为纯白 G", 255, g)
                    assertEquals("单色图标非透明像素必须为纯白 B", 255, b)
                }
            }
        }
    }

    @Test
    fun notificationSmallIconIsCrispWhiteSilhouette() {
        val notif = readPng(phoneRes("drawable-xxxhdpi/ic_clio.png"))
        assertEquals(96, notif.width)
        assertEquals(96, notif.height)
        assertTransparentCorners(notif, "ic_clio")

        val box = findBBox(notif) { _, _, _, a -> a > 16 }
        val ratio = box.width.toDouble() / notif.width
        assertTrue("通知栏小图标主体宽占比需合理(75%–88%)，实际=${ratio * 100}%", ratio in 0.75..0.88)
        assertTrue("通知栏小图标需水平居中", abs(box.centerX - (notif.width - 1) / 2.0) <= 1.5)
    }

    @Test
    fun inAppBrandLogoAndLegacyMipmapsMatchOneToOneContainerRatio() {
        val logo = readPng(phoneRes("drawable-nodpi/ic_clio_logo.png"))
        assertEquals(768, logo.width)
        assertEquals(768, logo.height)
        assertTransparentCorners(logo, "ic_clio_logo")

        val darkBox = findBBox(logo) { r, g, b, a -> a > 128 && (0.299 * r + 0.587 * g + 0.114 * b) < 160.0 }
        val ratio = darkBox.width.toDouble() / logo.width
        assertTrue("关于页品牌 Logo 黑胶主体宽占比需在 65%–66.5%，实际=${ratio * 100}%", ratio in 0.65..0.665)
        assertTrue("关于页品牌 Logo 需水平居中", abs(darkBox.centerX - (logo.width - 1) / 2.0) <= 2.0)

        // 检查传统 mipmap 各密度尺寸与比例
        val densities = listOf(
            "mdpi" to 48,
            "hdpi" to 72,
            "xhdpi" to 96,
            "xxhdpi" to 144,
            "xxxhdpi" to 192,
        )
        densities.forEach { (density, size) ->
            listOf("ic_launcher.png", "ic_launcher_round.png").forEach { fileName ->
                val bmp = readPng(phoneRes("mipmap-$density/$fileName"))
                assertEquals("mipmap-$density/$fileName 宽度不符", size, bmp.width)
                assertEquals("mipmap-$density/$fileName 高度不符", size, bmp.height)
                assertTransparentCorners(bmp, "mipmap-$density/$fileName")
                val box = findBBox(bmp) { r, g, b, a -> a > 128 && (0.299 * r + 0.587 * g + 0.114 * b) < 160.0 }
                val r = box.width.toDouble() / bmp.width
                assertTrue("mipmap-$density/$fileName 黑胶宽占比异常=${r * 100}%", r in 0.63..0.68)
            }
        }
    }

    @Test
    fun carEditionMainIconAssetsRemainUntouched() {
        val phoneFg = phoneRes("drawable-xxxhdpi/ic_clio_foreground.png").readBytes()
        val mainFg = mainRes("drawable-xxxhdpi/ic_clio_foreground.png").readBytes()
        assertFalse("手机版新图标应放在 src/phone/res 中，不覆盖供车机版共用的 src/main/res 图标", phoneFg.contentEquals(mainFg))
    }
}
