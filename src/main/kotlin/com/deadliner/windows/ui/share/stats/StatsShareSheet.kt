package com.deadliner.windows.ui.share.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.FileDialogs
import com.deadliner.windows.platform.FileFilter
import com.deadliner.windows.platform.writeFileAtomically
import com.deadliner.windows.share.ShareClipboard
import com.deadliner.windows.stores.StatsShareData
import com.deadliner.windows.stores.StatsShareExport
import com.deadliner.windows.stores.StatsShareSettings
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import com.deadliner.windows.ui.components.softShadow
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Copy
import io.github.composefluent.icons.regular.ArrowDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object StatsShareSheetMetrics {
    val width = 940.dp
    val height = 760.dp
}

/** The data is the immutable snapshot taken when the user chose Share. */
@Composable
fun StatsShareSheet(data: StatsShareData, settings: SettingsStore, fileDialogs: FileDialogs, onDismiss: () -> Unit) {
    DeadlinerSheet(null, onDismiss, width = StatsShareSheetMetrics.width, height = StatsShareSheetMetrics.height) {
        StatsShareSheetContent(data, settings, fileDialogs, onDismiss, Modifier.fillMaxSize())
    }
}

@Composable
fun StatsShareSheetContent(
    data: StatsShareData,
    settings: SettingsStore,
    fileDialogs: FileDialogs,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    controlsScroll: ScrollState = rememberScrollState(),
    copyImage: (png: ByteArray) -> Unit = ShareClipboard::copyImage,
) {
    val t = LocalPalette.current
    val revision by settings.revision.collectAsState()
    val layout = remember(settings, revision) { StatsShareSettings.layout(settings) }
    val style = remember(settings, revision) { StatsShareSettings.style(settings) }
    val palette = remember(settings, revision) { StatsShareSettings.palette(settings) }
    val options = remember(settings, revision, data.isAllTime) { StatsShareSettings.options(settings, layout, data.isAllTime) }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun export(copy: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val png = withContext(Dispatchers.Default) { statsShareCardPng(data, layout, style, palette, options) }
                if (png == null) {
                    message = tr("无法生成图片")
                } else if (copy) {
                    withContext(Dispatchers.IO) { copyImage(png) }
                    message = tr("已拷贝图片，可以直接粘贴到聊天或文档里。")
                } else {
                    val path = fileDialogs.save(StatsShareExport.fileName(data.title), FileFilter.png(), "png") ?: return@launch
                    withContext(Dispatchers.IO) { writeFileAtomically(path, png) }
                    message = tr("已存储到「%@」。", path.fileName.toString())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val reason = e.localizedMessage ?: e.javaClass.simpleName
                message = if (copy) tr("操作失败（%@）", reason) else tr("存储失败：%@", reason)
            } finally {
                busy = false
            }
        }
    }

    val divider = if (t.isDark) Color.White.copy(alpha=.1f) else Color.Black.copy(alpha=.1f)
    Column(modifier.size(StatsShareSheetMetrics.width, StatsShareSheetMetrics.height).background(t.groupBg)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(tr("分享任务统计"), style = DeadlinerType.title2.withLineHeight(DeadlinerType.title2LineHeight).copy(fontWeight = FontWeight.Bold), color = t.onSurface)
                Text(data.title + " · " + data.span, style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurfaceVariant)
            }
            StandardButton(tr("完成"), onDone, height = 28.dp)
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(divider))
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                ShareScrollBox(rememberScrollState(), Modifier.weight(1f).fillMaxWidth().background(t.onSurface.opacity(.04f))) {
                    val shape = RoundedCornerShape(18.dp)
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.TopCenter) {
                        val duration = if (LocalReduceMotion.current) 0 else 200
                        AnimatedContent(layout, transitionSpec = {
                            val easing = CubicBezierEasing(.42f, 0f, .58f, 1f)
                            (fadeIn(tween(duration, easing = easing)) togetherWith fadeOut(tween(duration, easing = easing)))
                                .using(SizeTransform(clip = false) { _, _ -> tween(duration, easing = easing) })
                        }, contentAlignment = Alignment.TopCenter, label = "Share layout") { displayed ->
                            val displayedOptions = if (displayed == layout) options else StatsShareSettings.options(settings, displayed, data.isAllTime)
                            StatsShareCard(data, displayed, style, palette, displayedOptions,
                                Modifier.softShadow(shape, Color.Black.copy(alpha = .18f), radius = 16.dp, y = 6.dp).clip(shape))
                        }
                    }
                }
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(divider))
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(message ?: tr("图片宽 1080 像素，不包含任务标题。"), style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant,
                        maxLines = 2, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    StandardButton(tr("拷贝图片"), { export(true) }, enabled = !busy, icon = Icons.Regular.Copy, height = 30.dp)
                    StandardButton(tr("存储为 PNG…"), { export(false) }, enabled = !busy, icon = Icons.Regular.ArrowDownload, height = 30.dp)
                }
            }
            Spacer(Modifier.fillMaxHeight().width(1.dp).background(divider))
            ShareScrollBox(controlsScroll, Modifier.width(308.dp).fillMaxHeight()) {
                ShareOptions(data, settings, layout, style, palette, options)
            }
        }
    }
}

@Composable
private fun ShareScrollBox(scroll: ScrollState, modifier: Modifier, content: @Composable () -> Unit) {
    val activity = rememberScrollbarActivity()
    Box(modifier.revealsScrollbar(activity)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) { content() }
        OverlayVerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), activity)
    }
}
