package com.deadliner.windows.stores

import com.deadliner.windows.i18n.swiftOneDecimal
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import java.time.LocalDate
import kotlin.math.ceil

/**
 * 「任务统计」分享卡片的数据（Mac `Features/Overview/StatsShareData.swift`）：由当前的时间范围生成，只有数字，不含任务标题。
 * 分享窗口打开时拿的是一份快照，之后概览刷新不影响它。
 */
data class StatsShareData(
    val title: String,
    val span: String,
    /** 这段时间完成的任务（按完成日期，与完成活动一致；全部时间为所有已完成的任务）。 */
    val completed: Int,
    /** 截止在这段时间内的任务（全部时间为所有任务）。 */
    val total: Int,
    /** 百分数（0～100），与 Core 一致。 */
    val completionRate: Double,
    val overdue: Int,
    val pending: Int,
    val abandoned: Int,
    val averageCompletionMinutes: Int? = null,
    val mostActivePeriod: DayPeriod? = null,
    /** 与前一个等长时段的比较说法（全部时间没有）。 */
    val comparisonLabel: String? = null,
    val previousCompletionRate: Double? = null,
    val previousOverdue: Int? = null,
    val activity: Activity,
    val periods: List<PeriodCount>,
    val timing: Map<CompletionTiming, Int>,
    val focusSeconds: Long = 0,
    val focusSessions: Int = 0,
    /** 专注按分类的时长，从多到少（最多 12 类，再多合并成「其他」）。 */
    val focusSlices: List<FocusSlice> = emptyList(),
    val isAllTime: Boolean = false,
    /** 今天（`yyyy-MM-dd`）：之后的日子不计入天数统计。 */
    val today: String,
    /** 「生成于 2026年12月7日」。 */
    val generated: String,
) {
    val id: String get() = "$title|$span|$generated"

    /** 完成活动：按天（所选月、近 30 天、本年、自定义），或按月（全部时间：近 12 个月）。 */
    sealed interface Activity {
        data class Days(val days: List<DayCount>) : Activity
        data class Months(val months: List<MonthCount>) : Activity
    }

    /** 完成活动的画法，随范围长短变化（:12-21）。 */
    enum class ActivityShape {
        /** 不超过 6 周：日历格（每行一周）。 */
        CALENDAR,

        /** 不超过 400 天（例如本年）：每行一个月、每格一天。 */
        MONTH_ROWS,

        /** 更长：每行一年、每格一个月。 */
        YEAR_ROWS,

        /** 全部时间：近 12 个月的柱状图。 */
        MONTH_BARS,
    }

    // region 推算（:153-221）

    /** 到今天为止的每一天（不含未来的空白日）。 */
    val elapsedDays: List<DayCount>
        get() = (activity as? Activity.Days)?.days?.filter { it.date <= today }.orEmpty()

    /** 有完成任务的天数。 */
    val activeDays: Int get() = elapsedDays.count { it.completed > 0 }

    /** 最长连续有完成任务的天数。 */
    val longestStreak: Int
        get() {
            var best = 0
            var run = 0
            for (day in elapsedDays) {
                run = if (day.completed > 0) run + 1 else 0
                best = maxOf(best, run)
            }
            return best
        }

    /** 平均每天完成（到今天为止）。 */
    val dailyAverage: Double
        get() {
            val days = elapsedDays
            return if (days.isEmpty()) 0.0 else days.sumOf { it.completed }.toDouble() / days.size
        }

    /** 完成最多的一天（并列取最早的，同 Swift `max(by:)`）。 */
    val bestDay: DayCount? get() = firstMax(elapsedDays.filter { it.completed > 0 }) { it.completed }

    /** 完成最多的一个月（全部时间）。 */
    val bestMonth: MonthCount?
        get() = (activity as? Activity.Months)?.let { a -> firstMax(a.months.filter { it.completed > 0 }) { it.completed } }

    /** 近 12 个月平均每月完成（全部时间）。 */
    val monthlyAverage: Double
        get() {
            val months = (activity as? Activity.Months)?.months
            if (months.isNullOrEmpty()) return 0.0
            return months.sumOf { it.completed }.toDouble() / months.size
        }

    val activityShape: ActivityShape
        get() = when (val a = activity) {
            is Activity.Months -> ActivityShape.MONTH_BARS
            is Activity.Days -> when {
                a.days.size <= 42 -> ActivityShape.CALENDAR
                a.days.size <= 400 -> ActivityShape.MONTH_ROWS
                else -> ActivityShape.YEAR_ROWS
            }
        }

    /** 票据风格超过 200 天时按周合计（`StatsShareActivity.weekly`，StatsShareCard.swift:853-856）。 */
    val weekly: Boolean get() = (activity as? Activity.Days)?.let { it.days.size > 200 } ?: false

    /** 完成率与前一时段的差（百分点），例如「+8%」；没有变化或没有比较时为 null。 */
    val completionRateDelta: String? get() = previousCompletionRate?.let { OverviewFormats.pointDelta(completionRate - it) }

    /** 逾期与前一时段的差，例如「-2」（普通插值，不分组）；没有变化或没有比较时为 null。 */
    val overdueDelta: String?
        get() {
            val previous = previousOverdue ?: return null
            if (overdue == previous) return null
            val delta = overdue - previous
            return if (delta > 0) "+$delta" else "$delta"
        }

    /** 完成时机里有数据的总数。 */
    val timingTotal: Int get() = CompletionTiming.entries.sumOf { timing[it] ?: 0 }

    // endregion

    companion object {
        /**
         * 有起止日期的范围（所选月、近 30 天、本年、自定义；:66-96）。[end] 为最后一天（包含），[now] 为今天。
         * 前一时段没有任务时完成率无从比较（否则会写成「+81%」）。
         */
        fun range(
            scope: OverviewScope,
            start: LocalDate,
            end: LocalDate,
            review: MonthReview,
            distribution: HistoryCounts,
            periods: List<PeriodCount>,
            timing: Map<CompletionTiming, Int>,
            focus: FocusRange?,
            now: LocalDate,
        ): StatsShareData {
            val today = OverviewPeriod.key(now)
            val days = review.daily
            return StatsShareData(
                title = title(scope, start, end, now),
                span = if (scope == OverviewScope.CUSTOM) trGrouped("共 %lld 天", days.size) else span(start, end),
                completed = days.filter { it.date <= today }.sumOf { it.completed },
                total = review.totalTasks,
                completionRate = review.completionRate,
                overdue = review.overdueTasks,
                pending = distribution.onTime,
                abandoned = distribution.abandoned,
                averageCompletionMinutes = review.averageCompletionMinutes,
                mostActivePeriod = review.mostActivePeriod,
                comparisonLabel = if (scope == OverviewScope.LAST_30_DAYS) tr("较前 30 天") else tr("较前一时段"),
                previousCompletionRate = if (review.previousTotalTasks > 0) review.previousCompletionRate else null,
                previousOverdue = review.previousOverdueTasks,
                activity = Activity.Days(days),
                periods = periods,
                timing = timing,
                focusSeconds = focus?.totalSeconds ?: 0,
                focusSessions = focus?.sessions ?: 0,
                focusSlices = focus?.shownCategories.orEmpty(),
                today = today,
                generated = generatedText(now),
            )
        }

        /**
         * 全部时间：历史统计、完成时间分布与近 12 个月（:99-119）。完成率照 Mac 先除后乘（`completed / total * 100`），
         * 避免差一个 ulp 影响 .5 边界的取整。最活跃时段并列取先出现的。
         */
        fun allTime(
            history: HistoryCounts,
            periods: List<PeriodCount>,
            monthly: List<MonthCount>,
            timing: Map<CompletionTiming, Int>,
            now: LocalDate,
        ): StatsShareData = StatsShareData(
            title = tr("全部时间"),
            span = tr("截至 %@", OverviewDates.labelKey(OverviewPeriod.key(now), "yyyy年M月d日")),
            completed = history.completed,
            total = history.total,
            completionRate = if (history.total > 0) history.completed.toDouble() / history.total.toDouble() * 100 else 0.0,
            overdue = history.overdue,
            pending = history.onTime,
            abandoned = history.abandoned,
            mostActivePeriod = firstMax(periods.filter { it.count > 0 }) { it.count }?.period,
            activity = Activity.Months(monthly),
            periods = periods,
            timing = timing,
            isAllTime = true,
            today = OverviewPeriod.key(now),
            generated = generatedText(now),
        )

        /** 卡片的大标题（:122-136）：「2026年11月」「近 30 天」「2026年」「5月1日 – 6月2日」（en dash，两边各一个空格）。 */
        fun title(scope: OverviewScope, start: LocalDate, end: LocalDate, now: LocalDate): String {
            val key = OverviewPeriod.key(start)
            return when (scope) {
                OverviewScope.SELECTED_MONTH -> OverviewDates.labelKey(key, "yyyy年M月")
                OverviewScope.LAST_30_DAYS -> tr("近 30 天")
                OverviewScope.THIS_YEAR -> OverviewDates.labelKey(key, "yyyy年")
                OverviewScope.ALL_TIME -> tr("全部时间")
                OverviewScope.CUSTOM -> {
                    val thisYear = start.year == now.year && end.year == now.year
                    val format = if (thisYear) "M月d日" else "yyyy年M月d日"
                    "${OverviewDates.labelKey(key, format)} – ${OverviewDates.labelKey(OverviewPeriod.key(end), format)}"
                }
            }
        }

        /** 「2026年11月1日 – 11月30日」；跨年时两边都带年份（:139-145）。 */
        fun span(start: LocalDate, end: LocalDate): String {
            val from = OverviewDates.labelKey(OverviewPeriod.key(start), "yyyy年M月d日")
            val to = OverviewDates.labelKey(OverviewPeriod.key(end), if (start.year == end.year) "M月d日" else "yyyy年M月d日")
            return "$from – $to"
        }

        /** 「生成于 2026年12月7日」（:147-149）。 */
        fun generatedText(now: LocalDate): String = tr("生成于 %@", OverviewDates.labelKey(OverviewPeriod.key(now), "yyyy年M月d日"))

        /** 颜色深浅：0 为没有完成，其余按最多那天（月）分四档（0.25、0.5、0.75、1；:218-221）。 */
        fun level(count: Int, peak: Int): Double {
            if (count <= 0 || peak <= 0) return 0.0
            return ceil(4.0 * count / peak) / 4
        }

        /** 环形图每块的起止（0～1；`StatsShareDonut.ranges`，StatsShareCard.swift:815-824）。合计为 0 时为空。 */
        fun donutRanges(slices: List<FocusSlice>): List<ClosedFloatingPointRange<Double>> {
            val total = slices.sumOf { it.seconds }.toDouble()
            if (total <= 0) return emptyList()
            var start = 0.0
            return slices.map { slice ->
                val end = start + slice.seconds / total
                (start..end).also { start = end }
            }
        }

        /** Swift `max(by:)`：并列时取先出现的。 */
        private inline fun <T> firstMax(items: List<T>, value: (T) -> Int): T? {
            var best: T? = null
            var bestValue = Int.MIN_VALUE
            for (item in items) {
                val v = value(item)
                if (best == null || v > bestValue) {
                    best = item
                    bestValue = v
                }
            }
            return best
        }
    }
}

