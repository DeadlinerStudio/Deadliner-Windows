package com.deadliner.windows.core

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [DateRange]（Mac `Tests/CoreTests/OverviewTests.swift:105-121` 的日期范围部分，另加显示文字与读取的边界）。 */
class DateRangeTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private val start = LocalDate.of(2026, 10, 12)
    private val end = LocalDate.of(2026, 12, 31)

    @Test
    fun encodingAndReversedEnds() {
        val range = DateRange(end, start) // 顺序颠倒也能纠正
        assertEquals(start, range.start)
        assertEquals(end, range.end)
        assertEquals(81, range.dayCount)
        assertEquals("2026-10-12|2026-12-31", range.encoded)
        assertEquals(range, DateRange.decode(range.encoded))
        assertEquals(LocalDate.of(2027, 1, 1), range.endExclusive)
        assertTrue(end in range && start in range)
        assertFalse(range.endExclusive in range)
        assertFalse(start.minusDays(1) in range)
    }

    @Test
    fun decodeRejectsAnythingButTwoDates() {
        for (raw in listOf(null, "", "bad", "2026-10-12", "2026-10-12|", "2026-10-12|x", "2026-13-01|2026-12-31", "2026-10-12|2026-11-01|2026-12-31")) {
            assertNull(DateRange.decode(raw), "$raw")
        }
        // 存反了也纠正；Swift split 省略空段，多出来的分隔符不影响。
        assertEquals(DateRange(start, end), DateRange.decode("2026-12-31|2026-10-12"))
        assertEquals(DateRange(start, end), DateRange.decode("|2026-10-12||2026-12-31"))
    }

    @Test
    fun presetsAndFallback() {
        val today = LocalDate.of(2026, 11, 2)
        val presets = DateRange.presets(today)
        assertEquals(listOf("最近 7 天", "最近 30 天", "本季度", "今年"), presets.map { it.title })
        assertEquals(listOf(7, 30, 92, 365), presets.map { it.range.dayCount })
        assertEquals(LocalDate.of(2026, 10, 1), presets[2].range.start)
        assertEquals(today, presets[0].range.end)
        assertEquals(presets[1].range, DateRange.fallback(today))
        // 每个季度的首尾（包括闰年的第一季度）。
        assertEquals(DateRange(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 3, 31)), DateRange.presets(LocalDate.of(2028, 3, 31))[2].range)
        assertEquals(366, DateRange.presets(LocalDate.of(2028, 3, 31))[3].range.dayCount)
    }

    @Test
    fun label() {
        val today = LocalDate.of(2026, 12, 8)
        val range = DateRange(start, end)
        assertEquals("10月12日 – 12月31日", range.label(today))
        assertEquals("10月12日 – 2027年1月2日", DateRange(start, LocalDate.of(2027, 1, 2)).label(today))
        assertEquals("10月12日", DateRange(start, start).label(today))
        assertEquals("2026年10月12日", DateRange(start, start).label(LocalDate.of(2027, 1, 1)))
        Strings.language = AppLanguage.EN
        assertEquals("Oct 12 – Dec 31", range.label(today))
        assertEquals("Oct 12 – Jan 2, 2027", DateRange(start, LocalDate.of(2027, 1, 2)).label(today))
    }
}
