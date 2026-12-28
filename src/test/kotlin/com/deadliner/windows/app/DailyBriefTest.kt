package com.deadliner.windows.app

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.today.TodayPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 每日概览：每天第一次打开一次、固定时间一次；默认关闭（Mac `Tests/CoreTests/DailyBriefTests.swift` 3 例，另加补充用例）。 */
class DailyBriefTest {
    private val zone: ZoneId = ZoneOffset.ofHours(1)
    private lateinit var settings: SettingsStore
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        settings = SettingsStore(TestDirs.newTempDir("brief").resolve(SettingsStore.FILE_NAME))
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    /** 2026-11-[day] 的本地时间（DailyBriefTests.swift:17-19）。 */
    private fun at(day: Int, hour: Int, minute: Int = 0): Instant = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone).toInstant()

    private fun controller(show: () -> Boolean) = DailyBriefController(settings, zone = { zone }, show = show)

    @Test
    fun offByDefaultThenOncePerDayAndFixedTime() {
        var shown = 0
        val controller = controller { shown += 1; true }
        controller.check(at(11, 8))
        assertEquals(0, shown) // 默认关闭

        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        controller.check(at(11, 8))
        controller.check(at(11, 8, 30))
        assertEquals(1, shown) // 当天第一次打开只弹一次

        settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        settings.putInt(DailyBriefSettings.FIXED_MINUTES_KEY, 18 * 60)
        controller.check(at(11, 17, 59))
        assertEquals(1, shown)
        controller.check(at(11, 18))
        controller.check(at(11, 19))
        assertEquals(2, shown) // 固定时间到了弹一次

        controller.check(at(12, 7))
        assertEquals(3, shown) // 第二天重新开始
    }

    @Test
    fun notMarkedWhenWindowCannotOpenYet() {
        var ready = false
        var shown = 0
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        val controller = controller {
            if (!ready) {
                false
            } else {
                shown += 1
                true
            }
        }
        controller.check(at(11, 8))
        assertEquals(0, shown)
        ready = true
        controller.check(at(11, 8, 1))
        assertEquals(1, shown)
    }

    @Test
    fun ongoingTasksAreStartedActiveSortedByDue() {
        val now = at(11, 12)
        fun task(id: String, start: Instant?, due: Instant?, state: TaskState = TaskState.ACTIVE) =
            TaskItem(id, id, "", start, due, state, false, null, 0, 0, null, null)
        val list = listOf(
            task("later", start = null, due = at(15, 23)), task("notYet", start = at(12, 9), due = at(13, 9)),
            task("done", start = null, due = at(11, 20), state = TaskState.COMPLETED), task("overdue", start = null, due = at(10, 9)),
            task("noDue", start = null, due = null),
        )
        assertEquals(listOf("overdue", "later", "noDue"), TodayPlan.ongoing(list, now).map { it.id })
    }

    // MARK: - 补充

    @Test
    fun dueKeysAndDefaults() {
        assertNull(DailyBriefController.due(settings, at(11, 8), zone))
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        assertEquals(DailyBriefSettings.LAST_FIRST_OPEN_KEY, DailyBriefController.due(settings, at(11, 0), zone))
        // 关掉「第一次打开」、只开固定时间：默认 9:00。
        settings.putBoolean(DailyBriefSettings.ON_FIRST_OPEN_KEY, false)
        settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        assertNull(DailyBriefController.due(settings, at(11, 8, 59), zone))
        assertEquals(DailyBriefSettings.LAST_FIXED_KEY, DailyBriefController.due(settings, at(11, 9), zone))
        settings.putString(DailyBriefSettings.LAST_FIXED_KEY, "2026-11-11")
        assertNull(DailyBriefController.due(settings, at(11, 23, 59), zone))
        assertEquals("2026-11-02", DailyBriefController.dayKey(at(2, 0), zone))
        assertEquals("2026-11-01", DailyBriefController.dayKey(at(1, 23, 59), zone))
    }

    @Test
    fun checkRecordsTheDayKeyOfTheReason() {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        var shown = 0
        val controller = controller { shown += 1; true }
        controller.check(at(11, 10))
        assertEquals("2026-11-11", settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        assertNull(settings.string(DailyBriefSettings.LAST_FIXED_KEY)) // 一次只处理一个原因
        controller.check(at(11, 10, 1))
        assertEquals("2026-11-11", settings.string(DailyBriefSettings.LAST_FIXED_KEY))
        assertEquals(2, shown)
    }

    /** 一次检查出错（弹出前的刷新、写 settings.json 失败）只记日志：不抛给调用方，没弹成就不记日期，下次检查照常弹出。 */
    @Test
    fun aFailedCheckDoesNotStopLaterOnes() {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        var attempts = 0
        val controller = controller {
            attempts += 1
            check(attempts > 1) { "disk error" }
            true
        }
        controller.check(at(11, 8))
        assertEquals(1, attempts)
        assertNull(settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        controller.check(at(11, 8, 1))
        assertEquals(2, attempts)
        assertEquals("2026-11-11", settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
    }

    @Test
    fun fixedTimeTracksTheLocalClockAcrossDstAndRejectsOutOfRangeValues() {
        val vienna = ZoneId.of("Europe/Vienna")
        settings.edit {
            putBoolean(DailyBriefSettings.ENABLED_KEY, true)
            putBoolean(DailyBriefSettings.ON_FIRST_OPEN_KEY, false)
            putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        }
        fun checkTime(minutes: Int, expected: String) {
            settings.putInt(DailyBriefSettings.FIXED_MINUTES_KEY, minutes)
            val fire = Instant.parse(expected)
            assertNull(DailyBriefController.due(settings, fire.minusSeconds(1), vienna))
            assertEquals(DailyBriefSettings.LAST_FIXED_KEY, DailyBriefController.due(settings, fire, vienna))
        }
        checkTime(540, "2026-03-29T07:00:00Z")
        checkTime(540, "2026-10-25T08:00:00Z")
        checkTime(150, "2026-03-29T01:00:00Z")
        checkTime(150, "2026-10-25T00:30:00Z")
        checkTime(-1, "2026-03-29T07:00:00Z")
        checkTime(1440, "2026-10-25T08:00:00Z")
    }

    @Test
    fun aDeliveredBriefDoesNotRepeatWhenSavingItsReceiptTemporarilyFails() {
        val file = TestDirs.newTempDir("brief-save-failed").resolve(SettingsStore.FILE_NAME)
        val local = SettingsStore(file)
        local.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        val prior = file.resolveSibling("original.json")
        java.nio.file.Files.move(file, prior)
        java.nio.file.Files.createDirectory(file)
        var shows = 0
        val controller = DailyBriefController(local, zone = { zone }) { shows++; true }
        controller.check(at(11, 8))
        controller.check(at(11, 8, 1))
        assertEquals(1, shows)
        java.nio.file.Files.move(file, file.resolveSibling("blocked"))
        java.nio.file.Files.move(prior, file)
        controller.check(at(11, 8, 2))
        assertEquals(1, shows)
        assertEquals("2026-11-11", SettingsStore(file).string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        controller.check(at(12, 8))
        assertEquals(2, shows)
    }

    @Test
    fun startChecksImmediatelyAndOnWake() {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        var now = at(11, 8)
        var shown = 0
        var wake: (() -> Unit)? = null
        var closed = false
        val events = SystemWakeEvents { onEvent ->
            wake = onEvent
            AutoCloseable { closed = true }
        }
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val controller = DailyBriefController(settings, zone = { zone }, clock = { now }, show = { shown += 1; true })
        try {
            controller.start(scope, events)
            assertEquals(1, shown) // 启动时立即检查
            now = at(12, 6)
            wake?.invoke()
            assertEquals(2, shown) // 第二天唤醒
            controller.stop()
            assertTrue(closed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun nativeRegistrationFailureLeavesTheThirtySecondTimerRunning() = runTest {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        var now = at(11, 8)
        var shown = 0
        val controller = DailyBriefController(settings, zone = { zone }, clock = { now }, show = { shown++; true })
        try {
            controller.start(backgroundScope, SystemWakeEvents { throw IllegalStateException("unavailable") })
            assertEquals(1, shown)
            now = at(12, 8)
            advanceTimeBy(29_999)
            runCurrent()
            assertEquals(1, shown)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(2, shown)
            controller.stop()
            now = at(13, 8)
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(2, shown)
        } finally { controller.close() }
    }

    @Test
    fun contentListsOngoingTasksAndAllHabits() {
        val now = at(11, 12)
        val tasks = listOf(
            TaskItem("late", "逾期的", "", null, at(10, 9), TaskState.ACTIVE, false, null, 0, 0, null, null),
            TaskItem("soon", "快到期", "", null, at(13, 15), TaskState.ACTIVE, false, null, 0, 0, null, null),
        )
        val habits = HabitListState(
            selectedDate = "2026-11-11",
            dailyHabits = listOf(HabitItem(id = "run", name = "跑步", doneCount = 1, targetCount = 1)),
            periodGoals = listOf(HabitItem(id = "read", name = "阅读", doneCount = 2, targetCount = 5, unit = "页", isDue = false)),
            isLoading = false,
        )
        val focus = FocusSummary(today = FocusSummary.Totals(1500, 1))
        val content = DailyBriefContent.build(tasks, habits, focus, now, zone)
        assertEquals("11月11日 星期三", content.date)
        assertEquals(listOf("late", "soon"), content.tasks.map { it.task.id })
        assertEquals(IndicatorStatus.PASSED, content.tasks[0].status)
        assertTrue(content.tasks[0].isOverdue)
        assertEquals("已逾期 1天", content.tasks[0].remaining)
        assertEquals("2天", content.tasks[1].remaining) // 简写：只留最大的单位
        assertEquals(listOf("1/1" to true, "2/5页" to false), content.habits.map { it.progress to it.isCompleted })
        assertEquals(1500, content.focusTodaySeconds)
    }
}
