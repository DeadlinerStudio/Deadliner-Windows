package com.deadliner.windows.ui.overview

import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.DayPeriod
import com.deadliner.windows.stores.FocusCategory
import com.deadliner.windows.stores.FocusRange
import com.deadliner.windows.stores.HistoryCounts
import com.deadliner.windows.stores.MonthCount
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsight
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.stores.OverviewScope
import com.deadliner.windows.stores.PeriodCount
import com.deadliner.windows.stores.StatsShareData
import java.time.LocalDate

/**
 * 分享与海报参考图的固定数据：`Tests/CoreTests/StatsShareTests.swift:8-75`（今天 2026-12-07）、
 * `TaskListSnapshotTests.swift:268-277`（[sheetData]）、`OverviewTests.swift:244-249`（[posterReview] / [posterInsight]）。
 * 数据逻辑的断言在 `stores/StatsShareTest.kt`，那里有自己的一份。
 */
object StatsShareFixtures {
    val now: LocalDate = LocalDate.of(2026, 12, 7)

    /** [start]…[end] 每天一项，第 i 天（0 起）完成 [count]`(i)` 项。 */
    fun days(start: LocalDate, end: LocalDate, count: (Int) -> Int): List<DayCount> =
        generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }.mapIndexed { index, day -> DayCount(OverviewPeriod.key(day), count(index)) }.toList()

    fun review(daily: List<DayCount>) = MonthReview(
        daily = daily, totalTasks = 48, completedTasks = 39, completionRate = 81.25, overdueTasks = 3,
        mostActivePeriod = DayPeriod.EVENING, averageCompletionMinutes = 1500, previousTotalTasks = 40,
        previousCompletedTasks = 29, previousCompletionRate = 72.5, previousOverdueTasks = 5,
    )

    val periods = listOf(
        PeriodCount(DayPeriod.OVERNIGHT, 2), PeriodCount(DayPeriod.MORNING, 11),
        PeriodCount(DayPeriod.AFTERNOON, 9), PeriodCount(DayPeriod.EVENING, 17),
    )
    val timing = mapOf(CompletionTiming.AHEAD to 4, CompletionTiming.EARLY to 12, CompletionTiming.ON_TIME to 18, CompletionTiming.LATE to 5)
    val distribution = HistoryCounts(completed = 39, pending = 9, abandoned = 2, overdue = 3)

    /** 分类与分钟数。 */
    val courses = listOf(
        "高等数学" to 620, "线性代数" to 480, "大学物理" to 455, "程序设计" to 390, "数据结构" to 300,
        "大学英语" to 240, "概率论" to 180, "思想政治" to 95, "体育" to 40,
    )
    val fewCategories = listOf("工作" to 900, "学习" to 600, "阅读" to 240, "运动" to 120)

    fun focus(categories: List<Pair<String, Int>> = courses): FocusRange {
        val items = categories.map { FocusCategory(it.first, it.second * 60L) }
        return FocusRange(totalSeconds = items.sumOf { it.seconds }, sessions = 64, activeDays = 21, categories = items)
    }

    fun month(focus: FocusRange? = focus()): StatsShareData {
        val pattern = listOf(0, 2, 1, 3, 0, 4, 2, 1, 0, 5, 3, 2, 1, 0, 2, 6, 3, 1, 2, 0, 1, 2, 3, 4, 0, 1, 2, 2, 3, 1)
        val start = LocalDate.of(2026, 11, 1)
        val end = LocalDate.of(2026, 11, 30)
        return StatsShareData.range(OverviewScope.SELECTED_MONTH, start, end, review(days(start, end) { pattern[it] }), distribution, periods, timing, focus, now)
    }

    fun year(): StatsShareData {
        val start = LocalDate.of(2026, 1, 1)
        val end = LocalDate.of(2026, 12, 31)
        return StatsShareData.range(
            OverviewScope.THIS_YEAR, start, end, review(days(start, end) { (it * 7 % 11) % 5 }), distribution, periods, timing,
            focus(listOf("工作" to 3200, "学习" to 2100, "阅读" to 900, "运动" to 400)), now,
        )
    }

    fun long(): StatsShareData {
        val start = LocalDate.of(2024, 3, 1)
        val end = LocalDate.of(2026, 11, 30)
        return StatsShareData.range(OverviewScope.CUSTOM, start, end, review(days(start, end) { (it * 5 % 13) % 4 }), distribution, periods, timing, null, now)
    }

    fun allTime(): StatsShareData {
        val counts = listOf(12, 18, 9, 22, 30, 25, 14, 19, 27, 33, 21, 8)
        val months = counts.mapIndexed { index, count ->
            MonthCount(OverviewPeriod.key(LocalDate.of(2026, 12, 1).plusMonths(index - 11L)), count + 4, count, 1)
        }
        return StatsShareData.allTime(HistoryCounts(completed = 412, pending = 23, abandoned = 17, overdue = 6), periods, months, timing, now)
    }

    /** `stats-share-sheet-*` 的数据：2026 年 11 月，每天 `(i*7) % 5`，没有时段、完成时机和专注。 */
    fun sheetData(): StatsShareData {
        val start = LocalDate.of(2026, 11, 1)
        val end = LocalDate.of(2026, 11, 30)
        val review = MonthReview(
            daily = days(start, end) { (it * 7) % 5 }, totalTasks = 48, completedTasks = 39, completionRate = 81.0, overdueTasks = 3,
            mostActivePeriod = DayPeriod.EVENING, averageCompletionMinutes = 1500,
        )
        return StatsShareData.range(
            OverviewScope.SELECTED_MONTH, start, end, review,
            HistoryCounts(completed = 39, pending = 9, abandoned = 2, overdue = 3), emptyList(), emptyMap(), null, now,
        )
    }

    /** `review-export`：2026 年 10 月，每天完成 `day % 3`（day 为 1 起的日号）。 */
    fun posterReview() = MonthReview(
        monthStart = "2026-10-01",
        daily = (1..31).map { DayCount(OverviewPeriod.key(LocalDate.of(2026, 10, it)), it % 3) },
        totalTasks = 12, completedTasks = 9, completionRate = 75.0,
    )

    /** 内容是示例数据，英文图里也是中文。 */
    fun posterInsight() = MonthlyInsight("2026-10-01", "这个月完成了多个阶段目标。", listOf("持续推进", "复盘"))
}
