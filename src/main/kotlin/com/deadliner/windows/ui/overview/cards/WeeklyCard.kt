package com.deadliner.windows.ui.overview.cards

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import com.deadliner.windows.ui.overview.charts.CategoryBarChart
import com.deadliner.windows.ui.overview.charts.ChartBarSegment

/** 近 4 周完成（Mac `OverviewWeeklyCard`，OverviewCharts.swift:262-284；overview-cards §4.5）：取 [weeks] 最后 4 个，柱顶标数值。 */
@Composable
fun WeeklyCard(
    weeks: List<DayCount>,
    modifier: Modifier = Modifier,
) {
    val primary = LocalPalette.current.primary
    OverviewCard(tr("近 4 周完成"), modifier) {
        if (weeks.isEmpty()) {
            OverviewEmptyChart()
            return@OverviewCard
        }
        val shown = weeks.takeLast(4)
        val labels = shown.map { OverviewDates.label(it.date, "M/d") }
        val counts = shown.map { groupedString(it.completed) }
        val description = chartDescription(labels.zip(counts.map(::listOf)))
        CategoryBarChart(
            categories = labels,
            stacks = shown.map { listOf(ChartBarSegment(it.completed.toDouble(), primary)) },
            height = 160.dp,
            corner = 6.dp,
            modifier = Modifier.semantics { contentDescription = description },
            barRatio = 0.38f,
            gradient = true,
            topLabels = counts,
        )
    }
}
