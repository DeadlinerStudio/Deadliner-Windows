package com.deadliner.windows.stores

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.domain.ai.model.CapabilityExecutionMode
import com.deadliner.domain.ai.model.CoreEvent
import com.deadliner.domain.ai.model.MixedResult
import com.deadliner.domain.ai.model.ToolCall
import com.deadliner.domain.task.Task
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.HabitProposal
import com.deadliner.windows.lifi.LifiChatMessage
import com.deadliner.windows.lifi.LifiChatMessage.Kind
import com.deadliner.windows.lifi.LifiChatState
import com.deadliner.windows.lifi.LifiDrafts
import com.deadliner.windows.lifi.LifiErrors
import com.deadliner.windows.lifi.LifiException
import com.deadliner.windows.lifi.LifiSession
import com.deadliner.windows.lifi.LifiSessionFactory
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.lifi.LifiToolExecutor
import com.deadliner.windows.lifi.TaskProposal
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayLifiSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** The chat window and Today card share one in-memory conversation. UI mutations run on the supplied UI scope. */
class LifiAssistantStore(
    private val settings: SettingsStore,
    private val credentials: CredentialStore,
    private val core: DesktopCoreContainer,
    private val taskCommands: TaskCommands,
    private val habitCommands: HabitCommands,
    private val sessions: LifiSessionFactory,
    scope: CoroutineScope,
    didChange: () -> Unit,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : TodayLifiSource, AutoCloseable {
    private val uiContext = scope.coroutineContext.minusKey(Job)
    private val ui = CoroutineScope(uiContext + SupervisorJob(scope.coroutineContext[Job]))
    private val database = core.database
    private val tools = LifiToolExecutor(core, didChange)
    private val mutableState = MutableStateFlow(LifiChatState())
    val state: StateFlow<LifiChatState> = mutableState.asStateFlow()
    override val brief: StateFlow<TodayLifiBrief?> = ChatProperty(state, LifiChatState::brief)
    override val canSend: StateFlow<Boolean> = ChatProperty(state, LifiChatState::canSend)
    override val isAvailable: Boolean get() = LifiAvailability.isAvailable
    var draft: String by mutableStateOf("")

    // close() may be called by the JVM shutdown hook during synchronous Core construction.
    private val lifecycle = Any()
    private val createMutex = Mutex()
    private val epoch = AtomicLong()
    @Volatile private var closed = false
    @Volatile private var connection: Connection? = null
    @Volatile private var run = 0L
    private var processing: Job? = null
    private var cancellation: Job? = null
    private var awaitingStart = false
    private var stoppedLastRun = false
    private var streamed = false
    private var finishing = false
    private var sessionAllowsRead = false
    private val pending = mutableMapOf<String, Pending>()
    private val receivedCalls = mutableSetOf<String>()
    // L1: drafts this request already showed from create_task / create_habit calls (OnFinish does not repeat them).
    private val presented = mutableSetOf<List<Any?>>()
    private val toolTargets = mutableSetOf<Pair<String, Instant?>>()
    // A39 b: 「新对话」 also starts a new persisted Core conversation. Both are only touched on the UI thread.
    private var rotation: Job? = null
    private var rotationPending = false
    private val savedService = AiServiceSettings.connectionRevision(settings)
    @Volatile private var serviceRevision = savedService.value

    init {
        ui.launch(start = CoroutineStart.UNDISPATCHED) { savedService.collect { refreshService() } }
        ui.launch(start = CoroutineStart.UNDISPATCHED) {
            settings.revision.map { LifiSettings.isEnabled(settings) }.distinctUntilChanged().collect { enabled ->
                if (!enabled) refreshService()
            }
        }
    }

    private fun serviceCurrent(): Boolean = savedService.value == serviceRevision && LifiSettings.isEnabled(settings)

    // Saving a service can happen off the UI thread. Also check at action boundaries in case a click or
    // event was queued ahead of the observer. Preserve local conversation history and the unsent draft.
    private fun refreshService() {
        if (closed) return
        val saved = savedService.value
        if (saved == serviceRevision && (LifiSettings.isEnabled(settings) || (connection == null && !state.value.isRunning))) return
        discardPending()
        stopSession()
        serviceRevision = saved
        if (state.value.isRunning) {
            finish(null)
            append(Kind.Notice(tr("已停止")))
        }
    }

    private class Connection(val session: LifiSession, val fingerprint: List<String>, val scope: CoroutineScope) {
        // Memory notifications have no request ID. Only accept them from a known, uncancelled request.
        var memoryRun: Long? = null

        fun close() {
            scope.cancel()
            session.close()
        }
    }
    private class Pending(
        val connection: Connection, val run: Long, val toolId: String, val call: ToolCall,
        val task: Task?, val canRemember: Boolean,
    )

    private fun publish(next: LifiChatState) {
        mutableState.value = next
    }

    private fun append(kind: Kind): String {
        val message = LifiChatMessage(kind)
        publish(state.value.copy(messages = state.value.messages + message))
        return message.id
    }

    private fun replaceMessage(id: String, resolvedProposalId: String? = null, edit: (Kind) -> Kind) {
        if (closed) return
        val state = state.value
        val index = state.messages.indexOfFirst { it.id == id }
        if (index < 0) return
        val messages = state.messages.toMutableList()
        val message = messages[index]
        val updated = edit(message.kind)
        if (updated == message.kind) return
        messages[index] = message.copy(kind = updated)
        if (resolvedProposalId != null) messages.removeAll { (it.kind as? Kind.Error)?.proposalId == resolvedProposalId }
        publish(state.copy(messages = messages))
    }

    private fun config(): AIConfig {
        if (!isAvailable) throw LifiException(tr("当前构建未包含 Lifi AI"))
        return LifiSettings.configuration(settings, credentials, zone())
            ?: throw LifiException(tr("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key"))
    }

    private fun ensureOpen(expected: Long) {
        if (closed || epoch.get() != expected || !serviceCurrent()) throw CancellationException("Lifi session closed")
    }

    private suspend fun ensureSession(config: AIConfig, expected: Long, forExtraction: Boolean): Connection = createMutex.withLock {
        ensureOpen(expected)
        // Keep private credentials out of fingerprints, diagnostics and the observable state.
        val digest = MessageDigest.getInstance("SHA-256").digest(config.apiKey.toByteArray()).toHexString()
        val identity = listOf(config.baseUrl, config.model, config.timezone, digest)
        connection?.takeIf { it.fingerprint == identity && AiServiceSettings.pendingRotation(settings) == null }?.let { return@withLock it }
        if (connection != null) {
            if (forExtraction && state.value.isRunning) cancel()
            discardPending()
            sessionAllowsRead = false
        }
        // A39 b: never open a session on the conversation that 「新对话」 cleared.
        rotation?.join()
        rotateConversation()
        ensureOpen(expected)
        // Install under the same lock used by close(), even if delivery back to the UI gets cancelled.
        val created = withContext(CoreDispatchers.db) {
            synchronized(lifecycle) {
                ensureOpen(expected)
                connection?.close()
                connection = null
                val session = sessions.create(config, database)
                Connection(session, identity, CoroutineScope(uiContext + SupervisorJob(ui.coroutineContext[Job]))).also {
                    connection = it
                }
            }
        }
        ensureOpen(expected)
        created.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                created.session.events.collect { event ->
                    if (connection === created && !closed && serviceCurrent()) handle(created, event)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (connection === created && !closed && serviceCurrent()) finish(tr("请求失败：%@", LifiErrors.describe(e)))
            }
        }
        created
    }

    fun send(raw: String) = send(raw, forToday = false)
    override fun sendBrief(prompt: String) = send(prompt, forToday = true)

    private fun send(raw: String, forToday: Boolean) {
        refreshService()
        val text = raw.trimSwift()
        if (closed || text.isEmpty() || state.value.isRunning) return
        if (AiServiceSettings.pendingRotation(settings) != null) publish(LifiChatState())
        connection?.memoryRun = null
        discardPending()
        val message = LifiChatMessage(Kind.User(text))
        val prior = state.value
        publish(prior.copy(
            messages = prior.messages + message,
            briefMessageId = if (forToday) message.id else prior.briefMessageId,
            briefDate = if (forToday) clock() else prior.briefDate,
        ))
        val config = try { config() } catch (e: Exception) {
            append(Kind.Error(LifiErrors.describe(e)))
            return
        }
        val expected = epoch.get()
        val token = ++run
        receivedCalls.clear()
        presented.clear()
        toolTargets.clear()
        streamed = false
        finishing = false
        awaitingStart = stoppedLastRun
        stoppedLastRun = false
        publish(state.value.copy(isRunning = true, status = tr("Lifi 正在思考…")))
        val previousCancel = cancellation
        processing = ui.launch {
            try {
                previousCancel?.join()
                if (!active(token)) return@launch
                val current = ensureSession(config, expected, forExtraction = false)
                withContext(Dispatchers.Default) {
                    if (run == token && connection === current && serviceCurrent()) current.session.processInput(text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (active(token)) finish(tr("请求失败：%@", LifiErrors.describe(e)))
            }
        }
    }

    private fun active(token: Long): Boolean = !closed && run == token && state.value.isRunning && serviceCurrent()

    override fun cancel() {
        if (closed || !state.value.isRunning) return
        run++
        stoppedLastRun = true
        awaitingStart = false
        val previous = processing
        val current = connection
        previous?.cancel()
        cancellation = ui.launch {
            try {
                if (current != null) withContext(Dispatchers.Default) { current.session.cancelRun() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The UI has already stopped. */ }
            finally { previous?.join() }
        }
        finish(null)
        append(Kind.Notice(tr("已停止")))
    }

    private fun stopSession() {
        synchronized(lifecycle) {
            epoch.incrementAndGet()
            run++
            connection?.close()
            connection = null
        }
        processing?.cancel()
        processing = null
        cancellation?.cancel()
        cancellation = null
        pending.clear()
        receivedCalls.clear()
        presented.clear()
        toolTargets.clear()
        sessionAllowsRead = false
        awaitingStart = false
        stoppedLastRun = false
    }

    fun reset() {
        if (closed) return
        stopSession()
        // A39 b: like the Harmony bridge (resetLifi), also start a new Core conversation so that earlier turns are not
        // sent to the AI service again. It is saved right away; the next session waits for it and retries a failure.
        rotationPending = true
        val previous = rotation
        rotation = ui.launch {
            previous?.join()
            try { rotateConversation() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* ensureSession retries before the next session is created. */ }
        }
        // The composer owns unsent input. Starting a new conversation only resets the session.
        publish(LifiChatState())
    }

    private suspend fun rotateConversation() {
        val provider = AiServiceSettings.pendingRotation(settings)
        if (!rotationPending && provider == null) return
        withContext(CoreDispatchers.db) {
            database.memory.startNewLifiSession()
            if (provider != null) AiServiceSettings.rotationCompleted(settings, provider)
        }
        rotationPending = false
    }

    override fun close() {
        synchronized(lifecycle) {
            if (closed) return
            closed = true
            epoch.incrementAndGet()
            ui.cancel()
            connection?.close()
            connection = null
        }
    }

    suspend fun extractQuickAdd(text: String, kind: String): String = withContext(uiContext) {
        try {
            refreshService()
            if (AiServiceSettings.pendingRotation(settings) != null && !state.value.isRunning) publish(LifiChatState())
            val expected = epoch.get()
            val current = ensureSession(config(), expected, forExtraction = true)
            val input = LifiSettings.extractionInput(settings, text)
            val request = current.scope.async(Dispatchers.Default) {
                ensureOpen(expected)
                current.session.extractQuickAdd(input, kind)
            }
            try { request.await().also { ensureOpen(expected) } } finally { request.cancel() }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw LifiException(LifiErrors.describe(e)) }
    }

    private fun finish(error: String?) {
        // A34 b: an approval belongs to its run. Once the run is stopped, expires or fails, the card can no longer write.
        discardPending()
        if (error != null) connection?.memoryRun = null
        val messages = state.value.messages
        val ended = if (error == null) messages else messages + LifiChatMessage(Kind.Error(error))
        publish(state.value.copy(messages = ended, isRunning = false, status = null))
    }

    private suspend fun handle(current: Connection, event: CoreEvent) {
        if (event is CoreEvent.OnLifecycle) {
            if (event.stage == "started" && state.value.isRunning) {
                awaitingStart = false
                current.memoryRun = run
            }
            return
        }
        // A commit may arrive after OnFinish. Allow its notice without reopening tools or starting writes.
        if (event is CoreEvent.OnMemoryCommitted) {
            if (current.memoryRun == run) for (memory in event.addedMemories) {
                if (memory.trimSwiftSpaces().isNotEmpty()) append(Kind.Notice(tr("记住了：%@", memory)))
            }
            return
        }
        if (event is CoreEvent.OnError && event.message == "RUN_CANCELLED") return
        if (!state.value.isRunning || (awaitingStart && event !is CoreEvent.OnError)) return
        if (finishing) return
        val token = run
        when (event) {
            is CoreEvent.OnThinking -> if (!settings.boolean(LifiSettings.HIDE_THINKING_KEY, false)) {
                publish(state.value.copy(status = event.message ?: phaseText(event.agentName, event.phase)))
            }
            is CoreEvent.OnTextStream -> {
                streamed = true
                val last = state.value.messages.lastOrNull()
                val assistant = last?.kind as? Kind.Assistant
                if (assistant == null) append(Kind.Assistant(event.chunk))
                else replaceMessage(last.id) { Kind.Assistant(assistant.text + event.chunk) }
            }
            is CoreEvent.OnToolRequest -> {
                val call = event.tool
                // A disallowed tool ends this turn, including any subsequent OnFinish echo.
                if (event.executionMode == CapabilityExecutionMode.Never || call.executionMode == CapabilityExecutionMode.Never) {
                    finish(tr("lifi.policyBlocked"))
                    stopSession()
                    return
                }
                if (!receivedCalls.add(event.id)) return
                val isRead = LifiToolExecutor.isRead(call)
                // Legacy calls may omit the mode. Explicit AskUser always requires an individual decision.
                val canRemember = isRead && event.executionMode != CapabilityExecutionMode.AskUser &&
                    call.executionMode != CapabilityExecutionMode.AskUser
                val allowedRead = canRemember && (sessionAllowsRead || settings.boolean(LifiSettings.AUTO_APPROVE_READ_KEY, false))
                // The pinned Core marks creates AskUser. A75 uses draft cards or the user's explicit silent-add setting.
                if (call is ToolCall.UpdateDeadline || (isRead && !allowedRead)) {
                    val target = if (call is ToolCall.UpdateDeadline) withContext(CoreDispatchers.db) {
                        database.tasks.find(call.taskId)?.takeUnless { it.isDeleted }
                    } else null
                    if (!active(token) || connection !== current) return
                    val approvalId = UUID.randomUUID().toString()
                    pending[approvalId] = Pending(current, token, event.id, call, target, canRemember)
                    val label = target?.let { tr("lifi.deadlineTarget", it.title) + "\n" }.orEmpty()
                    append(Kind.Approval(approvalId, LifiToolExecutor.approvalTitle(call),
                        label + LifiToolExecutor.approvalDetail(call, canRemember), isRead, toolId = event.id, canRemember = canRemember))
                    publish(state.value.copy(status = tr("等待你的确认")))
                } else {
                    val work = execute(current, token, event.id, call)
                    // Core can emit the final summary immediately. Process drafts in event order.
                    if (call is ToolCall.CreateTask || call is ToolCall.CreateHabit) work.join()
                }
            }
            is CoreEvent.OnFinish -> {
                finishing = true
                if (!streamed) event.result.chatResponse?.trimSwift()?.takeIf(String::isNotEmpty)?.let { append(Kind.Assistant(it)) }
                current.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    presentFinish(event.result, token)
                    if (active(token)) finish(null)
                }
            }
            is CoreEvent.OnError -> finish(event.message)
            is CoreEvent.OnLifecycle, is CoreEvent.OnMemoryCommitted -> Unit
        }
    }

    private fun discardPending() {
        if (pending.isEmpty()) return
        val ids = pending.keys.toSet()
        pending.clear()
        publish(state.value.copy(messages = state.value.messages.map { message ->
            val kind = message.kind
            if (kind is Kind.Approval && kind.resolved == null && kind.callId in ids) {
                message.copy(kind = kind.copy(resolved = tr("已停止")))
            } else message
        }))
    }

    override fun resolve(id: String, answer: LifiApproval) {
        refreshService()
        val record = pending[id] ?: return
        if (!active(record.run) || finishing || connection !== record.connection) return
        if (!record.canRemember && (answer == LifiApproval.SESSION || answer == LifiApproval.ALWAYS)) return
        val resolved = when (answer) {
            LifiApproval.ONCE -> tr("已允许一次")
            LifiApproval.SESSION -> {
                sessionAllowsRead = true
                tr("已允许（本次会话）")
            }
            LifiApproval.ALWAYS -> {
                try { settings.putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true) }
                catch (e: Exception) { append(Kind.Error(tr("请求失败：%@", LifiErrors.describe(e)))); return }
                tr("已永久允许读取")
            }
            LifiApproval.DENY -> tr("已拒绝")
        }
        pending.remove(id)
        val message = state.value.messages.lastOrNull { (it.kind as? Kind.Approval)?.let { approval -> approval.callId == id && approval.resolved == null } == true }
        if (message != null) replaceMessage(message.id) { (it as Kind.Approval).copy(resolved = resolved) }
        if (state.value.isRunning) publish(state.value.copy(status = tr("Lifi 正在思考…")))
        if (answer == LifiApproval.DENY) submit(record.connection, record.run, record.toolId, LifiToolExecutor.denied(record.call))
        else {
            val approval = if (record.call is ToolCall.UpdateDeadline) LifiToolExecutor.DeadlineApproval(record.task) {
                connection === record.connection && active(record.run)
            } else null
            execute(record.connection, record.run, record.toolId, record.call, approvalMessage = message?.id, approval = approval)
        }
    }

    private fun execute(
        current: Connection, token: Long, id: String, call: ToolCall,
        approvalMessage: String? = null, approval: LifiToolExecutor.DeadlineApproval? = null,
    ): Job {
        val deliveryRun = run
        return current.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = try { tools.execute(call, clock(), zone(), approval) }
            catch (_: LifiToolExecutor.ApprovalExpired) {
                if (active(token) && connection === current) {
                    if (approvalMessage != null) replaceMessage(approvalMessage) { (it as Kind.Approval).copy(resolved = tr("已停止")) }
                    finish(tr("lifi.deadlineChanged"))
                    stopSession()
                }
                return@launch
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { LifiToolExecutor.failure(call, "TOOL_EXECUTION_FAILED", LifiErrors.describe(e)) }
            if (closed || connection !== current || !serviceCurrent() || run != deliveryRun || (!active(token) && approvalMessage == null)) return@launch
            if (!LifiToolExecutor.isRead(call) || !settings.boolean(LifiSettings.HIDE_THINKING_KEY, false)) append(Kind.Notice(result.message))
            if (result.isDraft) presentToolDraft(call, token)
            if (active(token)) submit(current, token, id, result)
        }
    }

    private fun submit(current: Connection, token: Long, id: String, result: LifiToolExecutor.Result) {
        current.scope.launch {
            try {
                withContext(Dispatchers.Default) {
                    if (connection === current && run == token && serviceCurrent()) current.session.submitToolResult(id, result.tool, result.payload.toString())
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (active(token)) finish(tr("工具结果回传失败：%@", LifiErrors.describe(e))) }
        }
    }

    /** L1: as on iOS (AIFunctionView approveAndRunTool), a draft from a create_task / create_habit call is shown right away. */
    private suspend fun presentToolDraft(call: ToolCall, token: Long) {
        if (!active(token)) return
        val zone = zone()
        when (call) {
            is ToolCall.CreateTask -> {
                val draft = LifiDrafts.task(call, zone).takeIf { it.isValid } ?: return
                present(listOf(draft), emptyList(), token)
            }
            is ToolCall.CreateHabit -> {
                val draft = LifiDrafts.habit(call, clock().atZone(zone).toLocalDate()).takeIf { it.validationError == null } ?: return
                present(emptyList(), listOf(draft), token)
            }
            else -> Unit
        }
    }

    private suspend fun presentFinish(result: MixedResult, token: Long) {
        val zone = zone()
        val today = clock().atZone(zone).toLocalDate()
        present(result.tasks.map { LifiDrafts.task(it, zone) }, result.habits.map { LifiDrafts.habit(it, today) },
            token, fromSummary = true)
    }

    private suspend fun present(tasks: List<TaskDraft>, habits: List<HabitDraft>, token: Long, fromSummary: Boolean = false) {
        val silent = settings.boolean(LifiSettings.SILENT_ADD_KEY, false)
        val items = tasks.filter { draft ->
            if (!draft.isValid) return@filter false
            val target = LifiDrafts.target(draft)
            if (!fromSummary) toolTargets += target
            // A summary may omit the tool note. A changed note is kept as a manual choice.
            if (fromSummary && target in toolTargets && draft.note.trimSwift().isEmpty()) return@filter false
            presented.add(LifiDrafts.key(draft))
        }.map(::TaskProposal)
        if (items.isNotEmpty()) {
            val id = append(Kind.Tasks(items))
            if (silent) {
                val reserved = items.filter { (!fromSummary || LifiDrafts.target(it.draft) !in toolTargets) && reserve(it.id) }
                var added = 0
                try {
                    for (item in reserved) {
                        if (!active(token)) break
                        if (changeTask(id, item)) added++
                    }
                } finally { reserved.forEach { release(it.id) } }
                if (active(token) && reserved.isNotEmpty()) append(Kind.Notice(tr("已静默添加 %lld 条任务，若有误可以撤回", added)))
            }
        }
        if (!active(token)) return
        val newHabits = habits.filter { it.validationError == null && presented.add(LifiDrafts.key(it)) }.map(::HabitProposal)
        if (newHabits.isNotEmpty()) {
            val id = append(Kind.Habits(newHabits))
            if (silent) {
                val reserved = newHabits.filter { reserve(it.id) }
                try {
                    for (item in reserved) {
                        if (!active(token)) break
                        changeHabit(id, item)
                    }
                } finally { reserved.forEach { release(it.id) } }
            }
        }
    }

    private fun reserve(id: String): Boolean {
        if (closed || id in state.value.busyProposals) return false
        publish(state.value.copy(busyProposals = state.value.busyProposals + id))
        return true
    }

    private fun release(id: String) {
        if (!closed && id in state.value.busyProposals) publish(state.value.copy(busyProposals = state.value.busyProposals - id))
    }

    private fun tasks(messageId: String): List<TaskProposal> =
        (state.value.messages.firstOrNull { it.id == messageId }?.kind as? Kind.Tasks)?.items.orEmpty()

    /** A dismissed conversation cannot authorize a delayed deletion. */
    internal fun permitsTimerDeletion(conflict: TimerConflict): Boolean {
        val creation = conflict.creation ?: return true
        if (closed || !conflict.delete || conflict.targetId != creation.uid || conflict.isHabit != creation.isHabit) return false
        return state.value.messages.any { message ->
            when (val card = message.kind) {
                is Kind.Tasks -> card.items.any { it.creation === creation }
                is Kind.Habits -> card.items.any { it.creation === creation }
                else -> false
            }
        }
    }

    /** Capture the exact proposal before Core resolves the conflict. A reset or a new saved UID invalidates it. */
    internal fun timerDeletionCallback(conflict: TimerConflict): () -> Unit {
        if (!conflict.delete) return {}
        for (message in state.value.messages) {
            val card = message.kind
            when {
                !conflict.isHabit && card is Kind.Tasks -> {
                    val item = card.items.firstOrNull { it.addedUid == conflict.targetId } ?: continue
                    return { updateTaskProposal(message.id, item, null) }
                }
                conflict.isHabit && card is Kind.Habits -> {
                    val item = card.items.firstOrNull { it.addedUid == conflict.targetId } ?: continue
                    return { updateHabitProposal(message.id, item, null) }
                }
            }
        }
        return {}
    }

    private fun updateTaskProposal(messageId: String, item: TaskProposal, creation: ProposalCreation?) {
        replaceMessage(messageId, item.id) { kind ->
            if (kind !is Kind.Tasks) return@replaceMessage kind
            Kind.Tasks(kind.items.map { if (it == item) it.copy(addedUid = creation?.uid, creation = creation) else it })
        }
    }

    private fun updateHabitProposal(messageId: String, item: HabitProposal, creation: ProposalCreation?) {
        replaceMessage(messageId, item.id) { kind ->
            if (kind !is Kind.Habits) return@replaceMessage kind
            Kind.Habits(kind.items.map { if (it == item) it.copy(addedUid = creation?.uid, creation = creation) else it })
        }
    }

    fun toggleTask(messageId: String, proposalId: String) {
        val item = tasks(messageId).firstOrNull { it.id == proposalId } ?: return
        if (reserve(item.id)) ui.launch { changeTask(messageId, item) }
    }

    fun addAllTasks(messageId: String) {
        val items = tasks(messageId).filter { it.addedUid == null && reserve(it.id) }
        if (items.isEmpty()) return
        val expected = epoch.get()
        ui.launch {
            try {
                for (item in items) {
                    if (epoch.get() != expected) break
                    changeTask(messageId, item)
                }
            } finally { items.forEach { release(it.id) } }
        }
    }

    private suspend fun changeTask(messageId: String, item: TaskProposal): Boolean {
        try {
            if (item.id !in state.value.busyProposals) return false
            val creation = if (item.addedUid == null) {
                taskCommands.createProposal(item.draft, core)
            } else {
                val original = item.creation?.takeIf { it.uid == item.addedUid }
                    ?: throw LifiException(tr("lifi.undoTaskChanged"))
                if (taskCommands.undoProposal(original)) null else original
            }
            updateTaskProposal(messageId, item, creation)
            return creation != null
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { proposalError(messageId, item.id, e); return false }
        finally { release(item.id) }
    }

    fun toggleHabit(messageId: String, proposalId: String) {
        val card = state.value.messages.firstOrNull { it.id == messageId }?.kind as? Kind.Habits ?: return
        val item = card.items.firstOrNull { it.id == proposalId } ?: return
        if (reserve(item.id)) ui.launch { changeHabit(messageId, item) }
    }

    private suspend fun changeHabit(messageId: String, item: HabitProposal) {
        try {
            if (item.id !in state.value.busyProposals) return
            val creation = if (item.addedUid == null) {
                habitCommands.createProposal(item.draft, core)
            } else {
                val original = item.creation?.takeIf { it.uid == item.addedUid }
                    ?: throw LifiException(tr("lifi.undoHabitChanged"))
                if (habitCommands.undoProposal(original)) null else original
            }
            updateHabitProposal(messageId, item, creation)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { proposalError(messageId, item.id, e) }
        finally { release(item.id) }
    }

    private fun proposalError(messageId: String, proposalId: String, e: Exception) {
        if (closed) return
        val state = state.value
        val messages = state.messages.toMutableList()
        val card = messages.indexOfFirst { it.id == messageId }
        if (card < 0) return
        val reason = if (e is LifiException) e.text else tr("保存失败：%@", LifiErrors.describe(e))
        val error = Kind.Error(reason, proposalId)
        val previous = messages.indexOfFirst { (it.kind as? Kind.Error)?.proposalId == proposalId }
        if (previous < 0) messages.add(card + 1, LifiChatMessage(error))
        else messages[previous] = messages[previous].copy(kind = error)
        publish(state.copy(messages = messages))
    }

    companion object {
        internal fun phaseText(agent: String, phase: String): String = when (phase.lowercase()) {
            "deciding", "thinking" -> tr("%@ 正在思考…", agent)
            "tool", "waiting_tool", "awaiting_tool" -> tr("%@ 正在等待工具结果…", agent)
            "responding", "streaming" -> tr("%@ 正在组织回复…", agent)
            else -> tr("%@ 正在处理（%@）…", agent, phase)
        }
    }
}


/** Both windows read the same atomic snapshot, including synchronously inside a StateFlow collector. */
@OptIn(kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi::class)
private class ChatProperty<T>(
    private val chat: StateFlow<LifiChatState>,
    private val read: (LifiChatState) -> T,
) : StateFlow<T> {
    override val value: T get() = read(chat.value)
    override val replayCache: List<T> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        chat.map(read).distinctUntilChanged().collect(collector)
        error("Chat state flow completed")
    }
}
