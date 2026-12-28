package com.deadliner.windows.stores

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.*

class ArchiveAndCategoryCommandsTest {
    private val core = TestCore.open()
    private val now = Instant.parse("2026-12-10T18:00:00Z")
    private var changes = 0
    private val commands = CategoryCommands(core.database, clock = { now }) { changes++ }
    private val tasks = TaskCommands(core.database, clock = { now }) {}
    private val habits = HabitCommands(core.database, clock = { now }) {}
    private val archive = ArchiveStore(core, clock = { now }) { changes++ }

    @AfterTest fun close() { archive.close(); core.close() }

    @Test fun mutationsValidateNormalizeAppendAndRestore() = runBlocking {
        val presets = commands.list()
        assertTrue(presets.isNotEmpty())
        val id = commands.create("  类型  ", "book", "#abcdef")
        val created = commands.list().last()
        assertEquals(id, created.id)
        assertEquals("类型", created.name)
        assertEquals("#ABCDEF", created.colorHex)
        assertEquals(presets.maxOf { it.sortOrder } + 10, created.sortOrder)
        commands.update(id, "新名称", "unknown-icon", "invalid")
        val updated = commands.list().single { it.id == id }
        assertEquals("folder", updated.iconKey)
        assertEquals("#3B82F6", updated.colorHex)
        assertEquals(created.sortOrder, updated.sortOrder)
        assertEquals(CategoryCommandError.EMPTY_NAME, assertFailsWith<CategoryCommandException> {
            commands.update(id, " \n ", "book", "#abcdef")
        }.error)
        assertEquals(CategoryCommandError.NOT_FOUND, assertFailsWith<CategoryCommandException> { commands.delete("absent") }.error)
        commands.delete(id)
        assertEquals(CategoryCommandError.NOT_FOUND, assertFailsWith<CategoryCommandException> { commands.update(id, "x", "book", "#abcdef") }.error)
        val preset = presets.first()
        commands.delete(preset.id)
        commands.restorePresets()
        assertEquals(preset, commands.list().single { it.id == preset.id })
        assertNull(commands.list().find { it.id == id })
        assertEquals(5, changes)
    }

    @Test fun unknownReferencesUseUncategorizedAndCountsIncludeOldArchives() = runBlocking {
        val id = commands.create("项目", "briefcase", "#3B82F6")
        val late = tasks.save(TaskDraft(title = "无截止", categoryId = id))
        val early = tasks.save(TaskDraft(title = "先到期", categoryId = id, dueAt = now))
        val archived = tasks.save(TaskDraft(title = "已归档", categoryId = id, dueAt = now.plusSeconds(60)))
        tasks.toggleComplete(archived)
        tasks.archive(archived)
        val gone = tasks.save(TaskDraft(title = "已删除", categoryId = id))
        tasks.delete(gone)
        val oldHabit = habits.save(HabitDraft(name = "旧", categoryId = id))
        val activeHabit = habits.save(HabitDraft(name = "新", categoryId = id))
        habits.archive(oldHabit)
        val contents = commands.contents(id)
        assertEquals(listOf(early, archived, late), contents.tasks.map { it.id })
        assertEquals(listOf(activeHabit, oldHabit), contents.habits.map { it.id })
        val entry = commands.browserEntries().single { it.category?.id == id }
        assertEquals(listOf(2, 3, 2), listOf(entry.active, entry.tasks, entry.habits))
        commands.delete(id)
        assertEquals(contents, commands.contents(null))
        val uncategorized = commands.browserEntries().last()
        assertNull(uncategorized.category)
        assertEquals(listOf(2, 3, 2), listOf(uncategorized.active, uncategorized.tasks, uncategorized.habits))
    }

    @Test fun newSortOrderSaturatesAfterUnknownReferencedCategory() = runBlocking {
        tasks.save(TaskDraft(title = "引用未同步的分类", categoryId = "unknown-category"))
        assertEquals(Int.MAX_VALUE, commands.list().single { it.id == "unknown-category" }.sortOrder)
        val id = commands.create("后加的", "book", "#abcdef")
        assertEquals(Int.MAX_VALUE, commands.list().single { it.id == id }.sortOrder)
    }

    @Test fun staleArchiveOperationsPreserveRestoredHabitsAndDeletionRecords() = runBlocking {
        val habit = habits.save(HabitDraft(name = "旧归档项"))
        habits.archive(habit)
        archive.restoreHabit(habit)
        val active = requireNotNull(core.database.habits.find(habit))
        assertEquals(TaskCommandError.INVALID_TRANSITION, assertFailsWith<TaskCommandException> {
            archive.deleteHabit(habit)
        }.error)
        assertEquals(active, core.database.habits.find(habit))

        habits.archive(habit)
        archive.deleteHabit(habit)
        val deleted = requireNotNull(core.database.habits.find(habit))
        assertTrue(deleted.isDeleted)
        ArchiveStore(core, clock = { now.plusSeconds(60) }).use { later ->
            later.deleteHabit(habit)
            assertEquals(deleted, core.database.habits.find(habit))
            assertEquals(TaskCommandError.INVALID_TRANSITION, assertFailsWith<TaskCommandException> {
                later.restoreHabit(habit)
            }.error)
            assertEquals(deleted, core.database.habits.find(habit))
        }
    }

    @Test fun archiveCalendarCutoffDoesNotHideHabitsOrRemoveStoredTasks() = runBlocking {
        val category = commands.list().first()
        val task = tasks.save(TaskDraft(title = "TASK", note = "needle", categoryId = category.id))
        tasks.toggleComplete(task)
        tasks.archive(task)
        val habit = habits.save(HabitDraft(name = "Habit A", colorHex = "#123456", categoryId = category.id))
        habits.archive(habit)
        archive.reload(now.plusSeconds(30 * 86400L))
        assertEquals(listOf(task), archive.tasks.value.map { it.id })
        assertEquals("#123456", archive.habits.value.single().colorHex)
        assertEquals(category, archive.categories.value[category.id])
        archive.searchText = "  NeEdLe  "
        assertEquals(listOf(task), archive.visibleTasks().map { it.id })
        assertTrue(archive.visibleHabits().isEmpty())
        archive.searchText = "\nHABIT "
        assertEquals(listOf(habit), archive.visibleHabits().map { it.id })
        assertEquals(0, archive.taskMatchCount("   "))
        archive.reload(now.plusSeconds(30 * 86400L + 1))
        assertTrue(archive.tasks.value.isEmpty())
        assertEquals(TaskState.ARCHIVED, tasks.currentState(task))
        assertEquals(listOf(habit), archive.habits.value.map { it.id })
        archive.restoreHabit(habit)
        archive.restoreHabit(habit)
        archive.reload()
        assertTrue(archive.habits.value.isEmpty())
        habits.archive(habit)
        archive.deleteHabit(habit)
        archive.reload()
        assertTrue(archive.habits.value.isEmpty())
        assertTrue(core.database.habits.find(habit)!!.isDeleted)
        assertEquals(TaskCommandError.INVALID_TRANSITION, assertFailsWith<TaskCommandException> { archive.restoreHabit("missing") }.error)
    }
}
