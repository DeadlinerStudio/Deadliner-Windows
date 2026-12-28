package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusCompletionKind
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.FocusAlarmScheduler
import com.deadliner.windows.platform.ToastPort
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.tasks.editor.CLOSE_EDITOR_ON_START_KEY
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 04：专注记录（`FocusStore.sessions` / `adjust` / `delete`）、专注页与计时窗的文字、专注设置、倒计时提醒的各个分支。
 * Mac 对应：`HabitCommandsTests.testFocusStoreReadsEmptyDatabase`、`OverviewMonthTests.testFocusTileSecondLine`；其余是 data04 §8 的新增项。
 */
class FocusRecordsTest {
    private lateinit var core: DesktopCoreContainer
    private var previousLanguage = Strings.language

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

    @Suppress("DEPRECATION")
    private fun coreAt(instant: Instant) = kotlinx.datetime.Instant.fromEpochMilliseconds(instant.toEpochMilli())

    private fun task(title: String): String = runBlocking { TaskCommands(core.database) {}.save(TaskDraft(title = title)) }

    /** 用 CLI 的计时服务存一条 [seconds] 秒的正计时记录（开始于 [start]），返回 sessionUid。 */
    private fun session(taskId: String, start: Instant, seconds: Long): String = runBlocking {
        val cli = core.database.createFocusTimerService()
        cli.execute(FocusTimerCommand.Start(taskId, FocusTimerMode.STOPWATCH, null), coreAt(start))
        assertNotNull(cli.execute(FocusTimerCommand.Finish, coreAt(start.plusSeconds(seconds))).session).uid
    }

    private fun item(seconds: Long, title: String = "写报告", start: Instant? = Instant.parse("2026-12-08T09:00:00Z"), countdown: Boolean = false) =
        FocusStore.Session("s", title, false, countdown, start, start?.plusSeconds(seconds), seconds)

    /** Mac `testFocusStoreReadsEmptyDatabase`（HabitCommandsTests.swift:120-127）。 */
    @Test
    fun focusStoreReadsEmptyDatabase() = runBlocking<Unit> {
        FocusStore(core.database).use { store ->
            store.refresh()
            store.settle()
            assertEquals(FocusSummary.Totals(0, 0), store.summary.value.allTime)
            assertTrue(store.sessions.value.isEmpty())
        }
        assertEquals("1小时30分", FocusTexts.duration(5400))
        assertEquals("25分钟", FocusTexts.duration(1500))
        assertEquals("45秒", FocusTexts.duration(45))
    }

    /** 列表按开始时间倒序、不含删除的；改时长（改短 / 不变 / 无效）与删除都刷新列表和汇总（FocusStore.swift:58-80）。 */
    @Test
    fun sessionsAdjustAndDelete() = runBlocking<Unit> {
        val taskId = task("写报告")
        val now = Instant.now()
        val older = session(taskId, now.minusSeconds(7200), 1500)
        val newer = session(taskId, now.minusSeconds(3600), 600)
        FocusStore(core.database).use { store ->
            store.refresh()
            store.settle()
            val list = store.sessions.value
            assertEquals(listOf(newer, older), list.map { it.id })
            assertEquals("写报告", list[0].title)
            assertFalse(list[0].isHabit)
            assertFalse(list[0].isCountdown)
            assertEquals(600, list[0].durationSeconds)
            assertEquals(FocusCompletionKind.FOCUS_ONLY, list[0].completionKind)
            assertNull(list[0].timing)
            assertEquals(2100, store.summary.value.allTime.totalSeconds)

            assertNull(store.adjust(newer, 1))
            assertEquals(60, store.sessions.value.first { it.id == newer }.durationSeconds)
            assertEquals(1560, store.summary.value.allTime.totalSeconds)
            assertNull(store.adjust(newer, 1), "相同时长：NO_OP")
            assertEquals("时长只能改短，且不能为 0", store.adjust(newer, 0))
            assertEquals("时长只能改短，且不能为 0", store.adjust(older, 26))

            assertNull(store.delete(older))
            assertEquals(listOf(newer), store.sessions.value.map { it.id })
            assertEquals(FocusSummary.Totals(60, 1), store.summary.value.allTime)
            assertTrue(store.delete("no-such-session")!!.isNotEmpty())
        }
    }

