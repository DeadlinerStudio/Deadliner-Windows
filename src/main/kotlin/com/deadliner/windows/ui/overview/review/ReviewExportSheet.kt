package com.deadliner.windows.ui.overview.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.FileDialogs
import com.deadliner.windows.platform.FileFilter
import com.deadliner.windows.platform.writeFileAtomically
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsight
import com.deadliner.windows.stores.StatsShareExport
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.DeadlinerCheckBox
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import com.deadliner.windows.ui.overview.OverviewMetrics
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.min
import kotlin.math.roundToInt

object ReviewExportTags {
    const val PREVIEW = "reviewExport.preview"
}

/**
 * 导出月度复盘（Mac `OverviewReviewExport`，OverviewReviewWorkspace.swift:150-211；overview-cards §7.2）：760×720 的 `DeadlinerSheet`，
 * 「完成」在标题行右侧；「深色文字」、选择 / 移除背景图、「保存 PNG」，下面是海报预览。没有「系统分享」和「拷贝图片」（A21 = a、gaps §1.20）。
 * [insight] 传打开时的结果，调用处先按「同一个月」筛过。背景图、文字颜色都不保存，关掉弹窗就没有了。
 *
 * 键盘：Esc = 完成；没有主操作，焦点在按钮外时 Enter 不做事；↑ ↓ PageUp PageDown Home End 滚动预览。
 */
@Composable
fun ReviewExportSheet(
    review: MonthReview,
    insight: MonthlyInsight?,
    fileDialogs: FileDialogs,
    onDismiss: () -> Unit,
) {
    val t = LocalPalette.current
    var darkText by remember { mutableStateOf(true) }
    var background by remember { mutableStateOf<ImageBitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val lineStep = with(LocalDensity.current) { 40.dp.roundToPx() }

    /** 读不出来时也清掉原来的背景、不提示（Mac `NSImage(contentsOf:)` 得到 nil）。 */
    fun chooseBackground() {
        val path = fileDialogs.open(FileFilter.images()) ?: return
        background = loadPosterBackground(path)
    }

    /** 先画好再选位置（同 Mac）；取消时提示不变。 */
    fun save() {
        val png = reviewPosterPng(review, insight, darkText, background)
        if (png == null) {
            message = tr("无法生成复盘图片")
            return
        }
        val target = fileDialogs.save(StatsShareExport.reviewFileName(review.monthStart), FileFilter.png(), "png") ?: return
        message = try {
            writeFileAtomically(target, png)
            tr("已保存复盘图片")
        } catch (e: Exception) {
            System.err.println("[WARN][export] saving the review poster failed: ${e.javaClass.simpleName}")
            tr("保存失败：%@", describeSaveError(e))
        }
    }

    DeadlinerSheet(
        title = tr("导出月度复盘"),
        onDismissRequest = onDismiss,
        width = 760.dp,
        height = 720.dp,
        headerActions = { StandardButton(tr("完成"), onDismiss, height = 28.dp) },
        onPreviewKey = { event ->
            val target = previewScrollTarget(event, scroll.value, scroll.viewportSize, scroll.maxValue, lineStep)
            if (target != null) scope.launch { scroll.scrollTo(target) }
            target != null
        },
    ) {
        Column(
            Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DeadlinerCheckBox(darkText, { darkText = it }, tr("深色文字"))
                StandardButton(tr("选择背景图"), ::chooseBackground, height = OverviewMetrics.buttonHeight)
                if (background != null) StandardButton(tr("移除背景"), { background = null }, height = OverviewMetrics.buttonHeight)
                Spacer(Modifier.weight(1f))
                StandardButton(tr("保存 PNG"), ::save, height = OverviewMetrics.buttonHeight)
            }
            val activity = rememberScrollbarActivity()
            Box(Modifier.weight(1f).fillMaxWidth().revealsScrollbar(activity)) {
                Box(Modifier.fillMaxSize().verticalScroll(scroll).testTag(ReviewExportTags.PREVIEW), contentAlignment = Alignment.TopCenter) {
                    ReviewPoster(review, insight, darkText = darkText, background = background)
                }
                OverlayVerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), activity)
            }
            message?.let {
                Text(it, style = DeadlinerType.body, color = t.onSurfaceVariant, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}

/** 按键对应的滚动位置；不是滚动键、没有可滚的内容时为 null（不消费）。 */
internal fun previewScrollTarget(event: KeyEvent, value: Int, viewport: Int, max: Int, lineStep: Int): Int? {
    if (event.type != KeyEventType.KeyDown || max <= 0) return null
    if (event.isCtrlPressed || event.isAltPressed || event.isShiftPressed || event.isMetaPressed) return null
    val page = (viewport - lineStep).coerceAtLeast(lineStep)
    val target = when (event.key) {
        Key.DirectionDown -> value + lineStep
        Key.DirectionUp -> value - lineStep
        Key.PageDown -> value + page
        Key.PageUp -> value - page
        Key.MoveHome -> 0
        Key.MoveEnd -> max
        else -> return null
    }
    return target.coerceIn(0, max)
}

/** 背景图短边的上限（px）：海报导出时 1240 宽，留一倍余量；再大只是占内存。 */
private const val MAX_BACKGROUND_SHORT_SIDE = 2480

/**
 * 读背景图；读不了、不是 Skia 认识的格式（PNG、JPEG、WebP、GIF、BMP）时为 null。JPEG 的 EXIF 方向由 Skia 转正（有测试）。
 * 特别大的照片先缩小。
 */
internal fun loadPosterBackground(path: Path): ImageBitmap? = try {
    Image.makeFromEncoded(Files.readAllBytes(path)).use { image ->
        val scale = MAX_BACKGROUND_SHORT_SIDE.toFloat() / min(image.width, image.height)
        if (scale >= 1f) return image.toComposeImageBitmap()
        val width = (image.width * scale).roundToInt()
        val height = (image.height * scale).roundToInt()
        Surface.makeRasterN32Premul(width, height).use { surface ->
            val target = Rect.makeWH(width.toFloat(), height.toFloat())
            surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), target, SamplingMode.LINEAR, null, true)
            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
    }
} catch (e: Exception) {
    System.err.println("[WARN][export] background image could not be read: ${e.javaClass.simpleName}")
    null
}

/** `java.nio` 的异常文字常常只有路径，前面加上类名才看得出原因（如 `AccessDeniedException: …`）。 */
private fun describeSaveError(error: Exception): String {
    val name = error.javaClass.simpleName
    val text = error.message?.takeIf { it.isNotBlank() } ?: return name
    return if (error is FileSystemException) "$name: $text" else text
}
