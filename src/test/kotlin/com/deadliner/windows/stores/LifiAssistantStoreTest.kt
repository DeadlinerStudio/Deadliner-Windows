package com.deadliner.windows.stores

import com.deadliner.domain.ai.AiHabitProposal
import com.deadliner.domain.ai.AiTaskProposal
import com.deadliner.domain.ai.model.CapabilityExecutionMode
import com.deadliner.domain.ai.model.CoreEvent
import com.deadliner.domain.ai.model.MixedResult
import com.deadliner.domain.ai.model.ToolCall
import com.deadliner.domain.habit.HabitGoal
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitSchedule
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitTracking
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiChatMessage.Kind
import com.deadliner.windows.lifi.LifiException
import com.deadliner.windows.lifi.LifiSession
import com.deadliner.windows.lifi.LifiSessionFactory
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.TodayLifiBrief
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class LifiAssistantStoreTest {
    private val dir = TestDirs.newTempDir("lifi-session")
    private val core = TestCore.open(dir)
    private val settings = SettingsStore(dir.resolve("lifi-test-settings.json"))
    private val secrets = InMemoryCredentialStore()
    @Volatile private var failWrites = false
    private fun commandTime(): Instant = if (failWrites) error("Bearer synthetic-only") else Instant.now()
    private val tasks = TaskCommands(core.database, clock = ::commandTime) {}
    private val habits = HabitCommands(core.database, clock = ::commandTime) {}
    private val zone = ZoneId.of("Europe/Vienna")
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val fakeSessions = CopyOnWriteArrayList<Fake>()
    private val factoryCreates = Channel<Fake>(Channel.UNLIMITED)
    private val changes = AtomicInteger()
    /** Core's persisted Lifi conversation at the moment each session was created. */
    private val sessionConversations = CopyOnWriteArrayList<String>()
    private val factory = LifiSessionFactory { config, database ->
        sessionConversations += database.memory.activeLifiSessionId()
        assertEquals("ios", config.platform)
        assertEquals("zh-CN", config.preferredLanguage)
        assertFalse(config.nativeToolCalling)
        assertEquals(zone.id, config.timezone)
        assertEquals("model", config.model)
        Fake().also { fakeSessions += it; factoryCreates.trySend(it) }
    }
    private val store = LifiAssistantStore(settings, secrets, core, tasks, habits, factory,
        CoroutineScope(Dispatchers.Main), { changes.incrementAndGet() }, { now }, { zone })

    private class Fake : LifiSession {
        override val events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 32)
        val inputs = Channel<String>(Channel.UNLIMITED)
        val results = Channel<Pair<String, JsonObject>>(Channel.UNLIMITED)
        val extractions = Channel<String>(Channel.UNLIMITED)
        var cancelGate: CompletableDeferred<Unit>? = null
        var extractionGate: CompletableDeferred<Unit>? = null
        var processError: Exception? = null
        var submitError: Exception? = null
        var extractError: Throwable? = null
        var isClosed = false

        override suspend fun processInput(text: String) {
            events.emit(CoreEvent.OnLifecycle("request", "started", "running", null))
            inputs.send(text)
            processError?.let { throw it }
        }
        override suspend fun submitToolResult(id: String, tool: String, payload: String) {
            submitError?.let { throw it }
            results.send(id to Json.parseToJsonElement(payload).jsonObject)
        }
        override suspend fun cancelRun() {
            cancelGate?.await()
            events.emit(CoreEvent.OnError("RUN_CANCELLED"))
        }
        override suspend fun extractQuickAdd(text: String, kind: String): String {
            extractions.send("$kind/$text")
            extractionGate?.await()
            extractError?.let { throw it }
            return """{"kind":"TASK","title":"fixture"}"""
        }
        override fun close() { isClosed = true }
        suspend fun request(id: String, call: ToolCall) = events.emit(CoreEvent.OnToolRequest(id, call, call.executionMode))
        suspend fun result() = withTimeout(5_000) { results.receive().second }
    }

    private fun enable() {
        settings.putBoolean(LifiSettings.ENABLED_KEY, true)
        val url = "https://example.test/v1"
        settings.putString(AiServiceSettings.URL_KEY, url)
        settings.putString(AiServiceSettings.MODEL_KEY, " model ")
        secrets.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url), "synthetic-only")
    }
    private suspend fun send(text: String = "fixture", brief: Boolean = false): Fake {
        val existing = fakeSessions.lastOrNull()?.takeUnless { it.isClosed }
        withContext(Dispatchers.Main) { if (brief) store.sendBrief(text) else store.send(text) }
        val fake = existing ?: withTimeout(5_000) { factoryCreates.receive() }
        withTimeout(5_000) { assertEquals(text.trim(), fake.inputs.receive()) }
        return fake
    }
    private suspend fun approval(id: String) = withTimeout(5_000) {
        store.state.first { state -> state.messages.any { (it.kind as? Kind.Approval)?.toolId == id } }
    }
    private suspend fun finished() = withTimeout(5_000) { store.state.first { !it.isRunning } }
    private fun buttonId(toolId: String) = store.state.value.messages.mapNotNull { it.kind as? Kind.Approval }
        .last { it.toolId == toolId }.callId
    private suspend fun resolve(id: String, answer: LifiApproval) = withContext(Dispatchers.Main) { store.resolve(buttonId(id), answer) }
    private suspend fun idleProposals() = withTimeout(5_000) { store.state.first { it.busyProposals.isEmpty() } }

    @AfterTest fun close() {
        store.close()
        core.close()
    }

    @Test fun missingConfigurationBriefIsSynchronousAndNeverCreatesSession() = runBlocking {
        withContext(Dispatchers.Main) { store.sendBrief("  plan  ") }
        assertEquals(listOf(Kind.User("plan"), Kind.Error(tr("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key"))),
            store.state.value.messages.map { it.kind })
        assertIs<TodayLifiBrief.Phase.Failed>(store.brief.value!!.phase)
        assertEquals(now, store.brief.value!!.date)
        assertTrue(store.canSend.value)
        assertTrue(fakeSessions.isEmpty())
        val failure = assertFailsWith<LifiException> { store.extractQuickAdd("abc", "HABIT") }
        assertEquals(tr("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key"), failure.text)
        assertTrue(fakeSessions.isEmpty())
        Unit
    }

    @Test fun newConversationClearsHistoryButPreservesUnsentText() = runBlocking {
        withContext(Dispatchers.Main) {
            store.sendBrief("plan")
            store.draft = "  unfinished\nmessage  "
            store.reset()
            assertTrue(store.state.value.messages.isEmpty())
            assertNull(store.brief.value)
            assertEquals("  unfinished\nmessage  ", store.draft)
        }
    }

    @Test fun streamingMemoryAndApprovalsShareTodayStateWithoutLeakingTaskBeforeConsent() = runBlocking {
        enable()
        val uid = tasks.save(TaskDraft(title = "private fixture", dueAt = now.plusSeconds(18_000)))
        val fake = send(brief = true)
        fake.events.emit(CoreEvent.OnThinking("Lifi", "tool", null))
        val read = ToolCall.ReadTasks(reason = "fixture reason")
        fake.request("read", read)
        approval("read")
        val pending = assertIs<TodayLifiBrief.Phase.AwaitingApproval>(store.brief.value!!.phase).approval
        assertTrue(pending.isRead)
        assertTrue("fixture reason" in pending.detail)
        assertTrue(fake.results.tryReceive().isFailure)
        resolve("read", LifiApproval.SESSION)
        resolve("read", LifiApproval.ONCE)
        val readResult = fake.result()
        assertEquals(uid, readResult["tasks"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("1", readResult["summary"]!!.jsonObject["dueSoon24h"]!!.jsonPrimitive.content)
        fake.request("again", ToolCall.ReadHabits())
        fake.result()
        fake.request("write", ToolCall.UpdateDeadline(uid, "2026-12-24 18:00"))
        approval("write")
        assertFalse(assertIs<TodayLifiBrief.Phase.AwaitingApproval>(store.brief.value!!.phase).approval.isRead)
        resolve("write", LifiApproval.ALWAYS)
        assertTrue(fake.results.tryReceive().isFailure)
        resolve("write", LifiApproval.DENY)
        assertEquals("USER_DENIED", fake.result()["errorCode"]!!.jsonPrimitive.content)
        assertEquals(now.plusSeconds(18_000), tasks.item(uid)!!.dueAt)
        fake.events.emit(CoreEvent.OnTextStream("a"))
        fake.events.emit(CoreEvent.OnTextStream("b"))
        fake.events.emit(CoreEvent.OnMemoryCommitted(listOf("fixture memory", " "), false, 1))
        fake.events.emit(CoreEvent.OnTextStream("c"))
        fake.events.emit(CoreEvent.OnFinish(MixedResult(chatResponse = "ignored duplicate")))
        val end = finished()
        assertEquals(listOf("ab", "c"), end.messages.mapNotNull { (it.kind as? Kind.Assistant)?.text })
        assertTrue(end.messages.any { it.kind == Kind.Notice(tr("记住了：%@", "fixture memory")) })
        assertEquals("abc", store.brief.value!!.reply)
        assertEquals(0, changes.get())
    }

    // A34 b: a stopped run invalidates its unanswered approval; approving it afterwards writes nothing.
    @Test fun cancelledCardIsInvalidatedAndResetConversationCannotWrite() = runBlocking {
        enable()
        settings.putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true)
        val uid = tasks.save(TaskDraft(title = "fixture"))
        val fake = send()
        val write = ToolCall.UpdateDeadline(uid, "2026-12-24 18:00")
        fake.request("write", write)
        approval("write")
        withContext(Dispatchers.Main) { store.cancel() }
        assertEquals(tr("已停止"), store.state.value.messages.mapNotNull { it.kind as? Kind.Approval }.single().resolved)
        resolve("write", LifiApproval.ONCE)
        resolve("write", LifiApproval.ONCE)
        delay(300)
        assertFalse(store.state.value.messages.any { it.kind == Kind.Notice(tr("已更新截止时间：%@", "fixture")) })
        assertNull(core.database.tasks.find(uid)!!.dueAt)
        assertEquals(0, changes.get())
        assertTrue(fake.results.tryReceive().isFailure)
        send("next")
        fake.request("stale", ToolCall.UpdateDeadline(uid, "2027-01-01"))
        approval("stale")
        val stale = buttonId("stale")
        withContext(Dispatchers.Main) { store.reset(); store.resolve(stale, LifiApproval.ONCE) }
        fake.events.emit(CoreEvent.OnFinish(MixedResult(chatResponse = "stale")))
        assertTrue(fake.isClosed)
        assertTrue(store.state.value.messages.isEmpty())
        assertNull(store.brief.value)
        assertNull(core.database.tasks.find(uid)!!.dueAt)
    }

    @Test fun changingCredentialsRequiresFreshSessionReadPermission() = runBlocking {
        enable()
        val before = send()
        before.request("old", ToolCall.ReadTasks())
        approval("old")
        resolve("old", LifiApproval.SESSION)
        before.result()
        before.events.emit(CoreEvent.OnFinish(MixedResult()))
        finished()
        val url = settings.string(AiServiceSettings.URL_KEY)!!
        secrets.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url), "replacement-only")
        withContext(Dispatchers.Main) { store.send("next") }
        val after = withTimeout(5_000) { factoryCreates.receive() }
        withTimeout(5_000) { after.inputs.receive() }
        assertTrue(before.isClosed)
        before.events.emit(CoreEvent.OnMemoryCommitted(listOf("old memory")))
        after.request("new", ToolCall.ReadTasks())
        approval("new")
        assertTrue(after.results.tryReceive().isFailure)
        assertFalse(store.state.value.messages.any { it.kind == Kind.Notice(tr("记住了：%@", "old memory")) })
    }

    @Test fun savedServiceImmediatelyRevokesOldApprovalBeforeTheNextMessage() = runBlocking {
        enable()
        val uid = tasks.save(TaskDraft(title = "example"))
        val old = send()
        old.request("pending", ToolCall.UpdateDeadline(uid, "2027-01-05 13:15"))
        approval("pending")
        withContext(Dispatchers.Main) {
            store.draft = "unfinished"
            assertNull(AiServiceSettings.saveConnection("https://second.example.test/v1", "model", "replacement", settings, secrets))
            // Same UI turn: the settings observer may still be queued.
            store.resolve(buttonId("pending"), LifiApproval.ONCE)
        }
        val end = finished()
        assertTrue(old.isClosed)
        assertEquals("unfinished", store.draft)
        assertEquals(tr("已停止"), end.messages.mapNotNull { it.kind as? Kind.Approval }.single().resolved)
        assertNull(assertNotNull(tasks.item(uid)).dueAt)
        assertTrue(old.results.tryReceive().isFailure)
        assertEquals(0, changes.get())
    }

    @Test fun endpointOrModelChangeDoesNotExtendGrantsToADifferentProvider() {
        enable()
        settings.putBoolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true)
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        settings.putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true)
        settings.putBoolean(LifiSettings.HIDE_THINKING_KEY, true)
        assertNull(AiServiceSettings.saveConnection("https://example.test/v1/", "model", "synthetic-only", settings, secrets))
        assertTrue(settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, false))
        assertTrue(settings.boolean(LifiSettings.AUTO_APPROVE_READ_KEY, false))
        assertTrue(settings.boolean(LifiSettings.SILENT_ADD_KEY, false))
        assertNull(AiServiceSettings.saveConnection("https://second.example.test/v1", "model", "synthetic-key", settings, secrets))
        assertFalse(settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true))
        assertFalse(settings.boolean(LifiSettings.AUTO_APPROVE_READ_KEY, true))
        assertFalse(settings.boolean(LifiSettings.SILENT_ADD_KEY, true))
        assertTrue(settings.boolean(LifiSettings.HIDE_THINKING_KEY, false))
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        assertNull(AiServiceSettings.saveConnection("https://second.example.test/v1", "model2", "synthetic-key", settings, secrets, true))
        assertTrue(settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, false))
        assertFalse(settings.boolean(LifiSettings.SILENT_ADD_KEY, true))
    }

    @Test fun monthlyKeyOnlyChangeDropsOldEventsAndSilentWrites() = runBlocking {
        enable()
        settings.putString(AiServiceSettings.MODEL_KEY, "model")
        settings.putBoolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true)
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val old = send()
        old.request("read", ToolCall.ReadTasks())
        approval("read")
        resolve("read", LifiApproval.SESSION)
        old.result()
        val revision = settings.revision.value
        val form = MonthlyInsightSettings.load(settings, secrets)
        assertNull(MonthlyInsightSettings.save(form.copy(key = "replacement"), settings, secrets))
        // Even a key-only replacement now persists a rotation marker. Preserve the address and revoke old grants.
        assertEquals(revision + 1, settings.revision.value)
        assertEquals(form.url, settings.string(AiServiceSettings.URL_KEY))
        assertEquals(form.model, settings.string(AiServiceSettings.MODEL_KEY))
        assertNotNull(AiServiceSettings.pendingRotation(settings))
        assertFalse(settings.boolean(LifiSettings.SILENT_ADD_KEY, true))
        old.events.emit(CoreEvent.OnMemoryCommitted(listOf("obsolete")))
        old.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(AiTaskProposal("obsolete", null, null)))))
        val end = finished()
        assertTrue(old.isClosed)
        assertTrue(end.messages.none { it.kind is Kind.Tasks })
        assertFalse(end.messages.toString().contains("obsolete"))
        assertTrue(core.database.tasks.list().isEmpty())
        val fresh = send("new")
        fresh.request("again", ToolCall.ReadTasks())
        approval("again")
        assertTrue(fresh.results.tryReceive().isFailure)
    }

    @Test fun rejectedOrUnchangedServiceSaveDoesNotInterruptRequest() = runBlocking {
        enable()
        val current = send()
        assertNotNull(AiServiceSettings.saveConnection("http://invalid.test", "model", "other", settings, secrets))
        assertNull(AiServiceSettings.saveConnection("https://example.test/v1/", "model", "synthetic-only", settings, secrets))
        current.events.emit(CoreEvent.OnFinish(MixedResult(chatResponse = "complete")))
        assertTrue(finished().messages.any { it.kind == Kind.Assistant("complete") })
        assertFalse(current.isClosed)
    }

    @Test fun changingTheModelCancelsAnInFlightQuickAddRequest() = runBlocking {
        enable()
        val old = send()
        old.events.emit(CoreEvent.OnFinish(MixedResult()))
        finished()
        val gate = CompletableDeferred<Unit>()
        old.extractionGate = gate
        val result = async { store.extractQuickAdd("input", "TASK") }
        withTimeout(5_000) { old.extractions.receive() }
        assertNull(AiServiceSettings.saveConnection("https://example.test/v1", "new-model", "synthetic-only", settings, secrets))
        gate.complete(Unit)
        withTimeout(5_000) { result.join() }
        assertTrue(result.isCancelled)
        assertTrue(old.isClosed)
    }

    @Test fun startingAnotherRequestInvalidatesStoppedWriteApproval() = runBlocking {
        enable()
        val uid = tasks.save(TaskDraft(title = "fixture"))
        val fake = send()
        fake.request("stopped", ToolCall.UpdateDeadline(uid, "2027-01-01"))
        approval("stopped")
        withContext(Dispatchers.Main) {
            store.cancel()
            store.send("next")
            store.resolve(buttonId("stopped"), LifiApproval.ONCE)
        }
        withTimeout(5_000) { fake.inputs.receive() }
        fake.events.emit(CoreEvent.OnFinish(MixedResult()))
        val stopped = finished().messages.mapNotNull { it.kind as? Kind.Approval }.single()
        assertEquals(tr("已停止"), stopped.resolved)
        assertNull(tasks.item(uid)?.dueAt)
        assertEquals(0, changes.get())
    }

    @Test fun lateMemoryIsOnlyANoticeForTheSameSuccessfulRequest() = runBlocking {
        enable()
        val fake = send(brief = true)
        fake.events.emit(CoreEvent.OnFinish(MixedResult(chatResponse = "plan")))
        finished()
        val brief = store.brief.value
        fake.events.emit(CoreEvent.OnLifecycle("request", "completed", "success"))
        fake.request("late", ToolCall.ReadTasks())
        fake.events.emit(CoreEvent.OnMemoryCommitted(listOf("after finish", " ")))
        val notice = Kind.Notice(tr("记住了：%@", "after finish"))
        val state = withTimeout(5_000) { store.state.first { chat -> chat.messages.any { it.kind == notice } } }
        assertFalse(state.isRunning)
        assertTrue(state.messages.none { it.kind is Kind.Approval })
        assertEquals(brief, store.brief.value)

        send("stop")
        withContext(Dispatchers.Main) { store.cancel() }
        fake.events.emit(CoreEvent.OnMemoryCommitted(listOf("after stop")))
        send("fail")
        fake.events.emit(CoreEvent.OnError("failure"))
        finished()
        fake.events.emit(CoreEvent.OnMemoryCommitted(listOf("after failure")))
        send("final")
        fake.events.emit(CoreEvent.OnFinish(MixedResult()))
        assertEquals(listOf(notice, Kind.Notice(tr("已停止"))), finished().messages.mapNotNull { it.kind as? Kind.Notice })
    }

    @Test fun quickAddSharesConfigSerializesCancelAndRedactsThrownExceptions() = runBlocking {
        enable()
        settings.putString(LifiSettings.CUSTOM_PROMPT_KEY, "  prompt  ")
        val fake = send("first")
        fake.cancelGate = CompletableDeferred()
        withContext(Dispatchers.Main) { store.cancel(); store.send("second") }
        assertTrue(fake.inputs.tryReceive().isFailure)
        fake.cancelGate!!.complete(Unit)
        withTimeout(5_000) { assertEquals("second", fake.inputs.receive()) }
        fake.events.emit(CoreEvent.OnFinish(MixedResult(chatResponse = "second reply")))
        assertTrue(finished().messages.any { it.kind == Kind.Assistant("second reply") })
        assertFalse(store.state.value.messages.any { it.kind == Kind.Error("RUN_CANCELLED") })
        assertTrue("fixture" in store.extractQuickAdd("original", "HABIT"))
        assertEquals("HABIT/prompt\n\noriginal", withTimeout(5_000) { fake.extractions.receive() })
        fake.extractError = IllegalArgumentException("Invalid header Bearer synthetic-only")
        val e = assertFailsWith<LifiException> { store.extractQuickAdd("example", "TASK") }
        assertFalse("synthetic" in e.text)
        assertEquals(1, fakeSessions.size)
        val url = settings.string(AiServiceSettings.URL_KEY)!!
        secrets.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url), "replacement-only")
        store.extractQuickAdd("again", "TASK")
        assertTrue(fake.isClosed)
        assertEquals(2, fakeSessions.size)
    }

    @Test fun proposalsPersistOnlyAfterConfirmationAndUndoWithoutDuplicateRows() = runBlocking {
        enable()
        val fake = send(brief = true)
        fake.request("draft", ToolCall.CreateTask("not saved"))
        assertEquals("true", fake.result()["pendingUserConfirmation"]!!.jsonPrimitive.content)
        assertTrue(core.database.tasks.list().isEmpty())
        // L1: the tool call shows its own draft card (iOS); it is not saved until confirmed.
        assertEquals(listOf("not saved"), store.state.value.messages.mapNotNull { it.kind as? Kind.Tasks }.flatMap { card -> card.items.map { it.draft.title } })
        val habit = AiHabitProposal("habit", HabitSchedule(kind = HabitScheduleKind.WEEKLY_DAYS, startOn = "2026-12-10", weekdaysMask = 3),
            HabitGoal(HabitGoalWindow.WEEK, 2), HabitTracking())
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf(AiTaskProposal("a", null, null), AiTaskProposal("b", "2026-12-24", "note"), AiTaskProposal(" ", null, null)),
            habits = listOf(habit),
        )))
        val end = finished()
        val card = end.messages.last { it.kind is Kind.Tasks }
        val habitCard = end.messages.single { it.kind is Kind.Habits }
        val h = (habitCard.kind as Kind.Habits).items.single()
        assertEquals(4, store.brief.value!!.proposals)
        val a = (card.kind as Kind.Tasks).items.first()
        withContext(Dispatchers.Main) {
            store.addAllTasks(card.id)
            store.toggleTask(card.id, a.id)
            store.addAllTasks(card.id)
            store.toggleHabit(habitCard.id, h.id)
            store.toggleHabit(habitCard.id, h.id)
        }
        val added = idleProposals()
        assertTrue((added.messages.single { it.id == card.id }.kind as Kind.Tasks).items.all { it.addedUid != null })
        assertEquals(2, core.database.tasks.list().count { !it.isDeleted })
        assertEquals(1, core.database.habits.list().count { !it.isDeleted })
        withContext(Dispatchers.Main) { store.toggleTask(card.id, a.id); store.toggleHabit(habitCard.id, h.id) }
        idleProposals()
        assertEquals(1, core.database.tasks.list().count { !it.isDeleted })
        assertTrue(core.database.habits.list().none { !it.isDeleted })
    }

    @Test fun proposalSaveFailuresStayRetryableAndDoNotFailTodaysPlan() = runBlocking {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send(brief = true)
        failWrites = true
        val habit = AiHabitProposal("habit", HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-10", weekdaysMask = 127),
            HabitGoal(HabitGoalWindow.WEEK, 2), HabitTracking())
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf(AiTaskProposal("task", null, null)), habits = listOf(habit),
        )))
        val failed = finished()
        val taskCard = failed.messages.single { it.kind is Kind.Tasks }
        val habitCard = failed.messages.single { it.kind is Kind.Habits }
        fun task() = (store.state.value.messages.single { it.id == taskCard.id }.kind as Kind.Tasks).items.single()
        fun habitRow() = (store.state.value.messages.single { it.id == habitCard.id }.kind as Kind.Habits).items.single()
        fun failures() = store.state.value.messages.mapNotNull { it.kind as? Kind.Error }
        assertNull(task().addedUid)
        assertNull(habitRow().addedUid)
        assertEquals(TodayLifiBrief.Phase.Done, store.brief.value!!.phase)
        assertEquals(2, store.brief.value!!.proposals)
        assertEquals(listOf(task().id, habitRow().id), failures().map { it.proposalId })
        assertTrue(failures().all { it.text == tr("保存失败：%@", "IllegalStateException") })
        withContext(Dispatchers.Main) { store.toggleTask(taskCard.id, task().id) }
        idleProposals()
        assertEquals(2, failures().size)

        failWrites = false
        withContext(Dispatchers.Main) { store.toggleTask(taskCard.id, task().id) }
        idleProposals()
        assertEquals(core.database.tasks.list().single().uid, task().addedUid)
        assertEquals(habitRow().id, failures().single().proposalId)
        withContext(Dispatchers.Main) { store.toggleHabit(habitCard.id, habitRow().id) }
        idleProposals()
        assertEquals(core.database.habits.list().single().uid, habitRow().addedUid)
        assertTrue(failures().isEmpty())
    }

    @Test fun oldProposalCannotDeleteAnEditedTask() = verifyGuardedUndo(false, "edit")
    @Test fun oldProposalCannotDeleteAnEditedHabit() = verifyGuardedUndo(true, "edit")
    @Test fun oldProposalCannotDeleteATaskWithSavedFocus() = verifyGuardedUndo(false, "focus")
    @Test fun oldProposalCannotDeleteAHabitWithSavedFocus() = verifyGuardedUndo(true, "focus")
    @Test fun oldProposalCannotDeleteAHabitWithCheckIns() = verifyGuardedUndo(true, "check-in")
    @Test fun oldProposalForAnAlreadyDeletedTaskCanBeAddedAgain() = verifyGuardedUndo(false, "delete")
    @Test fun oldProposalForAnAlreadyDeletedHabitCanBeAddedAgain() = verifyGuardedUndo(true, "delete")

    @Suppress("DEPRECATION")
    private fun verifyGuardedUndo(isHabit: Boolean, change: String) = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send()
        val day = LocalDate.now().toString()
        val habit = AiHabitProposal("habit", HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, day, weekdaysMask = 127),
            HabitGoal(HabitGoalWindow.WEEK, 2), HabitTracking())
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf(AiTaskProposal("task", null, null)), habits = listOf(habit),
        )))
        val card = finished().messages.single { if (isHabit) it.kind is Kind.Habits else it.kind is Kind.Tasks }
        val propId = if (isHabit) (card.kind as Kind.Habits).items.single().id else (card.kind as Kind.Tasks).items.single().id
        fun addedUid() = when (val kind = store.state.value.messages.single { it.id == card.id }.kind) {
            is Kind.Tasks -> kind.items.single().addedUid
            is Kind.Habits -> kind.items.single().addedUid
            else -> error("missing proposal")
        }
        suspend fun toggle() {
            withContext(Dispatchers.Main) {
                if (isHabit) store.toggleHabit(card.id, propId) else store.toggleTask(card.id, propId)
            }
            idleProposals()
        }
        val uid = assertNotNull(addedUid())
        val db = core.database
        when (change) {
            // Preserve updatedAt deliberately. An equal timestamp alone does not establish that the object is unchanged.
            "edit" -> if (isHabit) {
                db.habits.update(assertNotNull(db.habits.find(uid)).copy(description = "saved after creation"))
                assertEquals("saved after creation", db.habits.find(uid)?.description)
            } else {
                db.tasks.update(assertNotNull(db.tasks.find(uid)).copy(note = "saved after creation"))
                assertEquals("saved after creation", db.tasks.find(uid)?.note)
            }
            "check-in" -> {
                db.habits.toggleRecord(uid, day, Instant.now().toString())
                assertEquals(1, db.habits.records(uid).size)
            }
            "focus" -> {
                val timer = db.createFocusTimerService()
                val start = if (isHabit) FocusTimerCommand.StartHabit(uid, FocusTimerMode.STOPWATCH, null)
                    else FocusTimerCommand.Start(uid, FocusTimerMode.STOPWATCH, null)
                val time = System.currentTimeMillis()
                timer.execute(start, kotlinx.datetime.Instant.fromEpochMilliseconds(time - 120_000L))
                assertNotNull(timer.execute(FocusTimerCommand.Finish, kotlinx.datetime.Instant.fromEpochMilliseconds(time)).session)
            }
            "delete" -> if (isHabit) habits.delete(uid) else tasks.delete(uid)
        }
        val beforeTask = db.tasks.find(uid)
        val beforeHabit = db.habits.find(uid)
        val records = db.habits.records(uid)
        val sessions = db.focusSessions.list()
        toggle()
        assertEquals(beforeTask, db.tasks.find(uid))
        assertEquals(beforeHabit, db.habits.find(uid))
        assertEquals(records, db.habits.records(uid))
        assertEquals(sessions, db.focusSessions.list())
        val errors = store.state.value.messages.mapNotNull { it.kind as? Kind.Error }.filter { it.proposalId == propId }
        if (change == "delete") {
            assertNull(addedUid())
            assertTrue(errors.isEmpty())
            toggle()
            assertNotEquals(uid, assertNotNull(addedUid()))
        } else {
            assertEquals(uid, addedUid())
            assertEquals(1, errors.size)
            assertFalse("saved after creation" in errors.single().text)
        }
    }

    @Test fun undoTaskWithRunningTimerOnlyClearsTheConfirmedProposal() = verifyTimerUndo(isHabit = false)

    @Test fun undoHabitWithRunningTimerOnlyClearsTheConfirmedProposal() = verifyTimerUndo(isHabit = true)

    @Test fun staleUndoCannotConfirmDeletionAfterATaskChangedDuringThePrompt() = verifyTimerUndo(false, true)
    @Test fun staleUndoCannotConfirmDeletionAfterAHabitChangedDuringThePrompt() = verifyTimerUndo(true, true)

    private fun verifyTimerUndo(isHabit: Boolean, editWhileConfirming: Boolean = false) = runBlocking {
        withTimeout(10_000) {
            enable()
            val fake = Fake()
            TestAppModels.create(settings, core, credentials = secrets, lifiSessions = LifiSessionFactory { _, _ -> fake }).use { model ->
                model.start()
                model.focusTimer.state.first { it.isLoaded }
                val chat = model.lifi
                withContext(Dispatchers.Main) { chat.send("fixture") }
                fake.inputs.receive()
                val habit = AiHabitProposal("habit", HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, LocalDate.now().toString(), weekdaysMask = 127),
                    HabitGoal(HabitGoalWindow.WEEK, 2), HabitTracking())
                fake.events.emit(CoreEvent.OnFinish(MixedResult(
                    tasks = listOf(AiTaskProposal("task", null, null)), habits = listOf(habit),
                )))
                val card = chat.state.first { !it.isRunning }.messages.single {
                    if (isHabit) it.kind is Kind.Habits else it.kind is Kind.Tasks
                }
                fun addedUid(): String? = when (val kind = chat.state.value.messages.single { it.id == card.id }.kind) {
                    is Kind.Habits -> kind.items.single().addedUid
                    is Kind.Tasks -> kind.items.single().addedUid
                    else -> error("Missing proposal")
                }
                suspend fun toggle() {
                    withContext(Dispatchers.Main) {
                        if (isHabit) chat.toggleHabit(card.id, (card.kind as Kind.Habits).items.single().id)
                        else chat.toggleTask(card.id, (card.kind as Kind.Tasks).items.single().id)
                    }
                    chat.state.first { it.busyProposals.isEmpty() }
                }
                toggle()
                val uid = assertNotNull(addedUid())
                if (isHabit) model.focusTimer.startHabit(uid, null) else model.focusTimer.startTask(uid, null)
                model.focusTimer.state.first { it.running?.targetId == uid }

                toggle()
                withContext(Dispatchers.Main) {
                    assertEquals(uid, assertNotNull(model.timerConflict).targetId)
                    model.timerConflict = null // Dismiss without confirming.
                }
                assertEquals(uid, addedUid())
                assertEquals(uid, model.focusTimer.state.value.running?.targetId)
                if (isHabit) assertNotNull(model.habitCommands.draft(uid)) else assertNotNull(model.taskCommands.item(uid))

                toggle()
                if (editWhileConfirming) {
                    if (isHabit) {
                        val record = assertNotNull(core.database.habits.find(uid))
                        core.database.habits.update(record.copy(description = "edited elsewhere"))
                        assertEquals("edited elsewhere", core.database.habits.find(uid)?.description)
                    } else {
                        val record = assertNotNull(core.database.tasks.find(uid))
                        core.database.tasks.update(record.copy(note = "edited elsewhere"))
                        assertEquals("edited elsewhere", core.database.tasks.find(uid)?.note)
                    }
                    val result = CompletableDeferred<String>()
                    withContext(Dispatchers.Main) {
                        val conflict = assertNotNull(model.timerConflict)
                        model.timerConflict = null
                        model.resolveTimerConflict(conflict) { result.complete(it) }
                    }
                    withTimeout(3_000) {
                        while (!result.isCompleted && model.focusTimer.state.value.running != null) delay(10)
                    }
                    assertTrue(result.isCompleted)
                    assertTrue(result.await().isNotBlank())
                    assertEquals(uid, addedUid())
                    assertEquals(uid, model.focusTimer.state.value.running?.targetId)
                    if (isHabit) assertNotNull(model.habitCommands.draft(uid)) else assertNotNull(model.taskCommands.item(uid))
                    return@use
                }
                val staleConfirmation = withContext(Dispatchers.Main) {
                    val conflict = assertNotNull(model.timerConflict)
                    assertTrue(conflict.delete)
                    val callback = chat.timerDeletionCallback(conflict)
                    model.timerConflict = null
                    model.resolveTimerConflict(conflict) { error(it) }
                    callback
                }
                model.focusTimer.state.first { it.running == null }
                chat.state.first { addedUid() == null }
                if (isHabit) assertNull(model.habitCommands.draft(uid)) else assertNull(model.taskCommands.item(uid))

                toggle()
                val newUid = assertNotNull(addedUid())
                assertNotEquals(uid, newUid)
                withContext(Dispatchers.Main) { staleConfirmation() }
                assertEquals(newUid, addedUid())
                withContext(Dispatchers.Main) {
                    chat.reset()
                    staleConfirmation()
                    assertTrue(chat.state.value.messages.isEmpty())
                }
            }
        }
    }

    @Test fun permanentReadAndSilentProposalsUseSavedSettings() = runBlocking {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        settings.putBoolean(LifiSettings.HIDE_THINKING_KEY, true)
        val fake = send()
        fake.request("remember", ToolCall.ReadTasks())
        approval("remember")
        resolve("remember", LifiApproval.ALWAYS)
        fake.result()
        assertTrue(settings.boolean(LifiSettings.AUTO_APPROVE_READ_KEY, false))
        fake.request("auto", ToolCall.ReadTasks())
        fake.result()
        assertFalse(store.state.value.messages.any { it.kind is Kind.Notice })
        val habit = AiHabitProposal("automatic habit", HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-10", weekdaysMask = 127),
            HabitGoal(HabitGoalWindow.WEEK, 2), HabitTracking())
        fake.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(AiTaskProposal("silent", null, null)), habits = listOf(habit))))
        val end = finished()
        assertTrue(end.messages.any { it.kind == Kind.Notice(tr("已静默添加 %lld 条任务，若有误可以撤回", 1)) })
        assertEquals("silent", core.database.tasks.list().single().title)
        assertEquals("automatic habit", core.database.habits.list().single().name)
        assertEquals(1, end.messages.count { it.kind is Kind.Notice })
    }

    @Test fun sessionReadPermissionResetsAndSafeErrorsEndTheActiveRun() = runBlocking {
        enable()
        val fake = send()
        fake.request("first", ToolCall.ReadTasks())
        approval("first")
        resolve("first", LifiApproval.SESSION)
        fake.result()
        withContext(Dispatchers.Main) { store.reset() }
        val next = send()
        next.request("new", ToolCall.ReadHabits())
        approval("new")
        next.submitError = IllegalArgumentException("Invalid header Bearer synthetic-only")
        resolve("new", LifiApproval.ONCE)
        val toolFailed = finished()
        assertTrue(toolFailed.messages.any { it.kind == Kind.Error(tr("工具结果回传失败：%@", "IllegalArgumentException")) })
        next.processError = IllegalStateException("Bearer synthetic-only")
        send()
        val requestFailed = finished()
        assertTrue(requestFailed.messages.any { it.kind == Kind.Error(tr("请求失败：%@", "IllegalStateException")) })
        assertFalse(requestFailed.messages.toString().contains("synthetic-only"))
    }

    // A39 b: 「新对话」 switches Core to a new persisted conversation (as the Harmony bridge does) before the next session.
    @Test fun newConversationStartsANewCoreConversationBeforeTheNextSession() = runBlocking {
        enable()
        val first = send()
        first.events.emit(CoreEvent.OnFinish(MixedResult(chatResponse = "reply")))
        finished()
        val original = core.database.memory.activeLifiSessionId()
        assertEquals(listOf(original), sessionConversations)
        withContext(Dispatchers.Main) { store.reset() }
        // Saved right away, so a restart after 「新对话」 does not resume the old conversation either.
        withTimeout(5_000) { while (core.database.memory.activeLifiSessionId() == original) delay(10) }
        val rotated = core.database.memory.activeLifiSessionId()
        withContext(Dispatchers.Main) { store.reset(); store.send("next") }
        val next = withTimeout(5_000) { factoryCreates.receive() }
        withTimeout(5_000) { assertEquals("next", next.inputs.receive()) }
        assertTrue(first.isClosed)
        assertEquals(2, sessionConversations.size)
        assertNotEquals(original, sessionConversations[1])
        assertNotEquals(original, rotated)
        assertEquals(sessionConversations[1], core.database.memory.activeLifiSessionId())
        // A direct credential-store fixture bypasses a confirmed provider change. Application saves rotate the conversation.
        next.events.emit(CoreEvent.OnFinish(MixedResult()))
        finished()
        val url = settings.string(AiServiceSettings.URL_KEY)!!
        secrets.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url), "replacement-only")
        withContext(Dispatchers.Main) { store.send("again") }
        withTimeout(5_000) { factoryCreates.receive() }
        assertEquals(listOf(sessionConversations[1], sessionConversations[1]), sessionConversations.drop(1))
    }

    // A34 b: stop, expiry (APPROVAL_EXPIRED) and failures invalidate unanswered approvals; nothing is written afterwards.
    @Test fun stopExpiryAndFailureInvalidateUnansweredApprovals() = runBlocking {
        enable()
        val uid = tasks.save(TaskDraft(title = "fixture"))
        fun approvals() = store.state.value.messages.mapNotNull { it.kind as? Kind.Approval }

        val fake = send()
        fake.request("stopped", ToolCall.UpdateDeadline(uid, "2027-01-05 13:15"))
        approval("stopped")
        withContext(Dispatchers.Main) { store.cancel() }
        assertEquals(tr("已停止"), approvals().single { it.toolId == "stopped" }.resolved)
        resolve("stopped", LifiApproval.ONCE)

        send("expire", brief = true)
        fake.request("expired", ToolCall.UpdateDeadline(uid, "2027-01-05 13:15"))
        approval("expired")
        fake.events.emit(CoreEvent.OnError("APPROVAL_EXPIRED"))
        finished()
        assertEquals(tr("已停止"), approvals().single { it.toolId == "expired" }.resolved)
        // The Today card shows the failure instead of a confirmation that can no longer be answered.
        assertEquals(TodayLifiBrief.Phase.Failed("APPROVAL_EXPIRED"), store.brief.value!!.phase)
        resolve("expired", LifiApproval.ONCE)

        send("fail")
        fake.request("read", ToolCall.ReadTasks())
        fake.request("write", ToolCall.UpdateDeadline(uid, "2027-01-05 13:15"))
        approval("write")
        fake.events.emit(CoreEvent.OnError("RUN_TIMEOUT"))
        finished()
        assertEquals(listOf(tr("已停止"), tr("已停止")), approvals().filter { it.toolId == "read" || it.toolId == "write" }.map { it.resolved })
        resolve("read", LifiApproval.SESSION)
        resolve("write", LifiApproval.ONCE)

        delay(300)
        assertNull(tasks.item(uid)!!.dueAt)
        assertEquals(0, changes.get())
        assertTrue(fake.results.tryReceive().isFailure)
        assertFalse(store.state.value.messages.any { it.kind == Kind.Notice(tr("已更新截止时间：%@", "fixture")) })
    }

    // L1: as on iOS, create_task / create_habit tool calls show draft cards; OnFinish repeats of them are not shown twice.
    @Test fun toolCallDraftsShowCardsAndFinishDuplicatesAreDropped() = runBlocking {
        enable()
        val fake = send(brief = true)
        fake.request("task", ToolCall.CreateTask("Draft A", "2026-12-24 18:00", "note"))
        assertEquals("true", fake.result()["pendingUserConfirmation"]!!.jsonPrimitive.content)
        val schedule = HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-10", weekdaysMask = 127)
        fake.request("habit", ToolCall.CreateHabit("Habit A", schedule, HabitGoal(HabitGoalWindow.WEEK, 2)))
        fake.result()
        fake.request("invalid", ToolCall.CreateTask("Bad", "not a date"))
        assertEquals("false", fake.result()["ok"]!!.jsonPrimitive.content)
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf(AiTaskProposal("Draft A", "2026-12-24 18:00", null), AiTaskProposal("Other", null, null)),
            habits = listOf(AiHabitProposal("Habit A", schedule, HabitGoal(HabitGoalWindow.WEEK, 2), HabitTracking())),
        )))
        val end = finished()
        val taskCards = end.messages.mapNotNull { it.kind as? Kind.Tasks }
        assertEquals(listOf(listOf("Draft A"), listOf("Other")), taskCards.map { card -> card.items.map { it.draft.title } })
        val draft = taskCards.first().items.single().draft
        assertEquals(Instant.parse("2026-12-24T17:00:00Z"), draft.dueAt)
        assertEquals("note", draft.note)
        assertEquals(listOf(listOf("Habit A")), end.messages.mapNotNull { it.kind as? Kind.Habits }.map { card -> card.items.map { it.draft.name } })
        val notice = end.messages.indexOfFirst { it.kind == Kind.Notice(tr("已生成任务草案，请确认是否创建")) }
        assertTrue(notice >= 0 && notice < end.messages.indexOfFirst { it.kind is Kind.Tasks })
        assertEquals(3, store.brief.value!!.proposals)
        assertTrue(core.database.tasks.list().isEmpty())
        assertTrue(core.database.habits.list().isEmpty())
        assertEquals(0, changes.get())

        val first = end.messages.first { it.kind is Kind.Tasks }
        withContext(Dispatchers.Main) { store.toggleTask(first.id, (first.kind as Kind.Tasks).items.single().id) }
        idleProposals()
        assertEquals(listOf("Draft A"), core.database.tasks.list().map { it.title })
    }

    @Test fun finishDropsOnlyActualEchoesAndKeepsChangedWeekdaysAndNotes() = runBlocking {
        enable()
        val fake = send()
        val schedule = HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-10", weekdaysMask = 1)
        val goal = HabitGoal(HabitGoalWindow.SCHEDULED_DAY, 1)
        fake.request("habit", ToolCall.CreateHabit("Same", schedule, goal))
        fake.result()
        fake.request("task", ToolCall.CreateTask("Task", "2026-12-24 18:00", "original"))
        fake.result()
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf("original", "different").map { AiTaskProposal("Task", "2026-12-24 18:00", it) },
            habits = listOf(1, 2).map { AiHabitProposal("Same", schedule.copy(weekdaysMask = it), goal, HabitTracking()) },
        )))
        val messages = finished().messages
        assertEquals(listOf(1, 2), messages.flatMap { (it.kind as? Kind.Habits)?.items.orEmpty() }.map { it.draft.weekdaysMask })
        assertEquals(listOf("original", "different"), messages.flatMap { (it.kind as? Kind.Tasks)?.items.orEmpty() }.map { it.draft.note })
    }

    // L1: 「静默添加」 keeps its meaning for tool-call drafts, and the OnFinish repeat does not add a second row.
    @Test fun silentAddAppliesToToolCallDraftsOnce() = runBlocking {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send()
        fake.request("task", ToolCall.CreateTask("Silent"))
        fake.result()
        // Added when the tool call arrives, before the model's final answer.
        assertEquals(listOf("Silent"), core.database.tasks.list().map { it.title })
        fake.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(AiTaskProposal("Silent", null, null)))))
        val end = finished()
        idleProposals()
        val saved = core.database.tasks.list().filter { !it.isDeleted }
        assertEquals(listOf("Silent"), saved.map { it.title })
        val card = store.state.value.messages.single { it.kind is Kind.Tasks }
        assertEquals(saved.single().uid, (card.kind as Kind.Tasks).items.single().addedUid)
        assertEquals(1, end.messages.count { it.kind == Kind.Notice(tr("已静默添加 %lld 条任务，若有误可以撤回", 1)) })
    }

    @Test fun oldTodayButtonCannotApproveAnotherDeadlineWithTheSameToolId() = runBlocking<Unit> {
        enable()
        val uid = tasks.save(TaskDraft(title = "Visible QA task"))
        val fake = send(brief = true)
        fake.request("reused", ToolCall.UpdateDeadline(uid, "2027-01-05 13:15"))
        approval("reused")
        val previous = assertIs<TodayLifiBrief.Phase.AwaitingApproval>(store.brief.value!!.phase).approval.id
        val oldButton: () -> Unit = { store.resolve(previous, LifiApproval.ONCE) }
        withContext(Dispatchers.Main) { store.cancel() }
        send("next", brief = true)
        fake.request("reused", ToolCall.UpdateDeadline(uid, "2027-01-06 15:10"))
        withTimeout(5_000) { store.state.first { state -> state.messages.count { it.kind is Kind.Approval } == 2 } }
        val fresh = assertIs<TodayLifiBrief.Phase.AwaitingApproval>(store.brief.value!!.phase).approval.id
        withContext(Dispatchers.Main) { oldButton() }
        assertNull(store.state.value.messages.mapNotNull { it.kind as? Kind.Approval }.last().resolved)
        assertNotEquals(previous, fresh)
        assertTrue(fake.results.tryReceive().isFailure)
        assertNull(tasks.item(uid)?.dueAt)
        withContext(Dispatchers.Main) { store.resolve(fresh, LifiApproval.ONCE) }
        val response = withTimeout(5_000) { fake.results.receive() }
        assertEquals("reused", response.first)
        assertEquals("true", response.second["ok"]!!.jsonPrimitive.content)
        assertEquals("2027-01-06T15:10:00", core.database.tasks.find(uid)?.dueAt)
    }

    @Test fun oldChatReadButtonCannotGrantAnotherRunPermanentReadPermission() = runBlocking<Unit> {
        enable()
        val fake = send()
        fake.request("repeat", ToolCall.ReadTasks())
        val old = approval("repeat").messages.firstNotNullOf { it.kind as? Kind.Approval }.callId
        fake.events.emit(CoreEvent.OnError("APPROVAL_EXPIRED"))
        finished()
        send("second")
        fake.request("repeat", ToolCall.ReadHabits())
        val current = withTimeout(5_000) { store.state.first { state -> state.messages.count { it.kind is Kind.Approval } == 2 } }
        val fresh = current.messages.mapNotNull { it.kind as? Kind.Approval }.last().callId
        withContext(Dispatchers.Main) { store.resolve(old, LifiApproval.ALWAYS) }
        assertFalse(settings.boolean(LifiSettings.AUTO_APPROVE_READ_KEY, false))
        assertTrue(fake.results.tryReceive().isFailure)
        withContext(Dispatchers.Main) { store.resolve(fresh, LifiApproval.DENY) }
        assertEquals("USER_DENIED", fake.result()["errorCode"]!!.jsonPrimitive.content)
    }

    @Test fun changedTitleMakesDeadlineApprovalExpire() = staleDeadline("title")
    @Test fun changedSubtaskMakesDeadlineApprovalExpire() = staleDeadline("subtask")
    @Test fun deletedTaskMakesDeadlineApprovalExpire() = staleDeadline("delete")
    @Test fun missingTaskCannotBeApprovedAfterItAppears() = staleDeadline("appeared")

    private fun staleDeadline(change: String) = runBlocking<Unit> {
        enable()
        val uid = tasks.save(TaskDraft(title = "QA old", note = "keep-private", subtasks = listOf(TaskDraft.Subtask("s", "a", false))))
        val target = if (change == "appeared") "appears-later" else uid
        val fake = send()
        fake.request("update", ToolCall.UpdateDeadline(target, "2027-01-05 13:15"))
        approval("update")
        val draft = assertNotNull(tasks.draft(uid))
        when (change) {
            "title" -> tasks.save(draft.copy(title = "changed title"))
            "subtask" -> tasks.save(draft.copy(subtasks = listOf(TaskDraft.Subtask("s", "b", true))))
            "delete" -> tasks.delete(uid)
            "appeared" -> core.database.tasks.create(assertNotNull(core.database.tasks.find(uid)).copy(uid = target, subtasks = emptyList()))
        }
        val snapshot = core.database.tasks.find(target)
        resolve("update", LifiApproval.ONCE)
        val state = withTimeout(5_000) { store.state.first { !it.isRunning || it.messages.any { m -> m.kind is Kind.Notice } } }
        assertEquals(snapshot, core.database.tasks.find(target))
        assertFalse(state.isRunning)
        assertEquals(0, changes.get())
        assertTrue(state.messages.any { it.kind == Kind.Error(tr("lifi.deadlineChanged")) })
        assertEquals(tr("已停止"), state.messages.firstNotNullOf { it.kind as? Kind.Approval }.resolved)
        withContext(Dispatchers.Main) { assertTrue(fake.isClosed) }
        assertTrue(fake.results.tryReceive().isFailure)
    }

    @Test fun permanentReadStillNeedsEachDeadlineConfirmedAndShowsOnlyItsTitle() = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true)
        val uid = tasks.save(TaskDraft(title = "QA visible title", note = "QA hidden note"))
        val fake = send()
        fake.request("read", ToolCall.ReadTasks())
        fake.result()
        fake.request("update", ToolCall.UpdateDeadline(uid, "2027-01-05 13:15"))
        val card = approval("update").messages.firstNotNullOf { it.kind as? Kind.Approval }
        assertFalse(card.isRead)
        resolve("update", LifiApproval.SESSION)
        resolve("update", LifiApproval.ALWAYS)
        assertTrue(fake.results.tryReceive().isFailure)
        assertNull(tasks.item(uid)?.dueAt)
        assertTrue("QA visible title" in card.detail && "QA hidden note" !in card.detail)
        resolve("update", LifiApproval.DENY)
        assertEquals("USER_DENIED", fake.result()["errorCode"]!!.jsonPrimitive.content)
        assertNull(tasks.item(uid)?.dueAt)
    }

    @Test fun eventNeverBlocksAnAutomaticReadAndSubmission() =
        verifyNeverStopsRun(ToolCall.ReadTasks(), CapabilityExecutionMode.Never)

    @Test fun toolNeverBlocksAnAutomaticReadAndSubmission() =
        verifyNeverStopsRun(ToolCall.ReadHabits(executionMode = CapabilityExecutionMode.Never), CapabilityExecutionMode.Auto)

    @Test fun eventNeverBlocksAnApprovedWriteAndItsSummaryEcho() =
        verifyNeverStopsRun(ToolCall.CreateTask("blocked"), CapabilityExecutionMode.Never)

    @Test fun toolNeverBlocksAnApprovedWriteAndItsSummaryEcho() =
        verifyNeverStopsRun(ToolCall.CreateTask("blocked", executionMode = CapabilityExecutionMode.Never), CapabilityExecutionMode.AskUser)

    @Test fun repeatedToolIdWithNeverInvalidatesTheEarlierApprovalBeforeDeduplication() = runBlocking<Unit> {
        enable()
        val uid = tasks.save(TaskDraft(title = "example", note = "keep"))
        val original = assertNotNull(core.database.tasks.find(uid))
        val fake = send()
        val call = ToolCall.UpdateDeadline(uid, "2027-01-05 13:15")
        fake.request("same", call)
        approval("same")
        val previous = buttonId("same")
        fake.events.emit(CoreEvent.OnToolRequest("same", call, CapabilityExecutionMode.Never))
        val state = finished()
        assertTrue(state.messages.any { it.kind == Kind.Error(tr("lifi.policyBlocked")) })
        assertEquals(tr("已停止"), state.messages.firstNotNullOf { it.kind as? Kind.Approval }.resolved)
        withContext(Dispatchers.Main) {
            assertTrue(fake.isClosed)
            store.resolve(previous, LifiApproval.ONCE)
        }
        assertEquals(original, core.database.tasks.find(uid))
        assertTrue(fake.results.tryReceive().isFailure)
        assertEquals(0, changes.get())
    }

    @Test fun neverPolicyDoesNotEvenOfferToApproveRescheduling() =
        verifyNeverStopsRun(ToolCall.UpdateDeadline("not-present", "2027-01-05 13:15"), CapabilityExecutionMode.Never)

    private fun verifyNeverStopsRun(call: ToolCall, eventMode: CapabilityExecutionMode) = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        settings.putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true)
        val fake = send()
        fake.events.emit(CoreEvent.OnToolRequest("blocked", call, eventMode))
        fake.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(AiTaskProposal("blocked", null, null)))))
        val end = finished()
        assertTrue(core.database.tasks.list().isEmpty())
        assertTrue(end.messages.none { it.kind is Kind.Approval || it.kind is Kind.Tasks })
        assertTrue(end.messages.any { it.kind == Kind.Error(tr("lifi.policyBlocked")) })
        withContext(Dispatchers.Main) { assertTrue(fake.isClosed) }
        assertTrue(fake.results.tryReceive().isFailure)
        val fresh = send("new turn")
        assertNotSame(fake, fresh)
        fresh.request("blocked", ToolCall.CreateTask("allowed"))
        fresh.result()
        assertEquals(listOf("allowed"), core.database.tasks.list().map { it.title })
    }

    @Test fun eventAskUserForcesAReadPromptEvenWhenAutomaticReadsAreEnabled() =
        verifyForcedRead(ToolCall.ReadTasks(), CapabilityExecutionMode.AskUser, true)

    @Test fun toolAskUserForcesAReadPromptEvenWhenTheSessionWasApproved() =
        verifyForcedRead(ToolCall.ReadHabits(executionMode = CapabilityExecutionMode.AskUser), CapabilityExecutionMode.Auto, false)

    private fun verifyForcedRead(call: ToolCall, eventMode: CapabilityExecutionMode, automatic: Boolean) = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, automatic)
        val uid = tasks.save(TaskDraft(title = "authorized read"))
        val fake = send(brief = true)
        if (!automatic) {
            fake.request("first", ToolCall.ReadTasks())
            approval("first")
            resolve("first", LifiApproval.SESSION)
            fake.result()
        }
        fake.events.emit(CoreEvent.OnToolRequest("forced", call, eventMode))
        val card = approval("forced").messages.mapNotNull { it.kind as? Kind.Approval }.single { it.toolId == "forced" }
        assertTrue(card.isRead)
        assertFalse(card.canRemember)
        assertFalse((store.brief.value!!.phase as TodayLifiBrief.Phase.AwaitingApproval).approval.canRemember)
        assertTrue(fake.results.tryReceive().isFailure)
        resolve("forced", LifiApproval.SESSION)
        resolve("forced", LifiApproval.ALWAYS)
        assertTrue(fake.results.tryReceive().isFailure)
        assertEquals(automatic, settings.boolean(LifiSettings.AUTO_APPROVE_READ_KEY, false))
        resolve("forced", if (automatic) LifiApproval.ONCE else LifiApproval.DENY)
        val result = fake.result()
        if (automatic) {
            assertEquals(uid, result["tasks"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
            assertEquals("1", result["summary"]!!.jsonObject["count"]!!.jsonPrimitive.content)
            assertNull(result["errorCode"])
        } else {
            assertEquals("USER_DENIED", result["errorCode"]!!.jsonPrimitive.content)
            assertNull(result["habits"])
        }
    }

    @Test fun identicalToolsWithDistinctIdsOnlyInsertOneTaskAndOneHabitPerRun() = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send(brief = true)
        val schedule = HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-10", weekdaysMask = 7)
        val goal = HabitGoal(HabitGoalWindow.SCHEDULED_DAY, 1)
        for (i in 1..2) {
            fake.request("t-$i", ToolCall.CreateTask("T", null, "note"))
            assertEquals("t-$i", withTimeout(5_000) { fake.results.receive().first })
            fake.request("h-$i", ToolCall.CreateHabit("H", schedule, goal))
            assertEquals("h-$i", withTimeout(5_000) { fake.results.receive().first })
        }
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf(AiTaskProposal("T", null, null), AiTaskProposal("T", null, "  ")),
            habits = listOf(AiHabitProposal("H", schedule, goal, HabitTracking())),
        )))
        finished()
        assertEquals(2, store.brief.value!!.proposals)
        assertEquals(listOf("note"), core.database.tasks.list().map { it.note })
        assertEquals(listOf("H"), core.database.habits.list().map { it.name })
        send("next")
        fake.request("t-1", ToolCall.CreateTask("T", null, "note"))
        fake.result()
        assertEquals(2, core.database.tasks.list().size)
    }

    @Test fun immediateFinishCannotEraseTheNoteFromAnEarlierTool() = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send()
        fake.request("fast", ToolCall.CreateTask("T", null, "must survive"))
        fake.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(AiTaskProposal("T", null, null)))))
        val end = finished()
        assertEquals("must survive", core.database.tasks.list().single().note)
        assertEquals(1, end.messages.count { it.kind is Kind.Tasks })
    }

    @Test fun repeatedFinishOnlyEntriesAreEachSavedOnce() = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send(brief = true)
        val h = AiHabitProposal("H", HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-10", weekdaysMask = 3),
            HabitGoal(HabitGoalWindow.SCHEDULED_DAY, 1), HabitTracking())
        fake.events.emit(CoreEvent.OnFinish(MixedResult(
            tasks = listOf("one", "one", "two", "two").map { AiTaskProposal("T", null, it) },
            habits = listOf(h, h),
        )))
        finished()
        assertEquals(3, store.brief.value!!.proposals)
        assertEquals(listOf("one", "two"), core.database.tasks.list().map { it.note }.sorted())
        assertEquals(1, core.database.habits.list().size)
    }

    @Test fun onlyChangedNoteEchoWaitsWhileOtherFinishEntriesSave() = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send(brief = true)
        fake.request("task", ToolCall.CreateTask("Draft", "2026-12-24 18:00", "original"))
        fake.result()
        fake.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(
            AiTaskProposal("Draft", "2026-12-24 18:00", null),
            AiTaskProposal("Draft", "2026-12-24 18:00", "modified"),
            AiTaskProposal("Other", null, null),
            AiTaskProposal("Draft", "2026-12-25 18:00", "different day"),
        ))))
        val end = finished()
        val items = end.messages.flatMap { (it.kind as? Kind.Tasks)?.items.orEmpty() }
        assertEquals(listOf("modified"), items.filter { it.addedUid == null }.map { it.draft.note })
        assertEquals(listOf("", "different day", "original"), core.database.tasks.list().map { it.note }.sorted())
        assertEquals(4, store.brief.value!!.proposals)
        val message = end.messages.last { it.kind is Kind.Tasks }
        withContext(Dispatchers.Main) { store.toggleTask(message.id, items.single { it.addedUid == null }.id) }
        idleProposals()
        assertEquals(4, core.database.tasks.list().size)
    }

    @Test fun distinctExplicitNotesKeepSeparateUndoReceipts() = runBlocking<Unit> {
        enable()
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val fake = send()
        for (note in listOf("one", "two")) {
            fake.request(note, ToolCall.CreateTask("Same", null, note))
            fake.result()
        }
        fake.events.emit(CoreEvent.OnFinish(MixedResult(tasks = listOf(AiTaskProposal("Same", null, null)))))
        val cards = finished().messages.filter { it.kind is Kind.Tasks }
        assertEquals(2, cards.size)
        val first = (cards.first().kind as Kind.Tasks).items.single()
        withContext(Dispatchers.Main) { store.toggleTask(cards.first().id, first.id) }
        idleProposals()
        assertEquals(listOf("two"), core.database.tasks.list().filterNot { it.isDeleted }.map { it.note })
    }

    @Test fun phaseDescriptionsFollowCurrentLanguageAndCanHideToolStatus() = runBlocking {
        for (phase in listOf("thinking", "DECIDING")) assertEquals(tr("%@ 正在思考…", "Lifi"), LifiAssistantStore.phaseText("Lifi", phase))
        assertEquals(tr("%@ 正在等待工具结果…", "Lifi"), LifiAssistantStore.phaseText("Lifi", "awaiting_tool"))
        assertEquals(tr("%@ 正在组织回复…", "Lifi"), LifiAssistantStore.phaseText("Lifi", "responding"))
        assertEquals(tr("%@ 正在处理（%@）…", "Lifi", "retrying"), LifiAssistantStore.phaseText("Lifi", "retrying"))
        enable()
        settings.putBoolean(LifiSettings.HIDE_THINKING_KEY, true)
        val fake = send()
        fake.events.emit(CoreEvent.OnThinking("Lifi", "retrying", "private model metadata"))
        fake.events.emit(CoreEvent.OnTextStream("visible"))
        withTimeout(5_000) { store.state.first { state -> state.messages.any { it.kind == Kind.Assistant("visible") } } }
        assertEquals(tr("Lifi 正在思考…"), store.state.value.status)
    }
}
