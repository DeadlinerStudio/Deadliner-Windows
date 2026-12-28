package com.deadliner.windows.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** 页面骨架：顶部氛围光按窗口坐标排（[LocalAtmosphereLeadingInset]）。 */
@OptIn(ExperimentalTestApi::class)
class PageScaffoldTest {
    /** 对齐 settings-page-cards 的 sRGB 外观，分别采样左侧光斑、中央线性渐变和右侧光斑。 */
    @Test
    fun immersiveBlueMatchesThePageInBothAppearances() = runDesktopComposeUiTest(1100, 640) {
        var dark by mutableStateOf(false)
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                PageScaffold(header = null, modifier = Modifier.testTag("page"), atmosphereTone = LocalPalette.current.primary) {}
            }
        }
        for (isDark in listOf(false, true)) {
            dark = isDark
            waitForIdle()
            val pixels = onNodeWithTag("page").captureToImage().toPixelMap()
            fun check(x: Int, light: Color, night: Color) {
                val expected = if (isDark) night else light
                val actual = pixels[x, 10]
                val diff = maxOf(abs(actual.red - expected.red), abs(actual.green - expected.green), abs(actual.blue - expected.blue))
                assertTrue(diff <= 3.1f / 255, "dark=$isDark x=$x expected=$expected actual=$actual")
            }
            check(170, Color(191, 219, 255), Color(31, 88, 143))
            check(425, Color(216, 234, 255), Color(33, 67, 102))
            check(935, Color(200, 225, 255), Color(31, 79, 126))
        }
    }

    /**
     * Mac 的氛围光横跨整个窗口（含侧栏下面，`Theme/TopAtmosphere.swift:73-79`）：侧栏宽 210 时，右侧 1070 宽的页面里
     * 看到的光应与 1280 宽整页右边的 1070 完全对应，而不是按页面宽度重新排光斑。
     */
    @Test
    fun atmosphereIsLaidOutInWindowCoordinates() = runDesktopComposeUiTest(1280, 400) {
        var inset by mutableStateOf(0.dp)
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(1280.dp - inset).testTag("page")) {
                        CompositionLocalProvider(LocalAtmosphereLeadingInset provides inset) {
                            PageScaffold(header = {}, atmosphereTone = Color.Red) {}
                        }
                    }
                }
            }
        }
        waitForIdle()
        val full = onNodeWithTag("page").captureToImage().toPixelMap()
        inset = 210.dp
        waitForIdle()
        val page = onNodeWithTag("page").captureToImage().toPixelMap()
        assertTrue(page.width == 1070 && full.width == 1280)
        for (y in listOf(0, 10, 60, 150)) for (x in 0 until page.width step 10) {
            assertTrue(abs(full[x + 210, y].green - page[x, y].green) <= 1.5f / 255, "x=$x y=$y")
        }
    }
}
