package com.deadliner.windows.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens

/**
 * 颜色色板的一个圆点（Mac `ColorSwatch`，`Features/Habits/HabitEditorSheet.swift:215-234`；习惯编辑器与分类表单共用）：直径 24 的实心圆，
 * 选中时外面有一圈 `t.onSurface` 的环（外径 32、线宽 2.5，与圆点之间露出 1.5 的底色）。环不占布局，父级不要裁剪。
 * [hex] 解析不了时用主色。无障碍名称「颜色 %@」；可以用 Tab 聚焦，空格 / Enter 选中；焦点圈只给键盘焦点画（鼠标点过不留）。
 */
@Composable
fun ColorSwatch(hex: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = LocalPalette.current
    val m = Tokens.Spacing.ColorSwatch
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    // 同 [focusVisual]：鼠标按下也会让圆点获得焦点，焦点圈只在键盘输入模式下画（规格 08 Q14，复审 ui-parity/0）。
    val ring = state.focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val color = categoryColor(hex, t.primary)
    Box(
        modifier
            // 不用 `alpha`：它按边界裁剪，会切掉环。
            .then(if (enabled) Modifier else Modifier.groupAlpha(DisabledAlpha))
            .size(m.size.dp)
            .drawBehind {
                drawCircle(color)
                val radius = size.minDimension / 2
                val outset = if (selected) m.ringOutset.dp.toPx() else 0f
                if (selected) {
                    val width = m.ringWidth.dp.toPx()
                    drawCircle(t.onSurface, radius + outset - width / 2, style = Stroke(width))
                }
                // 键盘焦点框同 [focusVisual]（外 3 处、2 宽），选中时画在环的外面，不和环叠在一起。
                if (ring) drawCircle(t.onSurface, radius + outset + 2.dp.toPx(), style = Stroke(2.dp.toPx()))
            }
            .clip(CircleShape)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = tr("颜色 %@", hex)
                this.selected = selected
            },
    )
}
