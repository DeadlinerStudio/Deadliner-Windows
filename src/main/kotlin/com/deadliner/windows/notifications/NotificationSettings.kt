package com.deadliner.windows.notifications

import com.deadliner.windows.core.LocalReminderTime
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr

/**
 * 通知设置（Mac `NotificationSettings`，`Notifications/MacNotificationGateway.swift:7-55`；每日摘要的两个 key 在
 * `Notifications/DailySummary.swift:8-9`）。键名、默认值与 Mac 相同，只存本机。
 *
 * 设置界面（07-U3）直接写这些 key；提醒时间由 Core 的 `NotificationMetadataPlanner` 决定，排程归 01（经 [NotificationPort]）。
 * 改了之后：[ENABLED_KEY]、[TASK_NEARBY_KEY]、[TASK_DUE_KEY]、[HABITS_KEY]、[DAYTIME_KEY]、[DAYTIME_MINUTES_KEY]、[NEARBY_HOURS_KEY]
 * 调 `refresh(force = true)`；[DAILY_SUMMARY_KEY]、[DAILY_SUMMARY_MINUTES_KEY] 调不带 force 的 `refresh()`（SettingsView.swift:596-598, 669-674）。
 */
object NotificationSettings {
    /** 总开关（默认关）。倒计时结束提醒也看它（`FocusSettings.notificationsEnabled`）。 */
    const val ENABLED_KEY = "notifications.enabled"

    /** 任务临近到期提醒。 */
    const val TASK_NEARBY_KEY = "notifications.taskNearby"

    /** 任务到期时提醒。 */
    const val TASK_DUE_KEY = "notifications.taskDue"

    /** 习惯打卡提醒。 */
    const val HABITS_KEY = "notifications.habits"

    /** 23:59 截止的任务改在白天提醒，以及白天提醒的时间（0 点起的分钟数）。 */
    const val DAYTIME_KEY = "notifications.daytimeForEndOfDay"
    const val DAYTIME_MINUTES_KEY = "notifications.daytimeMinutes"

    /** 临近提醒提前多少小时（默认 24，即 Core 的「提前一天」）。 */
    const val NEARBY_HOURS_KEY = "notifications.nearbyHours"

    /** 每日摘要通知，以及推送时间（0 点起的分钟数）。 */
    const val DAILY_SUMMARY_KEY = "notifications.dailySummary"
    const val DAILY_SUMMARY_MINUTES_KEY = "notifications.dailySummaryMinutes"

    const val ENABLED_DEFAULT = false
    const val TASK_NEARBY_DEFAULT = true
    const val TASK_DUE_DEFAULT = true
    const val HABITS_DEFAULT = true
    const val DAYTIME_DEFAULT = true
    const val DAYTIME_MINUTES_DEFAULT = 9 * 60
    const val NEARBY_HOURS_DEFAULT = 24
    const val DAILY_SUMMARY_DEFAULT = false
    const val DAILY_SUMMARY_MINUTES_DEFAULT = 9 * 60

    val NEARBY_HOUR_OPTIONS: List<Int> = listOf(1, 2, 3, 6, 12, 24, 48, 72)

    fun enabled(settings: SettingsStore): Boolean = settings.boolean(ENABLED_KEY, ENABLED_DEFAULT)

    /** 各项存着的值（不看总开关），设置界面用。 */
    fun read(settings: SettingsStore) = Values(
        enabled = enabled(settings),
        taskNearby = settings.boolean(TASK_NEARBY_KEY, TASK_NEARBY_DEFAULT),
        taskDue = settings.boolean(TASK_DUE_KEY, TASK_DUE_DEFAULT),
        habits = settings.boolean(HABITS_KEY, HABITS_DEFAULT),
        daytime = settings.boolean(DAYTIME_KEY, DAYTIME_DEFAULT),
        daytimeMinutes = LocalReminderTime.validated(settings.int(DAYTIME_MINUTES_KEY, DAYTIME_MINUTES_DEFAULT)),
        nearbyHours = settings.int(NEARBY_HOURS_KEY, NEARBY_HOURS_DEFAULT),
        dailySummary = settings.boolean(DAILY_SUMMARY_KEY, DAILY_SUMMARY_DEFAULT),
        dailySummaryMinutes = LocalReminderTime.validated(settings.int(DAILY_SUMMARY_MINUTES_KEY, DAILY_SUMMARY_MINUTES_DEFAULT)),
    )

    data class Values(
        val enabled: Boolean,
        val taskNearby: Boolean,
        val taskDue: Boolean,
        val habits: Boolean,
        val daytime: Boolean,
        val daytimeMinutes: Int,
        val nearbyHours: Int,
        val dailySummary: Boolean,
        val dailySummaryMinutes: Int,
    )

    /**
     * 排任务提醒用的设置（Mac `taskReminders`，:21-28）：总开关关着时两种都不排；提前的小时数至少为 1。
     * 临近提醒由宿主按截止时间推算，向 Core 只要「到期」这一种（`policy`，:37-45，归 01）。
     */
    fun taskReminders(settings: SettingsStore): TaskReminderOptions {
        val values = read(settings)
        return TaskReminderOptions(
            nearby = values.enabled && values.taskNearby,
            due = values.enabled && values.taskDue,
            nearbyHours = values.nearbyHours.coerceAtLeast(1),
        )
    }

    /** 习惯提醒：Core 的策略没有「关闭习惯提醒」，由宿主在排程时过滤（Mac `habitsEnabled`，:48-50）。 */
    fun habitsEnabled(settings: SettingsStore): Boolean = read(settings).let { it.enabled && it.habits }
}

/** Mac `TaskReminderOptions`（:53-62）。 */
data class TaskReminderOptions(val nearby: Boolean = true, val due: Boolean = true, val nearbyHours: Int = 24) {
    companion object {
        /** 「1 天」「3 小时」：设置里「提前」的选项，以及通知正文。 */
        fun phrase(hours: Int): String = if (hours % 24 == 0) tr("%lld 天", hours / 24) else tr("%lld 小时", hours)
    }
}
