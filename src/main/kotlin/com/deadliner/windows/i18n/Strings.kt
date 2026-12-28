package com.deadliner.windows.i18n

import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * 界面语言（01 §2.16「界面语言」）：系统语言以 en 开头用英文，其他一律中文。
 * 进程内不切换；离屏截图按参考图的语言设 [Strings.language]。
 */
enum class AppLanguage(val tag: String) {
    ZH_HANS("zh-Hans"),
    EN("en");

    val isEnglish: Boolean get() = this == EN

    /** 日期格式化用的 locale：英文 en_US，否则 zh_CN（避免中文界面出现英文日期或反之）。 */
    val locale: Locale get() = if (isEnglish) Locale.US else Locale.SIMPLIFIED_CHINESE

    /** 列举分隔符：英文 ", "，中文 "、"。 */
    val listSeparator: String get() = if (isEnglish) ", " else "、"

    companion object {
        fun detect(locale: Locale = Locale.getDefault()): AppLanguage =
            if (locale.language.equals("en", ignoreCase = true)) EN else ZH_HANS
    }
}

/**
 * 文案表：照 Mac「中文即 key」。`strings/strings.json` 是 Mac 导出的全部文案（复制方法见 scripts/sync_strings.py），
 * `strings/platform-overrides.json` 是 A7 的平台替换表（只改显示文字）和 Windows 专用文案。
 *
 * 查找顺序：平台替换 → strings.json 当前语言 → key 本身（英文为空的条目是纯占位符或标点，两种语言相同）。
 */
object Strings {
    @Volatile
    var language: AppLanguage = AppLanguage.detect()

    class Entry(val zh: String, val en: String?)

    /** strings.json：key → 中英文。 */
    val table: Map<String, Entry> by lazy {
        val array = Json.parseToJsonElement(resource("strings/strings.json")) as JsonArray
        array.associate { element ->
            val o = element.jsonObject
            val key = o.getValue("key").jsonPrimitive.content
            key to Entry(
                zh = o["zh-Hans"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() } ?: key,
                en = o["en"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() },
            )
        }
    }

    /** platform-overrides.json 的 overrides 段。 */
    val overrides: Map<String, Entry> by lazy { overrideSection("overrides") }

    /** platform-overrides.json 的 windowsOnly 段（key 不在 strings.json 里）。 */
    val windowsOnly: Map<String, Entry> by lazy { overrideSection("windowsOnly") }

    private val overrideFile: JsonObject by lazy {
        Json.parseToJsonElement(resource("strings/platform-overrides.json")) as JsonObject
    }

    private fun overrideSection(name: String): Map<String, Entry> =
        (overrideFile[name] as? JsonObject).orEmpty().mapValues { (_, value) ->
            val o = value.jsonObject
            Entry(zh = o.getValue("zh").jsonPrimitive.content, en = o["en"]?.jsonPrimitive?.contentOrNull)
        }

    /** 当前语言下 key 对应的原始模板（未格式化，仍是 Swift 占位符）。 */
    fun template(key: String, language: AppLanguage = this.language): String {
        val entry = overrides[key] ?: windowsOnly[key] ?: table[key] ?: return key
        return when (language) {
            AppLanguage.ZH_HANS -> entry.zh
            AppLanguage.EN -> entry.en ?: entry.zh
        }
    }

    fun localized(key: String, args: Array<out Any?>, language: AppLanguage = this.language): String {
        val template = template(key, language)
        if (args.isEmpty()) return template
        // region 05：Grouped 参数带系统地区的千分位（gaps §2.1-3）
        if (args.any { it is Grouped }) {
            val (grouped, values) = SwiftNumbers.applyGrouped(template, args)
            return String.format(language.locale, kotlinFormat(grouped), *roundLikeSwift(grouped, values))
        }
        // endregion 05
        return String.format(language.locale, kotlinFormat(template), *roundLikeSwift(template, args))
    }

    private val anySpecifier = Regex("""%%|%(\d+\$)?(@|lld|ld|llu|lu|d|(?:\.(\d+))?f)""")

    /**
     * `%.1f` 的舍入照 Mac：`String(format:)` 按二进制精确值「四舍六入五成双」（1.25 → 1.2，1.15 存成 1.1499… → 1.1），
     * Java 的 Formatter 按十进制展开四舍五入（1.25 → 1.3）。所以 `f` 格式的 Double/Float 参数先换成按 HALF_EVEN 定好位数的 BigDecimal。
     */
    private fun roundLikeSwift(template: String, args: Array<out Any?>): Array<out Any?> {
        var result: Array<Any?>? = null
        var implicit = 0
        for (m in anySpecifier.findAll(template)) {
            if (m.value == "%%") continue
            val index = m.groupValues[1].removeSuffix("$").toIntOrNull()?.minus(1) ?: implicit++
            if (!m.groupValues[2].endsWith("f") || index !in args.indices) continue
            val value = (args[index] as? Double) ?: (args[index] as? Float)?.toDouble() ?: continue
            if (!value.isFinite()) continue
            val precision = m.groupValues[3].toIntOrNull() ?: 6
            val copy = result ?: Array<Any?>(args.size) { args[it] }.also { result = it }
            copy[index] = BigDecimal(value).setScale(precision, RoundingMode.HALF_EVEN)
        }
        return result ?: args
    }

    private val swiftSpecifier = Regex("""%(\d+\$)?(@|lld|ld|llu|lu|d|(?:\.\d+)?f)""")

    /**
     * Swift 占位符换成 Java 写法：`%@` → `%s`，`%lld` → `%d`，带序号的 `%1$@` → `%1$s`；`%.1f`、`%%` 不变。
     * `${applicationName}` 这类快捷指令占位不是格式符，原样保留。
     */
    fun kotlinFormat(template: String): String = swiftSpecifier.replace(template) { m ->
        val index = m.groupValues[1]
        when (val kind = m.groupValues[2]) {
            "@" -> "%${index}s"
            "lld", "ld", "llu", "lu", "d" -> "%${index}d"
            else -> "%$index$kind"
        }
    }

    private fun resource(path: String): String =
        (Strings::class.java.classLoader.getResourceAsStream(path) ?: error("missing resource $path"))
            .use { String(it.readBytes(), Charsets.UTF_8) }
}

/**
 * 按当前语言取文案。key 与 strings.json 逐字相同（中文原文，含 Swift 占位符）；查不到时显示 key 本身。
 * 例：`tr("已同步 %@", time)`。
 */
fun tr(key: String, vararg args: Any?): String = Strings.localized(key, args)

/** 列举：英文用 ", "，中文用 "、"。 */
fun List<String>.joinLocalized(): String = joinToString(Strings.language.listSeparator)
