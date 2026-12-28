package com.deadliner.windows.stores

import com.deadliner.windows.i18n.swiftRound
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.SwiftNumbers
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * 概览界面用的日期边界与同期比较（Mac `Features/Overview/OverviewPeriod.swift`）：公历、本地日期、周一为一周第一天。
 * 任务聚合仍由 Core 负责。「今天」一律由调用方传入（注入的时钟），不在这里取系统日期。
 */
object OverviewPeriod {
    val firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY

    /** 所在月的月初（OverviewPeriod.swift:11-13）。 */
    fun month(date: LocalDate): LocalDate = date.withDayOfMonth(1)

    /** 月初再前后移 [months] 个月（:14-16）。 */
    fun shift(date: LocalDate, months: Long): LocalDate = month(date).plusMonths(months)

    /** `yyyy-MM-dd`，ASCII 数字（:17-24）。 */
    fun key(date: LocalDate): String = ISO.format(date)

    /**
     * 「较上月同期」（:25-32）：两个月都只数前 [day] 天。持平 / 上月为 0 时「新增 N 项」（N 带千分位）/ 否则增长或减少的百分比（一位小数，
     * 取半到偶）。
     */
    fun comparison(current: List<Int>, previous: List<Int>, day: Int): String {
        val count = current.take(maxOf(0, day)).sum()
        val baseline = previous.take(maxOf(0, day)).sum()
        val delta = count - baseline
        if (delta == 0) return tr("较上月同期持平")
        if (baseline == 0) return trGrouped("较上月同期新增 %lld 项", delta)
        return tr("较上月同期%@ %.1f%%", if (delta > 0) tr("增长") else tr("减少"), abs(delta.toDouble() / baseline) * 100)
    }

    private val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
}

/** 概览里日期字符串的解析与显示（Mac `OverviewDates`，`OverviewView.swift:53-80`）。 */
object OverviewDates {
    /** `yyyy-MM-dd` → 日期；格式不对为 null（:62-65）。 */
    fun date(raw: String): LocalDate? = try {
        LocalDate.parse(raw)
    } catch (e: Exception) {
        null
    }

    /**
     * 按 [pattern] 显示日期（:72-79）：解析失败时**原样返回**；locale 为界面语言（en_US / zh_CN，Mac `AppLanguage.locale`）。
     * [pattern] 是已经取过文案的模式（Mac 传 `String(localized: "M月d日")`），常用的见 [labelKey]。
     */
    fun label(raw: String, pattern: String, language: AppLanguage = Strings.language): String {
        val date = date(raw) ?: return raw
        return formatters.getOrPut(pattern to language) { TimeFormats.formatter(pattern, language) }.format(date)
    }

    /** `label(raw, tr(key))`：key 为中文模式（「M月d日」「yyyy年M月」…），英文取 strings.json 的对应模式。 */
    fun labelKey(raw: String, key: String): String = label(raw, tr(key))

    /**
     * 日历悬停提示（:68-70）：「12月8日 周二\n完成 3 项任务\n专注 25分钟」；没有专注时为「0 分钟」。
     * 次数带千分位（本地化插值）。
     */
    fun dayTooltip(day: DayCount, focusSeconds: Long): String = trGrouped(
        "%@\n完成 %lld 项任务\n专注 %@",
        labelKey(day.date, "M月d日 EEE"),
        day.completed,
        if (focusSeconds > 0) OverviewFormats.focusDuration(focusSeconds) else tr("0 分钟"),
    )

    private val formatters = ConcurrentHashMap<Pair<String, AppLanguage>, DateTimeFormatter>()
}

/**
 * 概览与分享卡片的数字格式（Mac `OverviewMetricsCard.percent / pointDelta / minutes`，`OverviewStatCards.swift:184-195`；
 * `OverviewCompletionTimingCard.percent`，:304-306；专注时长的 `FocusTexts.compact / duration`，`FocusView.swift:242-253`）。
 * 取整与一位小数照 Swift（[SwiftNumbers]）。
 */
object OverviewFormats {
    /** Core 的完成率是百分数（0～100）：「67%」（.5 远离 0）。 */
    fun percent(rate: Double): String = "${swiftRound(rate)}%"

    /** 百分点之差：「+10%」「-3%」；四舍五入后为 0 时为 null。 */
    fun pointDelta(diff: Double): String? {
        val points = swiftRound(diff)
        return when {
            points == 0 -> null
            points > 0 -> "+$points%"
            else -> "$points%"
        }
    }

    /** 平均完成用时：不到 1 小时「45 分钟」，不到 1 天「1.5 小时」，否则「2.0 天」（一位小数，取半到偶：75 分钟 →「1.2 小时」）。 */
    fun minutes(value: Int): String = when {
        value < 60 -> trGrouped("%lld 分钟", value)
        value < 60 * 24 -> tr("%.1f 小时", value / 60.0)
        else -> tr("%.1f 天", value / 1440.0)
    }

