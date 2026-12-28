package com.deadliner.windows.tray

import com.deadliner.windows.core.DateRange
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.i18n.tr

/**
 * 托盘图标与面板的设置（Mac `MenuBarSettings`，`MenuBar/MenuBarSettings.swift`）。键名原样保留 `menubar.*`（09 附录 A），只存本机。
 * 07 的「托盘」分类写，01 的托盘读；[read] 是两边共用的一份解码。值的写法与 Mac 相同：枚举存原始值，列表用逗号分隔。
 */
object TraySettings {
    const val ENABLED_KEY = "menubar.enabled"
    const val STYLE_KEY = "menubar.style"
    const val FIELDS_KEY = "menubar.fields"
    const val PANEL_STYLE_KEY = "menubar.panelStyle"
    const val SECTIONS_KEY = "menubar.sections"
    const val STATS_KEY = "menubar.stats"
    const val UPCOMING_RANGE_KEY = "menubar.upcomingRange"
    const val UPCOMING_CUSTOM_RANGE_KEY = "menubar.upcomingCustomRange"
    const val FOCUS_CHART_KEY = "menubar.focusChart"

    const val ENABLED_DEFAULT = true

    /** 解码后的全部设置。 */
    data class Values(
        val enabled: Boolean,
        val style: StatusItemStyle,
        val fields: List<StatusField>,
        val panelStyle: PanelStyle,
        val sections: List<PanelSection>,
        val stats: List<PanelStat>,
        val upcomingRange: UpcomingRange,
        /** 自定义范围；没设过或读不懂为 null（显示时用 `DateRange.fallback(today)`）。 */
        val upcomingCustomRange: DateRange?,
        val focusChart: FocusChartOrientation,
    )

    fun read(settings: SettingsStore) = Values(
        enabled = settings.boolean(ENABLED_KEY, ENABLED_DEFAULT),
        style = StatusItemStyle.fromStorage(settings.string(STYLE_KEY)),
        fields = StatusField.decode(settings.string(FIELDS_KEY)),
        panelStyle = PanelStyle.fromStorage(settings.string(PANEL_STYLE_KEY)),
        sections = PanelSection.decode(settings.string(SECTIONS_KEY)),
        stats = PanelStat.decode(settings.string(STATS_KEY)),
        upcomingRange = UpcomingRange.fromStorage(settings.string(UPCOMING_RANGE_KEY)),
        upcomingCustomRange = DateRange.decode(settings.string(UPCOMING_CUSTOM_RANGE_KEY)),
        focusChart = FocusChartOrientation.fromStorage(settings.string(FOCUS_CHART_KEY)),
    )
}

/** 图标显示的样式（:113-135）。Windows 通知区只能放图标：数量画进图标，「多项数据」「胶囊」的内容放悬停提示（A10 a，归 01）。 */
enum class StatusItemStyle(val rawValue: String, private val titleKey: String) {
    ICON("icon", "只显示图标"),
    ICON_COUNT("iconCount", "图标和数量"),
    STATS("stats", "多项数据"),
    CAPSULE("capsule", "胶囊（下一个截止）");

    val title: String get() = tr(titleKey)

    companion object {
        val DEFAULT = ICON_COUNT
        fun fromStorage(raw: String?): StatusItemStyle = entries.firstOrNull { it.rawValue == raw } ?: DEFAULT
    }
}

/** 「多项数据」里可选的数据项（:138-177）。 */
enum class StatusField(val rawValue: String, private val labelKey: String, private val titleKey: String) {
    TODAY("today", "今日", "今天到期的任务数"),
    OVERDUE("overdue", "逾期", "已逾期的任务数"),
    HABITS("habits", "习惯", "今日习惯完成情况"),
    FOCUS("focus", "专注", "今日专注时长"),
    NEXT("next", "下一个", "下一个截止的剩余时间");

    /** 数值上方的小字标签。 */
    val label: String get() = tr(labelKey)

    /** 设置里的说明。 */
    val title: String get() = tr(titleKey)

    companion object {
        val DEFAULTS = listOf(TODAY, OVERDUE, HABITS)

        /** 没有一个认识的值时回到默认（含空串；与 [PanelSection]、[PanelStat] 不同）。 */
        fun decode(raw: String?): List<StatusField> = decodeList(raw.orEmpty(), entries) { it.rawValue }.ifEmpty { DEFAULTS }

        fun encode(fields: List<StatusField>): String = fields.joinToString(",") { it.rawValue }

        /** 设置里开关一项：结果按枚举顺序；最后一项关不掉（SettingsView.swift:373-380）。 */
        fun toggled(current: List<StatusField>, field: StatusField, on: Boolean): List<StatusField> =
            toggledList(current, field, on).ifEmpty { listOf(field) }
    }
}

/** 点开后的面板风格（:180-194）。 */
enum class PanelStyle(val rawValue: String, private val titleKey: String) {
    DASHBOARD("dashboard", "仪表盘"),
    LIST("list", "列表菜单");

    val title: String get() = tr(titleKey)

    companion object {
        val DEFAULT = LIST
        fun fromStorage(raw: String?): PanelStyle = entries.firstOrNull { it.rawValue == raw } ?: DEFAULT
    }
}

