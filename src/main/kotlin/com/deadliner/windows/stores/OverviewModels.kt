package com.deadliner.windows.stores

import com.deadliner.domain.statistics.FocusStatisticsSnapshot
import com.deadliner.viewmodel.overview.OverviewCompletionBucket
import com.deadliner.viewmodel.overview.OverviewDailyStat
import com.deadliner.viewmodel.overview.OverviewLastMonth
import com.deadliner.viewmodel.overview.OverviewMonthlyMetrics
import com.deadliner.windows.i18n.tr
import com.deadliner.viewmodel.overview.OverviewHistory as CoreHistory

// 概览的值类型（Mac `Stores/OverviewStore.swift:12-131` 的嵌套类型）。全部由 Core `OverviewViewModel` / 专注统计的输出换算，
// Windows 不重算统计口径。日期一律是 `yyyy-MM-dd` 字符串（每周、每月为起始日），时长用秒（Long），计数用 Int。

/** 今日概况（OverviewStore.swift:12-17）。 */
data class OverviewToday(val completed: Int = 0, val pending: Int = 0, val overdue: Int = 0, val abandoned: Int = 0)

/**
 * 状态分布（Mac `OverviewStore.History`，:19-27）。主快照里 Core 的 `pending` 是所有未完成、未放弃的任务，已经包含逾期；
 * 月份与区间的分布四态互斥，换算时用 [exclusive] 把逾期加回 `pending`，两种来源的 [onTime] / [total] 含义一致。
 */
data class HistoryCounts(val completed: Int = 0, val pending: Int = 0, val abandoned: Int = 0, val overdue: Int = 0) {
    /** 未逾期的未完成（图表把 pending 拆成 onTime + overdue，避免重复计算）。 */
    val onTime: Int get() = maxOf(0, pending - overdue)
    val total: Int get() = completed + pending + abandoned

    companion object {
        /** 主快照的历史统计（OverviewStore.swift:444-446）：不互斥化。 */
        fun from(h: CoreHistory) = HistoryCounts(h.completed, h.pending, h.abandoned, h.overdue)

        /** 月份 / 区间的四态互斥分布（OverviewStore.swift:388-391）：pending 加上 overdue。 */
        fun exclusive(h: CoreHistory) = HistoryCounts(h.completed, h.pending + h.overdue, h.abandoned, h.overdue)
    }
}

/** 完成时段（Mac `OverviewStore.Period`，:29-40）。[rawValue] 与 Core `OverviewCompletionPeriod` 的枚举名相同。 */
enum class DayPeriod(val rawValue: String, private val titleKey: String) {
    OVERNIGHT("OVERNIGHT", "凌晨"),
    MORNING("MORNING", "上午"),
    AFTERNOON("AFTERNOON", "下午"),
    EVENING("EVENING", "晚上");

    /** 凌晨 / 上午 / 下午 / 晚上（Overnight / Morning / Afternoon / Evening）。 */
    val title: String get() = tr(titleKey)

    companion object {
        fun of(raw: String?): DayPeriod? = entries.firstOrNull { it.rawValue == raw }

        /**
         * Core 的完成时段桶 → 四个时段（按 [entries] 的顺序），同名桶相加、缺的为 0
         * （`Dictionary(uniquingKeysWith: +)`，OverviewStore.swift:429-431）。
         */
        fun counts(buckets: List<OverviewCompletionBucket>): List<PeriodCount> {
            val sums = HashMap<String, Int>()
            for (bucket in buckets) sums.merge(bucket.period.name, bucket.completedCount, Int::plus)
            return entries.map { PeriodCount(it, sums[it.rawValue] ?: 0) }
        }

        /** 初值：四个时段都是 0（OverviewStore.swift:148）。 */
        val ZERO: List<PeriodCount> = entries.map { PeriodCount(it, 0) }
    }
}

data class PeriodCount(val period: DayPeriod, val count: Int) {
    val id: String get() = period.rawValue
}

/** 某一天（或某周、某月的起始日）的完成数；[overdue] 只在每日统计里有（OverviewStore.swift:49-54）。 */
data class DayCount(val date: String, val completed: Int, val overdue: Int = 0) {
    val id: String get() = date

    companion object {
        fun from(stat: OverviewDailyStat) = DayCount(stat.date, stat.completedCount, stat.overdueCount)
    }
}

/** 每月趋势的一个月（OverviewStore.swift:56-62）。 */
data class MonthCount(val monthStart: String, val total: Int, val completed: Int, val overdueCompleted: Int) {
    val id: String get() = monthStart
}

/**
 * 某个月（或区间）的回顾（Mac `OverviewStore.MonthReview`，:64-79）。[completionRate] 是百分数（0～100），与 Core 一致。
 * 区间（`loadInterval`）的 [monthStart] 为 null。
 */
