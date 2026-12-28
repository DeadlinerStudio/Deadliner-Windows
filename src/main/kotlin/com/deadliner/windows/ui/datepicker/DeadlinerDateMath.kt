package com.deadliner.windows.ui.datepicker

import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** 选择器的组成部分：只选日期、只选时间、日期加时间（Mac `DeadlinerDatePickerMode`，`Features/Common/DeadlinerDatePicker.swift:15-20`）。 */
enum class DatePickerMode {
    DATE,
    TIME,
    DATE_AND_TIME;

    val hasDate: Boolean get() = this != TIME
    val hasTime: Boolean get() = this != DATE
}

/**
 * 日期选择的取值范围；null 表示该侧不限（Mac `DatePickerBounds`，DeadlinerDatePicker.swift:4-12）。
 * 任务编辑器不设上下限（08 §D.3）；习惯、概览等用到时再传。
 */
data class DatePickerBounds(val lower: ZonedDateTime? = null, val upper: ZonedDateTime? = null) {
    companion object {
        val UNBOUNDED = DatePickerBounds()

        fun from(date: ZonedDateTime) = DatePickerBounds(lower = date)

        fun through(date: ZonedDateTime) = DatePickerBounds(upper = date)

        fun between(lower: ZonedDateTime, upper: ZonedDateTime) = DatePickerBounds(lower, upper)
    }
}

/**
 * 选择器里的日期计算，与视图分开以便测试（Mac `DeadlinerDateMath`，DeadlinerDatePicker.swift:22-160）。
 * 日历一律从周一开始（08 §D.8：不读区域设置的首日）；时区由调用方传（界面用 `ZoneId.systemDefault()`）。
 *
 * 与 Swift Calendar.date(bySettingHour:) 一致，跳时取下一个有效时刻，回拨取第一次出现的钟面时间。
 */
object DeadlinerDateMath {
    /** 快捷日期（面板第一行）。 */
    enum class QuickDay(private val key: String) {
        TODAY("今天"),
        TOMORROW("明天"),
        WEEKEND("本周末"),
        NEXT_MONDAY("下周一");

        val title: String get() = tr(key)
    }

    /** 常用时间（时, 分）；胶囊文字 `"%d:%02d"`，不走文案表（DeadlinerDatePicker.swift:38, 291）。 */
    val commonTimes: List<Pair<Int, Int>> = listOf(9 to 0, 12 to 0, 18 to 0, 23 to 59)

    /** 常用时间胶囊的文字（9:00、23:59）。 */
    fun commonTimeTitle(hour: Int, minute: Int): String = String.format(Locale.ROOT, "%d:%02d", hour, minute)

    /**
     * 快捷日期（DeadlinerDatePicker.swift:46-57）：「本周末」是本周六，周日当天算今天；「下周一」总是下一周的周一
     * （今天是周一时为 7 天后，周日时为明天）。
     */
    fun day(quick: QuickDay, today: LocalDate): LocalDate = when (quick) {
        QuickDay.TODAY -> today
        QuickDay.TOMORROW -> today.plusDays(1)
        QuickDay.WEEKEND -> if (today.dayOfWeek == DayOfWeek.SUNDAY) today else today.plusDays(6L - today.dayOfWeek.value)
        QuickDay.NEXT_MONDAY -> today.plusDays(8L - today.dayOfWeek.value)
    }

    /** 取 [day] 的年月日和 [time] 的时分，秒为 0（DeadlinerDatePicker.swift:60-63）。 */
    fun combine(day: LocalDate, time: ZonedDateTime, zone: ZoneId = time.zone): ZonedDateTime =
        setTime(time.hour, time.minute, day, zone)

    /** [day] 那天的 [hour]:[minute]:00（DeadlinerDatePicker.swift:65-67）。 */
    fun setTime(hour: Int, minute: Int, day: LocalDate, zone: ZoneId): ZonedDateTime {
        val local = day.atTime(hour, minute)
        val transition = zone.rules.getTransition(local)
        return if (transition?.isGap == true) transition.instant.atZone(zone) else local.atZone(zone)
    }

    /**
     * 某月的格子：固定 6 行 × 7 列（周一到周日），不属于本月的位置为 null（DeadlinerDatePicker.swift:78-86）。
     * 1 日前空 `dayOfWeek - 1` 格（周一 = 0）。
     */
    fun monthGrid(month: YearMonth): List<List<LocalDate?>> {
        val first = month.atDay(1)
        val leading = first.dayOfWeek.value - 1
        val cells = ArrayList<LocalDate?>(42)
        repeat(leading) { cells += null }
        for (d in 0 until month.lengthOfMonth()) cells += first.plusDays(d.toLong())
        while (cells.size < 42) cells += null
        return cells.chunked(7)
    }

    /**
     * 按模式把值限制在范围内（DeadlinerDatePicker.swift:89-104）：只选日期时按整天比较、保留原来的时分；
     * 其他模式按时刻比较，低于下限取下限、高于上限取上限。
     */
    fun clamp(date: ZonedDateTime, bounds: DatePickerBounds, mode: DatePickerMode = DatePickerMode.DATE_AND_TIME): ZonedDateTime {
        val zone = date.zone
        if (mode == DatePickerMode.DATE) {
            val day = date.toLocalDate()
            val lower = bounds.lower?.withZoneSameInstant(zone)?.toLocalDate()
            if (lower != null && day < lower) return combine(lower, date, zone)
            val upper = bounds.upper?.withZoneSameInstant(zone)?.toLocalDate()
            if (upper != null && day > upper) return combine(upper, date, zone)
            return date
        }
        bounds.lower?.let { if (date.toInstant() < it.toInstant()) return it.withZoneSameInstant(zone) }
        bounds.upper?.let { if (date.toInstant() > it.toInstant()) return it.withZoneSameInstant(zone) }
        return date
    }

