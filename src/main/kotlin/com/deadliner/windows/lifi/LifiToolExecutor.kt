package com.deadliner.windows.lifi

import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.domain.ai.model.ToolCall
import com.deadliner.domain.habit.HabitAlgorithms
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.stores.QuickAddCore
import com.deadliner.windows.stores.TaskItem
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId

internal class LifiToolExecutor(private val core: DesktopCoreContainer, private val didChange: () -> Unit) {
    private val database = core.database
    class Result(val tool: String, val payload: JsonObject, val message: String, val changed: Boolean = false) {
        /** A valid create_task / create_habit draft that now waits for the user (L1: the store shows its card). */
        val isDraft: Boolean get() = payload["pendingUserConfirmation"]?.jsonPrimitive?.booleanOrNull == true
    }

    companion object {
        fun isRead(call: ToolCall): Boolean = call is ToolCall.ReadTasks || call is ToolCall.ReadHabits

        fun name(call: ToolCall): String = when (call) {
            is ToolCall.ReadTasks -> "read_tasks"
            is ToolCall.ReadHabits -> "read_habits"
            is ToolCall.CreateTask -> "create_task"
            is ToolCall.CreateHabit -> "create_habit"
            is ToolCall.UpdateDeadline -> "update_deadline"
        }

        fun approvalTitle(call: ToolCall): String = when (call) {
            is ToolCall.ReadTasks -> tr("允许读取任务列表？")
            is ToolCall.ReadHabits -> tr("允许读取习惯列表？")
            is ToolCall.UpdateDeadline -> tr("允许修改截止时间？")
            else -> tr("允许执行这次操作？")
        }

        fun approvalDetail(call: ToolCall, canRemember: Boolean = isRead(call)): String = buildList {
            call.reason?.takeIf { it.isNotEmpty() }?.let(::add)
            if (call is ToolCall.UpdateDeadline) add(tr("新的截止时间：%@", call.newDueTime))
            if (call is ToolCall.ReadTasks) {
                val days = call.timeRangeDays
                add(if (days != null && days > 0) tr("lifi.readDays", days) else tr("lifi.readAnyDate"))
                add(tr("lifi.readTaskFields", call.limit.coerceIn(1, 50)))
            }
            if (call is ToolCall.ReadHabits) add(tr("lifi.readHabitFields"))
            if (canRemember) add(tr("为了回答你的问题，Lifi 需要查看相关内容。你可以只允许本次，也可以记住本会话，或直接永久开启自动确认。"))
        }.joinToString("\n")

        fun failure(call: ToolCall, code: String, message: String): Result =
            Result(name(call), buildJsonObject {
                put("ok", false)
                put("errorCode", code)
                put("message", message)
            }, tr("工具执行失败：%@", message))

        fun denied(call: ToolCall): Result = failure(call, "USER_DENIED", tr("用户拒绝了这次操作"))
    }

    /** Kept locally and only until the user responds. No snapshot data goes into a tool result. */
    class DeadlineApproval(val task: Task?, val current: () -> Boolean)
    class ApprovalExpired : Exception()

    /** Only the store dispatches approved reads and updates. Draft tools never write to the database. */
    suspend fun execute(call: ToolCall, now: Instant, zone: ZoneId, approval: DeadlineApproval? = null): Result {
        val result = withContext(CoreDispatchers.db) {
            when (call) {
                is ToolCall.ReadTasks -> readTasks(call, now, zone)
                is ToolCall.ReadHabits -> readHabits(call)
                is ToolCall.CreateTask -> createTask(call, zone)
                is ToolCall.CreateHabit -> createHabit(call)
                is ToolCall.UpdateDeadline -> core.transaction {
                    if (approval != null && (!approval.current() || approval.task == null ||
                            database.tasks.find(call.taskId) != approval.task)) throw ApprovalExpired()
                    updateDeadline(call, now, zone)
                }
            }
        }
        if (result.changed) didChange()
        return result
    }

