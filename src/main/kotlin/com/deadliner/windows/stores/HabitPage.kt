package com.deadliner.windows.stores

import com.deadliner.windows.i18n.tr
import java.time.DayOfWeek
import java.time.LocalDate

// 习惯日期的显示（Mac `HabitDates.weekday` / `dayOfMonth` / `monthDay`，`Features/Habits/HabitsView.swift:373-387`）。
// 写成 [HabitDates] 的扩展（04 新增文件，不改 03 的 HabitModels.kt），调用方式与成员相同：`HabitDates.weekday(raw)`。

/** 星期几：「周日」…「周六」（en `Sun`…`Sat`）；按日期本身算，与每周第一天的设置无关。解析失败为空字符串。 */
fun HabitDates.weekday(raw: String): String {
    val date = date(raw) ?: return ""
    return when (date.dayOfWeek) {
        DayOfWeek.SUNDAY -> tr("周日")
        DayOfWeek.MONDAY -> tr("周一")
        DayOfWeek.TUESDAY -> tr("周二")
        DayOfWeek.WEDNESDAY -> tr("周三")
        DayOfWeek.THURSDAY -> tr("周四")
        DayOfWeek.FRIDAY -> tr("周五")
        DayOfWeek.SATURDAY -> tr("周六")
    }
}

/** 几号，不补零（ASCII 数字）；解析失败为空字符串。 */
fun HabitDates.dayOfMonth(raw: String): String = date(raw)?.dayOfMonth?.toString() ?: ""

/** 「11月5日」（en `11/5`）；解析失败返回原文。 */
fun HabitDates.monthDay(raw: String): String {
    val date = date(raw) ?: return raw
    return tr("%lld月%lld日", date.monthValue, date.dayOfMonth)
}

/**
 * 习惯页显示的内容（Mac `HabitsView` / `HabitsContent`，`Features/Habits/HabitsView.swift:12-15, 81-147`），由 [HabitListState]、
 * 搜索词和「今天」算出。纯函数：「今天」由调用方传入（`AppModel.today()`；Mac 用真实的 `Date()`）。
 * 分组和顺序完全按 Core，不重新分组、不排序（H1）。圆环、日期条、副标题不受搜索影响。
 */
object HabitPage {
    /** 一周日期条的一格（Mac `WeekDayCell`，HabitsView.swift:327-357）。 */
    data class WeekCell(
        val date: String,
        val weekday: String,
        val dayOfMonth: String,
        /** 当天完成度 0…1；选中的格只画实心圆，0 时什么都不画。 */
        val fraction: Double,
        val isSelected: Boolean,
        /** 是今天：星期文字用主色、SemiBold。 */
        val isToday: Boolean,
    )

    /** 一组习惯（组为空时不出现在 [Content.sections] 里）。 */
    data class Section(val kind: Kind, val items: List<HabitItem>) {
        val title: String get() = kind.title
    }

    /** 三组的固定顺序（HabitsView.swift:92-94）。 */
    enum class Kind(private val titleKey: String) {
        DAILY("今日习惯"), PERIOD("周期目标"), UPCOMING("即将复习");

        val title: String get() = tr(titleKey)
    }

    data class Content(
        /** 页头副标题「今日 1/3」「11月5日 0/2」；还没有所选日期的概览时为空字符串。 */
        val subtitle: String,
        /** 完成度圆环（所选日期；没有时 0）。 */
        val fraction: Double,
        val week: List<WeekCell>,
        /** 搜索过滤后、非空的组。 */
        val sections: List<Section>,
        /** 空状态的文字；不显示空状态时为 null（读取中不显示）。 */
        val emptyMessage: String?,
        /** 「读取习惯失败：…」；没有错误为 null。 */
        val errorText: String?,
        /** 所选日期就是今天：「今天」按钮禁用（HabitsView.swift:46）。 */
        val isTodaySelected: Boolean,
    )

    fun content(state: HabitListState, searchText: String, today: LocalDate): Content {
        val daily = HabitListStore.filter(state.dailyHabits, searchText)
        val period = HabitListStore.filter(state.periodGoals, searchText)
        val upcoming = HabitListStore.filter(state.upcomingReviews, searchText)
        val sections = listOf(Section(Kind.DAILY, daily), Section(Kind.PERIOD, period), Section(Kind.UPCOMING, upcoming))
            .filter { it.items.isNotEmpty() }
        return Content(
            subtitle = subtitle(state, today),
            fraction = (state.selectedDay?.fraction ?: 0.0).coerceIn(0.0, 1.0),
            week = state.week.map { day ->
                WeekCell(
                    date = day.date,
                    weekday = HabitDates.weekday(day.date),
                    dayOfMonth = HabitDates.dayOfMonth(day.date),
                    fraction = day.fraction.coerceIn(0.0, 1.0),
                    isSelected = day.date == state.selectedDate,
                    isToday = HabitDates.isToday(day.date, today),
                )
            },
            sections = sections,
            emptyMessage = if (sections.isEmpty() && !state.isLoading) emptyMessage(searchText) else null,
            errorText = state.errorMessage?.let { tr("读取习惯失败：%@", it) },
            isTodaySelected = HabitDates.isToday(state.selectedDate, today),
        )
    }

    /** 页头副标题（HabitsView.swift:12-15）：`%@ %lld/%lld`（英文表没有译文，用 key：`Today 1/3`）。 */
    fun subtitle(state: HabitListState, today: LocalDate): String {
        val day = state.selectedDay ?: return ""
        val label = if (HabitDates.isToday(state.selectedDate, today)) tr("今日") else HabitDates.monthDay(state.selectedDate)
        return tr("%@ %lld/%lld", label, day.completed, day.total)
    }

    /**
     * 空状态的文字（HabitsView.swift:142）。判断的是**未去空白**的搜索词（过滤时去空白）：只输入空格时显示「没有找到匹配的习惯」，
     * 列表其实没过滤。照搬 Mac。
     */
    fun emptyMessage(searchText: String): String =
        if (searchText.isEmpty()) tr("这一天没有需要打卡的习惯") else tr("没有找到匹配的习惯")
}
