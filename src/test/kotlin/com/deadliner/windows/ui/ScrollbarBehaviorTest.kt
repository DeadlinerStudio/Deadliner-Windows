package com.deadliner.windows.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.DeadlinerScrollbar
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.ScrollbarTags
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 叠加式滚动条（汇总 C13）：静止时不画（与 Mac 参考图一致）；滚动或指针在区域里移动时出现一条细线，
 * 空闲 1 秒后消失；指针移到滚动条上时展开。浅色是黑色滑块、深色是白色滑块（Compose 默认的黑色在深色下看不见）。
 */
@OptIn(ExperimentalTestApi::class)
class ScrollbarBehaviorTest {
    private fun ComposeUiTest.show(dark: Boolean, scroll: ScrollState) {
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                val activity = rememberScrollbarActivity()
                Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg).revealsScrollbar(activity)) {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll)) { Box(Modifier.fillMaxWidth().height(1200.dp)) }
                    OverlayVerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), activity)
                }
            }
        }
    }

    /** 滚动条区域里画了滑块的列数（与页面底色有明显差别的列），以及滑块最突出的那个像素与底色的亮度差（正 = 更亮）。 */
    private fun ComposeUiTest.thumb(): Pair<Int, Float> {
        val pixels = onNodeWithTag(ScrollbarTags.VERTICAL).captureToImage().toPixelMap()
        val background = pixels[0, pixels.height - 1]
        var columns = 0
        var contrast = 0f
        for (x in 0 until pixels.width) {
            var drawn = false
            for (y in 0 until pixels.height) {
                val delta = pixels[x, y].red - background.red
                if (abs(delta) > 0.05f) drawn = true
                if (abs(delta) > abs(contrast)) contrast = delta
            }
            if (drawn) columns += 1
        }
        return columns to contrast
    }

    @Test
    fun hiddenAtRestRevealedByScrollAndHoverThenFades() {
        for (dark in listOf(false, true)) {
            runDesktopComposeUiTest(300, 200) {
                val scroll = ScrollState(0)
                show(dark, scroll)
                waitForIdle()
                assertEquals(0, thumb().first, "静止时不显示（dark=$dark）")

                mainClock.autoAdvance = false
                runOnIdle { scroll.dispatchRawDelta(100f) }
                mainClock.advanceTimeBy(100)
                val (thin, contrast) = thumb()
                assertTrue(thin in 1..3, "滚动时是细线：$thin 列（dark=$dark）")
                if (dark) assertTrue(contrast > 0.1f, "深色下滑块比底色亮：$contrast") else assertTrue(contrast < -0.1f, "浅色下滑块比底色暗：$contrast")

                mainClock.advanceTimeBy(DeadlinerScrollbar.IDLE_MILLIS + 200)
                assertEquals(0, thumb().first, "空闲后淡出（dark=$dark）")

                // 指针移到滚动条上：出现并展开为 6 宽。
                onNodeWithTag(ScrollbarTags.VERTICAL).performMouseInput { moveTo(Offset(width - 2f, height * 0.1f)) }
                mainClock.advanceTimeBy(100)
                assertTrue(thumb().first >= 5, "悬停时展开：${thumb().first} 列（dark=$dark）")
                // 停在滚动条上不淡出。
                mainClock.advanceTimeBy(DeadlinerScrollbar.IDLE_MILLIS + 200)
                assertTrue(thumb().first >= 5, "悬停期间一直显示（dark=$dark）")
            }
        }
    }
}
