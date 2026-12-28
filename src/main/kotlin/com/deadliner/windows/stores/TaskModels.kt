package com.deadliner.windows.stores

import com.deadliner.domain.category.Category
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * 界面使用的任务快照（Mac `Models/TaskItem.swift:6-54`）。视图只依赖它，不直接接触 Core 的 `Task`。
 * 状态直接用 Core 的 [TaskState]：Core 读库遇到未知状态会让整个列表读取失败（core-api §1.2），
 * 所以 Mac「未知按 ACTIVE」的兜底在这里走不到。
 */
data class TaskItem(
    val id: String,
    val title: String,
    val note: String,
    val startAt: Instant?,
    val dueAt: Instant?,
    val state: TaskState,
    val isStarred: Boolean,
    val categoryId: String?,
    val subtaskDone: Int,
    val subtaskTotal: Int,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    /** 勾选完成的时刻（取消完成后为 null，归档后保留）。 */
    val completedAt: Instant? = null,
) {
    /** 已归档的任务按「已完成」显示，放弃后归档的按「已放弃」显示。 */
    val isCompleted: Boolean get() = state == TaskState.COMPLETED || state == TaskState.ARCHIVED
    val isAbandoned: Boolean get() = state == TaskState.ABANDONED || state == TaskState.ABANDONED_ARCHIVED

    companion object {
        /** 开始 / 截止按本地时间读（兼容无秒、带偏移）；记录时刻按 ISO-8601 读；子任务只数未删除的。 */
        fun from(task: Task, zone: ZoneId = ZoneId.systemDefault()): TaskItem {
            val subtasks = task.subtasks.filter { !it.isDeleted }
            return TaskItem(
                id = task.uid,
                title = task.title,
                note = task.note,
                startAt = CoreDates.parseLocal(task.startAt, zone)?.toInstant(),
                dueAt = CoreDates.parseLocal(task.dueAt, zone)?.toInstant(),
                state = task.state,
                isStarred = task.isStarred,
                categoryId = task.categoryUid,
                subtaskDone = subtasks.count { it.isCompleted },
                subtaskTotal = subtasks.size,
                createdAt = CoreDates.parseInstant(task.createdAt),
                updatedAt = CoreDates.parseInstant(task.updatedAt),
                completedAt = CoreDates.parseInstant(task.completedAt),
            )
        }
    }
}

/** 界面使用的分类快照（Mac `Models/TaskItem.swift:57-81`）。 */
data class CategoryItem(
    val id: String,
    val name: String,
    val iconKey: String,
    val colorHex: String,
    val sortOrder: Int,
) {
    companion object {
        fun from(category: Category) = CategoryItem(category.uid, category.name, category.iconKey, category.colorHex, category.sortOrder)

        /**
         * 未删除的分类按 id 建字典；同一 id 出现多次时取第一个（Mac `Dictionary(uniquingKeysWith: { first, _ in first })`，
         * Kotlin 的 `associateBy` 会取最后一个）。保持 Core `list()` 的顺序（sortOrder、name）。
         */
        fun dictionary(categories: List<Category>): Map<String, CategoryItem> {
            val result = LinkedHashMap<String, CategoryItem>()
            for (category in categories) {
                if (!category.isDeleted) result.putIfAbsent(category.uid, from(category))
            }
            return result
        }
    }
}

/**
 * 编辑器里的任务草稿（Mac `Stores/TaskCommands.swift:5-38`）。新建时 [id] 为 null。
 * 日期用 [Instant]（相等语义同 Swift `Date`）。
 */
data class TaskDraft(
    val id: String? = null,
    val title: String = "",
    val note: String = "",
    val startAt: Instant? = null,
    val dueAt: Instant? = null,
    val categoryId: String? = null,
    val isStarred: Boolean = false,
    val subtasks: List<Subtask> = emptyList(),
    /** 是否进行中（只有进行中的任务可以开始专注）。 */
    val isActive: Boolean = true,
    /**
     * 打开编辑时数据库里的内容。保存时与它比较，只写入用户改过的部分；
     * 期间经同步或其他窗口改动的字段与子任务会被保留（三方合并）。新建任务时为 null。
     */
    val baseline: Baseline? = null,
) {
    data class Subtask(val id: String, val content: String, val isCompleted: Boolean)

    /** 可编辑字段在打开编辑时的值。 */
    data class Baseline(
        val title: String,
        val note: String,
        val startAt: Instant?,
        val dueAt: Instant?,
        val categoryId: String?,
        val isStarred: Boolean,
        val subtasks: List<Subtask>,
    )

    /** 标题去首尾空白（含换行）后非空。 */
    val isValid: Boolean get() = title.trimSwift().isNotEmpty()
}

/** 任务命令的错误（Mac `TaskCommands.swift:40-56`）。[key] 是文案 key，显示用 [message]。 */
enum class TaskCommandError(val key: String) {
    NOT_FOUND("任务不存在，可能已在其他设备上删除"),
    INVALID_TRANSITION("当前状态下不能执行这个操作"),
    FOCUS_TIMER_RUNNING("这个任务正在专注计时，请先结束计时"),
    EMPTY_TITLE("标题不能为空"),
    NO_DEADLINE("这个任务没有有效的截止时间");

    val message: String get() = tr(key)
}

/** 命令失败时抛出；`message` 是当前语言的描述（Mac `errorDescription`），界面「操作失败」直接显示它。 */
class TaskCommandException(val error: TaskCommandError) : Exception(error.key) {
    override val message: String get() = error.message
}

/**
 * 任务或习惯正在专注计时、又要改变状态（完成、放弃、归档、删除）时，由界面确认是否先结束计时
 * （Mac `TaskCommands.swift:59-66`）。[action] 为 null 且 [delete] 为 true 表示删除。
 */
data class TimerConflict(
    val targetId: String,
    val title: String,
    val isHabit: Boolean,
    val action: TaskAction?,
    val delete: Boolean,
    val id: UUID = UUID.randomUUID(),
    internal val creation: ProposalCreation? = null,
    internal val sessionId: String? = null,
)

/**
 * 卡片进度动画的轮次（Mac `Features/Tasks/TaskCard.swift:248-256`）：
 * 新的一轮（打开 / 切回任务页）[generation] +1，全部重播；编辑保存时只给被编辑的卡片 +1。
 */
data class CardSweep(val generation: Int = 0, val edited: Map<String, Int> = emptyMap()) {
    fun key(taskId: String): String = "$generation-${edited[taskId] ?: 0}"

    fun editing(taskId: String): CardSweep = copy(edited = edited + (taskId to (edited[taskId] ?: 0) + 1))

    fun nextGeneration(): CardSweep = copy(generation = generation + 1)
}
