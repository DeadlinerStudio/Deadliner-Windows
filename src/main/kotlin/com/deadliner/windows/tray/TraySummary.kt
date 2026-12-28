package com.deadliner.windows.tray

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.core.DateRange
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.FocusTexts
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskStatus
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/** 托盘图标和面板共用 Mac MenuBarSummary 的日期边界与筛选规则。 */
data class TraySummary(
    val now: ZonedDateTime,
    val dueToday: Int,
    val overdue: Int,
    val dueTomorrow: Int,
    val dueThisWeek: Int,
    val active: Int,
    val activeToday: Int,
    val activeThisWeek: Int,
    val pendingThisWeek: Int,
    val upcoming: List<TaskItem>,
    val next: TaskItem?,
    val habits: List<HabitItem>,
    val habitsDone: Int,
    val habitsTotal: Int,
    val focus: FocusSummary,
) {
    val pending: Int get() = overdue + dueToday

    fun upcoming(range: UpcomingRange, custom: DateRange?): List<TaskItem> {
        val today = now.toLocalDate()
        val until = when (range) {
            UpcomingRange.TODAY -> today.plusDays(1)
            UpcomingRange.THREE_DAYS -> today.plusDays(3)
            UpcomingRange.WEEK -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            UpcomingRange.ALL -> return upcoming
            UpcomingRange.CUSTOM -> return if (custom == null) upcoming else upcoming.filter { custom.contains(it.dueAt!!.atZone(now.zone).toLocalDate()) }
        }.atStartOfDay(now.zone).toInstant()
        return upcoming.filter { it.dueAt!! < until }
    }

    fun value(stat: PanelStat): String = when (stat) {
        PanelStat.DUE_TODAY -> dueToday.toString()
        PanelStat.DUE_TOMORROW -> dueTomorrow.toString()
        PanelStat.DUE_THIS_WEEK -> dueThisWeek.toString()
        PanelStat.OVERDUE -> overdue.toString()
        PanelStat.ACTIVE -> active.toString()
        PanelStat.ACTIVE_TODAY -> activeToday.toString()
        PanelStat.ACTIVE_THIS_WEEK -> activeThisWeek.toString()
        PanelStat.PENDING_THIS_WEEK -> pendingThisWeek.toString()
        PanelStat.HABITS -> "$habitsDone/$habitsTotal"
        PanelStat.FOCUS_TODAY -> FocusTexts.compact(focus.today.totalSeconds)
        PanelStat.FOCUS_THIS_WEEK -> FocusTexts.compact(focus.thisWeek.totalSeconds)
    }

    fun tooltip(settings: TraySettings.Values): String {
        val counts = tr("Deadliner：今天到期 %lld 个，已逾期 %lld 个，习惯 %lld/%lld", dueToday, overdue, habitsDone, habitsTotal)
        val untilNext = next?.dueAt?.let { TaskStatus.span(Duration.between(now.toInstant(), it).seconds.toDouble()) }
        val detail = when (settings.style) {
            StatusItemStyle.STATS -> settings.fields.joinToString("  ") { field ->
                val value = when (field) {
                    StatusField.TODAY -> dueToday.toString()
                    StatusField.OVERDUE -> overdue.toString()
                    StatusField.HABITS -> value(PanelStat.HABITS)
                    StatusField.FOCUS -> value(PanelStat.FOCUS_TODAY)
                    StatusField.NEXT -> untilNext ?: "—"
                }
                "${field.label} $value"
            }
            StatusItemStyle.CAPSULE -> when {
                next != null -> "${SwiftText.graphemePrefix(next.title, 10)} · $untilNext"
                overdue > 0 -> tr("逾期 %lld", overdue)
                else -> tr("无待办")
            }
            else -> return counts
        }
        // NOTIFYICONDATA.szTip 包含终止符，最多 127 个 UTF-16 单元。
        return "$counts\n$detail".take(127).trimEnd { Character.isHighSurrogate(it) }
    }

    companion object {
        fun make(tasks: List<TaskItem>, habits: HabitListState, focus: FocusSummary, now: ZonedDateTime): TraySummary {
            val date = now.toLocalDate()
            val instant = now.toInstant()
            val today = date.atStartOfDay(now.zone)
            val tomorrow = today.plusDays(1).toInstant()
            val afterTomorrow = today.plusDays(2).toInstant()
            val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(now.zone)
            val weekEnd = monday.plusWeeks(1).toInstant()
            val active = tasks.filter { it.state == TaskState.ACTIVE }
            val dated = active.filter { it.dueAt != null }.sortedBy { it.dueAt }
            fun spans(task: TaskItem, start: Instant, end: Instant) =
                (task.startAt ?: task.createdAt ?: Instant.MIN) < end && (task.dueAt ?: Instant.MAX) >= start
            fun dueBetween(start: Instant, end: Instant) =
                dated.count { task -> task.dueAt!!.let { it >= start && it < end } }
            val todaysHabits = if (habits.selectedDate == date.toString()) habits.dailyHabits + habits.periodGoals else emptyList()
            val day = habits.week.firstOrNull { it.date == date.toString() }
            return TraySummary(
                now = now,
                dueToday = dueBetween(instant, tomorrow),
                overdue = dated.count { it.dueAt!! < instant },
                dueTomorrow = dueBetween(tomorrow, afterTomorrow),
                dueThisWeek = dueBetween(instant, weekEnd),
                active = active.size,
                activeToday = active.count { spans(it, today.toInstant(), tomorrow) },
                activeThisWeek = active.count { spans(it, monday.toInstant(), weekEnd) },
                pendingThisWeek = dated.count { it.dueAt!! < weekEnd },
                upcoming = dated.take(50), next = dated.firstOrNull { it.dueAt!! >= instant },
                habits = todaysHabits, habitsDone = day?.completed ?: todaysHabits.count { it.isCompleted },
                habitsTotal = day?.total ?: todaysHabits.size, focus = focus,
            )
        }
    }
}