data class MonthReview(
    val monthStart: String? = null,
    val daily: List<DayCount> = emptyList(),
    val totalTasks: Int = 0,
    val completedTasks: Int = 0,
    val completionRate: Double = 0.0,
    val overdueTasks: Int = 0,
    val mostActivePeriod: DayPeriod? = null,
    val averageCompletionMinutes: Int? = null,
    val previousTotalTasks: Int = 0,
    val previousCompletedTasks: Int = 0,
    val previousCompletionRate: Double = 0.0,
    val previousOverdueTasks: Int = 0,
    val completedTitles: List<String> = emptyList(),
) {
    companion object {
        /** OverviewStore.swift:448-452。 */
        fun from(review: OverviewLastMonth): MonthReview =
            from(review.metrics, review.monthStart, review.daily, review.completedTaskTitles)

        /** OverviewStore.swift:461-477。 */
        fun from(m: OverviewMonthlyMetrics, monthStart: String?, daily: List<OverviewDailyStat>, titles: List<String>) = MonthReview(
            monthStart = monthStart,
            daily = daily.map(DayCount::from),
            totalTasks = m.totalTasks,
            completedTasks = m.completedTasks,
            completionRate = m.completionRate,
            overdueTasks = m.overdueTasks,
            mostActivePeriod = DayPeriod.of(m.mostActivePeriod?.name),
            averageCompletionMinutes = m.averageCompletionMinutes,
            previousTotalTasks = m.previousTotalTasks,
            previousCompletedTasks = m.previousCompletedTasks,
            previousCompletionRate = m.previousCompletionRate,
            previousOverdueTasks = m.previousOverdueTasks,
            completedTitles = titles,
        )
    }
}

/** 选定月份的完整数据（Core `loadMonthNow`，OverviewStore.swift:82-87）。 */
data class MonthDetail(val review: MonthReview, val distribution: HistoryCounts, val archivedTasks: Int, val archivedHabits: Int)

/** 专注时长的一个点（某天、某周或某月；[start] 为 `yyyy-MM-dd`，OverviewStore.swift:90-94）。 */
data class FocusPoint(val start: String, val seconds: Long) {
    val id: String get() = start
}

/** 一个分类的专注时长（Mac `(title, seconds)` 元组）。 */
data class FocusCategory(val title: String, val seconds: Long)

/** 显示用的分类时长；[isOther] 为合并后的「其他」（StatsShareData.swift:56-61）。 */
data class FocusSlice(val title: String, val seconds: Long, val isOther: Boolean = false) {
    /** 用户自己有一个叫「其他」的分类时，与合并出来的「其他」不冲突。 */
    val id: String get() = if (isOther) "\u0001other" else title
}

/** 某个时间范围内的专注（Core `focusStatistics.snapshot`，OverviewStore.swift:97-122）。 */
data class FocusRange(
    val totalSeconds: Long = 0,
    val sessions: Int = 0,
    val activeDays: Int = 0,
    val daily: List<FocusPoint> = emptyList(),
    /** 按分类的时长，从多到少；没有分类（或分类已删除）的记为「未分类」，可能有两行，不合并（同 Mac）。 */
    val categories: List<FocusCategory> = emptyList(),
) {
    fun seconds(on: String): Long = daily.firstOrNull { it.start == on }?.seconds ?: 0

    /** 每天的专注秒数（同一天相加；Mac `monthFocus`，OverviewWorkbench.swift:359-361）。 */
    val dailyMap: Map<String, Long>
        get() = daily.groupingBy { it.start }.fold(0L) { sum, point -> sum + point.seconds }

    /** 显示用的分类，从多到少：超过 [CATEGORY_LIMIT] 类时，第 12 类起合并成「其他」（OverviewStore.swift:116-121）。 */
    val shownCategories: List<FocusSlice>
        get() {
            val sorted = categories.filter { it.seconds > 0 }.sortedByDescending { it.seconds }
            if (sorted.size <= CATEGORY_LIMIT) return sorted.map { FocusSlice(it.title, it.seconds) }
            val rest = sorted.drop(CATEGORY_LIMIT - 1).sumOf { it.seconds }
            return sorted.take(CATEGORY_LIMIT - 1).map { FocusSlice(it.title, it.seconds) } + FocusSlice(tr("其他"), rest, isOther = true)
        }

    companion object {
        /** 最多显示几类（一学期的课程也放得下）。 */
        const val CATEGORY_LIMIT = 12

        /** OverviewStore.swift:237-251。分类按时长降序，等时长保持 Core 的顺序（Kotlin 排序稳定）。 */
        fun from(snapshot: FocusStatisticsSnapshot) = FocusRange(
            totalSeconds = snapshot.summary.totalDurationSeconds,
            sessions = snapshot.summary.sessionCount,
            activeDays = snapshot.summary.activeDayCount,
            daily = snapshot.daily.map { FocusPoint(it.startDate, it.durationSeconds) },
            categories = snapshot.categories
                .map { FocusCategory(it.categoryTitle ?: tr("未分类"), it.durationSeconds) }
                .filter { it.seconds > 0 }
                .sortedByDescending { it.seconds },
        )
    }
}

