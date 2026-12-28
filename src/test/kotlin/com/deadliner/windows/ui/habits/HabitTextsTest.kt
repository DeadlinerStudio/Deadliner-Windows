package com.deadliner.windows.ui.habits

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.HabitItem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 习惯卡片文字（Mac `HabitTexts.swift`）与圆环百分数的取整，中英文。 */
class HabitTextsTest {
    private var previous = Strings.language

    @BeforeTest
    fun setUp() {
        previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previous
    }

    private fun habit(
        done: Int = 0,
        target: Int = 1,
        isDue: Boolean = true,
        canApply: Boolean = true,
        kind: HabitPrimaryActionKind = HabitPrimaryActionKind.CHECK_OFF,
        amount: Int = 1,
        unit: String? = null,
        window: HabitGoalWindow = HabitGoalWindow.SCHEDULED_DAY,
        schedule: HabitScheduleKind = HabitScheduleKind.WEEKLY_DAYS,
        mask: Int? = null,
        reason: String = "DUE",
        hint: String? = null,
        daysUntil: Int? = null,
    ) = HabitItem(
        id = "h", name = "示例", doneCount = done, targetCount = target, canApplyPrimaryAction = canApply, actionKind = kind,
        actionAmount = amount, unit = unit, goalWindow = window, scheduleKind = schedule, weekdaysMask = mask, isDue = isDue,
        dueReason = reason, hintKind = hint, daysUntil = daysUntil,
    )

    private fun <T> both(block: () -> T): Pair<T, T> {
        Strings.language = AppLanguage.ZH_HANS
        val zh = block()
        Strings.language = AppLanguage.EN
        val en = block()
        Strings.language = AppLanguage.ZH_HANS
        return zh to en
    }

    @Test
    fun scheduleCoversEveryKindAndMask() {
        assertEquals("一次" to "Once", both { HabitTexts.schedule(habit(schedule = HabitScheduleKind.ONCE, mask = 0b1)) })
        assertEquals("复习计划" to "Review plan", both { HabitTexts.schedule(habit(schedule = HabitScheduleKind.ALGORITHM)) })
        for (mask in listOf(null, 0, 0b111_1111)) {
            assertEquals("每天" to "Every day", both { HabitTexts.schedule(habit(mask = mask)) }, "mask $mask")
        }
        assertEquals("工作日" to "Weekdays", both { HabitTexts.schedule(habit(mask = 0b001_1111)) })
        // bit0 = 周一：周一、周三。
        assertEquals("每周一、三" to "Weekly Mon, Wed", both { HabitTexts.schedule(habit(mask = 0b101)) })
        assertEquals("每周六、日" to "Weekly Sat, Sun", both { HabitTexts.schedule(habit(mask = 0b110_0000)) })
        assertEquals("每周二" to "Weekly Tue", both { HabitTexts.schedule(habit(mask = 0b10)) })
    }

    @Test
    fun sideShowsTheScheduleWhenDueAndTheReasonOtherwise() {
        assertEquals("每天" to "Every day", both { HabitTexts.side(habit()) })
        assertEquals("3 天后开始" to "Starts in 3 days", both { HabitTexts.side(habit(isDue = false, hint = "STARTS_IN", daysUntil = 3)) })
        assertEquals("尚未开始" to "Not started", both { HabitTexts.side(habit(isDue = false, hint = "STARTS_IN")) })
        assertEquals("2 天后复习" to "Review in 2 days", both { HabitTexts.side(habit(isDue = false, hint = "NEXT_REVIEW_IN", daysUntil = 2)) })
        assertEquals("今天不需复习" to "No review needed today", both { HabitTexts.side(habit(isDue = false, hint = "NEXT_REVIEW_IN")) })
        assertEquals("本轮已完成" to "This round is complete", both { HabitTexts.side(habit(isDue = false, hint = "COMPLETED_CYCLE")) })
        // 提示优先于原因；不认识的提示落到原因。
        assertEquals("本轮已完成", HabitTexts.side(habit(isDue = false, hint = "COMPLETED_CYCLE", reason = "AFTER_END")))
        assertEquals("已结束", HabitTexts.side(habit(isDue = false, hint = "SOMETHING_NEW", reason = "AFTER_END")))
        assertEquals("尚未开始" to "Not started", both { HabitTexts.side(habit(isDue = false, reason = "BEFORE_START")) })
        assertEquals("已结束" to "Ended", both { HabitTexts.side(habit(isDue = false, reason = "AFTER_END")) })
        assertEquals("今天不需打卡" to "No check-in needed today", both { HabitTexts.side(habit(isDue = false, reason = "WEEKDAY_NOT_SELECTED")) })
        assertEquals("今天不需复习" to "No review needed today", both { HabitTexts.side(habit(isDue = false, reason = "ALGORITHM_NOT_DUE")) })
        assertEquals("", HabitTexts.side(habit(isDue = false, reason = "DUE")))
    }

