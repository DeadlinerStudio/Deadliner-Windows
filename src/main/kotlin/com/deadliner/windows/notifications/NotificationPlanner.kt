package com.deadliner.windows.notifications

import com.deadliner.domain.task.Task
import com.deadliner.platform.NotificationKind
import com.deadliner.platform.NotificationMetadata
import com.deadliner.platform.NotificationMetadataEntry
import com.deadliner.platform.NotificationPolicy
import com.deadliner.service.NotificationMetadataPlanner
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.LocalReminderTime
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal enum class ToastGroup(val key: String) {
    CORE("core"), SNOOZE("snooze"), SUMMARY("summary"), FOCUS("focus")
}

internal data class PlannedToast(
    val id: String,
    val kind: String,
    val uid: String,
    val title: String,
    val body: String,
    val at: Instant,
    val group: ToastGroup = ToastGroup.CORE,
) {
    val taskActions get() = kind == "TASK_NEARBY" || kind == "TASK_DUE"
}

internal object NotificationPlanner {
    fun policy(settings: NotificationSettings.Values) = NotificationPolicy(
        taskRealtime = false, taskNearby = false, taskDue = settings.enabled && (settings.taskDue || settings.taskNearby),
    )

    // 当前 Core 不识别 +0530 一类的紧凑偏移，元数据里只有任务版本，没有闹钟。
    // 仅为同版本缺失的条目补算，仍用 Core 的规则，既不回写同步记录也不重复安排已有提醒。
    @Suppress("DEPRECATION")
    private fun alarms(
        metadata: NotificationMetadata, activeTasks: List<Task>, settings: NotificationSettings.Values, now: Instant, zone: ZoneId,
    ): List<NotificationMetadataEntry> {
        val original = metadata.alarms
        if (activeTasks.isEmpty() || metadata.activeVersions.isEmpty() || !(settings.taskDue || settings.taskNearby)) return original
        val scheduled = original.filter { it.kind == NotificationKind.TASK_DUE }.mapTo(HashSet()) { it.ownerUid }
        val missing = activeTasks.mapNotNull { task ->
            if (task.uid in scheduled || metadata.activeVersions[task.uid] != task.updatedAt) return@mapNotNull null
            val raw = task.dueAt ?: return@mapNotNull null
            val expanded = CoreDates.expandOffset(raw)
            if (expanded == raw || CoreDates.parseInstant(expanded) == null) null else task.copy(dueAt = expanded)
        }
        if (missing.isEmpty()) return original
        val extra = NotificationMetadataPlanner.plan(
            tasks = missing, habits = emptyList(), records = { emptyList() }, policy = policy(settings),
            now = kotlinx.datetime.Instant.fromEpochMilliseconds(now.toEpochMilli()), zone = kotlinx.datetime.TimeZone.of(zone.id),
        )
        return original + extra.alarms
    }

    fun plan(metadata: NotificationMetadata, settings: NotificationSettings.Values, now: Instant, zone: ZoneId,
             activeTasks: List<Task> = emptyList()): List<PlannedToast> {
        if (!settings.enabled) return emptyList()
        val items = buildList {
            alarms(metadata, activeTasks, settings, now, zone).forEach { entry ->
                val fire = CoreDates.parseInstant(entry.triggerAt) ?: return@forEach
                val id = "deadliner.${entry.key}"
                val kind = entry.kind.name
                when (entry.kind) {
                    NotificationKind.TASK_DUE -> {
                        val due = CoreDates.parseInstant(entry.dueAt)
                        val hours = settings.nearbyHours.coerceAtLeast(1)
                        if (settings.taskNearby && due != null) {
                            val local = due.atZone(zone)
                            // 对 23:59 截止的白天提醒，「提前一天」跨夏令时仍指前一个日历日。
                            val nearby = if (settings.daytime && local.hour == 23 && local.minute == 59 && hours % 24 == 0) {
                                local.minusDays(hours / 24L).toInstant()
                            } else due.minus(Duration.ofHours(hours.toLong()))
                            if (nearby > now) {
                                val time = TimeFormats.dateTime(due.atZone(zone), weekday = false, year = false)
                                val body = tr("还有 %@到期（%@）", TaskReminderOptions.phrase(hours), time)
                                val item = PlannedToast("deadliner.nearby.${entry.key}", "TASK_NEARBY", entry.ownerUid, entry.title, body, nearby)
                                shape(item, due, settings, now, zone)?.let(::add)
                            }
                        }
                        if (settings.taskDue) {
                            val item = PlannedToast(id, kind, entry.ownerUid, entry.title, tr("已到截止时间"), fire)
                            shape(item, due, settings, now, zone)?.let(::add)
                        }
                    }
                    NotificationKind.HABIT_DUE, NotificationKind.HABIT_START -> if (settings.habits) {
                        add(PlannedToast(id, kind, entry.ownerUid, entry.title, tr("该打卡了"), fire))
                    }
                    else -> Unit
                }
            }
        }
        val grouped = items.groupBy { if (it.taskActions) "${it.kind}|${Math.floorDiv(it.at.epochSecond, 60)}" else it.id }
        return grouped.flatMap { (key, group) ->
            if (group.size == 1 || !group.first().taskActions) group else listOf(merge(key, group))
        }.filter { it.at > now }.sortedBy { it.at }.take(60)
    }

