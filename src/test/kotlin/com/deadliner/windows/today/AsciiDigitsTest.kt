package com.deadliner.windows.today

import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitItem
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 时钟文字与写进数据库的提醒时间不随系统格式地区换数字（Mac `String(format:)` 不带 locale，总是 ASCII 数字；
 * TodayExtras.swift:151-154、FocusTimerStore.swift:319-323、HabitCommands.swift:157-167）。
 * 波斯语、阿拉伯语、印地语、泰语地区的 `String.format` 默认会输出本地数字。
 */
class AsciiDigitsTest {
    private fun withFormatLocale(tag: String, body: () -> Unit) {
        val previous = Locale.getDefault(Locale.Category.FORMAT)
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag(tag))
        try {
            body()
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous)
        }
    }

    @Test
    fun clocksUseAsciiDigitsInEveryFormatLocale() {
        for (tag in listOf("fa-IR", "ar-EG", "hi-IN-u-nu-deva", "th-TH-u-nu-thai", "zh-CN")) {
            withFormatLocale(tag) {
                assertEquals("09:00", TodayPlan.clock(Instant.parse("2026-12-09T08:00:00Z"), ZoneOffset.ofHours(1)), tag)
                assertEquals("1:05:09", FocusTimerStore.clock(3909), tag)
                assertEquals("25:00", FocusTimerStore.clock(1500), tag)
                assertEquals("07:05", HabitCommands.localTime(LocalTime.of(7, 5)), tag)
                assertEquals("#0A0B0C", HabitItem.hex(0xFF0A0B0C.toInt()), tag)
            }
        }
    }

    @Test
    fun reminderTimeParsesLikeSwiftInt() {
        assertEquals(LocalTime.of(9, 30), HabitCommands.time("09:30"))
        // Swift `split(separator:)` 省略空段，`Int()` 允许正负号。
        assertEquals(LocalTime.of(9, 30), HabitCommands.time("::09::30:"))
        assertEquals(LocalTime.of(9, 30), HabitCommands.time("+9:30"))
        // 非 ASCII 数字、空白、超出范围、段数不对都不是时间。
        assertNull(HabitCommands.time("۰۹:۳۰"))
        assertNull(HabitCommands.time("09: 30"))
        assertNull(HabitCommands.time("24:00"))
        assertNull(HabitCommands.time("09:30:00"))
    }
}
