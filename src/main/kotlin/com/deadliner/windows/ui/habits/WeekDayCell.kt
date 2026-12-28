package com.deadliner.windows.ui.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.stores.HabitPage
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.rememberControlState

/** 星期文字一行的高度：SwiftUI 11.5pt 一行 14（参考图 `habits-*`：圆环底 136 + 18 + 14 + 6 = 日期圆顶 174）。 */
private val WeekdayLineHeight = 14.dp

/** 几号一行的高度（13.5pt）；在 36 的圆里居中，只为不随中文回退字体变。 */
private val DayLineHeight = 16.dp

/**
 * 一周日期条的一格（Mac `WeekDayCell`，Features/Habits/HabitsView.swift:327-357）：宽 48，上面星期（11.5，今天用主色 SemiBold），
 * 隔 6 是 36 的圆：选中时主色实心、白字，否则是当天完成度的小圆环（主色 70%、线宽 2.5、圆头，从 12 点顺时针；完成度 0 时不画）。
 * 描边的中线落在 36 的圆周上，外缘 38.5，**不内缩**（与 [ProgressRing] 不同；参考图弧的外缘在圆心 + 19.25）。小圆环没有动画（同 Mac）。
 *
 * [onSelect] 为 null 时不能点。整格都是点按区，可以用 Tab 聚焦，空格 / Enter 选中；悬停、按下时没选中的圆有一层浅底
 * （Windows 的手感，Mac 的 `.plain` 按钮没有）。与「今天」页的 `TodayWeekStrip` 是两回事。
 */
@Composable
internal fun WeekDayCell(cell: HabitPage.WeekCell, onSelect: (() -> Unit)?, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val interactive = if (onSelect == null) {
        Modifier
    } else {
        Modifier.hoverable(source).clickable(source, indication = null, role = Role.Button, onClick = onSelect)
    }
    Column(
        modifier
            .testTag(HabitsPageTags.day(cell.date))
            .focusVisual(state.focused, t.onSurface, 8.dp)
            .width(48.dp)
            .then(interactive)
            .semantics(mergeDescendants = true) { selected = cell.isSelected },
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            cell.weekday,
            style = DeadlinerType.subheadline
                .copy(fontSize = 11.5.sp, fontWeight = if (cell.isToday) FontWeight.SemiBold else FontWeight.Normal)
                .withLineHeight(WeekdayLineHeight),
            color = if (cell.isToday) t.primary else t.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        val tint = when {
            onSelect == null || cell.isSelected -> Color.Transparent
            state.pressed -> WinControlColors.subtlePressed(t.isDark)
            state.hovered -> WinControlColors.subtleHover(t.isDark)
            else -> Color.Transparent
        }
        Box(
            Modifier.size(36.dp).drawBehind {
                if (cell.isSelected) {
                    drawCircle(t.primary)
                    return@drawBehind
                }
                if (tint != Color.Transparent) drawCircle(tint)
                // Compose 的圆头在扫过 0° 时仍会画出一个点，SwiftUI `trim(to: 0)` 什么也不画。
                if (cell.fraction > 0) {
                    drawArc(
                        t.primary.opacity(0.7f), -90f, (360 * cell.fraction).toFloat(), useCenter = false,
                        topLeft = Offset.Zero, size = size, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                cell.dayOfMonth,
                style = DeadlinerType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold).withLineHeight(DayLineHeight),
                color = if (cell.isSelected) Color.White else t.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
