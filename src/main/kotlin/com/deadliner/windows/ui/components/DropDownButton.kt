package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronDown

/**
 * 带文字的下拉按钮（Mac 页面里的 `Menu("卡片排序")`，macOS 默认带边框；Windows 11 DropDownButton）：外观同 [StandardButton]，
 * 文字后面接 12 的下箭头，点按在下方弹出 [entries]（打开时求值）。页面内容里高 24。
 * 命令栏里的扁平菜单按钮用 [MenuButton]。
 */
@Composable
fun DropDownButton(
    text: String,
    entries: () -> List<MenuEntry>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 24.dp,
) {
    DropdownAnchor(entries, modifier) { open, onClick ->
        DropDownTrigger(text, open, onClick, enabled, height, Role.Button)
    }
}

/**
 * [DropDownButton] 和 [LabeledComboBox] 的触发控件。[fillWidth] 为 true 时占满外面给的宽度，文字在左、箭头在右（组合框）；
 * 否则按内容宽。[name] 是无障碍名称（组合框的标签；为 null 时就是显示的文字）。
 */
@Composable
internal fun DropDownTrigger(
    text: String,
    open: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    height: Dp,
    role: Role,
    fillWidth: Boolean = false,
    name: String? = null,
    onKey: (KeyEvent) -> Boolean = { false },
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    val overlay = when {
        enabled && state.pressed -> WinControlColors.subtlePressed(t.isDark)
        enabled && (state.hovered || open) -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    Row(
        Modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface)
            .height(height)
            .clip(shape)
            .background(overlay.compositeOver(t.fieldBg), shape)
            .border(1.dp, t.semantic.separatorColor, shape)
            .hoverable(source, enabled)
            .onKeyEvent(onKey)
            .clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
            .then(if (name != null) Modifier.semantics { contentDescription = name } else Modifier)
            .padding(start = 10.dp, end = 8.dp),
        // 组合框里间距收到 4：英文「Range」+「Selected month」要在 180 宽里放得下（参考图 en/desktop-tasks-*）。
        horizontalArrangement = Arrangement.spacedBy(if (fillWidth) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = DeadlinerType.body,
            color = t.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = fillWidth),
        )
        Icon(Icons.Regular.ChevronDown, null, Modifier.size(12.dp), t.onSurfaceVariant)
    }
}
