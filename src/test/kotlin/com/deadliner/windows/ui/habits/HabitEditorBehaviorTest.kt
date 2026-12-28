package com.deadliner.windows.ui.habits

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TimerConflict
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.tasks.editor.FocusStartSectionContent
import com.deadliner.windows.ui.tasks.editor.LocalFocusStartSection
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 习惯编辑器的交互（键盘规则 A16 a、校验、条件行、写库进行中、归档 / 删除、专注）。真实的 AppModel 与临时库。 */
@OptIn(ExperimentalTestApi::class)
class HabitEditorBehaviorTest {
    /** 与编辑器的 `LocalClock`（[ReferenceShots.exportClock]）同一天，开始日期胶囊显示「今天」。 */
    private val today: LocalDate = LocalDate.now(ReferenceShots.exportClock)
    private lateinit var core: DesktopCoreContainer
    private lateinit var model: AppModel
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
        model = TestAppModels.create(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, currentDate = { today })
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        model.close()
        core.close()
    }

    private class Probe {
        var open by mutableStateOf(true)
        var closed = 0
        var savedId: String? = null
    }

    private fun ComposeUiTest.showEditor(
        draft: HabitDraft = HabitDraft(startOn = today),
        section: FocusStartSectionContent? = null,
        onSaved: suspend (String) -> Unit = {},
    ): Probe {
        val probe = Probe()
        setContent {
            CompositionLocalProvider(LocalClock provides ReferenceShots.exportClock, LocalFocusStartSection provides section) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    ModalLayer(SheetHostState()) {
                        if (probe.open) {
                            HabitEditorSheet(
                                model, draft,
                                onClose = {
                                    probe.closed++
                                    probe.open = false
                                },
                                onSaved = {
                                    probe.savedId = it
                                    onSaved(it)
                                },
                            )
                        }
                    }
                }
            }
        }
        waitForIdle()
        return probe
    }

    private fun stored(id: String?): HabitDraft = assertNotNull(runBlocking { model.habitCommands.draft(assertNotNull(id)) })

    private fun existing(draft: HabitDraft): HabitDraft = stored(runBlocking { model.habitCommands.save(draft) })

    private fun ComposeUiTest.awaitClosed(probe: Probe) = waitUntil(timeoutMillis = 10_000) { probe.closed == 1 }

    private val ComposeUiTest.name get() = onNodeWithContentDescription("名称")
    private val ComposeUiTest.save get() = onNodeWithText("保存")

    /** 让数据库线程停住，直到 [release]（同 `EditorBehaviorTest.DbGate`）。 */
    private class DbGate : AutoCloseable {
        private val latch = CountDownLatch(1)

        init {
            CoreDispatchers.db.executor.execute { latch.await(30, TimeUnit.SECONDS) }
        }

        fun release() = latch.countDown()

        override fun close() = release()
    }

    // MARK: - 键盘与保存

    @Test
    fun newHabitStartsFocusedWithSaveDisabledAndNoError() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor()
        onNodeWithText("新建习惯").assertExists()
        name.assertIsFocused()
        save.assertIsNotEnabled()
        onNodeWithText("名称不能为空").assertDoesNotExist()
        onNodeWithText("归档习惯").assertDoesNotExist()
        onNodeWithText("删除习惯").assertDoesNotExist()
        // 空名称时 Enter、Ctrl+Enter 都不做事。
        name.performKeyInput { pressKey(Key.Enter) }
        name.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals(0, probe.closed)
        // 只有空格时才有红字。
        name.performTextInput("  ")
        onNodeWithText("名称不能为空").assertExists()
        save.assertIsNotEnabled()
        name.performTextReplacement("喝水")
        onNodeWithText("名称不能为空").assertDoesNotExist()
        save.assertIsEnabled()
    }

    @Test
    fun enterInTheNameSaves() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor()
        name.performTextInput("喝水")
        name.performKeyInput { pressKey(Key.Enter) }
        awaitClosed(probe)
        val saved = stored(probe.savedId)
        assertEquals("喝水", saved.name)
        assertEquals(today, saved.startOn)
        assertEquals(HabitDraft.ALL_WEEKDAYS, saved.weekdaysMask)
        assertNull(saved.categoryId)
    }

    @Test
    fun enterInTheNoteIsANewLineAndCtrlEnterSaves() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(name = "读书", startOn = today))
        val note = onNodeWithContentDescription("描述")
        note.requestFocus()
        note.performTextInput("第一行")
        note.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(0, probe.closed)
        note.performTextInput("第二行")
        note.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        awaitClosed(probe)
        assertEquals("第一行\n第二行", stored(probe.savedId).note)
    }

    @Test
    fun escapeAndCancelCloseWithoutSaving() = runDesktopComposeUiTest(900, 800) {
        val habit = existing(HabitDraft(name = "跑步", startOn = today))
        val probe = showEditor(habit)
        onNodeWithText("编辑习惯").assertExists()
        name.performTextReplacement("游泳")
        name.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(1, probe.closed)
        probe.open = true
        waitForIdle()
        name.performTextReplacement("游泳")
        onNodeWithText("取消").performClick()
        waitForIdle()
        assertEquals(2, probe.closed)
        assertNull(probe.savedId)
        assertEquals("跑步", stored(habit.id).name)
    }

    /** 点「保存」时，数字框里还没提交的数也要写进去（[com.deadliner.windows.ui.components.PendingEdits]）。 */
    @Test
    fun saveCommitsTheNumberBeingTyped() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(name = "俯卧撑", startOn = today))
        val target = onNodeWithContentDescription("目标次数")
        target.performScrollTo().requestFocus()
        target.performTextReplacement("30")
        save.performClick()
        awaitClosed(probe)
        assertEquals(30, stored(probe.savedId).targetCount)
    }

    /** 不合法的 0 改成 5 后，「保存」按钮要等提交才可用，但 Ctrl+Enter 会先提交再保存。 */
    @Test
    fun ctrlEnterCommitsACorrectedNumberAndSaves() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(name = "俯卧撑", startOn = today))
        val target = onNodeWithContentDescription("目标次数")
        target.performScrollTo().requestFocus()
        target.performTextReplacement("0")
        target.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(0, probe.closed)
        save.assertIsNotEnabled()
        assertNotNull(HabitDraft(name = "俯卧撑", targetCount = 0).validationError).let { onNodeWithText(it).assertExists() }
        target.performTextReplacement("5")
        target.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        awaitClosed(probe)
        assertEquals(5, stored(probe.savedId).targetCount)
    }

    // MARK: - 表单内容

    @Test
    fun colorCategoryAndWeekdaysAreStored() = runDesktopComposeUiTest(900, 800) {
        model.taskList.start()
        waitUntil(timeoutMillis = 10_000) { model.taskList.categories.value.isNotEmpty() }
        val category = model.taskList.categories.value.values.sortedBy { it.sortOrder }[1]
        val probe = showEditor(HabitDraft(name = "背单词", startOn = today))
        onNodeWithContentDescription("颜色 #10B981").performClick().assertIsSelected()
        onNodeWithText("无分类").assertIsSelected()
        onNodeWithText(category.name).performClick().assertIsSelected()
        onNodeWithText("无分类").assertIsNotSelected()
        onNodeWithContentDescription("周二").assertIsSelected().performClick().assertIsNotSelected()
        // 键盘：空格切换。
        val sunday = onNodeWithContentDescription("周日")
        sunday.requestFocus()
        sunday.performKeyInput { pressKey(Key.Spacebar) }
        sunday.assertIsNotSelected()
        // 没有任务编辑器里的「新建」「管理分类…」。
        onNodeWithText("管理分类…").assertDoesNotExist()
        save.performClick()
        awaitClosed(probe)
        val saved = stored(probe.savedId)
        assertEquals("#10B981", saved.colorHex)
        assertEquals(category.id, saved.categoryId)
        assertEquals(0b011_1101, saved.weekdaysMask)
    }

    @Test
    fun rowsFollowTheScheduleTrackingAndReminder() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(name = "复习", startOn = today))
        onNodeWithText("开始日期").assertExists()
        onNodeWithText("结束日期").assertExists()
        onNodeWithContentDescription("周一").assertExists()

        onNodeWithText("一次").performScrollTo().performClick()
        onNodeWithText("日期").assertExists()
        onNodeWithText("开始日期").assertDoesNotExist()
        onNodeWithText("结束日期").assertDoesNotExist()
        onNodeWithContentDescription("周一").assertDoesNotExist()

        onNodeWithText("复习计划").performClick()
        onNodeWithText("按艾宾浩斯遗忘曲线安排复习日期（与手机相同的算法）。").assertExists()
        onNodeWithText("结束日期").assertExists()
        onNodeWithContentDescription("周一").assertDoesNotExist()

        onNodeWithText("目标次数").assertExists()
        onNodeWithText("每次记录").assertDoesNotExist()
        onNodeWithText("计量").performScrollTo().performClick()
        onNodeWithText("目标数量").assertExists()
        onNodeWithText("每次记录").assertExists()
        // 单位可选，在单位框里按 Enter 也可保存。
        save.assertIsEnabled()
        val unit = onNodeWithContentDescription("单位")
        unit.performScrollTo().requestFocus()
        unit.performTextInput("页")
        save.assertIsEnabled()

        onNodeWithText("提醒时间").assertDoesNotExist()
        onNodeWithContentDescription("每天提醒").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("提醒时间").assertExists()
        unit.performScrollTo().requestFocus()
        unit.performKeyInput { pressKey(Key.Enter) }
        awaitClosed(probe)
        val saved = stored(probe.savedId)
        assertEquals(HabitScheduleKind.ALGORITHM, saved.scheduleKind)
        assertEquals(HabitTrackingMode.QUANTITY, saved.trackingMode)
        assertEquals("页", saved.unit)
        assertTrue(saved.reminderEnabled)
    }

    /** 「一次」时结束日期藏起来但仍参与校验（A58～A62 a，照 Mac）。 */
    @Test
    fun hiddenEndDateIsKeptAndStillValidated() = runDesktopComposeUiTest(900, 1200) {
        showEditor(HabitDraft(name = "体检", startOn = today, endOn = today.minusDays(1)))
        onNodeWithText("结束日期不能早于开始日期").assertExists()
        onNodeWithText("一次").performScrollTo().performClick()
        onNodeWithText("结束日期").assertDoesNotExist()
        onNodeWithText("结束日期不能早于开始日期").assertExists()
        save.assertIsNotEnabled()
    }

    @Test
    fun noWeekdaySelectedIsRejected() = runDesktopComposeUiTest(900, 800) {
        showEditor(HabitDraft(name = "拉伸", startOn = today, weekdaysMask = 1))
        save.assertIsEnabled()
        onNodeWithContentDescription("周一").performClick()
        save.assertIsNotEnabled()
        onNodeWithText(assertNotNull(HabitDraft(name = "拉伸", weekdaysMask = 0).validationError)).assertExists()
    }

    // MARK: - 写库进行中与失败

    @Test
    fun cancelIsIgnoredWhileSavingAndOneHabitIsCreated() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(name = "慢保存", startOn = today))
        DbGate().use { gate ->
            save.performClick()
            waitForIdle()
            save.assertIsNotEnabled()
            name.performKeyInput { pressKey(Key.Enter) }
            onRoot().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("取消").performClick()
            waitForIdle()
            assertEquals(0, probe.closed)
            gate.release()
            awaitClosed(probe)
        }
        assertEquals(1, habitCount("慢保存"))
    }

    /** 保存之后的回调还没做完（灵感标记已整理要写库）时，再按「保存」不会多建一个。 */
    @Test
    fun repeatedSaveWhileTheCallbackRunsCreatesOneHabit() = runDesktopComposeUiTest(900, 800) {
        var finish = false
        val probe = showEditor(HabitDraft(name = "回调", startOn = today)) { withTimeout(10_000) { while (!finish) delay(5) } }
        save.performClick()
        waitUntil(timeoutMillis = 10_000) { probe.savedId != null }
        save.assertIsNotEnabled()
        name.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        name.performKeyInput { pressKey(Key.Escape) }
        assertEquals(0, probe.closed)
        finish = true
        awaitClosed(probe)
        assertEquals(1, habitCount("回调"))
    }

    @Test
    fun saveFinishesEvenIfTheEditorIsRemovedMeanwhile() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(name = "切页时保存", startOn = today))
        DbGate().use { gate ->
            save.performClick()
            waitForIdle()
            probe.open = false
            waitForIdle()
            gate.release()
            waitUntil(timeoutMillis = 10_000) { probe.savedId != null }
        }
        assertEquals(1, habitCount("切页时保存"))
        assertEquals(0, probe.closed)
    }

    /** 失败：编辑器留着，红字在表单底部。编辑的习惯已在别处删除时归档失败。 */
    @Test
    fun failedWriteKeepsTheEditorOpenWithTheMessage() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(HabitDraft(id = "missing", name = "不存在", startOn = today))
        onNodeWithText("归档习惯").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("习惯不存在，可能已在其他设备上删除").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, probe.closed)
        save.assertIsEnabled()
    }

    private fun habitCount(name: String): Int = runBlocking(CoreDispatchers.db) {
        core.database.habits.list().count { it.name == name }
    }

    // MARK: - 归档、删除、专注

    @Test
    fun archiveClosesTheEditor() = runDesktopComposeUiTest(900, 800) {
        val habit = existing(HabitDraft(name = "读书", startOn = today))
        val probe = showEditor(habit)
        onNodeWithText("归档习惯").performScrollTo().performClick()
        awaitClosed(probe)
        assertEquals(HabitStatus.ARCHIVED, core.database.habits.find(habit.id!!)?.status)
        assertNull(probe.savedId)
    }

    @Test
    fun deleteAsksFirst() = runDesktopComposeUiTest(900, 800) {
        val habit = existing(HabitDraft(name = "读书", startOn = today))
        val probe = showEditor(habit)
        onNodeWithText("删除习惯").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("确定要删除这个习惯吗？").assertExists()
        onNodeWithText("打卡记录会一并删除。启用同步后，删除也会同步到手机。").assertExists()
        // Esc 只关确认框。
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("确定要删除这个习惯吗？").assertDoesNotExist()
        assertEquals(0, probe.closed)
        assertFalse(core.database.habits.find(habit.id!!)!!.isDeleted)

        onNodeWithText("删除习惯").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("删除").performClick()
        awaitClosed(probe)
        assertNull(runBlocking { model.habitCommands.draft(habit.id!!) })
    }

    /** 正在计时的习惯：不写入，编辑器关闭，冲突交给主窗口。 */
    @Test
    fun archivingATimedHabitClosesAndHandsTheConflictOn() = runDesktopComposeUiTest(900, 800) {
        val habit = existing(HabitDraft(name = "冥想", startOn = today))
        var conflict: TimerConflict? = null
        model.habitCommands.isTiming = { it == habit.id }
        model.habitCommands.onTimerConflict = { conflict = it }
        val probe = showEditor(habit)
        onNodeWithText("归档习惯").performScrollTo().performClick()
        awaitClosed(probe)
        assertEquals(habit.id, conflict?.targetId)
        assertEquals(true, conflict?.isHabit)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(habit.id!!)?.status)
    }

    private val startButton: FocusStartSectionContent = { _, isHabit, onStarted, _ ->
        Text(if (isHabit) "开始" else "?", Modifier.clickable { onStarted?.invoke() })
    }

    @Test
    fun startingFocusClosesAnUnchangedEditor() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(existing(HabitDraft(name = "冥想", startOn = today)), startButton)
        onNodeWithText("开始").performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, probe.closed)
    }

    @Test
    fun startingFocusKeepsUnsavedChangesUnlessTheSettingSaysClose() = runDesktopComposeUiTest(900, 800) {
        val probe = showEditor(existing(HabitDraft(name = "冥想", startOn = today)), startButton)
        // 没提交的数字也算未保存的修改。
        val target = onNodeWithContentDescription("目标次数")
        target.performScrollTo().requestFocus()
        target.performTextReplacement("3")
        onNodeWithText("开始").performScrollTo().performClick()
        waitForIdle()
        assertEquals(0, probe.closed)
        target.assert(hasText("3"))
        model.settings.putBoolean(FocusSettings.CLOSE_EDITOR_ON_START_KEY, true)
        onNodeWithText("开始").performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, probe.closed)
    }

    /** 新建时没有专注分组。 */
    @Test
    fun newHabitHasNoFocusSection() = runDesktopComposeUiTest(900, 800) {
        showEditor(section = startButton)
        onNodeWithText("开始").assertDoesNotExist()
    }

    @Test
    fun weekdayToggleIsNamedAndAnnouncesSelection() = runDesktopComposeUiTest(900, 800) {
        Strings.language = AppLanguage.EN
        showEditor(HabitDraft(name = "x", startOn = today, weekdaysMask = 1))
        val selected = onRoot().fetchSemanticsNode().let { root ->
            fun walk(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
                listOf(node) + node.children.flatMap(::walk)
            walk(root).filter { it.config.contains(SemanticsProperties.Selected) && it.config.contains(SemanticsProperties.ContentDescription) }
        }
        assertTrue(selected.isNotEmpty())
        onNodeWithText("By weekday").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
    }
}
