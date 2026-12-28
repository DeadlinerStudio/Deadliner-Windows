package com.deadliner.windows.ui.overview.cards

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.charts.CategoryBarChart
import com.deadliner.windows.ui.overview.charts.ChartBarSegment
import com.deadliner.windows.ui.overview.charts.ChartLegendItem
import com.deadliner.windows.ui.overview.charts.ChartMetrics

/**
 * 近期趋势的分段柱（Mac `OverviewRecentTimingChart`，OverviewCharts.swift:369-400；overview-cards §4.7）：最近 7 天，高 120（含图例），
 * 每天从下往上是已完成、提前完成、超前完成。没有卡片外框（放在总览的「近期趋势」卡里）。[timings] 键为日期。
 * 没有空状态：[days] 为空时只剩 120 高的空白（同 Mac）。
 */
@Composable
fun RecentTimingChart(
    days: List<DayCount>,
    timings: Map<String, Map<CompletionTiming, Int>>,
    modifier: Modifier = Modifier,
) {
    val colors = OverviewColors.current
    val legend = listOf(
        ChartLegendItem(tr("已完成"), colors.completed),
        ChartLegendItem(tr("提前完成"), colors.early),
        ChartLegendItem(tr("超前完成"), colors.ahead),
    )
    val counts = days.map { day -> OverviewChartData.split(day.completed, timings[day.date]).let { listOf(it.plain, it.early, it.ahead) } }
    val labels = days.map { OverviewDates.label(it.date, "E") }
    val description = chartDescription(labels.zip(counts.map { day -> legend.zip(day) { item, n -> "${item.label} ${groupedString(n)}" } }))
    CategoryBarChart(
        categories = labels,
        stacks = counts.map { day -> legend.zip(day) { item, n -> ChartBarSegment(n.toDouble(), item.color) } },
        height = 120.dp,
        corner = 3.dp,
        modifier = modifier.semantics { contentDescription = description },
        legend = legend,
        legendSpacing = ChartMetrics.legendSpacingRecent,
    )
}
