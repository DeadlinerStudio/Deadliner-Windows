package com.deadliner.windows.stores

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import kotlinx.coroutines.runBlocking
import java.time.Instant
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
 * 04：习惯页的显示（`HabitDates` 扩展、`HabitPage`）、习惯编辑器的状态（`HabitEditorModel`），
 * 以及 Mac `HabitCommandsTests` 里 03 没覆盖的部分（编辑后 createdAt 不变、复习 / 一次计划、无效草稿在 Core 之前被拦下）。
 */
class HabitEditorPageTest {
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

    private fun commands(clock: () -> Instant = Instant::now) = HabitCommands(core.database, clock = clock) {}

    /** Mac `testCreateAndEditRoundTrip`（HabitCommandsTests.swift:28-68）。 */
    @Test
    fun createAndEditRoundTrip() = runBlocking<Unit> {
        val uid = commands().save(
            HabitDraft(
                name = " 背单词 ", note = "每天 50 个", colorHex = "#10B981", weekdaysMask = 0b001_0101,
                goalWindow = HabitGoalWindow.WEEK, targetCount = 3, reminderEnabled = true, reminderTime = LocalTime.of(7, 30),
            ),
        )
        val habit = assertNotNull(core.database.habits.find(uid))
        assertEquals("背单词", habit.name)
        assertEquals(HabitScheduleKind.WEEKLY_DAYS, habit.schedule.kind)
        assertEquals(0b001_0101, habit.schedule.weekdaysMask)
        assertEquals(HabitGoalWindow.WEEK, habit.goal.window)
        assertEquals(3, habit.goal.targetCount)
        assertEquals("07:30", habit.reminder?.localTime)
        assertEquals("#10B981", habit.color?.let(HabitItem::hex))
        assertEquals(HabitStatus.ACTIVE, habit.status)

        val later = commands { Instant.now().plusSeconds(60) }
        val edited = assertNotNull(later.draft(uid))
        assertEquals("背单词", edited.name)
        assertEquals(0b001_0101, edited.weekdaysMask)
        assertEquals("07:30", HabitCommands.localTime(edited.reminderTime))
        later.save(
            edited.copy(
                trackingMode = HabitTrackingMode.QUANTITY, unit = "个", defaultIncrement = 10, targetCount = 50,
                goalWindow = HabitGoalWindow.SCHEDULED_DAY, reminderEnabled = false,
            ),
        )
        val updated = assertNotNull(core.database.habits.find(uid))
        assertEquals(HabitTrackingMode.QUANTITY, updated.tracking.mode)
        assertEquals("个", updated.tracking.unit)
        assertEquals(10, updated.tracking.defaultIncrement)
        assertNull(updated.reminder)
        assertEquals(habit.createdAt, updated.createdAt)
    }

    /** Mac `testAlgorithmAndOnceSchedules`（:70-83）。 */
    @Test
    fun algorithmAndOnceSchedules() = runBlocking<Unit> {
        val review = commands().save(HabitDraft(name = "复习", scheduleKind = HabitScheduleKind.ALGORITHM))
        assertEquals("EBBINGHAUS_CLASSIC_V1", core.database.habits.find(review)?.schedule?.algorithmKey)
        assertNull(core.database.habits.find(review)?.schedule?.weekdaysMask)
        val once = commands().save(HabitDraft(name = "体检", scheduleKind = HabitScheduleKind.ONCE))
        assertEquals(HabitScheduleKind.ONCE, core.database.habits.find(once)?.schedule?.kind)
    }

    /** Mac `testInvalidDraftsAreRejectedBeforeReachingCore`（:85-108）。 */
    @Test
    fun invalidDraftsAreRejectedBeforeReachingCore() = runBlocking<Unit> {
        val commands = commands()
        var draft = HabitDraft(name = "无效", weekdaysMask = 0)
        assertEquals("请至少选择一天", assertFailsWith<HabitCommandException> { commands.save(draft) }.message)
        draft = draft.copy(weekdaysMask = 1, endOn = draft.startOn.minusDays(1))
        assertFailsWith<HabitCommandException> { commands.save(draft) }
        draft = draft.copy(endOn = null, trackingMode = HabitTrackingMode.QUANTITY, defaultIncrement = 0)
        assertFailsWith<HabitCommandException> { commands.save(draft) }
        draft = draft.copy(defaultIncrement = 1, targetCount = 0)
        assertFailsWith<HabitCommandException> { commands.save(draft) }
        draft = draft.copy(targetCount = 1, name = "  ")
        assertFailsWith<HabitCommandException> { commands.save(draft) }
        assertTrue(core.database.habits.list().isEmpty())
    }

