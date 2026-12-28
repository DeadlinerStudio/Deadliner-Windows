package com.deadliner.windows.ui.overview.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.MonthCount
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import com.deadliner.windows.ui.overview.OverviewHoverBubble
import com.deadliner.windows.ui.overview.charts.CategoryLineChart
import com.deadliner.windows.ui.overview.charts.ChartBubblePlacement
import com.deadliner.windows.ui.overview.charts.ChartHover
import com.deadliner.windows.ui.overview.charts.ChartHoverBox
import com.deadliner.windows.ui.overview.charts.ChartLine

/**
 * 每月趋势（Mac `OverviewMonthlyCard`，OverviewCharts.swift:189-260；overview-cards §4.4）：近 12 个月 5 条折线。
 * [timings] 每月的超前、提前完成数（键为月初）。
 */
@Composable
fun MonthlyCard(
    months: List<MonthCount>,
    timings: Map<String, Map<CompletionTiming, Int>>,
    modifier: Modifier = Modifier,
) {
    val colors = OverviewColors.current
    var hover by remember { mutableStateOf<ChartHover?>(null) }
    OverviewCard(tr("每月趋势"), modifier, subtitle = tr("近 12 个月")) {
        if (months.isEmpty()) {
            OverviewEmptyChart()
            return@OverviewCard
        }
        fun timing(month: MonthCount, kind: CompletionTiming) = (timings[month.monthStart]?.get(kind) ?: 0).toDouble()
        fun title(month: MonthCount) = OverviewDates.labelKey(month.monthStart, "yyyy年M月")
        fun lines(month: MonthCount) = OverviewChartData.monthlyHover(month, timings[month.monthStart].orEmpty())
        val description = chartDescription(months.map { title(it) to lines(it) })
        ChartHoverBox(
            hover,
            ChartBubblePlacement.RIGHT_OF_LINE,
            bubble = { at -> months.getOrNull(at.index)?.let { OverviewHoverBubble(title(it), lines(it)) } },
        ) {
            CategoryLineChart(
                categories = months.map { OverviewDates.labelKey(it.monthStart, "M月") },
                lines = listOf(
                    ChartLine(tr("任务总数"), colors.pending, months.map { it.total.toDouble() }),
                    ChartLine(tr("已完成"), colors.completed, months.map { it.completed.toDouble() }),
                    ChartLine(tr("逾期完成"), colors.overdue, months.map { it.overdueCompleted.toDouble() }),
                    ChartLine(tr("超前完成"), colors.ahead, months.map { timing(it, CompletionTiming.AHEAD) }),
                    ChartLine(tr("提前完成"), colors.early, months.map { timing(it, CompletionTiming.EARLY) }),
                ),
                height = 200.dp,
                modifier = Modifier.semantics { contentDescription = description },
                hoveredIndex = hover?.index,
                onHover = { hover = it },
            )
        }
    }
}
