package com.deadliner.windows.lifi

import com.deadliner.domain.ai.AiHabitProposal
import com.deadliner.domain.ai.AiTaskProposal
import com.deadliner.domain.ai.model.ToolCall
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.stores.HabitDates
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.QuickAddCore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.ui.quickadd.QuickAddLogic
import java.time.LocalDate
import java.time.ZoneId

internal object LifiDrafts {
    fun task(item: AiTaskProposal, zone: ZoneId): TaskDraft =
        TaskDraft(title = item.title.trimSwift(), note = item.note.orEmpty(), dueAt = QuickAddCore.parseDue(item.dueAt, zone))

    fun habit(item: AiHabitProposal, today: LocalDate): HabitDraft {
        val time = item.reminder?.takeIf { it.isEnabled }?.let { QuickAddLogic.reminderTime(it.localTime) }
        val draft = HabitDraft(startOn = today)
        return draft.copy(
            name = item.name.trimSwift(),
            scheduleKind = item.schedule.kind,
            weekdaysMask = item.schedule.weekdaysMask?.takeIf { it in 1..HabitDraft.ALL_WEEKDAYS } ?: draft.weekdaysMask,
            startOn = HabitDates.date(item.schedule.startOn) ?: today,
            endOn = item.schedule.endOn?.let(HabitDates::date),
            trackingMode = item.tracking.mode,
            defaultIncrement = item.tracking.defaultIncrement,
            unit = item.tracking.unit.orEmpty(),
            goalWindow = item.goal.window,
            targetCount = item.goal.targetCount.coerceAtLeast(1),
            reminderEnabled = time != null,
            reminderTime = time ?: draft.reminderTime,
        )
    }

    /** L1: a create_task call becomes the same draft as an OnFinish proposal (iOS AIFunctionView approveAndRunTool). */
    fun task(call: ToolCall.CreateTask, zone: ZoneId): TaskDraft = task(AiTaskProposal(call.name, call.dueTime, call.note), zone)

    fun habit(call: ToolCall.CreateHabit, today: LocalDate): HabitDraft =
        habit(AiHabitProposal(call.name, call.schedule, call.goal, call.tracking, call.reminder), today)

    /** Core may omit the tool note in the final echo. A different nonempty note is a separate task. */
    fun target(draft: TaskDraft) = draft.title to draft.dueAt
    fun key(draft: TaskDraft): List<Any?> = listOf("task", target(draft), draft.note.takeUnless { it.trimSwift().isEmpty() }.orEmpty())

    fun key(draft: HabitDraft): List<Any?> = listOf(
        "habit", draft.name, draft.scheduleKind, draft.weekdaysMask.takeIf { draft.scheduleKind == HabitScheduleKind.WEEKLY_DAYS }, draft.startOn, draft.endOn,
        draft.goalWindow, draft.targetCount, draft.trackingMode, draft.unit, draft.defaultIncrement,
        draft.reminderTime.takeIf { draft.reminderEnabled },
    )
}