    @Test
    fun twoHabitEditorsKeepIndependentScheduleGoalTrackingAndReminderChanges() = runBlocking<Unit> {
        val commands = commands()
        val uid = commands.save(HabitDraft(name = "外语", note = "以前的备注", reminderEnabled = true))
        val first = HabitEditorModel(assertNotNull(commands.draft(uid)), commands)
        val second = HabitEditorModel(assertNotNull(commands.draft(uid)), commands)
        first.update {
            it.copy(
                name = "德语", weekdaysMask = 7, startOn = it.startOn.plusDays(2), goalWindow = HabitGoalWindow.WEEK,
                targetCount = 80, trackingMode = HabitTrackingMode.QUANTITY, unit = "词", defaultIncrement = 10,
                reminderTime = LocalTime.of(7, 45), colorHex = "#12ABEF", iconKey = "book",
            )
        }
        second.update { it.copy(note = "  新备注  ") }
        assertTrue(first.save())
        assertTrue(second.save())
        val result = assertNotNull(commands.draft(uid))
        assertEquals(first.draft.copy(note = "新备注"), result)
    }

    @Test
    fun editingTheSameHabitFieldKeepsLocalValueButDoesNotRestoreARemovedReminder() = runBlocking<Unit> {
        val commands = commands()
        val uid = commands.save(HabitDraft(name = "初稿", reminderEnabled = true))
        val local = HabitEditorModel(assertNotNull(commands.draft(uid)), commands)
        val remote = HabitEditorModel(assertNotNull(commands.draft(uid)), commands)
        remote.update { it.copy(name = "异端", reminderEnabled = false, goalWindow = HabitGoalWindow.MONTH, targetCount = 5) }
        local.update { it.copy(name = "本机", goalWindow = HabitGoalWindow.WEEK) }
        assertTrue(remote.save())
        assertTrue(local.save())
        val result = assertNotNull(commands.draft(uid))
        assertEquals("本机", result.name)
        assertEquals(HabitGoalWindow.WEEK, result.goalWindow)
        assertEquals(1, result.targetCount, "目标周期和次数作为整体保存")
        assertNull(core.database.habits.find(uid)?.reminder)
    }

    @Test
    fun habitDatesDisplay() {
        assertEquals("周三", HabitDates.weekday("2026-12-09"))
        assertEquals("周日", HabitDates.weekday("2026-12-13"))
        assertEquals("", HabitDates.weekday("bad"))
        assertEquals("9", HabitDates.dayOfMonth("2026-12-09"))
        assertEquals("", HabitDates.dayOfMonth("bad"))
        assertEquals("12月9日", HabitDates.monthDay("2026-12-09"))
        assertEquals("bad", HabitDates.monthDay("bad"))
        Strings.language = AppLanguage.EN
        assertEquals("Wed", HabitDates.weekday("2026-12-09"))
        assertEquals("12/9", HabitDates.monthDay("2026-12-09"))
    }

    private fun habitItem(id: String, name: String, note: String = "") = HabitItem(id = id, name = name, note = note, doneCount = 0, targetCount = 1)

