package com.deadliner.windows.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CoreDatesTest {
    private val zone = ZoneId.of("Europe/Vienna")

    @Test
    fun explicitOffsetsAcceptBothIsoFormsAndHoursOnly() {
        val first = Instant.parse("2026-10-25T00:30:00Z")
        for (offset in listOf("+02:00", "+0200", "+02")) {
            val input = "2026-10-25T02:30:00$offset"
            assertEquals(first, CoreDates.parseInstant(input), input)
            assertEquals(first, CoreDates.parseLocal(input, zone)?.toInstant(), input)
        }
        assertEquals(Instant.parse("2026-12-10T19:05:00.500Z"), CoreDates.parseInstant("2026-12-11T03:05:00.500+0800"))
        assertEquals(Instant.parse("2026-12-11T06:35:00Z"), CoreDates.parseInstant("2026-12-11T03:05:00-0330"))
        assertEquals(Instant.parse("2026-12-10T21:20:00Z"), CoreDates.parseInstant("2026-12-11T03:05:00+0545"))
        assertEquals(Instant.parse("2026-12-12T00:00:00Z"), CoreDates.parseInstant("2026-12-11T24:00:00-00"))
    }

    @Test
    fun invalidInstantsDoNotBecomeRealDeadlines() {
        for (suffix in listOf("23:59:60Z", "23:59:60.000+0000", "03:05:00+0860", "03:05:00+2400",
            "03:05:00+0800abc", "03:05:00+08:", "03:05:00+0", "03:05+08", "03:05:00.5")) {
            val input = "2026-12-11T$suffix"
            assertNull(CoreDates.parseInstant(input), input)
            assertNull(CoreDates.parseLocal(input, zone), input)
        }
    }

    @Test
    fun localTimesFollowFoundationAtBothClockChanges() {
        assertNull(CoreDates.parseLocal("2026-03-29T02:30:00", zone))
        val later = Instant.parse("2026-10-25T01:30:00Z")
        assertEquals(later, CoreDates.parseLocal("2026-10-25T02:30", zone)?.toInstant())
        assertEquals(later, CoreDates.parseLocal("2026-10-25T02:30:00", zone)?.toInstant())
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), CoreDates.parseLocal("2026-10-25T02:30:00+02:00", zone)?.toInstant())
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), CoreDates.parseLocal("2026-03-29T02:30:00+01:00", zone)?.toInstant())
    }

    @Test
    fun invalidLocalDatesAreNeverSilentlyAdjusted() {
        for (invalid in listOf("2026-02-29T02:30:00", "2026-04-31T12:00", "2026-12-11T24:00:00")) {
            assertNull(CoreDates.parseLocal(invalid, zone), invalid)
        }
        assertEquals(Instant.parse("2028-02-29T01:30:00Z"), CoreDates.parseLocal("2028-02-29T02:30:00", zone)?.toInstant())
    }
}
