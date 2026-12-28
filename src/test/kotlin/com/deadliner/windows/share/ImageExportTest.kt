package com.deadliner.windows.share

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deadliner.windows.stores.StatsShareLayout
import com.deadliner.windows.stores.StatsShareOptions
import com.deadliner.windows.stores.StatsSharePalette
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.theme.AppIcon
import com.deadliner.windows.ui.overview.StatsShareFixtures
import com.deadliner.windows.ui.share.stats.statsShareCardPng
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** 导出图片：离屏渲染成 PNG 的尺寸、剪贴板用的不透明图、应用图标资源。不写系统剪贴板。 */
class ImageExportTest {
    private fun size(png: ByteArray?): Pair<Int, Int> = ImageIO.read(ByteArrayInputStream(assertNotNull(png))).let { it.width to it.height }

    @Test
    fun naturalHeightIsRoundedUpToWholePixels() {
        val png = renderComposablePng(100, 2f) { Box(Modifier.fillMaxWidth().height(50.3.dp).background(Color.Red)) }
        assertEquals(200 to 101, size(png))
        val image = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(0xFFFF0000.toInt(), image.getRGB(199, 99), "内容铺满")
        assertEquals(300 to 120, size(renderComposablePng(100, 3f, 40) { Box(Modifier.height(500.dp)) }))
    }

    @Test
    fun failuresReturnNull() {
        assertNull(renderComposablePng(100, 1f) { error("示例错误") })
        assertNull(renderComposablePng(100, 1f) {}, "没有内容，高度为 0")
    }

    /** Mac `StatsShareTests.swift:247-252`：宽 1080；概要 1080×1080、活动 1080×1440。 */
    @Test
    fun shareCardsExportAtThreeTimesTheirSize() {
        fun export(layout: StatsShareLayout) =
            size(statsShareCardPng(StatsShareFixtures.month(), layout, StatsShareStyle.CARDS, StatsSharePalette.FRESH, StatsShareOptions.defaults(layout, allTime = false)))
        assertEquals(1080 to 1080, export(StatsShareLayout.SUMMARY))
        assertEquals(1080 to 1440, export(StatsShareLayout.ACTIVITY))
        assertEquals(1080, export(StatsShareLayout.REPORT).first)
    }

    @Test
    fun clipboardImageIsOpaque() {
        val source = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(0, 0, 0xFF112233.toInt())
        val png = ByteArrayOutputStream().also { ImageIO.write(source, "png", it) }.toByteArray()
        val image = ShareClipboard.opaqueImage(png)
        assertEquals(BufferedImage.TYPE_INT_RGB, image.type)
        assertEquals(0xFF112233.toInt(), image.getRGB(0, 0))
        assertEquals(0xFFFFFFFF.toInt(), image.getRGB(1, 0), "透明处填白")
        assertFailsWith<IllegalArgumentException> { ShareClipboard.opaqueImage(byteArrayOf(1, 2, 3)) }
    }

    @Test
    fun appIconIs256Pixels() {
        assertEquals(256 to 256, AppIcon.bitmap.width to AppIcon.bitmap.height)
    }
}
