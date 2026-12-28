package com.deadliner.windows.stores

import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.IndicatorStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 完成时机（Mac `Features/Tasks/CompletionTiming.swift`）：只在本机由开始、截止和完成时间推算，不写回数据。
 * 完成时间是勾选完成的那一刻（Core 的 `completedAt`）；取消完成后清空，归档后保留。四种互不重叠：
 * - 超前完成：开始时间还没到就完成；
 * - 提前完成：开始后完成，且比截止日早至少一天（按本地日期）；
 * - 按时完成：截止当天、截止时间之前完成；
 * - 逾期完成：截止时间之后才完成。
 * 没有截止时间、也不是超前完成的任务没有完成时机。
 */
enum class CompletionTiming(val rawValue: String, private val titleKey: String) {
    AHEAD("ahead", "超前完成"),
    EARLY("early", "提前完成"),
    ON_TIME("onTime", "按时完成"),
    LATE("late", "逾期完成");

    val title: String get() = tr(titleKey)

    /** 图表使用的状态色（超前、提前可以在设置中自定义颜色）。卡片用 [IndicatorStatus.completedVariant]。 */
    val status: IndicatorStatus
        get() = when (this) {
            AHEAD -> IndicatorStatus.COMPLETED_AHEAD
            EARLY -> IndicatorStatus.COMPLETED_EARLY
            ON_TIME -> IndicatorStatus.COMPLETED
            LATE -> IndicatorStatus.PASSED
        }

    companion object {
        /** 已完成（含归档）且有完成时间的任务的完成时机；其他为 null（CompletionTiming.swift:45-51）。 */
        fun of(task: TaskItem, zone: ZoneId = ZoneId.systemDefault()): CompletionTiming? {
            if (!task.isCompleted) return null
            val done = task.completedAt ?: return null
            val start = task.startAt
            if (start != null && done < start) return AHEAD
            val due = task.dueAt ?: return null
            if (done > due) return LATE
            return if (localDate(done, zone) < localDate(due, zone)) EARLY else ON_TIME
        }

        /** 完成日比截止日早几天（两个本地日历日之差）；没有完成或截止时间时为 null。 */
        fun daysBeforeDue(task: TaskItem, zone: ZoneId = ZoneId.systemDefault()): Int? {
            val done = task.completedAt ?: return null
            val due = task.dueAt ?: return null
            return ChronoUnit.DAYS.between(localDate(done, zone), localDate(due, zone)).toInt()
        }

        /** 每种完成时机的数量（只统计完成时间在 `[start, end)` 内的任务）。 */
        fun counts(tasks: List<TaskItem>, start: Instant, end: Instant, zone: ZoneId = ZoneId.systemDefault()): Map<CompletionTiming, Int> {
            val result = LinkedHashMap<CompletionTiming, Int>()
            for (task in tasks) {
                val done = task.completedAt ?: continue
                if (done < start || done >= end) continue
                val timing = of(task, zone) ?: continue
                result[timing] = (result[timing] ?: 0) + 1
            }
            return result
        }

        private fun localDate(at: Instant, zone: ZoneId): LocalDate = LocalDate.ofInstant(at, zone)
    }
}

/** 已完成卡片的状态：超前、提前完成用各自的颜色，按时、逾期完成仍是「已完成」。 */
val IndicatorStatus.completedVariant: IndicatorStatus
    get() = if (this == IndicatorStatus.COMPLETED_AHEAD || this == IndicatorStatus.COMPLETED_EARLY) this else IndicatorStatus.COMPLETED
