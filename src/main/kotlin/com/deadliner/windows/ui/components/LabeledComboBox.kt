package com.deadliner.windows.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import kotlin.math.ceil

/** 组合框比最宽的选项文字宽多少（Mac 弹出按钮实测：「全部时间」52 + 47 = 99）。 */
private val ComboBoxExtraWidth = 47.dp

/** 组合框的宽度：最宽的选项 + [ComboBoxExtraWidth]（[LabeledComboBox]、[FormPickerRow] 共用），换选项时宽度不变。 */
@Composable
internal fun comboBoxWidth(labels: List<String>): Dp {
    val style = DeadlinerType.body
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(labels, style, density, measurer) {
        val widest = labels.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } ?: 0
        with(density) { ceil(widest.toDp().value).dp } + ComboBoxExtraWidth
    }
}

/**
 * 左侧带标签的组合框（Mac `Picker("范围", selection:) { … }.frame(width: 180)`，任务统计的「范围」；overview-page §7.1）：
 * 标签 + 间距 8 + 组合框在 [width] 宽的框里居中（参考图 zh 两侧有空白）；组合框宽 = 最宽选项 + 47、高 24，放不下时收窄、文字省略。
 * 点按弹出单选菜单；组合框有键盘焦点时 ↑ / ↓ 直接切到上、下一项，同 [FormPickerRow]。
 */
@Composable
fun <T> LabeledComboBox(
    label: String,
    options: List<Segment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 180.dp,
    enabled: Boolean = true,
) {
    val t = LocalPalette.current
    val index = options.indexOfFirst { it.value == selected }
    val style = DeadlinerType.body
    val buttonWidth = comboBoxWidth(options.map { it.label.orEmpty() })
    Row(
        modifier.width(width),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 标签已是组合框的无障碍名称，不重复朗读。
        Text(label, style = style, color = t.onSurface, maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics { })
        DropdownAnchor(
            entries = { options.map { option -> MenuEntry.Radio(option.label.orEmpty(), selected = option.value == selected, icon = option.icon, onClick = { onSelect(option.value) }) } },
            modifier = Modifier.weight(1f, fill = false).width(buttonWidth),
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
