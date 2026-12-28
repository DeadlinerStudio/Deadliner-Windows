package com.deadliner.windows.i18n

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * 与 Swift 逐字一致的数字格式（05 号模块的统计与分享卡片首先用到；Mac 本机 Swift 实测，见 05 笔记 §8）。
 * Kotlin / Java 的默认行为有三处与 Swift 不同：
 * 1. Swift `Double.rounded()` 是「.5 远离 0」（-2.5 → -3）；`Math.round` 向 +∞ 取半，`kotlin.math.round` 取半到偶。
 * 2. Swift `String(format: "%.1f")` 按二进制精确值取半到偶（1.25 → "1.2"，0.15 → "0.1"），小数点固定为「.」；
 *    Java `String.format` 按十进制展开四舍五入（1.25 → "1.3"）。
 * 3. Swift 的本地化插值 `String(localized: "共 \(n) 天")`、`Text("\(n) 项")` 里的整数带千分位，分隔符跟**系统地区**
 *    （`Locale.current`），不跟界面语言：en_US / zh_CN「1,005」，de_DE / zh-Hans_DE「1.005」。
 *    `String(format: "%lld")` 和普通插值 `"\(n)"` 不分组。
 */
object SwiftNumbers {
    /**
     * 千分位用的 locale：英语 + 系统「区域格式」的地区（[TimeFormats.englishLocale]）。
     * Java 的 `zh-DE` 会得到「1,005」，与 Swift zh-Hans_DE 的「1.005」不一致，所以统一用英语 + 地区（en-DE 得「1.005」）。
     * 测试里由 `PinnedSystemFormats` 固定为 en_US。
     */
    fun groupingLocale(): Locale = TimeFormats.englishLocale(TimeFormats.systemFormatLocale())

    /**
     * Swift `Double` 的 `description`（普通字符串插值 `"\(x)"`）：最短往返表示；指数在 [-4, 16) 之间写成小数（`0.0005`、
     * `10000000.0`），否则写成 `1e-05`、`1.5e+16`。Kotlin `toString()` 在 [1e-3, 1e7) 之间与之逐字相同（JDK 19+ 也是最短往返）。
     */
    fun description(x: Double): String {
        if (x.isNaN()) return "nan"
        if (x.isInfinite()) return if (x > 0) "inf" else "-inf"
        val text = x.toString()
        val e = text.indexOf('E')
        if (e < 0) return text
        val mantissa = text.substring(0, e)
        val exponent = text.substring(e + 1).toInt()
        if (exponent in -4..15) {
            val plain = BigDecimal(text).stripTrailingZeros().toPlainString()
            return if ('.' in plain) plain else "$plain.0"
        }
        val digits = mantissa.removeSuffix(".0")
        val sign = if (exponent < 0) "-" else "+"
        return digits + "e" + sign + kotlin.math.abs(exponent).toString().padStart(2, '0')
    }

    private val specifier = Regex("""%%|%(\d+\$)?(@|lld|ld|llu|lu|d|(?:\.\d+)?f)""")

    /**
     * 把模板里对应 [Grouped] 参数的整数占位符（`%lld`、`%1$lld` …）换成 `%@`，参数换成分好组的文字；其余不动。
     * 由 `Strings.localized` 调用（gaps §2.1-3）。
     */
    internal fun applyGrouped(template: String, args: Array<out Any?>): Pair<String, Array<Any?>> {
        val values = arrayOf(*args)
        var next = 0
        val converted = specifier.replace(template) { m ->
            if (m.value == "%%") return@replace m.value
            val position = m.groupValues[1].takeIf { it.isNotEmpty() }?.dropLast(1)?.toInt()?.minus(1) ?: next++
            val arg = values.getOrNull(position)
            if (arg is Grouped && m.groupValues[2] != "@" && !m.groupValues[2].endsWith("f")) "%${m.groupValues[1]}@" else m.value
        }
        for (i in values.indices) (values[i] as? Grouped)?.let { values[i] = groupedString(it.value) }
        return converted to values
    }
}

/** Swift `Int(x.rounded())`：.5 远离 0，按二进制精确值（0.49999999999999994 → 0）。NaN、无穷按 0（Swift 会崩溃，Core 不会给出）。 */
fun swiftRound(x: Double): Int {
    if (!x.isFinite()) return 0
    return BigDecimal(x).setScale(0, RoundingMode.HALF_UP).toInt()
}

/** Swift `String(format: "%.1f", x)`：取半到偶（按二进制精确值），小数点「.」，ASCII 数字。 */
fun swiftOneDecimal(x: Double): String {
    if (!x.isFinite()) return x.toString()
    return BigDecimal(x).setScale(1, RoundingMode.HALF_EVEN).toPlainString()
}

/** 本地化插值里的整数：带系统地区的千分位（`1005` → en_US「1,005」）。UI 里 Mac 写成 `Text("\(n)")` 的计数也用它。 */
fun groupedString(n: Long, locale: Locale = SwiftNumbers.groupingLocale()): String =
    RegionalFormats.integer(locale).apply { isGroupingUsed = true }.format(n)

fun groupedString(n: Int): String = groupedString(n.toLong())

/**
 * [tr] 的参数包装：这个整数照 Swift 本地化插值带千分位（`tr("共 %lld 天", Grouped(n))`）。只用于 Mac 写成
 * `String(localized: "…\(n)…")` / `Text("…\(n)…")` 的文案；Mac 用 `String(format:)` 或普通插值的地方直接传数字（不分组）。
 */
class Grouped(val value: Long) {
    constructor(value: Int) : this(value.toLong())

    override fun toString(): String = groupedString(value)
}

/** [tr] 的简写：所有 Int / Long 参数都包成 [Grouped]。 */
fun trGrouped(key: String, vararg args: Any?): String =
    tr(key, *Array(args.size) { i ->
        when (val value = args[i]) {
            is Int -> Grouped(value)
            is Long -> Grouped(value)
            else -> value
        }
    })
