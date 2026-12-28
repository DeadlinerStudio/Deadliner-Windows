package com.deadliner.windows.notifications

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.FocusSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 通知设置的默认值与推导（Mac `Notifications/MacNotificationGateway.swift:7-62`）。 */
class NotificationSettingsTest {
    private val settings = SettingsStore(TestDirs.newTempDir("notifications").resolve(SettingsStore.FILE_NAME))
    private val previousLanguage = Strings.language

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun defaultsMatchMac() {
        assertEquals(
            NotificationSettings.Values(
                enabled = false, taskNearby = true, taskDue = true, habits = true, daytime = true, daytimeMinutes = 540,
                nearbyHours = 24, dailySummary = false, dailySummaryMinutes = 540,
            ),
            NotificationSettings.read(settings),
        )
        assertEquals(FocusSettings.NOTIFICATIONS_ENABLED_KEY, NotificationSettings.ENABLED_KEY)
        assertTrue(NotificationSettings.NEARBY_HOURS_DEFAULT in NotificationSettings.NEARBY_HOUR_OPTIONS)
    }

    @Test
    fun masterSwitchGatesRemindersButKeepsTheirValues() {
        assertEquals(TaskReminderOptions(nearby = false, due = false, nearbyHours = 24), NotificationSettings.taskReminders(settings))
        assertFalse(NotificationSettings.habitsEnabled(settings))
        settings.edit {
            putBoolean(NotificationSettings.ENABLED_KEY, true)
            putBoolean(NotificationSettings.TASK_DUE_KEY, false)
            putInt(NotificationSettings.NEARBY_HOURS_KEY, 0)
        }
        assertEquals(TaskReminderOptions(nearby = true, due = false, nearbyHours = 1), NotificationSettings.taskReminders(settings))
        assertTrue(NotificationSettings.habitsEnabled(settings))
        settings.putBoolean(NotificationSettings.HABITS_KEY, false)
        assertFalse(NotificationSettings.habitsEnabled(settings))
    }

    @Test
    fun hoursPhrase() {
        Strings.language = AppLanguage.ZH_HANS
        assertEquals(listOf("1 小时", "2 小时", "3 小时", "6 小时", "12 小时", "1 天", "2 天", "3 天"), NotificationSettings.NEARBY_HOUR_OPTIONS.map(TaskReminderOptions::phrase))
    }

    /** 01 接入前必须能打开通知（G3），否则倒计时提醒会被拒绝。 */
    @Test
    fun placeholderPortAllowsTurningNotificationsOn() = runBlocking {
        assertTrue(NoopNotificationPort.requestAuthorization())
        assertFalse(NoopNotificationPort.isDenied())
    }
}