    @Test
    fun progressHasWindowPrefixAndUnit() {
        assertEquals("1/1 次" to "1/1 times", both { HabitTexts.progress(habit(done = 1)) })
        val water = habit(done = 500, target = 2000, kind = HabitPrimaryActionKind.ADD_QUANTITY, amount = 250, unit = "ml")
        assertEquals("500/2000 ml" to "500/2000 ml", both { HabitTexts.progress(water) })
        // 计量型没有单位：什么也不加。
        assertEquals("3/10", HabitTexts.progress(habit(done = 3, target = 10, kind = HabitPrimaryActionKind.ADD_QUANTITY)))
        assertEquals("本周 1/3 次" to "This week 1/3 times", both { HabitTexts.progress(habit(done = 1, target = 3, window = HabitGoalWindow.WEEK)) })
        assertEquals("本月 2/8 页" to "This month 2/8 页", both { HabitTexts.progress(habit(done = 2, target = 8, unit = "页", window = HabitGoalWindow.MONTH)) })
        assertEquals("累计 0/100 次" to "Total 0/100 times", both { HabitTexts.progress(habit(target = 100, window = HabitGoalWindow.LIFETIME)) })
    }

    @Test
    fun actionHelpCoversEveryBranch() {
        assertEquals("这一天不能打卡" to "Can't check in on this day", both { HabitTexts.actionHelp(habit(canApply = false)) })
        assertEquals(
            "今天不需打卡" to "No check-in needed today",
            both { HabitTexts.actionHelp(habit(canApply = false, isDue = false, reason = "WEEKDAY_NOT_SELECTED")) },
        )
        assertEquals("再次点击会清除这一周期的记录" to "Clicking again clears the record for this period", both { HabitTexts.actionHelp(habit(done = 1)) })
        val water = habit(done = 500, target = 2000, kind = HabitPrimaryActionKind.ADD_QUANTITY, amount = 250, unit = "ml")
        assertEquals("记录 +250ml" to "Log +250ml", both { HabitTexts.actionHelp(water) })
        assertEquals("记录 +5", HabitTexts.actionHelp(habit(target = 10, kind = HabitPrimaryActionKind.ADD_QUANTITY, amount = 5)))
        assertEquals("打卡" to "Check In", both { HabitTexts.actionHelp(habit()) })
    }

    @Test
    fun ringPercentRoundsHalfAwayFromZeroLikeSwift() {
        assertEquals(13, percent(0.125)) // 12.5 → 13（银行家舍入是 12）
        assertEquals(63, percent(0.625)) // 62.5 → 63（银行家舍入是 62）
        assertEquals(33, percent(1.0 / 3))
        assertEquals(67, percent(2.0 / 3))
        assertEquals(0, percent(0.0))
        assertEquals(100, percent(1.0))
        assertEquals(0, percent(Double.NaN))
        assertEquals(-13, percent(-0.125))
    }
}
