package com.deadliner.windows.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.FocusTimerTexts
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.tasks.TaskCardActions
import com.deadliner.windows.ui.today.TodayCallbacks
import com.deadliner.windows.ui.today.TodayContent
import com.deadliner.windows.ui.today.TodayFocusBar
import com.deadliner.windows.ui.today.TodaySample
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 专注计时条（Mac `FocusPanelTimerRow` / `FocusEndButton` / `TodayFocusBar`，FocusTimerViews.swift:221-352、TodayExtras.swift:212-224）：
 * 小字、按钮与回调、忙碌时禁用、没有计时不占位、CLI 开始的计时出现在条上并能暂停 / 继续 / 结束，以及每秒只重组计时条。
 * 数据库在 build/test-data 下的临时目录；「CLI 开始的计时」用另一个 `FocusTimerService` 直接写同一个数据库来模拟。
 */
@OptIn(ExperimentalTestApi::class)
class FocusBarTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            ModalLayer(SheetHostState()) { content() }
        }
    }

    /** 记录回调的计时行（不依赖 Store）。 */
    private class Calls {
        val log = mutableListOf<String>()
    }

    @Composable
    private fun Row(running: FocusTimerStore.Running, calls: Calls, isBusy: Boolean = false) {
        FocusPanelTimerRow(
            running = running,
            onOpen = { calls.log += "open" },
            onPause = { calls.log += "pause" },
            onResume = { calls.log += "resume" },
            onFinish = { calls.log += "finish" },
            onFinishAndComplete = { calls.log += "finishAndComplete" },
            modifier = Modifier.width(340.dp),
            isBusy = isBusy,
        )
    }

    @Test
    fun statusTextsMatchMac() {
        val countdown = TodaySample.running()
        val stopwatch = TodaySample.running(habit = true)
        val paused = TodaySample.running(paused = true)
        assertEquals("剩余", FocusTimerTexts.state(countdown))
        assertEquals("已专注", FocusTimerTexts.state(stopwatch))
        assertEquals("已暂停", FocusTimerTexts.state(paused))
        Strings.language = AppLanguage.EN
        assertEquals("Remaining", FocusTimerTexts.state(countdown))
        assertEquals("Focused", FocusTimerTexts.state(stopwatch))
        assertEquals("Paused", FocusTimerTexts.state(paused))
        assertEquals("12:34", FocusTimerStore.clock(countdown.displaySeconds))
        assertEquals("25:00", FocusTimerStore.clock(stopwatch.displaySeconds))
    }

    /** 任务计时：点左边打开计时窗；暂停；结束弹出两项菜单（FocusTimerViews.swift:232-238, 318-347）。 */
    @Test
    fun taskRowButtonsRunTheirActions() = runDesktopComposeUiTest(800, 400) {
        val calls = Calls()
        setContent { Themed { Row(TodaySample.running(), calls) } }
        onNodeWithText("示例任务 B").performClick()
        onNodeWithContentDescription("暂停").assertIsEnabled().performClick()
        assertTrue(onAllNodesWithContentDescription("继续").fetchSemanticsNodes().isEmpty())

        onNodeWithContentDescription("结束").performClick()
        waitForIdle()
        onNodeWithText("结束并完成任务").performClick()
        waitForIdle()
        assertTrue(onAllNodesWithText("仅结束计时").fetchSemanticsNodes().isEmpty(), "menu closes after a choice")
        onNodeWithContentDescription("结束").performClick()
        waitForIdle()
        onNodeWithText("仅结束计时").performClick()
        waitForIdle()
        assertEquals(listOf("open", "pause", "finishAndComplete", "finish"), calls.log)
    }

    /** 暂停中：小字「已暂停」，按钮是「继续」。 */
    @Test
    fun pausedRowResumes() = runDesktopComposeUiTest(800, 400) {
        val calls = Calls()
        setContent { Themed { Row(TodaySample.running(paused = true), calls) } }
        onNodeWithText("已暂停").assertExists()
        assertTrue(onAllNodesWithContentDescription("暂停").fetchSemanticsNodes().isEmpty())
        onNodeWithContentDescription("继续").performClick()
        assertEquals(listOf("resume"), calls.log)
    }

    /** 习惯计时：「结束」直接结束，没有菜单；`canFinish` 为假时禁用（FocusTimerViews.swift:228-230）。 */
    @Test
    fun habitEndFinishesDirectly() = runDesktopComposeUiTest(800, 400) {
        val calls = Calls()
        var running by mutableStateOf(TodaySample.running(habit = true))
        setContent { Themed { Row(running, calls) } }
        onNodeWithText("已专注").assertExists()
        onNodeWithContentDescription("结束").performClick()
        waitForIdle()
        assertTrue(onAllNodesWithText("仅结束计时").fetchSemanticsNodes().isEmpty(), "habit timers end without a menu")
        assertEquals(listOf("finish"), calls.log)

        running = running.copy(canFinish = false)
        waitForIdle()
        onNodeWithContentDescription("结束").assertIsNotEnabled()
    }

    /** 忙碌时暂停与结束都禁用（左边仍可点开计时窗）；不能暂停也不能继续时暂停按钮禁用；任务菜单项按 can* 禁用。 */
    @Test
    fun busyAndCapabilitiesDisableControls() = runDesktopComposeUiTest(800, 400) {
        val calls = Calls()
        var running by mutableStateOf(TodaySample.running())
        var busy by mutableStateOf(true)
        setContent { Themed { Row(running, calls, isBusy = busy) } }
        onNodeWithContentDescription("暂停").assertIsNotEnabled()
        onNodeWithContentDescription("结束").assertIsNotEnabled()
        onNodeWithText("示例任务 B").performClick()
        assertEquals(listOf("open"), calls.log)

        busy = false
        running = running.copy(canPause = false, canResume = false, canFinishAndComplete = false)
        waitForIdle()
        onNodeWithContentDescription("暂停").assertIsNotEnabled()
        onNodeWithContentDescription("结束").assertIsEnabled().performClick()
        waitForIdle()
        onNodeWithText("结束并完成任务").performClick() // 禁用项：点了不执行
        waitForIdle()
        assertEquals(listOf("open"), calls.log)
        onNodeWithText("仅结束计时").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(onAllNodesWithText("仅结束计时").fetchSemanticsNodes().isEmpty())

        running = running.copy(canFinish = false)
        waitForIdle()
        onNodeWithContentDescription("结束").assertIsNotEnabled()
        assertEquals(listOf("open"), calls.log)
    }

    /** 没有 Store（截图、预览）或没有计时时不画、不占位：`spacedBy` 不为它留间距（Mac `if` 不产生视图）。 */
    @Test
    fun todayFocusBarTakesNoSpaceWithoutATimer() = runDesktopComposeUiTest(800, 400) {
        val core = TestCore.open()
        val store = FocusTimerStore(core.database)
        try {
            store.start()
            waitUntil(timeoutMillis = 5_000) { store.state.value.isLoaded }
            var provide by mutableStateOf(false)
            setContent {
                Themed {
                    CompositionLocalProvider(LocalFocusTimer provides if (provide) store else null) {
                        Column(Modifier.width(400.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                            Box(Modifier.height(10.dp))
                            TodayFocusBar()
                            Box(Modifier.height(10.dp).fillMaxWidth().testTag("after"))
                        }
                    }
                }
            }
            assertEquals(32f, onNodeWithTag("after").getBoundsInRoot().top.value, 0.01f)
            provide = true
            waitForIdle()
            assertEquals(32f, onNodeWithTag("after").getBoundsInRoot().top.value, 0.01f)
            assertTrue(onAllNodesWithContentDescription("结束").fetchSemanticsNodes().isEmpty())
        } finally {
            store.close()
            core.close()
        }
    }

    /**
     * CLI 开始的计时：Store 核对后计时条出现，时间每秒走而外层不重组；暂停 / 继续 / 点左边打开计时窗 / 「结束并完成任务」走 Core，
     * 结束后计时条消失（FocusTimerStore.swift:92-102, 247-260；TodayExtras.swift:212-224）。
     */
    @Test
    fun todayFocusBarShowsCliTimerAndRecomposesAlone() = runDesktopComposeUiTest(800, 400) {
        val core = TestCore.open()
        val store = FocusTimerStore(core.database)
        try {
            val uid = task(core, "写报告")
            val cli = core.database.createFocusTimerService()
            assertEquals(FocusTimerOutcome.APPLIED, cli.execute(FocusTimerCommand.Start(uid, FocusTimerMode.STOPWATCH, null), coreNow(-30)).outcome)
            var outer = 0
            var opened = 0
            setContent {
                Themed {
                    CompositionLocalProvider(LocalFocusTimer provides store, LocalOpenFocusTimerWindow provides { opened++ }) {
                        Column(Modifier.width(400.dp)) {
                            SideEffect { outer++ }
                            TodayFocusBar()
                        }
                    }
                }
            }
            waitForIdle()
            assertTrue(onAllNodesWithText("写报告").fetchSemanticsNodes().isEmpty())
            store.start()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("写报告").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("已专注").assertExists()
            val outerBefore = outer

            // 秒针：时间文字跟着 Store 走，外层（相当于 TodayContent）不重组。
            val first = store.state.value.running!!.elapsedSeconds
            waitUntil(timeoutMillis = 5_000) { (store.state.value.running?.elapsedSeconds ?: 0) >= first + 2 }
            waitUntil(timeoutMillis = 5_000) { hasClock(store) }
            assertEquals(outerBefore, outer, "only the focus bar recomposes each second")

            onNodeWithText("写报告").performClick()
            assertEquals(1, opened)

            onNodeWithContentDescription("暂停").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("已暂停").fetchSemanticsNodes().isNotEmpty() }
            waitUntil(timeoutMillis = 5_000) { !store.state.value.isBusy }
            waitForIdle()
            onNodeWithContentDescription("继续").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("已专注").fetchSemanticsNodes().isNotEmpty() && !store.state.value.isBusy }
            waitForIdle()

            onNodeWithContentDescription("结束").performClick()
            waitForIdle()
            onNodeWithText("结束并完成任务").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("写报告").fetchSemanticsNodes().isEmpty() }
            assertTrue(onAllNodesWithContentDescription("结束").fetchSemanticsNodes().isEmpty())
            assertEquals(TaskState.COMPLETED, core.database.tasks.find(uid)?.state)
        } finally {
            store.close()
            core.close()
        }
    }

    /**
     * 放在真正的 [TodayContent] 里：计时每秒走时，任务分组与习惯栏都不重组（`TodayContent` 不能自己收集计时的 `state`）。
     * 任务卡片取 `taskActions`、任务和习惯卡片查分类各算一次重组。
     */
    @Test
    fun theTickingBarDoesNotRecomposeTodayContent() = runDesktopComposeUiTest(1200, 900) {
        val core = TestCore.open()
        val store = FocusTimerStore(core.database)
        try {
            val uid = task(core, "写报告")
            store.start()
            store.startTask(uid, minutes = null)
            waitUntil(timeoutMillis = 5_000) { store.state.value.let { it.running != null && !it.isBusy } }
            var actionReads = 0
            var categoryReads = 0
            val categories = object : AbstractMap<String, CategoryItem>() {
                override val entries: Set<Map.Entry<String, CategoryItem>> = emptySet()

                override fun get(key: String): CategoryItem? {
                    categoryReads++
                    return null
                }
            }
            val habits = TodayPlan.Habits(
                daily = listOf(HabitItem(id = "h", name = "喝水", categoryId = "c", doneCount = 0, targetCount = 1)),
                period = emptyList(),
            )
            val callbacks = TodayCallbacks(taskActions = { actionReads++; TaskCardActions({}, {}, {}, {}, {}, {}) })
            setContent {
                Themed {
                    CompositionLocalProvider(LocalFocusTimer provides store) {
                        TodayContent(
                            tasks = TodaySample.pageTasks, categories = categories, habits = habits, now = TodaySample.now,
                            style = TodayStyle.STANDARD, callbacks = callbacks, zone = TodaySample.zone,
                        )
                    }
                }
            }
            waitUntil(timeoutMillis = 5_000) { hasClock(store) }
            waitForIdle()
            assertTrue(actionReads > 0 && categoryReads > 0)
            val before = actionReads to categoryReads
            val first = store.state.value.running!!.elapsedSeconds
            waitUntil(timeoutMillis = 5_000) { (store.state.value.running?.elapsedSeconds ?: 0) >= first + 2 && hasClock(store) }
            assertEquals(before, actionReads to categoryReads, "only the focus bar recomposes each second")
        } finally {
            store.close()
            core.close()
        }
    }

    /** 习惯计时、暂停中的任务、忙碌、长标题的自检图（Mac 没有这些状态的参考图）。 */
    @Test
    fun rendersFocusBarStates() {
        val files = ReferenceShots.renderAll("frame-focus-bar", 380, 300, clock = TodaySample.clock) {
            val t = LocalPalette.current
            Column(
                Modifier.fillMaxSize().background(t.pageBg).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val noop = {}
                FocusPanelTimerRow(TodaySample.running(), noop, noop, noop, noop, noop, Modifier.fillMaxWidth())
                FocusPanelTimerRow(TodaySample.running(paused = true), noop, noop, noop, noop, noop, Modifier.fillMaxWidth())
                FocusPanelTimerRow(TodaySample.running(habit = true), noop, noop, noop, noop, noop, Modifier.fillMaxWidth(), isBusy = true)
                FocusPanelTimerRow(
                    TodaySample.running().copy(title = "一个非常非常长的任务标题，放不下时在末尾省略", remainingSeconds = 3_909),
                    noop, noop, noop, noop, noop, Modifier.fillMaxWidth(),
                )
            }
        }
        assertEquals(4, files.size)
        files.forEach { assertTrue(Files.size(it) > 0) }
    }

    /**
     * Mac `focus-panel-row-*`（FocusTimerTests.swift:138-160）：340×56 的框、白 / 黑底，行垂直居中；任务「示例：写周报」倒计时 25 分钟，
     * 开始约 1.2 秒后截图，显示 24:59。Mac 图里两个按钮是离屏占位，不做像素对照。
     */
    @Test
    fun rendersPanelRowReference() {
        val running = FocusTimerStore.Running(
            sessionId = "s", targetId = "t", isHabit = false, title = "示例：写周报", isCountdown = true, isRunning = true,
            elapsedSeconds = 1, remainingSeconds = 1_499, plannedSeconds = 1_500,
            canPause = true, canResume = false, canFinish = true, canFinishAndComplete = true,
        )
        val files = ReferenceShots.renderAll("focus-panel-row", 340, 56, clock = TodaySample.clock, background = ReferenceShots.plainBackground) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val noop = {}
                FocusPanelTimerRow(running, noop, noop, noop, noop, noop, Modifier.fillMaxWidth())
            }
        }
        assertEquals(4, files.size)
    }

    /** 计时条上的时间就是 Store 当前的时间。 */
    private fun ComposeUiTest.hasClock(store: FocusTimerStore): Boolean {
        val running = store.state.value.running ?: return false
        return onAllNodesWithText(FocusTimerStore.clock(running.displaySeconds), substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun task(core: DesktopCoreContainer, title: String): String = runBlocking { TaskCommands(core.database) {}.save(TaskDraft(title = title)) }

    @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
    private fun coreNow(offsetSeconds: Long = 0) = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis() + offsetSeconds * 1000)
}
