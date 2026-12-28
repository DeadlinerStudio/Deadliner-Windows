package com.deadliner.windows.ui.settings

import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SettingsWindowBody
import com.deadliner.windows.core.SettingsStore
import java.awt.Transparency
import java.awt.color.ICC_ColorSpace
import java.awt.color.ICC_Profile
import java.awt.image.BufferedImage
import java.awt.image.ColorConvertOp
import java.awt.image.ComponentColorModel
import java.awt.image.DataBuffer
import java.awt.image.Raster
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.Inflater
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 设置 →「外观」的「主题色」「预览」两行与 Mac 参考图的竖直间距（screenshots/1）。Mac 这两行是分组 Form 的普通行
 * （`SettingsView.swift:560-573`、`SettingsCategory.swift:150-165`），系统给每行加上下内边距；Windows 的 `FormRow` 只有水平内边距。
 *
 * 做法：离屏渲染 `settings-appearance-{light,dark}`（中英文，与截图测试同尺寸 820×720、2 倍），参考图先按内嵌 ICC 转 sRGB，
 * 两张图用同一套规则找分隔线、墨迹行和分组底边，比较几段间距（2 倍像素）。
 */
class AppearanceSettingsLayoutTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val model = TestAppModels.create(settings, core)

    @AfterTest fun finish() {
        model.close()
        core.close()
    }

    @Test fun themeColorAndPreviewRowsHaveMacFormRowInsets() {
        settings.putString(SettingsCategory.STORAGE_KEY, SettingsCategory.APPEARANCE.storageValue)
        val rendered = ReferenceShots.renderAll("settings-appearance", 820, 720) { SettingsWindowBody(model) }
        assertEquals(4, rendered.size)
        val failures = mutableListOf<String>()
        for (file in rendered) {
            val language = file.parent.fileName.toString()
            val variant = "$language/${file.fileName}"
            val mac = measure(readSrgb(Path.of("reference/$variant")))
            val windows = measure(ImageIO.read(file.toFile()))
            fun check(name: String, macValue: Int, windowsValue: Int, tolerance: Int) {
                if (abs(macValue - windowsValue) > tolerance) failures += "$variant $name: Mac $macValue, Windows $windowsValue (±$tolerance)"
            }
            check("separator → 主题色 ink", mac.themeTitleTop - mac.separatorBeforeTheme, windows.themeTitleTop - windows.separatorBeforeTheme, 3)
            check("说明末行 → separator", mac.separatorBeforePreview - mac.captionBottom, windows.separatorBeforePreview - windows.captionBottom, 3)
            check("separator → 预览 ink", mac.previewLabelTop - mac.separatorBeforePreview, windows.previewLabelTop - windows.separatorBeforePreview, 3)
            check("卡片底 → 分组底", mac.groupBottom - mac.cardsBottom, windows.groupBottom - windows.cardsBottom, 3)
            check("主题色行（separator → separator）", mac.separatorBeforePreview - mac.separatorBeforeTheme,
                windows.separatorBeforePreview - windows.separatorBeforeTheme, 4)
            check("两行合计（separator → 分组底）", mac.groupBottom - mac.separatorBeforeTheme, windows.groupBottom - windows.separatorBeforeTheme, 4)
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private class Layout(
        val separatorBeforeTheme: Int,
        val themeTitleTop: Int,
        val captionBottom: Int,
        val separatorBeforePreview: Int,
        val previewLabelTop: Int,
        val cardsBottom: Int,
        val groupBottom: Int,
    )

    /** 内容区 x 430–1600（2 倍）：墨迹行 = 与该行分组底色（x 1590）差别明显的像素；分隔线 = 整行同色、比上下浅灰一档且没有墨迹。 */
    private fun measure(image: BufferedImage): Layout {
        fun diff(a: Int, b: Int) = abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))
        val top = 560
        val ink = IntArray(image.height) { y ->
            if (y < top) 0 else (430 until 1600).count { x -> diff(image.getRGB(x, y), image.getRGB(1590, y)) > 40 }
        }
        val runs = mutableListOf<IntArray>() // top, bottom, widest
        for (y in top until image.height) {
            if (ink[y] == 0) continue
            val last = runs.lastOrNull()
            if (last != null && last[1] == y - 1) { last[1] = y; last[2] = maxOf(last[2], ink[y]) } else runs += intArrayOf(y, y, ink[y])
        }
        val separators = (top + 6 until image.height - 6).filter { y ->
            val line = image.getRGB(600, y)
            ink[y] == 0 && (600..1560 step 8).all { x -> diff(image.getRGB(x, y), line) <= 6 } &&
                diff(line, image.getRGB(1000, y - 6)) >= 15 && diff(line, image.getRGB(1000, y + 6)) >= 15
        }.let { rows -> rows.filterIndexed { i, y -> i == 0 || rows[i - 1] != y - 1 } } // 2 像素粗的线只取上沿
        val cards = runs.first { it[1] - it[0] > 100 && it[2] > 800 }
        val preview = runs[runs.indexOf(cards) - 1]
        val separatorBeforePreview = separators.last { it < preview[0] }
        val separatorBeforeTheme = separators[separators.indexOf(separatorBeforePreview) - 1]
        val pageBackground = image.getRGB(1500, image.height - 6)
        return Layout(
            separatorBeforeTheme = separatorBeforeTheme,
            themeTitleTop = runs.first { it[0] > separatorBeforeTheme }[0],
            captionBottom = runs.last { it[1] < separatorBeforePreview }[1],
            separatorBeforePreview = separatorBeforePreview,
            previewLabelTop = preview[0],
            cardsBottom = cards[1],
            groupBottom = (cards[1] + 1 until image.height).first { diff(image.getRGB(1500, it), pageBackground) <= 3 },
        )
    }

    /** 读参考图并按 PNG 内嵌的 ICC（iCCP）转成 sRGB；JDK 的 PNG 读取器不做这一步。 */
    private fun readSrgb(path: Path): BufferedImage {
        val (raw, compressed) = ImageIO.createImageInputStream(path.toFile()).use { input ->
            val reader = ImageIO.getImageReaders(input).next()
            try {
                reader.input = input
                val image = reader.read(0)
                val tree = reader.getImageMetadata(0).getAsTree("javax_imageio_png_1.0") as IIOMetadataNode
                val iccp = tree.getElementsByTagName("iCCP").let { if (it.length > 0) it.item(0) as IIOMetadataNode else null }
                image to (iccp?.userObject as? ByteArray)
            } finally {
                reader.dispose()
            }
        }
        if (compressed == null || !raw.colorModel.colorSpace.isCS_sRGB) return raw
        val profile = ICC_Profile.getInstance(inflate(compressed))
        val width = raw.width
        val height = raw.height
        val pixels = raw.getRGB(0, 0, width, height, null, 0, width)
        val raster = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, width, height, 3, null)
        val samples = ByteArray(width * height * 3)
        pixels.forEachIndexed { i, argb ->
            samples[i * 3] = (argb shr 16).toByte()
            samples[i * 3 + 1] = (argb shr 8).toByte()
            samples[i * 3 + 2] = argb.toByte()
        }
        raster.setDataElements(0, 0, width, height, samples)
        val model = ComponentColorModel(ICC_ColorSpace(profile), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE)
        val tagged = BufferedImage(model, raster, false, null)
        return BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also { ColorConvertOp(null).filter(tagged, it) }
    }

    private fun inflate(bytes: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!inflater.finished()) {
            val n = inflater.inflate(buffer)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buffer, 0, n)
        }
        inflater.end()
        return out.toByteArray()
    }
}
