package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusCompletionKind
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * 专注的文字与日期计算（Mac `enum FocusTexts`，`Features/Focus/FocusView.swift:204-282`）。
 * 纯函数：「今天」与时区都由调用方传入（Mac 用 `Date()` 与 `Calendar.current`），截图与测试固定时刻。
 * 数字都是 ASCII（时长经 [trGrouped]，只有千分位分隔符跟系统地区；时间段用 [Locale.ROOT]），不随格式地区换数字。
 */
object FocusTexts {
    /** [elapsedDays] 的范围：本周（周一开始）或本月。 */
    enum class Span { WEEK, MONTH }

    /**
     * 本周（周一开始）或本月从第一天到 [today] 的天数，含今天（FocusView.swift:206-211，`firstWeekday = 2`）：
     * 周三为 3、周日为 7；12 月 8 日为 8。
     */
    fun elapsedDays(span: Span, today: LocalDate): Int = when (span) {
        Span.WEEK -> today.dayOfWeek.value
        Span.MONTH -> today.dayOfMonth
    }

    /**
     * 汇总块的第三行（FocusView.swift:214-218）：有天数时为「日均」（整数除法，天数至少 1），
     * 否则为「平均每次」，没有专注时为「平均每次 —」。
     */
    fun tileAverage(totals: FocusSummary.Totals, days: Int?): String = when {
        days != null -> tr("日均 %@", duration(totals.totalSeconds / maxOf(1, days)))
        totals.sessionCount <= 0 -> tr("平均每次 —")
        else -> tr("平均每次 %@", duration(totals.totalSeconds / totals.sessionCount))
    }

    /** 汇总块第二行「%lld 次专注」（FocusView.swift:124）。 */
    fun sessionCount(totals: FocusSummary.Totals): String = tr("%lld 次专注", totals.sessionCount)

    /**
     * 每日平均专注（FocusView.swift:222-240；概览 05 号模块用，放这里共用）：总时长除以到今天为止的天数，开始日期晚于今天的点不计。
     * [byMonth] 时每个点是一个月，天数 = `max(1, min(开始 + 1 月, 今天 + 1 天) − 开始)`；否则每个点算 1 天。
     * 点的日期是 `yyyy-MM-dd`，解析不了的跳过。[FocusSummary.DayPoint]（专注汇总）与 [FocusPoint]（概览）两种点都能用
     * （Mac 的这个函数只收 `OverviewStore.FocusPoint`）。
     */
    fun dailyAverage(points: List<FocusSummary.DayPoint>, today: LocalDate, byMonth: Boolean = false): Long =
        average(points.map { it.date to it.seconds }, today, byMonth)

    @JvmName("dailyAverageOfFocusPoints")
    fun dailyAverage(points: List<FocusPoint>, today: LocalDate, byMonth: Boolean = false): Long =
        average(points.map { it.start to it.seconds }, today, byMonth)

    private fun average(points: List<Pair<String, Long>>, today: LocalDate, byMonth: Boolean): Long {
        var days = 0L
        var total = 0L
        for ((date, seconds) in points) {
            val start = HabitDates.date(date) ?: continue
            if (start > today) continue
            total += seconds
            days += if (byMonth) {
                val end = minOf(start.plusMonths(1), today.plusDays(1))
                maxOf(1L, ChronoUnit.DAYS.between(start, end))
            } else {
                1L
            }
        }
        return if (days > 0) total / days else 0
    }

    /** 菜单栏、概览用的短格式，不本地化：`2h`、`1h20`、`45m`（FocusView.swift:242-246）。 */
    fun compact(seconds: Long): String {
        val minutes = seconds / 60
        if (minutes >= 60) return if (minutes % 60 == 0L) "${minutes / 60}h" else "${minutes / 60}h${minutes % 60}"
        return "${minutes}m"
    }

    /**
     * `1小时30分` / `25分钟` / `45秒`（FocusView.swift:248-253；中文没有空格）。Mac 用 `String(localized:)` 插值，
     * 所以整数带千分位：`1,000小时`（累计专注、概览的合计可能这么大）。今天页、概览都委托给这里。
     */
    fun duration(seconds: Long): String {
        val minutes = seconds / 60
        if (minutes >= 60) {
            return if (minutes % 60 == 0L) trGrouped("%lld小时", minutes / 60) else trGrouped("%lld小时%lld分", minutes / 60, minutes % 60)
        }
        if (minutes > 0) return trGrouped("%lld分钟", minutes)
        return trGrouped("%lld秒", seconds)
    }

