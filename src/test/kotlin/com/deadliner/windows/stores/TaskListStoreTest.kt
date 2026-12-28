package com.deadliner.windows.stores

import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.TaskListStore.SortOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 任务列表：主列表可见性、搜索与筛选、排序（Mac `TaskListStoreTests.swift`、`TaskListFeatureTests.swift`；
 * 规格业务规则 §4、§5），以及归档匹配数与自动归档（§14、§18）。
 */
class TaskListStoreTest {
    private lateinit var core: DesktopCoreContainer
    private lateinit var settings: SettingsStore
    private val stores = mutableListOf<AutoCloseable>()

    @BeforeTest
    fun setUp() {
        core = TestCore.open()
        settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    }

    @AfterTest
    fun tearDown() {
        stores.forEach { it.close() }
        core.close()
    }

    private fun insert(title: String, state: TaskState, due: String?, starred: Boolean = false, category: String? = null, note: String = ""): String {
        val now = CoreTimestamps.instant(Instant.now())
        val uid = UUID.randomUUID().toString()
        core.database.tasks.create(Task(uid, title, note, null, due, state, null, category, starred, null, now, now, false, emptyList()))
        return uid
    }

    private fun store(): TaskListStore = TaskListStore(core.database, settings).also { stores += it }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(20)
    }

    @Test
    fun showsOnlyMainListTasksInCoreOrder() = runBlocking {
        val category = core.database.categories.list().first()
        insert("普通", TaskState.ACTIVE, "2026-12-01T09:00:00")
        insert("更早截止", TaskState.ACTIVE, "2026-11-20T09:00:00", category = category.uid)
        insert("标星", TaskState.ACTIVE, "2026-12-30T09:00:00", starred = true)
        insert("已完成", TaskState.COMPLETED, "2026-11-01T09:00:00")
        insert("已归档", TaskState.ARCHIVED, "2026-11-01T09:00:00")
        insert("放弃后归档", TaskState.ABANDONED_ARCHIVED, null)

        val store = store()
        store.start()
        withTimeout(5_000) { store.tasks.first { it.size == 4 } }
        waitUntil { store.categories.value.isNotEmpty() }

        assertEquals(listOf("标星", "更早截止", "普通", "已完成"), store.visibleTasks().map { it.title })
        val early = store.visibleTasks().first { it.title == "更早截止" }
        assertEquals(category.name, early.categoryId?.let { store.categories.value[it] }?.name)

        store.searchText = "早"
        assertEquals(listOf("更早截止"), store.visibleTasks().map { it.title })
        store.searchText = ""
        assertFalse(store.isFiltered)
        store.starredOnly = true
        assertTrue(store.isFiltered)
        assertEquals(listOf("标星"), store.visibleTasks().map { it.title })
        store.starredOnly = false
        store.categoryFilter = category.uid
        assertEquals(listOf("更早截止"), store.visibleTasks().map { it.title })
        store.categoryFilter = TaskListStore.UNCATEGORIZED
        assertEquals(listOf("标星", "普通", "已完成"), store.visibleTasks().map { it.title })
    }

    @Test
    fun refreshPicksUpWritesFromElsewhere() = runBlocking {
        val store = store()
        store.start()
        withTimeout(5_000) { store.uiState.first { !it.isLoading } }
        assertTrue(store.tasks.value.isEmpty())
        insert("同步进来的任务", TaskState.ACTIVE, null)
        store.refresh()
        assertEquals("同步进来的任务", withTimeout(5_000) { store.tasks.first { it.size == 1 } }.single().title)
    }

    @Test
    fun hideFinishedFollowsSetting() = runBlocking {
        val store = store()
        assertFalse(store.hideFinished, "默认显示已完成和已放弃的任务")
        settings.putBoolean(TaskDisplaySettings.HIDE_FINISHED_KEY, true)
        waitUntil { store.hideFinished }
        settings.putBoolean(TaskDisplaySettings.HIDE_FINISHED_KEY, false)
        waitUntil { !store.hideFinished }
        // 新建的 Store 直接读当前设置。
        settings.putBoolean(TaskDisplaySettings.HIDE_FINISHED_KEY, true)
        assertTrue(store().hideFinished)
    }

    // MARK: - 纯函数

    private val base = Instant.parse("2026-11-10T08:00:00Z")

    private fun item(
        title: String,
        state: TaskState = TaskState.ACTIVE,
        due: Instant? = null,
        starred: Boolean = false,
        created: Instant? = base,
        category: String? = null,
        note: String = "",
        completedAt: Instant? = null,
        start: Instant? = null,
    ) = TaskItem(title, title, note, start, due, state, starred, category, 0, 0, created, null, completedAt)

    private fun visible(
        all: List<TaskItem>,
        search: String = "",
        category: String? = null,
        starred: Boolean = false,
        timing: CompletionTiming? = null,
        hideFinished: Boolean = false,
        order: SortOrder = SortOrder.DUE_DATE,
        categories: Map<String, CategoryItem> = emptyMap(),
    ) = TaskListStore.visible(all, categories, search, category, starred, timing, hideFinished, order, titleOrder = TaskListStore.titleCollator(Locale.ROOT)).map { it.title }

    @Test
    fun sortsActiveThenStarredThenField() {
        val items = listOf(
            item("普通", due = Instant.parse("2026-12-01T08:00:00Z")),
            item("更早截止", due = Instant.parse("2026-11-20T08:00:00Z")),
            item("标星", due = Instant.parse("2026-12-30T08:00:00Z"), starred = true),
            item("已完成", TaskState.COMPLETED, due = Instant.parse("2026-11-01T08:00:00Z")),
            item("没有截止"),
        )
        assertEquals(listOf("标星", "没有截止", "更早截止", "普通", "已完成"), visible(items), "没有截止的视为最早")
        val created = listOf(
            item("旧", created = base),
            item("新", created = base.plusSeconds(60)),
            item("无", created = null),
        )
        assertEquals(listOf("新", "旧", "无"), visible(created, order = SortOrder.CREATED_AT))
        val titled = listOf(item("b"), item("B2"), item("a"), item("A1"))
        assertEquals(listOf("a", "A1", "b", "B2"), visible(titled, order = SortOrder.TITLE))
        // 同字段相同时按创建时间升序。
        val ties = listOf(item("后", created = base.plusSeconds(5)), item("先", created = base))
        assertEquals(listOf("先", "后"), visible(ties))
    }

    @Test
    fun searchAndFilters() {
        val categories = mapOf("c1" to CategoryItem("c1", "学习", "book", "#000000", 0))
        val due = Instant.parse("2026-11-14T12:00:00Z")
        val items = listOf(
            item("Read paper", note = "第三章", category = "c1"),
            item("写周报", category = "deleted-category", starred = true),
            item("早交", TaskState.COMPLETED, due = due, completedAt = due.minus(3, ChronoUnit.DAYS)),
            item("放弃了", TaskState.ABANDONED),
        )
        assertEquals(listOf("Read paper"), visible(items, search = "  PAPER "))
        assertEquals(listOf("Read paper"), visible(items, search = "三章"), "备注也搜索")
        assertEquals(listOf("Read paper"), visible(items, category = "c1", categories = categories))
        assertEquals(listOf("写周报", "放弃了", "早交"), visible(items, category = TaskListStore.UNCATEGORIZED, categories = categories), "分类已删除的算未分类")
        assertEquals(listOf("写周报"), visible(items, starred = true))
        assertEquals(listOf("写周报", "Read paper"), visible(items, hideFinished = true))
        assertEquals(listOf("早交"), visible(items, timing = CompletionTiming.EARLY, hideFinished = true), "按完成时机筛选时仍显示已完成")
    }

    @Test
    fun unicodeSearchIsConsistentAcrossListsAndArchiveCount() {
        val tasks = listOf(item("Straße", note = "Mu\u0308nchen"))
        val archive = ArchiveStore(core).also { stores += it }
        val ideas = listOf(CaptureStore.Idea("1", "Straße in Mu\u0308nchen", null, null))
        val habits = listOf(HabitItem(id = "2", name = "Straße", note = "Mu\u0308nchen", doneCount = 0, targetCount = 1))
        val archivedHabits = listOf(ArchiveStore.ArchivedHabit("3", "Straße in Mu\u0308nchen", null, null))
        for (query in listOf(" STRASSE ", " München ")) {
            archive.searchText = query
            assertEquals(listOf("Straße"), visible(tasks, search = query))
            assertEquals(tasks, archive.visibleTasks(tasks))
            assertEquals(1, ArchiveStore.matchCount(tasks, query))
            assertEquals(archivedHabits, archive.visibleHabits(archivedHabits))
            assertEquals(habits, HabitListStore.filter(habits, query))
            assertEquals(ideas, CaptureStore.visible(ideas, query))
        }
    }

    @Test
    fun archiveSearchAndWindow() = runBlocking {
        val clock = Instant.now()
        val commands = TaskCommands(core.database) {}
        val uid = commands.save(TaskDraft(title = "示例归档报告"))
        commands.toggleComplete(uid)
        commands.archive(uid)
        commands.save(TaskDraft(title = "示例进行中"))
        val archive = ArchiveStore(core).also { stores += it }
        archive.reload(clock)
        assertEquals(1, archive.taskMatchCount("报告"))
        assertEquals(0, archive.taskMatchCount("进行中"))
        assertEquals(0, archive.taskMatchCount(" "))
        archive.searchText = "报告"
        assertEquals(1, archive.visibleTasks().size)
        // 30 天以前归档的不显示（数据仍在）。
        archive.reload(clock.plus(31, ChronoUnit.DAYS))
        assertTrue(archive.tasks.value.isEmpty())
        assertEquals(TaskState.ARCHIVED, core.database.tasks.find(uid)?.state)
    }

    @Test
    fun autoArchiveDue() {
        val now = Instant.parse("2026-12-09T12:00:00Z")
        fun done(id: String, daysAgo: Double, state: TaskState = TaskState.COMPLETED) =
            item(id, state, completedAt = now.minusMillis((daysAgo * 86_400_000).toLong()))
        val tasks = listOf(done("7.9", 7.9), done("8.0", 8.0), done("3", 3.0), done("archived", 20.0, TaskState.ARCHIVED), item("no-time", TaskState.COMPLETED))
        assertEquals(listOf("8.0"), AutoArchive.due(tasks, 7, now), "满 N+1 个 24 小时才归档")
        assertEquals(listOf("7.9", "8.0", "3"), AutoArchive.due(tasks, 0, now).filter { it != "no-time" })
        assertEquals(AutoArchive.Setting(false, 7), AutoArchive.settings(settings), "默认关闭、7 天")
        settings.putBoolean(AutoArchive.ENABLED_KEY, true)
        settings.putInt(AutoArchive.DAYS_KEY, -3)
        assertEquals(AutoArchive.Setting(true, 0), AutoArchive.settings(settings))
    }
}
