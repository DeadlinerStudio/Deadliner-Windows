package com.deadliner.windows.app

import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitEditorModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AppModel 里 04 号模块的接线：计时窗的打开 / 带到前台 / 关闭、按设置开始专注、习惯编辑器的入口、
 * 习惯编辑器里归档正在计时的习惯 → 冲突确认 → `resolveTimerConflict`（Mac AppModel.swift:209-216）。
 * 用默认的倒计时提醒（Toast 不可用 → 进程内计时器），不传 `FocusAlarmPort.NONE`。
 */
class AppModelFocusTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val fakeToday: LocalDate = LocalDate.now()
    private val model = AppModel(settings, core, InMemoryCredentialStore(), currentDate = { fakeToday })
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

    private suspend fun startAndLoad() {
        model.start()
        waitUntil { model.focusTimer.state.value.isLoaded && !model.taskList.isLoading.value }
    }

    @Test
    fun focusWindowOpensActivatesAndCloses() {
        assertFalse(model.focusWindowOpen)
        model.openFocusTimerWindow()
        assertTrue(model.focusWindowOpen)
        assertEquals(0, model.focusWindowActivation)
        model.openFocusTimerWindow()
        assertEquals(1, model.focusWindowActivation)
        model.closeFocusTimerWindow()
        assertFalse(model.focusWindowOpen)
        model.openFocusTimerWindow()
        model.closeFocusResult()
        assertFalse(model.focusWindowOpen)
        assertEquals(fakeToday, model.today())
    }

    /** 「开始专注」按设置倒计时 25 分钟并打开计时窗；通知开着时默认提醒退回进程内计时器、不出警告。 */
    @Test
    fun startFocusUsesTheSettingsAndOpensTheWindow() = runBlocking<Unit> {
        settings.putBoolean(FocusSettings.NOTIFICATIONS_ENABLED_KEY, true)
        val uid = model.taskCommands.save(com.deadliner.windows.stores.TaskDraft(title = "写周报"))
        startAndLoad()
        model.startFocus(uid, isHabit = false)
        assertTrue(model.focusWindowOpen)
        waitUntil { model.focusTimer.state.value.running != null && !model.focusTimer.state.value.isBusy }
        val running = assertNotNull(model.focusTimer.state.value.running)
        assertTrue(running.isCountdown)
        assertEquals(1500L, running.plannedSeconds)
        assertNull(model.focusTimer.state.value.warning)
        assertNull(model.pendingFocusAlarm)

        model.focusTimer.discard()
        waitUntil { model.focusTimer.state.value.running == null }
        FocusSettings.setCountdown(settings, false)
        model.startFocus(uid, isHabit = false)
        waitUntil { model.focusTimer.state.value.running != null && !model.focusTimer.state.value.isBusy }
        assertFalse(model.focusTimer.state.value.running!!.isCountdown)
    }

    @Test
    fun openHabitEditorSetsTheRequest() = runBlocking<Unit> {
        var saved: String? = null
        model.openHabitEditor(HabitDraft(name = "喝水", startOn = fakeToday)) { saved = it }
        val request = assertNotNull(model.habitList.editor)
        assertEquals("喝水", request.draft.name)
        val editor = HabitEditorModel(request.draft, model.habitCommands)
        assertTrue(editor.save(request.onSaved))
        assertNotNull(saved)
        assertEquals("喝水", core.database.habits.find(saved!!)?.name)
    }

    /** 编辑器里归档正在计时的习惯：编辑器关闭（照 Mac），主窗口弹冲突；确认后结束专注并归档。 */
    @Test
    fun archivingATimedHabitFromTheEditorGoesThroughTheConflict() = runBlocking<Unit> {
        val uid = model.habitCommands.save(HabitDraft(name = "冥想", startOn = fakeToday.minusDays(10)))
        startAndLoad()
        model.startFocus(uid, isHabit = true)
        waitUntil { model.focusTimer.state.value.running?.targetId == uid && !model.focusTimer.state.value.isBusy }

        val editor = HabitEditorModel(assertNotNull(model.habitCommands.draft(uid)), model.habitCommands)
        assertTrue(editor.archive())
        assertNull(editor.errorMessage)
        val conflict = assertNotNull(model.timerConflict)
        assertTrue(conflict.isHabit)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status)

        delay(1_200) // 不满 1 秒的专注不保存
        val errors = mutableListOf<String>()
        model.resolveTimerConflict(conflict) { errors += it }
        waitUntil { core.database.habits.find(uid)?.status == HabitStatus.ARCHIVED }
        waitUntil { model.focusTimer.state.value.running == null }
        assertTrue(errors.isEmpty(), "$errors")
    }

    /**
     * 编辑器里归档一个本机还不知道的计时中的习惯（CLI 刚开始）：Core 拒绝，编辑器留着并显示原因，同时核对计时
     * （03 的 `onFocusUnresolved`）；再归档一次就走冲突确认。
     */
    @Test
    fun archivingAnUnseenTimedHabitFromTheEditorReconcilesTheTimer() = runBlocking<Unit> {
        val uid = model.habitCommands.save(HabitDraft(name = "冥想", startOn = fakeToday.minusDays(10)))
        startAndLoad()
        val now = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis())
        core.database.createFocusTimerService().execute(FocusTimerCommand.StartHabit(uid, FocusTimerMode.STOPWATCH, null), now)

        val editor = HabitEditorModel(assertNotNull(model.habitCommands.draft(uid)), model.habitCommands)
        assertFalse(editor.archive())
        assertEquals("请先结束正在进行的专注", editor.errorMessage)
        assertNull(model.timerConflict)
        waitUntil { model.focusTimer.state.value.running?.targetId == uid }

        assertTrue(editor.archive())
        assertNotNull(model.timerConflict)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status)
    }

    /**
     * 审查修复（data04 §8 LazyRefreshTests）：不在专注页时，一次专注新结束只更新汇总，记录列表不读；切到专注页时才读
     * （Mac AppModel.swift:254、:282；03 的 `refreshAll` / `refreshIfStale`）。
     */
    @Test
    fun focusRecordsAreReadOnlyOnTheFocusPage() = runBlocking<Unit> {
        val uid = model.taskCommands.save(com.deadliner.windows.stores.TaskDraft(title = "读论文"))
        startAndLoad()
        model.page = Page.TASKS
        model.focus.settle()
        assertTrue(model.focus.sessions.value.isEmpty())

        // CLI 在 5 分钟前开始，应用核对后在任务页结束：didRecord → refreshAll。
        val start = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis() - 300_000)
        core.database.createFocusTimerService().execute(FocusTimerCommand.Start(uid, FocusTimerMode.STOPWATCH, null), start)
        model.focusTimer.reconcile()
        waitUntil { model.focusTimer.state.value.running?.targetId == uid && !model.focusTimer.state.value.isBusy }
        model.focusTimer.finish()
        waitUntil { model.focusTimer.state.value.result != null }
        waitUntil { model.focus.summary.value.allTime.sessionCount == 1 }
        model.focus.settle()
        assertTrue(model.focus.sessions.value.isEmpty(), "不在专注页：只更新汇总，不读记录列表")

        model.page = Page.FOCUS
        waitUntil { model.focus.sessions.value.size == 1 }
        assertEquals("读论文", model.focus.sessions.value.single().title)
    }
}
