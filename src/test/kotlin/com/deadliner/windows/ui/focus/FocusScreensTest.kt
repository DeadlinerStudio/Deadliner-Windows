package com.deadliner.windows.ui.focus

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.domain.focus.FocusCompletionKind
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusStore
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.FocusTimerSnapshotState
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.today.TodaySample
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FocusScreensTest {
    private val previousLanguage = Strings.language
    private val reports = List(5) { index ->
        val start = ReferenceShots.fixedClock1.instant().minusSeconds(index * 9_000L)
        FocusStore.Session(
            id = index.toString(), title = "示例任务 ${index + 1}", isHabit = index == 2, isCountdown = index % 2 == 0,
            startedAt = start, endedAt = start.plusSeconds(1_500), durationSeconds = 1_500,
            completionKind = if (index == 0) FocusCompletionKind.FOCUS_AND_TASK_COMPLETED else FocusCompletionKind.FOCUS_ONLY,
        )
    }

    @BeforeTest
    fun useChinese() { Strings.language = AppLanguage.ZH_HANS }

    @AfterTest
    fun restoreLanguage() { Strings.language = previousLanguage }

    @Test
    fun editorStartsTheStoredModeAndReopensTheLiveCountdown() = runDesktopComposeUiTest(520, 600) {
        TestCore.open().use { core ->
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            val model = TestAppModels.create(settings, core)
            try {
                val id = runBlocking { model.taskCommands.save(TaskDraft(title = "写周报")) }
                model.start()
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.isLoaded }
                var started = 0
                setContent {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        FocusStartGroup(model, id, isHabit = false, onStarted = { started++ }, onDismiss = {})
                    }
                }
                onNodeWithText("正计时").performClick()
                onNodeWithText("45 分钟").assertDoesNotExist()
                assertEquals(false, FocusSettings.countdown(settings))
                onNodeWithText("倒计时").performClick()
                onNodeWithText("45 分钟").performClick()
                assertEquals(45, FocusSettings.minutes(settings))
                onNodeWithText("开始专注").performClick()
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.running?.targetId == id }
                assertEquals(2_700L, model.focusTimer.state.value.running?.plannedSeconds)
                assertEquals(1, started)
                assertTrue(model.focusWindowOpen)
                model.closeFocusTimerWindow()
                onNodeWithText("打开计时窗").performClick()
                assertTrue(model.focusWindowOpen)
            } finally { model.close() }
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun longRunningTimerShowsWarningAndItsResultStaysInHistoryOnRestart() = runDesktopComposeUiTest(320, 380) {
        val directory = TestDirs.newTempDir("timer-restart")
        val settings = SettingsStore(directory.resolve(SettingsStore.FILE_NAME))
        var current by mutableStateOf<AppModel?>(null)
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                current?.let { FocusTimerWindowContent(it, Modifier.fillMaxSize()) }
            }
        }
        TestCore.open(directory).use { core ->
            TestAppModels.create(settings, core).use { model ->
                val id = runBlocking { model.taskCommands.save(TaskDraft(title = "长时专注")) }
                val started = java.time.Instant.now().minusSeconds(13 * 3_600L)
                core.database.createFocusTimerService().execute(
                    FocusTimerCommand.Start(id, FocusTimerMode.STOPWATCH, null),
                    kotlinx.datetime.Instant.fromEpochMilliseconds(started.toEpochMilli()),
                )
                current = model
                model.start()
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.warning != null }
                onNodeWithText("已经专注很久了，记得结束计时").assertExists()
                onNodeWithText("结束").performClick()
                onNodeWithText("仅结束计时").performClick()
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.result != null }
                onNodeWithText("长时专注").assertExists()
                current = null
                waitForIdle()
            }
        }
        TestCore.open(directory).use { core ->
            TestAppModels.create(settings, core).use { model ->
                current = model
                model.start()
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.isLoaded }
                onNodeWithText("没有进行中的专注").assertExists()
                onNodeWithText("长时专注").assertDoesNotExist()
                assertEquals(1, core.database.focusSessions.list().count { !it.isDeleted })
                current = null
                waitForIdle()
            }
        }
    }

    @Test
    fun timerShortcutsPauseResumeAndDismissOnlyTheResult() = runDesktopComposeUiTest(320, 380) {
        var state = FocusTimerSnapshotState(running = TodaySample.running())
        val commands = mutableListOf<String>()
        val keys = FocusTimerKeys({ state }, { commands += "pause" }, { commands += "resume" }, { commands += "close" })
        setContent {
            val requester = remember { FocusRequester() }
            Box(Modifier.fillMaxSize().onPreviewKeyEvent { keys.handle(it) }.focusRequester(requester).focusable())
            LaunchedEffect(Unit) { requester.requestFocus() }
        }
        onRoot().performKeyInput {
            pressKey(Key.Spacebar)
            pressKey(Key.Escape)
        }
        state = state.copy(running = TodaySample.running(paused = true))
        onRoot().performKeyInput { pressKey(Key.Spacebar) }
        state = state.copy(running = null, result = FocusTimerStore.Result("s", "写周报", 120, false, false, true, false))
        onRoot().performKeyInput {
            pressKey(Key.Spacebar)
            pressKey(Key.Escape)
        }
        assertEquals(listOf("pause", "resume", "close"), commands)
    }

    @Test
    fun quantityTimerCanRecordAnAmountOrConfirmDiscard() = runDesktopComposeUiTest(320, 380) {
        var amount: Int? = null
        var discarded = 0
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(remember { SheetHostState() }) {
                    FocusRunningView(
                        TodaySample.running(habit = true), Modifier.fillMaxSize().padding(20.dp),
                        onFinishAndRecord = { amount = it }, onDiscard = { discarded++ },
                    )
                }
            }
        }
        onNodeWithContentDescription(tr("stepper.decrease")).assertIsNotEnabled()
        onNodeWithContentDescription(tr("stepper.increase")).performClick()
        onNodeWithText("结束并打卡").performClick()
        assertEquals(2, amount)
        onNodeWithContentDescription("更多操作").performClick()
        onNodeWithText("放弃这次专注").performClick()
        onNodeWithText("放弃这次专注？").assertExists()
        onNodeWithText("取消").performClick()
        assertEquals(0, discarded)
        onNodeWithContentDescription("更多操作").performClick()
        onNodeWithText("放弃这次专注").performClick()
        onNodeWithText("放弃").performClick()
        assertEquals(1, discarded)
    }

    @Test
    fun durationSheetOnlySavesAShorterDuration() = runDesktopComposeUiTest(500, 400) {
        var saved: Int? = null
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(remember { SheetHostState() }) { FocusAdjustSheet(reports.first(), { saved = it }, {}) }
            }
        }
        onNodeWithText("保存").assertIsNotEnabled()
        onNodeWithContentDescription(tr("stepper.decrease")).performClick()
        onNodeWithText("24 分钟").assertExists()
        onNodeWithText("保存").assertIsEnabled()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        assertEquals(24, saved)
    }

    /** Mac 的记录样例用固定数据时间，分组标题和日均则是按导出日计算。 */
    @Test
    fun rendersFocusRecords() {
        val summary = FocusSummary(
            FocusSummary.Totals(3_000, 2), FocusSummary.Totals(27_000, 14),
            FocusSummary.Totals(90_000, 51), FocusSummary.Totals(540_000, 300),
        )
        val clock = ReferenceShots.exportClock
        val files = ReferenceShots.renderAll("focus", 1000, 640) {
            FocusContent(summary, reports, LocalDate.now(clock), clock.zone)
        }
        assertEquals(4, files.size)
    }

    /** 对应 FocusTimerTests.swift 的 running、running-window、result 三组参考图。 */
    @Test
    fun rendersTimerAndResult() {
        val running = TodaySample.running().copy(title = "示例：写周报", elapsedSeconds = 1, remainingSeconds = 1_499)
        val inner = Modifier.fillMaxSize().padding(20.dp)
        val runningFiles = ReferenceShots.renderAll("focus-running", 320, 380, background = ReferenceShots.plainBackground) {
            FocusRunningView(running, inner)
        }
        val windowFiles = ReferenceShots.renderAll("focus-running-window", 320, 380) {
            FocusRunningView(running.copy(title = "示例专注任务", elapsedSeconds = 0, remainingSeconds = 1_500), inner)
        }
        val result = FocusTimerStore.Result(running.sessionId, running.title, 2, isHabit = false, recordedHabit = false, canCompleteTask = true, taskCompleted = false)
        val resultFiles = ReferenceShots.renderAll("focus-result", 320, 380, background = ReferenceShots.plainBackground) {
            FocusResultView(result, inner)
        }
        assertEquals(12, (runningFiles + windowFiles + resultFiles).size)
    }
}
