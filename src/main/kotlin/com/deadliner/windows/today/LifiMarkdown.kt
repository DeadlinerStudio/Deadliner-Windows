package com.deadliner.windows.today

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import com.deadliner.windows.core.trimSwiftSpaces
import java.net.IDN
import java.net.URI
import java.util.Locale

/**
 * Lifi 回复里常见的 Markdown（Mac `LifiMarkdown`，`Features/Today/TodayExtras.swift:763-782`）：
 * 行内样式（粗体、斜体、代码、删除线、链接）照常显示，标题改成粗体，列表符号改成「•」，换行保留。
 *
 * Mac 先逐行简化（[simplify]），再交给 `AttributedString(markdown:, .inlineOnlyPreservingWhitespace)`。
 * Windows 没有 Markdown 库（不新增依赖），行内部分由 [LifiInline] 移植 Mac 用的 cmark-gfm 规则（含自动链接、
 * 单个 `~` 删除线、字符实体、HTML 原样显示），与 Mac 实测逐例对照（`LifiMarkdownParityTest`）。
 *
 * 有意不同：只有 `http`、`https`、`mailto` 链接可以点（[openableUrl]）；Mac 交给系统打开任何协议，
 * Windows 上 `ShellExecute` 会启动任意已注册的协议处理程序，对模型生成的文字不安全。
 */
object LifiMarkdown {
    /** 一段文字及其行内样式。[url] 不为 null 时是链接。 */
    data class Run(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false,
        val strikethrough: Boolean = false,
        val url: String? = null,
    )

    /** NSRegularExpression（ICU）的 `\s` 是 Unicode 空白（含全角空格 U+3000、U+00A0）；Java 要加 `(?U)` 才一样。 */
    private val heading = Regex("(?U)^#{1,6}\\s+")

    /**
     * 逐行简化（TodayExtras.swift:766-777）：行首只认空格缩进；`#`～`######` 加空白的标题改成粗体（去掉标题里的 `**`，
     * 标题为空则整行为空）；`- ` / `* ` / `+ ` 开头的列表项改成「• 」；其他行原样。
     */
    fun simplify(text: String): String = text.split("\n").joinToString("\n") { line ->
        val indent = line.takeWhile { it == ' ' }
        val body = line.substring(indent.length)
        val match = heading.find(body)
        when {
            match != null -> {
                val title = body.substring(match.range.last + 1).trimSwiftSpaces()
                if (title.isEmpty()) "" else indent + "**" + title.replace("**", "") + "**"
            }
            body.startsWith("- ") || body.startsWith("* ") || body.startsWith("+ ") -> indent + "• " + body.substring(2)
            else -> line
        }
    }

    /** 简化后解析行内样式。 */
    fun runs(text: String): List<Run> = inlineRuns(simplify(text))

    /** 对话气泡保留标题、列表与换行，只解析行内标记。 */
    fun inlineRuns(text: String): List<Run> = LifiInline.runs(text)

    /**
     * 界面用的带样式文字；[openableUrl] 认可的链接可点击（Compose `LinkAnnotation.Url`，颜色由界面的 `TextLinkStyles` 决定），
     * 其余链接只显示文字（Mac 上相对地址等同样点不开）。
     */
    fun attributed(text: String): AnnotatedString = attributed(runs(text))

    internal fun attributed(runs: List<Run>, links: TextLinkStyles? = null): AnnotatedString = buildAnnotatedString {
        for (run in runs) {
            val style = SpanStyle(
                fontWeight = if (run.bold) FontWeight.Bold else null,
                fontStyle = if (run.italic) FontStyle.Italic else null,
                fontFamily = if (run.code) FontFamily.Monospace else null,
                textDecoration = if (run.strikethrough) TextDecoration.LineThrough else null,
            )
            val url = run.url?.let(::openableUrl)
            if (url != null) {
                withLink(LinkAnnotation.Url(url, links)) { withStyle(style) { append(run.text) } }
            } else {
                withStyle(style) { append(run.text) }
            }
        }
    }

    /** 只要文字（测试与无障碍用）。 */
    fun plain(text: String): String = runs(text).joinToString("") { it.text }

    private val OPENABLE_SCHEMES = setOf("http", "https", "mailto")

    /**
     * 可以交给系统浏览器 / 邮件程序打开的地址：只认 `http`、`https`、`mailto`；非 ASCII 域名转成 Punycode，
     * 其余部分的非 ASCII 字符、空格和 `java.net.URI` 不收的字符按 UTF-8 百分号编码（Mac `URL(string:)` 同样会编码）；
     * 解析不了、没有主机名的为 null。
     */
    fun openableUrl(url: String): String? {
        val colon = url.indexOf(':')
        if (colon <= 0) return null
        val scheme = url.substring(0, colon).lowercase()
        if (scheme !in OPENABLE_SCHEMES) return null
        val candidate = if (scheme == "mailto") {
            url.substring(0, colon + 1) + percentEncode(url.substring(colon + 1))
        } else {
            if (!url.startsWith("//", colon + 1)) return null
            val hostStart = colon + 3
            val hostEnd = url.indexOfAny(charArrayOf('/', '?', '#'), hostStart).let { if (it < 0) url.length else it }
            val authority = runCatching { IDN.toASCII(url.substring(hostStart, hostEnd), IDN.ALLOW_UNASSIGNED) }.getOrNull() ?: return null
            url.substring(0, hostStart) + authority + percentEncode(url.substring(hostEnd))
        }
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        if (scheme != "mailto" && uri.host.isNullOrEmpty()) return null
        return uri.toASCIIString()
    }

    /** 路径、查询、片段里 URI 不收的字符编码掉；合法的 `%XX` 保留，第二个起的 `#` 编码。 */
    private fun percentEncode(text: String): String = buildString {
        var fragment = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val validPercent = c == '%' && i + 2 < text.length && text[i + 1].isHex() && text[i + 2].isHex()
            val keep = c.code in 0x21..0x7E && c !in "\"<>\\^`{|}[]" && (c != '%' || validPercent) && (c != '#' || !fragment)
            if (keep) {
                if (c == '#') fragment = true
                append(c)
                i += 1
                continue
            }
            val end = if (Character.isHighSurrogate(c) && i + 1 < text.length) i + 2 else i + 1
            for (b in text.substring(i, end).toByteArray(Charsets.UTF_8)) append(String.format(Locale.ROOT, "%%%02X", b.toInt() and 0xFF))
            i = end
        }
    }

    private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}
