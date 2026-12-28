package com.deadliner.windows.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFrom
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.BorderlessButton
import com.deadliner.windows.ui.components.ControlCornerRadius
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.focusVisualInset
import com.deadliner.windows.ui.components.rememberControlState
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDatePicker
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronRight
import java.time.LocalDate
import java.time.ZonedDateTime

// 设置各分类共用的表单行。行与行之间由调用方放 `FormDivider()`。
// 普通开关、下拉、文本行在 `ui/components`（`FormToggleRow`、`FormPickerRow`、`FormTextFieldRow`）。

/** 独立成行的说明文字（Mac `Text(…).font(.caption).foregroundStyle(.secondary)`）：caption、次要色、可换行；一行时行高 36，每多一行加 13。 */
@Composable
fun FormCaptionRow(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.onSurfaceVariant) {
    FormRow {
        Text(
            text,
            style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
            color = color,
            modifier = modifier.padding(vertical = SettingsRowMetrics.textRowPadding),
        )
    }
}

/**
 * 折叠行（Mac `DisclosureGroup`，托盘「概况数据」）：行高 44，[indent] 处是 12 的「›」，展开时转 90°（0.2 秒，减少动态效果时直接转），
 * 后面是文字。整行可点，Enter / 空格切换。展开后的内容由调用方接在下面（子行不再额外缩进，子行之间没有分隔线）。
 */
@Composable
fun FormDisclosureRow(label: String, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, indent: Dp = 16.dp) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val angle by animateFloatAsState(if (expanded) 90f else 0f, if (LocalReduceMotion.current) snap() else tween(200))
    Row(
        modifier
            .fillMaxWidth()
            .focusVisualInset(state.focused, t.onSurface) // 分组会裁掉行外的框
            .clickable(source, indication = null, role = Role.Button, onClick = onToggle)
            .semantics { if (expanded) collapse { onToggle(); true } else expand { onToggle(); true } }
            .heightIn(min = FormDisclosureRowHeight)
            .padding(start = FormMetrics.rowPadding + indent, end = FormMetrics.rowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Regular.ChevronRight, null, Modifier.size(12.dp).rotate(angle), t.onSurfaceVariant)
        Text(label, style = DeadlinerType.body, color = t.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 颜色行（Mac `ColorPicker(supportsOpacity: false)`，「状态颜色」）：行高 44，右边 48×24 的色块（圆角 4、描边、内边 3），点按调 [onPick]
 * （调用方用 `AppModel.colorDialogs` 打开选色）。[onReset] 非空时色块后面跟无边框的「恢复默认」。
 */
@Composable
fun FormColorRow(label: String, color: Color, onPick: () -> Unit, modifier: Modifier = Modifier, onReset: (() -> Unit)? = null) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    FormLabeledRow(label, modifier, minHeight = FormButtonRowHeight) {
        Box(
            Modifier
                .focusVisual(state.focused, t.onSurface)
                .size(48.dp, 24.dp)
                .background(if (state.hovered) WinControlColors.fillHover(t.isDark) else WinControlColors.fill(t.isDark), shape)
                .border(1.dp, WinControlColors.stroke(t.isDark), shape)
                .clickable(source, indication = null, role = Role.Button, onClick = onPick)
                .semantics { contentDescription = label }
                .padding(3.dp),
        ) {
            Box(Modifier.fillMaxSize().background(color, RoundedCornerShape(2.dp)))
        }
        if (onReset != null) BorderlessButton(tr("恢复默认"), onReset, height = 24.dp)
    }
}

/**
 * 一天里的时刻（Mac `LabeledContent(…) { DeadlinerDatePicker(..., components: .time) }`，SettingsView.swift:609-618）：每日概览「弹出时间」、
 * 每日摘要「推送时间」、习惯提醒「白天时间」。[minutes] 是 0 点起的分钟数，换算见 [BriefFixedTime]（超出范围时显示当前时刻）。
 * 结构与任务编辑器的 `OptionalDateRow`（同为 `LabeledContent` + `DeadlinerDatePicker`）相同，几何也照它：胶囊上 6、下 10，
 * 行高 42；标题按基线定位，基线到行顶 23（编辑器参考图实测，见 `ui/tasks/editor/TaskEditorSheet.kt` 的 `OptionalDateRow`）。
 * 区别是这里的值必填（Mac 绑定的是非可选 `Date`），面板里没有「不设时间」。[pickerTag] 是选择器的测试标签。
 */
@Composable
internal fun TimeRow(label: String, minutes: Int, pickerTag: String, onMinutesChange: (Int) -> Unit) {
    val t = LocalPalette.current
    val clock = LocalClock.current
    val zone = clock.zone
    val today = LocalDate.now(clock)
    Row(Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label,
            style = DeadlinerType.body,
            color = t.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).paddingFrom(FirstBaseline, before = TimeRowLabelBaseline),
        )
        Box(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
            DeadlinerDatePicker(
                selection = BriefFixedTime.selection(minutes, today, zone) ?: ZonedDateTime.now(clock),
                onSelectionChange = { picked -> picked?.let { onMinutesChange(BriefFixedTime.minutes(it)) } },
                modifier = Modifier.testTag(pickerTag),
                mode = DatePickerMode.TIME,
                allowsNone = false,
                zone = zone,
            )
        }
    }
}

/** [TimeRow] 标题的基线到行顶的距离（同编辑器日期行）。 */
private val TimeRowLabelBaseline = 23.dp

/** 折叠行收起时的高度（Mac 探针实测）。 */
internal val FormDisclosureRowHeight = 44.dp

/** 只有一个按钮、或 `HStack { 文字; 按钮 }`、颜色块的行（Mac 探针实测）。`LabeledContent { Button }` 的行见 [FormLabeledButtonRowHeight]。 */
internal val FormButtonRowHeight = 44.dp

/**
 * `LabeledContent("…") { Button(…) }` 的行是 40（与分段控件行 [SettingsRowMetrics.segmentedRowHeight] 相同）：
 * 「导出备份」「导入备份」（SettingsView.swift:697-701）、「新手引导」（:781）、托盘「自定义范围」（:429）。
 * 参考图 settings-backup-*、settings-about-* 实测（全面检查复检 screenshots）。用 [FormLabeledButtonRow]。
 */
internal val FormLabeledButtonRowHeight = 40.dp

/**
 * `LabeledContent { Button }` 的行：高 [FormLabeledButtonRowHeight]，与分段控件行一样内容中线在行顶下方 18、底下多留
 * [SettingsRowMetrics.segmentedRowBottomExtra]（参考图 settings-backup-*：文字、按钮的中线在组顶下方 18 与 59）。
 */
@Composable
internal fun FormLabeledButtonRow(label: String, trailing: @Composable RowScope.() -> Unit) = FormLabeledRow(
    label,
    Modifier.padding(bottom = SettingsRowMetrics.segmentedRowBottomExtra),
    minHeight = FormLabeledButtonRowHeight - SettingsRowMetrics.segmentedRowBottomExtra,
    trailing = trailing,
)
