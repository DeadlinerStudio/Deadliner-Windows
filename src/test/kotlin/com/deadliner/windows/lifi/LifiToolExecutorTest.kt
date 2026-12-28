package com.deadliner.windows.lifi

import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.domain.ai.model.ToolCall
import com.deadliner.domain.ai.AiHabitProposal
import com.deadliner.domain.habit.HabitTracking
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.domain.habit.HabitAlgorithms
import java.time.LocalDate
import com.deadliner.domain.habit.HabitGoal
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitSchedule
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.windows.TestCore
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneId
import kotlin.test.*

class LifiToolExecutorTest {
    private val core = TestCore.open()
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val zone = ZoneId.of("Europe/Vienna")
    private var refreshed = 0
    private val executor = LifiToolExecutor(core) { refreshed++ }
    private val tasks = TaskCommands(core.database, clock = { now }, zone = { zone }) {}
    private val habits = HabitCommands(core.database, clock = { now }) {}
    private suspend fun run(call: ToolCall): JsonObject = executor.execute(call, now, zone).payload
    @AfterTest fun close() { core.close() }

    @Test fun approvalExplainsTheEffectiveScopeAndMaximumDisclosure() {
        val task = LifiToolExecutor.approvalDetail(ToolCall.ReadTasks(timeRangeDays = 1, limit = 99))
        assertTrue(com.deadliner.windows.i18n.tr("lifi.readDays", 1) in task)
        assertTrue(com.deadliner.windows.i18n.tr("lifi.readTaskFields", 50) in task)
        val all = LifiToolExecutor.approvalDetail(ToolCall.ReadTasks(timeRangeDays = 0))
        assertTrue(com.deadliner.windows.i18n.tr("lifi.readAnyDate") in all)
        val habit = LifiToolExecutor.approvalDetail(ToolCall.ReadHabits())
        assertTrue(com.deadliner.windows.i18n.tr("lifi.readHabitFields") in habit)
    }

    @Test fun explicitTimeWindowAndKeywordsNeverFallBackToUnrelatedPrivateTasks() = runBlocking {
        tasks.save(TaskDraft(title = "sensitive far", note = "private", dueAt = now.plusSeconds(30 * 86_400L)))
        val request = run(ToolCall.ReadTasks(timeRangeDays = 1))
        assertTrue(request["tasks"]!!.jsonArray.isEmpty())
        assertFalse("private" in request.toString())
        assertEquals(1, run(ToolCall.ReadTasks())["tasks"]!!.jsonArray.size)
        tasks.save(TaskDraft(title = "nearby", dueAt = now))
        assertEquals(2, run(ToolCall.ReadTasks(timeRangeDays = 0))["tasks"]!!.jsonArray.size)
        assertEquals(1, run(ToolCall.ReadTasks(timeRangeDays = 0, keywords = listOf("far")))["tasks"]!!.jsonArray.size)
    }

    @Test fun invalidRangeIsRejectedBeforeReadingTasks() = runBlocking {
        tasks.save(TaskDraft(title = "sensitive", dueAt = now))
        val response = run(ToolCall.ReadTasks(timeRangeDays = -1))
        assertFalse("sensitive" in response.toString())
        assertEquals("INVALID_ARGS", response["errorCode"]!!.jsonPrimitive.content)
    }

    @Test fun unknownStatusFallsBackToOpenAndLargeReadsStayBounded() = runBlocking {
        val completed = tasks.save(TaskDraft(title = "done", dueAt = now))
        tasks.toggleComplete(completed)
        assertEquals(1, run(ToolCall.ReadTasks(status = "DONE"))["tasks"]!!.jsonArray.size)
        assertEquals(1, run(ToolCall.ReadTasks(status = "ALL"))["tasks"]!!.jsonArray.size)
        assertTrue(run(ToolCall.ReadTasks(status = "unknown"))["tasks"]!!.jsonArray.isEmpty())
        repeat(55) { tasks.save(TaskDraft(title = "open $it", dueAt = now)) }
        assertEquals(50, run(ToolCall.ReadTasks(limit = Int.MAX_VALUE))["tasks"]!!.jsonArray.size)
    }

