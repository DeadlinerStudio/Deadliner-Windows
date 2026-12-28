package com.deadliner.windows.theme

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.FontMgr
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 审查修复（screenshots/2）：字体链真的取到第一个装了的字体。
 *
 * Compose Desktop 的 `FontFamily(SystemFont(a), SystemFont(b))` 不会在 a 没装时改用 b：找不到的名字由 Skia 换成默认字体
 * （Mac 上是 Helvetica），按字重匹配时排在前面，b 永远用不上。所以 Mac 替身原来的 `"New York"`、`"SF Mono"` 都画成了
 * Helvetica（分享卡片的杂志、票据风格），Windows 上没装 Cascadia Mono 时等宽也落不到 Consolas。
 *
 * 量法：20sp 下 10 个 i 与 10 个 M 的宽度。等宽字体两者相等；比例字体 i 窄得多。
 */
class PlatformFontChainTest {
    /** (10×i 宽, 10×M 宽)。 */
    @OptIn(ExperimentalTextApi::class)
    private fun widths(family: FontFamily, weight: FontWeight = FontWeight.Normal, style: FontStyle = FontStyle.Normal): Pair<Int, Int> {
        var result = 0 to 0
        val scene = ImageComposeScene(400, 100, Density(1f)) {
            val measurer = rememberTextMeasurer()
            val textStyle = TextStyle(fontFamily = family, fontSize = 20.sp, fontWeight = weight, fontStyle = style)
            result = measurer.measure("iiiiiiiiii", textStyle).size.width to measurer.measure("MMMMMMMMMM", textStyle).size.width
            BasicText("")
        }
        try {
            scene.render().close()
        } finally {
            scene.close()
        }
        return result
    }

    private fun assertMonospaced(family: FontFamily, label: String) {
        for (weight in listOf(FontWeight.Normal, FontWeight.SemiBold, FontWeight.Bold)) {
            val (i, m) = widths(family, weight)
            assertTrue(abs(i - m) <= 1, "$label ($weight) is not monospaced: 10×i=$i, 10×M=$m")
        }
    }

    /** 名字解析不到时 Skia 给的默认字体（比例字体）。 */
    @OptIn(ExperimentalTextApi::class)
    private val unresolved = FontFamily(SystemFont("Deadliner No Such Font", FontWeight.Normal))

    /** Mac 替身的等宽是 SF Mono（Mac `.monospaced`，票据风格、关于页的 Core 版本号）。 */
    @Test
    fun macStandInMonoIsMonospaced() {
        assertMonospaced(MacDevFonts.mono, "MacDevFonts.mono")
    }

    /** Mac 替身的衬线是 New York（Mac `.serif`，杂志风格、「衬线字体」设置）：既不是正文，也不是解析失败时的默认字体。 */
    @Test
    fun macStandInSerifIsARealSerif() {
        val serif = widths(MacDevFonts.serif)
        assertNotEquals(widths(MacDevFonts.sans), serif, "serif must differ from sans")
        assertNotEquals(widths(unresolved), serif, "serif must not be the unresolved default")
        assertNotEquals(widths(unresolved, style = FontStyle.Italic), widths(MacDevFonts.serif, style = FontStyle.Italic), "serif italic")
    }

    /**
     * Windows 的等宽链「Cascadia Mono → Consolas」（汇总 C17）：链里的字体一个都没装时（比如这台 Mac）也要落到系统的等宽字体，
     * 不能变成比例字体。Windows 10 没有 Windows Terminal 时没有 Cascadia Mono，要用 Consolas（Windows 验证）。
     */
    @Test
    fun windowsMonoChainStaysMonospaced() {
        assertMonospaced(WindowsFonts.mono, "WindowsFonts.mono")
    }

    /** 各链按已装字体取第一个：Windows 11、没装 Windows Terminal 的 Windows 10、什么都没有。 */
    @Test
    fun windowsChainsPickTheFirstInstalledFamily() {
        val windows11 = setOf("Segoe UI Variable Text", "Segoe UI", "Microsoft YaHei UI", "Georgia", "Cascadia Mono", "Consolas")
        assertEquals(WindowsFonts.Choices("Segoe UI Variable Text", "Georgia", "Cascadia Mono"), WindowsFonts.choices { it in windows11 })
        val windows10 = setOf("Segoe UI", "Microsoft YaHei UI", "Georgia", "Consolas")
        assertEquals(WindowsFonts.Choices("Segoe UI", "Georgia", "Consolas"), WindowsFonts.choices { it in windows10 })
        assertEquals(WindowsFonts.Choices(null, null, null), WindowsFonts.choices { false })
    }

