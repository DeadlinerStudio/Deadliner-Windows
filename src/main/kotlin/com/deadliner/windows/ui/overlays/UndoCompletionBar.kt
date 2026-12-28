package com.deadliner.windows.ui.overlays

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.BorderlessButton
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.SwiftEaseOut
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.deadlinerGlass
import com.deadliner.windows.ui.tasks.TaskTags
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkCircle

/**
 * 撤销完成条（Mac `DeadlinerApp.swift:389-407`；01 §2.5.1）：整窗底部居中、距底 76，不随「显示大小」缩放。
 * 「已完成「标题」」（1 秒内连续完成合并成「N 个任务」）+ 无边框按钮「撤销」（Ctrl+Z 由主窗口按键处理）；callout、左右 16、高 38、玻璃胶囊。
 * 进出：从底边滑入 + 淡入，easeOut 0.2 s；消失过程中仍显示最后一次的内容。
 */
@Composable
fun BoxScope.UndoCompletionBar(undo: AppModel.UndoCompletion?, onUndo: () -> Unit) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    var last by remember { mutableStateOf(undo) }
    if (undo != null) last = undo
    val duration = if (reduce) 0 else 200
    AnimatedVisibility(
        visible = undo != null,
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
        enter = slideInVertically(tween(duration, easing = SwiftEaseOut)) { it } + fadeIn(tween(duration, easing = SwiftEaseOut)),
        exit = slideOutVertically(tween(duration, easing = SwiftEaseOut)) { it } + fadeOut(tween(duration, easing = SwiftEaseOut)),
    ) {
        Row(
            Modifier
                .testTag(TaskTags.UNDO_BAR)
                .height(38.dp)
                .deadlinerGlass(CircleShape)
                // 「撤销」是带 8 内边距的 Windows 无边框按钮：右边距与间距各减 8，文字的视觉位置与 Mac 的 16 / 12 相同。
                .padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SymbolIcon(Icons.Filled.CheckmarkCircle, 12f, t.onSurface)
                Text(
                    tr("已完成%@", last?.title.orEmpty()),
                    style = DeadlinerType.callout,
                    color = t.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BorderlessButton(tr("撤销"), onUndo)
        }
    }
}