/** 卡片上的一个数字（Mac `StatsShareCard.Metric`，StatsShareCard.swift:305-317）。 */
data class StatsShareMetric(
    val item: StatsShareItem,
    val value: String,
    /** 日期等补充说明（单日最多是哪天）。 */
    val note: String? = null,
    /** 与前一时段的差，例如「+9%」。 */
    val delta: String? = null,
    /** 变化是好是坏：完成率升高是好事，逾期增加是坏事。 */
    val deltaGood: Boolean = true,
    val negative: Boolean = false,
) {
    val title: String get() = item.title

    companion object {
        /** 勾选的数字：按固定顺序，去掉这个范围没有的，再按排版的容量截断（:320-324）。 */
        fun metrics(data: StatsShareData, layout: StatsShareLayout, options: StatsShareOptions): List<StatsShareMetric> {
            val picked = StatsShareItem.entries.filter { it in options.items && it.isAvailable(data.isAllTime) }
            val shown = layout.capacity?.let { picked.take(it) } ?: picked
            return shown.map { metric(it, data, options.comparison) }
        }

        /**
         * 每项的取值（:326-359）。任务数与完成时机是普通插值（不分组）；「N 天」「N 项」「N 次」是本地化插值（带千分位）；
         * 日均 / 月均是 `String(format: "%.1f")`（取半到偶）。
         */
        fun metric(item: StatsShareItem, data: StatsShareData, comparison: Boolean): StatsShareMetric = when (item) {
            StatsShareItem.TOTAL -> StatsShareMetric(item, "${data.total}")
            StatsShareItem.COMPLETION_RATE -> {
                val delta = if (comparison) data.completionRateDelta else null
                StatsShareMetric(item, OverviewFormats.percent(data.completionRate), delta = delta, deltaGood = delta?.startsWith("+") ?: true)
            }
            StatsShareItem.OVERDUE -> {
                val delta = if (comparison) data.overdueDelta else null
                StatsShareMetric(item, "${data.overdue}", delta = delta, deltaGood = delta?.startsWith("-") ?: true, negative = data.overdue > 0)
            }
            StatsShareItem.PENDING -> StatsShareMetric(item, "${data.pending}")
            StatsShareItem.ABANDONED -> StatsShareMetric(item, "${data.abandoned}")
            StatsShareItem.ACTIVE_DAYS -> StatsShareMetric(item, OverviewFormats.days(data.activeDays))
            StatsShareItem.LONGEST_STREAK -> StatsShareMetric(item, OverviewFormats.days(data.longestStreak))
            StatsShareItem.BEST_DAY -> {
                val best = data.bestDay
                StatsShareMetric(item, best?.let { OverviewFormats.items(it.completed) } ?: EMPTY, note = best?.let { OverviewDates.labelKey(it.date, "M月d日") })
            }
            StatsShareItem.DAILY_AVERAGE -> StatsShareMetric(item, swiftOneDecimal(data.dailyAverage))
            StatsShareItem.AVERAGE_TIME -> StatsShareMetric(item, data.averageCompletionMinutes?.let(OverviewFormats::minutes) ?: EMPTY)
            StatsShareItem.BUSIEST_PERIOD -> StatsShareMetric(item, data.mostActivePeriod?.title ?: EMPTY)
            StatsShareItem.BEST_MONTH -> {
                val best = data.bestMonth
                StatsShareMetric(item, best?.let { OverviewFormats.items(it.completed) } ?: EMPTY, note = best?.let { OverviewDates.labelKey(it.monthStart, "yyyy年M月") })
            }
            StatsShareItem.MONTHLY_AVERAGE -> StatsShareMetric(item, swiftOneDecimal(data.monthlyAverage))
            StatsShareItem.AHEAD -> StatsShareMetric(item, "${data.timing[CompletionTiming.AHEAD] ?: 0}")
            StatsShareItem.EARLY -> StatsShareMetric(item, "${data.timing[CompletionTiming.EARLY] ?: 0}")
            StatsShareItem.LATE -> StatsShareMetric(item, "${data.timing[CompletionTiming.LATE] ?: 0}")
            StatsShareItem.FOCUS_TIME -> StatsShareMetric(item, OverviewFormats.focusCompact(data.focusSeconds))
            StatsShareItem.FOCUS_SESSIONS -> StatsShareMetric(item, trGrouped("%lld 次", data.focusSessions))
        }

        /** 没有数据时的「—」（U+2014）。 */
        const val EMPTY = "—"
    }
}
