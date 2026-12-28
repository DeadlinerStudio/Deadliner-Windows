package com.deadliner.windows.core

import java.text.BreakIterator

/**
 * 与 Mac（Swift / Foundation）逐字一致的文字处理。Kotlin 的 `trim()` 与 Swift 的字符集差一点：
 * 它多去 U+001C–U+001F、少去 U+0085；Swift 按字形簇计数（`count`、`prefix`），Kotlin 按 UTF-16 单元。
 */
object SwiftText {
    /** Swift `CharacterSet.whitespaces`：Unicode Zs 类加制表符 U+0009。 */
    fun isWhitespace(c: Char): Boolean = c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

    /** Swift `CharacterSet.whitespacesAndNewlines`：再加 U+000A–U+000D、U+0085、U+2028、U+2029。 */
    fun isWhitespaceOrNewline(c: Char): Boolean =
        isWhitespace(c) || c in '\u000A'..'\u000D' || c == '\u0085' || c == ' ' || c == ' '

    private fun boundaries(text: String): List<Int> {
        val it = BreakIterator.getCharacterInstance().apply { setText(text) }
        val result = ArrayList<Int>()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            result += end
            end = it.next()
        }
        return result
    }

    /** 字形簇个数（Swift `String.count`；JDK 20 起 BreakIterator 按扩展字形簇切分）。 */
    fun graphemeCount(text: String): Int = if (text.isEmpty()) 0 else boundaries(text).size

    /** 前 [n] 个字形簇（Swift `prefix(n)`）。 */
    fun graphemePrefix(text: String, n: Int): String {
        if (n <= 0) return ""
        val ends = boundaries(text)
        return if (ends.size <= n) text else text.substring(0, ends[n - 1])
    }

    /** 去掉前 [n] 个字形簇（Swift `dropFirst(n)`）。 */
    fun graphemeDrop(text: String, n: Int): String {
        if (n <= 0) return text
        val ends = boundaries(text)
        return if (ends.size <= n) "" else text.substring(ends[n - 1])
    }

    private val lineBreak = Regex("(?<!\r)\n")

    /**
     * Swift `split(separator: "\n", omittingEmptySubsequences: false)`：在单独的 `\n` 处拆开、保留空行。
     * Swift 把 `\r\n` 当成一个字符，不等于 `"\n"`，所以那里不拆。
     */
    fun splitLines(text: String): List<String> = text.split(lineBreak)

    /** Swift `split(separator:)`（默认省略空段）。 */
    fun split(text: String, separator: Char): List<String> = text.split(separator).filter { it.isNotEmpty() }

    /** Swift `Int(String)`：可带一个 `+` / `-`，其余必须是 ASCII 数字，不去空白；超出范围为 null。 */
    fun parseInt(text: String): Int? {
        val body = if (text.startsWith('+') || text.startsWith('-')) text.substring(1) else text
        if (body.isEmpty() || body.any { it !in '0'..'9' }) return null
        return text.toIntOrNull()
    }
}

/** Swift `trimmingCharacters(in: .whitespacesAndNewlines)`。 */
fun String.trimSwift(): String = trim(SwiftText::isWhitespaceOrNewline)

/** Swift `trimmingCharacters(in: .whitespaces)`（不去换行）。 */
fun String.trimSwiftSpaces(): String = trim(SwiftText::isWhitespace)
