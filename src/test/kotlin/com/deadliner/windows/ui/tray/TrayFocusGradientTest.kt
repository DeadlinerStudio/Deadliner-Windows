package com.deadliner.windows.ui.tray

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.tray.FocusChartOrientation
import com.deadliner.windows.tray.TraySettings
import com.deadliner.windows.tray.TraySummary
import org.jetbrains.skia.EncodedImageFormat
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.time.ZonedDateTime
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 托盘「最近 7 天专注」的绿色柱（Mac `Color(hex: 0x10B981).gradient`，MenuBarPanel.swift:288、313）：顶端 #46D3A4（量自参考图
 * readme-menubar-*，换算到 sRGB 后逐行取样）线性过渡到 70% 处的 #10B981，下面 30% 是原色。修复前是整根柱从 #40C99C 线性到 #10B981。
 * 竖向柱和横向细条都是自上而下的渐变（SwiftUI 的 `.gradient` 总是竖向的，铺满每个图形自己的范围）。
 */
class TrayFocusGradientTest {
    private val now = ZonedDateTime.now(ReferenceShots.fixedClock1)
    private val settings = TraySettings.read(SettingsStore(TestDirs.newTempDir("tray-gradient").resolve("settings.json")))

    /** 只有一天有专注：这根柱占满整个高度（或整条宽度）。 */
    private val summary = TraySummary.make(
        emptyList(), HabitListState(),
        FocusSummary(recentDays = listOf(FocusSummary.DayPoint(now.toLocalDate().toString(), 3_600))),
        now,
    )

    private val top = intArrayOf(0x46, 0xD3, 0xA4)
    private val base = intArrayOf(0x10, 0xB9, 0x81)

    private fun expected(t: Double): IntArray {
        val f = (t / 0.7).coerceIn(0.0, 1.0)
        return IntArray(3) { (top[it] + (base[it] - top[it]) * f).roundToInt() }
    }

    private fun render(orientation: FocusChartOrientation): BufferedImage {
        val scene = ImageComposeScene(600, 400, Density(2f)) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                Column(Modifier.width(260.dp)) { TrayFocusChart(summary, settings.copy(focusChart = orientation)) }
            }
        }
        try {
            scene.render().close()
            return scene.render().use { frame ->
                requireNotNull(frame.encodeToData(EncodedImageFormat.PNG)).use { data -> ImageIO.read(ByteArrayInputStream(data.bytes)) }
            }
        } finally {
            scene.close()
        }
    }

    private fun rgb(p: Int) = intArrayOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)

    /** 不透明、绿色占优的像素（柱子本身；轨道是 6% 的黑、文字是灰色）。 */
    private fun isBar(p: Int): Boolean {
        val (r, g, b) = rgb(p).toList()
        return p ushr 24 == 0xFF && g > r + 60 && g > b + 15
    }

    private fun check(orientation: FocusChartOrientation) {
        val image = render(orientation)
        val points = (0 until image.height).flatMap { y -> (0 until image.width).filter { isBar(image.getRGB(it, y)) }.map { it to y } }
        assertTrue(points.isNotEmpty(), "$orientation: no green bar drawn")
        val y0 = points.minOf { it.second }
        val y1 = points.maxOf { it.second } + 1
        val x = (points.minOf { it.first } + points.maxOf { it.first }) / 2
        val height = y1 - y0
        // 中间那一列：竖向柱是圆头，从第 2 行起取；横向细条 12px 高，每行都取。
        for (y in (y0 + if (orientation == FocusChartOrientation.VERTICAL) 2 else 0) until y1) {
            val t = (y + 0.5 - y0) / height
            val want = expected(t)
            val got = rgb(image.getRGB(x, y))
            val close = (0..2).all { abs(got[it] - want[it]) <= 4 }
            assertTrue(close, "$orientation row ${y - y0}/$height (t=${"%.2f".format(t)}): got ${got.toList()}, want ${want.toList()}")
        }
    }

    @Test
    fun verticalBarsUseTheMacGradient() = check(FocusChartOrientation.VERTICAL)

    @Test
    fun horizontalBarsUseTheMacGradient() = check(FocusChartOrientation.HORIZONTAL)
}
