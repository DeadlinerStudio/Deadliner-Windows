package com.deadliner.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.CardGrid
import com.deadliner.windows.ui.components.ColorSwatch
import com.deadliner.windows.ui.components.FormSectionFooter
import com.deadliner.windows.ui.components.GroupedRow
import com.deadliner.windows.ui.components.GroupedSection
import com.deadliner.windows.ui.components.PlainTextButton
import com.deadliner.windows.ui.components.groupAlpha
import com.deadliner.windows.ui.components.readableWidth
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 08 共用的卡片页面组件：网格、限宽居中、整组不透明度、分组块、行内文字按钮、颜色圆点。密度固定为 1，1 dp = 1 像素。 */
@OptIn(ExperimentalTestApi::class)
class CardComponentsTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun ComposeUiTest.show(content: @Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                Box(Modifier.fillMaxSize().background(Color.White)) { content() }
            }
        }
    }

    /** 根节点里的像素坐标，密度 1。 */
    private fun ComposeUiTest.rect(tag: String): List<Int> = onNodeWithTag(tag).getBoundsInRoot().ints()

    private fun DpRect.ints() = listOf(left, top, right, bottom).map { it.value.toInt() }

    private fun ComposeUiTest.pixels(): PixelMap = onRoot().captureToImage().toPixelMap()

    private fun assertColor(expected: Color, actual: Color, message: String) {
        val close = abs(expected.red - actual.red) < 0.012f && abs(expected.green - actual.green) < 0.012f && abs(expected.blue - actual.blue) < 0.012f
        assertTrue(close, "$message: expected $expected, was $actual")
    }

    /** 两列：等宽、间距 10、行高取最高的、最后一行的卡片不变宽；列数小于 1 时按 1 列。 */
    @Test
    fun cardGridPlacesRows() = runDesktopComposeUiTest(410, 400) {
        var columns by mutableStateOf(2)
        show {
            CardGrid(listOf("a" to 30, "b" to 50, "c" to 20), columns, key = { it.first }) { (id, height) ->
                Box(Modifier.fillMaxWidth().height(height.dp).testTag(id))
            }
        }
        assertEquals(listOf(0, 0, 200, 30), rect("a"))
        assertEquals(listOf(210, 0, 410, 50), rect("b"))
        assertEquals(listOf(0, 60, 200, 80), rect("c"))
        columns = 0
        waitForIdle()
        assertEquals(listOf(0, 40, 410, 90), rect("b"))
    }

    @Test
    fun readableWidthCentresAndCaps() = runDesktopComposeUiTest(900, 100) {
        var available by mutableStateOf(900)
        show { Box(Modifier.width(available.dp)) { Box(Modifier.readableWidth(760.dp).height(20.dp).testTag("body")) } }
        assertEquals(listOf(70, 0, 830, 20), rect("body"))
        available = 500
        waitForIdle()
        assertEquals(listOf(0, 0, 500, 20), rect("body"))
    }

    /** 重叠的子项先合成再乘不透明度；边界外的内容（阴影）不裁掉。 */
    @Test
    fun groupAlphaCompositesAsOneLayerWithoutClipping() = runDesktopComposeUiTest(200, 200) {
        show {
            Box(Modifier.padding(50.dp).size(40.dp).groupAlpha(0.5f)) {
                Box(Modifier.size(40.dp).background(Color.Red))
                Box(Modifier.size(20.dp).background(Color.Blue))
                Box(Modifier.offset(y = 44.dp).size(40.dp, 6.dp).background(Color.Black))
            }
        }
        val px = pixels()
        assertColor(Color(0.5f, 0.5f, 1f), px[55, 55], "blue over red, without red showing through")
        assertColor(Color(1f, 0.5f, 0.5f), px[80, 80], "red")
        assertColor(Color(0.5f, 0.5f, 0.5f), px[60, 97], "outside the bounds")
    }

    /** 分组块：标题左缩进 14、隔 6；块的上下内边距 6、行最小高 44、没有分隔线；标题占满剩余宽度，后面至少空 32。 */
    @Test
    fun groupedSectionMetrics() = runDesktopComposeUiTest(400, 300) {
        var groupBg = Color.Unspecified
        show {
            groupBg = LocalPalette.current.groupBg
            GroupedSection("习惯", Modifier.testTag("section")) {
                GroupedRow("冥想", modifier = Modifier.testTag("r1")) { Box(Modifier.size(50.dp, 20.dp).testTag("trail")) }
                GroupedRow("很长的习惯名称".repeat(8), modifier = Modifier.testTag("r2")) { Box(Modifier.size(50.dp, 20.dp)) }
            }
        }
        val title = onNodeWithText("习惯").getBoundsInRoot()
        assertEquals(14, title.left.value.toInt())
        val r1 = rect("r1")
        assertEquals(44, r1[3] - r1[1])
        assertEquals((title.bottom.value + 6 + 6).toInt(), r1[1])
        assertEquals(listOf(0, 400), listOf(r1[0], r1[2]))
        assertEquals(386, rect("trail")[2])
        assertEquals(336 - 32, onNodeWithText("冥想").getBoundsInRoot().right.value.toInt())
        val r2 = rect("r2")
        assertEquals(r1[3], r2[1], "no divider between rows")
        assertTrue(r2[3] - r2[1] > 44, "a long title wraps: $r2")
        assertEquals(r2[3] + 6, rect("section")[3])
        val expected = groupBg.let { Color(1 - it.alpha + it.red * it.alpha, 1 - it.alpha + it.green * it.alpha, 1 - it.alpha + it.blue * it.alpha) }
        assertColor(expected, pixels()[200, r1[1] + 3], "block background")
    }

    /** 行内文字按钮占的位置就是文字本身；点击、空格都触发，禁用时不触发。 */
    @Test
    fun plainTextButtonHasNoPadding() = runDesktopComposeUiTest(400, 100) {
        var clicks = 0
        var enabled by mutableStateOf(true)
        show {
            Column {
                PlainTextButton("恢复", Color.Blue, { clicks++ }, Modifier.testTag("button"), enabled)
                androidx.compose.material3.Text("恢复", style = com.deadliner.windows.theme.DeadlinerType.body, modifier = Modifier.testTag("text"))
            }
        }
        val button = rect("button")
        val text = rect("text")
        assertEquals(text[2] - text[0] to text[3] - text[1], button[2] - button[0] to button[3] - button[1])
        onNodeWithTag("button").performClick()
        onNodeWithTag("button").requestFocus()
        onRoot().performKeyInput { pressKey(Key.Spacebar) }
        waitForIdle()
        assertEquals(2, clicks)
        enabled = false
        waitForIdle()
        onNodeWithTag("button").assertIsNotEnabled().performClick()
        assertEquals(2, clicks)
    }

    /** 圆点 24，选中的环外径 32、线宽 2.5，不占布局；禁用时环也不被裁掉。 */
    @Test
    fun colorSwatchRing() = runDesktopComposeUiTest(200, 100) {
        var selected by mutableStateOf(true)
        var enabled by mutableStateOf(true)
        var picked = 0
        show { Box(Modifier.padding(30.dp)) { ColorSwatch("#FF0000", selected, { picked++ }, enabled = enabled) } }
        val node = onNodeWithContentDescription("颜色 #FF0000")
        assertEquals(listOf(30, 30, 54, 54), node.getBoundsInRoot().ints())
        node.assertIsSelected()
        var px = pixels()
        assertColor(Color.Red, px[42, 42], "fill")
        assertTrue(px[27, 42].green < 0.4f, "ring at x = 27: ${px[27, 42]}")
        assertColor(Color.White, px[24, 42], "outside the ring")
        enabled = false
        waitForIdle()
        px = pixels()
        assertTrue(px[27, 42].green < 0.9f, "disabled ring is not clipped: ${px[27, 42]}")
        enabled = true
        selected = false
        waitForIdle()
        node.assertIsNotSelected()
        assertColor(Color.White, pixels()[27, 42], "no ring")
        node.performClick()
        assertEquals(1, picked)
    }

    /** 分组脚注默认次要色，错误脚注用传入的颜色。 */
    @Test
    fun footerColorOverridesTheDefault() = runDesktopComposeUiTest(300, 100) {
        show { FormSectionFooter("HHHHHH", Color.Red) }
        val px = pixels()
        val reddish = (0 until px.width).sumOf { x -> (0 until px.height).count { y -> px[x, y].red > 0.9f && px[x, y].green < 0.4f } }
        assertTrue(reddish > 20, "red pixels: $reddish")
    }
}
