package com.deadliner.windows.stores

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.theme.IndicatorStatus
import java.time.Instant
import java.time.ZoneId

/**
 * 卡片的状态、进度与剩余时间文字（Mac `Features/Tasks/TaskStatus.swift`，对齐安卓 DeadlineStatusResolver）。
 * 进度默认显示剩余时间比例：未开始为满格，越接近截止越短，逾期为空。
 */
object TaskStatus {
    /** 剩余不足 24 小时视为即将到期（秒）。 */
    const val NEAR_THRESHOLD_SECONDS: Double = 24.0 * 3600

    /** 业务规则 §6（TaskStatus.swift:11-19）。 */
    fun indicator(task: TaskItem, now: Instant, zone: ZoneId = ZoneId.systemDefault()): IndicatorStatus {
        if (task.isAbandoned) return IndicatorStatus.ABANDONED
        if (task.isCompleted) return CompletionTiming.of(task, zone)?.status?.completedVariant ?: IndicatorStatus.COMPLETED
        val start = task.startAt
        if (start != null && now < start) return IndicatorStatus.NOT_STARTED
        val due = task.dueAt ?: return IndicatorStatus.UNDERGO
        if (now > due) return IndicatorStatus.PASSED
        if (seconds(now, due) <= NEAR_THRESHOLD_SECONDS) return IndicatorStatus.NEAR
        return IndicatorStatus.UNDERGO
    }

    /** 剩余时间比例，范围 0…1（业务规则 §8，TaskStatus.swift:22-28）。 */
    fun remainingProgress(task: TaskItem, now: Instant): Double {
        if (task.isAbandoned || task.isCompleted) return 0.0
        val due = task.dueAt ?: return 0.0
        if (now >= due) return 0.0
        val start = task.startAt
        if (start != null && now < start) return 1.0
        val begin = start ?: task.createdAt ?: return 1.0
        if (due <= begin) return 1.0
        return (seconds(now, due) / seconds(begin, due)).coerceIn(0.0, 1.0)
    }

    /** 卡片进度条：默认显示剩余比例；正向（`cards.forwardProgress`）时进行中且有截止的显示已过去的比例。 */
    fun displayedProgress(task: TaskItem, now: Instant, forward: Boolean): Double {
        val remaining = remainingProgress(task, now)
        if (!forward || task.state != TaskState.ACTIVE || task.dueAt == null) return remaining
        return 1 - remaining
    }

    /** 简写时在格式化之前只保留最大单位，开始、截止、逾期三种文案在各语言中共用同一规则。 */
    fun remainingText(task: TaskItem, now: Instant, detailed: Boolean = true, zone: ZoneId = ZoneId.systemDefault()): String {
        if (task.isAbandoned) return tr("已放弃")
        if (task.isCompleted) return completedText(task, zone)
        val start = task.startAt
        if (start != null && now < start) return tr("%@后开始", span(seconds(now, start), detailed))
        val due = task.dueAt ?: return ""
        if (now > due) return tr("已逾期 %@", span(seconds(due, now), detailed))
        return span(seconds(now, due), detailed)
    }

    /** 已完成任务右上角：超前完成 / 提前 N 天完成 / 逾期完成 / 已完成。 */
    fun completedText(task: TaskItem, zone: ZoneId = ZoneId.systemDefault()): String = when (CompletionTiming.of(task, zone)) {
        CompletionTiming.AHEAD -> tr("超前完成")
        CompletionTiming.EARLY -> CompletionTiming.daysBeforeDue(task, zone)?.let { trGrouped("提前 %lld 天完成", it) } ?: tr("提前完成")
        CompletionTiming.LATE -> tr("逾期完成")
        CompletionTiming.ON_TIME, null -> tr("已完成")
    }

    /**
     * 时长文字：分钟 = max(1, 向零取整(秒 / 60))；有天时「N天 M小时」（M 为 0 只写天），否则「M小时」，否则「K分钟」。
     * 有天或小时时舍去分钟（TaskStatus.swift:63-70）。
     */
    fun span(interval: Double, detailed: Boolean = true): String {
        val minutes = maxOf(1L, (interval / 60).toLong())
        val days = minutes / 1440
        val hours = (minutes % 1440) / 60
        if (days > 0) return if (detailed && hours > 0) trGrouped("%lld天 %lld小时", days, hours) else trGrouped("%lld天", days)
        if (hours > 0) return tr("%lld小时", hours)
        return tr("%lld分钟", minutes)
    }

    /** `to − from` 的秒数（可带小数，同 Swift `timeIntervalSince`）。 */
    internal fun seconds(from: Instant, to: Instant): Double =
        (to.epochSecond - from.epochSecond) + (to.nano - from.nano) / 1e9
}

/** 任务卡片的显示设置 key（Mac `TaskStatus.swift:73-86`），默认值同 Mac 的 `@AppStorage`。 */
object TaskDisplaySettings {
    /** 正向进度条（默认关）。 */
    const val FORWARD_PROGRESS_KEY = "cards.forwardProgress"
    const val FORWARD_PROGRESS_DEFAULT = false

    /** 剩余时间详细显示（默认开）。 */
    const val DETAILED_REMAINING_KEY = "cards.detailedRemaining"
    const val DETAILED_REMAINING_DEFAULT = true

    /** 任务页不显示已完成和已放弃的任务（只影响本机任务页，不改数据；默认关）。 */
    const val HIDE_FINISHED_KEY = "tasks.hideFinished"
    const val HIDE_FINISHED_DEFAULT = false

    /** 点按卡片打开详情（默认）还是直接打开编辑窗口。 */
    const val TAP_OPENS_DETAIL_KEY = "tasks.tapOpensDetail"
    const val TAP_OPENS_DETAIL_DEFAULT = true

    /** 延期选项：Core 允许 1～168 小时或 1～7 天。 */
    data class PostponeOption(private val titleKey: String, val amount: Int, val inHours: Boolean) {
        val title: String get() = tr(titleKey)
    }

    val postponeOptions: List<PostponeOption> = listOf(
        PostponeOption("1 小时", 1, true), PostponeOption("3 小时", 3, true), PostponeOption("1 天", 1, false),
        PostponeOption("2 天", 2, false), PostponeOption("3 天", 3, false), PostponeOption("1 周", 7, false),
    )
}