    @Test fun habitDraftPreservesExplicitDatesAndQuantityTracking() {
        val schedule = HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2027-01-02", endOn = "2027-07-07", weekdaysMask = 4)
        val tracking = HabitTracking(HabitTrackingMode.QUANTITY, "ml", 250)
        val proposal = AiHabitProposal("water", schedule, HabitGoal(HabitGoalWindow.SCHEDULED_DAY, 1500), tracking)
        val draft = LifiDrafts.habit(proposal, LocalDate.parse("2026-12-19"))
        assertEquals(LocalDate.parse("2027-01-02"), draft.startOn)
        assertEquals(LocalDate.parse("2027-07-07"), draft.endOn)
        assertEquals(HabitTrackingMode.QUANTITY, draft.trackingMode)
        assertEquals(250, draft.defaultIncrement)
        assertEquals("ml", draft.unit)
        assertEquals(1500, draft.targetCount)
        assertNotEquals(LifiDrafts.key(draft), LifiDrafts.key(draft.copy(reminderEnabled = true)))
    }

    @Test fun updatingADeadlineMustNotReturnThePrivateNote() = runBlocking {
        val secret = "unshared fixture / 秘密 " + "x".repeat(1600)
        val id = tasks.save(TaskDraft(title = "example", note = secret))
        val response = run(ToolCall.UpdateDeadline(id, "2026-12-24 18:00"))
        assertTrue(response["ok"]!!.jsonPrimitive.boolean)
        val item = response["task"]!!.jsonObject
        assertEquals(id, item["id"]!!.jsonPrimitive.content)
        assertEquals("example", item["name"]!!.jsonPrimitive.content)
        assertEquals("2026-12-24T18:00", item["due"]!!.jsonPrimitive.content)
        assertFalse("unshared fixture" in response.toString())
        assertEquals("", item["note"]!!.jsonPrimitive.content)
        assertEquals(secret, core.database.tasks.find(id)?.note)
    }

