package com.deadliner.windows.stores

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.core.SettingsStore
import java.time.Instant

/**
 * 自动归档（Mac `Features/Tasks/AutoArchive.swift`，与安卓、iOS 相同）：完成超过设定天数的任务自动移入归档。
 * 只处理「已完成」且记录了完成时刻的任务（放弃的任务没有完成时刻，不自动归档）。
 * 归档是一次普通写入，会随同步到其他设备。默认关闭。
 * Mac 用 `settingsChanged` 通知触发检查；Windows 的设置页改开关或天数后直接调 `AppModel.runAutoArchive()`。
 */
object AutoArchive {
    const val ENABLED_KEY = "tasks.autoArchive"
    const val DAYS_KEY = "tasks.autoArchiveDays"
    const val DEFAULT_DAYS = 7
    val DAY_OPTIONS = listOf(1, 3, 7, 14, 30, 60, 90)

    data class Setting(val enabled: Boolean, val days: Int)

    /** 开关默认关；天数默认 7，读出负数按 0（AutoArchive.swift:14-17）。 */
    fun settings(settings: SettingsStore): Setting =
        Setting(settings.boolean(ENABLED_KEY, false), settings.int(DAYS_KEY, DEFAULT_DAYS).coerceAtLeast(0))

    /**
     * 需要归档的任务 id：状态 `COMPLETED`、有完成时刻，且完成至今的秒数 / 86400 向零取整后 > [days]
     * （与安卓 `Duration.toDays() > N` 相同，即满 N+1 个 24 小时；AutoArchive.swift:20-26）。
     */
    fun due(tasks: List<TaskItem>, days: Int, now: Instant): List<String> = tasks.filter { task ->
        val completed = task.completedAt
        task.state == TaskState.COMPLETED && completed != null && (TaskStatus.seconds(completed, now) / 86400).toLong() > days
    }.map { it.id }
}
