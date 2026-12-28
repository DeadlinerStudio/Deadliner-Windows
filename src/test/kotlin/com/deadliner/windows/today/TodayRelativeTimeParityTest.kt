package com.deadliner.windows.today

import com.deadliner.windows.i18n.AppLanguage
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 灵感卡片的相对时间与 Mac 逐例对照（Mac `TodayIdeasCard.relative`，`Features/Today/TodayExtras.swift:521-526`：
 * `RelativeDateTimeFormatter`，named 样式，`min(date, now)`）。
 *
 * 期望值是 2026-12-09 在本机用 Swift 6.4 运行同样的调用得到的（日历时区 Europe/Berlin，locale zh_CN / en_US）。
 */
class TodayRelativeTimeParityTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.ofEpochSecond(1_800_000_000)

    private fun ago(seconds: Double, at: Instant = now): Pair<String, String> {
        val date = at.minusMillis((seconds * 1000).toLong())
        return TodayRelativeTime.format(date, at, berlin, AppLanguage.ZH_HANS) to TodayRelativeTime.format(date, at, berlin, AppLanguage.EN)
    }

    @Test
    fun matchesMacFormatter() {
        val h = 3600.0
        val d = 86_400.0
        val expected = listOf(
            0.0 to ("现在" to "now"),
            1.0 to ("1秒钟前" to "1 second ago"),
            59.0 to ("59秒钟前" to "59 seconds ago"),
            60.0 to ("1分钟前" to "1 minute ago"),
            89 * 60.0 to ("1小时前" to "1 hour ago"),
            119 * 60.0 to ("1小时前" to "1 hour ago"),
            23.9 * h to ("23小时前" to "23 hours ago"),
            24 * h to ("昨天" to "yesterday"),
            47 * h to ("昨天" to "yesterday"),
            48 * h to ("前天" to "2 days ago"),
            71 * h to ("前天" to "2 days ago"),
            72 * h to ("3天前" to "3 days ago"),
            6.9 * d to ("6天前" to "6 days ago"),
            7 * d to ("上周" to "last week"),
            13 * d to ("上周" to "last week"),
            14 * d to ("2周前" to "2 weeks ago"),
            27 * d to ("3周前" to "3 weeks ago"),
            30 * d to ("4周前" to "4 weeks ago"),
            31 * d to ("上个月" to "last month"),
            45 * d to ("上个月" to "last month"),
            60 * d to ("上个月" to "last month"),
            364 * d to ("11个月前" to "11 months ago"),
            365 * d to ("去年" to "last year"),
            400 * d to ("去年" to "last year"),
            800 * d to ("2年前" to "2 years ago"),
            // 晚于现在：夹到现在。
            -3600.0 to ("现在" to "now"),
        )
        for ((seconds, pair) in expected) assertEquals(pair, ago(seconds), "${seconds}s")
    }

    @Test
    fun daylightSavingMatchesMac() {
        val h = 3600.0
        val fallBack = OffsetDateTime.parse("2026-10-25T12:00:00+01:00").toInstant()
        val springForward = OffsetDateTime.parse("2026-03-29T12:00:00+02:00").toInstant()
        assertEquals("24小时前" to "24 hours ago", ago(24 * h, fallBack))
        assertEquals("昨天" to "yesterday", ago(25 * h, fallBack))
        assertEquals("22小时前" to "22 hours ago", ago(22 * h, springForward))
        assertEquals("昨天" to "yesterday", ago(23 * h, springForward))
    }
}