    @Test
    fun pageContent() {
        val today = LocalDate.of(2026, 12, 9)
        val week = (0L..6L).map { offset ->
            val date = LocalDate.of(2026, 12, 7).plusDays(offset).toString()
            HabitDay(date, (offset % 3).toInt(), 3, (offset % 3) / 3.0)
        }
        val state = HabitListState(
            selectedDate = "2026-12-09", week = week, isLoading = false,
            dailyHabits = listOf(habitItem("a", "喝水"), habitItem("b", "冥想", note = "睡前")),
            periodGoals = listOf(habitItem("c", "跑步")),
        )
        var content = HabitPage.content(state, "", today)
        assertEquals("今日 2/3", content.subtitle)
        assertEquals(2 / 3.0, content.fraction)
        assertEquals(listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日"), content.week.map { it.weekday })
        assertEquals("7", content.week[0].dayOfMonth)
        assertEquals(listOf(false, false, true, false, false, false, false), content.week.map { it.isSelected })
        assertEquals(content.week.map { it.isSelected }, content.week.map { it.isToday })
        assertEquals(listOf("今日习惯", "周期目标"), content.sections.map { it.title })
        assertNull(content.emptyMessage)
        assertTrue(content.isTodaySelected)

        // 搜索只影响列表：去空白后过滤；只有空格时不过滤，但空状态判断用原文（照 Mac）。
        content = HabitPage.content(state, " 睡前 ", today)
        assertEquals(listOf(listOf("b")), content.sections.map { s -> s.items.map { it.id } })
        assertEquals("今日 2/3", content.subtitle)
        assertEquals("没有找到匹配的习惯", HabitPage.content(state, "不存在", today).emptyMessage)
        assertEquals("没有找到匹配的习惯", HabitPage.emptyMessage(" "))

        val other = state.copy(selectedDate = "2026-12-10", dailyHabits = emptyList(), periodGoals = emptyList())
        content = HabitPage.content(other, "", today)
        assertEquals("12月10日 0/3", content.subtitle)
        assertEquals("这一天没有需要打卡的习惯", content.emptyMessage)
        assertFalse(content.isTodaySelected)
        assertNull(HabitPage.content(other.copy(isLoading = true), "", today).emptyMessage)
        assertEquals("读取习惯失败：坏了", HabitPage.content(other.copy(errorMessage = "坏了"), "", today).errorText)
        assertEquals("", HabitPage.subtitle(other.copy(week = emptyList()), today))

        Strings.language = AppLanguage.EN
        assertEquals("Today 2/3", HabitPage.subtitle(state, today))
    }

    @Test
    fun editorStateAndValidationDisplay() = runBlocking<Unit> {
        val today = LocalDate.of(2026, 12, 9)
        val editor = HabitEditorModel(HabitEditorModel.newDraft(today), commands())
        assertEquals("新建习惯", editor.title)
        assertFalse(editor.isEditing)
        assertFalse(editor.canSave)
        assertNull(editor.shownError, "新建时名称为空：不显示红字")
        editor.update { it.copy(name = "  ") }
        assertEquals("名称不能为空", editor.shownError)
        editor.update { it.copy(name = "跑步") }
        assertTrue(editor.canSave)
        assertNull(editor.shownError)

        // 星期圆钮：第 0 位是周一；全部取消后不能保存。
        assertTrue(editor.isWeekdayOn(0))
        repeat(7) { editor.toggleWeekday(it) }
        assertFalse(editor.isWeekdayOn(6))
        assertEquals("请至少选择一天", editor.shownError)
        editor.toggleWeekday(2)
        assertEquals(0b000_0100, editor.draft.weekdaysMask)

        assertEquals("目标次数", editor.targetLabel)
        assertFalse(editor.showsQuantityRows)
        editor.update { it.copy(trackingMode = HabitTrackingMode.QUANTITY) }
        assertEquals("目标数量", editor.targetLabel)
        assertTrue(editor.showsQuantityRows)

        editor.selectColor("#10b981")
        assertTrue(editor.isColorSelected("#10B981"))
        assertEquals(8, HabitEditorModel.COLORS.size)
        assertEquals(LocalDate.of(2027, 1, 9), editor.defaultEndOn())
        assertEquals(LocalDate.of(2027, 2, 28), HabitEditorModel(HabitEditorModel.newDraft(LocalDate.of(2027, 1, 31)), commands()).defaultEndOn())
        assertEquals(100_000, HabitEditorModel.step(100_000, 1))
        assertEquals(1, HabitEditorModel.step(1, -1))
        assertFalse(HabitEditorModel.canStep(1, -1))
        assertEquals(12, HabitEditorModel.parseNumber(" 12 "))
        assertEquals(0, HabitEditorModel.parseNumber("0"))
        assertNull(HabitEditorModel.parseNumber("1,000"))

        // 开始专注后关闭：没改过或设置了「开始专注后关闭编辑窗口」。
        assertFalse(editor.closesOnFocusStart(closeEditorOnStart = false))
        assertTrue(editor.closesOnFocusStart(closeEditorOnStart = true))

        // 保存：返回 true（关闭），onSaved 收到 uid。
        var saved: String? = null
        assertTrue(editor.save { saved = it })
        val uid = assertNotNull(saved)
        assertEquals(LocalDate.of(2026, 12, 9).toString(), core.database.habits.find(uid)?.schedule?.startOn)

        // 编辑：标题、没改过时开始专注就关闭；保存失败显示 Core / 命令的说明，不关闭。
        val existing = HabitEditorModel(assertNotNull(commands().draft(uid)), commands())
        assertEquals("编辑习惯", existing.title)
        assertTrue(existing.closesOnFocusStart(closeEditorOnStart = false))
        commands().delete(uid)
        assertFalse(existing.save())
        assertEquals("习惯不存在，可能已在其他设备上删除", existing.shownError)
        assertFalse(existing.busy)
    }

    /** 审查修复：`onSaved`（灵感 `markConsumed`）抛异常不算保存失败——照样关闭、不显示错误，再点保存也不会多建一个。 */
    @Test
    fun onSavedFailureStillClosesWithoutDuplicate() = runBlocking<Unit> {
        val editor = HabitEditorModel(HabitEditorModel.newDraft(LocalDate.of(2026, 12, 9)).copy(name = "喝水"), commands())
        var received: String? = null
        assertTrue(editor.save { received = it; throw IllegalStateException("capture gone") })
        assertNull(editor.errorMessage)
        assertNull(editor.shownError)
        assertFalse(editor.busy)
        val habits = core.database.habits.list().filter { it.name == "喝水" }
        assertEquals(1, habits.size)
        assertEquals(habits.single().uid, received)
    }

    @Test
    fun editorArchiveAndDelete() = runBlocking<Unit> {
        val uid = commands().save(HabitDraft(name = "冥想"))
        val editor = HabitEditorModel(assertNotNull(commands().draft(uid)), commands())
        assertTrue(editor.archive())
        assertEquals(HabitStatus.ARCHIVED, core.database.habits.find(uid)?.status)
        editor.confirmDelete = true
        assertTrue(editor.delete())
        assertFalse(editor.confirmDelete)
        assertNull(commands().draft(uid))
        assertFalse(HabitEditorModel(HabitDraft(name = "新的"), commands()).archive(), "新建的没有 id：不处理")
    }
}
