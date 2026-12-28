package com.deadliner.windows.stores

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.viewmodel.habit.HabitDayStatus
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/**
 * 界面使用的习惯快照（Mac `Models/HabitItem.swift:5-32`），来自 Core `HabitPresentationEngine` 为所选日期算好的
 * `HabitDayStatus`。视图只依赖它，不直接接触 Core 的 `Habit`。
 *
 * 枚举直接用 Core 的类型（同 [TaskItem] 用 `TaskState`、[HabitDraft] 用 `HabitGoalWindow`）：Core 读库遇到未知值会整体失败，
 * Mac「未知按默认」的兜底在 JVM 上走不到。除 [id]、[name] 与计数外都有默认值，方便截图测试和单元测试手工构造。
 */
data class HabitItem(
    val id: String,
    val name: String,
    val note: String = "",
    val colorHex: String? = null,
    val categoryId: String? = null,
    val doneCount: Int,
    val targetCount: Int,
    val isCompleted: Boolean = doneCount >= targetCount,
    val canApplyPrimaryAction: Boolean = true,
    val actionKind: HabitPrimaryActionKind = HabitPrimaryActionKind.CHECK_OFF,
    val actionAmount: Int = 1,
    val unit: String? = null,
    val goalWindow: HabitGoalWindow = HabitGoalWindow.SCHEDULED_DAY,
    val scheduleKind: HabitScheduleKind = HabitScheduleKind.WEEKLY_DAYS,
    val weekdaysMask: Int? = null,
    /** 所选日期是否需要打卡，以及不需要时的原因（Core `HabitDueReason` 的名字）。 */
    val isDue: Boolean = true,
    val dueReason: String = "DUE",
    val hintKind: String? = null,
    val daysUntil: Int? = null,
) {
    /** 完成比例 0…1（HabitItem.swift:31）。 */
    val progress: Double get() = if (targetCount > 0) minOf(1.0, doneCount.toDouble() / targetCount) else 0.0

    companion object {
        /** HabitItem.swift:35-59。 */
        fun from(status: HabitDayStatus): HabitItem {
            val habit = status.habit
            val schedule = status.scheduleState
            return HabitItem(
                id = habit.uid,
                name = habit.name,
                note = habit.description ?: "",
                colorHex = habit.color?.let(::hex),
                categoryId = habit.categoryUid,
                doneCount = status.doneCount,
                targetCount = status.targetCount,
                isCompleted = status.isCompleted,
                canApplyPrimaryAction = status.canApplyPrimaryAction,
                actionKind = status.primaryAction.kind,
                actionAmount = status.primaryAction.amount,
                unit = habit.tracking.unit,
                goalWindow = habit.goal.window,
                scheduleKind = habit.schedule.kind,
                weekdaysMask = habit.schedule.weekdaysMask,
                isDue = schedule.isDue,
                dueReason = schedule.reason.name,
                hintKind = schedule.hintKind?.name,
                daysUntil = schedule.daysUntil,
            )
        }

        /** 习惯颜色在 Core 中是 ARGB 整数（HabitItem.swift:62-64）。 */
        fun hex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)
    }
}

/** 一周概览中的一天（Mac `HabitDay`，HabitItem.swift:67-85；Core `viewmodel.habit.HabitDayOverview`）。 */
data class HabitDay(val date: String, val completed: Int, val total: Int, val fraction: Double) {
    companion object {
        /** 注意是 viewmodel 包的 `HabitDayOverview`，不是 `domain.habit` 里的同名类。 */
        fun from(day: com.deadliner.viewmodel.habit.HabitDayOverview): HabitDay =
            HabitDay(day.date, day.completedCount, day.totalCount, day.completionRatio.toDouble())
    }
}

/**
 * 习惯日期：`yyyy-MM-dd` 的本地日期（Mac `HabitDates`，`Features/Habits/HabitsView.swift:360-388`）。
 * Kotlin 里就是 [LocalDate.toString]；时区由调用方给的 [ZonedDateTime] 决定。
 */
object HabitDates {
    fun string(date: LocalDate): String = date.toString()

    fun string(now: ZonedDateTime): String = now.toLocalDate().toString()

    fun isToday(raw: String, today: LocalDate): Boolean = raw == string(today)

    /** 解析失败为 null（Mac `DateFormatter.date(from:)`）。 */
    fun date(raw: String): LocalDate? = try {
        LocalDate.parse(raw)
    } catch (_: DateTimeParseException) {
        null
    }
}
