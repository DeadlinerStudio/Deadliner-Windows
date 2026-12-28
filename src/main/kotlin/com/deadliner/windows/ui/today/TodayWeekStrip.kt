package com.deadliner.windows.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.TodayPlan

/**
 * 完整样式的「接下来 7 天」（Mac `TodayWeekStrip`，Features/Today/TodayExtras.swift:409-453）。
 *
 * 小标题「接下来 7 天」+ 说明「每天到期的任务」，下面是浅色底板（`Modifier.todayPanel()`）里底对齐、间距 8 的 7 列，各列等宽：
 * - 数量（caption SemiBold、等宽数字、正文色；为 0 时是一个空格，保留行高）；
 * - 柱子：高 `6 + 40 × 数量 / 峰值`（峰值至少为 1），圆角 3；有任务时今天用第三色（橙）、其他天用主题色，没有任务时
 *   次要文字色 × 0.15；
 * - 标题 `TodayPlan.weekLabel`（caption、一行；今天用正文色，其他天次要文字色）。
 * 三行间距 5。每列对读屏是一句「%@ %lld 个任务到期」（Mac `accessibilityElement(children: .ignore)`：列合并、两行文字不单独读）。不可点，柱高变化不做动画。
 *
 * [days] 来自 `TodayPlan.week(tasks, now, zone)`。
 */
@Composable
fun TodayWeekStrip(days: List<TodayPlan.DayLoad>, modifier: Modifier = Modifier) {
    val peak = maxOf(1, days.maxOfOrNull { it.count } ?: 0)
    Column(modifier.testTag(TodayExtrasTags.WEEK), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TodaySectionTitle(tr("接下来 7 天"), detail = tr("每天到期的任务"))
        Row(
            Modifier.todayPanel(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            days.forEachIndexed { index, day -> WeekColumn(day, index, peak, Modifier.weight(1f)) }
        }
    }
}

/** 柱子的高度（TodayExtras.swift:434）：`6 + 40 × count / peak`。 */
internal fun weekBarHeight(count: Int, peak: Int): Dp = (6f + 40f * count / maxOf(1, peak)).dp

@Composable
private fun WeekColumn(day: TodayPlan.DayLoad, index: Int, peak: Int, modifier: Modifier) {
    val t = LocalPalette.current
    val label = TodayPlan.weekLabel(day.day, index)
    val captionStyle = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight)
    val fill = when {
        day.count == 0 -> t.onSurfaceVariant.opacity(0.15f)
        index == 0 -> t.tertiary
        else -> t.primary
    }
    Column(
        modifier
            .testTag(TodayExtrasTags.WEEK_COLUMN + index)
            .semantics(mergeDescendants = true) { contentDescription = tr("%@ %lld 个任务到期", label, day.count) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            if (day.count > 0) "${day.count}" else " ",
            style = captionStyle.weight(FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"),
            color = t.onSurface,
            modifier = Modifier.clearAndSetSemantics {},
            maxLines = 1,
        )
        Box(
            Modifier
                .testTag(TodayExtrasTags.WEEK_BAR + index)
                .fillMaxWidth()
                .height(weekBarHeight(day.count, peak))
                .background(fill, RoundedCornerShape(3.dp)),
        )
        Text(
            label,
            style = captionStyle,
            modifier = Modifier.clearAndSetSemantics {},
            color = if (index == 0) t.onSurface else t.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
