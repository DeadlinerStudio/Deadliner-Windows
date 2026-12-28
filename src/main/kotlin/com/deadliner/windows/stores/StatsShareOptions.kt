package com.deadliner.windows.stores

import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.safeFileName
import com.deadliner.windows.i18n.tr

// 分享窗口的可选内容与记忆（Mac `Features/Overview/StatsShareStyle.swift`）。外观（配色值、字体、形状）由 05 UI 负责，
// 这里只有标识、标题、尺寸数据和保存规则。各枚举的 [rawValue] 写进 settings.json，与 Mac 的 UserDefaults 值相同。

/** 共用：按 rawValue 找枚举值。 */
interface StatsShareRaw {
    val rawValue: String
}

/** 排版（:6-42）：概要 360 高、活动 480 高、长图高度随内容；概要与活动最多放 3 个数字。 */
enum class StatsShareLayout(override val rawValue: String, private val titleKey: String, val height: Int?, val capacity: Int?) : StatsShareRaw {
    SUMMARY("summary", "概要", 360, 3),
    ACTIVITY("activity", "活动", 480, 3),
    REPORT("report", "长图", null, null);

    val title: String get() = tr(titleKey)

    /** 「1:1」「3:4」「高度随内容」。 */
    val ratio: String
        get() = when (this) {
            SUMMARY -> "1:1"
            ACTIVITY -> "3:4"
            REPORT -> tr("高度随内容")
        }
}

/** 风格（:45-76）：卡片 / 极简 / 杂志 / 票据。 */
enum class StatsShareStyle(override val rawValue: String, private val titleKey: String) : StatsShareRaw {
    CARDS("cards", "卡片"),
    MINIMAL("minimal", "极简"),
    EDITORIAL("editorial", "杂志"),
    RECEIPT("receipt", "票据");

    val title: String get() = tr(titleKey)
}

/** 配色（:79-95）。颜色值见 design-tokens.json `statsShare.palettes`，由 UI 实现。 */
enum class StatsSharePalette(override val rawValue: String, private val titleKey: String) : StatsShareRaw {
    FRESH("fresh", "清新"),
    NIGHT("night", "夜幕"),
    VIVID("vivid", "炫彩"),
    PAPER("paper", "纸本"),
    FOREST("forest", "森林"),
    SUNSET("sunset", "落日"),
    INK("ink", "墨黑");

    val title: String get() = tr(titleKey)
}

/** 可以放进卡片的数字（:221-297）。声明顺序就是显示顺序。 */
enum class StatsShareItem(override val rawValue: String, private val titleKey: String, val group: Group) : StatsShareRaw {
    TOTAL("total", "任务总数", Group.TASKS),
    COMPLETION_RATE("completionRate", "完成率", Group.TASKS),
    OVERDUE("overdue", "逾期", Group.TASKS),
    PENDING("pending", "进行中", Group.TASKS),
    ABANDONED("abandoned", "已放弃", Group.TASKS),
    ACTIVE_DAYS("activeDays", "活跃天数", Group.RHYTHM),
    LONGEST_STREAK("longestStreak", "最长连续", Group.RHYTHM),
    BEST_DAY("bestDay", "单日最多", Group.RHYTHM),
    DAILY_AVERAGE("dailyAverage", "日均完成", Group.RHYTHM),
    AVERAGE_TIME("averageTime", "平均完成用时", Group.RHYTHM),
    BUSIEST_PERIOD("busiestPeriod", "最活跃时段", Group.RHYTHM),
    BEST_MONTH("bestMonth", "最多的一月", Group.RHYTHM),
    MONTHLY_AVERAGE("monthlyAverage", "月均完成", Group.RHYTHM),
    AHEAD("ahead", "超前完成", Group.TIMING),
    EARLY("early", "提前完成", Group.TIMING),
    LATE("late", "逾期完成", Group.TIMING),
    FOCUS_TIME("focusTime", "专注时长", Group.FOCUS),
    FOCUS_SESSIONS("focusSessions", "专注次数", Group.FOCUS);

    val title: String get() = tr(titleKey)

    /** 内容区的分组：任务 / 节奏 / 完成时机 / 专注。 */
    enum class Group(private val titleKey: String) {
        TASKS("任务"),
        RHYTHM("节奏"),
        TIMING("完成时机"),
        FOCUS("专注");

        val title: String get() = tr(titleKey)
        val items: List<StatsShareItem> get() = StatsShareItem.entries.filter { it.group == this }
    }

