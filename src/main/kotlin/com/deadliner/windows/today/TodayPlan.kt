package com.deadliner.windows.today

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusTexts
import com.deadliner.windows.stores.HabitDates
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.CardLayout
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * 「今天」页的数据整理（Mac `TodayPlan`，`Features/Today/TodayView.swift:6-91` 与 `TodayExtras.swift:71-171`）：
 * 进行中的任务按紧急程度分组，习惯只取今天要打卡的。只做展示层的筛选与排序，任务状态与习惯是否需要打卡都来自 Core。
 *
 * 「天」都按 [zone] 的本地日历计算（Swift `Calendar.current`），跨夏令时也按日历日加减，不是固定 24 小时。
 */
object TodayPlan {
    /** 任务分组；[rawValue] 是 `today.collapsedGroups` 里存的名字（与 Mac 相同）。顺序即显示顺序。 */
    enum class Group(val rawValue: String, private val titleKey: String) {
        OVERDUE("overdue", "已逾期"),
        DUE_TODAY("dueToday", "今天到期"),
        DUE_TOMORROW("dueTomorrow", "明天到期"),
        IN_PROGRESS("inProgress", "其他进行中"),
        NOT_STARTED("notStarted", "尚未开始"),
        COMPLETED_TODAY("completedToday", "今天已完成");

        val title: String get() = tr(titleKey)

        companion object {
            fun fromRaw(raw: String): Group? = entries.firstOrNull { it.rawValue == raw }
        }
    }

    data class TaskGroup(val group: Group, val tasks: List<TaskItem>)

    /**
     * 进行中（未完成、未放弃）的任务分组（TodayView.swift:29-60）。依次判断，先命中的为准：
     * 截止早于现在 → 已逾期；截止早于今天结束 → 今天到期（包括今天晚些时候才开始的）；
     * [splitTomorrow] 且截止早于明天结束 → 明天到期；开始晚于现在 → 尚未开始；其余 → 其他进行中。
     * 组内标星在前，再按截止时间（没有的在后），再按创建时间（没有的在前）。
     * [includeCompleted] 时最后加上 [completedToday]。空组不出现。
     */
    fun groups(
        tasks: List<TaskItem>,
        now: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
        splitTomorrow: Boolean = false,
        includeCompleted: Boolean = false,
    ): List<TaskGroup> {
        val startOfToday = startOfDay(now, zone)
        val endOfToday = startOfToday.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        val endOfTomorrow = startOfToday.toLocalDate().plusDays(2).atStartOfDay(zone).toInstant()
        val buckets = mutableMapOf<Group, MutableList<TaskItem>>()
        for (task in tasks) {
            if (task.state != TaskState.ACTIVE) continue
            val due = task.dueAt
            val start = task.startAt
            val group = when {
                due != null && due < now -> Group.OVERDUE
                due != null && due < endOfToday -> Group.DUE_TODAY
                splitTomorrow && due != null && due < endOfTomorrow -> Group.DUE_TOMORROW
                start != null && start > now -> Group.NOT_STARTED
                else -> Group.IN_PROGRESS
            }
            buckets.getOrPut(group) { mutableListOf() } += task
        }
        if (includeCompleted) buckets[Group.COMPLETED_TODAY] = completedToday(tasks, now, zone).toMutableList()
        return Group.entries.mapNotNull { group ->
            val items = buckets[group]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            TaskGroup(group, if (group == Group.COMPLETED_TODAY) items else items.sortedWith(ORDER))
        }
    }

    /** TodayView.swift:69-74。 */
    private val ORDER: Comparator<TaskItem> = compareBy<TaskItem> { !it.isStarred }
        .thenBy { it.dueAt ?: Instant.MAX }
        .thenBy { it.createdAt ?: Instant.MIN }

    /** 今天勾掉的任务（已完成或已归档、完成时间在今天），最近完成的在前（TodayExtras.swift:73-80）。 */
    fun completedToday(tasks: List<TaskItem>, now: Instant, zone: ZoneId = ZoneId.systemDefault()): List<TaskItem> {
        val today = now.atZone(zone).toLocalDate()
        return tasks
            .filter { task -> task.isCompleted && task.completedAt?.atZone(zone)?.toLocalDate() == today }
            .sortedByDescending { it.completedAt ?: Instant.MIN }
    }

