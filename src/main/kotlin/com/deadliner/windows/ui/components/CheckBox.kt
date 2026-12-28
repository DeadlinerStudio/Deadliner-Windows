package com.deadliner.windows.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette

/**
 * 带文字的复选框（Mac `Toggle(…).toggleStyle(.checkbox)`；gaps §1.6）：概览「显示逾期」（caption）、复盘导出「深色文字」、
 * 洞察配置「启用月度洞察」（body）、分享窗口的数字与图表（caption）。外观按 Windows 11 CheckBox：圆角 4 的方框，
 * 勾选为强调色底加白勾，未勾选为控件底加 1 宽描边；方框默认 16，对齐参考图（WinUI 是 20）。
 *
 * 整行可点，Tab 聚焦后空格切换；文字单行，放不下时省略（分享窗口的两栏，外面再包 [HelpTooltip]）。文字从 [boxSize] + 5 开始。
 * [label] 为 null 时只有方框，由调用处用 `Modifier.semantics { contentDescription = … }` 给无障碍名称。
 */
@Composable
fun DeadlinerCheckBox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = DeadlinerType.body,
    boxSize: Dp = 16.dp,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    Row(
        modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface)
            .hoverable(source, enabled)
            .toggleable(checked, source, indication = null, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(ControlCornerRadius)
        val accent = LocalControlAccent.current
        val box = if (checked) {
            val factor = if (!enabled) 1f else if (state.pressed) 0.8f else if (state.hovered) 0.9f else 1f
            Modifier.background(accent.copy(alpha = accent.alpha * factor), shape)
        } else {
            val overlay = when {
                enabled && state.pressed -> WinControlColors.subtlePressed(t.isDark)
                enabled && state.hovered -> WinControlColors.subtleHover(t.isDark)
                else -> Color.Transparent
            }
            Modifier.background(overlay.compositeOver(t.fieldBg), shape).border(1.dp, WinControlColors.strongStroke(t.isDark), shape)
        }
        Box(Modifier.size(boxSize).then(box), contentAlignment = Alignment.Center) {
            if (checked) CheckMark(boxSize)
        }
        if (label != null) {
            Text(label, style = textStyle, color = t.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 白勾（16 的方框里 10×8、线宽 1.5；随方框缩放）。 */
@Composable
private fun CheckMark(boxSize: Dp) {
    Canvas(Modifier.size(boxSize * 0.625f, boxSize * 0.5f)) {
        val stroke = boxSize.toPx() * 0.09375f
        val path = Path().apply {
            moveTo(stroke / 2, size.height * 0.5f)
            lineTo(size.width * 0.38f, size.height - stroke / 2)
            lineTo(size.width - stroke / 2, stroke / 2)
        }
        drawPath(path, Color.White, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