    private fun readTasks(call: ToolCall.ReadTasks, now: Instant, zone: ZoneId): Result {
        val days = call.timeRangeDays
        if (days != null && days < 0) return failure(call, "INVALID_ARGS", tr("lifi.invalidRange"))
        val words = call.keywords.map { it.lowercase() }.filter { it.isNotEmpty() }
        val status = call.status?.uppercase() ?: "OPEN"
        val all = database.tasks.list().asSequence()
            .filter { !it.isDeleted && it.state != TaskState.ARCHIVED && it.state != TaskState.ABANDONED_ARCHIVED }
            .map { TaskItem.from(it, zone) }
            .filter { when (status) {
                "ALL" -> true
                "DONE" -> it.isCompleted
                else -> it.state == TaskState.ACTIVE
            } }.toList()

        val seconds = (days ?: 7).toLong() * 86_400L
        val from = now.minusSeconds(seconds)
        val until = now.plusSeconds(seconds)
        val filtered = all.filter { task ->
            val text = "${task.title} ${task.note}".lowercase()
            words.all(text::contains) && when {
                days == 0 -> true
                task.dueAt != null -> task.dueAt in from..until
                else -> (task.updatedAt ?: task.createdAt)?.let { it in from..until }
                    ?: (days == null && words.isNotEmpty())
            }
        }
        val candidates = if (days == null && filtered.isEmpty() && words.isEmpty()) all else filtered
        val sorted = if (call.sort.equals("UPDATED_DESC", ignoreCase = true)) {
            candidates.sortedByDescending { it.updatedAt ?: it.dueAt ?: Instant.MIN }
        } else {
            candidates.sortedBy { it.dueAt ?: it.updatedAt ?: Instant.MAX }
        }
        val picked = sorted.take(call.limit.coerceIn(1, 50))
        val soonEnd = now.plusSeconds(86_400)
        val overdue = picked.count { it.dueAt?.isBefore(now) == true }
        val soon = picked.count { it.dueAt?.let { due -> due in now..soonEnd } == true }
        return Result(name(call), buildJsonObject {
            put("tasks", JsonArray(picked.map { task -> buildJsonObject {
                put("id", task.id)
                put("name", task.title)
                put("due", task.dueAt?.let { TaskShareLink.localString(it, zone) }.orEmpty())
                put("status", if (task.isCompleted) "DONE" else "OPEN")
                put("notePreview", SwiftText.graphemePrefix(task.note, 40))
            } }))
            put("summary", buildJsonObject {
                put("count", picked.size)
                put("overdue", overdue)
                put("dueSoon24h", soon)
            })
        }, tr("已读取任务 %lld 条（逾期 %lld，24 小时内 %lld）", picked.size, overdue, soon))
    }

    private fun readHabits(call: ToolCall.ReadHabits): Result {
        val words = call.keywords.map { it.trimSwiftSpaces().lowercase() }.filter { it.isNotEmpty() }
        val picked = database.habits.list().filter { habit ->
            val text = "${habit.name} ${habit.description.orEmpty()}".lowercase()
            !habit.isDeleted && words.all(text::contains)
        }
        return Result(name(call), buildJsonObject {
            put("habits", JsonArray(picked.map { habit -> buildJsonObject {
                put("id", habit.uid)
                put("name", habit.name)
                put("period", habit.goal.window.name)
                put("timesPerPeriod", habit.goal.targetCount)
                val lifetime = habit.goal.window == HabitGoalWindow.LIFETIME
                put("goalType", if (lifetime) "TOTAL" else "PER_PERIOD")
                if (lifetime) put("totalTarget", habit.goal.targetCount)
                put("status", habit.status.name)
            } }))
            put("summary", buildJsonObject {
                put("count", picked.size)
                put("active", picked.count { it.status == HabitStatus.ACTIVE })
                put("archived", picked.count { it.status == HabitStatus.ARCHIVED })
            })
        }, tr("已读取习惯 %lld 条", picked.size))
    }

