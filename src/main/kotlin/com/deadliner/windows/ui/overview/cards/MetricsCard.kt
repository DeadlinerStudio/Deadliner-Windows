package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.OverviewEmptyChart

private val MetricGap = 10.dp
private val MetricShape = RoundedCornerShape(14.dp)

/** 圆体 22 Bold 一行的高度（参考图：一格 84 = 12 + 13 + 4 + 26 + 4 + 13 + 12）。 */
private val MetricValueLineHeight = 26.dp

/**
 * 一个指标：[delta] 是第三行的差值文字（没有变化时为 null），[worse] 时用错误色。
 * 完成率没有好坏（Mac 的 `improving` 只看整数差值，百分点差值没有传），始终是次要色。
 */
private class Metric(val title: String, val value: String, val tint: Color, val delta: String? = null, val worse: Boolean = false)

private fun signed(delta: Int): String? = if (delta == 0) null else if (delta > 0) "+$delta" else "$delta"

/**
 * 数据汇总（Mac `OverviewMetricsCard`，OverviewStatCards.swift:133-196；overview-cards §4.11）：3 × 2 的指标格。
 * [subtitle] 为 null 时显示 [review] 的月份；[comparison] 是对比的说法，区间统计传 `tr("较上一等长周期")`；[headline] 是卡片顶部的一行说明。
 */
@Composable
fun MetricsCard(
    review: MonthReview,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    comparison: String = tr("较前一月"),
    emptyText: String = tr("这个月没有任务"),
    headline: String? = null,
) {
    val t = LocalPalette.current
    val c = OverviewColors.current
    val month = subtitle ?: review.monthStart?.let { OverviewDates.labelKey(it, "yyyy 年 M 月") }
    OverviewCard(tr("数据汇总"), modifier, subtitle = month) {
        if (headline != null) {
            FixedLineText(headline, DeadlinerType.callout.weight(FontWeight.Medium), DeadlinerType.calloutLineHeight, c.completed)
        }
        if (review.totalTasks == 0 && review.completedTasks == 0) {
            OverviewEmptyChart(text = emptyText)
            return@OverviewCard
        }
        val total = review.totalTasks - review.previousTotalTasks
        val completed = review.completedTasks - review.previousCompletedTasks
        val overdue = review.overdueTasks - review.previousOverdueTasks
        val metrics = listOf(
            Metric(tr("任务总数"), "${review.totalTasks}", c.pending, signed(total), worse = total < 0),
            Metric(tr("已完成"), "${review.completedTasks}", c.completed, signed(completed), worse = completed < 0),
            Metric(
                tr("完成率"), OverviewFormats.percent(review.completionRate), c.completed,
                OverviewFormats.pointDelta(review.completionRate - review.previousCompletionRate),
            ),
            // 逾期越少越好。
            Metric(tr("逾期"), "${review.overdueTasks}", c.overdue, signed(overdue), worse = overdue > 0),
            Metric(tr("最活跃时段"), review.mostActivePeriod?.title ?: "—", t.tertiary),
            Metric(tr("平均完成用时"), review.averageCompletionMinutes?.let(OverviewFormats::minutes) ?: "—", t.tertiary),
        )
        Column(verticalArrangement = Arrangement.spacedBy(MetricGap)) {
            for (row in metrics.chunked(3)) {
                // 同一行里有的格子折行时，矮的不拉伸、垂直居中（`LazyVGrid` 的默认对齐，参考图 en/desktop-tasks-640）。
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MetricGap), verticalAlignment = Alignment.CenterVertically) {
                    for (metric in row) MetricCell(metric, comparison, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MetricCell(metric: Metric, comparison: String, modifier: Modifier) {
    val t = LocalPalette.current
    Column(
        modifier.semantics(mergeDescendants = true) {}.background(metric.tint.opacity(0.10f), MetricShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FixedLineText(metric.title, DeadlinerType.caption, DeadlinerType.captionLineHeight, t.onSurfaceVariant)
        FixedLineText(metric.value, DeadlinerType.rounded(22f, FontWeight.Bold), MetricValueLineHeight, metric.tint)
        // 没有差值时用不换行空格占住一行，各格等高。
        FixedLineText(
            metric.delta?.let { "$comparison $it" } ?: "\u00A0",
            DeadlinerType.caption2, DeadlinerType.captionLineHeight, if (metric.worse) t.error else t.onSurfaceVariant,
        )
    }
}
