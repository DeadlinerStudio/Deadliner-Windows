package com.deadliner.windows.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** 一天中的分钟数是本地钟表的时、分。跳时缺口取其后的首个有效时刻，重复时刻取较早的一次。 */
internal object LocalReminderTime {
    fun validated(minutes: Int) = minutes.takeIf { it in 0..1439 } ?: 9 * 60

    fun on(day: LocalDate, minutes: Int, zone: ZoneId): ZonedDateTime {
        val local = day.atTime(LocalTime.ofSecondOfDay(validated(minutes) * 60L))
        val gap = zone.rules.getTransition(local)?.takeIf { it.isGap }
        return (gap?.dateTimeAfter ?: local).atZone(zone)
    }
}
