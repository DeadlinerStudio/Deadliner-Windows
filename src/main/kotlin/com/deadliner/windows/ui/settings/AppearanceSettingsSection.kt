package com.deadliner.windows.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.tasks.LocalTaskCardDisplay
import com.deadliner.windows.ui.tasks.TaskCardDisplay

@Composable
fun AppearanceSettingsSection(model: AppModel) {
    val settings = model.settings
    val prefs = rememberAppearancePrefs(settings)
    val version by settings.revision.collectAsState()
    FormGroup(header = tr("外观")) {
        FormPickerRow(tr("深浅色"), Appearance.entries.map { Segment(it, label = it.title) }, prefs.appearance,
            { settings.putString(Appearance.STORAGE_KEY, it.storageValue) })
        FormDivider()
        SettingsSegmentRow(tr("顶部浮光"), GlowStyle.entries.map { Segment(it, label = it.displayName) }, prefs.glowStyle) {
            settings.putString(Tokens.GlowStyle.storageKey, it.storageValue)
        }
        FormDivider()
        FormToggleRow(tr("衬线字体"), prefs.fontSerif, { settings.putBoolean(AppearancePrefs.FONT_SERIF_KEY, it) })
        FormDivider()
        FormPickerRow(tr("显示大小"), DisplayScale.entries.map { Segment(it, label = it.title) }, prefs.displayScale,
            { settings.putString(Tokens.DisplayScale.storageKey, it.storageValue) })
        FormDivider()
        FormCaptionRow(tr("整体缩放主窗口的侧栏和页面内容；设置窗口与弹窗保持系统大小。"))
        FormDivider()
        // 这两行在 Mac 是分组 Form 的普通行（SettingsView.swift:560-573），系统另加上下约 10 的行内边距（screenshots/1）。
        FormRow(Modifier.padding(vertical = SettingsRowMetrics.textRowPadding)) {
            ThemeColorGrid(prefs.accent) { settings.putString(Tokens.ThemeAccent.storageKey, it.storageValue) }
        }
        FormDivider()
        FormRow(Modifier.padding(vertical = SettingsRowMetrics.textRowPadding)) {
            CompositionLocalProvider(LocalTaskCardDisplay provides remember(settings, version) { TaskCardDisplay.read(settings) }) {
                TaskStatusPreview(listOf(IndicatorStatus.UNDERGO, IndicatorStatus.NOT_STARTED))
            }
        }
    }
}

@Composable
internal fun <T> SettingsSegmentRow(label: String, choices: List<Segment<T>>, value: T, onSelect: (T) -> Unit) {
    FormLabeledRow(label, Modifier.padding(bottom = SettingsRowMetrics.segmentedRowBottomExtra),
        minHeight = SettingsRowMetrics.segmentedRowHeight - SettingsRowMetrics.segmentedRowBottomExtra) {
        SegmentedControl(choices, value, onSelect, Modifier.semantics { contentDescription = label }, height = 24.dp, equalWidths = true)
    }
}

@Composable
private fun ThemeColorGrid(selected: ThemeAccent, onSelect: (ThemeAccent) -> Unit) {
    val t = LocalPalette.current
    // Mac `.font(.caption)` 一行 13（[DeadlinerType.captionLineHeight]）；Compose 默认按字体排行框，色块名和说明每行矮 1。
    val caption = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 13pt 正文 Mac 一行 16；中文回退字体的行框更高，不固定的话中文下整组下移 2–3 像素（2x）。
        Text(tr("主题色"), color = t.onSurface, style = DeadlinerType.body.withLineHeight(16.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val count = ((maxWidth + 8.dp) / 68.dp).toInt().coerceIn(1, ThemeAccent.entries.size)
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemeAccent.entries.chunked(count).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { accent ->
                            val current = accent == selected
                            val title = accent.displayName
                            val label = tr("主题色 %@", title)
                            // Mac `.buttonStyle(.plain)`（SettingsView.swift:809-824）：悬停、按下都不画底色；键盘焦点照 Windows 画焦点框。
                            val source = remember { MutableInteractionSource() }
                            val focused by source.collectIsFocusedAsState()
                            Column(Modifier.weight(1f).focusVisual(focused, t.onSurface)
                                .selectable(current, source, indication = null, role = Role.RadioButton, onClick = { onSelect(accent) })
                                .semantics { contentDescription = label }.padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                    if (current) Box(Modifier.requiredSize(32.dp).border(2.5.dp, t.onSurface, CircleShape))
                                    Box(Modifier.size(24.dp).background(accent.color(t.isDark) ?: DeadlinerPalette.of(t.isDark).primary, CircleShape))
                                }
                                Text(title, style = caption, color = if (current) t.onSurface else t.onSurfaceVariant)
                            }
                        }
                        repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        // 英文说明里的弯引号是回退字体，单用行高仍会把那一行撑高 1，多行说明用 FixedLineText。
        FixedLineText(tr("「经典」与手机配色一致；其他主题会改变主色与系统控件的颜色；状态色在「任务卡片 → 状态颜色」中单独设置。"),
            style = caption, lineHeight = DeadlinerType.captionLineHeight, color = t.onSurfaceVariant)
    }
}

