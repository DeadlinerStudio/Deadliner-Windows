package com.deadliner.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.ui.components.FixedLineText
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

/** [FixedLineText]：总高 = 行数 × 行高，行距一致，与一行里有没有回退字体（中文、弯引号）无关。 */
@OptIn(ExperimentalTestApi::class)
class FixedLineTextTest {
    /** 每行只看最右边那个「H」的底边（基线），所以引号、中文的字形不影响测量。 */
    private fun check(density: Float, text: String, lines: Int) = runDesktopComposeUiTest(400, 300) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    Box(Modifier.fillMaxSize().background(Color.White)) {
                        FixedLineText(text, DeadlinerType.subheadline, DeadlinerType.subheadlineLineHeight, Color.Black, Modifier.testTag("text"))
                    }
                }
            }
        }
        val step = 14 * density
        assertEquals((lines * step).roundToInt(), onNodeWithTag("text").fetchSemanticsNode().size.height, "$density $text")
        val pixels = onRoot().captureToImage().toPixelMap()
        // 行首的「H」：左竖画所在的几列里，每行最下面的深色像素。
        val ink = (0 until pixels.height).filter { y -> (0 until (6 * density).roundToInt()).any { x -> pixels[x, y].red < 0.5f } }
        val bottoms = ink.filter { it + 1 !in ink }
        assertEquals(lines, bottoms.size, "$density $text: $bottoms")
        bottoms.forEachIndexed { i, y -> assertEquals(bottoms[0] + i * step, y.toFloat(), 1f, "$density $text line $i: $bottoms") }
        if (density % 1f == 0f) assertEquals(List(lines) { bottoms[0] + (it * step).roundToInt() }, bottoms, "$density $text")
    }

    @Test
    fun linesKeepTheirPitchWithFallbackFonts() {
        for (density in listOf(1f, 1.25f, 1.5f, 2f)) {
            check(density, "H plain\nH plain\nH plain", 3)
            check(density, "H “quoted”\nH plain\nH plain", 3)
            check(density, "H 示例「一」\nH plain\nH 示例\nH “quoted”", 4)
            check(density, "H 示例", 1)
        }
    }
}