    /** 全部时间没有按天的数据和专注；有日期范围时没有近 12 个月（:66-73）。 */
    fun isAvailable(allTime: Boolean): Boolean = when (this) {
        ACTIVE_DAYS, LONGEST_STREAK, BEST_DAY, DAILY_AVERAGE, AVERAGE_TIME, FOCUS_TIME, FOCUS_SESSIONS -> !allTime
        BEST_MONTH, MONTHLY_AVERAGE -> allTime
        else -> true
    }

    companion object {
        fun available(allTime: Boolean): List<StatsShareItem> = entries.filter { it.isAvailable(allTime) }

        /** 第一次打开时每种排版的默认数字（:78-87）。 */
        fun defaults(layout: StatsShareLayout, allTime: Boolean): List<StatsShareItem> = when (layout) {
            StatsShareLayout.SUMMARY -> if (allTime) listOf(OVERDUE, PENDING, ABANDONED) else listOf(OVERDUE, ACTIVE_DAYS, LONGEST_STREAK)
            StatsShareLayout.ACTIVITY -> if (allTime) listOf(OVERDUE, BEST_MONTH, MONTHLY_AVERAGE) else listOf(ACTIVE_DAYS, LONGEST_STREAK, BEST_DAY)
            StatsShareLayout.REPORT ->
                if (allTime) listOf(TOTAL, COMPLETION_RATE, OVERDUE, PENDING, ABANDONED, BUSIEST_PERIOD)
                else listOf(TOTAL, COMPLETION_RATE, OVERDUE, ACTIVE_DAYS, AVERAGE_TIME, BUSIEST_PERIOD, FOCUS_TIME)
        }
    }
}

/** 长图里可以加的图表（:91-106）。声明顺序就是显示顺序。 */
enum class StatsShareSection(override val rawValue: String, private val titleKey: String) : StatsShareRaw {
    ACTIVITY("activity", "完成活动"),
    FOCUS_CATEGORIES("focusCategories", "专注分类"),
    TIMING("timing", "完成时机"),
    PERIODS("periods", "完成时间分布");

    val title: String get() = tr(titleKey)

    /** 全部时间没有专注数据。 */
    fun isAvailable(allTime: Boolean): Boolean = this != FOCUS_CATEGORIES || !allTime
}

/** 卡片上放什么：数字、图表与几项开关（:109-121）。 */
data class StatsShareOptions(
    val items: List<StatsShareItem>,
    val sections: List<StatsShareSection> = StatsShareSection.entries,
    /** 完成率、逾期下面写与前一时段的比较。 */
    val comparison: Boolean = true,
    val span: Boolean = true,
    val generated: Boolean = true,
    val brand: Boolean = true,
) {
    companion object {
        fun defaults(layout: StatsShareLayout, allTime: Boolean) = StatsShareOptions(StatsShareItem.defaults(layout, allTime))
    }
}

/**
 * 分享窗口记住的选择（:124-147；读写规则见 `StatsShareSheet.swift:8-15, 213-255`）。数字按排版与「是否全部时间」分别保存
 * （逗号分隔的 rawValue）。不认识的保存值回到缺省。
 */
object StatsShareSettings {
    const val LAYOUT_KEY = "overview.share.layout"
    const val STYLE_KEY = "overview.share.style"
    const val PALETTE_KEY = "overview.share.palette"
    const val SECTIONS_KEY = "overview.share.sections"
    const val COMPARISON_KEY = "overview.share.comparison"
    const val SPAN_KEY = "overview.share.span"
    const val GENERATED_KEY = "overview.share.generated"
    const val BRAND_KEY = "overview.share.brand"

    fun itemsKey(layout: StatsShareLayout, allTime: Boolean): String = "overview.share.items.${layout.rawValue}.${if (allTime) "all" else "range"}"

    /** null → null；否则按 `,` 拆开（省略空段），按 [all] 的固定顺序输出，忽略不认识的值（`""` → 空）。 */
    fun <T : StatsShareRaw> decode(raw: String?, all: List<T>): List<T>? {
        if (raw == null) return null
        val picked = raw.split(",").filter { it.isNotEmpty() }.toSet()
        return all.filter { it.rawValue in picked }
    }

    /** rawValue 逗号连接，保持传入顺序。 */
    fun encode(values: List<StatsShareRaw>): String = values.joinToString(",") { it.rawValue }

    private fun <T : StatsShareRaw> stored(settings: SettingsStore, key: String, all: List<T>, default: T): T =
        settings.string(key)?.let { raw -> all.firstOrNull { it.rawValue == raw } } ?: default

