package com.deadliner.windows.stores

import com.deadliner.windows.i18n.tr
import kotlin.math.min

/**
 * 月度复盘海报的内容（Mac `OverviewReviewPoster`，`OverviewReviewWorkspace.swift:214-266`）：同一份数据供导出弹窗预览、
 * 导出 PNG 和渲染测试使用。外观（宽 620、边距 32、字号、背景）由 05 UI 实现；星期表头用 `DeadlinerDateMath.weekdayHeaders()`。
 */
data class ReviewPosterData(
    /** 「2026 年 10 月」；没有月份时「上月」。 */
    val title: String,
    /** 与这个月对应的已保存洞察（月份不同时不显示）。 */
    val summary: String?,
    /** 关键词用「 · 」连接；没有洞察时为 null。 */
    val keywords: String?,
    /** 两行、每行三项：任务总数 / 已完成 / 完成率，逾期 / 活跃时段 / 平均完成用时（:228-237）。 */
    val metrics: List<List<Pair<String, String>>>,
    /** 每周一行、周一开始的格子（[OverviewChartData.weeks]）。 */
    val weeks: List<List<DayCount?>>,
) {
    companion object {
        fun from(review: MonthReview, insight: MonthlyInsight?): ReviewPosterData {
            val matched = insight?.takeIf { it.month == review.monthStart }
            return ReviewPosterData(
                title = review.monthStart?.let { OverviewDates.labelKey(it, "yyyy 年 M 月") } ?: tr("上月"),
                summary = matched?.summary,
                keywords = matched?.keywords?.joinToString(" · "),
                metrics = listOf(
                    listOf(
                        tr("任务总数") to "${review.totalTasks}",
                        tr("已完成") to "${review.completedTasks}",
                        tr("完成率") to OverviewFormats.percent(review.completionRate),
                    ),
                    listOf(
                        tr("逾期") to "${review.overdueTasks}",
                        tr("活跃时段") to (review.mostActivePeriod?.title ?: StatsShareMetric.EMPTY),
                        tr("平均完成用时") to (review.averageCompletionMinutes?.let(OverviewFormats::minutes) ?: StatsShareMetric.EMPTY),
                    ),
                ),
                weeks = OverviewChartData.weeks(review.daily),
            )
        }

        /** 格子里的日号（`label(date, "d")`）；空格子为一个空格。 */
        fun dayLabel(day: DayCount?): String = day?.let { OverviewDates.label(it.date, "d") } ?: " "

        /** 格子的绿色不透明度（:245）：空格子 0，没有完成 0.08，否则 `min(0.75, 0.2 + 0.1 × 完成数)`。 */
        fun cellOpacity(day: DayCount?): Double = when {
            day == null -> 0.0
            day.completed == 0 -> 0.08
            else -> min(0.75, 0.2 + day.completed * 0.1)
        }
    }
}