    /** 累计专注可能上千小时：带千分位（Mac `String(localized: "\(minutes / 60)小时")`）。今天页与概览用同一份实现。 */
    @Test
    fun durationGroupsLargeHours() = PinnedSystemFormats.pinned {
        assertEquals("1,000小时", FocusTexts.duration(3_600_000))
        assertEquals("1,000小时1分", FocusTexts.duration(3_600_060))
        assertEquals("999小时", FocusTexts.duration(3_596_400))
        assertEquals("1,000小时", TodayPlan.focusDuration(3_600_000))
        assertEquals("日均 1,000小时", FocusTexts.tileAverage(FocusSummary.Totals(7_200_000, 4), 2))
        Strings.language = AppLanguage.EN
        assertEquals("1,000h", FocusTexts.duration(3_600_000))
    }

    /** Mac `OverviewMonthTests.testFocusTileSecondLine`（:53-59）及汇总块其余文字。 */
    @Test
    fun tileTexts() {
        assertEquals("日均 1小时", FocusTexts.tileAverage(FocusSummary.Totals(7200, 4), 2))
        assertEquals("平均每次 45分钟", FocusTexts.tileAverage(FocusSummary.Totals(5400, 2), null))
        assertEquals("平均每次 —", FocusTexts.tileAverage(FocusSummary.Totals(0, 0), null))
        assertEquals("日均 0秒", FocusTexts.tileAverage(FocusSummary.Totals(0, 0), 0))
        assertEquals("3 次专注", FocusTexts.sessionCount(FocusSummary.Totals(100, 3)))
        // 周一开始：周日为 7；本月：几号就是几天。
        assertEquals(7, FocusTexts.elapsedDays(FocusTexts.Span.WEEK, LocalDate.of(2026, 12, 13)))
        assertEquals(1, FocusTexts.elapsedDays(FocusTexts.Span.WEEK, LocalDate.of(2026, 12, 7)))
        assertEquals(8, FocusTexts.elapsedDays(FocusTexts.Span.MONTH, LocalDate.of(2026, 12, 8)))
        val today = LocalDate.of(2026, 12, 8)
        assertEquals(150, FocusTexts.dailyAverage(listOf(FocusSummary.DayPoint("2026-12-07", 100), FocusSummary.DayPoint("2026-12-08", 200), FocusSummary.DayPoint("2026-12-09", 999)), today))
        // 按月：12 月只算到今天（8 天）。
        assertEquals(100, FocusTexts.dailyAverage(listOf(FocusSummary.DayPoint("2026-12-01", 800)), today, byMonth = true))
        // 概览的点类型同一算法；`OverviewFormats` 委托给这里。
        val days = listOf(FocusPoint("2026-12-07", 100), FocusPoint("2026-12-08", 200), FocusPoint("2026-12-09", 999))
        assertEquals(150, FocusTexts.dailyAverage(days, today))
        assertEquals(150, OverviewFormats.focusDailyAverage(days, today))
        assertEquals(100, FocusTexts.dailyAverage(listOf(FocusPoint("2026-12-01", 800)), today, byMonth = true))
        Strings.language = AppLanguage.EN
        assertEquals("Daily average 1h", FocusTexts.tileAverage(FocusSummary.Totals(7200, 4), 2))
        assertEquals("1h 30m", FocusTexts.duration(5400))
    }

