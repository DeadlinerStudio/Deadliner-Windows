package com.deadliner.windows.ui.components

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import org.jetbrains.skia.EncodedImageFormat
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 没有头像图时的主色渐变（Mac `t.primary.gradient`）与参考图 `sidebar-{light,dark}` 一致。
 *
 * 期望值是参考图侧栏头像（68px）换算到 sRGB（按图片自带的「Display」色彩配置，相对比色）后，在首字两侧的列上逐行量得的颜色，
 * t = 行 / 67。修复前按原始像素拟合的渐变偏淡：浅色顶部约 (80,158,247)，底部约 (60,135,247)。
 */
class ProfileAvatarGradientTest {
    private data class Rgb(val r: Int, val g: Int, val b: Int)

    private val mac = mapOf(
        false to listOf(0.13 to Rgb(39, 161, 255), 0.31 to Rgb(29, 153, 255), 0.49 to Rgb(16, 146, 255), 0.85 to Rgb(0, 136, 255)),
        true to listOf(0.13 to Rgb(38, 169, 255), 0.31 to Rgb(29, 161, 255), 0.49 to Rgb(18, 154, 255), 0.85 to Rgb(2, 145, 255)),
    )

    private fun avatar(dark: Boolean): BufferedImage {
        val scene = ImageComposeScene(68, 68, Density(2f)) {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) { ProfileAvatar("Deadliner", 34.dp) }
        }
        try {
            scene.render().close()
            return scene.render().use { frame ->
                requireNotNull(frame.encodeToData(EncodedImageFormat.PNG)).use { data -> ImageIO.read(ByteArrayInputStream(data.bytes)) }
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun gradientMatchesTheColourManagedReference() {
        for ((dark, rows) in mac) {
            val image = avatar(dark)
            for ((t, expected) in rows) {
                val y = (t * 67).roundToInt()
                // 首字「D」大约占 x = 23…45；取它左边的 16…18 列（渐变只沿竖向变化）。
                val samples = (16..18).map { image.getRGB(it, y) }
                val actual = Rgb(samples.map { it shr 16 and 0xFF }.average().roundToInt(), samples.map { it shr 8 and 0xFF }.average().roundToInt(), samples.map { it and 0xFF }.average().roundToInt())
                val close = abs(actual.r - expected.r) <= 6 && abs(actual.g - expected.g) <= 6 && abs(actual.b - expected.b) <= 6
                assertTrue(close, "dark=$dark t=$t: Windows $actual, Mac $expected")
            }
        }
    }
}
