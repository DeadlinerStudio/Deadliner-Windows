package com.deadliner.windows.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.SystemFont
import org.jetbrains.skia.FontMgr

/**
 * 字体放在接口后面：
 * - Windows：正文 Segoe UI Variable + Microsoft YaHei UI，衬线 Georgia（中文由系统回退，见 [WindowsFonts.serif]），等宽 Cascadia Mono，
 *   圆体用随应用打包的 Nunito（给数字和英文用，中文由系统回退，见 [WindowsFonts.rounded]）。
 * - Mac 上开发与离屏截图：用系统字体（拉丁 SF Pro、中文 PingFang SC；衬线 New York、等宽 SF Mono），与参考图一致。
 * 代码里不要直接写字体名，一律取 [LocalPlatformFonts]。
 *
 * 备选字体一律先用 [FontChain] 解析成一个装了的名字再建 FontFamily：Compose 不会在 `FontFamily(SystemFont(a), SystemFont(b))`
 * 的 a 缺失时改用 b（Skia 把找不到的名字换成默认字体，按字重匹配时排在前面，b 永远用不上；审查 screenshots/2）。
 */
interface PlatformFonts {
    /** 正文（Mac 的系统字体）。 */
    val sans: FontFamily

    /** 「衬线字体」设置打开后的正文（Mac `fontDesign(.serif)`）。 */
    val serif: FontFamily

    /** 等宽（Mac `fontDesign(.monospaced)`）。 */
    val mono: FontFamily

    /** 圆体（Mac `fontDesign(.rounded)`）。 */
    val rounded: FontFamily

    companion object {
        fun forOs(osName: String = System.getProperty("os.name").orEmpty()): PlatformFonts =
            if (osName.startsWith("Windows", ignoreCase = true)) WindowsFonts else MacDevFonts
    }
}

/**
 * Windows 字体（汇总 C17）。各链在第一次用到时按本机已装的字体取第一个（[FontChain]，DirectWrite）：
 * Segoe UI Variable 只有 Windows 11 自带，Windows 10 上取 Segoe UI；没装 Windows Terminal 的机器没有 Cascadia Mono，取 Consolas。
 * 一个都没有时用 Compose 的通用字体族。中文字形由 Skia 按字符回退（通常是 Microsoft YaHei UI）；同一 FontFamily 里的字体
 * 不参与逐字回退。回退效果要在 Windows 电脑上看（Windows 验证）。
 */
object WindowsFonts : PlatformFonts {
    /** 正文链：Windows 11 → Windows 10 → 中文 UI 字体。 */
    val SANS = listOf("Segoe UI Variable Text", "Segoe UI", "Microsoft YaHei UI")

    /** 衬线链（A19、C19）：拉丁用 Georgia，中文由系统回退。要让中文也用宋体，得按文字分段套 SpanStyle，记在汇总 C19。 */
    val SERIF = listOf("Georgia")

    /** 等宽链（C17）：Cascadia Mono → Consolas。 */
    val MONO = listOf("Cascadia Mono", "Consolas")

    /** 按 [isInstalled] 取各链第一个装了的名字（测试用假的已装列表模拟 Windows 10 / 11）；没有为 null。 */
    fun choices(isInstalled: (String) -> Boolean = FontChain::isInstalled): Choices =
        Choices(FontChain.firstInstalled(SANS, isInstalled), FontChain.firstInstalled(SERIF, isInstalled), FontChain.firstInstalled(MONO, isInstalled))

    /** 各链选中的字体名（诊断、测试用）。 */
    data class Choices(val sans: String?, val serif: String?, val mono: String?)

    private val chosen by lazy { choices() }

    override val sans by lazy { chosen.sans?.let { systemFamily(it) } ?: FontFamily.SansSerif }
    override val serif by lazy { chosen.serif?.let { systemFamily(it, italic = true) } ?: FontFamily.Serif }
    override val mono by lazy { chosen.mono?.let { systemFamily(it) } ?: FontFamily.Monospace }

    /**
     * Nunito（A19 b）：可变字体 `fonts/Nunito-wght.ttf`，各字重是同一个文件的不同 `wght` 取值。没有汉字，中文由系统回退（通常是微软雅黑）。
     * OFL 许可要求许可文本随字体分发：`fonts/OFL-Nunito.txt`，与字体一起打进应用的 jar。
     */
    override val rounded = FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
            Font(NUNITO, weight, FontStyle.Normal, FontVariation.Settings(FontVariation.weight(weight.weight)))
        },
    )

    /** 圆体的字体资源（classpath 路径）。 */
    private const val NUNITO = "fonts/Nunito-wght.ttf"
}

