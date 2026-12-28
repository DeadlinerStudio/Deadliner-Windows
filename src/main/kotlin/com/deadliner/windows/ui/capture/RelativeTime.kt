package com.deadliner.windows.ui.capture

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.time.Duration
import java.time.Instant
import java.time.Period
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * 灵感卡片的相对时间（Mac `Date.formatted(.relative(presentation: .named))`，`Features/Capture/CaptureView.swift:249`）：
 * 完整单位名、「昨天 / 前天 / 上周」这类命名说法；以绘制时的「现在」为基准；晚于现在的时间显示「X分钟后」，**不**夹到现在。
 *
 * 规则（tests-shots §3.6 用 Foundation 实测的对照表）：
 * - 不足 24 小时：秒（0 秒为「现在」）→ 分钟（按分钟四舍五入，满 60 进小时）→ 小时（按小时四舍五入）；
 * - 满 24 小时：按本地**日历日**之差取天（1 天「昨天」，2 天中文「前天」、英文「2 days ago」）；
 * - 满 7 天按周、满 1 个月按月、满 1 年按年，各自按下一级的余数四舍五入（14 天「2周前」、60 天「2个月前」）。
 * Windows 上没有 ICU 的相对时间格式化（不新增依赖），中英文措辞照 ICU 的 zh / en 数据写死在这里（不是界面文案，不进文案表）。
 */
object RelativeTime {
    fun format(date: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault(), language: AppLanguage = Strings.language): String {
        val words = if (language.isEnglish) English else Chinese
        val seconds = Duration.between(date, now).seconds
        val past = seconds >= 0
        val magnitude = abs(seconds)
        if (magnitude < 24 * 3600) {
            if (magnitude == 0L) return words.now
            if (magnitude < 60) return words.unit(Unit.SECOND, magnitude, past)
            val minutes = (magnitude + 30) / 60
            if (minutes < 60) return words.unit(Unit.MINUTE, minutes, past)
            val hours = (magnitude + 1800) / 3600
            return words.unit(Unit.HOUR, hours, past)
        }
        val from = if (past) date.atZone(zone).toLocalDate() else now.atZone(zone).toLocalDate()
        val to = if (past) now.atZone(zone).toLocalDate() else date.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(from, to).coerceAtLeast(1)
        val period = Period.between(from, to)
        if (period.years >= 1) return words.unit(Unit.YEAR, period.years + if (period.months >= 6) 1L else 0L, past)
        val months = period.toTotalMonths()
        if (months >= 1) {
            val rest = ChronoUnit.DAYS.between(from.plusMonths(months), to)
            val monthLength = from.plusMonths(months).lengthOfMonth()
            return words.unit(Unit.MONTH, months + if (rest * 2 >= monthLength) 1L else 0L, past)
        }
        if (days >= 7) return words.unit(Unit.WEEK, (days + 3) / 7, past)
        return words.unit(Unit.DAY, days, past)
    }

    private enum class Unit { SECOND, MINUTE, HOUR, DAY, WEEK, MONTH, YEAR }

    private interface Words {
        val now: String
        fun unit(unit: Unit, value: Long, past: Boolean): String
    }

    /** ICU zh 的 relativeTime 数据（Foundation 的 named 样式）。 */
    private object Chinese : Words {
        override val now = "现在"

        override fun unit(unit: Unit, value: Long, past: Boolean): String {
            named(unit, value, past)?.let { return it }
            val word = when (unit) {
                Unit.SECOND -> "秒钟"
                Unit.MINUTE -> "分钟"
                Unit.HOUR -> "小时"
                Unit.DAY -> "天"
                Unit.WEEK -> "周"
                Unit.MONTH -> "个月"
                Unit.YEAR -> "年"
            }
            return "$value$word${if (past) "前" else "后"}"
        }

        private fun named(unit: Unit, value: Long, past: Boolean): String? = when {
            unit == Unit.DAY && value == 1L -> if (past) "昨天" else "明天"
            unit == Unit.DAY && value == 2L -> if (past) "前天" else "后天"
            unit == Unit.WEEK && value == 1L -> if (past) "上周" else "下周"
            unit == Unit.MONTH && value == 1L -> if (past) "上个月" else "下个月"
            unit == Unit.YEAR && value == 1L -> if (past) "去年" else "明年"
            else -> null
        }
    }

    /** ICU en 的 relativeTime 数据（Foundation 的 named 样式；英文没有「前天」，2 天为「2 days ago」）。 */
    private object English : Words {
        override val now = "now"

        override fun unit(unit: Unit, value: Long, past: Boolean): String {
            named(unit, value, past)?.let { return it }
            val word = when (unit) {
                Unit.SECOND -> "second"
                Unit.MINUTE -> "minute"
                Unit.HOUR -> "hour"
                Unit.DAY -> "day"
                Unit.WEEK -> "week"
                Unit.MONTH -> "month"
                Unit.YEAR -> "year"
            }
            val counted = "$value $word${if (value == 1L) "" else "s"}"
            return if (past) "$counted ago" else "in $counted"
        }

        private fun named(unit: Unit, value: Long, past: Boolean): String? = when {
            value != 1L -> null
            unit == Unit.DAY -> if (past) "yesterday" else "tomorrow"
            unit == Unit.WEEK -> if (past) "last week" else "next week"
            unit == Unit.MONTH -> if (past) "last month" else "next month"
            unit == Unit.YEAR -> if (past) "last year" else "next year"
            else -> null
        }
    }
}
