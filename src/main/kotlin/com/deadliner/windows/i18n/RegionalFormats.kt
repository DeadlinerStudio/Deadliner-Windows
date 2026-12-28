package com.deadliner.windows.i18n

import java.text.Collator
import java.text.DecimalFormat
import java.text.NumberFormat
import java.text.RuleBasedCollator
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import java.util.ResourceBundle

/**
 * Core 附带的 Windows 精简运行时没有 jdk.localedata。应用只需中英文、按系统地区的英文日期和
 * 分组符、以及标题排序的本地规则。备用数据由 scripts/ExportLocaleData.java 在完整 JDK 21 导出。
 * 不替换或改写 Core 的运行时。正式运行时优先使用自身的区域数据。
 */
internal object RegionalFormats {
    private val compact = ModuleLayer.boot().findModule("jdk.localedata").isEmpty

    private fun <T> table(name: String, parse: (List<String>) -> T): Map<String, T> {
        val stream = requireNotNull(javaClass.getResourceAsStream("/locale/$name.tsv"))
        return stream.bufferedReader().useLines { lines ->
            buildMap {
                for (line in lines) {
                    if (line.isBlank() || line.startsWith('#')) continue
                    val fields = line.split('\t')
                    val value = parse(fields.drop(1))
                    for (key in fields.first().split(' ')) put(key, value)
                }
            }
        }
    }

    private val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")
    private val shortNames = weekdays.mapIndexed { i, day -> (i + 1L) to "周$day" }.toMap()
    private val fullNames = weekdays.mapIndexed { i, day -> (i + 1L) to "星期$day" }.toMap()

    // 日期模板由应用和 strings.json 提供。将中文星期写成确定的映射，避免精简 JVM 悄悄用英文。
    fun appendDate(builder: DateTimeFormatterBuilder, pattern: String, language: AppLanguage): DateTimeFormatterBuilder {
        if (language.isEnglish || 'E' !in pattern) return builder.appendPattern(pattern)
        val start = pattern.indexOf('E')
        var end = start + 1
        while (end < pattern.length && pattern[end] == 'E') end++
        return builder.appendPattern(pattern.substring(0, start))
            .appendText(ChronoField.DAY_OF_WEEK, if (end - start == 4) fullNames else shortNames)
            .appendPattern(pattern.substring(end))
    }

    private data class Region(val patterns: Map<String, String>, val separator: Char, val months: Map<Long, String>)
    private val regions by lazy {
        table("english-regions") { row ->
            require(row.size == 17)
            Region(listOf("yMMMEd", "yMMMd", "MMMEd", "MMMd").zip(row).toMap(), row[4].toInt().toChar(),
                row.drop(5).mapIndexed { i, month -> (i + 1L) to month }.toMap())
        }
    }

    fun englishDate(skeleton: String, locale: Locale): DateTimeFormatter =
        if (compact) bundledDate(skeleton, locale) else {
            val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(skeleton, IsoChronology.INSTANCE, locale)
            DateTimeFormatter.ofPattern(pattern, locale)
        }

    internal fun bundledDate(skeleton: String, locale: Locale): DateTimeFormatter {
        val region = regions[locale.country] ?: regions.getValue("US")
        val pattern = region.patterns.getValue(skeleton)
        return DateTimeFormatterBuilder().appendPattern(pattern.substringBefore("MMM"))
            .appendText(ChronoField.MONTH_OF_YEAR, region.months)
            .appendPattern(pattern.substringAfter("MMM")).toFormatter(locale)
    }

    fun integer(locale: Locale): NumberFormat {
        val format = NumberFormat.getIntegerInstance(locale)
        if (compact && format is DecimalFormat) {
            regions[locale.country]?.let { region ->
                format.decimalFormatSymbols = format.decimalFormatSymbols.apply { groupingSeparator = region.separator }
            }
        }
        return format
    }

    private val tailoredRules by lazy { table("collation") { it.single() } }
    private val lookup = ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT)

    fun baseCollator(locale: Locale): RuleBasedCollator =
        if (compact) bundledCollator(locale) else Collator.getInstance(locale) as RuleBasedCollator

    internal fun bundledCollator(locale: Locale): RuleBasedCollator {
        val root = Collator.getInstance(Locale.ROOT) as RuleBasedCollator
        if (locale == Locale.ROOT) return root
        val suffix = lookup.getCandidateLocales("collation", locale).firstNotNullOfOrNull {
            tailoredRules[it.toLanguageTag()]
        } ?: return root
        return RuleBasedCollator(root.rules + suffix)
    }
}