    @Test
    fun recordTexts() {
        assertEquals("2h", FocusTexts.compact(7200))
        assertEquals("1h20", FocusTexts.compact(4800))
        assertEquals("45m", FocusTexts.compact(2700))
        assertEquals("0m", FocusTexts.compact(59))

        val zone = ZoneOffset.ofHours(1)
        assertEquals("10:00–10:25", FocusTexts.timeRange(item(1500), zone))
        assertEquals("10:00", FocusTexts.timeRange(item(1500).copy(endedAt = null), zone))
        assertNull(FocusTexts.timeRange(item(1500, start = null), zone))

        val today = LocalDate.of(2026, 12, 8)
        fun at(date: String) = LocalDate.parse(date).atTime(12, 0).atZone(zone).toInstant()
        assertEquals("今天", FocusTexts.dayTitle(at("2026-12-08"), today, zone))
        assertEquals("昨天", FocusTexts.dayTitle(at("2026-12-07"), today, zone))
        assertEquals("11月5日", FocusTexts.dayTitle(at("2026-11-05"), today, zone))
        assertEquals("2025年1月15日", FocusTexts.dayTitle(at("2025-01-15"), today, zone))

        assertEquals("完成了任务", FocusTexts.completion(FocusCompletionKind.FOCUS_AND_TASK_COMPLETED))
        assertEquals("记录了习惯", FocusTexts.completion(FocusCompletionKind.FOCUS_AND_HABIT_RECORDED))
        assertEquals("倒计时结束", FocusTexts.completion(FocusCompletionKind.COUNTDOWN_ELAPSED))
        listOf(
            FocusCompletionKind.FOCUS_ONLY, FocusCompletionKind.FOCUS_AND_TASK_CHANGED,
            FocusCompletionKind.TASK_BECAME_INACTIVE, FocusCompletionKind.HABIT_BECAME_INACTIVE,
        ).forEach { assertNull(FocusTexts.completion(it)) }

        assertEquals("10:00–10:25 · 正计时", FocusRecords.detail(item(1500), zone))
        assertEquals("10:00–10:25 · 倒计时 · 倒计时结束", FocusRecords.detail(item(1500, countdown = true).copy(completionKind = FocusCompletionKind.COUNTDOWN_ELAPSED), zone))
        assertEquals("（未命名）", item(60, title = "").displayTitle)
        assertEquals("未命名", item(60, title = "").plainTitle)

        // 分组：只合并相邻的同名组；没有开始时间为「未知日期」。
        val groups = FocusRecords.groups(
            listOf(item(60, start = at("2026-12-08")), item(60, start = at("2026-12-08")), item(60, start = at("2026-12-07")), item(60, start = null), item(60, start = at("2026-12-07"))),
            today, zone,
        )
        assertEquals(listOf("今天" to 2, "昨天" to 1, "未知日期" to 1, "昨天" to 1), groups.map { it.title to it.sessions.size })

        // 调整框：至少 2 分钟才能调；初值 max(1, 分钟)，只能改短。
        assertFalse(item(119).canAdjust)
        assertTrue(item(120).canAdjust)
        assertEquals(25, FocusRecords.maxAdjustMinutes(item(1500)))
        assertFalse(FocusRecords.canSaveAdjustment(item(1500), 25))
        assertTrue(FocusRecords.canSaveAdjustment(item(1530), 25))
        assertEquals("原时长 25分钟；只能改短。", FocusRecords.adjustFootnote(item(1500)))
        assertEquals("「未命名」25分钟。删除会同步到其他设备。", FocusRecords.deleteMessage(item(1500, title = "")))

        Strings.language = AppLanguage.EN
        assertEquals("Today", FocusTexts.dayTitle(at("2026-12-08"), today, zone))
        assertEquals("Nov 5", FocusTexts.dayTitle(at("2026-11-05"), today, zone))
        assertEquals("Jan 15, 2025", FocusTexts.dayTitle(at("2025-01-15"), today, zone))
        assertEquals("10:00–10:25 · Stopwatch", FocusRecords.detail(item(1500), zone))
    }

    @Test
    fun timerTexts() {
        val running = FocusTimerStore.Running(
            sessionId = "s", targetId = "t", isHabit = false, title = "写周报", isCountdown = true, isRunning = true,
            elapsedSeconds = 60, remainingSeconds = 1440, plannedSeconds = 1500,
            canPause = true, canResume = false, canFinish = true, canFinishAndComplete = true, canFinishAndRecord = false, habit = null,
        )
        assertEquals("专注中", FocusTimerTexts.sectionState(running))
        assertEquals("已暂停", FocusTimerTexts.sectionState(running.copy(isRunning = false)))
        assertEquals("正在专注「写周报」，结束后才能开始新的专注", FocusTimerTexts.busyElsewhere(running))
        assertEquals("今天已专注 1小时30分", FocusTimerTexts.todayFocused(5400))
        assertEquals("正在专注 写周报，24:00", FocusTimerTexts.trayTooltip(running))
        val long = FocusTimerTexts.trayTooltip(running.copy(title = "长".repeat(300)))
        assertEquals(FocusTimerTexts.TRAY_TOOLTIP_MAX, long.length)
        assertTrue(long.endsWith("…，24:00"))
    }

    /** 设置 key 与默认值（Mac `@AppStorage`）；编辑器的「开始专注后关闭」与 03 的常量是同一个 key。 */
    @Test
    fun focusSettings() {
        val settings = SettingsStore(TestDirs.newTempDir("focus-settings").resolve(SettingsStore.FILE_NAME))
        assertEquals(CLOSE_EDITOR_ON_START_KEY, FocusSettings.CLOSE_EDITOR_ON_START_KEY)
        assertTrue(FocusSettings.countdown(settings))
        assertEquals(25, FocusSettings.minutes(settings))
        assertEquals(25, FocusSettings.plannedMinutes(settings))
        assertTrue(FocusSettings.pinned(settings))
        assertFalse(FocusSettings.closeEditorOnStart(settings))
        assertFalse(FocusSettings.notificationsEnabled(settings))

        FocusSettings.setMinutes(settings, 500)
        assertEquals(180, FocusSettings.minutes(settings))
        settings.putInt(FocusSettings.MINUTES_KEY, 0)
        assertEquals(1, FocusSettings.minutes(settings))
        FocusSettings.setCountdown(settings, false)
        assertNull(FocusSettings.plannedMinutes(settings))
        assertEquals(45, FocusSettings.selectedPreset(45))
        assertNull(FocusSettings.selectedPreset(30))
        assertEquals(180, FocusSettings.step(180, 1))
        assertFalse(FocusSettings.canStep(1, -1))
        assertTrue(FocusSettings.canStep(1, 1))
    }

