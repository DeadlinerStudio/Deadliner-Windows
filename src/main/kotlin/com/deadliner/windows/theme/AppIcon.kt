package com.deadliner.windows.theme

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image

/**
 * 应用图标（Mac `AppIcon` 的 256 px 版，`resources/icons/app-256.png`）。图是满幅的：圆角方块贴着四边，没有 macOS 图标网格的透明边
 * （Mac `AppIcon.appiconset` 的 PNG 也是满幅的，留边是 macOS 绘制应用图标时加的）。托盘、窗口图标（01）照原样用；
 * 05 分享卡片的卡片风格照 Mac `NSApp.applicationIconImage` 的样子按 [MAC_ICON_BODY] 缩进（见 StatsShareCard）。
 */
object AppIcon {
    const val RESOURCE = "icons/app-256.png"

    /**
     * macOS 绘制应用图标时图标主体占画布的比例（图标网格 1024 里主体 824，居中）。参考图 share-natural-cards-summary：
     * 30pt 的框里看得到的图标约 24pt（全面检查复检 screenshots）。
     */
    const val MAC_ICON_BODY = 824f / 1024f

    /** 第一次用到时解码。直接用 Skia：不要求先有 Compose 场景（托盘、窗口图标在界面之前就要）。 */
    val bitmap: ImageBitmap by lazy {
        val stream = AppIcon::class.java.classLoader.getResourceAsStream(RESOURCE) ?: error("missing resource $RESOURCE")
        Image.makeFromEncoded(stream.use { it.readBytes() }).use { it.toComposeImageBitmap() }
    }
}
