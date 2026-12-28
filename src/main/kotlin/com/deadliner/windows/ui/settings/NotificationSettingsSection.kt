package com.deadliner.windows.ui.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.notifications.NotificationSettings
import com.deadliner.windows.notifications.TaskReminderOptions
import com.deadliner.windows.platform.isWindows
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.*
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

@Composable
fun NotificationSettingsSection(model: AppModel, state: SettingsScreenState) {
    val settings = model.settings
    val notifications = model.notifications
    val revision by settings.revision.collectAsState()
    val values = remember(settings, revision) { NotificationSettings.read(settings) }
    val scope = rememberCoroutineScope()
    var requesting by remember { mutableStateOf(false) }
    LaunchedEffect(model) {
        if (NotificationSettings.enabled(settings)) state.notificationsDenied = notifications.isDenied()
    }
    fun setReminder(key: String, on: Boolean) {
        settings.putBoolean(key, on)
        notifications.refresh(force = true)
    }
    FormGroup(header = tr("通知"), footer = tr("到期和习惯提醒由 Core 计算，与手机一致；临近提醒默认提前 1 天，可以改成提前几小时或几天（只在这台 Mac 上）。23:59 截止的任务原本在午夜前后提醒，开启后改在白天时间提醒（临近提醒移到它所在那天的白天）。同一时刻的多条任务提醒会合并成一条。")) {
        FormToggleRow(tr("启用通知"), values.enabled, { on ->
            if (!requesting) {
                requesting = true
                scope.launch {
                    try {
                        val granted = on && notifications.requestAuthorization()
                        val changed = NotificationSettings.enabled(settings) != granted
                        settings.putBoolean(NotificationSettings.ENABLED_KEY, granted)
                        state.notificationsDenied = on && !granted
                        notifications.refresh(force = true)
                        if (changed) notifications.refresh()
                    } finally {
                        requesting = false
                    }
                }
            }
        }, enabled = !requesting)
        if (values.enabled) {
            FormDivider()
            FormToggleRow(tr("任务临近到期提醒"), values.taskNearby, { setReminder(NotificationSettings.TASK_NEARBY_KEY, it) })
            if (values.taskNearby) {
                FormDivider()
                FormPickerRow(tr("提前"), NotificationSettings.NEARBY_HOUR_OPTIONS.map { Segment(it, label = TaskReminderOptions.phrase(it)) },
                    values.nearbyHours, { settings.putInt(NotificationSettings.NEARBY_HOURS_KEY, it); notifications.refresh(force = true) })
            }
            FormDivider()
            FormToggleRow(tr("任务到期时提醒"), values.taskDue, { setReminder(NotificationSettings.TASK_DUE_KEY, it) })
            FormDivider()
            FormToggleRow(tr("习惯打卡提醒"), values.habits, { setReminder(NotificationSettings.HABITS_KEY, it) })
            FormDivider()
            FormToggleRow(tr("23:59 截止的任务改在白天提醒"), values.daytime, { setReminder(NotificationSettings.DAYTIME_KEY, it) })
            if (values.daytime) {
                FormDivider()
                TimeRow(tr("白天提醒时间"), values.daytimeMinutes, "settings.notifications.daytime") {
                    settings.putInt(NotificationSettings.DAYTIME_MINUTES_KEY, it)
                    notifications.refresh(force = true)
                }
            }
        }
        if (state.notificationsDenied) {
            FormDivider()
            FormRow {
                Text(tr("系统设置中没有允许 Deadliner 发送通知。"), Modifier.weight(1f), style = DeadlinerType.caption, color = LocalPalette.current.error)
                StandardButton(tr("打开系统设置"), ::openNotificationSettings, height = 24.dp)
            }
        }
    }
    FormGroup(header = tr("每日摘要"), footer = tr("与安卓相同：每天固定时间推送一条通知，显示今天到期、已逾期和进行中的任务数，点开进入概览。需要先启用通知。")) {
        FormToggleRow(tr("每日摘要通知"), values.dailySummary, {
            settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, it)
            notifications.refresh()
        }, enabled = values.enabled)
        if (values.dailySummary) {
            FormDivider()
            TimeRow(tr("推送时间"), values.dailySummaryMinutes, "settings.notifications.summaryTime") {
                settings.putInt(NotificationSettings.DAILY_SUMMARY_MINUTES_KEY, it)
                notifications.refresh()
            }
        }
    }
    DailyBriefSettingsGroup(settings)
}

private fun openNotificationSettings() {
    if (!isWindows) return
    try {
        Desktop.getDesktop().browse(URI("ms-settings:notifications"))
    } catch (_: Exception) {
        try {
            ProcessBuilder("explorer.exe", "ms-settings:notifications").start()
        } catch (e: Exception) {
            System.err.println("[WARN][notifications] settings unavailable: " + e.javaClass.simpleName)
        }
    }
}