    // MARK: - 习惯

    /** 今天要打卡的习惯（TodayView.swift:77-84）。 */
    data class Habits(val daily: List<HabitItem>, val period: List<HabitItem>) {
        val done: Int get() = daily.count { it.isCompleted }
        val total: Int get() = daily.size
        val fraction: Double get() = if (total > 0) done.toDouble() / total else 0.0
        val isEmpty: Boolean get() = daily.isEmpty() && period.isEmpty()

        /** 习惯栏标题下的一行（TodayView.swift:553-557）。 */
        val status: String
            get() = when {
                total == 0 -> tr("今天没有日常习惯")
                done == total -> tr("今天的习惯都完成了")
                else -> tr("还有 %lld 个待打卡", total - done)
            }
    }

    /**
     * 习惯列表显示的是今天时，取今天需要打卡的日常习惯与周期目标；否则为 null（页面正在切回今天，显示读取中；
     * TodayView.swift:86-90）。
     */
    fun habits(selectedDate: String, daily: List<HabitItem>, period: List<HabitItem>, now: Instant, zone: ZoneId = ZoneId.systemDefault()): Habits? {
        if (selectedDate != HabitDates.string(now.atZone(zone))) return null
        return Habits(daily.filter { it.isDue }, period.filter { it.isDue })
    }

    // MARK: - 接下来 7 天

    /** 某一天到期的进行中任务数；[day] 为当天 0 点（TodayExtras.swift:83-88）。 */
    data class DayLoad(val day: ZonedDateTime, val count: Int)

    /** 从今天起 [days] 天，每天到期的进行中任务数（今天包括今天早些时候已经逾期的；TodayExtras.swift:90-98）。 */
    fun week(tasks: List<TaskItem>, now: Instant, zone: ZoneId = ZoneId.systemDefault(), days: Int = 7): List<DayLoad> {
        val today = now.atZone(zone).toLocalDate()
        val starts = (0..days).map { today.plusDays(it.toLong()).atStartOfDay(zone) }
        val dues = tasks.filter { it.state == TaskState.ACTIVE }.mapNotNull { it.dueAt }
        return (0 until days).map { index ->
            val from = starts[index].toInstant()
            val to = starts[index + 1].toInstant()
            DayLoad(starts[index], dues.count { from <= it && it < to })
        }
    }

    /** 7 天条每一列的标题：今天、明天，之后是星期的简写（「周五」「Fri」；TodayExtras.swift:446-452）。 */
    fun weekLabel(day: ZonedDateTime, index: Int): String = when (index) {
        0 -> tr("今天")
        1 -> tr("明天")
        else -> TodayDates.weekdayShort(day)
    }

    // MARK: - 日程与时间轴

    /**
     * 日历事件（Mac `CalendarBridge.Event` 的子集）。A8=b：Windows 不读日历，传给 [agenda] / [lifiPrompt] 的总是空列表；
     * 规则照 Mac 保留，以后接入日历时直接可用。
     */
    data class CalendarEvent(
        val id: String,
        val title: String,
        val start: Instant,
        val end: Instant,
        val isAllDay: Boolean = false,
        val calendarTitle: String = "",
    )

    /** 日程或时间轴中的一项：日历事件，或今天到期的任务（排在截止时刻；TodayExtras.swift:100-122）。 */
    data class AgendaEntry(
        val id: String,
        val title: String,
        val start: Instant,
        /** 事件的结束时间；任务为 null。 */
        val end: Instant?,
        val isAllDay: Boolean,
        val kind: Kind,
    ) {
        sealed interface Kind {
            data class Event(val calendar: String) : Kind
            data class Task(val task: TaskItem) : Kind
        }

        enum class Phase { PAST, ONGOING, UPCOMING }

        fun phase(now: Instant): Phase {
            if (isAllDay) return Phase.ONGOING
            val end = end ?: return if (start <= now) Phase.PAST else Phase.UPCOMING
            if (end <= now) return Phase.PAST
            return if (start <= now) Phase.ONGOING else Phase.UPCOMING
        }
    }

