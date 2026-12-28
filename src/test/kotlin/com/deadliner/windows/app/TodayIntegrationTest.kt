package com.deadliner.windows.app

import com.deadliner.windows.i18n.tr

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.CommandBarSplitTags
import com.deadliner.windows.ui.habits.HabitTags
import com.deadliner.windows.ui.tasks.CardSweepPlayed
import com.deadliner.windows.ui.tasks.TaskTags
import com.deadliner.windows.ui.today.TodaySample
import com.deadliner.windows.ui.today.TodayExtrasTags
import com.deadliner.windows.ui.today.TodayTags
import com.deadliner.windows.ui.today.WindowTodayFixture
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「今天」页的集成测试（gaps §5.4）：临时数据目录里的真实 [AppModel]（[WindowTodayFixture]：任务 A–E、两个习惯，今天 = 2026-12-14），
 * 渲染整个主窗口内容（`MainContent`），从页面上操作，验证与 Mac 相同的数据行为：
 * - 在「今天」页完成任务 → 撤销条 → 撤销后任务回到进行中、回到原分组（G1：与任务页同一条路径，AppModel.swift:121-143）；
 * - 跨天时习惯跟到新的今天（TodayView.swift:156-159、HabitListStore.swift:63-71）；
 * - 「新建」与 Ctrl+N 在「今天」页就地打开编辑器、不切页面（TodayView.swift:224、AppModel.swift:294-297）；
 * - 弹出每日概览时习惯回到今天（AppModel.swift:287-291 `prepareMenuBarPanel`）；
 * - 回到前台（`onActivated`）时重新读取：别处（CLI）写入的任务出现在「今天」页（DeadlinerApp.swift:203-210）；
 * - 习惯：打卡、加量、清除、归档，以及归档正在专注的习惯（HabitsView.swift:174-217、HabitCommands.swift:124-138）。
 */
