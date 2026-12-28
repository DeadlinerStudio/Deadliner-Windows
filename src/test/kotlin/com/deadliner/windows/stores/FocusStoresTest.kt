package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.focus.FocusTimerWarning
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 专注统计与专注计时（Mac `FocusStore.swift:82-90`、`FocusTimerStore.swift`；`FocusTimerTests` 的非界面部分）。
 * 「CLI 开始的计时」用另一个 `FocusTimerService` 直接写同一个数据库来模拟。数据库在 build/test-data 下的临时目录。
 */
class FocusStoresTest {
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

    private fun habit(name: String): String = runBlocking { HabitCommands(core.database) {}.save(HabitDraft(name = name)) }

    /** 本地今天已经过去的秒数（减 1 秒余量），开始时间不早于今天 0 点，保证这次专注算在「今天」。 */
    private fun secondsToday(max: Long): Long {
        val now = ZonedDateTime.now()
        val elapsed = Duration.between(now.toLocalDate().atStartOfDay(now.zone), now).seconds - 1
        return minOf(max, elapsed).coerceAtLeast(1)
    }

    private suspend fun FocusTimerStore.await(condition: (FocusTimerSnapshotState) -> Boolean): FocusTimerSnapshotState =
        withTimeout(5_000) { state.first(condition) }

    @Test
    fun summaryCountsSavedSessions() = runBlocking<Unit> {
        val focus = FocusStore(core.database).closing()
        assertEquals(FocusSummary(), focus.summary.value)
        assertEquals(FocusSummary.Totals.ZERO, focus.loadSummary().today)

        val uid = task("写报告")
        val seconds = secondsToday(1500)
        val cli = core.database.createFocusTimerService()
        assertEquals(FocusTimerOutcome.APPLIED, cli.execute(FocusTimerCommand.Start(uid, FocusTimerMode.STOPWATCH, null), coreNow(-seconds)).outcome)
        // 正在进行的不算。
        assertEquals(0, focus.loadSummary().allTime.sessionCount)
        val finished = cli.execute(FocusTimerCommand.Finish, coreNow())
        assertEquals(FocusTimerOutcome.APPLIED, finished.outcome)
        val saved = assertNotNull(finished.session).durationSeconds

        focus.refreshSummary()
        val summary = withTimeout(5_000) { focus.summary.first { it.allTime.sessionCount == 1 } }
        assertEquals(FocusSummary.Totals(saved, 1), summary.allTime)
        assertEquals(FocusSummary.Totals(saved, 1), summary.today)
        assertEquals(FocusSummary.Totals(saved, 1), summary.thisWeek)
        assertEquals(FocusSummary.Totals(saved, 1), summary.thisMonth)
        assertTrue(saved in (seconds - 2)..(seconds + 2), "$saved vs $seconds")
        assertEquals(7, summary.recentDays.size)
        assertEquals(LocalDate.now().toString(), summary.recentDays.last().date)
        assertEquals(saved, summary.recentDays.last().seconds)
    }

