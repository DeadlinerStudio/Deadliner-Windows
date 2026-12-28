package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.LocalDate
import java.time.LocalTime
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
 * 习惯列表的订阅层与习惯命令（Mac `HabitListStore.swift`、`HabitCommands.swift:53-146`；`HabitAndArchiveTests`、
 * `HabitCommandsTests` 的对应部分）。数据库在 build/test-data 下的临时目录。
 *
 * Core 判断「今天」用系统时钟（不能注入），所以这里的日期都以真实的今天为准。
 */
class HabitListStoreTest {
    private lateinit var core: DesktopCoreContainer
    private lateinit var commands: HabitCommands
    private val stores = mutableListOf<HabitListStore>()
    private var commandChanges = 0
    private var storeChanges = 0
    private var previousLanguage = Strings.language
    private val today: LocalDate = LocalDate.now()

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
        commandChanges = 0
        storeChanges = 0
        commands = HabitCommands(core.database) { commandChanges += 1 }
    }

    @AfterTest
    fun tearDown() {
        stores.forEach { it.close() }
        core.close()
        Strings.language = previousLanguage
    }

    private fun store(today: () -> LocalDate = LocalDate::now): HabitListStore =
        HabitListStore(core.database, today = today) { storeChanges += 1 }.also { stores += it }

    private suspend fun HabitListStore.await(condition: (HabitListState) -> Boolean): HabitListState =
        withTimeout(5_000) { state.first(condition) }

    private suspend fun HabitListStore.loaded(date: LocalDate = today): HabitListState =
        await { !it.isLoading && it.selectedDate == date.toString() }

    private fun save(draft: HabitDraft): String = runBlocking { commands.save(draft) }

    @Test
    fun startShowsTodaysHabitsAndWeek() = runBlocking<Unit> {
        val water = save(HabitDraft(name = "喝水", note = "每天八杯", colorHex = "#3366CC"))
        val pages = save(HabitDraft(name = "读书", trackingMode = HabitTrackingMode.QUANTITY, unit = "页", defaultIncrement = 10, targetCount = 30))
        val weekly = save(HabitDraft(name = "跑步", goalWindow = HabitGoalWindow.WEEK, targetCount = 3))
        val store = store()
        assertEquals("", store.state.value.selectedDate) // 第一次读取前为空，读取中
        assertTrue(store.state.value.isLoading)
        store.start()
        val state = store.loaded()
        assertNull(state.errorMessage)
        assertEquals(setOf(water, pages), state.dailyHabits.map { it.id }.toSet())
        assertEquals(listOf(weekly), state.periodGoals.map { it.id })
        val item = state.dailyHabits.first { it.id == water }
        assertEquals(HabitItem(
            id = water, name = "喝水", note = "每天八杯", colorHex = "#3366CC", categoryId = null, doneCount = 0, targetCount = 1,
            isCompleted = false, canApplyPrimaryAction = true, actionKind = HabitPrimaryActionKind.CHECK_OFF, actionAmount = 1, unit = null,
            goalWindow = HabitGoalWindow.SCHEDULED_DAY, scheduleKind = HabitScheduleKind.WEEKLY_DAYS, weekdaysMask = HabitDraft.ALL_WEEKDAYS,
            isDue = true, dueReason = item.dueReason, hintKind = item.hintKind, daysUntil = item.daysUntil,
        ), item)
        val reading = state.dailyHabits.first { it.id == pages }
        assertEquals(HabitPrimaryActionKind.ADD_QUANTITY, reading.actionKind)
        assertEquals(10, reading.actionAmount)
        assertEquals("页", reading.unit)
        assertEquals(7, state.week.size)
        assertEquals(today.with(java.time.DayOfWeek.MONDAY).toString(), state.week.first().date)
        assertEquals(state.week.first { it.date == today.toString() }, state.selectedDay)
        // 派生的 StateFlow 与快照一致。
        assertEquals(state.dailyHabits, withTimeout(5_000) { store.dailyHabits.first { it == state.dailyHabits } })
        assertEquals(today.toString(), store.selectedDate.value.ifEmpty { withTimeout(5_000) { store.selectedDate.first { it.isNotEmpty() } } })
        assertEquals(2, HabitListStore.pendingCount(state, today))
    }

    @Test
    fun primaryActionChecksInAndNotifies() = runBlocking<Unit> {
        val water = save(HabitDraft(name = "喝水"))
        val pages = save(HabitDraft(name = "读书", trackingMode = HabitTrackingMode.QUANTITY, unit = "页", defaultIncrement = 10, targetCount = 30))
        val store = store()
        store.start()
        var state = store.loaded()
        store.applyPrimaryAction(state.dailyHabits.first { it.id == water })
        assertEquals(1, storeChanges)
        state = store.await { s -> s.dailyHabits.first { it.id == water }.isCompleted }
        assertEquals(1, state.dailyHabits.first { it.id == water }.doneCount)
        assertEquals(1, HabitListStore.pendingCount(state, today))
        assertEquals(1, state.selectedDay?.completed)

        store.applyPrimaryAction(state.dailyHabits.first { it.id == pages })
        state = store.await { s -> s.dailyHabits.first { it.id == pages }.doneCount == 10 }
        assertFalse(state.dailyHabits.first { it.id == pages }.isCompleted)
        assertEquals(1, core.database.habits.records(water).size)

        // 再点一次已完成的打勾习惯：Core 清零（完成后再点清零）。
        store.applyPrimaryAction(state.dailyHabits.first { it.id == water })
        state = store.await { s -> !s.dailyHabits.first { it.id == water }.isCompleted }
        assertEquals(0, state.dailyHabits.first { it.id == water }.doneCount)
        assertEquals(3, storeChanges)
    }

    @Test
    fun futureDatesAreReadOnlyAndWeeksShift() = runBlocking<Unit> {
        val water = save(HabitDraft(name = "喝水"))
        val store = store()
        store.start()
        store.loaded()
        val tomorrow = today.plusDays(1)
        store.select(tomorrow.toString())
        var state = store.loaded(tomorrow)
        val item = state.dailyHabits.first { it.id == water }
        assertFalse(item.canApplyPrimaryAction) // 未来的日期不能打卡
        store.applyPrimaryAction(item)
        assertEquals(0, storeChanges)
        store.settle()
        assertTrue(core.database.habits.records(water).isEmpty())
        // 不是今天时角标用一周概览里今天的数字（明天是下周一时，概览里没有今天，为 0）。
        val expected = if (state.week.any { it.date == today.toString() }) 1 else 0
        assertEquals(expected, HabitListStore.pendingCount(state, today))

        store.shiftWeek(-1)
        state = store.loaded(tomorrow.minusDays(7))
        assertEquals(tomorrow.minusDays(7).toString(), state.selectedDate)
        store.goToToday()
        store.loaded()

        store.select("not-a-date")
        state = store.await { it.errorMessage != null }
        assertEquals("Invalid habit date: not-a-date", state.errorMessage)
        assertEquals(today.toString(), state.selectedDate) // 日期不变
    }

    @Test
    fun injectedTodayAlignsTheStartDateAndRollsOver() = runBlocking<Unit> {
        save(HabitDraft(name = "喝水", startOn = today.minusDays(30)))
        var fake = today.minusDays(1)
        val store = store { fake }
        store.rollOverIfNeeded() // 开始前不处理
        store.start()
        store.loaded(today.minusDays(1))

        // 跨天：停在旧的今天 → 跟到新的今天。
        fake = today
        store.rollOverIfNeeded()
        store.loaded(today)

        // 用户特意看别的日期时，跨天不动。
        store.select(today.minusDays(3).toString())
        store.loaded(today.minusDays(3))
        fake = today.plusDays(1)
        store.rollOverIfNeeded()
        store.settle()
        assertEquals(today.minusDays(3).toString(), store.state.value.selectedDate)
        // 回到今天：跟随注入的今天。
        store.goToToday()
        store.loaded(today.plusDays(1))
        // 今天页的「跟回今天」：所选日期不是今天就切回来。
        store.select(today.minusDays(2).toString())
        store.loaded(today.minusDays(2))
        store.followToday()
        store.loaded(today.plusDays(1))
    }

    /** [HabitListStore.settle] 之后不用再等：快照与拆开的 `StateFlow` 都已是最新（03 审查修复：原来只排一跳，拆开的还差两跳）。 */
    @Test
    fun settleWaitsForEveryDerivedFlow() = runBlocking<Unit> {
        val water = save(HabitDraft(name = "喝水", startOn = today.minusDays(30)))
        val store = store()
        store.start()
        store.loaded()
        for (days in 1L..5L) {
            val date = today.minusDays(days).toString()
            store.select(date)
            store.settle()
            assertEquals(date, store.state.value.selectedDate)
            assertEquals(date, store.selectedDate.value)
            assertEquals(date, store.uiState.value.selectedDate)
        }
        store.goToToday()
        store.settle()
        assertEquals(today.toString(), store.selectedDate.value)
        // 打卡：Core 在 db 线程上再 launch 一次，settle 同样等到。
        store.applyPrimaryAction(store.state.value.dailyHabits.first { it.id == water })
        store.settle()
        assertTrue(store.dailyHabits.value.first { it.id == water }.isCompleted)
        assertTrue(store.state.value.dailyHabits.first { it.id == water }.isCompleted)
    }

    @Test
    fun refreshReloadsExternalWritesAndKeepsTheDate() = runBlocking<Unit> {
        val store = store()
        store.refresh() // 开始前不处理
        store.start()
        assertTrue(store.loaded().dailyHabits.isEmpty())
        store.select(today.minusDays(1).toString())
        store.loaded(today.minusDays(1))
        // 别处（例如 CLI）写入后刷新：保留所选日期。
        save(HabitDraft(name = "冥想", startOn = today.minusDays(5)))
        store.refresh()
        val state = store.await { it.dailyHabits.isNotEmpty() }
        assertEquals(today.minusDays(1).toString(), state.selectedDate)
        assertEquals(listOf("冥想"), state.dailyHabits.map { it.name })
    }

    @Test
    fun searchFiltersByNameOrNote() {
        val items = listOf(
            HabitItem(id = "a", name = "Morning Run", note = "", doneCount = 0, targetCount = 1),
            HabitItem(id = "b", name = "喝水", note = "八杯 water", doneCount = 0, targetCount = 1),
            HabitItem(id = "c", name = "读书", doneCount = 0, targetCount = 1),
        )
        assertEquals(items, HabitListStore.filter(items, "  \n"))
        assertEquals(listOf("a"), HabitListStore.filter(items, " run ").map { it.id })
        assertEquals(listOf("b"), HabitListStore.filter(items, "WATER").map { it.id })
        val store = store()
        store.searchText = "读"
        assertEquals(listOf("c"), store.filtered(items).map { it.id })
        assertEquals(0.5, HabitItem(id = "q", name = "q", doneCount = 15, targetCount = 30).progress)
        assertEquals(1.0, HabitItem(id = "q", name = "q", doneCount = 40, targetCount = 30).progress)
        assertEquals("#FF8800", HabitItem.hex(0xFFFF8800.toInt()))
    }

    // MARK: - HabitCommands：读取草稿、归档、删除

    @Test
    fun draftRoundTripsEverySavedField() = runBlocking<Unit> {
        val draft = HabitDraft(
            name = "背单词", note = "早上", colorHex = "#12ABEF", iconKey = "book", scheduleKind = HabitScheduleKind.WEEKLY_DAYS,
            weekdaysMask = 0b0010101, startOn = today.minusDays(2), endOn = today.plusDays(60), goalWindow = HabitGoalWindow.MONTH,
            targetCount = 12, trackingMode = HabitTrackingMode.QUANTITY, unit = "个", defaultIncrement = 20,
            reminderEnabled = true, reminderTime = LocalTime.of(7, 30),
        )
        val uid = commands.save(draft)
        assertEquals(draft.copy(id = uid), commands.draft(uid))
        val simple = commands.save(HabitDraft(name = "散步"))
        val loaded = assertNotNull(commands.draft(simple))
        assertEquals(HabitDraft.ALL_WEEKDAYS, loaded.weekdaysMask)
        assertFalse(loaded.reminderEnabled)
        assertEquals(LocalTime.of(9, 0), loaded.reminderTime)
        assertNull(commands.draft("missing"))
        assertEquals(LocalTime.of(21, 5), HabitCommands.time("21:05"))
        assertNull(HabitCommands.time("21"))
        assertNull(HabitCommands.time("ab:cd"))
    }

    @Test
    fun archiveAndDelete() = runBlocking<Unit> {
        val uid = commands.save(HabitDraft(name = "喝水"))
        commandChanges = 0
        commands.archive(uid)
        assertEquals(HabitStatus.ARCHIVED, core.database.habits.find(uid)?.status)
        assertEquals(1, commandChanges)
        commands.archive(uid) // 已归档：无变化也算成功
        assertEquals(2, commandChanges)
        val error = assertFailsWith<HabitCommandException> { commands.archive("missing") }
        assertEquals("习惯不存在，可能已在其他设备上删除", error.message)
        assertEquals(2, commandChanges)

        commands.delete(uid)
        assertEquals(true, core.database.habits.find(uid)?.isDeleted)
        assertNull(commands.draft(uid))
        assertEquals(3, commandChanges)
        commands.delete("missing") // 与 Mac 相同：不检查是否存在
        assertEquals(4, commandChanges)
    }

    @Test
    fun timingHabitGoesToTheConflictPrompt() = runBlocking<Unit> {
        val uid = commands.save(HabitDraft(name = "冥想"))
        val conflicts = mutableListOf<TimerConflict>()
        commands.isTiming = { it == uid }
        commands.onTimerConflict = { conflicts += it }
        commandChanges = 0
        commands.archive(uid)
        commands.delete(uid)
        assertEquals(
            listOf(uid to false, uid to true),
            conflicts.map { it.targetId to it.delete },
        )
        assertTrue(conflicts.all { it.title == "冥想" && it.isHabit && it.action == null })
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status) // 没有写入
        assertEquals(0, commandChanges)
    }

    /** 本机还不知道的计时（例如 CLI 刚开始的习惯专注）：Core 拒绝，换成当前语言的提示。 */
    @Test
    fun coreRefusalForAnUnseenFocusIsLocalized() = runBlocking<Unit> {
        val uid = commands.save(HabitDraft(name = "冥想"))
        val cli = core.database.createFocusTimerService()
        @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
        val now = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis())
        val started = cli.execute(FocusTimerCommand.StartHabit(uid, FocusTimerMode.STOPWATCH, null), now)
        assertEquals(FocusTimerOutcome.APPLIED, started.outcome)
        val archive = assertFailsWith<HabitCommandException> { commands.archive(uid) }
        assertEquals("请先结束正在进行的专注", archive.message)
        val delete = assertFailsWith<HabitCommandException> { commands.delete(uid) }
        assertEquals("请先结束正在进行的专注", delete.message)
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(uid)?.status)

        // Store 的包装把失败放进 actionError。
        val store = store()
        val item = HabitItem(id = uid, name = "冥想", doneCount = 0, targetCount = 1)
        store.archive(item, commands)
        assertEquals("请先结束正在进行的专注", store.actionError)
        store.actionError = null
        store.pendingDelete = item
        store.delete(item, commands)
        assertNull(store.pendingDelete)
        assertEquals("请先结束正在进行的专注", store.actionError)
    }

    @Test
    fun storeOpensTheEditorForExistingHabitsOnly() = runBlocking<Unit> {
        val uid = commands.save(HabitDraft(name = "喝水"))
        val store = store()
        store.open(HabitItem(id = "missing", name = "?", doneCount = 0, targetCount = 1), commands)
        assertNull(store.editor)
        store.open(HabitItem(id = uid, name = "喝水", doneCount = 0, targetCount = 1), commands)
        assertEquals(uid, store.editor?.draft?.id)
        assertEquals("喝水", store.editor?.draft?.name)
        store.archive(HabitItem(id = "missing", name = "?", doneCount = 0, targetCount = 1), commands)
        assertEquals("习惯不存在，可能已在其他设备上删除", store.actionError)
    }
}
