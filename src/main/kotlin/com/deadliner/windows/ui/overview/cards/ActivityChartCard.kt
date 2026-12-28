package com.deadliner.windows.ui.overview.cards

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.charts.DayBarChart
import com.deadliner.windows.ui.overview.charts.chartDateTicks

/**
 * 完成活动（Mac `OverviewActivityChart`，OverviewWorkbench.swift:435-451；overview-cards §4.6）：按天的柱状图，点按或拖动选中一天，
 * 下面一行说明跟着变。任务统计传 `title = tr("%@完成活动", workbench.rangePhrase())`。
 * 选中的是日期，换了范围后那一天不在里面就回到提示文字。
 */
@Composable
fun ActivityChartCard(
    days: List<DayCount>,
    modifier: Modifier = Modifier,
    title: String = tr("每日完成"),
) {
    val t = LocalPalette.current
    var selectedDate by remember { mutableStateOf<String?>(null) }
    val selectedIndex = days.indexOfFirst { it.date == selectedDate }.takeIf { it >= 0 }
    OverviewCard(title, modifier, subtitle = OverviewFormats.days(days.size)) {
        val completed = days.filter { it.completed > 0 }
        val description = (listOf(title) + completed.map(::selectionText)).joinToString("\n")
        DayBarChart(
            values = days.map { it.completed.toDouble() },
            ticks = dateTicks(days),
            color = OverviewColors.current.completed,
            height = 220.dp,
            corner = 3.dp,
            modifier = Modifier.semantics { contentDescription = description },
            onSelect = { index -> selectedDate = index?.let(days::getOrNull)?.date },
            selectedIndex = selectedIndex,
        )
        Text(
            selectedIndex?.let { selectionText(days[it]) } ?: tr("点击图表查看每日数量"),
            style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
            color = if (selectedIndex != null) t.onSurface else t.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** 日期原样是 `yyyy-MM-dd`（Mac 直接插值 `day.date`）。 */
private fun selectionText(day: DayCount): String = trGrouped("%@：完成 %lld 项", day.date, day.completed)

private fun dateTicks(days: List<DayCount>): List<Pair<Int, String>> {
    val start = days.firstOrNull()?.let { OverviewDates.date(it.date) } ?: return emptyList()
    val end = OverviewDates.date(days.last().date) ?: return emptyList()
    val index = days.withIndex().associate { (i, day) -> day.date to i }
    return chartDateTicks(start, end).mapNotNull { tick -> index[OverviewPeriod.key(tick.date)]?.let { it to tick.label } }
}
