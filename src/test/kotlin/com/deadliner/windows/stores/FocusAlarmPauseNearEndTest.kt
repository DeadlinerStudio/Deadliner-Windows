package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.focus.FocusTimerState
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.FocusAlarmScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 审查修复（04-habits-focus/0）：倒计时最后 200 ms 内的暂停 / 结束 / 放弃不能响「专注结束」。
 *
 * 用真实的 Core `FocusTimerService` 和 [FocusAlarmScheduler]，两边共用一个模拟时钟（端口比 Core 晚 1 ms 读到时间，
 * 与实际调用顺序相同）。Mac `cancelCountdown` 总是撤掉待送达的提醒（Stores/FocusTimerStore.swift:347-350）；
 * Core 只在自己的时钟已到 `fireAt` 时才因到点而 cancel（FocusTimerEngine `countdownElapsed`），那时提醒照常送达。
 */
@Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
class FocusAlarmPauseNearEndTest {
    private lateinit var core: DesktopCoreContainer
    private var previousLanguage = Strings.language

    /** Core 收到的时间；端口读到的是它后 1 ms。 */
    @Volatile private var simulated: Instant = Instant.parse("2026-12-08T09:00:00Z")

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
    }

    @AfterTest
    fun tearDown() {
        core.close()
        Strings.language = previousLanguage
    }

    private fun coreAt(instant: Instant) = kotlinx.datetime.Instant.fromEpochMilliseconds(instant.toEpochMilli())

    private class Run(val scheduler: FocusAlarmScheduler, val toasts: FocusTimerFlowsTest.RecordingToasts, val fired: MutableList<String>)

    private fun scheduler(toastAvailable: Boolean): Run {
        val settings = SettingsStore(TestDirs.newTempDir("focus-alarm-near-end").resolve(SettingsStore.FILE_NAME))
        settings.putBoolean(FocusSettings.NOTIFICATIONS_ENABLED_KEY, true)
        val toasts = FocusTimerFlowsTest.RecordingToasts(isAvailable = toastAvailable)
        val fired = CopyOnWriteArrayList<String>()
        val alarm = FocusAlarmScheduler(settings, toasts, onInAppAlarm = { fired += it }, now = { simulated.plusMillis(1) }, dispatcher = Dispatchers.Default)
        return Run(alarm, toasts, fired)
    }

    /** 开始 60 秒倒计时，再在 `fireAt − beforeEndMillis` 执行 [command]。返回 sessionUid。 */
    private suspend fun startThen(run: Run, beforeEndMillis: Long, command: FocusTimerCommand): String {
        val taskId = TaskCommands(core.database) {}.save(TaskDraft(title = "写周报"))
        val service = core.database.createFocusTimerService(run.scheduler)
        val start = Instant.now().minusSeconds(120)
        simulated = start
        val started = service.execute(FocusTimerCommand.Start(taskId, FocusTimerMode.COUNTDOWN, 60), coreAt(start))
        assertEquals(FocusTimerOutcome.APPLIED, started.outcome)
        val session = assertNotNull(started.activeTimer).sessionUid
        simulated = start.plusSeconds(60).minusMillis(beforeEndMillis)
        val result = service.execute(command, coreAt(simulated))
        assertEquals(FocusTimerOutcome.APPLIED, result.outcome, "$command at fireAt-${beforeEndMillis}ms")
        if (command == FocusTimerCommand.Pause) {
            // Core 按整秒截断：还剩 1 秒、暂停中，没有到点。
            assertEquals(FocusTimerState.PAUSED, result.activeTimer?.state)
            assertEquals(1L, result.snapshot?.remainingSeconds)
        }
        return session
    }

    /** Toast 路线：最后 200 ms 内暂停 / 放弃 / 结束，计划的「专注结束」要撤掉（Mac 照样撤）。 */
    @Test
    fun pauseDiscardOrFinishJustBeforeTheEndRemovesTheScheduledToast() = runBlocking<Unit> {
        for ((before, command) in listOf(150L to FocusTimerCommand.Pause, 199L to FocusTimerCommand.Pause, 100L to FocusTimerCommand.Discard, 50L to FocusTimerCommand.Finish)) {
            val run = scheduler(toastAvailable = true)
            run.scheduler.use {
                val session = startThen(run, before, command)
                val id = FocusAlarmScheduler.id(session)
                assertEquals(listOf("schedule $id", "remove $id"), run.toasts.calls.map { it.substringBefore(" @") }, "$command at fireAt-${before}ms")
            }
            // 暂停的计时还在：清掉再开下一个（不经本次的提醒端口）。
            core.database.createFocusTimerService().execute(FocusTimerCommand.Discard, coreAt(simulated))
        }
    }

    /** 进程内路线（Toast 不可用）：最后 200 ms 内暂停，计时窗不弹、不响。 */
    @Test
    fun pauseJustBeforeTheEndDoesNotRingInApp() = runBlocking<Unit> {
        val run = scheduler(toastAvailable = false)
        run.scheduler.use {
            val session = startThen(run, 150, FocusTimerCommand.Pause)
            assertEquals(null, run.scheduler.route(session))
            delay(300)
            assertTrue(run.fired.isEmpty(), "paused with 1 s left must not ring: ${run.fired}")
        }
    }

    /** 到点（Core 的时钟正好到 fireAt）：Toast 留着照常送达；进程内路线立即响。 */
    @Test
    fun naturalEndAtFireAtStillAlerts() = runBlocking<Unit> {
        val toast = scheduler(toastAvailable = true)
        toast.scheduler.use {
            val session = startThen(toast, 0, FocusTimerCommand.Reconcile)
            val id = FocusAlarmScheduler.id(session)
            assertEquals(listOf("schedule $id"), toast.toasts.calls.map { it.substringBefore(" @") })
            assertTrue(core.database.focusSessions.list().any { it.uid == session && !it.isDeleted }, "Core saved the finished countdown")
        }
        val inApp = scheduler(toastAvailable = false)
        inApp.scheduler.use {
            val session = startThen(inApp, 0, FocusTimerCommand.Reconcile)
            withTimeout(5_000) { while (inApp.fired.isEmpty()) delay(20) }
            assertEquals(listOf(session), inApp.fired.toList())
        }
    }
}