    @Test fun timeRangeKeywordsFallbackSortAndUnicodePreviews() = runBlocking {
        val family = "👩‍👩‍👦"
        val late = tasks.save(TaskDraft(title = "Match far", dueAt = now.plusSeconds(30 * 86_400L)))
        tasks.save(TaskDraft(title = "Match soon", note = family.repeat(42), dueAt = now.plusSeconds(5 * 3600)))
        val overdue = tasks.save(TaskDraft(title = "Match overdue", dueAt = now.minusSeconds(3600)))
        val read = run(ToolCall.ReadTasks())
        assertEquals(listOf("Match overdue", "Match soon"), read["tasks"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertEquals(family.repeat(40), read["tasks"]!!.jsonArray.last().jsonObject["notePreview"]!!.jsonPrimitive.content)
        assertEquals("2026-12-10T18:00", read["tasks"]!!.jsonArray.last().jsonObject["due"]!!.jsonPrimitive.content)
        assertEquals(1, read["summary"]!!.jsonObject["overdue"]!!.jsonPrimitive.int)
        assertEquals(1, read["summary"]!!.jsonObject["dueSoon24h"]!!.jsonPrimitive.int)
        assertTrue(run(ToolCall.ReadTasks(keywords = listOf("MaTch", "far")))["tasks"]!!.jsonArray.isEmpty())
        assertTrue(run(ToolCall.ReadTasks(timeRangeDays = Int.MAX_VALUE))["tasks"]!!.jsonArray.any { it.jsonObject["id"]!!.jsonPrimitive.content == late })
        val fallback = run(ToolCall.ReadTasks(timeRangeDays = 0))
        assertEquals(3, fallback["tasks"]!!.jsonArray.size)
        val task = core.database.tasks.find(overdue)!!
        core.database.tasks.update(task.copy(updatedAt = "2026-12-12T12:00:00.000Z"))
        val sorted = run(ToolCall.ReadTasks(sort = "UPDATED_DESC", limit = 0))
        assertEquals(overdue, sorted["tasks"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test fun createTaskValidatesWithoutSavingAndRejectedUpdateKeepsExistingDue() = runBlocking {
        val valid = run(ToolCall.CreateTask("  Task  ", "2026-12-24", "note"))
        val item = valid["task"]!!.jsonObject
        assertEquals("Task", item["name"]!!.jsonPrimitive.content)
        assertFalse("id" in item)
        assertEquals(item, valid["createdTasks"]!!.jsonArray.single())
        assertTrue(valid["pendingUserConfirmation"]!!.jsonPrimitive.boolean)
        val invalid = run(ToolCall.CreateTask("task", "next week", null))
        assertFalse(invalid["ok"]!!.jsonPrimitive.boolean)
        assertFalse("task" in invalid)
        assertEquals(1, invalid["summary"]!!.jsonObject["failed"]!!.jsonPrimitive.int)
        assertEquals("INVALID_ARGS", run(ToolCall.CreateTask("  "))["errorCode"]!!.jsonPrimitive.content)
        assertTrue(core.database.tasks.list().isEmpty())
        val uid = tasks.save(TaskDraft(title = "fixture", note = "full note"))
        assertEquals("INVALID_DATE", run(ToolCall.UpdateDeadline(uid, "tomorrow"))["errorCode"]!!.jsonPrimitive.content)
        assertEquals("TASK_NOT_FOUND", run(ToolCall.UpdateDeadline("unknown", "2026-12-24"))["errorCode"]!!.jsonPrimitive.content)
        assertNull(core.database.tasks.find(uid)!!.dueAt)
        val updated = run(ToolCall.UpdateDeadline(uid, "2026-12-24 18:00"))
        assertEquals("", updated["task"]!!.jsonObject["note"]!!.jsonPrimitive.content)
        assertEquals("full note", core.database.tasks.find(uid)!!.note)
        assertEquals("2026-12-24T18:00:00", core.database.tasks.find(uid)!!.dueAt)
        assertEquals(1, refreshed)
    }

    @Test fun habitProposalPeriodsLimitsAndKeywordMatchingFollowMobilePayload() = runBlocking {
        val start = "2026-12-10"
        val week = HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, start, weekdaysMask = 127)
        val once = HabitSchedule(HabitScheduleKind.ONCE, start)
        val algorithm = HabitSchedule(HabitScheduleKind.ALGORITHM, start, algorithmKey = HabitAlgorithms.EBBINGHAUS_CLASSIC_V1)
        val cases = listOf(
            Triple(week, HabitGoalWindow.SCHEDULED_DAY, "DAILY"),
            Triple(week, HabitGoalWindow.WEEK, "WEEKLY"),
            Triple(week, HabitGoalWindow.MONTH, "MONTHLY"),
            Triple(once, HabitGoalWindow.LIFETIME, "ONCE"),
            Triple(algorithm, HabitGoalWindow.LIFETIME, "EBBINGHAUS"),
        )
        for ((schedule, window, period) in cases) {
            val result = run(ToolCall.CreateHabit(name = "habit", schedule = schedule, goal = HabitGoal(window, 30)))
            val item = result["habit"]!!.jsonObject
            assertEquals(period, item["period"]!!.jsonPrimitive.content)
            assertEquals(30, item["timesPerPeriod"]!!.jsonPrimitive.int)
            if (window == HabitGoalWindow.LIFETIME) {
                assertEquals(30, item["totalTarget"]!!.jsonPrimitive.int)
                assertEquals("TOTAL", item["goalType"]!!.jsonPrimitive.content)
            } else assertFalse("totalTarget" in item)
        }
        assertTrue(core.database.habits.list().isEmpty())
        habits.save(HabitDraft(name = "First"))
        val second = habits.save(HabitDraft(name = "Second", note = "Hidden in description"))
        habits.archive(second)
        for (word in listOf("nil", "optional", "null")) {
            assertTrue(run(ToolCall.ReadHabits(keywords = listOf(word)))["habits"]!!.jsonArray.isEmpty())
        }
        val matches = run(ToolCall.ReadHabits(keywords = listOf("  hIdDeN  ", "Second")))
        assertEquals(second, matches["habits"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(1, matches["summary"]!!.jsonObject["archived"]!!.jsonPrimitive.int)
    }

    @Test fun coreSessionPersistenceAndHostTaskWritesCanRunConcurrently() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val memory = core.database.memory
        val sessionId = memory.activeLifiSessionId()
        val background = async(Dispatchers.Default) {
            gate.await()
            repeat(200) { memory.saveSession(sessionId, """{"fixture":$it}""") }
        }
        gate.complete(Unit)
        repeat(200) { tasks.save(TaskDraft(title = "concurrent fixture $it")) }
        background.await()
        assertEquals(200, core.database.tasks.list().count { !it.isDeleted })
        assertEquals("""{"fixture":199}""", memory.readSession(sessionId))
    }

    @Test fun productionFactoryCanOpenAndCloseWithoutSendingAndRefusingFactoryNeverStartsCore() {
        val config = AIConfig("synthetic", "https://example.test/v1", "fixture", "ios", zone.id, null, false, "zh-CN")
        assertFailsWith<LifiException> { LifiSessionFactory.Refusing.create(config, core.database) }
        LifiSessionFactory.Core.create(config, core.database).use { assertNotNull(it.events) }
        assertTrue(core.database.tasks.list().isEmpty())
    }
}