/** 面板里可选的模块（:197-221）。 */
enum class PanelSection(val rawValue: String, private val titleKey: String) {
    OVERVIEW("overview", "今日概况"),
    TASKS("tasks", "即将到期的任务"),
    HABITS("habits", "今日习惯"),
    FOCUS_CHART("focusChart", "最近 7 天专注"),
    QUICK_ADD("quickAdd", "快速新建"),
    SYNC("sync", "同步状态");

    val title: String get() = tr(titleKey)

    companion object {
        val DEFAULTS: List<PanelSection> = entries.toList()

        /** 没设过为默认；空串为空列表（可以全部关掉）。 */
        fun decode(raw: String?): List<PanelSection> = if (raw == null) DEFAULTS else decodeList(raw, entries) { it.rawValue }

        fun encode(sections: List<PanelSection>): String = sections.joinToString(",") { it.rawValue }

        fun toggled(current: List<PanelSection>, section: PanelSection, on: Boolean): List<PanelSection> = toggledList(current, section, on)
    }
}

/** 面板顶部的数据格，最多 [MAX_COUNT] 个（:17-66）。 */
enum class PanelStat(val rawValue: String, private val titleKey: String, private val detailKey: String) {
    DUE_TODAY("dueToday", "今天到期", "今天剩余时间内到期的任务"),
    DUE_TOMORROW("dueTomorrow", "明天到期", "明天到期的任务"),
    DUE_THIS_WEEK("dueThisWeek", "本周到期", "从现在到本周日结束前到期的任务"),
    OVERDUE("overdue", "已逾期", "已过截止时间、尚未完成的任务"),
    ACTIVE("active", "进行中", "所有未完成、未放弃的任务"),
    ACTIVE_TODAY("activeToday", "今日进行中", "时间段（开始到截止）覆盖今天的任务"),
    ACTIVE_THIS_WEEK("activeThisWeek", "本周进行中", "时间段（开始到截止）覆盖本周的任务"),
    PENDING_THIS_WEEK("pendingThisWeek", "本周待完成", "本周日结束前到期、尚未完成的任务（含已逾期）"),
    HABITS("habits", "今日习惯", "今天已完成 / 需要完成的习惯"),
    FOCUS_TODAY("focusToday", "今日专注", "今天的专注时长"),
    FOCUS_THIS_WEEK("focusThisWeek", "本周专注", "本周（周一起）的专注时长");

    val title: String get() = tr(titleKey)
    val detail: String get() = tr(detailKey)

    companion object {
        const val MAX_COUNT = 4
        val DEFAULTS = listOf(DUE_TODAY, OVERDUE, ACTIVE, FOCUS_TODAY)

        /** 没设过为默认；空串为空列表。不截到 [MAX_COUNT]（Mac 也不截，由界面挡住第五项，见 [canToggle]）。 */
        fun decode(raw: String?): List<PanelStat> = if (raw == null) DEFAULTS else decodeList(raw, entries) { it.rawValue }

        fun encode(stats: List<PanelStat>): String = stats.joinToString(",") { it.rawValue }

        fun toggled(current: List<PanelStat>, stat: PanelStat, on: Boolean): List<PanelStat> = toggledList(current, stat, on)

        /** 已选满时其他项的开关不可用（SettingsView.swift:421）。 */
        fun canToggle(current: List<PanelStat>, stat: PanelStat): Boolean = stat in current || current.size < MAX_COUNT
    }
}

/** 「即将到期」列表的时间范围（:69-82）。预设范围总是包含已逾期的任务，自定义范围只看 [TraySettings.UPCOMING_CUSTOM_RANGE_KEY]。 */
enum class UpcomingRange(val rawValue: String, private val titleKey: String) {
    TODAY("today", "今天"),
    THREE_DAYS("threeDays", "3 天内"),
    WEEK("week", "本周"),
    ALL("all", "全部"),
    CUSTOM("custom", "自定义");

    val title: String get() = tr(titleKey)

    companion object {
        val DEFAULT = ALL
        fun fromStorage(raw: String?): UpcomingRange = entries.firstOrNull { it.rawValue == raw } ?: DEFAULT
    }
}

/** 面板里「最近 7 天专注」的排列方向（:85-99）：竖向柱子、日期在下方；横向条、每天一行，右侧显示时长。 */
enum class FocusChartOrientation(val rawValue: String, private val titleKey: String) {
    VERTICAL("vertical", "竖向"),
    HORIZONTAL("horizontal", "横向");

    val title: String get() = tr(titleKey)

    companion object {
        val DEFAULT = VERTICAL
        fun fromStorage(raw: String?): FocusChartOrientation = entries.firstOrNull { it.rawValue == raw } ?: DEFAULT
    }
}

/** 逗号分隔的原始值 → 列表：忽略空段和不认识的值，保留存着的顺序（Swift `split(separator:)` + `compactMap`）。 */
private fun <T> decodeList(raw: String, all: List<T>, rawValue: (T) -> String): List<T> =
    SwiftText.split(raw, ',').mapNotNull { part -> all.firstOrNull { rawValue(it) == part } }

private fun <T : Enum<T>> toggledList(current: List<T>, item: T, on: Boolean): List<T> =
    (current.filter { it != item } + if (on) listOf(item) else emptyList()).sortedBy { it.ordinal }
