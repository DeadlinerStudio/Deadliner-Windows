package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.tasks.MotivationalQuotes
import com.deadliner.windows.ui.tasks.TaskListContent
import com.deadliner.windows.ui.tasks.TaskTags
import java.time.Instant
import org.jetbrains.skia.EncodedImageFormat
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 次要色文字里的表情（复核表 `window-tasks-*`：鼓励语「🛏️→💻」「🤯」）：Mac 画成不透明，Windows 以前随 `onSurfaceVariant` 的透明度变淡。
 */
@OptIn(ExperimentalTestApi::class)
class OpaqueEmojiTest {
    private fun covered(text: String) = emojiRanges(text).map { text.substring(it.first, it.last + 1) }

    @Test
    fun mottoEmojiAreCoveredButArrowsFollowTheTextColour() {
        assertEquals(listOf("🛏️", "💻"), covered("提醒：别躺了，起来肝！🛏️→💻"))
        assertEquals(listOf("🤯"), covered("Progress: 1% → 99% 🤯"))
        assertEquals(listOf("✔️", "😴"), covered("任务完成 ✔️ 奖励：睡大觉！😴"))
        assertEquals(listOf("⛰️"), covered("任务堆积如山？愚公移山！⛰️"))
    }

    @Test
    fun clustersStayWholeAndNeighboursMerge() {
        assertEquals(listOf("👨‍👩‍👧"), covered("a👨‍👩‍👧b"))
        assertEquals(listOf("👍🏽"), covered("👍🏽 ok"))
        assertEquals(listOf("🇨🇳"), covered("🇨🇳中国"))
        assertEquals(listOf("1️⃣"), covered("第1️⃣名"))
        assertEquals(listOf("🔥🔥"), covered("冲🔥🔥！"))
        // 底字默认按文字显示，加肤色或 ZWJ 组合后按表情显示（不写 VS16）。
        assertEquals(listOf("\u270C\uD83C\uDFFD"), covered("赞\u270C\uD83C\uDFFD"))
        assertEquals(listOf("\u261D\uD83C\uDFFB"), covered("\u261D\uD83C\uDFFB第一"))
        assertEquals(listOf("\uD83C\uDFF3\u200D\uD83C\uDF08"), covered("\uD83C\uDFF3\u200D\uD83C\uDF08 pride"))
        assertEquals(listOf("\u2764\u200D\uD83D\uDD25"), covered("\u2764\u200D\uD83D\uDD25!"))
        // 一段带 VS15，另一段仍是彩色表情：整个组合不透明。
        assertEquals(listOf("\u2764\uFE0E\u200D\uD83D\uDD25"), covered("\u2764\uFE0E\u200D\uD83D\uDD25"))
        assertEquals(listOf("\u26F9\uD83C\uDFFD", "\uD83D\uDD90\uD83C\uDFFD"), covered("\u26F9\uD83C\uDFFD \uD83D\uDD90\uD83C\uDFFD"))
    }

    @Test
    fun textPresentationIsLeftToTheTextColour() {
        assertEquals(emptyList(), covered("© 2026 → 1 # *"))
        assertEquals(listOf("©️"), covered("©️"))
        assertEquals(emptyList(), covered("☺︎"))
        assertEquals(emptyList(), covered("\u270C"))
        assertEquals(emptyList(), covered("\u2764\u200Da"))
        // 不能加肤色的字后面跟肤色、两个默认按文字显示的符号用 ZWJ 连起来，都不是表情。
        assertEquals(emptyList(), covered("a\uD83C\uDFFD"))
        assertEquals(emptyList(), covered("1\uD83C\uDFFB"))
        assertEquals(emptyList(), covered("\u00A9\u200D\u00AE"))
        assertEquals(emptyList(), covered("\u2122\u200D\u2122 2026"))
        assertEquals(emptyList(), covered(""))
    }

    /** 40 句鼓励语里的表情都按表情显示（带 VS16 或默认表情显示），去掉覆盖的部分后不剩表情。 */
    @Test
    fun everyQuoteEmojiIsCovered() {
        for (quote in MotivationalQuotes.chinese + MotivationalQuotes.english) {
            val rest = StringBuilder(quote)
            for (range in emojiRanges(quote).reversed()) rest.delete(range.first, range.last + 1)
            val left = rest.codePoints().filter { it == 0xFE0F || Character.isEmojiPresentation(it) || it >= 0x1F000 }.toArray()
            assertTrue(left.isEmpty(), "$quote leaves ${left.joinToString { "U+%04X".format(it) }}")
        }
    }

    @Test
    fun onlyTranslucentColoursGetOpaqueSpans() {
        val variant = Color(0x7F000000)
        val styled = opaqueEmoji("起来肝！💻", variant)
        assertEquals("起来肝！💻", styled.text)
        assertEquals(1, styled.spanStyles.size)
        val span = styled.spanStyles.single()
        assertEquals(Color.Black, span.item.color)
        assertEquals(4 until 6, span.start until span.end)
        assertTrue(opaqueEmoji("起来肝！💻", Color.Black).spanStyles.isEmpty())
        assertTrue(opaqueEmoji("没有表情 → 1", variant).spanStyles.isEmpty())
    }

    /** 画出来：50% 黑字里的 🤯，修复前最鲜艳的像素只有不透明时的一半左右。 */
    @Test
    fun emojiInSecondaryTextIsDrawnOpaque() {
        val variant = Color(0x7F000000)
        fun peakSaturation(text: AnnotatedString): Int {
            val scene = ImageComposeScene(120, 60, Density(2f)) {
                Box(Modifier.fillMaxSize().background(Color.White)) { Text(text, color = variant, fontSize = 20.sp) }
            }
            val image = try {
                scene.render().close()
                scene.render().use { frame ->
                    requireNotNull(frame.encodeToData(EncodedImageFormat.PNG)).use { data -> ImageIO.read(ByteArrayInputStream(data.bytes)) }
                }
            } finally {
                scene.close()
            }
            var peak = 0
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val p = image.getRGB(x, y)
                val c = intArrayOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)
                peak = maxOf(peak, c.max() - c.min())
            }
            return peak
        }
        val faded = peakSaturation(AnnotatedString("🤯"))
        val opaque = peakSaturation(opaqueEmoji("🤯", variant))
        assertTrue(opaque >= 180, "opaque emoji peak saturation $opaque")
        assertTrue(opaque >= faded * 3 / 2, "opaque $opaque vs faded $faded")
    }

    /** 任务页的鼓励语走 [opaqueEmoji]：表情那一段是不透明的次要色，其余文字是带透明度的次要色。 */
    @Test
    fun taskListMottoKeepsEmojiOpaque() = runDesktopComposeUiTest(800, 200) {
        val motto = "提醒：别躺了，起来肝！🛏️→💻"
        var variant = Color.Unspecified
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                variant = LocalPalette.current.onSurfaceVariant
                TaskListContent(emptyList(), emptyMap(), isLoading = true, errorMessage = null, now = Instant.EPOCH, motto = motto)
            }
        }
        val node = onNode(hasText(motto) and hasAnyAncestor(hasTestTag(TaskTags.MOTTO)), useUnmergedTree = true).fetchSemanticsNode()
        val text = requireNotNull(node.config.getOrNull(SemanticsProperties.Text)).single()
        assertTrue(variant.alpha < 1f)
        assertEquals(listOf("🛏️", "💻"), text.spanStyles.map { motto.substring(it.start, it.end) })
        assertTrue(text.spanStyles.all { it.item.color == variant.copy(alpha = 1f) })
    }
}
