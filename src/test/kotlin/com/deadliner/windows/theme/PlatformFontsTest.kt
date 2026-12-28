package com.deadliner.windows.theme

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.Bitmap
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 随应用打包的 Nunito（[WindowsFonts.rounded]，A19 b）。字体是 classpath 资源，所以在 Mac 上也能测。 */
class PlatformFontsTest {
    private fun resource(path: String): ByteArray =
        assertNotNull(javaClass.classLoader.getResourceAsStream(path), path).use { it.readBytes() }

    /** 字体是预期的那个文件；OFL 许可文本在同一个目录里随应用分发。 */
    @Test
    fun fontAndLicenceAreOnTheClasspath() {
        val sha = MessageDigest.getInstance("SHA-256").digest(resource("fonts/Nunito-wght.ttf")).joinToString("") { "%02x".format(it) }
        assertEquals("bb55a5ca5c2042335b3991af27c4d0705d0ef41cac6164ac737fd8f2a1e85207", sha)
        val licence = resource("fonts/OFL-Nunito.txt").decodeToString()
        assertTrue(licence.startsWith("Copyright 2014 The Nunito Project Authors"), licence.take(80))
        assertTrue("SIL OPEN FONT LICENSE Version 1.1" in licence)
    }

    /** 有墨的像素数，以及最右边有墨的列。 */
    private fun ink(text: String, family: FontFamily, weight: FontWeight, features: String? = null): Pair<Int, Int> {
        val scene = ImageComposeScene(700, 120, Density(2f)) {
            BasicText(text, style = TextStyle(fontFamily = family, fontWeight = weight, fontSize = 24.sp, color = Color.Black, fontFeatureSettings = features))
        }
        try {
            scene.render().use { image -> Bitmap.makeFromImage(image) }.use { bitmap ->
                var count = 0
                var right = -1
                for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) {
                    if ((bitmap.getColor(x, y) ushr 24) > 128) {
                        count++
                        right = x
                    }
                }
                return count to right
            }
        } finally {
            scene.close()
        }
    }

    /** 同一个 FontFamily 里四种字重取到不同的 wght：越粗墨越多。 */
    @Test
    fun eachWeightUsesItsOwnVariation() {
        val inks = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
            .map { ink("1234567890", WindowsFonts.rounded, it).first }
        assertEquals(inks.sorted().distinct(), inks, "ink grows with weight: $inks")
        assertTrue(inks.last() > inks.first() * 1.2, "$inks")
    }

    /** 用的是 Nunito，不是悄悄回退到了正文字体。 */
    @Test
    fun roundedIsNotTheBodyFont() {
        assertTrue(ink("1234567890", WindowsFonts.rounded, FontWeight.Bold) != ink("1234567890", FontFamily.Default, FontWeight.Bold))
    }

    /** 计时数字用等宽数字（`tnum`）：各数字占同样的宽度。 */
    @Test
    fun digitsAreTabular() {
        // 后面跟同一个字母，看它的位置。
        val ends = (0..9).map { d -> ink("$d$d$d$d$d|", WindowsFonts.rounded, FontWeight.SemiBold, "tnum").second }
        assertTrue(ends.all { abs(it - ends[0]) <= 1 }, "$ends")
    }

    /** Nunito 没有汉字：由系统字体回退，画得出来，不是方框（方框各字相同）。 */
    @Test
    fun chineseFallsBackToASystemFont() {
        val shapes = listOf("专", "一", "囊").map { ink(it, WindowsFonts.rounded, FontWeight.Bold).first }
        assertEquals(3, shapes.distinct().size, "$shapes")
        assertTrue(shapes.all { it > 0 }, "$shapes")
    }
}
