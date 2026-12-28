package com.deadliner.windows.today

import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr

/**
 * 「今天」页的样式（「设置 → 今天」；Mac `TodayStyle`，`Features/Today/TodayExtras.swift:5-44`）。
 * 简洁是原来的样子，标准与完整在它上面逐步加内容。[rawValue] 是 `today.style` 里存的值；未知值按简洁。
 */
enum class TodayStyle(val rawValue: String, private val titleKey: String) {
    CLASSIC("classic", "简洁"),
    STANDARD("standard", "标准"),
    FULL("full", "完整");

    val title: String get() = tr(titleKey)

    /** 设置里的说明；完整样式的说明是否提到 Lifi 取决于 Lifi 是否可用（TodayExtras.swift:20-32）。 */
    fun detail(lifiAvailable: Boolean): String = when (this) {
        CLASSIC -> tr("只显示进行中的任务和今天要打卡的习惯。")
        STANDARD -> tr("在简洁的基础上，加上今天已完成的任务、日历中今天的日程和今天的专注。")
        FULL -> if (lifiAvailable) {
            tr("在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组、把日程和任务排在一起的时间轴、灵感和 Lifi 今日建议。")
        } else {
            tr("在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组、把日程和任务排在一起的时间轴和灵感。")
        }
    }

    /** 标准：今天已完成、今天的日程、专注。 */
    val showsCompleted: Boolean get() = this != CLASSIC
    val showsAgenda: Boolean get() = this != CLASSIC
    val showsFocus: Boolean get() = this != CLASSIC

    /** 完整：接下来 7 天、明天到期、时间轴、灵感、Lifi 今日建议。 */
    val showsWeek: Boolean get() = this == FULL
    val splitsTomorrow: Boolean get() = this == FULL
    val showsTimeline: Boolean get() = this == FULL
    val showsIdeas: Boolean get() = this == FULL
    val showsLifi: Boolean get() = this == FULL

    companion object {
        val DEFAULT = CLASSIC

        fun fromStorage(raw: String?): TodayStyle = entries.firstOrNull { it.rawValue == raw } ?: DEFAULT
    }
}

/**
 * 「今天」页的设置（Mac `@AppStorage`，`TodayView.swift:115-120`）。
 *
 * `today.collapsedGroups`：收起的任务分组，逗号分隔的 [TodayPlan.Group.rawValue]。**没有这个键**时默认收起「尚未开始」；
 * **空字符串**表示全部展开（用户展开了所有分组），两者不同，写入空集合时存 `""` 而不是删除键。
 */
object TodaySettings {
    const val STYLE_KEY = "today.style"
    const val COLLAPSED_KEY = "today.collapsedGroups"

    /** 没有设置时收起的分组。 */
    val DEFAULT_COLLAPSED_RAW: String = TodayPlan.Group.NOT_STARTED.rawValue

    fun style(settings: SettingsStore): TodayStyle = TodayStyle.fromStorage(settings.string(STYLE_KEY))

    fun setStyle(settings: SettingsStore, style: TodayStyle) = settings.putString(STYLE_KEY, style.rawValue)

    fun collapsedGroups(settings: SettingsStore): Set<TodayPlan.Group> = decodeCollapsed(settings.string(COLLAPSED_KEY))

    fun setCollapsedGroups(settings: SettingsStore, groups: Set<TodayPlan.Group>) =
        settings.putString(COLLAPSED_KEY, encodeCollapsed(groups))

    /** 展开 / 收起一个分组。 */
    fun toggleCollapsed(settings: SettingsStore, group: TodayPlan.Group) {
        val current = collapsedGroups(settings)
        setCollapsedGroups(settings, if (group in current) current - group else current + group)
    }

    /** 读：没有键（null）按默认；不认识的名字忽略（TodayView.swift:219）。 */
    fun decodeCollapsed(raw: String?): Set<TodayPlan.Group> =
        (raw ?: DEFAULT_COLLAPSED_RAW).split(",").mapNotNull(TodayPlan.Group::fromRaw).toSet()

    /** 写：按分组顺序，逗号分隔；空集合为空字符串（TodayView.swift:220）。 */
    fun encodeCollapsed(groups: Set<TodayPlan.Group>): String =
        TodayPlan.Group.entries.filter { it in groups }.joinToString(",") { it.rawValue }
}

/**
 * 平台差异（A8=b，gaps §1.1）：Windows 不读系统日历，「今天的日程」与完整样式的时间轴都不显示。
 * [TodayStyle] 的 9 个开关与 Mac 逐字一致；界面只在右栏顶部（Mac `sideTop`，TodayView.swift:422-429）再判断 [showsCalendar]。
 */
object TodayPlatform {
    const val showsCalendar: Boolean = false
}
