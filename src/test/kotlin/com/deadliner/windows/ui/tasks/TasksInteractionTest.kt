package com.deadliner.windows.ui.tasks

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 任务页的交互（02 验收清单「任务列表」「多选」）。在临时库上跑完整的主窗口内容。 */
@OptIn(ExperimentalTestApi::class)
class TasksInteractionTest {
    private val core = TestCore.open()
    @Volatile private var copiedLink: String? = null
    private val model = AppModel(
        SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore(),
        copyShareToClipboard = { copiedLink = it },
    )
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        CardSweepPlayed.enabled = false
        model.page = Page.TASKS
        model.taskList.start()
    }

    @AfterTest
    fun tearDown() {
        CardSweepPlayed.enabled = true
        Strings.language = previousLanguage
        model.close()
        core.close()
    }

    private fun ComposeUiTest.show() {
        setContent {
            CompositionLocalProvider(LocalClock provides ReferenceShots.exportClock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { MainContent(model, AppearancePrefs()) }
            }
        }
    }

    /** 写入几条进行中的任务（截止 = 导出时刻 + 1～N 天），返回 id。 */
    private fun seed(vararg titles: String, starred: Set<String> = emptySet()): List<String> = runBlocking {
        val base = ReferenceShots.exportClock.instant()
        titles.mapIndexed { index, title ->
            model.taskCommands.save(TaskDraft(title = title, dueAt = base.plusSeconds(86_400L * (index + 1)), isStarred = title in starred))
        }
    }

    private fun ComposeUiTest.card(id: String): SemanticsNodeInteraction = onNodeWithTag(TaskTags.card(id))

    private fun ComposeUiTest.waitForCard(id: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { card(id).assertExists() }.isSuccess }

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText(text).assertExists() }.isSuccess }

    @Test
    fun androidShareRequiresConfirmationBeforeCopying() = runDesktopComposeUiTest(width = 1100, height = 780) {
        val id = seed("Windows task").single()
        show()
        waitForCard(id)
        card(id).performMouseInput { rightClick(center) }
        waitForText("复制 Android v6 链接…")
        onNodeWithText("复制 Android v6 链接…").performClick()
        waitForText("只分享任务标题、截止时间（精确到分钟）和备注。开始时间、星标、分类和子任务不会传递。")
        clickDialogButton("取消")
        waitForIdle()
        assertNull(model.taskCommands.lastCopiedShareLink)
        assertNull(copiedLink)

        card(id).performMouseInput { rightClick(center) }
        waitForText("复制 Android v6 链接…")
        onNodeWithText("复制 Android v6 链接…").performClick()
        waitForText("复制 Android v6 链接")
        clickDialogButton("复制")
        waitUntil(timeoutMillis = 5_000) { copiedLink?.contains("?v=6&") == true }
        assertEquals("Windows task", TaskShareLink.decode(checkNotNull(copiedLink)).title)
        assertEquals(copiedLink, model.taskCommands.lastCopiedShareLink)
    }

    @Test
    fun detailMenuRequiresADateForAndroidButStillCopiesTheDefaultLink() = runDesktopComposeUiTest(width = 1100, height = 780) {
        val id = runBlocking { model.taskCommands.save(TaskDraft(title = "Undated")) }
        show()
        waitForCard(id)
        runOnIdle { model.taskList.detail = TaskListStore.DetailRequest(id) }
        waitForText("任务详情")
        onNodeWithContentDescription("复制分享链接或添加到日历").performClick()
        waitForText("复制 Android v6 链接…")
        onNodeWithText("复制 Android v6 链接…").assertIsNotEnabled()
        onNodeWithText("复制分享链接").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { copiedLink?.contains("?v=1&") == true }
        assertEquals("Undated", TaskShareLink.decode(checkNotNull(copiedLink)).title)
    }

    /** 批量栏里的按钮（侧栏也有「归档」，按祖先限定）。 */
    private fun ComposeUiTest.bar(label: String): SemanticsNodeInteraction =
        onNode(hasText(label) and hasAnyAncestor(hasTestTag(TaskTags.BATCH_BAR)))

    private fun state(id: String): TaskState? = runBlocking { model.taskCommands.currentState(id) }

    /** 对话框里的按钮与页面上的同名按钮并存时，取最上层（最后组合）的那个。 */
    private fun ComposeUiTest.clickDialogButton(label: String) {
        val nodes = onAllNodes(hasText(label) and hasClickAction())
        val count = nodes.fetchSemanticsNodes().size
        require(count > 0) { "no button $label" }
        nodes[count - 1].performClick()
    }

    @Test
    fun cardClickOpensDetailOrEditorBySetting() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("写周报")
        show()
        waitForCard(a)
        card(a).performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.detail == TaskListStore.DetailRequest(a) }
        assertNull(model.taskList.editor)

        model.taskList.detail = null
        model.settings.putBoolean(TaskDisplaySettings.TAP_OPENS_DETAIL_KEY, false)
        waitForIdle()
        card(a).performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor?.draft?.title == "写周报" }
        assertNull(model.taskList.detail)
    }

    @Test
    fun startingFocusClosesDetailAndLocksItsEditsOnReopen() = runDesktopComposeUiTest(1280, 760) {
        val id = runBlocking {
            model.taskCommands.save(TaskDraft(title = "专注任务", subtasks = listOf(TaskDraft.Subtask("step", "检查收件箱", false))))
        }
        model.focusTimer.start()
        show()
        waitForCard(id)
        card(id).performClick()
        waitForText("开始专注")
        onNodeWithText("开始专注").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.detail == null && model.focusTimer.state.value.running?.targetId == id }
        assertTrue(model.focusWindowOpen)
        runOnIdle { model.closeFocusTimerWindow() }
        card(id).performClick()
        waitForText("正在专注这个任务，结束专注后才能修改")
        onNodeWithContentDescription("标星（置顶到列表前面）").assertIsNotEnabled()
        onNodeWithContentDescription("完成").assertIsNotEnabled()
        onNodeWithText("编辑").assertIsNotEnabled()
        onNodeWithText("检查收件箱").assertIsNotEnabled()
        onNodeWithContentDescription("添加子任务").assertIsNotEnabled()
        val draft = runBlocking { model.taskCommands.draft(id) }!!
        assertTrue(!draft.isStarred && !draft.subtasks.single().isCompleted)
        assertEquals(TaskState.ACTIVE, core.database.tasks.find(id)?.state)
    }

    @Test
    fun editorSelectsCreatedCategoryAndReloadsAfterManagement() = runDesktopComposeUiTest(1280, 760) {
        model.taskList.editor = TaskListStore.EditorRequest(TaskDraft(title = "分类联动"))
        show()
        waitForText("管理分类…")
        onNodeWithText("新建").performScrollTo().performClick()
        onNodeWithContentDescription("名称").performTextInput("直接新建")
        clickDialogButton("保存")
        waitForText("直接新建")
        onNodeWithText("直接新建").assertIsSelected()

        onNodeWithText("管理分类…").performScrollTo().performClick()
        onNodeWithContentDescription("新建分类").performClick()
        onNodeWithContentDescription("名称").performTextInput("管理中新建")
        clickDialogButton("保存")
        waitForText("管理中新建")
        clickDialogButton("完成")
        waitUntil(timeoutMillis = 5_000) { model.editorManageCategories == null }
        onNodeWithText("直接新建").assertIsSelected()
        onNodeWithText("管理中新建").performScrollTo().performClick()
        onNodeWithText("管理中新建").assertIsSelected()
        clickDialogButton("保存")
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor == null }
        val selected = runBlocking { model.categoryCommands.list().single { it.name == "管理中新建" } }
        val saved = runBlocking { model.taskCommands.draft(core.database.tasks.list().single().uid) }
        assertEquals(selected.id, saved?.categoryId)
    }

    @Test
    fun ctrlClickEntersSelectionAndEscapeLeaves() = runDesktopComposeUiTest(1280, 760) {
        val (a, b) = seed("甲", "乙")
        show()
        waitForCard(b)
        onNodeWithText("2 个任务").assertExists()
        onNodeWithTag(TaskTags.MOTTO).assertExists()

        card(a).performKeyInput { keyDown(Key.CtrlLeft) }
        card(a).performMouseInput { click(center) }
        card(a).performKeyInput { keyUp(Key.CtrlLeft) }
        waitForIdle()
        assertNull(model.taskList.detail, "Ctrl+点按只选中，不打开")
        onNodeWithText("已选 1 个").assertExists()
        onNodeWithTag(TaskTags.BATCH_BAR).assertExists()
        // 多选时不显示鼓励语。
        onNodeWithTag(TaskTags.MOTTO).assertDoesNotExist()

        // 多选中普通点按也是切换选中。
        card(b).performClick()
        onNodeWithText("已选 2 个").assertExists()
        card(a).performClick()
        onNodeWithText("已选 1 个").assertExists()

        onNodeWithTag(TaskTags.BATCH_BAR).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(TaskTags.BATCH_BAR).assertDoesNotExist()
        onNodeWithText("2 个任务").assertExists()
        onNodeWithTag(TaskTags.MOTTO).assertExists()
    }

    @Test
    fun batchBarCompletesArchivesAndDeletesAfterConfirmation() = runDesktopComposeUiTest(1280, 760) {
        val (a, b, c) = seed("甲", "乙", "丙")
        show()
        waitForCard(c)

        onNodeWithTag(TasksHeaderTags.SELECT).performClick()
        onNodeWithText("已选 0 个").assertExists()
        bar("完成").assertIsNotEnabled()
        bar("归档").assertIsNotEnabled()
        bar("删除").assertIsNotEnabled()
        card(a).performClick()
        card(b).performClick()
        onNodeWithText("已选 2 个").assertExists()
        bar("归档").assertIsNotEnabled()
        bar("完成 2").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { state(a) == TaskState.COMPLETED && state(b) == TaskState.COMPLETED }
        waitForIdle()
        // 批量操作后退出多选；完成后出现撤销条。
        onNodeWithTag(TaskTags.BATCH_BAR).assertDoesNotExist()
        onNodeWithTag(TaskTags.UNDO_BAR).assertExists()

        onNodeWithTag(TasksHeaderTags.SELECT).performClick()
        waitForCard(a)
        card(a).performClick()
        bar("完成").assertIsNotEnabled()
        bar("归档 1").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { state(a) == TaskState.ARCHIVED }
        waitUntil(timeoutMillis = 5_000) { model.taskList.tasks.value.size == 2 }

        onNodeWithTag(TasksHeaderTags.SELECT).performClick()
        bar("全选").performClick()
        onNodeWithText("已选 2 个").assertExists()
        bar("全不选").assertExists()
        bar("删除").assertIsEnabled().performClick()
        waitForText("确定要删除选中的 2 个任务吗？")
        onNodeWithText("启用同步后，删除也会同步到手机。").assertExists()
        // 没有默认按钮：Enter 不删除。
        onNodeWithText("确定要删除选中的 2 个任务吗？").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(2, model.taskList.tasks.value.size)
        clickDialogButton("删除")
        waitUntil(timeoutMillis = 5_000) { model.taskList.tasks.value.isEmpty() }
        waitForIdle()
        onNodeWithTag(TaskTags.BATCH_BAR).assertDoesNotExist()
    }

    /**
     * 多选中开过弹窗再关掉（Esc 或「取消」），Esc 仍能退出多选（Mac `.onExitCommand` 只看页面在不在前台，TaskListView.swift:144）。
     * 弹窗卡片移除后焦点落回窗口根部，页面要重新拿焦点。
     */
    @Test
    fun escapeLeavesSelectionAfterDialogCloses() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("甲", "乙")
        show()
        waitForCard(a)
        for (closeWithEscape in listOf(true, false)) {
            onNodeWithTag(TasksHeaderTags.SELECT).performClick()
            card(a).performClick()
            onNodeWithText("已选 1 个").assertExists()
            bar("删除").performClick()
            waitForText("确定要删除选中的 1 个任务吗？")
            if (closeWithEscape) {
                onNodeWithText("确定要删除选中的 1 个任务吗？").performKeyInput { pressKey(Key.Escape) }
            } else {
                clickDialogButton("取消")
            }
            waitUntil(timeoutMillis = 5_000) { model.sheets.isEmpty }
            waitForIdle()
            // 取消删除不退出多选。
            onNodeWithTag(TaskTags.BATCH_BAR).assertExists()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            onNodeWithTag(TaskTags.BATCH_BAR).assertDoesNotExist()
            onNodeWithText("2 个任务").assertExists()
        }
        assertEquals(TaskState.ACTIVE, state(a))
    }

    /**
     * 批量操作跑在模型的作用域里：点了「完成 N」马上离开任务页（页面的协程作用域随之取消），剩下的照样完成
     * （Mac 是同步循环，一定跑完，TaskListView.swift:238-246）；完成动画整批只播一次。
     * 「正在跑时不开第二批」的确定性用例在 `AppModelTasksTest`。
     */
    @Test
    fun batchFinishesAfterLeavingPageAndCelebratesOnce() = runDesktopComposeUiTest(1280, 760) {
        val ids = seed(*Array(40) { "任务${it + 1}" })
        show()
        waitForCard(ids.first())
        onNodeWithTag(TasksHeaderTags.SELECT).performClick()
        bar("全选").performClick()
        onNodeWithText("已选 40 个").assertExists()
        val celebrationBefore = model.celebration
        bar("完成 40").performClick()
        model.page = Page.CAPTURE
        waitForIdle()
        waitUntil(timeoutMillis = 15_000) { !model.taskBatchRunning }
        assertTrue(ids.all { state(it) == TaskState.COMPLETED }, "离开任务页后批量完成也要跑完")
        assertEquals(celebrationBefore + 1, model.celebration)
        assertNull(model.taskList.actionError)
    }

    @Test
    fun contextMenuStarsAndOpensDeleteConfirmation() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("甲")
        show()
        waitForCard(a)
        card(a).performMouseInput { rightClick(center) }
        waitForText("标记完成")
        onNodeWithText("归档（需先完成或放弃）").assertIsNotEnabled()
        onNodeWithText("标星").performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.tasks.value.single().isStarred }

        card(a).performMouseInput { rightClick(center) }
        waitForText("取消标星")
        onNodeWithText("删除").performClick()
        waitForIdle()
        // 单个删除的确认框由编辑器一侧（TaskSheetsHost）呈现；这里只确认请求已登记。
        assertEquals(a, model.taskList.pendingDelete?.id)
    }

    @Test
    fun subtitleCountsSearchAndFilters() = runDesktopComposeUiTest(1280, 760) {
        seed("写周报", "买菜", "周会", starred = setOf("买菜"))
        show()
        waitForText("3 个任务")
        val search = onNodeWithTag(TasksHeaderTags.SEARCH)
        search.performClick()
        search.performTextInput("周")
        waitForText("2 / 3 个任务")
        search.performTextClearance()
        waitForText("3 个任务")

        onNodeWithContentDescription("只看星标，或按分类、完成时机筛选").performClick()
        onNodeWithText("只看星标").performClick()
        waitForText("1 / 3 个任务")
        assertTrue(model.taskList.starredOnly)
        onNodeWithText("买菜").assertExists()
        onNodeWithText("写周报").assertDoesNotExist()
    }

    @Test
    fun mottoFollowsSettingAndLayoutPickerWritesSetting() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("甲")
        show()
        waitForCard(a)
        onNodeWithTag(TaskTags.MOTTO).assertExists()
        onNodeWithText(MotivationalQuotes.quote(ReferenceShots.exportClock.instant())).assertExists()
        model.settings.putBoolean(MotivationalQuotes.ENABLED_KEY, false)
        waitForIdle()
        onNodeWithTag(TaskTags.MOTTO).assertDoesNotExist()

        onNodeWithContentDescription("双列").performClick()
        waitForIdle()
        assertEquals("double", model.settings.string("cards.layout"))
    }

    @Test
    fun archiveHintShowsMatchesAndOpensArchiveWithQuery() = runDesktopComposeUiTest(1280, 760) {
        val (old, _) = seed("报告初稿", "买菜")
        runBlocking {
            model.taskCommands.toggleComplete(old)
            model.taskCommands.archive(old)
        }
        show()
        waitUntil(timeoutMillis = 5_000) { model.taskList.tasks.value.size == 1 }
        val search = onNodeWithTag(TasksHeaderTags.SEARCH)
        search.performClick()
        search.performTextInput("报告")
        waitForText("归档中还有 1 个匹配的任务")
        onNodeWithText("没有找到匹配的任务").assertExists()
        onNodeWithText("配置同步").assertDoesNotExist()
        onNodeWithText("归档中还有 1 个匹配的任务").performClick()
        waitForIdle()
        assertEquals(Page.ARCHIVE, model.page)
        assertEquals("报告", model.archive.searchText)
        waitForText("报告初稿")
        onNodeWithText("买菜").assertDoesNotExist()
    }

    @Test
    fun setupSyncButtonOnlyWhenSyncDisabled() = runDesktopComposeUiTest(1280, 760) {
        model.syncStatus = SyncStatus.Idle
        show()
        waitForText("暂无任务")
        onNodeWithText("配置同步").assertDoesNotExist()
        model.syncStatus = SyncStatus.Disabled
        waitForText("配置同步")
        onNodeWithText("配置同步").performClick()
        waitForIdle()
        assertEquals(Page.SETTINGS, model.page)
        assertEquals(SettingsCategory.SYNC.storageValue, model.settings.string(SettingsCategory.STORAGE_KEY))
        onNodeWithText(SettingsCategory.SYNC.subtitle, useUnmergedTree = true).assertExists()
    }

    @Test
    fun completingShowsUndoBarAndUndoRestores() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("甲")
        show()
        waitForCard(a)
        card(a).performMouseInput { rightClick(center) }
        waitForText("标记完成")
        onNodeWithText("标记完成").performClick()
        waitUntil(timeoutMillis = 5_000) { state(a) == TaskState.COMPLETED }
        waitForText("已完成「甲」")
        onNodeWithText("撤销").performClick()
        waitUntil(timeoutMillis = 5_000) { state(a) == TaskState.ACTIVE }
        waitForIdle()
        onNodeWithTag(TaskTags.UNDO_BAR).assertDoesNotExist()
    }

    @Test
    fun newTaskAndQuickAddButtonsCallModel() = runDesktopComposeUiTest(1280, 760) {
        show()
        waitForText("暂无任务")
        onNodeWithTag(TasksHeaderTags.NEW_TASK).performClick()
        waitForIdle()
        assertEquals(TaskDraft(), model.taskList.editor?.draft)
        // 编辑器是窗口内模态（遮罩挡住头部条）：先点「取消」关掉、等退出动画结束，再点「快速添加」。
        onNodeWithText("取消").performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor == null && !model.isModalOpen }
        onNodeWithTag(TasksHeaderTags.QUICK_ADD).performClick()
        waitForIdle()
        assertTrue(model.showingQuickAdd)
    }
}
