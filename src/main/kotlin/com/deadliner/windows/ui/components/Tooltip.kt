package com.deadliner.windows.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.theme.LocalPalette

/**
 * 悬停提示（Mac `.help`，08 §0：Windows 用 Compose TooltipArea）。外观按 Windows 11 工具提示：
 * 浅色 #F9F9F9 / 深色 #2C2C2C 底、细描边、圆角 4、12 号字。
 *
 * [enabled] = false 时不画提示，但 [content] 仍在同一处组合：要临时关掉提示（如按钮的菜单开着时）用它，不要在
 * `HelpTooltip { x() }` 与 `x()` 两个调用点之间切换，那样 [content] 会被销毁重建，焦点、悬停等状态随之丢失。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HelpTooltip(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val t = LocalPalette.current
    TooltipArea(
        tooltip = {
            if (!enabled) return@TooltipArea
            // 悬停提示是系统级浮层，不随「显示大小」缩放（窗口 Density 由 ModalLayer 记下）。
            CompositionLocalProvider(LocalDensity provides (LocalWindowDensity.current ?: LocalDensity.current)) {
                Box(
                    Modifier
                        .background(if (t.isDark) Color(0xFF2C2C2C) else Color(0xFFF9F9F9), RoundedCornerShape(4.dp))
                        .border(1.dp, t.semantic.separatorColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text(text, fontSize = 12.sp, color = t.onSurface)
                }
            }
        },
        modifier = modifier,
        delayMillis = 600,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
        content = content,
    )
}