/**
 * Mac 开发替身：系统字体。Skia 在 macOS 上按 CoreText 匹配，`.AppleSystemUIFont` 即 SF Pro，中文字形回退到 PingFang SC，
 * 与参考图相同。衬线、等宽用系统界面字体的设计名（SwiftUI `.serif` / `.monospaced` 用的就是它们）：
 * `.AppleSystemUIFontSerif` 是 New York，`.AppleSystemUIFontMonospaced` 是 SF Mono。「New York」「SF Mono」这两个名字
 * 在 CoreText 里查不到，原先画成了 Helvetica（审查 screenshots/2）。
 */
object MacDevFonts : PlatformFonts {
    override val sans by lazy { FontChain.family(listOf(".AppleSystemUIFont", "Helvetica Neue"), FontFamily.SansSerif) }
    // 衬线、等宽不登记 Thin、Light：向 CoreText 按这两种字重要一次 New York（Light）或 SF Mono（Thin）之后，同一进程里
    // 这两个设计名就再也匹配不到，所有字重都画成 Helvetica（全面检查复检 g4）。不登记时 Compose 按就近取 Regular。
    override val serif by lazy {
        FontChain.family(listOf(".AppleSystemUIFontSerif", "Times New Roman"), FontFamily.Serif, italic = true, weights = REGULAR_AND_HEAVIER)
    }
    override val mono by lazy { FontChain.family(listOf(".AppleSystemUIFontMonospaced", "Menlo"), FontFamily.Monospace, weights = REGULAR_AND_HEAVIER) }
    override val rounded = systemFamily(".AppleSystemUIFontRounded", ".AppleSystemUIFont")
}

/**
 * 字体链：按顺序取第一个本机装了的字体族。用 Skia 的 `FontMgr.matchFamilyStyle` 判断（Windows 上是 DirectWrite，Mac 上是 CoreText），
 * 它对没装的名字返回 null，不像 Compose 加载 SystemFont 时那样换成默认字体。
 */
object FontChain {
    fun firstInstalled(names: List<String>, isInstalled: (String) -> Boolean = ::isInstalled): String? = names.firstOrNull(isInstalled)

    /** 链里第一个装了的字体（[weights] 各一项；[italic] 时另加斜体）；一个都没装时用 [generic]。 */
    fun family(
        names: List<String>,
        generic: FontFamily,
        italic: Boolean = false,
        weights: List<FontWeight> = ALL_WEIGHTS,
        isInstalled: (String) -> Boolean = ::isInstalled,
    ): FontFamily = firstInstalled(names, isInstalled)?.let { systemFamily(it, italic = italic, weights = weights) } ?: generic

    fun isInstalled(name: String): Boolean = try {
        val typeface = FontMgr.default.matchFamilyStyle(name, org.jetbrains.skia.FontStyle.NORMAL)
        typeface?.close()
        typeface != null
    } catch (e: Exception) {
        false
    } catch (e: LinkageError) {
        false // Skia 原生库不可用：当作没装，用通用字体族。
    }
}

val LocalPlatformFonts = staticCompositionLocalOf<PlatformFonts> { PlatformFonts.forOs() }

/**
 * 按名字取系统字体，各种字重各一项（同一 FontFamily 里按字重匹配，名字靠前的优先；后面的名字只在前面的缺这个字重 / 样式时才用，
 * 前面的名字没装时**不会**改用后面的，备选要先经 [FontChain] 解析）。Thin、Light 给 05 分享卡片的极简风格
 * （Mac `.system(size:weight: .thin / .light)`）；字体没有这么细的字重时由系统取最接近的。
 * [italic] 为 true 时另加同样字重的斜体（衬线：分享卡片的杂志风格）。
 */
@OptIn(ExperimentalTextApi::class)
private fun systemFamily(vararg names: String, italic: Boolean = false, weights: List<FontWeight> = ALL_WEIGHTS) = FontFamily(
    names.flatMap { name ->
        weights.map { SystemFont(name, it) } + if (italic) weights.map { SystemFont(name, it, FontStyle.Italic) } else emptyList()
    },
)

/** 系统字体登记的字重。 */
internal val ALL_WEIGHTS = listOf(FontWeight.Thin, FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/** 不含 Thin、Light（Mac 替身的衬线、等宽，见 [MacDevFonts]）。 */
internal val REGULAR_AND_HEAVIER = ALL_WEIGHTS.filter { it >= FontWeight.Normal }