    /**
     * 记录的时间段 `09:00–09:25`（en dash，无空格）；没有结束只写开始，没有开始为 null（FocusView.swift:255-261）。
     * Mac 用固定的 `HH:mm`（不随 12/24 小时制偏好），这里照搬（A66 默认照 Mac），ASCII 数字。
     */
    fun timeRange(session: FocusStore.Session, zone: ZoneId): String? {
        val start = session.startedAt ?: return null
        val format = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone)
        val end = session.endedAt ?: return format.format(start)
        return "${format.format(start)}–${format.format(end)}"
    }

    /**
     * 记录分组的标题（FocusView.swift:263-272）：今天、昨天、同年「M月d日」（en `MMM d`）、跨年「yyyy年M月d日」（en `MMM d, yyyy`）。
     * 模板经 `tr` 取当前语言，按界面语言的 locale 格式化（Mac `AppLanguage.locale`）；「同年」比较的是 [today] 所在的年。
     */
    fun dayTitle(at: Instant, today: LocalDate, zone: ZoneId): String {
        val day = LocalDate.ofInstant(at, zone)
        if (day == today) return tr("今天")
        if (day == today.minusDays(1)) return tr("昨天")
        val pattern = if (day.year == today.year) tr("M月d日") else tr("yyyy年M月d日")
        return DateTimeFormatter.ofPattern(pattern, Strings.language.locale).format(day)
    }

    /** 结束方式的说明；只有三种有文字（FocusView.swift:274-281）。 */
    fun completion(kind: FocusCompletionKind): String? = when (kind) {
        FocusCompletionKind.FOCUS_AND_TASK_COMPLETED -> tr("完成了任务")
        FocusCompletionKind.FOCUS_AND_HABIT_RECORDED -> tr("记录了习惯")
        FocusCompletionKind.COUNTDOWN_ELAPSED -> tr("倒计时结束")
        FocusCompletionKind.FOCUS_ONLY,
        FocusCompletionKind.FOCUS_AND_TASK_CHANGED,
        FocusCompletionKind.TASK_BECAME_INACTIVE,
        FocusCompletionKind.HABIT_BECAME_INACTIVE,
        -> null
    }
}

/**
 * 计时窗、专注区、计时条、托盘的文字（Mac `Features/Focus/FocusTimerViews.swift` 里内联的字符串）。纯函数。
 */
object FocusTimerTexts {
    /** 托盘提示文字的上限（Windows `NOTIFYICONDATA.szTip` 128 个 UTF-16 单元，含结尾 0）。 */
    const val TRAY_TOOLTIP_MAX = 127

    /** 计量打卡数量的范围（FocusTimerViews.swift:203）；初值 1（A59 照 Mac）。 */
    val HABIT_AMOUNT_RANGE: IntRange = 1..9999

    /** 时钟下方的状态：运行中「剩余」（倒计时）/「已专注」（正计时），暂停「已暂停」（FocusTimerViews.swift:167、342）。 */
    fun state(running: FocusTimerStore.Running): String = when {
        !running.isRunning -> tr("已暂停")
        running.isCountdown -> tr("剩余")
        else -> tr("已专注")
    }

    /** 专注区第一行的状态：「专注中」/「已暂停」（FocusTimerViews.swift:23）。 */
    fun sectionState(running: FocusTimerStore.Running): String = if (running.isRunning) tr("专注中") else tr("已暂停")

    /** 正在专注别的目标时专注区的提示（FocusTimerViews.swift:30）。 */
    fun busyElsewhere(running: FocusTimerStore.Running): String = tr("正在专注「%@」，结束后才能开始新的专注", running.title)

    /** 计时窗空状态最后一行（FocusTimerViews.swift:124）。 */
    fun todayFocused(seconds: Long): String = tr("今天已专注 %@", FocusTexts.duration(seconds))

    /** 结果页「本次专注 %@」（FocusTimerViews.swift:278）。 */
    fun resultDuration(result: FocusTimerStore.Result): String = tr("本次专注 %@", FocusTexts.duration(result.seconds))

    /** 习惯打卡行下方「今日 x/y」（FocusTimerViews.swift:208；计时中不刷新，Core 行为）。 */
    fun habitToday(habit: FocusTimerStore.HabitContext): String = tr("今日 %lld/%lld", habit.completed, habit.target)

    /** 计量步进器的文字：数量与单位之间无空格（FocusTimerViews.swift:203，英文表没有译文，用 key）。 */
    fun habitAmount(amount: Int, habit: FocusTimerStore.HabitContext): String = tr("%lld%@", amount, habit.unit ?: "")

    /** 结束并打卡要交给 Store 的数量：计量型为 [amount]，打卡型为 null（FocusTimerViews.swift:205）。 */
    fun recordAmount(amount: Int, habit: FocusTimerStore.HabitContext): Int? = if (habit.isQuantity) amount.coerceIn(HABIT_AMOUNT_RANGE) else null

    /**
     * 托盘的提示文字 / 无障碍标签「正在专注 标题，时钟」（Mac `FocusStatusLabel`，FocusTimerViews.swift:304）。
     * 超过 [TRAY_TOOLTIP_MAX] 时截断标题（末尾加「…」），时钟总是完整的。
     */
    fun trayTooltip(running: FocusTimerStore.Running, max: Int = TRAY_TOOLTIP_MAX): String {
        val clock = FocusTimerStore.clock(running.displaySeconds)
        val full = tr("正在专注 %@，%@", running.title, clock)
        if (full.length <= max) return full
        val overflow = full.length - max + 1
        val keep = (running.title.length - overflow).coerceAtLeast(0)
        val title = running.title.take(keep).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it } + "…"
        return tr("正在专注 %@，%@", title, clock).take(max)
    }
}