    /** CLI 开始的计时：核对后出现在 running 里；每秒刷新；暂停、继续、结束（FocusTimerStore.swift:92-102, 202-260）。 */
    @Test
    fun observesTimerStartedElsewhereAndControlsIt() = runBlocking<Unit> {
        val uid = task("写报告")
        val cli = core.database.createFocusTimerService()
        assertEquals(FocusTimerOutcome.APPLIED, cli.execute(FocusTimerCommand.Start(uid, FocusTimerMode.STOPWATCH, null), coreNow(-secondsToday(600))).outcome)

        val store = FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing()
        assertFalse(store.state.value.isLoaded)
        store.start()
        var state = store.await { it.isLoaded && it.running != null }
        val running = assertNotNull(state.running)
        assertEquals(uid, running.targetId)
        assertEquals("写报告", running.title)
        assertFalse(running.isHabit)
        assertFalse(running.isCountdown)
        assertTrue(running.isRunning)
        assertTrue(running.canPause && !running.canResume && running.canFinish && running.canFinishAndComplete)
        assertNull(running.progress)
        assertEquals(running.elapsedSeconds, running.displaySeconds)
        assertNull(state.errorMessage)
        assertEquals(0, recorded.get()) // 启动时已有的状态不算新结果
        assertFalse(store.isTiming(uid)) // 任务计时，不是习惯

        // 秒针：每秒让 Core 重新计算显示时间。
        val first = running.elapsedSeconds
        state = store.await { (it.running?.elapsedSeconds ?: 0) > first }

        store.pause()
        state = store.await { it.running?.isRunning == false && !it.isBusy }
        assertTrue(state.running!!.canResume)
        assertNull(state.errorMessage)
        store.resume()
        store.await { it.running?.isRunning == true && !it.isBusy }

        store.finish()
        state = store.await { it.running == null && it.result != null }
        val result = assertNotNull(state.result)
        assertEquals("写报告", result.title)
        assertFalse(result.isHabit)
        assertTrue(result.canCompleteTask)
        assertFalse(result.taskCompleted)
        assertTrue(result.seconds >= first)
        withTimeout(5_000) { while (recorded.get() == 0) delay(20) }
        assertTrue(state.todaySeconds >= result.seconds - 1)
        assertNull(state.errorMessage)
        store.dismissResult()
        assertNull(store.state.value.result)
    }

    /** [FocusTimerStore.settle] 之后快照已是命令的结果（命令 → Core 内部 launch → 收集，03 审查修复）。 */
    @Test
    fun settleWaitsForTheCommandResult() = runBlocking<Unit> {
        val uid = task("写周报")
        val store = FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing()
        store.start()
        store.await { it.isLoaded }
        store.startTask(uid, 25)
        store.settle()
        assertEquals(uid, store.state.value.running?.targetId)
        assertTrue(store.state.value.running!!.isCountdown)
        store.pause()
        store.settle()
        assertEquals(false, store.state.value.running?.isRunning)
        store.discard()
        store.settle()
        assertNull(store.state.value.running)
        // 没有计时时再暂停：Core 的结果说明进 errorMessage；关闭结果后不会被下一次状态写回。
        store.pause()
        store.settle()
        assertNotNull(store.state.value.errorMessage)
        store.dismissResult()
        store.reconcile()
        store.settle()
        assertNull(store.state.value.errorMessage)
    }

    @Test
    fun reconcilePicksUpChangesFromTheCli() = runBlocking<Unit> {
        val uid = task("写报告")
        val store = FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing()
        store.start()
        store.await { it.isLoaded }
        assertNull(store.state.value.running)

        val cli = core.database.createFocusTimerService()
        cli.execute(FocusTimerCommand.Start(uid, FocusTimerMode.COUNTDOWN, 25 * 60L), coreNow(-secondsToday(60)))
        store.reconcile()
        val running = assertNotNull(store.await { it.running != null }.running)
        assertTrue(running.isCountdown)
        assertEquals(25 * 60L, running.plannedSeconds)
        assertEquals(running.remainingSeconds, running.displaySeconds)
        assertTrue((running.progress ?: 0.0) > 0.0)

        // 本机的命令在 CLI 计时进行中开始另一个：Core 拒绝，提示文字。
        store.startTask(task("另一个"), minutes = null)
        assertEquals("已经有一个正在进行的专注，请先结束它", store.await { it.errorMessage != null }.errorMessage)

        cli.execute(FocusTimerCommand.Finish, coreNow())
        store.reconcile()
        store.await { it.running == null }
        withTimeout(5_000) { while (recorded.get() == 0) delay(20) }
    }

    /** 正在计时的习惯：归档时交给冲突确认；确认后先结束专注，再归档（FocusTimerStore.swift:178-190）。 */
    @Test
    fun habitTimerConflictResolvesThroughCore() = runBlocking<Unit> {
        val uid = habit("冥想")
        val store = FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing()
        store.start()
        store.await { it.isLoaded }
        store.startHabit(uid, minutes = null)
        val running = assertNotNull(store.await { it.running != null && !it.isBusy }.running)
        assertTrue(running.isHabit)
        assertEquals(uid, running.targetId)
        assertNotNull(running.habit)
        assertEquals("冥想", running.habit?.name)
        assertTrue(store.isTiming(uid))
        assertFalse(store.isTiming("other"))

        val commands = HabitCommands(core.database) {}
        val conflicts = mutableListOf<TimerConflict>()
        commands.isTiming = store::isTiming
        commands.onTimerConflict = { conflicts += it }
        commands.archive(uid)
        assertEquals(listOf(TimerConflict(uid, "冥想", true, null, false, conflicts.single().id)), conflicts)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status)