    /** `FocusAlarmScheduler` 的分支（data04 §8 第 5 项；Mac FocusTimerStore.swift:326-352）。 */
    @Test
    fun alarmSchedulerBranches() = runBlocking<Unit> {
        val settings = SettingsStore(TestDirs.newTempDir("focus-alarm").resolve(SettingsStore.FILE_NAME))
        val toasts = FocusTimerFlowsTest.RecordingToasts()
        var now = Instant.parse("2026-12-08T09:00:00Z")
        val fired = CopyOnWriteArrayList<String>()
        FocusAlarmScheduler(settings, toasts, onInAppAlarm = { fired += it }, now = { now }, dispatcher = Dispatchers.Default).use { alarm ->
            // 通知关闭 / 时间无效：失败，端口不被调用。
            assertEquals("通知未开启", alarm.scheduleCountdown("a", "2026-12-08T09:25:00Z", "写周报").failureMessage)
            settings.putBoolean(FocusSettings.NOTIFICATIONS_ENABLED_KEY, true)
            val invalid = alarm.scheduleCountdown("a", "not a time", "写周报")
            assertFalse(invalid.succeeded)
            assertEquals("提醒时间无效", invalid.failureMessage)
            assertTrue(toasts.calls.isEmpty())

            // 正常：id、标题、正文、时间；同一时间重复排不重排；fireAt 在过去时取 now + 1 秒。
            assertTrue(alarm.scheduleCountdown("a", "2026-12-08T09:25:00Z", "写周报").succeeded)
            assertTrue(alarm.scheduleCountdown("a", "2026-12-08T09:25:00Z", "写周报").succeeded)
            assertEquals(listOf("schedule focus-timer.a @2026-12-08T09:25:00Z"), toasts.calls)
            assertEquals("专注结束", toasts.titles.single())
            assertEquals("「写周报」的倒计时已经结束", toasts.bodies.single())
            assertEquals("kind=FOCUS_TIMER&ownerUid=a", toasts.tags.single())
            alarm.scheduleCountdown("b", "2026-12-08T08:00:00Z", "过去")
            assertEquals("schedule focus-timer.b @2026-12-08T09:00:01Z", toasts.calls.last())

            // 提前取消：撤掉计划；不认识的 id 也按 id 撤。
            alarm.cancelCountdown("a")
            alarm.cancelCountdown("unknown")
            assertEquals(listOf("remove focus-timer.a", "remove focus-timer.unknown"), toasts.calls.takeLast(2))
            assertNull(alarm.route("a"))

            // 到点取消（已过 fireAt）：计划 Toast 留着照常送达。
            now = Instant.parse("2026-12-08T09:00:00.500Z")
            val before = toasts.calls.size
            alarm.cancelCountdown("b")
            assertEquals(before, toasts.calls.size)

            // Toast 不可用：进程内计时器到点调 onInAppAlarm；到点取消时还没响的立即响。
            toasts.isAvailable = false
            now = Instant.now()
            alarm.scheduleCountdown("c", now.plusMillis(200).toString(), "短")
            assertEquals(FocusAlarmScheduler.Route.IN_APP, alarm.route("c"))
            withTimeout(5_000) { while (fired.isEmpty()) delay(20) }
            assertEquals(listOf("c"), fired.toList())
            alarm.scheduleCountdown("d", "2026-12-08T09:25:00Z", "到点")
            now = Instant.parse("2026-12-08T09:25:00Z")
            alarm.cancelCountdown("d")
            withTimeout(5_000) { while (fired.size < 2) delay(20) }
            assertEquals(listOf("c", "d"), fired.toList())
            // 提前取消的不响。
            alarm.scheduleCountdown("e", "2026-12-08T09:40:00Z", "不响")
            alarm.cancelCountdown("e")
            // Toast 可用但没排上：也走进程内计时器，到点时 Toast 可用就立即显示。
            toasts.isAvailable = true
            toasts.scheduleSucceeds = false
            now = Instant.now()
            alarm.scheduleCountdown("f", now.plusMillis(100).toString(), "补发")
            assertEquals(FocusAlarmScheduler.Route.IN_APP, alarm.route("f"))
            withTimeout(5_000) { while (toasts.calls.none { it == "show kind=FOCUS_TIMER&ownerUid=f" }) delay(20) }
            assertEquals(listOf("c", "d"), fired.toList())
        }
    }

