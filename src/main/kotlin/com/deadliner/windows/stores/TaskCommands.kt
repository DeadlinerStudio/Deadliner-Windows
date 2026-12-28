package com.deadliner.windows.stores

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.db.repository.TaskActionResult
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskActionOutcome
import com.deadliner.domain.task.TaskDeadlineDelay
import com.deadliner.domain.task.TaskDeadlineOutcome
import com.deadliner.domain.task.TaskDeadlineUnit
import com.deadliner.domain.task.TaskState
import com.deadliner.domain.task.TaskStateMachine
import com.deadliner.domain.task.TaskSubtask
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.share.ShareClipboard
import com.deadliner.windows.share.TaskShareLink
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * 任务的写入命令（Mac `Stores/TaskCommands.swift`）。所有规则都由 Core 决定：
 * 状态转换走 `TaskRepository.applyAction`（内部是 TaskStateMachine），保存走 `create` / `update`（子任务随任务一起写入），
 * 删除走软删除。三方合并保存与子任务合并是 Mac 的 Swift 逻辑，Core 没有（core-api §1.13）。
 *
 * 线程：Core 调用都在 [db]（串行线程）上执行；[didChange]、[onTimerConflict]、[onCompleted] 在返回调用方之后调用，
 * 所以调用方要在 Main 协程里（界面 `rememberCoroutineScope().launch`）。失败抛 [TaskCommandException]；
 * Core 自己的异常（例如数据库错误）原样抛出，界面统一接住显示「操作失败」。
 */