    fun layout(settings: SettingsStore) = stored(settings, LAYOUT_KEY, StatsShareLayout.entries, StatsShareLayout.SUMMARY)
    fun style(settings: SettingsStore) = stored(settings, STYLE_KEY, StatsShareStyle.entries, StatsShareStyle.CARDS)
    fun palette(settings: SettingsStore) = stored(settings, PALETTE_KEY, StatsSharePalette.entries, StatsSharePalette.FRESH)

    fun setLayout(settings: SettingsStore, value: StatsShareLayout) = settings.putString(LAYOUT_KEY, value.rawValue)
    fun setStyle(settings: SettingsStore, value: StatsShareStyle) = settings.putString(STYLE_KEY, value.rawValue)
    fun setPalette(settings: SettingsStore, value: StatsSharePalette) = settings.putString(PALETTE_KEY, value.rawValue)

    /** 已选的数字（`loadItems`，:218-221）：没有保存过时用排版的默认。 */
    fun items(settings: SettingsStore, layout: StatsShareLayout, allTime: Boolean): List<StatsShareItem> =
        decode(settings.string(itemsKey(layout, allTime)), StatsShareItem.entries) ?: StatsShareItem.defaults(layout, allTime)

    /** 勾选或取消一项（:230-241）：按固定顺序保存，返回新的选择。 */
    fun toggle(settings: SettingsStore, layout: StatsShareLayout, allTime: Boolean, current: List<StatsShareItem>, item: StatsShareItem, on: Boolean): List<StatsShareItem> {
        val next = current.filter { it != item } + if (on) listOf(item) else emptyList()
        val ordered = StatsShareItem.entries.filter { it in next }
        settings.putString(itemsKey(layout, allTime), encode(ordered))
        return ordered
    }

    /** 已选的数字是否已满（只数「已选且可用」的项；长图没有上限）。 */
    fun isFull(layout: StatsShareLayout, items: List<StatsShareItem>, allTime: Boolean): Boolean {
        val capacity = layout.capacity ?: return false
        return items.count { it.isAvailable(allTime) } >= capacity
    }

    /** 已选的图表：没有保存过时为全部。 */
    fun sections(settings: SettingsStore): List<StatsShareSection> =
        decode(settings.string(SECTIONS_KEY), StatsShareSection.entries) ?: StatsShareSection.entries

    fun setSection(settings: SettingsStore, current: List<StatsShareSection>, section: StatsShareSection, on: Boolean): List<StatsShareSection> {
        val ordered = StatsShareSection.entries.filter { if (it == section) on else it in current }
        settings.putString(SECTIONS_KEY, encode(ordered))
        return ordered
    }

    /** 当前排版与范围的完整选项。 */
    fun options(settings: SettingsStore, layout: StatsShareLayout, allTime: Boolean) = StatsShareOptions(
        items = items(settings, layout, allTime),
        sections = sections(settings),
        comparison = settings.boolean(COMPARISON_KEY, true),
        span = settings.boolean(SPAN_KEY, true),
        generated = settings.boolean(GENERATED_KEY, true),
        brand = settings.boolean(BRAND_KEY, true),
    )

    /** 「恢复默认」（`resetContent`，:244-251）：清掉这个排版的数字、图表回到全部、四个开关打开；不动排版、风格、配色。 */
    fun resetContent(settings: SettingsStore, layout: StatsShareLayout, allTime: Boolean) {
        settings.remove(itemsKey(layout, allTime))
        settings.remove(SECTIONS_KEY)
        for (key in listOf(COMPARISON_KEY, SPAN_KEY, GENERATED_KEY, BRAND_KEY)) settings.putBoolean(key, true)
    }
}

/** 导出文件名（Mac `StatsShareSheet.swift:89-92`、`OverviewReviewWorkspace.swift:199`，再按汇总 C11 用 [safeFileName] 去掉 Windows 不允许的字符）。 */
object StatsShareExport {
    /** 「Deadliner 任务统计 2026年11月.png」（en「Deadliner task stats November 2026.png」）。 */
    fun fileName(title: String): String {
        val cleaned = title.replace("/", "-").replace(":", "-")
        return safeFileName(tr("Deadliner 任务统计 %@", cleaned)) + ".png"
    }

    /** 月度复盘海报「Deadliner-复盘-2026-10-01.png」；没有月份时用「上月」。 */
    fun reviewFileName(monthStart: String?): String {
        val name = tr("Deadliner-复盘-%@.png", monthStart ?: tr("上月"))
        return safeFileName(name.removeSuffix(".png")) + ".png"
    }
}
