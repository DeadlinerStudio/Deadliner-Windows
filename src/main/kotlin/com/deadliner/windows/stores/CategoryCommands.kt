package com.deadliner.windows.stores

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.category.CategoryMutation
import com.deadliner.domain.category.CategoryMutationRequest
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.Tokens
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** 分类命令的错误（Mac `CategoryCommandError`，`Stores/CategoryCommands.swift:4-14`）。[key] 是文案 key，显示用 [message]。 */
enum class CategoryCommandError(val key: String) {
    EMPTY_NAME("分类名称不能为空"),
    NOT_FOUND("分类不存在，可能已在其他设备上删除");

    val message: String get() = tr(key)
}

/** 命令失败时抛出；`message` 是当前语言的描述，界面直接显示它。 */
class CategoryCommandException(val error: CategoryCommandError) : Exception(error.key) {
    override val message: String get() = error.message
}

/**
 * 分类的写入命令（Mac `Stores/CategoryCommands.swift`）。名称、图标、颜色的校验与回退由 Core 的 `CategoryMutation` 负责。
 * 线程约定同 [TaskCommands]：Core 调用都在 [db] 上；[didChange] 在返回调用方之后调用，所以调用方要在 Main 协程里。
 * 失败抛 [CategoryCommandException]；Core 自己的异常（数据库错误等）原样抛出，界面显示 `e.message ?: 操作失败`。
 */
class CategoryCommands(
    private val database: DeadlinerDatabase,
    private val db: CoroutineDispatcher = CoreDispatchers.db,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val didChange: () -> Unit,
) {
    /** 一个分类里的内容：任务（包括已完成和归档的）与习惯。 */
    data class Contents(val tasks: List<TaskItem> = emptyList(), val habits: List<HabitEntry> = emptyList()) {
        data class HabitEntry(val id: String, val name: String, val colorHex: String?, val isArchived: Boolean)

        val isEmpty: Boolean get() = tasks.isEmpty() && habits.isEmpty()
    }

    /**
     * 分类详情里的一行。[category] 为 null 是「未分类」。[active] 是进行中的任务数，[tasks]、[habits] 是全部未删除的任务、习惯数
     * （含已结束、已归档）。
     */
    data class BrowserEntry(val category: CategoryItem?, val active: Int, val tasks: Int, val habits: Int)

    private fun categories() = CategoryItem.dictionary(database.categories.list()).values.sortedBy { it.sortOrder }

    suspend fun list(): List<CategoryItem> = withContext(db) { categories() }

    // Once a mutation starts, finish refreshing the host even if the sheet closes during the write.
    private suspend fun <T> write(action: () -> T): T = withContext(NonCancellable) {
        withContext(db) { action() }.also { didChange() }
    }

    private fun request(id: String?, name: String, iconKey: String, colorHex: String): CategoryMutationRequest {
        if (name.trimSwift().isEmpty()) throw CategoryCommandException(CategoryCommandError.EMPTY_NAME)
        return CategoryMutationRequest(id, name, iconKey, colorHex)
    }

    suspend fun create(name: String, iconKey: String, colorHex: String): String = write {
        val request = request(null, name, iconKey, colorHex)
        val last = categories().maxOfOrNull { it.sortOrder } ?: 0
        val order = (last.toLong() + 10).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val category = CategoryMutation.create(request, PlatformIdentity.newId(), order, CoreTimestamps.instant(clock()))
        database.categories.create(category)
        category.uid
    }

    suspend fun update(id: String, name: String, iconKey: String, colorHex: String) = write {
        val request = request(id, name, iconKey, colorHex)
        val existing = database.categories.find(id)?.takeUnless { it.isDeleted }
            ?: throw CategoryCommandException(CategoryCommandError.NOT_FOUND)
        database.categories.update(CategoryMutation.update(existing, request, CoreTimestamps.instant(clock())))
    }

    suspend fun delete(id: String) = write {
        if (database.categories.find(id) == null) throw CategoryCommandException(CategoryCommandError.NOT_FOUND)
        database.categories.softDelete(id, CoreTimestamps.instant(clock()))
    }

    suspend fun contents(id: String?): Contents = withContext(db) {
        val known = categories().mapTo(mutableSetOf()) { it.id }
        fun matches(uid: String?): Boolean = if (id == null) uid !in known else uid == id
        val zone = zone()
        val tasks = database.tasks.list().filter { !it.isDeleted && matches(it.categoryUid) }
            .map { TaskItem.from(it, zone) }.sortedBy { it.dueAt ?: Instant.MAX }
        val habits = database.habits.list().filter { !it.isDeleted && matches(it.categoryUid) }
            .map { Contents.HabitEntry(it.uid, it.name, it.color?.let(HabitItem::hex), it.status == HabitStatus.ARCHIVED) }
            .sortedBy { it.isArchived }
        Contents(tasks, habits)
    }

    suspend fun browserEntries(): List<BrowserEntry> = withContext(db) {
        val categories = categories()
        val known = categories.mapTo(mutableSetOf()) { it.id }
        val tasks = database.tasks.list().filterNot { it.isDeleted }.groupBy { it.categoryUid?.takeIf(known::contains) }
        val habitCounts = database.habits.list().filterNot { it.isDeleted }
            .groupingBy { it.categoryUid?.takeIf(known::contains) }.eachCount()
        (categories + listOf(null)).map { category ->
            val rows = tasks[category?.id].orEmpty()
            BrowserEntry(category, rows.count { it.state == TaskState.ACTIVE }, rows.size, habitCounts[category?.id] ?: 0)
        }
    }

    suspend fun restorePresets() = write { database.categories.restorePresets(); Unit }

    companion object {
        /** 可选图标的语义 key，按网格顺序。 */
        val ICON_KEYS: List<String> = Tokens.CategoryIcons.order

        /** 可选颜色：Core 预设分类使用的颜色。 */
        val COLORS: List<String> = Tokens.CategoryColors.values
    }
}
