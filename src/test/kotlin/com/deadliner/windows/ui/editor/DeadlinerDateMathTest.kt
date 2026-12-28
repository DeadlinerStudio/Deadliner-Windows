package com.deadliner.windows.ui.editor

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.ui.datepicker.DatePickerBounds
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath.QuickDay
import com.deadliner.windows.ui.tasks.editor.TaskEditorDefaults
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 日期选择器的日期计算（照 Mac `Tests/CoreTests/DatePickerTests.swift:18-101`，柏林时区；tests-shots §3.7）。 */
class DeadlinerDateMathTest {
    private val berlin: ZoneId = ZoneId.of("Europe/Berlin")
    private var previousLanguage = Strings.language

    private fun date(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): ZonedDateTime =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, berlin)

    private fun day(year: Int, month: Int, day: Int): LocalDate = LocalDate.of(year, month, day)

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun pickingTimeUsesCalendarNextValidTimeAndFirstRepeatedHour() {
        // Mac Calendar.date(bySettingHour:minute:second:of:) in Europe/Berlin.
        val spring = DeadlinerDateMath.setTime(2, 30, day(2026, 3, 29), berlin)
        val autumn = DeadlinerDateMath.setTime(2, 30, day(2026, 10, 25), berlin)
        assertEquals("2026-03-29T01:00:00Z", spring.toInstant().toString())
        assertEquals("2026-10-25T00:30:00Z", autumn.toInstant().toString())
        assertEquals(spring, DeadlinerDateMath.combine(day(2026, 3, 29), date(2026, 3, 28, 2, 30)))
    }

    @Test
    fun quickDaysRelativeToWednesday() {
        val today = date(2026, 11, 4, 15, 30).toLocalDate()
        assertEquals(day(2026, 11, 4), DeadlinerDateMath.day(QuickDay.TODAY, today))
        assertEquals(day(2026, 11, 5), DeadlinerDateMath.day(QuickDay.TOMORROW, today))
        assertEquals(day(2026, 11, 7), DeadlinerDateMath.day(QuickDay.WEEKEND, today))
        assertEquals(day(2026, 11, 9), DeadlinerDateMath.day(QuickDay.NEXT_MONDAY, today))
    }

    @Test
    fun quickDaysAtWeekEdges() {
        val monday = day(2026, 11, 2)
        assertEquals(day(2026, 11, 9), DeadlinerDateMath.day(QuickDay.NEXT_MONDAY, monday))
        assertEquals(day(2026, 11, 7), DeadlinerDateMath.day(QuickDay.WEEKEND, monday))
        val saturday = day(2026, 11, 7)
        assertEquals(day(2026, 11, 7), DeadlinerDateMath.day(QuickDay.WEEKEND, saturday))
        assertEquals(day(2026, 11, 9), DeadlinerDateMath.day(QuickDay.NEXT_MONDAY, saturday))
        val sunday = day(2026, 11, 8)
        assertEquals(day(2026, 11, 8), DeadlinerDateMath.day(QuickDay.WEEKEND, sunday))
        assertEquals(day(2026, 11, 9), DeadlinerDateMath.day(QuickDay.NEXT_MONDAY, sunday))
        assertEquals(day(2027, 1, 1), DeadlinerDateMath.day(QuickDay.TOMORROW, day(2026, 12, 31)))
    }

    @Test
    fun combineKeepsTimeAcrossDst() {
        // 2026-10-25 柏林夏令时结束。
        assertEquals(date(2026, 10, 25, 23, 59), DeadlinerDateMath.combine(day(2026, 10, 25), date(2026, 10, 1, 23, 59)))
        assertEquals(0, DeadlinerDateMath.combine(day(2026, 10, 25), date(2026, 10, 1, 23, 59).withSecond(42)).second)
    }

    @Test
    fun monthGridStartsOnMonday() {
        val grid = DeadlinerDateMath.monthGrid(YearMonth.of(2026, 11))
        assertEquals(6, grid.size)
        assertTrue(grid.all { it.size == 7 })
        assertTrue(grid[0].take(6).all { it == null })
        assertEquals(day(2026, 11, 1), grid[0][6])
        assertEquals(day(2026, 11, 2), grid[1][0])
        val days = grid.flatten().filterNotNull()
        assertEquals(30, days.size)
        assertEquals(day(2026, 11, 30), days.last())
        assertEquals(day(2026, 11, 30), grid[5][0])
    }

    @Test
    fun monthGridFebruaryStartingMonday() {
        val grid = DeadlinerDateMath.monthGrid(YearMonth.of(2027, 2))
        assertEquals(day(2027, 2, 1), grid[0][0])
        assertEquals(day(2027, 2, 28), grid[3][6])
        assertTrue(grid[4].all { it == null } && grid[5].all { it == null })
    }

    @Test
    fun clampDateAndTime() {
        val bounds = DatePickerBounds.between(date(2026, 11, 4, 12), date(2026, 11, 10, 18))
        assertEquals(date(2026, 11, 4, 12), DeadlinerDateMath.clamp(date(2026, 11, 4, 9), bounds))
        assertEquals(date(2026, 11, 10, 18), DeadlinerDateMath.clamp(date(2026, 11, 12, 9), bounds))
        assertEquals(date(2026, 11, 6, 9), DeadlinerDateMath.clamp(date(2026, 11, 6, 9), bounds))
        assertEquals(date(2020, 1, 1), DeadlinerDateMath.clamp(date(2020, 1, 1), DatePickerBounds.UNBOUNDED))
    }

    @Test
    fun clampDateOnlyComparesWholeDays() {
        val through = DatePickerBounds.through(date(2026, 11, 4, 15, 30))
        assertEquals(date(2026, 11, 4, 23), DeadlinerDateMath.clamp(date(2026, 11, 4, 23), through, DatePickerMode.DATE))
        assertEquals(date(2026, 11, 4, 8), DeadlinerDateMath.clamp(date(2026, 11, 9, 8), through, DatePickerMode.DATE))
        val from = DatePickerBounds.from(date(2026, 11, 4, 15))
        assertEquals(date(2026, 11, 4), DeadlinerDateMath.clamp(date(2026, 11, 1), from, DatePickerMode.DATE))
        assertTrue(DeadlinerDateMath.isSelectable(day(2026, 11, 4), through, berlin))
        assertFalse(DeadlinerDateMath.isSelectable(day(2026, 11, 5), through, berlin))
        assertFalse(DeadlinerDateMath.isSelectable(day(2026, 11, 3), from, berlin))
    }

    @Test
    fun canPageNeedsOneSelectableDay() {
        val from = DatePickerBounds.from(date(2026, 11, 4, 15))
        assertFalse(DeadlinerDateMath.canPage(YearMonth.of(2026, 11), -1, from, berlin))
        assertTrue(DeadlinerDateMath.canPage(YearMonth.of(2026, 12), -1, from, berlin))
        val through = DatePickerBounds.through(date(2026, 11, 4, 15))
        assertFalse(DeadlinerDateMath.canPage(YearMonth.of(2026, 11), 1, through, berlin))
        assertTrue(DeadlinerDateMath.canPage(YearMonth.of(2026, 10), 1, through, berlin))
        assertTrue(DeadlinerDateMath.canPage(YearMonth.of(2026, 11), 1, DatePickerBounds.UNBOUNDED, berlin))
    }

    @Test
    fun parseTyping() {
        assertEquals(9 to 30, DeadlinerDateMath.parseTime("9:30"))
        assertEquals(9 to 5, DeadlinerDateMath.parseTime("9：05"))
        assertEquals(9 to 30, DeadlinerDateMath.parseTime("0930"))
        assertEquals(9 to 30, DeadlinerDateMath.parseTime("930"))
        assertEquals(9 to 0, DeadlinerDateMath.parseTime("9"))
        assertEquals(18 to 0, DeadlinerDateMath.parseTime("18"))
        assertEquals(9 to 30, DeadlinerDateMath.parseTime("9.30"))
        assertEquals(23 to 59, DeadlinerDateMath.parseTime(" 23.59 "))
        assertEquals(9 to 30, DeadlinerDateMath.parseTime("9::30"))
        assertNull(DeadlinerDateMath.parseTime("24:00"))
        assertNull(DeadlinerDateMath.parseTime("12:60"))
        assertNull(DeadlinerDateMath.parseTime("abc"))
        assertNull(DeadlinerDateMath.parseTime(""))
        assertNull(DeadlinerDateMath.parseTime("12345"))
        // Swift `Int()` 只认 ASCII 数字：全角无效。
        assertNull(DeadlinerDateMath.parseTime("９：３０"))
        assertNull(DeadlinerDateMath.parseTime("９３０"))
    }

    @Test
    fun fieldLabel() {
        val now = date(2026, 11, 4, 10)
        assertEquals("今天 23:59", DeadlinerDateMath.label(date(2026, 11, 4, 23, 59), DatePickerMode.DATE_AND_TIME, now))
        assertEquals("明天", DeadlinerDateMath.label(date(2026, 11, 5), DatePickerMode.DATE, now))
        assertEquals("11月9日 周一 09:00", DeadlinerDateMath.label(date(2026, 11, 9, 9), DatePickerMode.DATE_AND_TIME, now))
        assertEquals("2027年1月3日 周日", DeadlinerDateMath.label(date(2027, 1, 3), DatePickerMode.DATE, now))
        assertEquals("07:05", DeadlinerDateMath.label(date(2027, 1, 3, 7, 5), DatePickerMode.TIME, now))
        assertEquals("2026年12月", DeadlinerDateMath.monthTitle(YearMonth.of(2026, 12)))
        assertEquals(listOf("一", "二", "三", "四", "五", "六", "日"), DeadlinerDateMath.weekdayHeaders())
    }

    @Test
    fun fieldLabelInEnglish() {
        Strings.language = AppLanguage.EN
        val now = date(2026, 11, 4, 10)
        assertEquals("Today 23:59", DeadlinerDateMath.label(date(2026, 11, 4, 23, 59), DatePickerMode.DATE_AND_TIME, now))
        assertEquals("Mon, Nov 9 09:00", DeadlinerDateMath.label(date(2026, 11, 9, 9), DatePickerMode.DATE_AND_TIME, now))
        assertEquals("Mon, Jan 18, 2027 09:00", DeadlinerDateMath.label(date(2027, 1, 18, 9), DatePickerMode.DATE_AND_TIME, now))
        assertEquals("December 2026", DeadlinerDateMath.monthTitle(YearMonth.of(2026, 12)))
        assertEquals(listOf("M", "T", "W", "T", "F", "S", "S"), DeadlinerDateMath.weekdayHeaders())
    }

    @Test
    fun editorDefaults() {
        assertEquals(date(2026, 11, 4, 15), TaskEditorDefaults.defaultStart(date(2026, 11, 4, 14, 37)))
        assertEquals(date(2026, 11, 5, 0), TaskEditorDefaults.defaultStart(date(2026, 11, 4, 23, 30)))
        // 正好整点：就是现在（Mac `date(bySetting: .minute, value: 0)` 不变）。
        val onTheHour = date(2026, 11, 4, 9).withSecond(12)
        assertEquals(onTheHour, TaskEditorDefaults.defaultStart(onTheHour))
        assertEquals(date(2026, 11, 5, 23, 59), TaskEditorDefaults.defaultDue(date(2026, 11, 4, 14, 37)))
        assertEquals(date(2027, 1, 1, 23, 59), TaskEditorDefaults.defaultDue(date(2026, 12, 31, 23, 59)))
    }
}
