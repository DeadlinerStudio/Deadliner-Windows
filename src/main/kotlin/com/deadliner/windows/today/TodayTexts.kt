package com.deadliner.windows.today

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * 「今天」页的日期文字（名称照 gaps §1.7、§5.1）。[clock] 与 [dayKey] 是 `TodayPlan.clock`、`DailyBriefController.dayKey` 的入口，
 * 供 UI 切片按 gaps 的名字调用；实现只有一份。
 */
object TodayDates {
    /**
     * 页头副标题、「安排今天」里的日期、每日概览的日期（Mac `.dateTime.month().day().weekday(.wide)`）：
     * 中文「12月3日 星期四」，英文「Thursday, Dec 3」。不用 `ofLocalizedPattern`（Zulu 21 输出「12月3日周四」，与 Mac 不同）。
     */
    fun monthDayFullWeekday(date: ZonedDateTime, language: AppLanguage = Strings.language): String {
        val pattern = if (language.isEnglish) "EEEE, MMM d" else "M月d日 EEEE"
        return TimeFormats.formatter(pattern, language).format(date)
    }

    /** 星期简写：中文「周四」，英文「Thu」（7 天条，`TodayPlan.weekLabel`；TodayExtras.swift:446-452）。 */
    fun weekdayShort(date: ZonedDateTime, language: AppLanguage = Strings.language): String =
        TimeFormats.formatter("EEE", language).format(date)

    /** 24 小时制「09:05」，ASCII 数字（同 `TodayPlan.clock`）。 */
    fun clock(instant: Instant, zone: ZoneId = ZoneId.systemDefault()): String = TodayPlan.clock(instant, zone)

    /** 本地日期 `yyyy-MM-dd`（同 `DailyBriefController.dayKey`）。 */
    fun dayKey(instant: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
        com.deadliner.windows.app.DailyBriefController.dayKey(instant, zone)
}

/**
 * 「今天」页灵感卡片的相对时间（Mac `TodayIdeasCard.relative`，`TodayExtras.swift:521-526`：
 * `RelativeDateTimeFormatter`，named 样式，`min(date, now)`）。
 *
 * 与灵感页的 `ui/capture/RelativeTime` 不同：
 * - 晚于现在的时间夹到现在（显示「现在」）；
 * - 取最大的非零日历单位（年、月、周、天、小时、分钟、秒）并**向下取整**：89 分钟为「1小时前」，47 小时为「昨天」，
 *   6.9 天为「6天前」，7 天为「上周」（规格 §10 的实测表）。
 * 措辞与 `RelativeTime` 相同（ICU zh / en 的 relativeTime 数据），不进文案表。
 */
object TodayRelativeTime {
    fun format(date: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault(), language: AppLanguage = Strings.language): String {
        val words = if (language.isEnglish) English else Chinese
        val from = minOf(date, now).atZone(zone)
        val to = now.atZone(zone)
        var cursor = from
        val years = ChronoUnit.YEARS.between(cursor, to)
        cursor = cursor.plusYears(years)
        val months = ChronoUnit.MONTHS.between(cursor, to)
        cursor = cursor.plusMonths(months)
        val days = ChronoUnit.DAYS.between(cursor, to)
        cursor = cursor.plusDays(days)
        val rest = Duration.between(cursor, to)
        return when {
            years > 0 -> words.unit(Unit.YEAR, years)
            months > 0 -> words.unit(Unit.MONTH, months)
            days >= 7 -> words.unit(Unit.WEEK, days / 7)
            days > 0 -> words.unit(Unit.DAY, days)
            rest.toHours() > 0 -> words.unit(Unit.HOUR, rest.toHours())
            rest.toMinutes() > 0 -> words.unit(Unit.MINUTE, rest.toMinutes())
            rest.seconds > 0 -> words.unit(Unit.SECOND, rest.seconds)
            else -> words.now
        }
    }

    private enum class Unit { SECOND, MINUTE, HOUR, DAY, WEEK, MONTH, YEAR }

    private interface Words {
        val now: String
        fun unit(unit: Unit, value: Long): String
    }

    private object Chinese : Words {
        override val now = "现在"

        override fun unit(unit: Unit, value: Long): String {
            when {
                unit == Unit.DAY && value == 1L -> return "昨天"
                unit == Unit.DAY && value == 2L -> return "前天"
                unit == Unit.WEEK && value == 1L -> return "上周"
                unit == Unit.MONTH && value == 1L -> return "上个月"
                unit == Unit.YEAR && value == 1L -> return "去年"
            }
            val word = when (unit) {
                Unit.SECOND -> "秒钟"
                Unit.MINUTE -> "分钟"
                Unit.HOUR -> "小时"
                Unit.DAY -> "天"
                Unit.WEEK -> "周"
                Unit.MONTH -> "个月"
                Unit.YEAR -> "年"
            }
            return "$value${word}前"
        }
    }

    private object English : Words {
        override val now = "now"

        override fun unit(unit: Unit, value: Long): String {
            val named = if (value != 1L) null else when (unit) {
                Unit.DAY -> "yesterday"
                Unit.WEEK -> "last week"
                Unit.MONTH -> "last month"
                Unit.YEAR -> "last year"
                else -> null
            }
            if (named != null) return named
            val word = when (unit) {
                Unit.SECOND -> "second"
                Unit.MINUTE -> "minute"
                Unit.HOUR -> "hour"
                Unit.DAY -> "day"
                Unit.WEEK -> "week"
                Unit.MONTH -> "month"
                Unit.YEAR -> "year"
            }
            return "$value $word${if (value == 1L) "" else "s"} ago"
        }
    }
}
