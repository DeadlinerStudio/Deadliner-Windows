package com.deadliner.windows.i18n

import com.deadliner.windows.platform.WindowsNative
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.time.temporal.TemporalAccessor
import java.util.Locale

/** 12 小时制（上午/下午、AM/PM）或 24 小时制。 */
enum class HourCycle { H12, H23 }

/**
 * 时分的格式，随系统的 12/24 小时制（Mac 的 `Date.FormatStyle` 跟随「系统设置 → 通用 → 日期与时间 → 24 小时制」）。
 * 时分的 locale 按界面语言（[AppLanguage.locale]）。带日期的 [dateTime]：中文界面按中文格式；英文界面的日期部分按
 * 「英语 + 系统地区」（[englishLocale]，规格 01 §3.9：Mac 的格式用界面语言 + 系统地区），如 en_GB「Wed, 9 Dec 2026」。
 *
 * Mac 实测（2026-12-09，zh_CN / en_US 加 `@hours=h12|h23`）：
 *
 * | 样式 | 中文 24 小时 | 中文 12 小时 | 英文 12 小时 | 英文 24 小时 |
 * |---|---|---|---|---|
 * | `.formatted(date: .omitted, time: .shortened)` | `9:05` | `上午9:05` | `9:05 AM` | `09:05` |
 * | `.dateTime.hour().minute()`（也用在带日期的格式里） | `09:05` | `上午9:05` | `9:05 AM` | `09:05` |
 *
 * 英文 AM/PM 前是窄不换行空格 U+202F。中文 12 小时制的时段不只上午/下午：0–4 点「凌晨」、5–7 点「早上」、8–11 点「上午」、
 * 12 点「中午」、13–18 点「下午」、19–23 点「晚上」（0:00 也是「凌晨12:00」，JDK 的 `B` 在这一刻给「午夜」，所以自己映射）。
 *
 * 系统偏好由 [systemPreference] 提供：Windows 上读用户的「短时间」格式（[WindowsNative.userUses24HourClock]），
 * 其他平台（Mac 上开发、测试）没有偏好，按界面语言的默认：中文 24 小时制、英文 12 小时制。系统地区由 [systemFormatLocale]
 * 提供（「区域格式」）。测试和离屏截图把两者固定为「没有偏好、en_US」（测试的 `PinnedSystemFormats`），结果不随电脑设置变。
 *
 * 还没接入、以后也要走这里的 Mac 格式（2026-12-09 Mac 实测，zh_CN / zh_CN@h12 / en_US / en_US@h23）：通知（`MacNotificationGateway.swift:185/216`，`.dateTime.month().day().hour().minute()`）：「12月9日 21:30」
 *   「12月9日 晚上9:30」「Dec 9 at 9:30 PM」「Dec 9 at 21:30」。
 */
object TimeFormats {
    /** 系统的 12/24 小时制；null 为没有偏好。测试里可以替换。 */
    @Volatile
    var systemPreference: () -> HourCycle? = {
        WindowsNative.userUses24HourClock()?.let { if (it) HourCycle.H23 else HourCycle.H12 }
    }

    /** 系统「区域格式」的 locale（英文界面的日期按其地区排，见 [englishLocale]）。测试里可以替换。 */
    @Volatile
    var systemFormatLocale: () -> Locale = { Locale.getDefault(Locale.Category.FORMAT) }

    /** 实际使用的小时制：有系统偏好用偏好，否则中文 24 小时制、英文 12 小时制。 */
    fun hourCycle(language: AppLanguage = Strings.language, preference: HourCycle? = systemPreference()): HourCycle =
        preference ?: if (language.isEnglish) HourCycle.H12 else HourCycle.H23

    /** `.formatted(date: .omitted, time: .shortened)` 的模式（侧栏「已同步 9:05」）。中文 12 小时制的 `B` 见 [formatter]。 */
    fun shortTimePattern(language: AppLanguage = Strings.language, cycle: HourCycle = hourCycle(language)): String = when {
        cycle == HourCycle.H12 -> if (language.isEnglish) "h:mm\u202Fa" else "Bh:mm"
        language.isEnglish -> "HH:mm"
        else -> "H:mm"
    }

    /** `.dateTime.hour().minute()` 的模式（快速添加的提醒时间，以及详情、快速添加、分享导入里带日期的时分）。 */
    fun hourMinutePattern(language: AppLanguage = Strings.language, cycle: HourCycle = hourCycle(language)): String = when {
        cycle == HourCycle.H12 -> if (language.isEnglish) "h:mm\u202Fa" else "Bh:mm"
        else -> "HH:mm"
    }

    /**
     * 按 [pattern] 建格式（locale 为界面语言）。模式里的 `B`（只出现在中文 12 小时制的时分里）换成 Mac 的时段名；
     * 其余与 `DateTimeFormatter.ofPattern` 相同，所以 `B` 不能出现在引号里。
     */
    fun formatter(pattern: String, language: AppLanguage = Strings.language): DateTimeFormatter {
        val period = pattern.indexOf('B')
        if (period < 0) return RegionalFormats.appendDate(DateTimeFormatterBuilder(), pattern, language).toFormatter(language.locale)
        return RegionalFormats.appendDate(DateTimeFormatterBuilder(), pattern.substring(0, period), language)
            .appendText(ChronoField.HOUR_OF_DAY, ZH_DAY_PERIODS)
            .appendPattern(pattern.substring(period + 1))
            .toFormatter(language.locale)
    }