/** 趋势用的专注序列（Core `focusStatistics.overview`，OverviewStore.swift:125-131）。 */
data class FocusTrend(
    val todaySeconds: Long = 0,
    val weekSeconds: Long = 0,
    val daily: List<FocusPoint> = emptyList(),
    val monthly: List<FocusPoint> = emptyList(),
    val rollingWeekly: List<FocusPoint> = emptyList(),
)

/**
 * 概览某一时刻的快照（Mac `OverviewStore` 的全部只读属性，:146-185）。由 [OverviewStore.state] 发布，一次发布里的字段彼此一致。
 *
 * 界面可见顺序（与 Mac 一致）：月份卡片只在 `month != null && !monthLoading` 时画，区间卡片只在 `!intervalLoading && interval != null`
 * 时画；[monthTiming] / [focusMonth] 与 [month] 同一次发布，[intervalTiming] / [focusInterval] 与 [interval] 同一次发布。
 */
data class OverviewState(
    // 主快照（Core `loadNow`）
    val today: OverviewToday = OverviewToday(),
    val history: HistoryCounts = HistoryCounts(),
    val periods: List<PeriodCount> = DayPeriod.ZERO,
    val daily: List<DayCount> = emptyList(),
    val weekly: List<DayCount> = emptyList(),
    val monthly: List<MonthCount> = emptyList(),
    val contribution: List<DayCount> = emptyList(),
    val lastMonth: MonthReview = MonthReview(),
    /** 第一次读取完成前为 true（OverviewStore.swift:154）。 */
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    // 所选月份（loadMonth）
    val month: MonthDetail? = null,
    val monthError: String? = null,
    val monthLoading: Boolean = false,
    val previousMonth: MonthReview? = null,
    val comparisonError: String? = null,
    // 专注
    val focus: FocusTrend = FocusTrend(),
    val focusMonth: FocusRange? = null,
    val focusLast30: FocusRange? = null,
    val focusInterval: FocusRange? = null,
    // 完成时机（Windows / Mac 本机推算，见 CompletionTiming）
    val monthTiming: Map<CompletionTiming, Int> = emptyMap(),
    val intervalTiming: Map<CompletionTiming, Int> = emptyMap(),
    /** 键为本地日期 `yyyy-MM-dd`。 */
    val dayTimings: Map<String, Map<CompletionTiming, Int>> = emptyMap(),
    /** 键为本地月初 `yyyy-MM-01`。 */
    val monthTimings: Map<String, Map<CompletionTiming, Int>> = emptyMap(),
    // 今年（年度贡献）
    val annual: List<DayCount> = emptyList(),
    val annualFocus: Map<String, Long> = emptyMap(),
    val annualError: String? = null,
    val annualLoading: Boolean = false,
    // 工作台所选区间（loadInterval）
    val interval: MonthReview? = null,
    val intervalDistribution: HistoryCounts = HistoryCounts(),
    /** 初值为空（OverviewStore.swift:183）。 */
    val intervalPeriods: List<PeriodCount> = emptyList(),
    val intervalError: String? = null,
    val intervalLoading: Boolean = false,
) {
    /** 全部时间的完成时机：各月 [monthTimings] 相加（OverviewWorkbench.swift:325-327）。 */
    val allTimeTiming: Map<CompletionTiming, Int>
        get() {
            val total = LinkedHashMap<CompletionTiming, Int>()
            for (month in monthTimings.values) for ((key, count) in month) total.merge(key, count, Int::plus)
            return total
        }
}

/**
 * Core 苹果桥的三条固定文案（gaps §2.1-10）：Mac 由 Core 的 `IosOverviewStateBridge` / `AppleMonthlyInsightBridge` 给出，
 * 不在 strings.json，英文界面也显示中文。照原样显示，不走 `tr`。
 */
object OverviewBridgeTexts {
    /** 月份读取失败、且异常没有 message 时（`IosOverviewStateBridge.loadMonth`）。 */
    const val MONTH_FAILED = "月度数据加载失败"

    /** 区间读取失败、且异常没有 message 时（`IosOverviewStateBridge.loadRange`）。 */
    const val RANGE_FAILED = "时间范围数据加载失败"

    /** 月度洞察生成失败（`AppleMonthlyInsightBridge.kt:18-31`）。 */
    const val ANALYSIS_FAILED = "月度分析失败，请检查配置或稍后重试"
}
