package com.deadliner.windows.stores

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.domain.habit.HabitActionOutcome
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitStatusAction
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskStateMachine
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.TextQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * 归档页的数据（Mac `Stores/ArchiveStore.swift`）：「最近 30 天」内归档的任务、已归档的习惯、分类字典和搜索词；任务页搜索时也用它数
 * 匹配的归档任务（业务规则 §18）。恢复、删除习惯后在返回调用方之后调 [didChange]（调用方要在 Main 协程里，同 [TaskCommands]）。
 */
class ArchiveStore(
    private val core: DesktopCoreContainer,
    private val db: CoroutineDispatcher = CoreDispatchers.db,
    private val clock: () -> Instant = Instant::now,
    // 08：Mac ArchiveStore.swift:39-44（AppModel 传 refreshAll）
    private val didChange: () -> Unit = {},
) : AutoCloseable {
    private val database = core.database
    private val worker = CoroutineScope(db + SupervisorJob())
    private val _tasks = MutableStateFlow<List<TaskItem>>(emptyList())

    /** 最近 [VISIBLE_DAYS] 天内归档的任务，最近修改的在前。 */
    val tasks: StateFlow<List<TaskItem>> = _tasks.asStateFlow()

    // region 08：已归档的习惯、分类、恢复与删除（归档页）

    /** 一个已归档的习惯（Mac ArchiveStore.swift:9-14）。 */
    data class ArchivedHabit(val id: String, val name: String, val colorHex: String?, val categoryId: String?)

    private val _habits = MutableStateFlow<List<ArchivedHabit>>(emptyList())
    private val _categories = MutableStateFlow<Map<String, CategoryItem>>(emptyMap())
    private val _loaded = MutableStateFlow(false)

    /** 已归档的习惯（没有 30 天限制），保持 Core 的顺序。 */
    val habits: StateFlow<List<ArchivedHabit>> = _habits.asStateFlow()

    /** 未删除的分类，按 id。 */
    val categories: StateFlow<Map<String, CategoryItem>> = _categories.asStateFlow()

    /** 第一次读完之前为 false，归档页据此不显示空状态（gaps N2）。要在 [habits]、[categories]、[tasks] 都换好之后才变（gaps G3）。 */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** 删除习惯时 Core 因本机还不知道的专注拒绝时调用，同 [HabitCommands.onFocusUnresolved]（AppModel 接到 `focusTimer.reconcile`）。 */
    var onFocusUnresolved: (() -> Unit)? = null

    /** 按 [searchText] 过滤后的习惯：去空白后为空 → 全部，否则名称包含它（不区分大小写）。 */
    fun visibleHabits(all: List<ArchivedHabit> = habits.value): List<ArchivedHabit> {
        val query = searchText.trimSwift()
        if (query.isEmpty()) return all
        val search = TextQuery(query)
        return all.filter { search.matches(it.name) }
    }

    /** 恢复成进行中；已经是进行中的也算成功，其他结果抛 `TaskCommandError.INVALID_TRANSITION`（Mac :67-71）。 */
    suspend fun restoreHabit(id: String) = withContext(NonCancellable) {
        withContext(db) {
            // 归档列表可能已过期。Core 允许改写已软删除习惯的状态，故取写锁后再检查。
            core.transaction {
                if (database.habits.find(id)?.isDeleted != false)
                    throw TaskCommandException(TaskCommandError.INVALID_TRANSITION)
                val outcome = database.habits.applyStatusAction(id, HabitStatusAction.RESTORE, CoreTimestamps.instant(clock())).outcome
                if (outcome != HabitActionOutcome.APPLIED && outcome != HabitActionOutcome.NO_OP)
                    throw TaskCommandException(TaskCommandError.INVALID_TRANSITION)
            }
        }
        didChange()
    }

    /**
     * 删除习惯和它的打卡记录（Mac :73-76）。正在专注计时时 Core 拒绝，用 [habitFocusGuard] 换成「请先结束正在进行的专注」
     * （C8；不走计时冲突框）并调 [onFocusUnresolved]。
     */
    suspend fun deleteHabit(id: String) = withContext(NonCancellable) {
        habitFocusGuard(onUnresolved = { onFocusUnresolved?.invoke() }) {
            withContext(db) {
                core.transaction {
                    // 重复删除不重写删除时间。确认期间已被恢复的习惯和打卡记录必须保留。
                    val habit = database.habits.find(id)?.takeUnless { it.isDeleted } ?: return@transaction
                    if (habit.status != HabitStatus.ARCHIVED)
                        throw TaskCommandException(TaskCommandError.INVALID_TRANSITION)
                    database.habits.delete(id, CoreTimestamps.instant(clock()))
                }
            }
        }
        didChange()
    }

    // endregion 08

    /** 归档页的搜索框（任务页点「归档中还有 N 个匹配的任务」时带过来）。 */
    var searchText by mutableStateOf("")

    /** 按 [searchText] 过滤后的归档任务。 */
    fun visibleTasks(all: List<TaskItem> = tasks.value): List<TaskItem> {
        val search = TextQuery(searchText.trimSwift())
        return all.filter { matches(it, search) }
    }

    /** 任务页搜索时归档中匹配的任务数：查询去空白后为空 → 0（ArchiveStore.swift:29-31）。 */
    fun taskMatchCount(query: String): Int = matchCount(tasks.value, query)

    /** 在内部 scope 上重读（`refreshAll` / 切到归档页时用，不等待）。 */
    fun refresh(now: Instant = clock()) {
        worker.launch {
            try {
                read(now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][archive] read failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** 重读并等待完成。 */
    suspend fun reload(now: Instant = clock()) {
        withContext(db) { read(now) }
    }

    override fun close() = worker.cancel()

    private fun read(now: Instant) {
        val categories = CategoryItem.dictionary(database.categories.list())
        val tasks = archived(database.tasks.list(), now)
        val habits = database.habits.list().filter { !it.isDeleted && it.status == HabitStatus.ARCHIVED }.map {
            ArchivedHabit(it.uid, it.name, it.color?.let(HabitItem::hex), it.categoryUid)
        }
        _categories.value = categories
        _habits.value = habits
        _tasks.value = tasks
        _loaded.value = true
    }

    companion object {
        /** Mac 只显示最近这么多天内归档的任务；更早的仍保存在数据里并随同步保留，不会删除。 */
        const val VISIBLE_DAYS = 30

        /**
         * 未删除且 `isVisibleInArchive`（ARCHIVED / ABANDONED_ARCHIVED）的任务，只留归档时间（`updatedAt`，没有则 `completedAt`）
         * 在 `now − 30×86400 s` 之后的，按 `updatedAt` 降序（ArchiveStore.swift:49-56）。
         */
        fun archived(tasks: List<Task>, now: Instant, zone: ZoneId = ZoneId.systemDefault()): List<TaskItem> {
            val cutoff = now.minusSeconds(VISIBLE_DAYS * 86400L)
            return tasks.filter { !it.isDeleted && TaskStateMachine.isVisibleInArchive(it.state) }
                .map { TaskItem.from(it, zone) }
                .filter { (it.updatedAt ?: it.completedAt ?: Instant.MIN) >= cutoff }
                .sortedByDescending { it.updatedAt ?: Instant.MIN }
        }

        fun matchCount(tasks: List<TaskItem>, query: String): Int {
            val trimmed = query.trimSwift()
            if (trimmed.isEmpty()) return 0
            val search = TextQuery(trimmed)
            return tasks.count { matches(it, search) }
        }

        /** 查询去首尾空白；为空时全部匹配，否则标题或备注包含它（不区分大小写）。 */
        fun matches(task: TaskItem, query: String): Boolean = matches(task, TextQuery(query.trimSwift()))

        private fun matches(task: TaskItem, query: TextQuery): Boolean =
            query.matches(task.title) || query.matches(task.note)
    }
}