    /** 完成时机卡的占比：「25%」；合计为 0 时「–」（U+2013）。 */
    fun timingPercent(value: Int, total: Int): String =
        if (total > 0) "${swiftRound(value.toDouble() / total * 100)}%" else "–"

    /** 「N 项」（结果卡大数字、分享卡片的单日最多 / 最多的一月；带千分位）。 */
    fun items(count: Int): String = trGrouped("%lld 项", count)

    /** 「N 天」（分享卡片的活跃天数、最长连续；带千分位）。 */
    fun days(count: Int): String = trGrouped("%lld 天", count)

    /** 专注短格式「2h」「1h20」「45m」（不本地化；Mac `FocusTexts.compact`）。 */
    fun focusCompact(seconds: Long): String = FocusTexts.compact(seconds)

    /** 专注时长「1小时30分」「25分钟」「40秒」，带千分位「1,000小时」（Mac `FocusTexts.duration`）。 */
    fun focusDuration(seconds: Long): String = FocusTexts.duration(seconds)

    /** 每日平均专注（Mac `FocusTexts.dailyAverage`；规则见 [FocusTexts.dailyAverage]）。 */
    fun focusDailyAverage(points: List<FocusPoint>, today: LocalDate, byMonth: Boolean = false): Long =
        FocusTexts.dailyAverage(points, today, byMonth)
}

/** 概览图表的纯数据部分（Mac `OverviewCharts.swift` 的静态函数）。 */
object OverviewChartData {
    /**
     * 热力图按周排列（`OverviewHeatmapCard.weeks`，:115-125）：每列一周、周一在上；首周前空出的日子与末周后补的为 null，每周 7 格。
     */
    fun weeks(days: List<DayCount>): List<List<DayCount?>> {
        val first = days.firstOrNull()?.let { OverviewDates.date(it.date) } ?: return emptyList()
        val offset = first.dayOfWeek.value - 1
        val cells: List<DayCount?> = List(offset) { null } + days
        return cells.chunked(7).map { week -> week + List(7 - week.size) { null } }
    }

    /** 热力图列上方的月份：该列里 `-01` 结尾的那天，或第 0 列的第一天，取「M月」，否则为空（:23-27）。 */
    fun monthLabel(weeks: List<List<DayCount?>>, index: Int): String {
        val days = weeks[index].filterNotNull()
        val first = days.firstOrNull { it.date.endsWith("-01") } ?: (if (index == 0) days.firstOrNull() else null) ?: return ""
        return OverviewDates.labelKey(first.date, "M月")
    }

    /** 热力图悬停：标题「12月8日 周二」，行「完成 N 项」，有专注时再加「专注 25分钟」（:16-20）。 */
    data class HoverLines(val title: String, val lines: List<String>)

    fun heatmapHover(day: DayCount, focusSeconds: Long): HoverLines {
        val lines = mutableListOf(trGrouped("完成 %lld 项", day.completed))
        if (focusSeconds > 0) lines += tr("专注 %@", OverviewFormats.focusDuration(focusSeconds))
        return HoverLines(OverviewDates.labelKey(day.date, "M月d日 EEE"), lines)
    }

    /**
     * 已完成拆成「其余 / 提前 / 超前」三段（规格 C.17）。完成时机是本机推算的，可能比 Core 的已完成数多，所以先截断：
     * 超前 = min(已完成, 超前)，提前 = min(已完成 − 超前, 提前)，其余 = 已完成 − 超前 − 提前，三段都不会为负
     * （Mac `OverviewStatCards.swift:74-75` 历史统计的环图、`OverviewCharts.swift:383-386` 近期趋势的柱）。
     * 结果卡、近期趋势、历史统计三处都用这一个函数。
     */
    data class TimingSplit(val plain: Int, val early: Int, val ahead: Int) {
        /** 有没有可拆的部分（历史统计：`completedTiming != nil && ahead + early > 0` 时环图才拆段，:76）。 */
        val splits: Boolean get() = ahead + early > 0
    }

    fun split(completed: Int, timing: Map<CompletionTiming, Int>?): TimingSplit {
        val done = completed.coerceAtLeast(0)
        val ahead = minOf(done, (timing?.get(CompletionTiming.AHEAD) ?: 0).coerceAtLeast(0))
        val early = minOf(done - ahead, (timing?.get(CompletionTiming.EARLY) ?: 0).coerceAtLeast(0))
        return TimingSplit(plain = done - ahead - early, early = early, ahead = ahead)
    }

    /** 每月趋势悬停的 5 行（`OverviewMonthlyCard.hoverLines`，:197-201；数字带千分位）。 */
    fun monthlyHover(month: MonthCount, timings: Map<CompletionTiming, Int>): List<String> = listOf(
        trGrouped("任务总数 %lld", month.total),
        trGrouped("已完成 %lld", month.completed),
        trGrouped("逾期完成 %lld", month.overdueCompleted),
        trGrouped("超前完成 %lld", timings[CompletionTiming.AHEAD] ?: 0),
        trGrouped("提前完成 %lld", timings[CompletionTiming.EARLY] ?: 0),
    )
}