    private fun shape(item: PlannedToast, due: Instant?, settings: NotificationSettings.Values, now: Instant, zone: ZoneId): PlannedToast? {
        val deadline = due?.atZone(zone) ?: return item
        if (!settings.daytime || deadline.hour != 23 || deadline.minute != 59) return item
        val nearby = item.kind == "TASK_NEARBY"
        val day = if (nearby) item.at.atZone(zone).toLocalDate() else deadline.toLocalDate()
        val days = ChronoUnit.DAYS.between(day, deadline.toLocalDate())
        if (nearby && days < 1) return item
        val fire = LocalReminderTime.on(day, settings.daytimeMinutes, zone).toInstant()
        if (fire <= now) return null
        val body = when {
            !nearby -> tr("今天 23:59 截止")
            days == 1L -> tr("明天 23:59 截止")
            else -> tr("%lld 天后 23:59 截止", days)
        }
        return item.copy(body = body, at = fire)
    }

    private fun merge(key: String, items: List<PlannedToast>): PlannedToast {
        val first = items.first()
        val titleKey = when {
            first.kind == "TASK_NEARBY" && items.all { it.body == tr("明天 23:59 截止") } -> "明天有 %lld 项任务截止"
            first.kind == "TASK_NEARBY" -> "%lld 项任务即将到期"
            items.all { it.body.contains("23:59") } -> "今天有 %lld 项任务截止"
            else -> "%lld 项任务已到截止时间"
        }
        val names = items.map { it.title }.sorted().take(5).joinToString("、") + if (items.size > 5) tr(" 等") else ""
        return first.copy(id = "deadliner.group.$key", uid = "", title = tr(titleKey, items.size), body = names)
    }

    /** 统计以通知送达时刻为准。调用方提供未删除、进行中任务的截止时间。 */
    fun summary(activeDue: List<Instant?>, minutes: Int, now: Instant, zone: ZoneId): PlannedToast {
        val day = now.atZone(zone).toLocalDate()
        val today = LocalReminderTime.on(day, minutes, zone)
        val fire = if (today.toInstant() > now) today else LocalReminderTime.on(day.plusDays(1), minutes, zone)
        val overdue = activeDue.count { it != null && it < fire.toInstant() }
        val dueToday = activeDue.count { it != null && it >= fire.toInstant() && it.atZone(zone).toLocalDate() == fire.toLocalDate() }
        val title = when (dueToday) {
            0 -> tr("今日任务概览")
            1 -> tr("notifications.summarySingle")
            else -> trGrouped("今日任务概览 - %lld 个任务今日到期", dueToday)
        }
        return PlannedToast(
            "daily-summary.next", "DAILY_SUMMARY", "", title,
            trGrouped("🔥逾期 %lld ｜ ⌛️进行中 %lld", overdue, activeDue.size - overdue - dueToday),
            fire.toInstant(), ToastGroup.SUMMARY,
        )
    }

    fun snooze(original: ToastArguments, fallbackTitle: String, due: Instant?, now: Instant): PlannedToast {
        val hours = ((due?.let { Duration.between(now, it).toHours() } ?: 0L) / 2).coerceAtLeast(1)
        // 旧版已送达的通知没有 title，只有这类通知才回退到任务当前标题。
        return PlannedToast("snooze.${original.uid}", original.kind, original.uid, original.title ?: fallbackTitle,
            original.body, now.plus(Duration.ofHours(hours)), ToastGroup.SNOOZE)
    }
}
