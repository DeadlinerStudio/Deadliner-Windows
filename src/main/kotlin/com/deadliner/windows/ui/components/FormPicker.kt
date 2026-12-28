package com.deadliner.windows.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 表单里的下拉选择行（Mac 分组表单里默认样式的 `Picker`：设置的「后台同步」、习惯编辑器的「统计范围」；07 gaps C10，全应用只有这一种）：左标签，右边 24 高的 Windows 11 组合框
 * （[DropDownTrigger]，宽 = 最宽选项 + 47），点按、空格、Enter 弹出单选菜单；有键盘焦点时 ↑ / ↓ 直接换到上、下一项。
 * 行高 37.5（参考图 `settings-sync-*` 430.5–468），中线在行顶下方 18。[selected] 不在 [options] 里时显示为空（同 Mac），不改它的值。
 * [options] 用有文字的 [Segment]（与 [SegmentedControl] 同一种写法；图标也会显示在菜单里）。
 */
@Composable
fun <T> FormPickerRow(
    label: String,
    options: List<Segment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    indent: Dp = 0.dp,
) {
    val index = options.indexOfFirst { it.value == selected }
    val width = comboBoxWidth(options.map { it.label.orEmpty() })
    FormLabeledRow(label, modifier.padding(bottom = PickerRowBottomExtra), indent = indent) {
        DropdownAnchor(
            entries = {
                options.map { option ->
                    MenuEntry.Radio(option.label.orEmpty(), selected = option.value == selected, icon = option.icon, onClick = { onSelect(option.value) })
                }
            },
            modifier = Modifier.width(width),
            alignEnd = true,
        ) { open, onClick ->
            DropDownTrigger(
                options.getOrNull(index)?.label.orEmpty(), open, onClick, enabled, height = 24.dp, role = Role.DropdownList,
                fillWidth = true, name = label,
                onKey = { event ->
                    handleSpinKey(
                        event, enabled && index > 0, enabled && index in 0 until options.lastIndex,
                        { onSelect(options[index - 1].value) }, { onSelect(options[index + 1].value) },
                    )
                },
            )
        }
    }
}

private val PickerRowBottomExtra = 1.5.dp
