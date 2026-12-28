package com.deadliner.windows.core

import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * 自定义的日期范围，起止都包含在内（按天；Mac `Features/Common/DateRangePicker.swift:3-80`）。[start] 总不晚于 [end]：构造时传反了自动对调。
 * Mac 存的是本地 0 点的 `Date`，这里直接用 [LocalDate]，与时区无关；要判断某个时刻时由调用方先转成本地日期。
 * 用于「即将到期」的自定义范围（`menubar.upcomingCustomRange`，07 的设置与 01 的托盘摘要）；存储格式见 [encoded]。
 */
@ConsistentCopyVisibility
data class DateRange private constructor(val start: LocalDate, val end: LocalDate) {
    /** 结束日的下一天，即 Core 使用的 `[start, endExclusive)`。 */
    val endExclusive: LocalDate get() = end.plusDays(1)

    val dayCount: Int get() = ChronoUnit.DAYS.between(start, end).toInt() + 1

    operator fun contains(day: LocalDate): Boolean = day in start..end

    /** 存进设置的写法：`yyyy-MM-dd|yyyy-MM-dd`。 */
    val encoded: String get() = "$start|$end"

    /** 「10月12日 – 12月31日」，起止同一天只写一个；不在今年（[today] 那一年）的日期带年份，两端各自判断。 */
    fun label(today: LocalDate): String {
        fun text(day: LocalDate): String {
            val pattern = if (day.year == today.year) tr("M月d日") else tr("yyyy年M月d日")
            return DateTimeFormatter.ofPattern(pattern, Strings.language.locale).format(day)
        }
        return if (start == end) text(start) else "${text(start)} – ${text(end)}"
    }

    /** 一个快捷选项；[title] 是当前语言的文字。 */
    data class Preset(val title: String, val range: DateRange)

    companion object {
        /** 外面写的 `DateRange(a, b)` 就是它。这个类里面写 `DateRange(a, b)` 会直接调私有构造函数、不对调，所以类内一律用 [of]。 */
        operator fun invoke(a: LocalDate, b: LocalDate): DateRange = of(a, b)

        private fun of(a: LocalDate, b: LocalDate): DateRange = if (a <= b) DateRange(a, b) else DateRange(b, a)

        /**
         * 读回 [encoded]；不是恰好两段日期时为 null。只认 `yyyy-MM-dd`（Mac 的 `DateFormatter` 还能读 `2026-1-5` 这样的写法，
         * 但存的值都是自己写的，不会出现）。
         */
        fun decode(raw: String?): DateRange? {
            val parts = SwiftText.split(raw ?: return null, '|')
            if (parts.size != 2) return null
            return try {
                of(LocalDate.parse(parts[0]), LocalDate.parse(parts[1]))
            } catch (_: DateTimeParseException) {
                null
            }
        }

        /** 快捷选项：最近 7 天、最近 30 天、本季度、今年。 */
        fun presets(today: LocalDate): List<Preset> {
            val quarterStart = LocalDate.of(today.year, (today.monthValue - 1) / 3 * 3 + 1, 1)
            return listOf(
                Preset(tr("最近 7 天"), of(today.minusDays(6), today)),
                Preset(tr("最近 30 天"), of(today.minusDays(29), today)),
                Preset(tr("本季度"), of(quarterStart, quarterStart.plusMonths(3).minusDays(1))),
                Preset(tr("今年"), of(LocalDate.of(today.year, 1, 1), LocalDate.of(today.year, 12, 31))),
            )
        }

        /** 默认范围：最近 30 天。 */
        fun fallback(today: LocalDate): DateRange = of(today.minusDays(29), today)
    }
}