@OptIn(ExperimentalTestApi::class)
class TodayIntegrationTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        CardSweepPlayed.enabled = false
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        CardSweepPlayed.enabled = true
    }

    /** 1280×760 的主窗口内容，时钟为 [clock]（默认导出时刻 + 1 s）。 */
    private fun ComposeUiTest.show(model: AppModel, clock: () -> Clock = { TodaySample.Window.clock }) {
        setContent {
            CompositionLocalProvider(LocalClock provides clock()) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { MainContent(model, AppearancePrefs()) }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag(tag).assertExists() }.isSuccess }

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText(text).assertExists() }.isSuccess }

    private fun ComposeUiTest.waitForNoTag(tag: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag(tag).assertDoesNotExist() }.isSuccess }

    private fun taskId(model: AppModel, title: String): String = model.taskList.tasks.value.first { it.title == title }.id

    private fun state(fixture: WindowTodayFixture, id: String): TaskState? = fixture.core.database.tasks.find(id)?.state

    @Test
    fun completingOnTodayThenUndoRestoresTheTask() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        val c = taskId(model, "示例任务 C")
        runDesktopComposeUiTest(1280, 760) {
            show(model)
            waitForTag(TaskTags.card(c))
            onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.OVERDUE)).assertExists()

            onNodeWithTag(TaskTags.card(c)).performMouseInput { rightClick(center) }
            waitForText("标记完成")
            onNodeWithText("标记完成").performClick()
            waitUntil(timeoutMillis = 5_000) { state(fixture, c) == TaskState.COMPLETED }
            waitForText("已完成「示例任务 C」")
            // 「今天」页（简洁样式）不显示已完成：卡片和「已逾期」分组都离开；仍在「今天」页。
            waitForNoTag(TaskTags.card(c))
            onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.OVERDUE)).assertDoesNotExist()
            assertEquals(Page.TODAY, model.page)

            onNodeWithText("撤销").performClick()
            waitUntil(timeoutMillis = 5_000) { state(fixture, c) == TaskState.ACTIVE }
            waitForTag(TaskTags.card(c))
            onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.OVERDUE)).assertExists()
            onNodeWithTag(TaskTags.UNDO_BAR).assertDoesNotExist()
            assertEquals(Page.TODAY, model.page)
        }
    }

    /** 跨天（分钟时钟与注入的今天都走到导出日的下一天 12-15）：「今天」页的习惯跟到新的一天，习惯卡片照常显示（不是转圈）。 */
    @Test
    fun habitsRollOverToTheNewDay() {
        var today = TodaySample.Window.today
        WindowTodayFixture.use(currentDate = { today }) { fixture ->
            val model = fixture.model
            val habitA = model.habitList.state.value.dailyHabits.first { it.name == "示例习惯 A" }.id
            runDesktopComposeUiTest(1280, 760) {
                var clock by mutableStateOf(TodaySample.Window.clock)
                show(model) { clock }
                waitForTag(HabitTags.card(habitA))
                assertEquals(TodaySample.Window.DAY, model.habitList.state.value.selectedDate)

                today = today.plusDays(1)
                clock = Clock.offset(TodaySample.Window.clock, Duration.ofDays(1))
                waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.selectedDate == today.toString() }
                waitForTag(HabitTags.card(habitA))
                onNodeWithText("12月15日 星期二").assertExists()
            }
        }
    }

    /** 习惯页停在旧的今天时跨天：回到前台（全部刷新）就跟到新的今天；特意查看的其他日期不动（HabitListStore.swift:63-71）。 */
    @Test
    fun activationRollsHabitsOverOnlyFromTheOldToday() {
        var today = TodaySample.Window.today
        WindowTodayFixture.use(currentDate = { today }) { fixture ->
            val model = fixture.model
            model.page = Page.HABITS
            today = today.plusDays(1)
            model.onActivated(TodaySample.Window.clock.instant())
            runBlocking { model.habitList.settle() }
            val nextDay = today.toString()
            waitFor { model.habitList.state.value.selectedDate == nextDay }

            model.habitList.select("2026-12-01")
            runBlocking { model.habitList.settle() }
            today = today.plusDays(1)
            model.onActivated(TodaySample.Window.clock.instant())
            runBlocking { model.habitList.settle() }
            assertEquals("2026-12-01", model.habitList.state.value.selectedDate)
        }
    }

    /** 「新建」主按钮、箭头菜单的「新建任务」和 Ctrl+N 都在「今天」页就地打开空白编辑器；别的页面 Ctrl+N 切到任务页。 */
    @Test
    fun newDoesNotLeaveToday() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        runDesktopComposeUiTest(1280, 760) {
            show(model)
            onNodeWithTag(CommandBarSplitTags.PRIMARY).performClick()
            waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
            assertEquals(TaskDraft(), model.taskList.editor?.draft)
            assertEquals(Page.TODAY, model.page)
            model.taskList.editor = null
            waitForIdle()

            runOnIdle { model.newTask() }
            waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
            assertEquals(Page.TODAY, model.page)
            model.taskList.editor = null
            waitForIdle()

            runOnIdle {
                model.page = Page.HABITS
                model.newTask()
            }
            waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
            assertEquals(Page.TASKS, model.page)
            assertEquals(TaskListStore.EditorRequest(TaskDraft()).draft, model.taskList.editor?.draft)
        }
    }

    /** 习惯页翻到别的日期后弹出每日概览：习惯回到今天（托盘面板同一入口）。 */
    @Test
    fun openingTheDailyBriefSelectsTodayOnTheHabitList() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        model.page = Page.HABITS
        model.habitList.select("2026-12-01")
        runBlocking { model.habitList.settle() }
        assertEquals("2026-12-01", model.habitList.state.value.selectedDate)

        model.dailyBriefHostReady = true
        assertTrue(model.openDailyBrief())
        assertTrue(model.dailyBriefOpen)
        waitFor { model.habitList.state.value.selectedDate == TodaySample.Window.DAY }
        // 每日概览的内容来自同一份数据：两个习惯、进行中的任务。
        val content = model.dailyBriefContent(TodaySample.Window.clock.instant())
        assertEquals(2, content.habits.size)
        assertTrue(content.tasks.any { it.task.title == "示例任务 C" })
        model.closeDailyBrief()
    }

    /** 别处（CLI）写入的任务不会自动出现；回到前台（`onActivated`）全部刷新后出现在「今天」页。 */
    @Test
    fun activationRefreshesToday() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        val elsewhere = TaskCommands(fixture.core.database) {}
        runDesktopComposeUiTest(1280, 760) {
            show(model)
            val uid = runBlocking {
                elsewhere.save(TaskDraft(title = "示例：别处写入", dueAt = TodaySample.Window.clock.instant().plusSeconds(3_600)))
            }
            Thread.sleep(300)
            waitForIdle()
            onNodeWithTag(TaskTags.card(uid)).assertDoesNotExist()

            runOnIdle { model.onActivated(TodaySample.Window.clock.instant()) }
            waitForTag(TaskTags.card(uid))
            // 一小时后到期：进「今天到期」分组（示例任务 B 当天截止，已在其中），概要格「今天到期」从 1 变成 2。
            onNode(hasTestTag(TaskTags.card(uid)) and hasAnyAncestor(hasTestTag(TodayTags.group(TodayPlan.Group.DUE_TODAY)))).assertExists()
            assertEquals(Page.TODAY, model.page)
        }
    }

    /** 归档点完、写入还排在 db 线程上时就切到别的页面：照样写完并全部刷新（Mac 在主线程上同步完成，HabitsView.swift:215-217）。 */
    @Test
    fun archivingSurvivesLeavingThePageMidWrite() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        val habitA = model.habitList.state.value.dailyHabits.first { it.name == "示例习惯 A" }.id
        runDesktopComposeUiTest(1280, 760) {
            show(model)
            waitForTag(HabitTags.card(habitA))
            onNodeWithTag(HabitTags.card(habitA)).performMouseInput { rightClick(center) }
            waitForText("编辑")

            val release = CountDownLatch(1)
            CoreDispatchers.db.executor.execute { release.await(10, TimeUnit.SECONDS) }
            try {
                onNode(archiveMenuItem).performClick()
                model.page = Page.TASKS
                waitForIdle()
            } finally {
                release.countDown()
            }
            waitUntil(timeoutMillis = 5_000) { fixture.core.database.habits.find(habitA)?.status == HabitStatus.ARCHIVED }
            waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.dailyHabits.none { it.id == habitA } }
            assertNull(model.habitList.actionError)
        }
    }

    /** 灵感卡片里回车后、写入还排在 db 线程上时就切到别的页面：照样写完（Mac `capture.create` 在主线程上同步完成）。 */
    @Test
    fun addingAnIdeaSurvivesLeavingThePageMidWrite() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        TodaySettings.setStyle(model.settings, TodayStyle.FULL)
        runDesktopComposeUiTest(1280, 760) {
            show(model)
            waitForTag(TodayExtrasTags.IDEAS_FIELD)
            onNodeWithTag(TodayExtrasTags.IDEAS_FIELD).performScrollTo().performTextInput("示例：离开页面的想法")
            waitForIdle()

            val release = CountDownLatch(1)
            CoreDispatchers.db.executor.execute { release.await(10, TimeUnit.SECONDS) }
            try {
                onNodeWithTag(TodayExtrasTags.IDEAS_FIELD).performKeyInput { pressKey(Key.Enter) }
                model.page = Page.HABITS
                waitForIdle()
                assertTrue(model.capture.items.value.isEmpty())
            } finally {
                release.countDown()
            }
            waitUntil(timeoutMillis = 5_000) { model.capture.items.value.map { it.text } == listOf("示例：离开页面的想法") }
        }
    }

    /** 任务页与今天页互切：删除确认与「操作失败」不带到另一页，详情与编辑器接着显示；离开后才到的出错提示回来时显示（Mac 实测）。 */
    @Test
    fun switchingBetweenTasksAndTodayDismissesOnlyTheAlerts() = WindowTodayFixture.use { fixture ->
        val model = fixture.model
        val store = model.taskList
        val task = store.tasks.value.first { it.title == "示例任务 C" }
        runDesktopComposeUiTest(1280, 760) {
            show(model)
            for ((from, to) in listOf(Page.TODAY to Page.TASKS, Page.TASKS to Page.TODAY)) {
                model.page = from
                waitForIdle()
                store.pendingDelete = task
                store.actionError = "示例错误"
                waitForIdle()
                onNodeWithText("确定要删除「示例任务 C」吗？").assertExists()
                model.page = to
                waitForIdle()
                assertNull(store.pendingDelete)
                assertNull(store.actionError)
                onNodeWithText("确定要删除「示例任务 C」吗？").assertDoesNotExist()
                assertEquals(TaskState.ACTIVE, state(fixture, task.id))

                model.page = from
                waitForIdle()
                store.detail = TaskListStore.DetailRequest(task.id)
                waitForIdle()
                model.page = to
                waitForIdle()
                assertEquals(task.id, store.detail?.id)
                store.detail = null
                waitForIdle()

                model.page = from
                waitForIdle()
                val request = TaskListStore.EditorRequest(TaskDraft(title = "草稿"))
                store.editor = request
                waitForIdle()
                model.page = to
                waitForIdle()
                assertEquals(request.id, store.editor?.id)
                store.editor = null
                waitForIdle()
            }

            model.page = Page.HABITS
            waitForIdle()
            store.actionError = "示例错误"
            waitForIdle()
            onNodeWithText("示例错误").assertDoesNotExist()
            model.page = Page.ARCHIVE
            waitForIdle()
            model.page = Page.TODAY
            waitForIdle()
            onNodeWithText("示例错误").assertExists()
        }
    }

    /**
     * 习惯从打卡到归档的整条路（系统时钟、标准样式、`model.start()` 的真实接线）：打卡 → 加量 → 再点清除；CLI 开始的习惯专注
     * 本机还不知道时归档 →「操作失败」，同时核对计时，计时条不用回到前台就出现；再归档 → 冲突确认 → 结束专注并归档，计时条消失。
     * 计时条走时的时候「今天」页不重组。
     */
    @Test
    fun habitsCheckInAndArchiveThroughAFocusConflict() {
        val core = TestCore.open()
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        val model = AppModel(settings, core, InMemoryCredentialStore())
        try {
            TodaySettings.setStyle(settings, TodayStyle.STANDARD)
            val start = LocalDate.now().minusDays(7)
            val (water, reading) = runBlocking {
                model.habitCommands.save(HabitDraft(name = "喝水", startOn = start)) to model.habitCommands.save(
                    HabitDraft(
                        name = "读书", startOn = start, trackingMode = HabitTrackingMode.QUANTITY,
                        unit = "页", defaultIncrement = 10, targetCount = 30,
                    ),
                )
            }
            model.page = Page.TODAY
            model.start()
            val clock = ZoneCountingClock(Clock.fixed(ZonedDateTime.now().withSecond(0).toInstant(), ZoneId.systemDefault()))
            runDesktopComposeUiTest(1280, 760) {
                show(model) { clock }
                onNodeWithText(tr("跳过引导")).performClick()
                waitForTag(HabitTags.card(water))
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.isLoaded }
                waitForText("还有 2 个待打卡")

                onNodeWithTag(HabitTags.card(water)).performClick()
                waitUntil(timeoutMillis = 5_000) { model.habitList.editor?.draft?.id == water }
                waitForText("编辑习惯")
                onNodeWithText("取消").performClick()
                onNodeWithTag(HabitTags.card(water)).performMouseInput { rightClick(center) }
                onNodeWithText("编辑").performClick()
                waitUntil(timeoutMillis = 5_000) { model.habitList.editor?.draft?.id == water }
                onNodeWithText("取消").performClick()
                assertEquals(Page.TODAY, model.page)

                onNodeWithTag(HabitTags.action(water)).performClick()
                waitForText("还有 1 个待打卡")
                onNodeWithTag(HabitTags.action(reading)).performClick()
                waitForText("10/30 页")
                onNodeWithText("还有 1 个待打卡").assertExists()
                onNodeWithTag(HabitTags.action(water)).performClick()
                waitForText("还有 2 个待打卡")

                // 本机还不知道的计时（CLI 刚开始）：Core 拒绝归档；关掉提示后计时条已经在了。
                @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
                val now = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis())
                val cli = core.database.createFocusTimerService()
                assertEquals(FocusTimerOutcome.APPLIED, cli.execute(FocusTimerCommand.StartHabit(water, FocusTimerMode.STOPWATCH, null), now).outcome)
                onNodeWithText("已专注").assertDoesNotExist()
                archive(water)
                waitForText("请先结束正在进行的专注")
                onNodeWithText("好").performClick()
                waitForText("已专注")
                assertEquals(HabitStatus.ACTIVE, core.database.habits.find(water)?.status)
                onNodeWithText("已专注").performClick()
                assertTrue(model.focusWindowOpen)
                assertEquals(Page.TODAY, model.page)
                runOnIdle { model.closeFocusTimerWindow() }

                // 计时条走两秒：页面（每次重组都读一次 `clock.zone`）不重组。
                waitForIdle()
                val reads = clock.zoneReads
                assertTrue(reads > 0)
                val elapsed = model.focusTimer.state.value.running!!.elapsedSeconds
                waitUntil(timeoutMillis = 5_000) { model.focusTimer.state.value.running!!.elapsedSeconds >= elapsed + 2 }
                waitForIdle()
                assertEquals(reads, clock.zoneReads, "the Today page does not recompose while the bar ticks")

                archive(water)
                waitForText("「喝水」正在专注计时")
                onNodeWithText("结束专注并继续").performClick()
                waitUntil(timeoutMillis = 5_000) { core.database.habits.find(water)?.status == HabitStatus.ARCHIVED }
                waitForNoTag(HabitTags.card(water))
                waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("已专注").assertDoesNotExist() }.isSuccess }
                onNodeWithTag(HabitTags.card(reading)).assertExists()
                assertNull(model.habitList.actionError)
                assertEquals(Page.TODAY, model.page)
            }
        } finally {
            model.close()
            core.close()
        }
    }

    /** 右键菜单的「归档」（侧栏也有「归档」，只按文字找会有两个）。 */
    private val archiveMenuItem = hasText("归档") and hasContentDescription("归档")

    private fun ComposeUiTest.archive(habit: String) {
        onNodeWithTag(HabitTags.card(habit)).performMouseInput { rightClick(center) }
        waitForText("编辑")
        onNode(archiveMenuItem).performClick()
    }

    /** 记下 `zone` 读了几次的时钟：「今天」页每次重组读一次。 */
    private class ZoneCountingClock(private val base: Clock) : Clock() {
        @Volatile
        var zoneReads = 0
            private set

        override fun getZone(): ZoneId {
            zoneReads++
            return base.zone
        }

        override fun withZone(zone: ZoneId): Clock = base.withZone(zone)

        override fun instant(): Instant = base.instant()
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadline) { "timed out" }
            Thread.sleep(20)
        }
    }
}
