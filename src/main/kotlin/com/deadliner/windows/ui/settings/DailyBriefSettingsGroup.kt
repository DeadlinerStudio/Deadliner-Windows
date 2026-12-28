package com.deadliner.windows.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.deadliner.windows.app.DailyBriefSettings
import com.deadliner.windows.core.LocalReminderTime
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormToggleRow
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 「设置 → 通知」里的「每日概览」分组（Mac `SettingsView.dailyBriefSection`，SettingsView.swift:601-625；daily-brief §9）。
 * Mac 在通知分类里排第三组（「通知」「每日摘要」之后，:263-267），**不依赖**「启用通知」。挂在 [NotificationSettingsSection] 里。
 *
 * - 开关「每日概览弹窗」（`brief.enabled`，默认关）——总是显示。
 * - 打开后：「每天第一次打开电脑时弹出」（`brief.onFirstOpen`，默认开）、「每天固定时间弹出」（`brief.fixedTime`，默认关）。
 * - 固定时间打开后：「弹出时间」，右侧时间选择（[DeadlinerDatePicker]，`mode = TIME`、必填）。读写见 [BriefFixedTime]。
 * - 分组标题「每日概览」；脚注是 Mac 原文的 key，Windows 平台覆盖为「…这台电脑，需要 Deadliner 正在运行或已加入 Windows 启动项。」（A7、A25）。
 *
 * 默认值与 Mac `@AppStorage` 一致（SettingsView.swift:92-95），见 [DailyBriefSettings]。改设置不通知控制器：下一次 30 秒检查
 * 自然读到新值（`DailyBriefController.due` 每次都读设置）。关掉开关不清 `brief.last*Day`（Mac 也不清）。
 * `settings.revision` 驱动重组。
 */
@Composable
fun DailyBriefSettingsGroup(settings: SettingsStore, modifier: Modifier = Modifier) {
    val revision by settings.revision.collectAsState()
    val values = remember(revision) { BriefSettingsValues.read(settings) }
    FormGroup(
        modifier,
        header = tr("每日概览"),
        footer = tr("在所有窗口最上层显示正在进行的任务和今天的习惯（分两组）。「第一次打开电脑」指每天第一次启动、唤醒或解锁这台 Mac，需要 Deadliner 正在运行或已设为开机自启。"),
    ) {
        FormToggleRow(tr("每日概览弹窗"), values.enabled, { settings.putBoolean(DailyBriefSettings.ENABLED_KEY, it) })
        if (values.enabled) {
            FormDivider()
            FormToggleRow(tr("每天第一次打开电脑时弹出"), values.onFirstOpen, { settings.putBoolean(DailyBriefSettings.ON_FIRST_OPEN_KEY, it) })
            FormDivider()
            FormToggleRow(tr("每天固定时间弹出"), values.fixedTime, { settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, it) })
            if (values.fixedTime) {
                FormDivider()
                TimeRow(tr("弹出时间"), values.fixedMinutes, SettingsGroupTags.BRIEF_TIME) { settings.putInt(DailyBriefSettings.FIXED_MINUTES_KEY, it) }
            }
        }
    }
}

/** 「每日概览」分组读到的设置（缺省值与 Mac `@AppStorage` 相同，SettingsView.swift:92-95）。 */
internal data class BriefSettingsValues(
    val enabled: Boolean,
    val onFirstOpen: Boolean,
    val fixedTime: Boolean,
    val fixedMinutes: Int,
) {
    companion object {
        fun read(settings: SettingsStore) = BriefSettingsValues(
            enabled = settings.boolean(DailyBriefSettings.ENABLED_KEY, DailyBriefSettings.ENABLED_DEFAULT),
            onFirstOpen = settings.boolean(DailyBriefSettings.ON_FIRST_OPEN_KEY, DailyBriefSettings.ON_FIRST_OPEN_DEFAULT),
            fixedTime = settings.boolean(DailyBriefSettings.FIXED_TIME_KEY, DailyBriefSettings.FIXED_TIME_DEFAULT),
            fixedMinutes = LocalReminderTime.validated(settings.int(DailyBriefSettings.FIXED_MINUTES_KEY, DailyBriefSettings.FIXED_MINUTES_DEFAULT)),
        )
    }
}

/**
 * `brief.fixedMinutes`（0 点起的分钟数）与时间选择之间的换算（SettingsView.swift:611-616）。
 *
 * - 读：今天的 `minutes / 60 : minutes % 60`。Mac 用 `Calendar.date(bySettingHour:minute:second:of:)`，小时或分钟超出范围
 *   （如手改的 1500、负数）时得到 nil、改用当前时刻；这里 [selection] 返回 null，调用方用现在。
 * - 写：`hour * 60 + minute`（Mac 取不到小时按 9、分钟按 0；`ZonedDateTime` 总有小时和分钟）。
 */
internal object BriefFixedTime {
    fun selection(minutes: Int, today: LocalDate, zone: ZoneId): ZonedDateTime? {
        val hour = minutes / 60
        val minute = minutes % 60
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalReminderTime.on(today, minutes, zone)
    }

    fun minutes(time: ZonedDateTime): Int = time.hour * 60 + time.minute
}
