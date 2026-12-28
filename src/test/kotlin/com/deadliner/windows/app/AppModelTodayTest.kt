package com.deadliner.windows.app

import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.HabitCommandException
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AppModel 里 03 号模块的接线（审查修复的回归测试）：专注冲突确认后的处理（Mac `AppModel.resolveTimerConflict`，AppModel.swift:209-216）、
 * 可注入的「今天」、每日概览弹出前的刷新与宿主就绪后的立即检查（DeadlinerApp.swift:180-189、203-210）。
 */
class AppModelTodayTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))

    /** 注入的「今天」：与系统日期不同，验证习惯与角标都跟它走。 */
    @Volatile
    private var fakeToday: LocalDate = LocalDate.now().minusDays(2)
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
        waitUntil { model.habitList.state.value.selectedDate == fakeToday.toString() }
    }

    /** 习惯正在计时时归档：先弹冲突；确认后结束这次专注并归档，不报错。 */
    @Test
    fun resolvingAHabitConflictEndsTheFocusThenArchives() = runBlocking {
        val uid = model.habitCommands.save(HabitDraft(name = "示例：冥想", startOn = LocalDate.now().minusDays(30)))
        startAndLoad()
        model.focusTimer.startHabit(uid, null)
        waitUntil { model.focusTimer.state.value.running?.targetId == uid }

        model.habitCommands.archive(uid)
        val conflict = assertNotNull(model.timerConflict)
        assertTrue(conflict.isHabit && !conflict.delete && conflict.targetId == uid)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status)

        val errors = mutableListOf<String>()
        model.resolveTimerConflict(conflict) { errors += it }
        waitUntil { core.database.habits.find(uid)?.status == HabitStatus.ARCHIVED }
        waitUntil { model.focusTimer.state.value.running == null }
        assertEquals(emptyList(), errors)
    }

    /** 任务正在计时时完成：Core 返回需要处理的冲突；确认后结束这次专注并完成任务。 */
    @Test
    fun resolvingATaskConflictEndsTheFocusThenCompletes() = runBlocking {
        val uid = model.taskCommands.save(TaskDraft(title = "示例：写报告"))
        startAndLoad()
        model.focusTimer.startTask(uid, null)
        waitUntil { model.focusTimer.state.value.running?.targetId == uid }

        model.taskCommands.toggleComplete(uid)
        val conflict = assertNotNull(model.timerConflict)
        assertEquals(TaskAction.MARK_COMPLETE, conflict.action)
        assertFalse(conflict.isHabit)
        assertEquals(TaskState.ACTIVE, core.database.tasks.find(uid)?.state)

        val errors = mutableListOf<String>()
        model.resolveTimerConflict(conflict) { errors += it }
        waitUntil { core.database.tasks.find(uid)?.state == TaskState.COMPLETED }
        waitUntil { model.focusTimer.state.value.running == null }
        assertEquals(emptyList(), errors)
    }

    /** 计时已不在（例如别处已结束）：什么也不做，也不报错（同 Mac：`running` 不匹配时直接返回）。 */
    @Test
    fun resolvingAStaleConflictDoesNothing() = runBlocking {
        val uid = model.habitCommands.save(HabitDraft(name = "示例：散步"))
        startAndLoad()
        val conflict = com.deadliner.windows.stores.TimerConflict(targetId = uid, title = "示例：散步", isHabit = true, action = null, delete = true)
        val errors = mutableListOf<String>()
        model.resolveTimerConflict(conflict) { errors += it }
        delay(300)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status)
        assertEquals(emptyList(), errors)
    }

    /** 注入的今天：启动对齐、全部刷新后不变、托盘准备回到它、跨天跟到新的一天。 */
    @Test
    fun injectedTodayDrivesHabitsAndTheBadge() = runBlocking {
        model.habitCommands.save(HabitDraft(name = "示例：喝水", startOn = LocalDate.now().minusDays(30)))
        startAndLoad()
        model.refreshAll()
        model.habitList.followToday()
        model.habitList.settle()
        assertEquals(fakeToday.toString(), model.habitList.state.value.selectedDate)
        assertEquals(1, model.pendingHabitCount())

        model.habitList.select(fakeToday.minusDays(1).toString())
        model.habitList.settle()
        model.prepareMenuBarPanel()
        waitUntil { model.habitList.state.value.selectedDate == fakeToday.toString() }

        // 跨天：停在旧的今天 → 跟到注入的新今天。
        fakeToday = fakeToday.plusDays(1)
        model.habitList.rollOverIfNeeded()
        waitUntil { model.habitList.state.value.selectedDate == fakeToday.toString() }
    }

    /** 弹出每日概览前与回到前台相同：别处（CLI）写入的任务在弹窗里就能看到。 */
    @Test
    fun openingTheDailyBriefRefreshesFirst() = runBlocking {
        startAndLoad()
        val elsewhere = TaskCommands(core.database) {}
        val uid = elsewhere.save(TaskDraft(title = "示例：CLI 写入"))
        delay(200)
        assertTrue(model.taskList.tasks.value.none { it.id == uid }, "别处写入不会自动刷新")
        assertFalse(model.openDailyBrief(), "宿主未就绪时不弹")
        model.dailyBriefHostReady = true
        assertTrue(model.openDailyBrief())
        assertTrue(model.dailyBriefOpen)
        waitUntil { model.taskList.tasks.value.any { it.id == uid } }
    }

    /** 启动时宿主还没出现：这次不弹、不记日期；宿主一出现就立即检查并弹出，不等下一个 30 秒。 */
    @Test
    fun hostBecomingReadyChecksImmediately() = runBlocking {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        startAndLoad()
        assertFalse(model.dailyBriefOpen)
        assertNull(settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        model.dailyBriefHostReady = true
        assertTrue(model.dailyBriefOpen)
        assertNotNull(settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        // 宿主离开再回来：今天已经弹过，不再弹。
        model.closeDailyBrief()
        model.dailyBriefHostReady = false
        model.dailyBriefHostReady = true
        assertFalse(model.dailyBriefOpen)
    }

    /**
     * A47：第一次打开与固定时间同时到期时弹两次，第二次（下一次检查）只把已开着的窗口带到最前，不开新窗口，
     * 也不把用户在习惯页翻到的日期拉回今天（Mac `prepareMenuBarPanel` 在弹窗的 `.onAppear` 里，DailyBrief.swift:147）。
     */
    @Test
    fun theSecondBriefReasonOnlyBringsTheOpenWindowForward() = runBlocking {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        settings.putInt(DailyBriefSettings.FIXED_MINUTES_KEY, 0)
        startAndLoad()
        model.dailyBriefHostReady = true
        assertTrue(model.dailyBriefOpen)
        assertEquals(0, model.dailyBriefActivation)
        assertNotNull(settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        assertNull(settings.string(DailyBriefSettings.LAST_FIXED_KEY))

        val picked = fakeToday.minusDays(1).toString()
        model.habitList.select(picked)
        waitUntil { model.habitList.state.value.selectedDate == picked }
        model.onSystemWake()
        assertTrue(model.dailyBriefOpen)
        assertEquals(1, model.dailyBriefActivation)
        assertNotNull(settings.string(DailyBriefSettings.LAST_FIXED_KEY))
        model.habitList.settle()
        assertEquals(picked, model.habitList.uiState.value.selectedDate)

        // 两个原因都弹过了；关掉后真正重新打开时才回到今天。
        model.onSystemWake()
        assertEquals(1, model.dailyBriefActivation)
        model.closeDailyBrief()
        assertTrue(model.openDailyBrief())
        assertEquals(1, model.dailyBriefActivation)
        waitUntil { model.habitList.state.value.selectedDate == fakeToday.toString() }
    }

    /** Lifi 卡片与头部按钮看同一个开关（Mac 两处都是 `LifiSettings.isAvailable`）。 */
    @Test
    fun lifiCardFollowsTheCoreAvailability() {
        assertEquals(com.deadliner.interfaces.LifiAvailability.isAvailable, model.lifi.isAvailable)
    }

    /** Core 因本机还不知道的习惯专注（CLI 刚开始）拒绝归档 / 删除时立即核对：不用回到前台，计时就出现，再试走冲突确认。 */
    @Test
    fun aCoreFocusRefusalReconcilesTheTimer() = runBlocking<Unit> {
        val uid = model.habitCommands.save(HabitDraft(name = "示例：冥想", startOn = LocalDate.now().minusDays(30)))
        startAndLoad()
        @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
        val now = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis())
        val cli = core.database.createFocusTimerService()
        assertEquals(FocusTimerOutcome.APPLIED, cli.execute(FocusTimerCommand.StartHabit(uid, FocusTimerMode.STOPWATCH, null), now).outcome)
        assertNull(model.focusTimer.state.value.running)

        assertEquals("请先结束正在进行的专注", assertFailsWith<HabitCommandException> { model.habitCommands.delete(uid) }.message)
        assertNull(model.timerConflict)
        waitUntil { model.focusTimer.state.value.running?.targetId == uid }

        model.habitCommands.delete(uid)
        assertEquals(uid, assertNotNull(model.timerConflict).targetId)
    }

    /** 专注冲突的本地化只认 Core 的那一句；其他 `IllegalStateException` 照原文报告。 */
    @Test
    fun onlyTheCoreFocusRefusalIsMappedToTheFocusPrompt() {
        val commands = HabitCommands(core.database) {}
        var reconciled = 0
        commands.onFocusUnresolved = { reconciled++ }
        val focus = assertFailsWith<HabitCommandException> {
            commands.focusGuard { error("End the active Habit focus before archiving or deleting it") }
        }
        assertEquals("请先结束正在进行的专注", focus.message)
        val other = assertFailsWith<HabitCommandException> { commands.focusGuard { error("database is locked") } }
        assertEquals("database is locked", other.message)
        val blank = assertFailsWith<HabitCommandException> { commands.focusGuard { throw IllegalStateException() } }
        assertEquals("操作失败", blank.message)
        assertEquals(7, commands.focusGuard { 7 })
        assertEquals(1, reconciled)
    }
}
