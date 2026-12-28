package com.deadliner.windows.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusRecords
import com.deadliner.windows.stores.FocusStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.SpinButtons
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.handleSpinKey

/**
 * 调整专注时长（Mac `FocusAdjustSheet`，Features/Focus/FocusView.swift:44-81）：宽 320，「N 分钟」+ 步进钮，只能改短
 * （上限、可否保存见 `FocusRecords`）。[onSave] 收到新的分钟数，由页面先关弹窗、再调 `FocusStore.adjust`。
 *
 * Enter = 保存（不能保存时不触发，A16）、Esc = 取消；打开后直接按上下方向键就能步进（数字不能直接输入，同 Mac `Stepper`）。
 * 按钮放在应用统一的弹窗底栏里（Mac 是内容里靠右的一行）。
 */
@Composable
fun FocusAdjustSheet(session: FocusStore.Session, onSave: (minutes: Int) -> Unit, onCancel: () -> Unit) {
    val max = FocusRecords.maxAdjustMinutes(session)
    var minutes by remember(session.id) { mutableIntStateOf(max) }
    val canSave = FocusRecords.canSaveAdjustment(session, minutes)
    val save = { onSave(minutes) }
    fun step(delta: Int) {
        minutes = (minutes + delta).coerceIn(1, max)
    }
    DeadlinerSheet(
        title = null,
        onDismissRequest = onCancel,
        width = 320.dp,
        primaryEnabled = canSave,
        onPrimary = save,
        onPreviewKey = { handleSpinKey(it, upEnabled = minutes < max, downEnabled = minutes > 1, onUp = { step(1) }, onDown = { step(-1) }) },
        footer = {
            StandardButton(tr("取消"), onCancel, minWidth = DialogButtonMinWidth)
            AccentButton(tr("保存"), save, enabled = canSave, minWidth = DialogButtonMinWidth)
        },
    ) {
        val t = LocalPalette.current
        val title = tr("调整专注时长")
        Column(
            Modifier.fillMaxWidth().semantics { paneTitle = title }.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight),
                color = t.onSurface,
            )
            Text(session.plainTitle, style = DeadlinerType.body, color = t.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("%lld 分钟", minutes), style = DeadlinerType.title3.copy(fontFeatureSettings = "tnum"), color = t.onSurface, maxLines = 1)
                SpinButtons({ step(1) }, { step(-1) }, upEnabled = minutes < max, downEnabled = minutes > 1)
            }
            Text(FocusRecords.adjustFootnote(session), style = DeadlinerType.caption, color = t.onSurfaceVariant)
        }
    }
}
