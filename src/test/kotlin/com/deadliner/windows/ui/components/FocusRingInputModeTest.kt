package com.deadliner.windows.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 规格 08 Q14：控件外的焦点框（[focusVisual]）只给键盘焦点画。Compose 1.13 里鼠标按下也会让按钮获得焦点，
 * 以前鼠标点过的按钮会一直留着黑框（WinUI 与 Mac 都不留）；按 Tab 移到下一个按钮时框照常出现。浅色、深色都查。
 */
@OptIn(ExperimentalTestApi::class)
class FocusRingInputModeTest {

    // 测试页没有底色（透明），浅色下的黑框只改 alpha，所以也比 alpha。
    private fun Color.near(other: Color, tolerance: Int = 24): Boolean =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue), abs(alpha - other.alpha)) * 255 < tolerance + 0.1f

    @Test fun mouseClickLeavesNoRingButTabShowsIt() = listOf(false, true).forEach { dark ->
        runDesktopComposeUiTest(400, 240) {
            setContent {
                DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        StandardButton("第一个", onClick = {})
                        StandardButton("第二个", onClick = {})
                    }
                }
            }
            val first = onNodeWithText("第一个")
            val second = onNodeWithText("第二个")
            // 框画在控件外 1～3 处：数这一圈里变了的像素。
            fun ringPixels(before: androidx.compose.ui.graphics.PixelMap, after: androidx.compose.ui.graphics.PixelMap, b: Rect): Int {
                val px = density.density
                val l = (b.left * px).toInt(); val r = (b.right * px).toInt(); val t = (b.top * px).toInt(); val btm = (b.bottom * px).toInt()
                val o = (4 * px).toInt()
                var n = 0
                for (x in l - o until r + o) for (y in t - o until btm + o) {
                    if (x in l until r && y in t until btm) continue
                    if (!before[x, y].near(after[x, y])) n++
                }
                return n
            }
            fun bounds(node: SemanticsNodeInteraction) = node.getBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }

            val rest = onRoot().captureToImage().toPixelMap()
            first.performMouseInput { click() }
            waitForIdle()
            first.assertIsFocused()
            val clicked = onRoot().captureToImage().toPixelMap()
            assertEquals(0, ringPixels(rest, clicked, bounds(first)), "dark=$dark: a mouse click leaves no focus ring")

            first.performKeyInput { pressKey(Key.Tab) }
            waitForIdle()
            second.assertIsFocused()
            val tabbed = onRoot().captureToImage().toPixelMap()
            val b = bounds(second)
            val perimeter = ((b.width + b.height) * 2 * density.density).toInt()
            val ring = ringPixels(clicked, tabbed, b)
            assertTrue(ring >= perimeter, "dark=$dark: Tab shows the focus ring ($ring changed pixels, perimeter $perimeter)")
        }
    }

    /**
     * 复审 ui-parity/0：颜色圆点（习惯编辑器、分类表单）的焦点圈是自己画的，以前不看输入模式，鼠标点过的圆点一直留着一圈（Mac 的
     * `.plain` 按钮不留）。现在同 [focusVisual]：鼠标点过没有圈，选中的圆点只有选中环；按 Tab 到下一个圆点时圈照常出现。
     */
    @Test fun colorSwatchRingFollowsTheSameRule() = listOf(false, true).forEach { dark ->
        runDesktopComposeUiTest(400, 160) {
            setContent {
                DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                    Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ColorSwatch("#FF3B30", selected = false, onClick = {}, modifier = Modifier.testTag("plain"))
                        ColorSwatch("#34C759", selected = true, onClick = {}, modifier = Modifier.testTag("selected"))
                        ColorSwatch("#007AFF", selected = false, onClick = {}, modifier = Modifier.testTag("next"))
                    }
                }
            }
            // 圈画在圆点外 1～3 处，选中时在选中环外（外 5～7）：数圆点外 8 以内变了的像素（圆点间距 16，碰不到旁边的圆点）。
            fun ringPixels(before: androidx.compose.ui.graphics.PixelMap, after: androidx.compose.ui.graphics.PixelMap, node: SemanticsNodeInteraction): Int {
                val b = node.getBoundsInRoot()
                val px = density.density
                val l = (b.left.value * px).toInt(); val r = (b.right.value * px).toInt(); val t = (b.top.value * px).toInt(); val btm = (b.bottom.value * px).toInt()
                val o = (8 * px).toInt()
                var n = 0
                for (x in l - o until r + o) for (y in t - o until btm + o) {
                    if (x in l until r && y in t until btm) continue
                    if (!before[x, y].near(after[x, y])) n++
                }
                return n
            }
            for (tag in listOf("plain", "selected")) {
                val node = onNodeWithTag(tag)
                val before = onRoot().captureToImage().toPixelMap()
                node.performMouseInput { click() }
                waitForIdle()
                node.assertIsFocused()
                assertEquals(0, ringPixels(before, onRoot().captureToImage().toPixelMap(), node), "dark=$dark $tag: a mouse click leaves no focus ring")
            }
            val clicked = onRoot().captureToImage().toPixelMap()
            onNodeWithTag("selected").performKeyInput { pressKey(Key.Tab) }
            waitForIdle()
            val next = onNodeWithTag("next")
            next.assertIsFocused()
            val ring = ringPixels(clicked, onRoot().captureToImage().toPixelMap(), next)
            assertTrue(ring >= 40, "dark=$dark: Tab shows the swatch's focus ring ($ring changed pixels)")
        }
    }
}
