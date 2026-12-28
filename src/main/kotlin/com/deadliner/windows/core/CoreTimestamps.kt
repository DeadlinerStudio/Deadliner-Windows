package com.deadliner.windows.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 与 Mac 相同的时间戳格式（C10）：
 * - 记录时间（createdAt、updatedAt、动作时间）：UTC、毫秒，`yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`；
 * - 任务的 startAt / dueAt：本地时间，`yyyy-MM-dd'T'HH:mm:ss`。
 * 不能直接用 `Instant.toString()`（会到纳秒）或 `LocalDateTime.toString()`（秒为 0 时省掉秒）。
 */
object CoreTimestamps {
    private val instantMillis = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    private val localSeconds = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    fun instant(at: Instant = Instant.now()): String = instantMillis.format(at)
    fun local(at: LocalDateTime): String = localSeconds.format(at)

    /** Mac `CoreClock.local(Date?)`：按 [zone] 的墙上时间写 `yyyy-MM-dd'T'HH:mm:ss`；null 仍为 null。 */
    fun local(at: Instant?, zone: ZoneId = ZoneId.systemDefault()): String? =
        at?.let { localSeconds.format(LocalDateTime.ofInstant(it, zone)) }
}