class TaskCommands(
    private val database: DeadlinerDatabase,
    private val db: CoroutineDispatcher = CoreDispatchers.db,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** PBKDF2 等纯计算（分享链接编码）。 */
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    /** 写剪贴板（测试换成替身）。 */
    private val copyToClipboard: (String) -> Unit = ShareClipboard::copy,
    /** 应用传入拥有当前 Core driver 的容器，避免在读回与保存之间被同步线程插入写入。 */
    private val writeScope: DesktopCoreContainer? = null,
    private val didChange: () -> Unit,
) {
    init {
        require(writeScope == null || writeScope.database === database)
    }

    /** 任务正在专注计时时由界面接手（确认后先结束计时再执行）；没有设置时报「这个任务正在专注计时…」。 */
    var onTimerConflict: ((TimerConflict) -> Unit)? = null

    /** 进行中的任务被勾选完成后调用（撤销条 + 完成动画），带标题，撤销条不必再读库。取消完成、放弃等不调用。 */
    var onCompleted: ((uid: String, title: String) -> Unit)? = null

    /** 本机刚复制的分享链接：自动识别剪贴板时跳过，不把自己分享出去的任务再导入一次（Mac `TaskShareLink.lastCopied`）。 */
    @Volatile
    var lastCopiedShareLink: String? = null
        private set

    private fun now(): String = CoreTimestamps.instant(clock())

    /** 读取一条任务为草稿，供编辑器使用；不存在或已删除为 null（TaskCommands.swift:86-105）。 */
    suspend fun draft(uid: String): TaskDraft? = withContext(db) { draftNow(uid) }

    /** 读取一条未删除的任务（任务页列表中没有时使用，例如已归档）。 */
    suspend fun item(uid: String): TaskItem? = withContext(db) {
        database.tasks.find(uid)?.takeUnless { it.isDeleted }?.let { TaskItem.from(it, zone()) }
    }

    /** 数据库里的当前状态（不看删除标记，同 Mac 撤销完成时的 `find(uid)?.state`）。 */
    suspend fun currentState(uid: String): TaskState? = withContext(db) { database.tasks.find(uid)?.state }

    /** 新建或保存任务，返回任务 uid（TaskCommands.swift:114-153；业务规则 §9）。 */
    suspend fun save(draft: TaskDraft): String {
        if (!draft.isValid) throw TaskCommandException(TaskCommandError.EMPTY_TITLE)
        val uid = withContext(db) {
            if (writeScope == null || draft.id == null) saveNow(draft) else writeScope.transaction { saveNow(draft) }
        }
        didChange()
        return uid
    }

    /** 勾选完成 / 取消完成（MARK_COMPLETE 在两者之间切换）。只有 进行中 → 已完成 时调 [onCompleted]（TaskCommands.swift:156-160）。 */
    suspend fun toggleComplete(uid: String) = complete(uid, activeOnly = false)

    /** 通知的「完成」是单向命令，延迟或重复点击不能把已完成任务又切回进行中。 */
    suspend fun completeIfActive(uid: String) = complete(uid, activeOnly = true)

    private suspend fun complete(uid: String, activeOnly: Boolean) {
        var wasActive = false
        val result = apply(TaskAction.MARK_COMPLETE, uid) {
            val task = database.tasks.find(uid)
            wasActive = task != null && !task.isDeleted && task.state == TaskState.ACTIVE
            !activeOnly || wasActive
        } ?: return
        val task = result.task
        if (wasActive && task != null && task.state == TaskState.COMPLETED) onCompleted?.invoke(uid, task.title)
    }

    /** 放弃 / 取消放弃（MARK_GIVE_UP 在两者之间切换）。 */
    suspend fun toggleGiveUp(uid: String) {
        apply(TaskAction.MARK_GIVE_UP, uid)
    }

    suspend fun archive(uid: String) {
        apply(TaskAction.MARK_ARCHIVE, uid)
    }

    suspend fun unarchive(uid: String) {
        apply(TaskAction.UNARCHIVE, uid)
    }

    /**
     * 自动归档：把完成超过 [days] 天的任务一次归档，最后只通知一次刷新；返回归档的数量（TaskCommands.swift:171-180）。
     * 判断用 [now]，写入的操作时间取 [clock]（Mac 用 `CoreClock.now()`，即真实的当前时间）。不报错：没归档成功的跳过。
     */
    suspend fun archiveExpired(days: Int, now: Instant = clock()): Int {
        val archived = withContext(db) {
            val tasks = database.tasks.list().filter { !it.isDeleted }.map { TaskItem.from(it, zone()) }
            AutoArchive.due(tasks, days, now).count { uid ->
                database.tasks.applyAction(uid, TaskAction.MARK_ARCHIVE, now()).outcome == TaskActionOutcome.APPLIED
            }
        }
        if (archived > 0) didChange()
        return archived
    }

    /** 延期：Core 规定 1～168 小时或 1～7 天，不合法时不调 Core（TaskCommands.swift:183-193；业务规则 §12）。 */
    suspend fun postpone(uid: String, amount: Int, inHours: Boolean) {
        val delay = TaskDeadlineDelay(amount, if (inHours) TaskDeadlineUnit.HOURS else TaskDeadlineUnit.DAYS)
        if (!delay.isValid) throw TaskCommandException(TaskCommandError.INVALID_TRANSITION)
        val outcome = withContext(db) { database.tasks.postpone(uid, delay, now()).outcome }
        when (outcome) {
            TaskDeadlineOutcome.APPLIED -> didChange()
            TaskDeadlineOutcome.NOT_FOUND -> throw TaskCommandException(TaskCommandError.NOT_FOUND)
            TaskDeadlineOutcome.INVALID_DEADLINE -> throw TaskCommandException(TaskCommandError.NO_DEADLINE)
            else -> throw TaskCommandException(TaskCommandError.INVALID_TRANSITION)
        }
    }

    /** 标星：读最新草稿 → 改星标 → 按三方合并保存（TaskCommands.swift:195-199）。 */
    suspend fun setStarred(uid: String, starred: Boolean) {
        withContext(db) {
            val draft = draftNow(uid) ?: throw TaskCommandException(TaskCommandError.NOT_FOUND)
            saveNow(draft.copy(isStarred = starred))
        }
        didChange()
    }

    /**
     * 生成任务的分享链接（与安卓相同的格式）并复制到剪贴板，返回链接（TaskShareLink.swift:203-209）。
     * 草稿在 [db] 上读，PBKDF2 在 [compute] 上算，剪贴板在调用方线程写。
     */
    suspend fun copyShareLink(uid: String, format: TaskShareLink.Format = TaskShareLink.Format.V1): String {
        val draft = draft(uid) ?: throw TaskCommandException(TaskCommandError.NOT_FOUND)
        val now = clock()
        val zone = zone()
        val link = withContext(compute) { TaskShareLink.encode(draft, now, zone, format) }
        copyToClipboard(link)
        lastCopiedShareLink = link
        return link
    }

    /** 软删除任务和它的子任务；正在计时的任务交给界面确认（TaskCommands.swift:211-216）。 */
    suspend fun delete(uid: String) {
        val (result, title) = withContext(db) {
            val result = database.tasks.delete(uid, now())
            result to timerTitle(result, uid)
        }
        if (handledTimerConflict(result, title, uid, action = null, delete = true)) return
        check(result.outcome)
        didChange()
    }

    /**
     * 返回 Core 结果；正在计时、交给界面确认时为 null（TaskCommands.swift:227-233）。
     * [allowed] 与动作在同一次 db 调度里执行，避免通知按钮二次点击误撤销。
     */
    private suspend fun apply(action: TaskAction, uid: String, allowed: () -> Boolean = { true }): TaskActionResult? {
        val (result, title) = withContext(db) {
            if (!allowed()) return@withContext null
            val result = database.tasks.applyAction(uid, action, now())
            result to timerTitle(result, uid)
        } ?: return null
        if (handledTimerConflict(result, title, uid, action, delete = false)) return null
        check(result.outcome)
        didChange()
        return result
    }

    /** 计时冲突时对话框显示的标题（Mac 在冲突时再 `find` 一次）；其他结果不读库。 */
    private fun timerTitle(result: TaskActionResult, uid: String): String =
        if (result.outcome == TaskActionOutcome.TIMER_REQUIRES_RESOLUTION) database.tasks.find(uid)?.title.orEmpty() else ""

    private fun handledTimerConflict(
        result: TaskActionResult, title: String, uid: String, action: TaskAction?, delete: Boolean, creation: ProposalCreation? = null,
    ): Boolean {
        if (result.outcome != TaskActionOutcome.TIMER_REQUIRES_RESOLUTION) return false
        val handler = onTimerConflict ?: return false
        handler(TimerConflict(targetId = uid, title = title, isHabit = false, action = action, delete = delete, creation = creation))
        return true
    }

    // MARK: - 在 db 线程上执行的部分

    private fun draftNow(uid: String): TaskDraft? {
        val task = database.tasks.find(uid)?.takeUnless { it.isDeleted } ?: return null
        val zone = zone()
        val draft = TaskDraft(
            id = task.uid,
            title = task.title,
            note = task.note,
            startAt = CoreDates.parseLocal(task.startAt, zone)?.toInstant(),
            dueAt = CoreDates.parseLocal(task.dueAt, zone)?.toInstant(),
            categoryId = task.categoryUid,
            isStarred = task.isStarred,
            subtasks = task.subtasks.filter { !it.isDeleted }.sortedBy { it.sortOrder }
                .map { TaskDraft.Subtask(it.uid, it.content, it.isCompleted) },
            isActive = task.state == TaskState.ACTIVE,
        )
        return draft.copy(
            baseline = TaskDraft.Baseline(draft.title, draft.note, draft.startAt, draft.dueAt, draft.categoryId, draft.isStarred, draft.subtasks),
        )
    }

    /** Lifi 的新建卡必须在同一次事务内取得最终落库记录，防止把后来的外部修改误当成原始版本。 */
    internal suspend fun createProposal(draft: TaskDraft, core: DesktopCoreContainer): ProposalCreation {
        require(draft.id == null && database === core.database)
        if (!draft.isValid) throw TaskCommandException(TaskCommandError.EMPTY_TITLE)
        val creation = withContext(db) {
            core.transaction {
                val uid = saveNow(draft)
                ProposalCreation(core, checkNotNull(database.tasks.find(uid)))
            }
        }
        didChange()
        return creation
    }

    /** true 表示已撤回或已在别处删除。等待计时确认时保留撤回卡片和原始快照。 */
    internal suspend fun undoProposal(creation: ProposalCreation): Boolean {
        require(!creation.isHabit)
        val uid = creation.uid
        val (result, title) = withContext(db) {
            creation.withdraw {
                val result = database.tasks.delete(uid, now())
                result to timerTitle(result, uid)
            }
        } ?: return true
        if (handledTimerConflict(result, title, uid, action = null, delete = true, creation = creation)) return false
        check(result.outcome)
        didChange()
        return true
    }

    private fun saveNow(draft: TaskDraft): String {
        if (!draft.isValid) throw TaskCommandException(TaskCommandError.EMPTY_TITLE)
        val now = now()
        val zone = zone()
        val title = draft.title.trimSwift()
        val uid = draft.id
        if (uid != null) {
            val existing = database.tasks.find(uid)?.takeUnless { it.isDeleted }
                ?: throw TaskCommandException(TaskCommandError.NOT_FOUND)
            // 三方合并：用户没改的字段沿用数据库里的当前值（可能刚经同步更新），改过的字段用草稿。
            val base = draft.baseline
            fun <T> changed(mine: T, original: T?): Boolean = base == null || mine != original
            val updated = existing.copy(
                existing.uid,
                if (changed(draft.title, base?.title)) title else existing.title,
                if (changed(draft.note, base?.note)) draft.note else existing.note,
                if (changed(draft.startAt, base?.startAt)) CoreTimestamps.local(draft.startAt, zone) else existing.startAt,
                if (changed(draft.dueAt, base?.dueAt)) CoreTimestamps.local(draft.dueAt, zone) else existing.dueAt,
                existing.state,
                existing.completedAt,
                if (changed(draft.categoryId, base?.categoryId)) draft.categoryId else existing.categoryUid,
                if (changed(draft.isStarred, base?.isStarred)) draft.isStarred else existing.isStarred,
                existing.calendarEventId,
                existing.createdAt,
                now,
                false,
                mergedSubtasks(existing.subtasks, draft.subtasks, base?.subtasks, uid, now),
            )
            check(database.tasks.update(updated).outcome)
            return uid
        }
        val newUid = PlatformIdentity.newId()
        database.tasks.create(
            Task(
                newUid, title, draft.note, CoreTimestamps.local(draft.startAt, zone), CoreTimestamps.local(draft.dueAt, zone),
                TaskState.ACTIVE, null, draft.categoryId, draft.isStarred, null, now, now, false,
                mergedSubtasks(emptyList(), draft.subtasks, null, newUid, now),
            ),
        )
        return newUid
    }

    companion object {
        /** Core 的状态机是否允许这个操作（能转换且不是 no-op；用于决定菜单项是否可用，TaskCommands.swift:219-223）。 */
        fun canApply(action: TaskAction, state: TaskState): Boolean =
            TaskStateMachine.apply(state, action) != null && !TaskStateMachine.isNoOp(state, action)

        /** 操作结果映射（业务规则 §11）：APPLIED / NO_OP 成功，其余抛对应错误。 */
        internal fun check(outcome: TaskActionOutcome) {
            when (outcome) {
                TaskActionOutcome.APPLIED, TaskActionOutcome.NO_OP -> Unit
                TaskActionOutcome.NOT_FOUND -> throw TaskCommandException(TaskCommandError.NOT_FOUND)
                TaskActionOutcome.TIMER_REQUIRES_RESOLUTION -> throw TaskCommandException(TaskCommandError.FOCUS_TIMER_RUNNING)
                else -> throw TaskCommandException(TaskCommandError.INVALID_TRANSITION)
            }
        }

        /**
         * 草稿中的子任务与数据库里的子任务合并（TaskCommands.swift 的 mergedSubtasks、业务规则 §10）。
         *
         * 有 [baseline]（打开编辑时的子任务）时按三方合并：
         * - 用户删掉的（打开时有、草稿里没有）才写删除标记。草稿的标识顺序不变时保留异端插入位置和排序；
         * - 本机增删或重新排序时以草稿为准，异端新增的排在后面。文字与勾选分别合并，未修改的字段沿用当前值；
         * - 别处删掉、而用户没改过的，保持删除。
         * 没有 [baseline] 时以草稿为准（草稿里没有的都写删除标记）。顺序以草稿为准，sortOrder 依次编号；
         * 内容去首尾空白后为空的草稿项丢弃（库里内容是纯空白的子任务因此会在任何一次保存时写成删除标记，同 Mac）。
         * Core 的 `update` 只写列出的子任务、不会删没列出的，所以删除必须显式写墓碑（core-api §1.4）。
         */
        internal fun mergedSubtasks(
            existing: List<TaskSubtask>,
            draft: List<TaskDraft.Subtask>,
            baseline: List<TaskDraft.Subtask>?,
            taskUid: String,
            now: String,
        ): List<TaskSubtask> {
            val byId = LinkedHashMap<String, TaskSubtask>().apply { existing.forEach { putIfAbsent(it.uid, it) } }
            val original = baseline?.let { list -> LinkedHashMap<String, TaskDraft.Subtask>().apply { list.forEach { putIfAbsent(it.id, it) } } }
            val result = ArrayList<TaskSubtask>()
            var order = 0
            fun append(uid: String, content: String, isCompleted: Boolean, createdAt: String, old: TaskSubtask?) {
                val changed = old == null ||
                    old.content != content || old.isCompleted != isCompleted || old.sortOrder != order || old.isDeleted
                result += TaskSubtask(uid, taskUid, content, isCompleted, order, createdAt, if (changed) now else old!!.updatedAt, false)
                order += 1
            }
            val current = existing.sortedBy { it.sortOrder }
            val items = if (baseline != null && baseline.map { it.id } == draft.map { it.id }) {
                // 本机只编辑了字段。按数据库中的位置合并，保留期间发生的插入和重排。
                val mine = HashMap<String, TaskDraft.Subtask>()
                draft.forEach { mine.putIfAbsent(it.id, it) }
                current.mapNotNull { old ->
                    mine[old.uid] ?: if (old.isDeleted) null else TaskDraft.Subtask(old.uid, old.content, old.isCompleted)
                } + draft.filter { it.id !in byId }
            } else {
                draft
            }
            val seen = HashSet<String>()
            for (item in items) {
                if (!seen.add(item.id)) continue
                val content = item.content.trimSwift()
                if (content.isEmpty()) continue
                val old = byId[item.id]
                val initial = original?.get(item.id)
                val live = old?.takeUnless { it.isDeleted }
                if (initial == item && live == null) continue
                val text = if (live != null && initial?.content == item.content) live.content else content
                val done = if (live != null && initial?.isCompleted == item.isCompleted) live.isCompleted else item.isCompleted
                append(item.id, text, done, old?.createdAt ?: now, old)
            }
            val kept = result.mapTo(HashSet()) { it.uid }
            for (old in current) {
                if (old.isDeleted || old.uid in kept) continue
                val addedElsewhere = original != null && original[old.uid] == null
                if (addedElsewhere) {
                    append(old.uid, old.content, old.isCompleted, old.createdAt, old)
                } else {
                    result += TaskSubtask(old.uid, taskUid, old.content, old.isCompleted, old.sortOrder, old.createdAt, now, true)
                }
            }
            return result
        }
    }
}