    /** 只有时分（`.shortened`）。 */
    fun shortTime(at: TemporalAccessor, language: AppLanguage = Strings.language, cycle: HourCycle = hourCycle(language)): String =
        formatter(shortTimePattern(language, cycle), language).format(at)

    /** 只有时分（`.dateTime.hour().minute()`）。 */
    fun hourMinute(at: TemporalAccessor, language: AppLanguage = Strings.language, cycle: HourCycle = hourCycle(language)): String =
        formatter(hourMinutePattern(language, cycle), language).format(at)

    /** 英文界面的日期 locale：英语 + [formatLocale] 的地区（Windows「区域格式」，如 en-GB、zh-CN → en_CN）；没有地区时 en_US。 */
    fun englishLocale(formatLocale: Locale = systemFormatLocale()): Locale =
        if (formatLocale.country.isEmpty()) Locale.US else Locale.Builder().setLanguage("en").setRegion(formatLocale.country).build()

    /**
     * 年月日（[weekday] 时带缩写星期）加时分：Mac `.dateTime.year().month().day()[.weekday(.abbreviated)].hour().minute()`
     * （任务详情、快速添加预览、分享导入的确认框）。
     * - 中文：「2026年12月9日 周三 21:30」/「2026年12月9日 21:30」，时分见 [hourMinutePattern]。
     * - 英文：日期按 [englishLocale] 的本地化骨架 `yMMMEd` / `yMMMd`，接「 at 」和时分（Mac 各英语地区都是「日期 at 时间」）。
     *   Mac 实测（2026-12-09）与 JDK 21 的日期部分一致的地区：en_US「Wed, Dec 9, 2026」、en_GB / en_AU / en_NZ / en_SG
     *   「Wed, 9 Dec 2026」、en_IE「Wed 9 Dec 2026」、en_CA / en_CN「Wed, Dec 9, 2026」；不一致的（JDK 的 CLDR 较旧）：
     *   en_DE（Mac「Wed 9. Dec 2026」）、en_IN（JDK「Wed, 9 Dec, 2026」）。AM/PM 仍按 en_US 写「PM」：JDK 的 en_CA、en_NZ、
     *   en_SG 写成「p.m.」「pm」，Mac 是「PM」；只有 en_AU、en_GB 的 12 小时制 Mac 写「pm」，与 Windows 不同。
     */
    fun dateTime(
        at: TemporalAccessor,
        weekday: Boolean,
        language: AppLanguage = Strings.language,
        cycle: HourCycle = hourCycle(language),
        formatLocale: Locale = systemFormatLocale(),
    ): String = dateTime(at, weekday, language, cycle, formatLocale, year = true)

    /** 聊天提案只显示月、日、星期与时分。其余调用方沿用带年份的格式。 */
    fun dateTime(
        at: TemporalAccessor,
        weekday: Boolean,
        language: AppLanguage = Strings.language,
        cycle: HourCycle = hourCycle(language),
        formatLocale: Locale = systemFormatLocale(),
        year: Boolean,
    ): String {
        if (!language.isEnglish) {
            val date = (if (year) "y年" else "") + (if (weekday) "M月d日 EEE " else "M月d日 ")
            return formatter(date + hourMinutePattern(language, cycle), language).format(at)
        }
        val locale = englishLocale(formatLocale)
        val skeleton = (if (year) "y" else "") + (if (weekday) "MMMEd" else "MMMd")
        return RegionalFormats.englishDate(skeleton, locale).format(at) + " at " + hourMinute(at, language, cycle)
    }

    /**
     * 年月日加时分秒：Mac `.formatted(date: .abbreviated, time: .standard)`（设置「同步日志」的时间，SettingsView.swift:332）。实测
     * （2026-12-09，zh_CN / zh_CN@h12 / en_US / en_US@h23）：「2026年12月9日 21:30:05」「2026年12月9日 晚上9:30:05」
     * 「Dec 9, 2026 at 9:30:05 PM」「Dec 9, 2026 at 21:30:05」。日期部分同 [dateTime]。
     * 24 小时制的小时：中文 `H`（同 [shortTimePattern] 的 `9:05`）、英文 `HH`，按 `.shortened` 的规律推的，Mac 上没有单独量个位数的小时。
     */
    fun dateTimeWithSeconds(
        at: TemporalAccessor,
        language: AppLanguage = Strings.language,
        cycle: HourCycle = hourCycle(language),
        formatLocale: Locale = systemFormatLocale(),
    ): String {
        val time = formatter(shortTimePattern(language, cycle).replace("mm", "mm:ss"), language).format(at)
        if (!language.isEnglish) return formatter("y年M月d日 ", language).format(at) + time
        val locale = englishLocale(formatLocale)
        return RegionalFormats.englishDate("yMMMd", locale).format(at) + " at " + time
    }

    /** 中文 12 小时制的时段名（Mac zh_CN `@hours=h12` 逐小时实测）。 */
    private val ZH_DAY_PERIODS: Map<Long, String> = (0L..23L).associateWith { hour ->
        when (hour) {
            in 0..4 -> "凌晨"
            in 5..7 -> "早上"
            in 8..11 -> "上午"
            12L -> "中午"
            in 13..18 -> "下午"
            else -> "晚上"
        }
    }
}