        assertNull(store.resolveTaskChange(uid, null, delete = false)) // 不是任务计时：不处理
        assertNull(store.resolveHabitChange(uid, delete = false))
        assertEquals(HabitStatus.ARCHIVED, core.database.habits.find(uid)?.status)
        store.await { it.running == null }
        assertTrue(recorded.get() >= 1)
        assertNull(store.resolveHabitChange(uid, delete = true)) // 已经没有计时
    }

    @Test
    fun taskTimerConflictFinishesAndCompletes() = runBlocking<Unit> {
        val uid = task("写报告")
        val store = FocusTimerStore(core.database) { recorded.incrementAndGet() }.closing()
        store.start()
        store.await { it.isLoaded }
        store.startTask(uid, minutes = 30)
        store.await { it.running != null && !it.isBusy }
        assertNull(store.resolveTaskChange(uid, com.deadliner.domain.task.TaskAction.MARK_COMPLETE, delete = false))
        assertEquals(TaskState.COMPLETED, core.database.tasks.find(uid)?.state)
        store.await { it.running == null }
    }

    /**
     * 节拍固定在起点的整数秒上（同 Mac 的重复 `Timer`，FocusTimerStore.swift:248-260）：每次执行花 30 ms、醒来晚 5 ms 也不累积；
     * db 线程卡住 3.5 秒时错过的几拍合并成一次，之后仍在原来的节拍上。
     */
    @Test
    fun theTickerDoesNotDrift() = runBlocking<Unit> {
        val millis = 1_000_000L
        val start = 7L * millis + 123
        var now = start
        val ticks = mutableListOf<Long>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            FocusTimerStore.tickEvery(1_000, nanoTime = { now }, wait = { now += (it + 5) * millis }) {
                ticks += (now - start) / millis
                now += if (ticks.size == 100) 3_500 * millis else 30 * millis
                if (ticks.size == 150) throw CancellationException()
            }
        }
        job.join()
        assertEquals((1L..100).toList(), ticks.take(100).map { it / 1_000 })
        assertEquals((104L..153).toList(), ticks.drop(100).map { it / 1_000 })
        assertTrue(ticks.all { it % 1_000 <= 6 }, "every tick lands right after the fixed beat: $ticks")
    }

    @Test
    fun textsMatchMac() {
        assertEquals("1:05:09", FocusTimerStore.clock(3909))
        assertEquals("25:00", FocusTimerStore.clock(1500))
        assertEquals("00:00", FocusTimerStore.clock(-5))
        assertNull(FocusTimerStore.message(FocusTimerOutcome.APPLIED))
        assertNull(FocusTimerStore.message(FocusTimerOutcome.NO_OP))
        assertEquals("请先结束正在进行的专注", FocusTimerStore.message(FocusTimerOutcome.TIMER_REQUIRES_RESOLUTION))
        assertEquals("当前状态下不能执行这个操作", FocusTimerStore.message(FocusTimerOutcome.INVALID_STATE))
        assertEquals("已经专注很久了，记得结束计时", FocusTimerStore.warningText(FocusTimerWarning.LONG_RUNNING))
        // 每个结果和警告都有文案（不会落到 key 本身以外的空串）。
        FocusTimerOutcome.entries.forEach { outcome -> FocusTimerStore.message(outcome)?.let { assertTrue(it.isNotBlank()) } }
        FocusTimerWarning.entries.forEach { assertTrue(FocusTimerStore.warningText(it).isNotBlank()) }
        Strings.language = AppLanguage.EN
        assertEquals("End the running focus session first", FocusTimerStore.message(FocusTimerOutcome.TIMER_REQUIRES_RESOLUTION))
    }
}