    /**
     * 今天的日程：全天的在前，其余按开始时间，再按 id（TodayExtras.swift:125-143）。[tasks] 中今天到期的进行中任务
     * 也按截止时刻排进去（时间轴）。
     */
    fun agenda(
        events: List<CalendarEvent> = emptyList(),
        tasks: List<TaskItem> = emptyList(),
        now: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<AgendaEntry> {
        val start = startOfDay(now, zone)
        val from = start.toInstant()
        val to = start.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        val entries = events.map {
            AgendaEntry(
                id = "event-${it.id}",
                title = it.title.ifEmpty { tr("日历事件") },
                start = it.start,
                end = it.end,
                isAllDay = it.isAllDay,
                kind = AgendaEntry.Kind.Event(it.calendarTitle),
            )
        } + tasks.mapNotNull { task ->
            val due = task.dueAt
            if (task.state != TaskState.ACTIVE || due == null || due < from || due >= to) return@mapNotNull null
            AgendaEntry("task-${task.id}", task.title, due, null, false, AgendaEntry.Kind.Task(task))
        }
        return entries.sortedWith(compareBy<AgendaEntry> { !it.isAllDay }.thenBy { it.start }.thenBy { it.id })
    }

    /** 时间轴里「现在」那条线的位置：第一项还没开始的定时项之前（TodayExtras.swift:145-148）。 */
    fun nowIndex(entries: List<AgendaEntry>, now: Instant): Int {
        val index = entries.indexOfFirst { !it.isAllDay && it.start > now }
        return if (index < 0) entries.size else index
    }

    /** 24 小时制的「09:05」（TodayExtras.swift:150-154）；Swift `String(format:)` 不按地区换数字，这里固定 ASCII 数字。 */
    fun clock(instant: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = instant.atZone(zone)
        return String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)
    }

    /**
     * 「安排今天」发给 Lifi 的话（TodayExtras.swift:156-170）。Lifi 能自己读取任务和习惯，但读不到日历，
     * 所以有日程时把今天的安排写进去（Windows 不读日历，[events] 总是空的，只有前一段）。日期同页头副标题。
     */
    fun lifiPrompt(now: Instant, events: List<CalendarEvent> = emptyList(), zone: ZoneId = ZoneId.systemDefault()): String {
        val date = TodayDates.monthDayFullWeekday(now.atZone(zone))
        var text = tr("请帮我安排今天（%@）：先查看我进行中的任务和今天要打卡的习惯，再按轻重缓急给出一个做事顺序，并简单说明理由。已经逾期和今天到期的任务请优先考虑。", date)
        val lines = agenda(events = events, now = now, zone = zone).map { entry ->
            val time = if (entry.isAllDay) tr("全天") else "${clock(entry.start, zone)}–${clock(entry.end ?: entry.start, zone)}"
            "- $time ${entry.title}"
        }
        if (lines.isNotEmpty()) text += "\n\n" + tr("今天日历上的安排：") + "\n" + lines.joinToString("\n")
        return text
    }

    // MARK: - 版面

    /** 两栏的最小页面宽度、习惯栏宽度、内容最大宽度、任务卡片最小宽度（TodayView.swift:287-291）。 */
    const val TWO_COLUMN_WIDTH = 860f
    const val HABIT_COLUMN_WIDTH = 340f
    const val MAX_WIDTH = 1400f
    const val MIN_CARD_WIDTH = 320f

    /** 卡片之间的间距（Mac `MiuixCard.gap`）。 */
    const val CARD_GAP = 10f

    /** 任务卡片的列数：按任务页的列数设置，放不下时减少（TodayView.swift:293-299）。[pageWidth] 已扣掉滚动条宽度。 */
    fun taskColumnCount(pageWidth: Float, layout: CardLayout): Int = taskColumnCount(pageWidth, layout.columnCount)

    fun taskColumnCount(pageWidth: Float, layoutColumns: Int): Int {
        val content = minOf(pageWidth - 48, MAX_WIDTH)
        val width = if (pageWidth >= TWO_COLUMN_WIDTH) content - 28 - HABIT_COLUMN_WIDTH else content
        val fitting = ((width + CARD_GAP) / (MIN_CARD_WIDTH + CARD_GAP)).toInt()
        return maxOf(1, minOf(layoutColumns, fitting))
    }

