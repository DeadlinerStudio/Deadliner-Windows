package com.deadliner.windows.i18n

import java.text.Normalizer
import java.util.BitSet
import java.util.Locale

/** 对齐 Foundation 的 localizedCaseInsensitiveContains。每次过滤只规范化一次查询词。 */
internal class TextQuery(query: String, locale: Locale = Locale.getDefault()) {
    private val turkic = locale.language == "tr" || locale.language == "az"
    // Foundation 实测：以十进制数字开头的查询走宽松匹配。搜「1章」能命中「第１章」，
    // 搜「第1章」却不能。圈号 ① 可以被 1 找到，反过来则不成立。
    private val decimal = query.isNotEmpty() && Character.isDigit(query.codePointAt(0))
    private val hans = decimal && TitleCollation.isSimplifiedChinese(locale)
    private val needle = fold(query)

    fun matches(text: String): Boolean {
        if (needle.isEmpty()) return true
        if (text.isEmpty()) return false
        // 单个字符可能折叠成多个字母。搜索 ss 能找到 ß，但 s 不能只命中其中一半。
        val insideExpansion = BitSet()
        val folded = fold(text, insideExpansion)
        var start = folded.indexOf(needle)
        while (start >= 0) {
            val end = start + needle.length
            if (!insideExpansion[start] && !insideExpansion[end] &&
                (end == folded.length || !extendsPrevious(folded.codePointAt(end)))
            ) return true
            start = folded.indexOf(needle, start + 1)
        }
        return false
    }

    private fun fold(text: String, insideExpansion: BitSet? = null): String {
        if (!turkic && text.all { it.code < 128 }) return text.lowercase(Locale.ROOT)
        val normalized = Normalizer.normalize(text, if (decimal) Normalizer.Form.NFD else Normalizer.Form.NFC)
        return buildString(normalized.length) {
            var index = 0
            while (index < normalized.length) {
                val cp = normalized.codePointAt(index)
                index += Character.charCount(cp)
                if (decimal && extendsPrevious(cp)) continue
                val start = length
                val expansion = if (decimal) TitleCollation.compatibility(cp, hans) else null
                if (expansion == null) {
                    appendFolded(cp)
                } else {
                    // 兼容分解中也可能有多个字符或附加符号。「10」能命中 ⑩，不能从中单取一个数字。
                    var i = 0
                    while (i < expansion.length) {
                        val part = expansion.codePointAt(i)
                        i += Character.charCount(part)
                        if (!extendsPrevious(part)) appendFolded(part)
                    }
                }
                if (length > start + 1) insideExpansion?.set(start + 1, length)
            }
        }
    }

    private fun StringBuilder.appendFolded(cp: Int) {
        val replacement = when {
            turkic && cp == 'I'.code -> "ı"
            turkic && cp == 'İ'.code -> "i"
            else -> folds[cp]
        }
        if (replacement == null) appendCodePoint(cp) else append(replacement)
    }

    // 区别于整个扩展字素簇：Mac 可以单搜 ZWJ 序列的各段，但不能在肤色、变体选择符或 ZWNJ 前截断。
    private fun extendsPrevious(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
        else -> cp == 0x200C || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F
    }

    private companion object {
        val folds: Map<Int, String> by lazy {
            val data = checkNotNull(TextQuery::class.java.getResourceAsStream("/collation/mac-search-fold.txt"))
            data.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filterNot { it.isBlank() || it.startsWith('#') }.associate {
                    it.substringBefore(' ').toInt(16) to it.substringAfter(' ')
                }
            }
        }
    }
}
