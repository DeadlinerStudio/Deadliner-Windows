package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusCompletionKind
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.FocusAlarmScheduler
import com.deadliner.windows.platform.ToastPort
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 04 号模块的专注计时：Mac `FocusTimerTests` 的计时流程（倒计时、暂停、继续、结束、完成已保存的任务、放弃、习惯计时的归档保护），
 * 以及 Mac 没有单测、Windows 补上的：结束并打卡（打卡型、计量型、非打卡日、计时期间习惯被改过）、任务专注统计、倒计时提醒的调用顺序。
 * 数据库在 build/test-data 下的临时目录；「CLI 开始的计时」用另一个 `FocusTimerService` 以过去的时间开始，免得等待。
 */
class FocusTimerFlowsTest {
    private lateinit var core: DesktopCoreContainer
    private val closeables = mutableListOf<AutoCloseable>()
    private val recorded = AtomicInteger()
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
        recorded.set(0)
    }

    @AfterTest
    fun tearDown() {
        closeables.asReversed().forEach { it.close() }
        core.close()
        Strings.language = previousLanguage
    }

    private fun <T : AutoCloseable> T.closing(): T = also { closeables += it }

    @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
    private fun coreNow(offsetSeconds: Long = 0) = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis() + offsetSeconds * 1000)

    private fun task(title: String): String = runBlocking { TaskCommands(core.database) {}.save(TaskDraft(title = title)) }

    private fun habit(draft: HabitDraft): String = runBlocking { HabitCommands(core.database) {}.save(draft) }

    /** 本地今天已经过去的秒数（减 1 秒余量），开始时间不早于今天 0 点。 */
    private fun secondsToday(max: Long): Long {
        val now = ZonedDateTime.now()
        val elapsed = Duration.between(now.toLocalDate().atStartOfDay(now.zone), now).seconds - 1
        return minOf(max, elapsed).coerceAtLeast(1)
    }

    private suspend fun FocusTimerStore.await(condition: (FocusTimerSnapshotState) -> Boolean): FocusTimerSnapshotState =
        withTimeout(5_000) { state.first(condition) }

    private suspend fun started(store: FocusTimerStore): FocusTimerStore {
        store.start()
        store.await { it.isLoaded && !it.isBusy }
        return store
    }

    private fun liveSessions() = core.database.focusSessions.list().filter { !it.isDeleted }

    @Test
    fun longRunningWarningAndCompletedResultDoNotReturnAfterReopeningTheDatabase() = runBlocking<Unit> {
        val directory = TestDirs.newTempDir("timer-reopen")
        val id = TestCore.open(directory).use { first ->
            val id = TaskCommands(first.database) {}.save(TaskDraft(title = "长时专注"))
            first.database.createFocusTimerService().execute(
                FocusTimerCommand.Start(id, FocusTimerMode.STOPWATCH, null), coreNow(-13 * 3600),
            )
            started(FocusTimerStore(first.database)).use { timer ->
                val state = timer.await { it.running != null }
                assertEquals("已经专注很久了，记得结束计时", state.warning)
                timer.finish()
                assertEquals(state.running?.sessionId, timer.await { it.result != null }.result?.sessionId)
            }
            id
        }
        TestCore.open(directory).use { reopened ->
            started(FocusTimerStore(reopened.database)).use { timer ->
                timer.reconcile()
                timer.settle()
                assertNull(timer.state.value.warning)
                assertNull(timer.state.value.running)
                assertNull(timer.state.value.result)
                val previous = reopened.database.focusSessions.list().single { !it.isDeleted }.uid
                // 只隐藏上一次的结果，同一任务在本次运行中完成时仍应显示。
                reopened.database.createFocusTimerService().execute(
                    FocusTimerCommand.Start(id, FocusTimerMode.STOPWATCH, null), coreNow(-60),
                )
                timer.reconcile()
                val running = assertNotNull(timer.await { it.running != null }.running)
                assertTrue(running.sessionId != previous)
                timer.finish()
                assertEquals(running.sessionId, timer.await { it.result != null }.result?.sessionId)
            }
        }
    }

    @Test
    fun closedTimerIgnoresLateConflictConfirmation() = runBlocking<Unit> {
        val id = task("退出后继续")
        core.database.createFocusTimerService().execute(
            FocusTimerCommand.Start(id, FocusTimerMode.STOPWATCH, null), coreNow(-60),
        )
        val timer = started(FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing())
        val session = assertNotNull(timer.await { it.running != null }.running).sessionId
        timer.close()
        timer.resolveTaskChange(id, TaskAction.MARK_COMPLETE, delete = false)
        assertEquals(TaskState.ACTIVE, core.database.tasks.find(id)?.state)
        assertEquals(0, recorded.get())
        assertTrue(liveSessions().isEmpty())
        val reopened = started(FocusTimerStore(core.database).closing())
        assertEquals(session, reopened.await { it.running != null }.running?.sessionId)
    }

    @Test
    fun closedTimerIgnoresLateHabitDeletion() = runBlocking<Unit> {
        val id = habit(HabitDraft(name = "保留习惯", startOn = LocalDate.now().minusDays(1)))
        core.database.createFocusTimerService().execute(
            FocusTimerCommand.StartHabit(id, FocusTimerMode.STOPWATCH, null), coreNow(-60),
        )
        val timer = started(FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing())
        timer.await { it.running?.isHabit == true }
        timer.close()
        timer.resolveHabitChange(id, delete = true) { fail("已关闭的计时器不应发出删除回调") }
        assertFalse(assertNotNull(core.database.habits.find(id)).isDeleted)
        assertEquals(0, recorded.get())
        assertTrue(liveSessions().isEmpty())
    }

    /** Mac `testCountdownPauseResumeFinishAndCompleteTask`（FocusTimerTests.swift:44-90）。 */
    @Test
    fun countdownPauseResumeFinishAndCompleteTask() = runBlocking<Unit> {
        val taskId = task("示例专注任务")
        val store = started(FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing())
        store.startTask(taskId, 25)
        var running = assertNotNull(store.await { it.running != null && !it.isBusy }.running)
        assertEquals(taskId, running.targetId)
        assertFalse(running.isHabit)
        assertTrue(running.isCountdown)
        assertTrue(running.isRunning)
        assertEquals(25 * 60L, running.plannedSeconds)
        assertTrue((running.remainingSeconds ?: 0) in (25 * 60L - 2)..(25 * 60L), "${running.remainingSeconds}")

        // 同一时间只能有一个专注。
        store.startTask(task("示例另一个任务"), minutes = null)
        assertEquals("已经有一个正在进行的专注，请先结束它", store.await { it.errorMessage != null && !it.isBusy }.errorMessage)
        assertEquals(taskId, store.state.value.running?.targetId)

        store.pause()
        running = assertNotNull(store.await { it.running?.isRunning == false && !it.isBusy }.running)
        assertTrue(running.canResume)
        store.resume()
        store.await { it.running?.isRunning == true && !it.isBusy }

        // Core 按整秒计算，不满 1 秒的专注不会保存（与手机相同）。
        delay(1_200)
        store.finish()
        val state = store.await { it.result != null }
        assertNull(state.errorMessage)
        assertNull(state.running)
        val result = assertNotNull(state.result)
        assertEquals("示例专注任务", result.title)
        assertTrue(result.canCompleteTask)
        assertFalse(result.taskCompleted)
        withTimeout(5_000) { while (recorded.get() == 0) delay(20) }
        assertEquals(1, liveSessions().size)

        store.completeSavedTask()
        assertTrue(store.await { it.result?.taskCompleted == true }.result!!.isHabit.not())
        assertEquals(TaskState.COMPLETED, core.database.tasks.find(taskId)?.state)
        assertEquals(FocusCompletionKind.FOCUS_ONLY, liveSessions().single().completionKind)
    }

    /** Mac `testDiscardSavesNothingAndHabitArchiveIsGuarded`（FocusTimerTests.swift:114-136）。 */
    @Test
    fun discardSavesNothingAndHabitArchiveIsGuarded() = runBlocking<Unit> {
        val habitId = habit(HabitDraft(name = "示例专注习惯"))
        val store = started(FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing())
        store.startHabit(habitId, 10)
        val running = assertNotNull(store.await { it.running != null && !it.isBusy }.running)
        assertTrue(running.isHabit)
        assertTrue(store.isTiming(habitId))

        val commands = HabitCommands(core.database) {}
        val conflicts = mutableListOf<TimerConflict>()
        commands.isTiming = store::isTiming
        commands.onTimerConflict = { conflicts += it }
        commands.archive(habitId)
        assertEquals(true, conflicts.single().isHabit)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(habitId)?.status)

        store.discard()
        val state = store.await { it.running == null && !it.isBusy }
        assertNull(state.result)
        assertNull(state.errorMessage)
        assertEquals(0, liveSessions().size)
    }

    /** 没有结果时「完成任务」、不是习惯计时时「结束并打卡」都不处理（Mac 的 guard，FocusTimerStore.swift:140, 149）。 */
    @Test
    fun guardedCommandsIgnoreMissingTargets() = runBlocking<Unit> {
        val store = started(FocusTimerStore(core.database).closing())
        store.completeSavedTask()
        store.finishAndRecordHabit(null)
        store.settle()
        assertNull(store.state.value.errorMessage)
        val taskId = task("写报告")
        store.startTask(taskId, null)
        store.await { it.running != null && !it.isBusy }
        store.finishAndRecordHabit(3)
        store.settle()
        assertEquals(taskId, store.state.value.running?.targetId)
        assertNull(store.state.value.errorMessage)
    }

    /** 打卡型：结束并打卡 → 会话为「记录了习惯」、记录 1 次，当天完成；结果页显示已打卡（Core HabitFocusOperations.finishAndRecord）。 */
    @Test
    fun finishAndRecordChecksInACheckOffHabit() = runBlocking<Unit> {
        val habitId = habit(HabitDraft(name = "冥想", startOn = LocalDate.now().minusDays(10)))
        core.database.createFocusTimerService().execute(FocusTimerCommand.StartHabit(habitId, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(300)))
        val store = started(FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing())
        val running = assertNotNull(store.await { it.running != null }.running)
        val context = assertNotNull(running.habit)
        assertFalse(context.isQuantity)
        assertTrue(context.canRecord)
        assertTrue(running.canFinishAndRecord)
        assertEquals(0, context.completed)
        assertEquals(1, context.target)
        assertEquals("今日 0/1", FocusTimerTexts.habitToday(context))
        assertNull(FocusTimerTexts.recordAmount(5, context))

        store.finishAndRecordHabit(null)
        val result = assertNotNull(store.await { it.result != null }.result)
        assertTrue(result.isHabit)
        assertTrue(result.recordedHabit)
        assertEquals("冥想", result.title)
        val session = liveSessions().single()
        assertEquals(FocusCompletionKind.FOCUS_AND_HABIT_RECORDED, session.completionKind)
        assertEquals(1, session.habitRecordedAmount)
        assertEquals(LocalDate.now().toString(), session.habitOccurredOn)
        assertEquals(1, core.database.habits.records(habitId).filter { it.occurredOn == LocalDate.now().toString() }.sumOf { it.count })
        withTimeout(5_000) { while (recorded.get() == 0) delay(20) }
    }

    /** 计量型：数量加到当天，不封顶（HabitFocusOperations.kt:117-120）。 */
    @Test
    fun finishAndRecordAddsTheAmountUncapped() = runBlocking<Unit> {
        val habitId = habit(
            HabitDraft(
                name = "喝水", startOn = LocalDate.now().minusDays(10), trackingMode = HabitTrackingMode.QUANTITY,
                unit = "ml", defaultIncrement = 250, targetCount = 1000,
            ),
        )
        core.database.createFocusTimerService().execute(FocusTimerCommand.StartHabit(habitId, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(120)))
        val store = started(FocusTimerStore(core.database).closing())
        val context = assertNotNull(store.await { it.running?.habit != null }.running?.habit)
        assertTrue(context.isQuantity)
        assertEquals("ml", context.unit)
        assertEquals("1500ml", FocusTimerTexts.habitAmount(1500, context))
        assertEquals(1500, FocusTimerTexts.recordAmount(1500, context))
        assertEquals(9999, FocusTimerTexts.recordAmount(20000, context))

        store.finishAndRecordHabit(1500)
        assertTrue(store.await { it.result != null }.result!!.recordedHabit)
        assertEquals(1500, liveSessions().single().habitRecordedAmount)
        assertEquals(1500, core.database.habits.records(habitId).filter { it.occurredOn == LocalDate.now().toString() }.sumOf { it.count })
    }

    /** 今天不用打卡的习惯可以专注，但不能结束并打卡；「结束」保存为仅专注。 */
    @Test
    fun habitNotDueTodayCanOnlyFinish() = runBlocking<Unit> {
        val todayBit = 1 shl (LocalDate.now().dayOfWeek.value - 1)
        val habitId = habit(HabitDraft(name = "跑步", startOn = LocalDate.now().minusDays(10), weekdaysMask = HabitDraft.ALL_WEEKDAYS and todayBit.inv()))
        core.database.createFocusTimerService().execute(FocusTimerCommand.StartHabit(habitId, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(60)))
        val store = started(FocusTimerStore(core.database).closing())
        val running = assertNotNull(store.await { it.running != null }.running)
        assertFalse(running.canFinishAndRecord)
        assertEquals(false, running.habit?.canRecord)
        store.finish()
        store.await { it.result != null }
        assertEquals(FocusCompletionKind.FOCUS_ONLY, liveSessions().single().completionKind)
        assertNull(liveSessions().single().habitRecordedAmount)
    }

    /**
     * 计时期间在别处改过这个习惯：Core 按开始时读到的 `updatedAt` 拒绝（「当前状态下不能执行这个操作」），计时继续；
     * 核对（reconcile）后读到新的 `updatedAt`，再结束并打卡就成功（data04 §5.3 的边界，照 Core）。
     */
    @Test
    fun finishAndRecordRefusesAHabitEditedDuringTheFocus() = runBlocking<Unit> {
        val habitId = habit(HabitDraft(name = "读书", startOn = LocalDate.now().minusDays(10)))
        core.database.createFocusTimerService().execute(FocusTimerCommand.StartHabit(habitId, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(90)))
        val store = started(FocusTimerStore(core.database).closing())
        store.await { it.running?.habit != null }

        val later = HabitCommands(core.database, clock = { Instant.now().plusSeconds(5) }) {}
        later.save(assertNotNull(later.draft(habitId)).copy(note = "改过"))
        store.finishAndRecordHabit(null)
        val refused = store.await { it.errorMessage != null && !it.isBusy }
        assertEquals("当前状态下不能执行这个操作", refused.errorMessage)
        assertNotNull(refused.running)
        assertTrue(liveSessions().isEmpty())

        store.reconcile()
        store.settle()
        store.finishAndRecordHabit(null)
        assertTrue(store.await { it.result != null }.result!!.recordedHabit)
    }

    /** 编辑器的「今天专注 / 累计专注」（Mac FocusTimerStore.swift:158-162, 206-209）。 */
    @Test
    fun selectTaskReadsTheTasksFocusStatistics() = runBlocking<Unit> {
        val a = task("任务 A")
        val b = task("任务 B")
        val cli = core.database.createFocusTimerService()
        val ago = secondsToday(600)
        cli.execute(FocusTimerCommand.Start(a, FocusTimerMode.STOPWATCH, null), coreNow(-ago))
        val aSeconds = assertNotNull(cli.execute(FocusTimerCommand.Finish, coreNow(-ago / 2)).session).durationSeconds
        val store = started(FocusTimerStore(core.database).closing())

        store.selectTask(a)
        var state = store.await { it.selectedTaskId == a && it.selectedTaskTotalSeconds == aSeconds }
        assertEquals(aSeconds, state.selectedTaskTodaySeconds)
        store.selectTask(b)
        state = store.await { it.selectedTaskId == b && it.selectedTaskTotalSeconds == 0L }
        assertEquals(0L, state.selectedTaskTodaySeconds)

        // Core 忙时忽略选择（照搬 Mac，gaps §1 #10）：Core 选中的不是 selectedTaskId，数字不更新。
        store.startTask(b, null)
        store.selectTask(a)
        state = store.await { it.running != null && !it.isBusy }
        assertEquals(a, state.selectedTaskId)
        assertEquals(0L, state.selectedTaskTotalSeconds)
        store.selectTask(a)
        assertEquals(aSeconds, store.await { it.selectedTaskTotalSeconds == aSeconds }.selectedTaskTodaySeconds)
        store.selectTask(null)
        assertNull(store.await { it.selectedTaskId == null }.selectedTaskId)
    }

    /** 已用 0 秒时直接调「结束」：Core 拒绝「专注时长无效」，不保存记录（界面上按钮是禁用的，gaps §2.4）；dismissResult 同时清掉错误。 */
    @Test
    fun finishingAtZeroSecondsIsRejected() = runBlocking<Unit> {
        val store = started(FocusTimerStore(core.database).closing())
        store.startTask(task("立刻结束"), null)
        val running = assertNotNull(store.await { it.running != null && !it.isBusy }.running)
        assertFalse(running.canFinish)
        store.finish()
        val state = store.await { it.errorMessage != null && !it.isBusy }
        assertEquals("专注时长无效", state.errorMessage)
        assertNotNull(state.running)
        assertTrue(liveSessions().isEmpty())
        store.dismissResult()
        assertNull(store.state.value.errorMessage)
    }

    /** 照搬 Mac：习惯计时选「仅结束」，结果页也显示已打卡（会话总带 habitOccurredOn），而实际没有打卡。 */
    @Test
    fun habitResultAlwaysShowsRecorded() = runBlocking<Unit> {
        val habitId = habit(HabitDraft(name = "拉伸", startOn = LocalDate.now().minusDays(10)))
        core.database.createFocusTimerService().execute(FocusTimerCommand.StartHabit(habitId, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(60)))
        val store = started(FocusTimerStore(core.database).closing())
        store.await { it.running != null }
        store.finish()
        val result = assertNotNull(store.await { it.result != null }.result)
        assertTrue(result.recordedHabit)
        assertNull(liveSessions().single().habitRecordedAmount)
        assertTrue(core.database.habits.records(habitId).none { !it.isDeleted && it.occurredOn == LocalDate.now().toString() })
    }

    /**
     * 倒计时提醒的调用：开始 → 排；暂停 → 撤；继续 → 按新的时间排；核对时时间不变 → 不重排；结束 → 撤（Core FocusTimerService.kt）。
     * 通知开关关着时 Core 给出「无法安排…」警告（下一次走秒后就消失，Core 行为）。
     */
    @Test
    fun countdownAlarmFollowsTheTimer() = runBlocking<Unit> {
        val settings = SettingsStore(TestDirs.newTempDir("focus-alarm").resolve(SettingsStore.FILE_NAME))
        val toasts = RecordingToasts()
        val scheduler = FocusAlarmScheduler(settings, toasts).closing()
        val store = started(FocusTimerStore(core.database, alarm = scheduler).closing())
        val taskId = task("写周报")

        store.startTask(taskId, 25)
        store.settle()
        assertEquals("无法安排倒计时结束提醒，请在设置中开启通知", store.state.value.warning)
        assertTrue(toasts.calls.none { it.startsWith("schedule") })
        store.discard()
        store.await { it.running == null && !it.isBusy }
        // 放弃时 Core 也会撤（不认识的 sessionUid 照样按 id 撤一次）。
        assertEquals(1, toasts.calls.count { it.startsWith("remove focus-timer.") })
        toasts.calls.clear()

        settings.putBoolean(FocusSettings.NOTIFICATIONS_ENABLED_KEY, true)
        store.startTask(taskId, 25)
        val session = assertNotNull(store.await { it.running != null && !it.isBusy }.running).sessionId
        val tag = "focus-timer.$session"
        assertEquals(listOf("schedule $tag"), toasts.calls.map { it.substringBefore(" @") })
        assertNull(store.state.value.warning)
        assertEquals(FocusAlarmScheduler.Route.TOAST, scheduler.route(session))
        store.pause()
        store.await { it.running?.isRunning == false && !it.isBusy }
        store.resume()
        store.await { it.running?.isRunning == true && !it.isBusy }
        store.reconcile()
        store.settle()
        delay(1_200) // 不满 1 秒的专注不能结束
        store.finish()
        store.await { it.running == null && !it.isBusy }
        assertEquals(listOf("schedule $tag", "remove $tag", "schedule $tag", "remove $tag"), toasts.calls.map { it.substringBefore(" @") })
        assertEquals("专注结束", toasts.titles.last())
        assertEquals("「写周报」的倒计时已经结束", toasts.bodies.last())
        assertEquals("kind=FOCUS_TIMER&ownerUid=$session", toasts.tags.last())
    }

    /**
     * 审查修复：Toast 端口抛异常不能传进 Core（Core 已先写库，再调端口；抛出会让界面停在旧的计时上并显示异常文字）。
     * 倒计时开始 → 放弃：计时清空、没有错误。
     */
    @Test
    fun throwingToastPortDoesNotBreakTheTimer() = runBlocking<Unit> {
        val settings = SettingsStore(TestDirs.newTempDir("focus-alarm-throw").resolve(SettingsStore.FILE_NAME))
        settings.putBoolean(FocusSettings.NOTIFICATIONS_ENABLED_KEY, true)
        val toasts = object : ToastPort {
            override val isAvailable = true
            override fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String): Boolean = error("WinRT gone")
            override fun removeScheduled(id: String) = error("WinRT gone")
            override fun show(title: String, body: String, tag: String) = error("WinRT gone")
        }
        val scheduler = FocusAlarmScheduler(settings, toasts).closing()
        val store = started(FocusTimerStore(core.database, alarm = scheduler).closing())
        store.startTask(task("抛异常"), 25)
        val running = assertNotNull(store.await { it.running != null && !it.isBusy }.running)
        assertNull(store.state.value.errorMessage)
        assertNull(store.state.value.warning)
        assertEquals(FocusAlarmScheduler.Route.IN_APP, scheduler.route(running.sessionId))
        store.discard()
        val state = store.await { it.running == null && !it.isBusy }
        assertNull(state.errorMessage)
        assertNull(scheduler.route(running.sessionId))
        assertTrue(liveSessions().isEmpty())
    }

    /** 审查修复：db 线程还在忙、命令还排着队时退出，也等命令执行完再停止（Core 这时还没有置 `isBusy`）。 */
    @Test
    fun closeWaitsForACommandThatIsStillQueued() = runBlocking<Unit> {
        val taskId = task("退出前结束")
        core.database.createFocusTimerService().execute(FocusTimerCommand.Start(taskId, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(60)))
        val store = started(FocusTimerStore(core.database).closing())
        store.await { it.running != null }
        CoreDispatchers.db.executor.execute { Thread.sleep(150) }
        store.finish()
        store.close()
        assertEquals(1, liveSessions().size)
    }

    /** 上限仍是半秒：db 线程一直不空时，退出不会一直等下去。 */
    @Test
    fun closeGivesUpAfterHalfASecond() = runBlocking<Unit> {
        val store = started(FocusTimerStore(core.database).closing())
        val release = CountDownLatch(1)
        CoreDispatchers.db.executor.execute { release.await(10, TimeUnit.SECONDS) }
        try {
            store.finish()
            val start = System.nanoTime()
            store.close()
            val millis = Duration.ofNanos(System.nanoTime() - start).toMillis()
            assertTrue(millis in 400..3_000, "$millis ms")
        } finally {
            release.countDown()
        }
    }

    /** 记录 Toast 端口调用的替身（线程安全）。 */
    class RecordingToasts(override var isAvailable: Boolean = true) : ToastPort {
        val calls: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val titles: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val bodies: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val tags: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        var scheduleSucceeds = true

        override fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String): Boolean {
            calls += "schedule $id @$fireAt"
            titles += title; bodies += body; tags += tag
            return scheduleSucceeds
        }

        override fun removeScheduled(id: String) {
            calls += "remove $id"
        }

        override fun show(title: String, body: String, tag: String) {
            calls += "show $tag"
            titles += title; bodies += body; tags += tag
        }
    }
}