    /** 概要格的配色角色（由界面映射到调色板；Mac 用 `t.error` / `t.tertiary` / `t.primary` / `t.completedCheck` / `t.onSurfaceVariant`）。 */
    enum class Tone { ERROR, TERTIARY, PRIMARY, COMPLETED, MUTED }

    /** 概要的一格（TodayView.swift:578-602 的 `TodayStat`）。 */
    data class SummaryTile(val title: String, val value: String, val tone: Tone)

    /**
     * 正在进行：未完成、未放弃且已经开始的任务（没有开始时间也算），按截止时间（没有的在后），逾期的自然在前。
     * 开始时间还没到的不算，与任务卡片的「未开始」一致；「今天」页的「进行中的任务」和每日概览都按这个数
     * （TodayView.swift:62-67，Mac 2026-12-14 `5ac6f71`）。
     */
    fun ongoing(tasks: List<TaskItem>, now: Instant): List<TaskItem> =
        tasks.filter { it.state == TaskState.ACTIVE && (it.startAt?.let { start -> start <= now } ?: true) }
            .sortedBy { it.dueAt ?: Instant.MAX }

    /**
     * 概要格（TodayView.swift:367-397）：简洁样式四格（已逾期、今天到期、进行中的任务、今日习惯）；
     * [showsCompleted] 加「今天完成」（在今日习惯之前），[showsFocus] 再加「今天专注」。[habits] 为 null 时习惯格显示「—」。
     * 「进行中的任务」是 [ongoing] 的个数（[ongoingCount]），不含「尚未开始」和今天晚些时候才开始的任务，所以不等于各分组之和。
     */
    fun summaryTiles(
        groups: List<TaskGroup>, ongoingCount: Int, habits: Habits?, focusSeconds: Long, showsCompleted: Boolean, showsFocus: Boolean,
    ): List<SummaryTile> {
        fun count(group: Group): Int = groups.firstOrNull { it.group == group }?.tasks?.size ?: 0
        val tiles = mutableListOf(
            SummaryTile(tr("已逾期"), "${count(Group.OVERDUE)}", if (count(Group.OVERDUE) > 0) Tone.ERROR else Tone.MUTED),
            SummaryTile(tr("今天到期"), "${count(Group.DUE_TODAY)}", if (count(Group.DUE_TODAY) > 0) Tone.TERTIARY else Tone.MUTED),
            SummaryTile(tr("进行中的任务"), "$ongoingCount", Tone.PRIMARY),
        )
        if (showsCompleted) {
            val done = count(Group.COMPLETED_TODAY)
            tiles += SummaryTile(tr("今天完成"), "$done", if (done > 0) Tone.COMPLETED else Tone.MUTED)
        }
        tiles += SummaryTile(
            tr("今日习惯"),
            habits?.let { "${it.done}/${it.total}" } ?: "—",
            if (habits != null && habits.total > 0 && habits.done == habits.total) Tone.COMPLETED else Tone.PRIMARY,
        )
        if (showsFocus) tiles += SummaryTile(tr("今天专注"), focusText(focusSeconds), if (focusSeconds > 0) Tone.PRIMARY else Tone.MUTED)
        return tiles
    }

    /** 概要第一行放几格：不超过 4 格或一行放得下（每格 150）时一行，否则分两行、第一行多放（TodayView.swift:389-390）。 */
    fun summaryPerRow(tileCount: Int, pageWidth: Float): Int {
        val content = minOf(pageWidth - 48, MAX_WIDTH)
        return if (tileCount <= 4 || content >= tileCount * 150f) tileCount else (tileCount + 1) / 2
    }

    /** 「今天专注」：不到一分钟时显示「0分钟」（TodayView.swift:399-402）。 */
    fun focusText(seconds: Long): String = if (seconds < 60) tr("%lld分钟", 0) else focusDuration(seconds)

    /**
     * 专注时长（Mac 今天页直接用 `FocusTexts.duration`，`Features/Focus/FocusView.swift:248-253`）：满一小时「N小时」或「N小时M分」，
     * 否则「M分钟」，不到一分钟「S秒」。
     */
    fun focusDuration(seconds: Long): String = FocusTexts.duration(seconds)

    private fun startOfDay(now: Instant, zone: ZoneId): ZonedDateTime = now.atZone(zone).toLocalDate().atStartOfDay(zone)
}
