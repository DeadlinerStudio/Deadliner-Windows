package com.deadliner.windows.ui.archive

import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.TestCore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.categories.CategoryBrowserSheet
import com.deadliner.windows.ui.categories.NewCategorySheet
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ArchiveCategoryInteractionTest {
    @Test fun createFormUsesSelectedIconAndReturnsSavedCategory() {
        val old = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            TestCore.open().use { core ->
                val commands = CategoryCommands(core.database) {}
                var created: String? = null
                runDesktopComposeUiTest(850, 740) {
                    setContent {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                            ModalLayer(remember { SheetHostState() }) {
                                NewCategorySheet(commands, { created = it }, {})
                            }
                        }
                    }
                    val name = onNode(hasSetTextAction())
                    name.performTextReplacement("  ")
                    onNodeWithText("保存").assertIsNotEnabled()
                    name.performTextReplacement("  单测分类  ")
                    val icon = CategoryCommands.ICON_KEYS[1]
                    onNodeWithContentDescription(icon).performClick()
                    onNodeWithContentDescription(icon).assertIsSelected()
                    onNodeWithText("保存").performClick()
                    waitUntil(timeoutMillis = 5_000) { created != null }
                    val saved = runBlocking { commands.list().single { it.id == created } }
                    assertEquals("单测分类", saved.name)
                    assertEquals(icon, saved.iconKey)
                }
            }
        } finally { Strings.language = old }
    }

    @Test fun browserRefreshesAfterNestedManagerAndOpensArchivedTasksAndUncategorizedFilter() {
        val old = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            TestCore.open().use { core ->
                val commands = CategoryCommands(core.database) {}
                val tasks = TaskCommands(core.database) {}
                val category = runBlocking { commands.create("测试详情", "folder", "#356789") }
                val task = runBlocking {
                    val uid = tasks.save(TaskDraft(title = "已归档的测试任务", categoryId = category))
                    tasks.toggleComplete(uid)
                    tasks.archive(uid)
                    uid
                }
                var opened: String? = null
                var filtered: String? = null
                runDesktopComposeUiTest(850, 740) {
                    setContent {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                            ModalLayer(remember { SheetHostState() }) {
                                CategoryBrowserSheet(commands, {}, { opened = it }, { filtered = it })
                            }
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("测试详情").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithText("测试详情").performClick()
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("已归档的测试任务").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithText("已归档").assertExists()
                    onNodeWithText("已归档的测试任务").performClick()
                    assertEquals(task, opened)
                    onNodeWithContentDescription("返回").performClick()
                    onNodeWithContentDescription("管理分类").performClick()
                    onNodeWithContentDescription("新建分类").performClick()
                    onNode(hasSetTextAction()).performTextReplacement("新加分类")
                    onNodeWithText("保存").performClick()
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("新加分类").fetchSemanticsNodes().isNotEmpty() }
                    onAllNodesWithText("完成").onLast().performClick()
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("新建分类").fetchSemanticsNodes().isEmpty() }
                    onNodeWithText("新加分类").performClick()
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("这个分类里还没有任务或习惯。").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithContentDescription("返回").performClick()
                    onNodeWithText("未分类").performClick()
                    onNodeWithContentDescription("在任务页只看这个分类").performClick()
                    assertEquals(TaskListStore.UNCATEGORIZED, filtered)
                }
            }
        } finally { Strings.language = old }
    }

    @Test fun archiveSearchRestoreAndConfirmedDeletesOperateOnTheRealPage() {
        val old = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            val root = TestDirs.newTempDir("archive-page")
            TestCore.open(root).use { core ->
                val tasks = TaskCommands(core.database) {}
                val habits = HabitCommands(core.database) {}
                fun archivedTask(title: String): String = runBlocking {
                    val uid = tasks.save(TaskDraft(title = title, note = "searchable marker"))
                    tasks.toggleComplete(uid)
                    tasks.archive(uid)
                    uid
                }
                fun archivedHabit(title: String): String = runBlocking {
                    val uid = habits.save(HabitDraft(name = title))
                    habits.archive(uid)
                    uid
                }
                val restore = archivedTask("恢复用任务")
                val delete = archivedTask("删除用任务")
                val reviveHabit = archivedHabit("恢复用习惯")
                val removeHabit = archivedHabit("删除用习惯")
                TestAppModels.create(SettingsStore(root.resolve(SettingsStore.FILE_NAME)), core).use { model ->
                    model.select(Page.ARCHIVE)
                    runDesktopComposeUiTest(950, 780) {
                        setContent {
                            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                                ModalLayer(model.sheets) { ArchivePage(model) }
                            }
                        }
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("恢复用任务").fetchSemanticsNodes().isNotEmpty() }
                        val search = onNode(hasSetTextAction())
                        search.performTextReplacement("no match")
                        onNodeWithTag(ArchiveTags.EMPTY).assertExists()
                        search.performTextReplacement("MarKeR")
                        onNodeWithText("恢复用任务").assertExists()
                        onNodeWithText("恢复用习惯").assertDoesNotExist()
                        search.performTextReplacement("")
                        onNodeWithText("恢复用任务").performClick()
                        onNodeWithText("取消归档").performClick()
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("恢复用任务").fetchSemanticsNodes().isEmpty() }
                        assertEquals(TaskState.COMPLETED, core.database.tasks.find(restore)?.state)
                        onNodeWithText("删除用任务").performClick()
                        onAllNodesWithText("删除").onLast().performClick()
                        onNodeWithText("启用同步后，删除也会同步到手机。").assertExists()
                        onNodeWithText("取消").performClick()
                        assertEquals(false, core.database.tasks.find(delete)?.isDeleted)
                        onNodeWithText("删除用任务").performClick()
                        onAllNodesWithText("删除").onLast().performClick()
                        onAllNodesWithText("删除").onLast().performClick()
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("删除用任务").fetchSemanticsNodes().isEmpty() }
                        onNodeWithTag(ArchiveTags.restoreHabit(reviveHabit)).performClick()
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("恢复用习惯").fetchSemanticsNodes().isEmpty() }
                        onNodeWithTag(ArchiveTags.deleteHabit(removeHabit)).performClick()
                        onNodeWithText("打卡记录会一并删除。启用同步后，删除也会同步到手机。").assertExists()
                        onAllNodesWithText("删除").onLast().performClick()
                        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(ArchiveTags.EMPTY).fetchSemanticsNodes().isNotEmpty() }
                        assertEquals(true, core.database.tasks.find(delete)?.isDeleted)
                        assertEquals(true, core.database.habits.find(removeHabit)?.isDeleted)
                        assertEquals("ACTIVE", core.database.habits.find(reviveHabit)?.status?.name)
                    }
                }
            }
        } finally { Strings.language = old }
    }
}
