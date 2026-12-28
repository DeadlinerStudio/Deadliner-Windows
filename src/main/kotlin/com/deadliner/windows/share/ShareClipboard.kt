package com.deadliner.windows.share

import com.deadliner.windows.core.trimSwift
import java.awt.Color
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * 系统剪贴板的文字读写、图片写入（Mac `TaskShareLink.copy` / `fromPasteboard`）。
 * Windows 剪贴板被别的进程占用时 AWT 抛 `IllegalStateException`：写入重试几次，读取失败当作没有文字。
 */
object ShareClipboard {
    private const val WRITE_ATTEMPTS = 5
    private const val RETRY_MILLIS = 40L

    /** 写入文字；重试后仍失败时抛出最后一次的异常（界面按「操作失败」显示）。 */
    fun copy(text: String) = write(StringSelection(text))

    /**
     * 写入图片（05 分享窗口的「拷贝图片」；Mac 写 PNG + TIFF）。[png] 解码后转成不透明 RGB 再写（AWT 把带透明通道的图写成
     * 位图格式时，有的程序会把透明处显示成黑色；粘贴到微信、Office 的效果要在 Windows 上看）。
     * 数据不是图片时抛 `IllegalArgumentException`，剪贴板被占用时同 [copy]。
     */
    fun copyImage(png: ByteArray) = write(ImageSelection(opaqueImage(png)))

    /** PNG → 不透明的 RGB 图（透明处填白）。 */
    internal fun opaqueImage(png: ByteArray): BufferedImage {
        val source = ImageIO.read(ByteArrayInputStream(png)) ?: throw IllegalArgumentException("not an image")
        val result = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB)
        val graphics = result.createGraphics()
        try {
            graphics.drawImage(source, 0, 0, Color.WHITE, null)
        } finally {
            graphics.dispose()
        }
        return result
    }

    private fun write(contents: Transferable) {
        var last: IllegalStateException? = null
        repeat(WRITE_ATTEMPTS) { attempt ->
            try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(contents, null)
                return
            } catch (e: IllegalStateException) {
                last = e
                if (attempt < WRITE_ATTEMPTS - 1) Thread.sleep(RETRY_MILLIS)
            }
        }
        throw last ?: IllegalStateException("clipboard unavailable")
    }

    /** 剪贴板里的文字；没有文字、被占用或无界面环境时为 null。 */
    fun readText(): String? = try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) clipboard.getData(DataFlavor.stringFlavor) as? String else null
    } catch (e: Exception) {
        null
    }

    /** 剪贴板里的分享链接（去首尾空白）；不是链接时为 null（TaskShareLink.swift:193-196）。 */
    fun readShareLink(): String? = readText()?.takeIf(TaskShareLink::isLink)?.trimSwift()
}

/** 剪贴板里的一张图片（只提供 [DataFlavor.imageFlavor]，AWT 按系统写成位图格式）。 */
internal class ImageSelection(private val image: Image) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.imageFlavor

    override fun getTransferData(flavor: DataFlavor): Any =
        if (isDataFlavorSupported(flavor)) image else throw UnsupportedFlavorException(flavor)
}