    private fun createTask(call: ToolCall.CreateTask, zone: ZoneId): Result {
        val title = call.name.trimSwift()
        if (title.isEmpty()) return failure(call, "INVALID_ARGS", tr("create_task 需要非空任务名称"))
        val due = call.dueTime.orEmpty().trimSwift()
        if (due.isNotEmpty() && QuickAddCore.parseDue(due, zone) == null) {
            return proposal(call, "task", "createdTasks", null, tr("任务草案无效"))
        }
        val item = buildJsonObject {
            put("name", title)
            put("due", due)
            put("note", call.note.orEmpty())
        }
        return proposal(call, "task", "createdTasks", item, tr("已生成任务草案，请确认是否创建"))
    }

    private fun createHabit(call: ToolCall.CreateHabit): Result {
        val title = call.name.trimSwift()
        if (title.isEmpty()) return failure(call, "INVALID_ARGS", tr("create_habit 需要非空习惯名称"))
        val period = when {
            call.schedule.kind == HabitScheduleKind.ONCE -> "ONCE"
            call.schedule.algorithmKey == HabitAlgorithms.EBBINGHAUS_CLASSIC_V1 -> "EBBINGHAUS"
            call.goal.window == HabitGoalWindow.WEEK -> "WEEKLY"
            call.goal.window == HabitGoalWindow.MONTH -> "MONTHLY"
            else -> "DAILY"
        }
        val item = buildJsonObject {
            put("name", title)
            put("period", period)
            put("timesPerPeriod", call.goal.targetCount.coerceAtLeast(1))
            val lifetime = call.goal.window == HabitGoalWindow.LIFETIME
            put("goalType", if (lifetime) "TOTAL" else "PER_PERIOD")
            if (lifetime) put("totalTarget", call.goal.targetCount)
        }
        return proposal(call, "habit", "createdHabits", item, tr("已生成习惯草案，请确认是否创建"))
    }

    private fun proposal(call: ToolCall, key: String, created: String, item: JsonObject?, message: String): Result {
        val ok = item != null
        return Result(name(call), buildJsonObject {
            put("ok", ok)
            if (item != null) put(key, item)
            put(created, JsonArray(listOfNotNull(item)))
            put("items", JsonArray(listOf(buildJsonObject {
                put("ok", ok)
                if (item != null) put("item", item) else put("message", tr("dueTime 格式无效，需为 yyyy-MM-dd HH:mm"))
            })))
            put("summary", buildJsonObject {
                put("total", 1)
                put("success", if (ok) 1 else 0)
                put("failed", if (ok) 0 else 1)
            })
            put("pendingUserConfirmation", ok)
        }, message)
    }

    private fun updateDeadline(call: ToolCall.UpdateDeadline, now: Instant, zone: ZoneId): Result {
        if (call.taskId.trimSwiftSpaces().isEmpty()) return failure(call, "INVALID_ARGS", tr("update_deadline 需要任务 ID"))
        val due = QuickAddCore.parseDue(call.newDueTime, zone)
            ?: return failure(call, "INVALID_DATE", tr("newDueTime 无法解析"))
        val task = database.tasks.find(call.taskId)?.takeUnless { it.isDeleted }
            ?: return failure(call, "TASK_NOT_FOUND", tr("未找到任务 %@", call.taskId))
        val updated = database.tasks.update(task.copy(dueAt = CoreTimestamps.local(due, zone), updatedAt = CoreTimestamps.instant(now)))
        if (updated.outcome.name !in setOf("APPLIED", "NO_OP")) {
            return failure(call, updated.outcome.name, tr("无法修改这个任务的截止时间"))
        }
        return Result(name(call), buildJsonObject {
            put("ok", true)
            put("task", buildJsonObject {
                put("id", task.uid)
                put("name", task.title)
                put("due", TaskShareLink.localString(due, zone))
                // Approval changes only the deadline. Keep the tool's response shape without publishing local notes.
                put("note", "")
            })
        }, tr("已更新截止时间：%@", task.title), changed = true)
    }
}