    /**
     * 用这台机器上真实的字体走一遍（Skia 的判断与 Windows 上 DirectWrite 是同一个接口）：第一个名字没装时取第二个（Menlo，等宽）。
     * 对照：直接把两个名字放进同一个 FontFamily，Compose 画出来的是默认的比例字体（原来的写法）。
     */
    @OptIn(ExperimentalTextApi::class)
    @Test
    fun chainFallsBackToTheSecondNameWhenTheFirstIsMissing() {
        val missing = "Deadliner No Such Font"
        assertFalse(FontChain.isInstalled(missing))
        if (!FontChain.isInstalled("Menlo")) return // 只在带 Menlo 的 macOS 上有意义
        assertEquals("Menlo", FontChain.firstInstalled(listOf(missing, "Menlo")))
        assertMonospaced(FontChain.family(listOf(missing, "Menlo"), FontFamily.Serif), "chain(missing, Menlo)")
        val stacked = FontFamily(SystemFont(missing, FontWeight.Normal), SystemFont("Menlo", FontWeight.Normal))
        val (i, m) = widths(stacked)
        assertTrue(m > i * 2, "Compose does not fall back inside one FontFamily: 10×i=$i, 10×M=$m")
        // 一个都没装：用给的通用字体族。
        assertEquals(FontFamily.Monospace, FontChain.family(listOf(missing), FontFamily.Monospace))
    }

    /**
     * 复检 g4：向 CoreText 按 Light 要一次 New York、按 Thin 要一次 SF Mono 之后，同一 JVM 里这两个设计名就匹配不到了，
     * 衬线、等宽的所有字重都画成 Helvetica。替身不再登记这两种字重（Compose 按就近取 Regular），先按细字重量一遍，之后照样是衬线和等宽。
     */
    @Test
    fun thinAndLightRequestsKeepTheMacSerifAndMono() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Mac")) return
        val serif = widths(MacDevFonts.serif)
        val mono = widths(MacDevFonts.mono)
        for (weight in listOf(FontWeight.Thin, FontWeight.ExtraLight, FontWeight.Light)) {
            assertEquals(serif, widths(MacDevFonts.serif, weight), "serif $weight uses Regular")
            widths(MacDevFonts.serif, weight, FontStyle.Italic)
            assertEquals(mono, widths(MacDevFonts.mono, weight), "mono $weight uses Regular")
        }
        assertEquals(serif, widths(MacDevFonts.serif), "serif after thin requests")
        assertNotEquals(widths(unresolved), widths(MacDevFonts.serif), "serif must not fall back to the default font")
        assertMonospaced(MacDevFonts.mono, "MacDevFonts.mono after thin requests")
        assertTrue(FontChain.isInstalled(".AppleSystemUIFontSerif") && FontChain.isInstalled(".AppleSystemUIFontMonospaced"))
    }

    /** Mac 替身的衬线、等宽在 CoreText 里真的是 New York、SF Mono（参考图用的字体）。 */
    @OptIn(ExperimentalTextApi::class)
    @Test
    fun macStandInUsesNewYorkAndSfMono() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Mac")) return
        fun names(family: FontFamily): List<String> {
            val identity = (family as androidx.compose.ui.text.font.FontListFontFamily).fonts
                .filterIsInstance<SystemFont>().map { it.identity }.distinct().single()
            val typeface = assertNotNull(FontMgr.default.matchFamilyStyle(identity, org.jetbrains.skia.FontStyle.NORMAL), identity)
            return try { typeface.familyNames.map { it.name } + typeface.familyName } finally { typeface.close() }
        }
        assertTrue(".New York" in names(MacDevFonts.serif), "${names(MacDevFonts.serif)}")
        assertTrue(names(MacDevFonts.mono).any { "SF" in it && "Mono" in it }, "${names(MacDevFonts.mono)}")
    }
}