    /**
     * 审查修复：早于 fireAt 的 cancel 一律是暂停 / 结束 / 放弃，照常撤掉计划 Toast、进程内提醒不响（Mac 总是撤，
     * FocusTimerStore.swift:347-350）；只有已到 fireAt 的 cancel 才当作到点（04-habits-focus/0：原先 200 ms 余量会让最后 0.2 秒内的暂停也响）。
     * 端口抛异常不传给 Core：schedule 抛出改用进程内计时器，removeScheduled 抛出只记日志。
     */
    @Test
    fun alarmCancelBeforeFireAtNeverRingsAndToastErrorsStayInside() = runBlocking<Unit> {
        val settings = SettingsStore(TestDirs.newTempDir("focus-alarm-margin").resolve(SettingsStore.FILE_NAME))
        settings.putBoolean(FocusSettings.NOTIFICATIONS_ENABLED_KEY, true)
        val toasts = FocusTimerFlowsTest.RecordingToasts()
        var now = Instant.parse("2026-12-08T09:00:00Z")
        val fired = CopyOnWriteArrayList<String>()
        FocusAlarmScheduler(settings, toasts, onInAppAlarm = { fired += it }, now = { now }, dispatcher = Dispatchers.Default).use { alarm ->
            // TOAST：0.8 秒前取消 → 撤掉。
            alarm.scheduleCountdown("p", "2026-12-08T09:25:00Z", "暂停")
            now = Instant.parse("2026-12-08T09:24:59.200Z")
            alarm.cancelCountdown("p")
            assertEquals("remove focus-timer.p", toasts.calls.last())
            // 差 0.1 秒（原先的 200 ms 余量之内）：仍是暂停，撤掉。
            alarm.scheduleCountdown("q", "2026-12-08T09:25:00Z", "暂停")
            now = Instant.parse("2026-12-08T09:24:59.900Z")
            alarm.cancelCountdown("q")
            assertEquals("remove focus-timer.q", toasts.calls.last())
            // 正好到 fireAt：到点，计划 Toast 留着照常送达。
            alarm.scheduleCountdown("q2", "2026-12-08T09:25:00Z", "到点")
            now = Instant.parse("2026-12-08T09:25:00Z")
            val before = toasts.calls.size
            alarm.cancelCountdown("q2")
            assertEquals(before, toasts.calls.size)

            // IN_APP：0.8 秒前取消（暂停 / 放弃）→ 不响。
            toasts.isAvailable = false
            now = Instant.parse("2026-12-08T09:00:00Z")
            alarm.scheduleCountdown("r", "2026-12-08T09:25:00Z", "放弃")
            assertEquals(FocusAlarmScheduler.Route.IN_APP, alarm.route("r"))
            now = Instant.parse("2026-12-08T09:24:59.200Z")
            alarm.cancelCountdown("r")
            // 差 0.1 秒同样不响。
            now = Instant.parse("2026-12-08T09:00:00Z")
            alarm.scheduleCountdown("r2", "2026-12-08T09:25:00Z", "暂停")
            now = Instant.parse("2026-12-08T09:24:59.900Z")
            alarm.cancelCountdown("r2")
            delay(300)
            assertTrue(fired.isEmpty(), "到点前暂停 / 放弃不响：$fired")

            // 端口抛异常：schedule → 进程内；removeScheduled → 只记日志，结果仍成功。
            val throwing = object : ToastPort {
                override val isAvailable = true
                override fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String): Boolean = error("WinRT gone")
                override fun removeScheduled(id: String) = error("WinRT gone")
                override fun show(title: String, body: String, tag: String) = error("WinRT gone")
            }
            FocusAlarmScheduler(settings, throwing, now = { now }, dispatcher = Dispatchers.Default).use { bad ->
                now = Instant.parse("2026-12-08T09:00:00Z")
                assertTrue(bad.scheduleCountdown("s", "2026-12-08T09:25:00Z", "抛").succeeded)
                assertEquals(FocusAlarmScheduler.Route.IN_APP, bad.route("s"))
                assertTrue(bad.cancelCountdown("s").succeeded)
                assertTrue(bad.cancelCountdown("unknown").succeeded)
            }
        }
    }
}
