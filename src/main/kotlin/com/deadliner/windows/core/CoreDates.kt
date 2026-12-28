package com.deadliner.windows.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/**
 * 读取 Core 的时间字符串（01 §2.16 `CoreDates`）。
 * - [parseLocal]：任务 startAt / dueAt。依次试 `yyyy-MM-dd'T'HH:mm:ss`、`yyyy-MM-dd'T'HH:mm`（本地时区），再试 ISO-8601 时刻。
 * - [parseInstant]：记录时刻，ISO-8601 带毫秒或不带毫秒。
 * 空串或 null 返回 null。
 */
object CoreDates {
    private val localPattern = DateTimeFormatter.ofPattern("uuuu-M-d'T'H:m[:s]")
        .withResolverStyle(ResolverStyle.STRICT)
    private val compactOffset = Regex("""[+-][0-9]{2}(?:[0-9]{2})?$""")

    fun parseLocal(text: String?, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime? {
        if (text.isNullOrEmpty()) return null
        val local = try {
            LocalDateTime.parse(text, localPattern)
        } catch (_: DateTimeParseException) {
            // 带偏移的时间已经指向确定的时刻，不参与下方的重叠时段选择。
            return parseInstant(text)?.atZone(zone)
        }
        // 对齐 Foundation 的 DateFormatter。跳时中不存在的当地时间无效，回拨时取第二次出现的时刻。
        val offset = zone.rules.getValidOffsets(local).lastOrNull() ?: return null
        return ZonedDateTime.ofStrict(local, offset, zone)
    }

    fun parseInstant(text: String?): Instant? {
        if (text.isNullOrEmpty()) return null
        return try {
            // ISO_INSTANT 只读带冒号的偏移。兼容其他端的 ±HHmm 和 ±HH，不改变原始存储值。
            val parsed = DateTimeFormatter.ISO_INSTANT.parse(expandOffset(text))
            // JDK 会把 23:59:60 归为上一秒，Foundation 拒绝这种值。
            if (parsed.query(DateTimeFormatter.parsedLeapSecond())) null else Instant.from(parsed)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    internal fun expandOffset(text: String): String {
        if (text.length < 22 || text.endsWith('Z', ignoreCase = true)) return text
        val offset = compactOffset.find(text) ?: return text
        return if (offset.value.length == 3) "$text:00" else text.dropLast(2) + ":" + text.takeLast(2)
    }
}
