package com.deadliner.windows.app

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.share.TaskShareLinkTest
import com.deadliner.windows.stores.AutoArchive
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AppModel 里任务相关的接线：撤销完成（1 秒内合并）、完成动画计数、写入后刷新与过期页面、分享链接导入、回到前台
 * （Mac `AppModel.swift:111-207, 248-285`、`DeadlinerApp.swift:203-205`；`ParityRoundTwoTests` 的撤销用例）。
 */
class AppModelTasksTest {
    private val core = TestCore.open()
    private val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        model.close()
        core.close()
    }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(20)
    }

    @Test
    fun completionsWithinOneSecondMerge() {
        val t0 = Instant.parse("2026-12-09T08:00:00Z")
        model.registerCompletion("a", "示例甲", t0)
        assertEquals(listOf("a") to "「示例甲」", model.undoCompletion?.let { it.ids to it.title })
        val token = model.undoCompletion?.token
        model.registerCompletion("b", "示例乙", t0.plusMillis(900))
        assertEquals(listOf("a", "b") to "2 个任务", model.undoCompletion?.let { it.ids to it.title })
        assertEquals(token, model.undoCompletion?.token, "合并时不重新计时")
        // 从第一条开始算 1 秒：1.5 秒时是新的一条。
        model.registerCompletion("c", "示例丙", t0.plusMillis(1500))
        assertEquals(listOf("c") to "「示例丙」", model.undoCompletion?.let { it.ids to it.title })
        model.registerCompletion("d", "示例丁", t0.plusMillis(2400))
        assertEquals(listOf("c", "d") to "2 个任务", model.undoCompletion?.let { it.ids to it.title })
    }

    @Test
    fun completeTwoThenUndo() = runBlocking {
        val a = model.taskCommands.save(TaskDraft(title = "示例甲"))
        val b = model.taskCommands.save(TaskDraft(title = "示例乙"))
        model.taskCommands.toggleComplete(a)
        model.taskCommands.toggleComplete(b)
        assertEquals(2, model.celebration)
        val undo = assertNotNull(model.undoCompletion)
        assertEquals(listOf(a, b), undo.ids)
        assertEquals("2 个任务", undo.title)

        assertNotNull(model.undoLastCompletion()).join()
        assertNull(model.undoCompletion)
        assertEquals(TaskState.ACTIVE, core.database.tasks.find(a)?.state)
        assertEquals(TaskState.ACTIVE, core.database.tasks.find(b)?.state)
        assertEquals(2, model.celebration, "撤销不减计数，也不再触发动画")
        assertNull(model.undoCompletion, "撤销时的「取消完成」不登记新的撤销")
    }

    @Test
    fun undoSkipsTasksChangedElsewhere() = runBlocking {
        val a = model.taskCommands.save(TaskDraft(title = "示例甲"))
        model.taskCommands.toggleComplete(a)
        model.taskCommands.archive(a)
        assertNotNull(model.undoLastCompletion()).join()
        assertEquals(TaskState.ARCHIVED, core.database.tasks.find(a)?.state)
        assertNull(model.undoLastCompletion(), "撤销条已清掉，再点没有动作")
    }

    /**
     * 撤销条按 Mac 的写法放在 `if (undoCompletion != null)` 里、用它自己的 scope 调用：撤销一开始就清掉状态，
     * 撤销条离开组合、scope 被取消。改回必须照样完成（Mac 是同步的，AppModel.swift:137-143）。
     */
    @Test
    fun undoSurvivesCancelledCallerScope() = runBlocking {
        val a = model.taskCommands.save(TaskDraft(title = "示例甲"))
        val b = model.taskCommands.save(TaskDraft(title = "示例乙"))
        model.taskCommands.toggleComplete(a)
        model.taskCommands.toggleComplete(b)
        val barScope = CoroutineScope(Job())
        barScope.launch(start = CoroutineStart.UNDISPATCHED) { model.undoLastCompletion() }
        barScope.cancel()
        assertNull(model.undoCompletion)
        waitUntil {
            core.database.tasks.find(a)?.state == TaskState.ACTIVE && core.database.tasks.find(b)?.state == TaskState.ACTIVE
        }
    }

    /**
     * 任务页的批量操作（Mac `TaskListView.batch`，TaskListView.swift:238-246）放在模型的作用域：逐个执行、结束后回调；
     * 正在跑时不开第二批；整批完成只播一次完成动画，撤销条仍逐个登记（1 秒内合并）。
     */
    @Test
    fun taskBatchRunsOnModelScopeAndCelebratesOnce() = runBlocking {
        val ids = (1..4).map { model.taskCommands.save(TaskDraft(title = "示例$it")) }
        val items = ids.map { assertNotNull(model.taskCommands.item(it)) }
        val gate = CompletableDeferred<Unit>()
        var finished = 0
        val before = model.celebration
        val job = assertNotNull(model.runTaskBatch(items, { gate.await(); model.taskCommands.toggleComplete(it.id) }, onFinished = { finished += 1 }))
        assertTrue(model.taskBatchRunning)
        assertNull(model.runTaskBatch(items, { error("不应执行") }), "正在跑时不开第二批")
        gate.complete(Unit)
        job.join()
        assertFalse(model.taskBatchRunning)
        assertEquals(1, finished)
        assertTrue(ids.all { core.database.tasks.find(it)?.state == TaskState.COMPLETED })
        assertEquals(before + 1, model.celebration, "整批只播一次完成动画")
        assertEquals(ids, model.undoCompletion?.ids)
        assertNull(model.taskList.actionError)
    }

    /** 批量中遇到错误：停下、提示「「标题」：原因」，前面的不回滚，后面的不执行，照样退出多选（Mac 241-246）。 */
    @Test
    fun taskBatchStopsAtFirstError() = runBlocking {
        val ids = listOf("示例甲", "示例乙", "示例丙").map { model.taskCommands.save(TaskDraft(title = it)) }
        val items = ids.map { assertNotNull(model.taskCommands.item(it)) }
        var finished = 0
        val job = assertNotNull(
            model.runTaskBatch(items, {
                if (it.id == ids[1]) throw IllegalStateException("示例错误")
                model.taskCommands.toggleComplete(it.id)
            }, onFinished = { finished += 1 }),
        )
        job.join()
        assertEquals("「示例乙」：示例错误", model.taskList.actionError)
        assertEquals(1, finished)
        assertEquals(
            listOf(TaskState.COMPLETED, TaskState.ACTIVE, TaskState.ACTIVE),
            ids.map { core.database.tasks.find(it)?.state },
        )
        // Core 拒绝的动作（进行中的任务不能直接归档）同样带标题提示。
        model.taskList.actionError = null
        assertNotNull(model.runTaskBatch(items.drop(2), { model.taskCommands.archive(it.id) })).join()
        assertTrue(model.taskList.actionError.orEmpty().startsWith("「示例丙」："), model.taskList.actionError)
        assertEquals(TaskState.ACTIVE, core.database.tasks.find(ids[2])?.state)
    }

    @Test
    fun archiveRefreshesOnlyWhenVisible() = runBlocking {
        val uid = model.taskCommands.save(TaskDraft(title = "示例归档"))
        model.taskCommands.toggleComplete(uid)
        model.taskCommands.archive(uid)
        delay(200)
        assertTrue(model.archive.tasks.value.isEmpty(), "不在归档页时只标记过期")
        model.page = Page.ARCHIVE
        waitUntil { model.archive.tasks.value.size == 1 }
        // 任务页正在搜索时也刷新归档（「归档中还有 N 个匹配的任务」）。
        model.page = Page.TASKS
        model.taskList.searchText = "示例"
        model.taskCommands.unarchive(uid)
        waitUntil { model.archive.tasks.value.isEmpty() }
    }

    @Test
    fun newTaskOpensEmptyEditor() {
        model.page = Page.HABITS
        model.newTask()
        assertEquals(Page.TASKS, model.page)
        val editor = assertNotNull(model.taskList.editor)
        assertNull(editor.draft.id)
        assertEquals("", editor.draft.title)
    }

    @Test
    fun shareLinkImport() = runBlocking {
        model.receiveShareLink("https://example.com/share?v=1")
        waitUntil { model.pendingShare != null }
        assertEquals(TaskShareLink.LinkError.NOT_A_LINK, model.pendingShare?.error)

        model.receiveShareLink(TaskShareLinkTest.ANDROID_LINK)
        waitUntil { model.pendingShare?.draft != null }
        val draft = assertNotNull(model.pendingShare?.draft)
        assertEquals("示例：交实验报告", draft.title)
        model.acceptShare(draft)
        assertNull(model.pendingShare)
        assertEquals(Page.TASKS, model.page)
        assertEquals(draft, model.taskList.editor?.draft)
    }

    @Test
    fun autoArchiveRunsWhenEnabled() = runBlocking {
        val uid = model.taskCommands.save(TaskDraft(title = "示例：早就完成了"))
        model.taskCommands.toggleComplete(uid)
        val later = Instant.now().plusSeconds(9 * 86400L)
        model.runAutoArchive(later)
        delay(200)
        assertEquals(TaskState.COMPLETED, core.database.tasks.find(uid)?.state, "默认关闭")
        model.settings.putBoolean(com.deadliner.windows.stores.AutoArchive.ENABLED_KEY, true)
        model.runAutoArchive(later)
        waitUntil { core.database.tasks.find(uid)?.state == TaskState.ARCHIVED }
    }

    /** 回到前台（DeadlinerApp.swift:203-205）：后台期间到期的已完成任务被自动归档。 */
    @Test
    fun activationRunsAutoArchive() = runBlocking {
        val uid = model.taskCommands.save(TaskDraft(title = "示例：后台期间到期"))
        model.taskCommands.toggleComplete(uid)
        waitUntil { model.taskList.tasks.value.any { it.id == uid } }
        model.settings.putBoolean(AutoArchive.ENABLED_KEY, true)
        // 默认 7 天：完成后 7.9 天不归档，8 天才归档（02 §14）。
        model.onActivated(Instant.now().plusSeconds(7 * 86400L + 22 * 3600L))
        delay(200)
        assertEquals(TaskState.COMPLETED, core.database.tasks.find(uid)?.state)
        model.onActivated(Instant.now().plusSeconds(8 * 86400L + 60))
        waitUntil { core.database.tasks.find(uid)?.state == TaskState.ARCHIVED }
        waitUntil { model.taskList.tasks.value.none { it.id == uid } }
    }

    /** 回到前台时全部刷新：别处（CLI、同步）直接写入、没有经过本模型的数据也会显示出来。 */
    @Test
    fun activationRefreshesWritesFromElsewhere() = runBlocking {
        model.taskList.start()
        waitUntil { !model.taskList.isLoading.value }
        val elsewhere = TaskCommands(core.database) {}
        val uid = elsewhere.save(TaskDraft(title = "示例：CLI 写入"))
        delay(200)
        assertTrue(model.taskList.tasks.value.none { it.id == uid }, "别处写入不会自动刷新")
        model.onActivated()
        waitUntil { model.taskList.tasks.value.any { it.id == uid } }
    }
}
