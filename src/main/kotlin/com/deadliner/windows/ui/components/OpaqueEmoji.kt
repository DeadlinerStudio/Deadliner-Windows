package com.deadliner.windows.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import java.text.BreakIterator
import java.util.Locale

/**
 * 彩色表情不随文字颜色的透明度变淡。Mac（CoreText）画彩色表情时始终不透明，次要色文字里的表情也一样；Skia 会用画笔的透明度
 * 调制彩色字形，带透明度的文字色（`onSurfaceVariant` 等）会把表情一起画淡。
 *
 * [color] 带透明度时，把按表情显示的字素簇单独设成同一颜色的不透明版本，其余文字照常用 [color]。彩色字形只取画笔的透明度，
 * 不取 RGB，所以颜色值本身不影响表情。[color] 不透明或文字里没有表情时原样返回。
 */
fun opaqueEmoji(text: String, color: Color): AnnotatedString {
    if (color.alpha >= 1f) return AnnotatedString(text)
    val ranges = emojiRanges(text)
    if (ranges.isEmpty()) return AnnotatedString(text)
    val opaque = SpanStyle(color = color.copy(alpha = 1f))
    return AnnotatedString(text, spanStyles = ranges.map { AnnotatedString.Range(opaque, it.first, it.last + 1) })
}

/**
 * 按表情显示的字素簇在 [text] 里的下标范围（UTF-16），相邻的合成一段。字素簇按 Unicode 扩展字素簇切分（JDK 20 起
 * `BreakIterator` 支持），肤色、ZWJ 组合、国旗算一个。字素簇按 ZWJ（U+200D）拆成几段，有一段按表情显示就算表情。一段按表情显示：
 * - 带 VS16（U+FE0F）或键帽（U+20E3）；
 * - 或者首个码位默认按表情显示（Emoji_Presentation）；
 * - 或者首个码位可以加肤色（Emoji_Modifier_Base）且带了肤色（✌🏽、☝🏻：底字默认按文字显示，加了肤色就按表情显示）。
 * 带 VS15（U+FE0E）的那一段不算。所以 🏳‍🌈、❤‍🔥 不写 VS16 也算（🌈、🔥 默认按表情显示）；「→」「©」「1」「✌」、
 * 「a🏽」（字母不能加肤色）、「©‍®」（两段都默认按文字显示）跟随文字颜色。
 */
internal fun emojiRanges(text: String): List<IntRange> {
    if (text.isEmpty()) return emptyList()
    val result = mutableListOf<IntRange>()
    val clusters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
    var start = clusters.first()
    var end = clusters.next()
    while (end != BreakIterator.DONE) {
        if (isEmojiCluster(text, start, end)) {
            val last = result.lastOrNull()
            if (last != null && last.last + 1 == start) result[result.lastIndex] = last.first until end else result += start until end
        }
        start = end
        end = clusters.next()
    }
    return result
}

private fun isEmojiCluster(text: String, start: Int, end: Int): Boolean {
    var segment = start
    var i = start
    while (i < end) {
        val cp = text.codePointAt(i)
        if (cp == ZWJ) {
            if (i > segment && isEmojiSegment(text, segment, i)) return true
            segment = i + 1
        }
        i += Character.charCount(cp)
    }
    return end > segment && isEmojiSegment(text, segment, end)
}

/** ZWJ 组合里的一段（没有 ZWJ 时就是整个字素簇）是否按表情显示，规则见 [emojiRanges]。 */
private fun isEmojiSegment(text: String, start: Int, end: Int): Boolean {
    val first = text.codePointAt(start)
    var emoji = Character.isEmojiPresentation(first)
    var i = start + Character.charCount(first)
    while (i < end) {
        val cp = text.codePointAt(i)
        when {
            cp == 0xFE0E -> return false
            cp == 0xFE0F || cp == 0x20E3 -> emoji = true
            Character.isEmojiModifier(cp) && Character.isEmojiModifierBase(first) -> emoji = true
        }
        i += Character.charCount(cp)
    }
    return emoji
}

private const val ZWJ = 0x200D
