package com.deadliner.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.TopAtmosphere
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 08 §9.4，采用 SwiftUI TopAtmosphere 离屏参考像素。经典主题、归档绿，P3 转 sRGB。 */
@OptIn(ExperimentalTestApi::class)
class TopAtmosphereParityTest {
    @Test fun classicArchiveTonesMatchMacSamples() = runDesktopComposeUiTest(1000, 320) {
        val style = mutableStateOf(GlowStyle.IMMERSIVE)
        val dark = mutableStateOf(false)
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark.value, reduceMotion = true) {
                val palette = LocalPalette.current
                Box(Modifier.fillMaxSize().background(palette.pageBg)) {
                    TopAtmosphere(palette.secondary, Modifier.testTag("glow"), style = style.value)
                }
            }
        }
        assertEquals(0.24f, Tokens.TopAtmosphere.animationDuration)
        val points = listOf(100 to 0, 550 to 0, 950 to 15, 100 to 150, 100 to 225)
        fun checkFrame(mode: GlowStyle, night: Boolean, vararg colors: Int) {
            style.value = mode
            dark.value = night
            onNodeWithTag("glow").assertHeightIsEqualTo(300.dp).assertWidthIsEqualTo(1000.dp)
            val pixels = onRoot().captureToImage().toPixelMap()
            val bg = if (night) 0x1E1E1E else 0xFFFFFF
            fun sample(x: Int, y: Int, rgb: Int, tolerance: Int) {
                val ref = Color(0xFF000000.toInt() or rgb)
                val p = pixels[x, y]
                val delta = maxOf(abs(ref.red - p.red), abs(ref.green - p.green), abs(ref.blue - p.blue))
                assertTrue(delta * 255 < tolerance + 0.1f, "mode=$mode dark=$night ($x,$y): $ref vs $p")
            }
            if (mode == GlowStyle.OFF) {
                for (y in 0 until 300 step 5) for (x in 0 until 1000 step 5) sample(x, y, bg, 0)
            } else {
                // 不同密度和光栅器在渐变边界有取整差异。
                assertEquals(points.size, colors.size)
                points.forEachIndexed { i, (x, y) -> sample(x, y, colors[i], 4) }
            }
            sample(100, 299, bg, 1)
            sample(100, 300, bg, 0)
        }

        checkFrame(GlowStyle.IMMERSIVE, false, 0xCCEFD1, 0xDFF5E2, 0xD9F3DC, 0xE6F7E8, 0xFBFDFB)
        checkFrame(GlowStyle.IMMERSIVE, true, 0x2E733A, 0x295731, 0x2B6134, 0x27492C, 0x202621)
        checkFrame(GlowStyle.VIVID, false, 0xDEECFF, 0xFFE5FA, 0xFFF4E3, 0xEFF5FF, 0xFBFCFE)
        checkFrame(GlowStyle.VIVID, true, 0x3D5678, 0x66375E, 0x6B5639, 0x2D3A4B, 0x212529)
        checkFrame(GlowStyle.OFF, false)
        checkFrame(GlowStyle.OFF, true)
    }
}
