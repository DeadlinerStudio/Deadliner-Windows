package com.deadliner.windows.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.datepicker.DatePickerBounds
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath
import com.deadliner.windows.ui.datepicker.DeadlinerDatePicker
import com.deadliner.windows.ui.datepicker.DeadlinerDatePickerPanel
import com.deadliner.windows.ui.tasks.TaskSheetsHost
import com.deadliner.windows.ui.tasks.detail.TaskDetailSheet
import com.deadliner.windows.ui.tasks.editor.FocusStartSectionContent
import com.deadliner.windows.ui.tasks.editor.LocalFocusStartSection
import com.deadliner.windows.ui.tasks.editor.LocalRunningFocus
import com.deadliner.windows.ui.tasks.editor.RunningFocus
import com.deadliner.windows.ui.tasks.editor.TaskEditorSheet
import com.deadliner.windows.ui.tasks.editor.loadEditorCategories
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 编辑器、详情、日期面板的关键交互（按键规则、保存防重复、子任务写库、详情 → 编辑）。
 * 数据都在临时库里（TestCore）。
 */
@OptIn(ExperimentalTestApi::class)
class EditorBehaviorTest {
    private lateinit var core: DesktopCoreContainer
    private lateinit var commands: TaskCommands
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
        commands = TaskCommands(core.database, copyToClipboard = {}) {}
    }

    @AfterTest
    fun tearDown() {
        core.close()
        Strings.language = previousLanguage
    }

    /** 主题 + 模态层。[rootLocals] 提供在模态层之外（同主窗口根部，如 04 号模块的专注状态），弹窗内容也能读到。 */
    @Composable
    private fun Themed(rootLocals: Array<ProvidedValue<*>> = emptyArray(), content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            CompositionLocalProvider(*rootLocals) {
                ModalLayer(SheetHostState(), content = content)
            }
        }
    }

    private fun save(draft: TaskDraft): String = runBlocking { commands.save(draft) }

    private fun draft(id: String): TaskDraft? = runBlocking { commands.draft(id) }

    /** 编辑器：保存成功后记下任务 id，关闭时计数。 */
    private class EditorProbe {
        var open by mutableStateOf(true)
        var closed = 0
        var savedId: String? = null
    }

    private fun ComposeUiTest.showEditor(initial: TaskDraft): EditorProbe {
        val probe = EditorProbe()
        setContent {
            Themed {
                if (probe.open) {
                    TaskEditorSheet(
                        initialDraft = initial,
                        commands = commands,
                        loadCategories = { loadEditorCategories(core.database) },
                        onClose = {
                            probe.closed++
                            probe.open = false
                        },
                        onSavedTask = { probe.savedId = it },
                    )
                }
            }
        }
        waitForIdle()
        return probe
    }

    @Test
    fun enterInTitleSavesNewTask() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(TaskDraft())
        val title = onNodeWithContentDescription("任务名称")
        title.requestFocus()
        title.performTextInput("买牛奶")
        title.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }
        val saved = assertNotNull(draft(assertNotNull(probe.savedId)))
        assertEquals("买牛奶", saved.title)
        assertTrue(saved.subtasks.isEmpty())
    }

    @Test
    fun enterInAddSubtaskFieldOnlyAddsAndCtrlEnterSaves() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(TaskDraft(title = "整理房间"))
        val add = onNodeWithContentDescription("添加子任务")
        add.requestFocus()
        add.performTextInput("  第一步 ")
        add.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(0, probe.closed, "Enter in the add-subtask field must not save")
        assertEquals(1, onAllNodesWithContentDescription("子任务").fetchSemanticsNodes().size)
        // 没回车的文字随保存一起写入（Mac :134 先 addSubtask 再保存）。
        add.performTextInput("第二步")
        add.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }
        val saved = assertNotNull(draft(assertNotNull(probe.savedId)))
        assertEquals(listOf("第一步", "第二步"), saved.subtasks.map { it.content })
    }

    @Test
    fun saveButtonCommitsPendingSubtaskText() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(TaskDraft(title = "写周报"))
        val add = onNodeWithContentDescription("添加子任务")
        add.requestFocus()
        add.performTextInput("列提纲")
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }
        assertEquals(listOf("列提纲"), assertNotNull(draft(assertNotNull(probe.savedId))).subtasks.map { it.content })
    }

    @Test
    fun emptyTitleDisablesSaveAndEscapeCancels() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(TaskDraft(title = "   "))
        onNodeWithText("保存").assertIsNotEnabled()
        val title = onNodeWithContentDescription("任务名称")
        title.requestFocus()
        title.performKeyInput { pressKey(Key.Enter) }
        title.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals(0, probe.closed)
        title.performTextInput("x")
        onNodeWithText("保存").assertIsEnabled()
        title.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(1, probe.closed)
        assertNull(probe.savedId)
    }

    @Test
    fun deleteExistingTaskAfterConfirmation() = runDesktopComposeUiTest(900, 800) {
        val id = save(TaskDraft(title = "旧任务"))
        val probe = showEditor(assertNotNull(draft(id)))
        onNodeWithText("编辑任务").assertExists()
        onNodeWithText("删除任务").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("确定要删除这个任务吗？").assertExists()
        onNodeWithText("删除").performClick()
        waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }
        assertNull(draft(id))
    }

    @Test
    fun editingSubtasksReordersAndRemoves() = runDesktopComposeUiTest(900, 800) {
        val subtasks = listOf(TaskDraft.Subtask("a", "一", false), TaskDraft.Subtask("b", "二", false), TaskDraft.Subtask("c", "三", false))
        val id = save(TaskDraft(title = "排序", subtasks = subtasks))
        val probe = showEditor(assertNotNull(draft(id)))
        onAllNodesWithContentDescription("下移")[0].performScrollTo().performClick()
        onAllNodesWithContentDescription("删除子任务")[2].performScrollTo().performClick()
        onAllNodesWithContentDescription("标记完成")[0].performScrollTo().performClick()
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }
        val saved = assertNotNull(draft(id)).subtasks
        assertEquals(listOf("二", "一"), saved.map { it.content })
        assertEquals(listOf(true, false), saved.map { it.isCompleted })
    }

    @Test
    fun detailTogglesAndAddsSubtasksInDatabase() = runDesktopComposeUiTest(900, 800) {
        val id = save(TaskDraft(title = "详情任务", dueAt = Instant.now().plusSeconds(86_400), subtasks = listOf(TaskDraft.Subtask("s1", "第一步", false))))
        val item = assertNotNull(runBlocking { commands.item(id) })
        var edits = 0
        setContent {
            Themed {
                TaskDetailSheet(
                    taskId = id, item = item, itemResolved = true, category = null, commands = commands,
                    forwardProgress = false, detailedRemaining = true,
                    onEdit = { edits++ }, onShare = {}, onAddToCalendar = {}, onClose = {},
                )
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("添加子任务").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("子任务（已完成 0 / 1）").assertExists()
        onNodeWithText("第一步").performClick()
        waitUntil(timeoutMillis = 10_000) { draft(id)?.subtasks?.firstOrNull()?.isCompleted == true }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("子任务（已完成 1 / 1）").isNotEmpty() }
        val add = onNodeWithContentDescription("添加子任务")
        add.requestFocus()
        add.performTextInput("第二步")
        add.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 10_000) { draft(id)?.subtasks?.size == 2 }
        assertEquals(listOf("第一步", "第二步"), assertNotNull(draft(id)).subtasks.map { it.content })
        assertEquals(0, edits, "Enter in the add-subtask field must not open the editor")
        // Ctrl+Enter = 主按钮「编辑」（汇总 A16）。
        add.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(1, edits)
    }

    private fun ComposeUiTest.onAllNodesWithText(text: String) = onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes()

    // MARK: - 写库进行中（审查修正：Mac 同步写库，第二次按键看到的已是写完的状态，取消也打断不了写入）

    /**
     * 在数据库线程上先排一个卡住的任务：之后的读写都排在它后面，直到 [release]（模拟写库慢）。
     * 用 Core 的那条线程本身（SQLite 驱动按线程分连接，换线程不行）；[close] 时一定放开。
     */
    private class DbGate : AutoCloseable {
        private val latch = CountDownLatch(1)

        init {
            CoreDispatchers.db.executor.execute { latch.await(30, TimeUnit.SECONDS) }
        }

        fun release() = latch.countDown()

        override fun close() = release()
    }

    @Test
    fun cancelIsIgnoredWhileSavingAndTheSaveCompletes() = runDesktopComposeUiTest(900, 800) {
        var changes = 0
        commands = TaskCommands(core.database, copyToClipboard = {}) { changes++ }
        val probe = showEditor(TaskDraft(title = "慢保存"))
        DbGate().use { gate ->
            onNodeWithText("保存").performClick()
            waitForIdle()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("取消").performClick()
            waitForIdle()
            assertEquals(0, probe.closed, "Esc / 取消 must not interrupt a save in progress")
            gate.release()
            waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }
        }
        assertEquals("慢保存", assertNotNull(draft(assertNotNull(probe.savedId))).title)
        assertEquals(1, changes)
    }

    @Test
    fun saveFinishesAndRefreshesEvenIfTheEditorIsRemovedMeanwhile() = runDesktopComposeUiTest(900, 800) {
        var changes = 0
        commands = TaskCommands(core.database, copyToClipboard = {}) { changes++ }
        val probe = showEditor(TaskDraft(title = "切页时保存"))
        DbGate().use { gate ->
            onNodeWithText("保存").performClick()
            waitForIdle()
            probe.open = false // 宿主关掉了编辑器（如切到别的页面）
            waitForIdle()
            gate.release()
            waitUntil(timeoutMillis = 10_000) { changes == 1 }
        }
        waitUntil(timeoutMillis = 10_000) { probe.savedId != null }
        assertNotNull(draft(assertNotNull(probe.savedId)))
        assertEquals(0, probe.closed, "a removed editor must not call onClose (it could close a newer editor)")
    }

    @Test
    fun lockedEditorClosesOnEscape() = runDesktopComposeUiTest(900, 800) {
        val id = save(TaskDraft(title = "专注中"))
        val initial = assertNotNull(draft(id))
        var closed by mutableStateOf(0)
        setContent {
            Themed(arrayOf(LocalRunningFocus provides RunningFocus(id, isHabit = false))) {
                if (closed == 0) {
                    TaskEditorSheet(initial, commands, { loadEditorCategories(core.database) }, onClose = { closed++ })
                }
            }
        }
        waitForIdle()
        onNodeWithText("正在专注这个任务，结束专注后才能编辑").assertExists()
        onNodeWithText("保存").assertIsNotEnabled()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun sheetFocusesTheCardWhenTheInitialTargetIsDisabled() = runDesktopComposeUiTest(900, 800) {
        var dismissed = 0
        setContent {
            Themed {
                val target = remember { FocusRequester() }
                DeadlinerSheet("Sheet", onDismissRequest = { dismissed++ }, initialFocus = target) {
                    DeadlinerTextField("x", {}, enabled = false, focusRequester = target)
                }
            }
        }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun focusSectionInTheEditorCanCloseIt() = runDesktopComposeUiTest(900, 800) {
        val id = save(TaskDraft(title = "开始专注"))
        val initial = assertNotNull(draft(id))
        var closed by mutableStateOf(0)
        var calls = emptyList<Pair<Boolean, Boolean>>()
        val section: FocusStartSectionContent = { _, _, onStarted, onDismiss ->
            Text("开始", Modifier.clickable {
                calls = calls + ((onStarted != null) to (onDismiss != null))
                onDismiss?.invoke()
            })
        }
        setContent {
            Themed(arrayOf(LocalFocusStartSection provides section)) {
                if (closed == 0) {
                    TaskEditorSheet(initial, commands, { loadEditorCategories(core.database) }, onClose = { closed++ })
                }
            }
        }
        waitForIdle()
        onNodeWithText("开始").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf(false to true), calls, "the editor passes no onStarted but a dismiss (Mac FocusTimerViews.swift:50)")
        assertEquals(1, closed)
    }

    @Test
    fun detailRepeatedEnterAddsTheSubtaskOnceAndKeepsNewTyping() = runDesktopComposeUiTest(900, 800) {
        val id = save(TaskDraft(title = "连按回车"))
        val item = assertNotNull(runBlocking { commands.item(id) })
        var writes = 0
        setContent {
            Themed {
                TaskDetailSheet(
                    taskId = id, item = item, itemResolved = true, category = null, commands = commands,
                    forwardProgress = false, detailedRemaining = true,
                    onEdit = {}, onShare = {}, onAddToCalendar = {}, onClose = {}, onWritten = { writes++ },
                )
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("添加子任务").fetchSemanticsNodes().isNotEmpty() }
        val add = onNodeWithContentDescription("添加子任务")
        add.requestFocus()
        add.performTextInput("第一步")
        DbGate().use { gate ->
            add.performKeyInput {
                pressKey(Key.Enter)
                pressKey(Key.Enter)
            }
            waitForIdle()
            add.performTextInput("第二")
            gate.release()
            waitUntil(timeoutMillis = 10_000) { writes >= 1 }
        }
        waitForIdle()
        assertEquals(1, writes)
        assertEquals(listOf("第一步"), assertNotNull(draft(id)).subtasks.map { it.content })
        add.assert(hasText("第二"))
    }

    @Test
    fun detailDoubleClickOnASubtaskTogglesTwice() = runDesktopComposeUiTest(900, 800) {
        val id = save(TaskDraft(title = "连点勾选", subtasks = listOf(TaskDraft.Subtask("s1", "第一步", false))))
        val item = assertNotNull(runBlocking { commands.item(id) })
        var writes = 0
        setContent {
            Themed {
                TaskDetailSheet(
                    taskId = id, item = item, itemResolved = true, category = null, commands = commands,
                    forwardProgress = false, detailedRemaining = true,
                    onEdit = {}, onShare = {}, onAddToCalendar = {}, onClose = {}, onWritten = { writes++ },
                )
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("第一步").isNotEmpty() }
        DbGate().use { gate ->
            onNodeWithText("第一步").performClick()
            onNodeWithText("子任务（已完成 1 / 1）").assertExists() // 先改在界面上
            onNodeWithText("第一步").performClick()
            gate.release()
            waitUntil(timeoutMillis = 10_000) { writes == 2 }
        }
        assertEquals(false, assertNotNull(draft(id)).subtasks.single().isCompleted)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("子任务（已完成 0 / 1）").isNotEmpty() }
    }

    @Test
    fun detailWriteCompletesAfterTheDetailCloses() = runDesktopComposeUiTest(900, 800) {
        var changes = 0
        commands = TaskCommands(core.database, copyToClipboard = {}) { changes++ }
        val id = save(TaskDraft(title = "关掉详情"))
        changes = 0
        val item = assertNotNull(runBlocking { commands.item(id) })
        var show by mutableStateOf(true)
        setContent {
            Themed {
                if (show) {
                    TaskDetailSheet(
                        taskId = id, item = item, itemResolved = true, category = null, commands = commands,
                        forwardProgress = false, detailedRemaining = true,
                        onEdit = {}, onShare = {}, onAddToCalendar = {}, onClose = { show = false },
                    )
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("添加子任务").fetchSemanticsNodes().isNotEmpty() }
        val add = onNodeWithContentDescription("添加子任务")
        add.requestFocus()
        add.performTextInput("关之前加的")
        DbGate().use { gate ->
            add.performKeyInput { pressKey(Key.Enter) }
            onRoot().performKeyInput { pressKey(Key.Escape) } // 「关闭」
            waitForIdle()
            assertEquals(false, show)
            gate.release()
            waitUntil(timeoutMillis = 10_000) { changes == 1 }
        }
        assertEquals(listOf("关之前加的"), assertNotNull(draft(id)).subtasks.map { it.content })
    }

    @Test
    fun detailShowsMissingStateWithoutEdit() = runDesktopComposeUiTest(900, 800) {
        setContent {
            Themed {
                TaskDetailSheet(
                    taskId = "missing", item = null, itemResolved = true, category = null, commands = commands,
                    forwardProgress = false, detailedRemaining = true,
                    onEdit = {}, onShare = {}, onAddToCalendar = {}, onClose = {},
                )
            }
        }
        waitForIdle()
        onNodeWithText("任务已不存在").assertExists()
        onNodeWithText("可能已在其他设备上删除。").assertExists()
        onNodeWithText("关闭").assertExists()
        onNodeWithText("编辑").assertDoesNotExist()
    }

    @Test
    fun detailEditOpensEditorAfterDetailCloses() = runDesktopComposeUiTest(1000, 800) {
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        val model = AppModel(settings, core, InMemoryCredentialStore())
        try {
            val id = runBlocking { model.taskCommands.save(TaskDraft(title = "从详情编辑")) }
            model.page = Page.TASKS
            model.taskList.detail = TaskListStore.DetailRequest(id)
            setContent {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    ModalLayer(model.sheets) { TaskSheetsHost(model) }
                }
            }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("编辑").isNotEmpty() }
            onNodeWithText("编辑").performClick()
            waitUntil(timeoutMillis = 10_000) { model.taskList.editor != null }
            assertNull(model.taskList.detail)
            assertEquals(id, model.taskList.editor?.draft?.id)
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("编辑任务").isNotEmpty() }
            onNodeWithText("任务详情").assertDoesNotExist()
            // 切到别的页面：弹窗随页面消失（Mac 挂在任务页 / 今天页上）。
            model.page = Page.HABITS
            waitUntil(timeoutMillis = 10_000) { model.taskList.editor == null }
        } finally {
            model.close()
        }
    }

    @Test
    fun hostShowsCardDeleteConfirmation() = runDesktopComposeUiTest(1000, 800) {
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        val model = AppModel(settings, core, InMemoryCredentialStore())
        try {
            val id = runBlocking { model.taskCommands.save(TaskDraft(title = "卡片删除")) }
            model.page = Page.TODAY
            model.taskList.pendingDelete = assertNotNull(runBlocking { model.taskCommands.item(id) })
            setContent {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    ModalLayer(model.sheets) { TaskSheetsHost(model) }
                }
            }
            waitForIdle()
            onNodeWithText("确定要删除「卡片删除」吗？").assertExists()
            onNodeWithText("删除").performClick()
            waitUntil(timeoutMillis = 10_000) { runBlocking { model.taskCommands.draft(id) } == null }
            assertNull(model.taskList.pendingDelete)
        } finally {
            model.close()
        }
    }

    // MARK: - 日期面板

    private val zone = ZoneOffset.ofHours(1)
    private val now = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, zone)

    @Test
    fun englishQuickDatesWrapInsidePanelWithoutMovingCalendarOffScreen() = runDesktopComposeUiTest(460, 520) {
        Strings.language = AppLanguage.EN
        var value by mutableStateOf<ZonedDateTime?>(now)
        var closed = false
        setContent {
            DeadlinerTheme(AppearancePrefs()) {
                DeadlinerDatePickerPanel(
                    selection = value, onSelectionChange = { value = it }, mode = DatePickerMode.DATE_AND_TIME,
                    bounds = DatePickerBounds.UNBOUNDED, allowsNone = true, defaultValue = { now }, now = now,
                    onClose = { closed = true }, modifier = Modifier.testTag("panel"),
                )
            }
        }
        val panel = onNodeWithTag("panel").fetchSemanticsNode().boundsInRoot
        fun verifyInside(label: String) {
            val bounds = onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width > 0 && bounds.height > 0 && bounds.left >= panel.left && bounds.right <= panel.right &&
                bounds.top >= panel.top && bounds.bottom <= panel.bottom, "$label outside $panel at $bounds")
        }
        for (quick in DeadlinerDateMath.QuickDay.entries) verifyInside(quick.title)
        listOf("No time", "9:00", "23:59", "Done").forEach(::verifyInside)
        onNodeWithText("Next Monday").performClick()
        assertEquals(now.toLocalDate().plusDays(6), value?.toLocalDate())
        onNodeWithText("No time").performClick()
        assertNull(value)
        assertTrue(closed)
    }

    @Test
    fun shortEnglishPanelCanReachAndConfirmTheTime() = runDesktopComposeUiTest(360, 285) {
        Strings.language = AppLanguage.EN
        var value by mutableStateOf<ZonedDateTime?>(now)
        var closed = false
        setContent {
            DeadlinerTheme(AppearancePrefs()) {
                DeadlinerDatePickerPanel(
                    selection = value, onSelectionChange = { value = it }, mode = DatePickerMode.DATE_AND_TIME,
                    bounds = DatePickerBounds.UNBOUNDED, allowsNone = true, defaultValue = { now }, now = now,
                    onClose = { closed = true },
                )
            }
        }
        onNodeWithText("Next Monday").assertIsDisplayed().performClick()
        onNodeWithText("18:00").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithText("Done").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(closed)
        assertEquals(now.toLocalDate().plusDays(6), value?.toLocalDate())
        assertEquals(18, value?.hour)
        assertEquals(0, value?.minute)
    }

    @Test
    fun panelTimeFieldParsesAndEnterClosesWithoutSubmittingSheet() = runDesktopComposeUiTest(900, 800) {
        var selection by mutableStateOf<ZonedDateTime?>(now.plusDays(1).withHour(23).withMinute(59))
        var open by mutableStateOf(true)
        var closes = 0
        var primary = 0
        var dismissed = 0
        setContent {
            Themed {
                DeadlinerSheet("Sheet", onDismissRequest = { dismissed++ }, onPrimary = { primary++ }) {
                    if (open) {
                        DeadlinerDatePickerPanel(
                            selection = selection, onSelectionChange = { selection = it }, mode = DatePickerMode.DATE_AND_TIME,
                            bounds = DatePickerBounds.UNBOUNDED, allowsNone = true, defaultValue = { now }, now = now,
                            onClose = {
                                closes++
                                open = false
                            },
                        )
                    }
                }
            }
        }
        fun reopen() {
            open = true
            waitForIdle()
        }

        // （面板在这里直接放在弹窗里：Esc 会先被弹窗的预处理拿走；真实的弹出层里 Esc 见下一个用例。）
        fun typeTime(text: String, key: Key) {
            reopen()
            val time = onNodeWithContentDescription("时间，时:分")
            time.requestFocus()
            time.performTextClearance()
            time.performTextInput(text)
            time.performKeyInput { pressKey(key) }
            waitForIdle()
        }
        for ((typed, expected) in listOf("9" to (9 to 0), "930" to (9 to 30), "0930" to (9 to 30), "9:30" to (9 to 30), "9：30" to (9 to 30), "9.30" to (9 to 30))) {
            typeTime(typed, Key.Enter)
            val value = assertNotNull(selection)
            assertEquals(expected, value.hour to value.minute, "typed '$typed'")
            assertEquals(0, value.second)
        }
        assertEquals(6, closes)
        assertEquals(0, primary, "Enter in the panel must not reach the sheet")
        // 无法解析：不改选择。
        typeTime("25:00", Key.Enter)
        assertEquals(9 to 30, selection!!.hour to selection!!.minute)
        assertEquals(7, closes)
        assertEquals(0, dismissed)
        // 快捷日期保留时分、不关面板；常用时间；「不设时间」清空并关闭。
        reopen()
        onNodeWithText("本周末").performClick().assertIsSelected()
        val selectedDay = DeadlinerDateMath.label(checkNotNull(selection), DatePickerMode.DATE, now)
        onNodeWithContentDescription(selectedDay).assertIsSelected()
        assertEquals(now.toLocalDate().plusDays(4), selection!!.toLocalDate())
        assertEquals(9 to 30, selection!!.hour to selection!!.minute)
        onNodeWithText("23:59").performClick()
        onNode(hasText("23:59") and isSelected()).assertExists()
        assertEquals(23 to 59, selection!!.hour to selection!!.minute)
        assertEquals(7, closes)
        onNodeWithText("不设时间").assertIsNotSelected().performClick()
        assertNull(selection)
        assertEquals(8, closes)
        assertEquals(0, primary)
    }

    @Test
    fun fieldOpensPopupAndEscapeClosesOnlyThePopup() = runDesktopComposeUiTest(900, 800) {
        var selection by mutableStateOf<ZonedDateTime?>(null)
        var dismissed = 0
        setContent {
            Themed {
                DeadlinerSheet("Sheet", onDismissRequest = { dismissed++ }, onPrimary = {}) {
                    Text("body")
                    DeadlinerDatePicker(selection, { selection = it }, zone = zone, defaultValue = { now })
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription("未设置").performClick()
        waitForIdle()
        onNodeWithText("本周末").assertExists()
        // 没有值时点日期：用默认值的时分。
        onNodeWithText("12").performClick()
        val picked = assertNotNull(selection)
        assertEquals(12, picked.dayOfMonth)
        assertEquals(21 to 30, picked.hour to picked.minute)
        // Esc 只关弹出层，不提交时间框里没确认的文字。
        val time = onNodeWithContentDescription("时间，时:分")
        time.requestFocus()
        time.performTextClearance()
        time.performTextInput("7")
        time.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("本周末").assertDoesNotExist()
        assertEquals(0, dismissed)
        assertEquals(21 to 30, selection!!.hour to selection!!.minute)
    }
}