    /** 这一天是否有任何时刻落在范围内（DeadlinerDatePicker.swift:107-112）。 */
    fun isSelectable(day: LocalDate, bounds: DatePickerBounds, zone: ZoneId): Boolean {
        bounds.lower?.let { if (day < it.withZoneSameInstant(zone).toLocalDate()) return false }
        bounds.upper?.let { if (day > it.withZoneSameInstant(zone).toLocalDate()) return false }
        return true
    }

    /**
     * 月历能否翻到 [month] + [offset]：翻过去的月份里至少要有一天可选（DeadlinerDatePicker.swift:421-429）。
     * 往前：目标月最后一刻不早于下限当天 0 点；往后：目标月 1 日 0 点不晚于上限。
     */
    fun canPage(month: YearMonth, offset: Int, bounds: DatePickerBounds, zone: ZoneId): Boolean {
        val target = month.plusMonths(offset.toLong())
        val lower = bounds.lower
        if (offset < 0 && lower != null) return !target.atEndOfMonth().isBefore(lower.withZoneSameInstant(zone).toLocalDate())
        val upper = bounds.upper
        if (offset > 0 && upper != null) return !target.atDay(1).atStartOfDay(zone).toInstant().isAfter(upper.toInstant())
        return true
    }

    /**
     * 解析手输时间：「9」「9:30」「0930」「930」「9.30」「9：30」（DeadlinerDatePicker.swift:115-130）。
     * 先去掉首尾空格（Swift `.whitespaces`，不去换行）；按 `:`、`：`、`.` 切开并丢掉空段（"9::30" 有效）；
     * 两段 → 时、分；一段且全是数字 → 1～2 位为时，3～4 位为「时 + 两位分」。数字按 Swift `Int()`：可带 +/-、只认 ASCII
     * （全角「９３０」无效）。时 0～23、分 0～59。
     */
    fun parseTime(text: String): Pair<Int, Int>? {
        val trimmed = text.trimSwiftSpaces()
        val parts = trimmed.split(':', '：', '.').filter { it.isNotEmpty() }
        val hour: Int?
        val minute: Int?
        if (parts.size == 2) {
            hour = SwiftText.parseInt(parts[0])
            minute = SwiftText.parseInt(parts[1])
        } else if (parts.size == 1 && trimmed.isNotEmpty() && trimmed.all(::isNumber)) {
            when (SwiftText.graphemeCount(trimmed)) {
                1, 2 -> {
                    hour = SwiftText.parseInt(trimmed)
                    minute = 0
                }
                3, 4 -> {
                    hour = SwiftText.parseInt(trimmed.dropLast(2))
                    minute = SwiftText.parseInt(trimmed.takeLast(2))
                }
                else -> return null
            }
        } else {
            return null
        }
        if (hour == null || minute == null || hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /** Swift `Character.isNumber`：十进制数字、字母数字（罗马数字等）、其他数字（½ 等）。 */
    private fun isNumber(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    /** 时间框的文字 `HH:mm`（DeadlinerDatePicker.swift:338-341）。 */
    fun timeString(date: ZonedDateTime): String = String.format(Locale.ROOT, "%02d:%02d", date.hour, date.minute)

    /**
     * 字段上显示的文字（DeadlinerDatePicker.swift:133-151）：今天 / 明天 / 「M月d日 EEE」，跨年时「yyyy年M月d日 EEE」
     * （英文 `EEE, MMM d` / `EEE, MMM d, yyyy`），日期加时间时后接「 HH:mm」。格式按界面语言的 locale（`AppLanguage.locale`），
     * 不是系统 locale。[now] 与 [date] 换到同一时区比较。
     */
    fun label(date: ZonedDateTime, mode: DatePickerMode, now: ZonedDateTime): String {
        val time = timeString(date)
        if (!mode.hasDate) return time
        val today = now.withZoneSameInstant(date.zone).toLocalDate()
        val day = date.toLocalDate()
        val dayText = when (day) {
            today -> tr("今天")
            today.plusDays(1) -> tr("明天")
            else -> {
                val pattern = if (day.year == today.year) tr("M月d日 EEE") else tr("yyyy年M月d日 EEE")
                TimeFormats.formatter(pattern).format(date)
            }
        }
        return if (mode.hasTime) "$dayText $time" else dayText
    }

    /** 月份标题「2026年12月」/「December 2026」（DeadlinerDatePicker.swift:153-159）。 */
    fun monthTitle(month: YearMonth): String =
        DateTimeFormatter.ofPattern(tr("yyyy年M月"), Strings.language.locale).format(month)

    /**
     * 星期表头（从周一排）：中文写死「一 … 日」，英文为系统极短名 M T W T F S S（Mac `AppLanguage.weekdays(.narrow)`，
     * `Sources/Core/AppLanguage.swift:14-24`）。
     */
    fun weekdayHeaders(): List<String> =
        if (Strings.language.isEnglish) {
            DayOfWeek.entries.map { it.getDisplayName(TextStyle.NARROW_STANDALONE, Locale.US) }
        } else {
            listOf("一", "二", "三", "四", "五", "六", "日")
        }
}
