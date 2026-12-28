package com.deadliner.windows.share

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 自然高度的上限（px）：再高就不画了（分享长图 3 倍约 4200，复盘海报 2 倍约 1600）。 */
private const val MAX_HEIGHT_PX = 32_000

/**
 * 把 [content] 离屏画成 PNG（Mac `ImageRenderer`）：复盘海报 620 宽 2 倍、分享卡片 360 宽 3 倍（宽 1080）。失败返回 null，
 * 界面显示「无法生成…图片」。
 *
 * [heightDp] 为 null 时用内容在这个宽度下的自然高度（向上取整到整像素）。场景是独立的，不继承界面的 CompositionLocal：
 * 主题、字体等由 [content] 自己提供（海报固定用浅色主题，gaps §2.1-12），「显示大小」也不影响它。
 * 画两帧：组合时注册的效果要到第二帧才生效（与测试的 `OffscreenRenderer` 相同）。
 * 可以在任意线程调用；同一时刻只画一张由调用方保证。
 */
fun renderComposablePng(widthDp: Int, density: Float, heightDp: Int? = null, content: @Composable () -> Unit): ByteArray? = try {
    val width = (widthDp * density).roundToInt()
    val height = heightDp?.let { (it * density).roundToInt() } ?: naturalHeight(width, density, content)
    scene(width, height, density, content) {
        it.render()
        it.render().use { image -> image.encodeToData(EncodedImageFormat.PNG)?.use { data -> data.bytes } }
    }
} catch (e: Exception) {
    System.err.println("[WARN][export] image rendering failed: ${e.javaClass.simpleName}: ${e.message}")
    null
}

/** 宽 [width]、不限高时内容的高度（px）。画布只有 1 高，不为量尺寸分配大图。 */
@OptIn(ExperimentalComposeUiApi::class) // calculateContentSize
private fun naturalHeight(width: Int, density: Float, content: @Composable () -> Unit): Int = scene(width, 1, density, content) {
    it.constraints = Constraints(minWidth = width, maxWidth = width, maxHeight = MAX_HEIGHT_PX)
    it.render()
    val height = ceil(it.calculateContentSize().height.toDouble()).toInt()
    check(height in 1 until MAX_HEIGHT_PX) { "natural height out of range: $height" }
    height
}

private inline fun <T> scene(width: Int, height: Int, density: Float, noinline content: @Composable () -> Unit, block: (ImageComposeScene) -> T): T {
    val scene = ImageComposeScene(width, height, Density(density), content = content)
    try {
        return block(scene)
    } finally {
        scene.close()
    }
}
