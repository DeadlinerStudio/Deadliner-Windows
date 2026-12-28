package com.deadliner.windows.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 概览的「现在」（审查修复）。Mac 的概览统计、上月复盘与月度洞察都用同一个 `Date()`（OverviewStore.swift:367、
 * MonthlyInsightStore.swift:39）；Windows 的 `AppModel` 把同一个时钟交给 `OverviewStore`、`MonthlyInsightStore.currentMonth`
 * 和 05 UI 的 `OverviewWorkbenchModel`，三处的「今天」「上个月」「本月进行中」不会互相矛盾。
 */
object OverviewClock {
    /**
     * 从 `AppModel` 可注入的 `currentDate` 推出时钟：日期取 [currentDate]，时刻取墙上时钟。
     * - 日期就是今天（正式运行）：直接返回现在；
     * - 刚好跨过午夜（先读的墙上时钟还是昨天，[currentDate] 已是今天）：再读一次墙上时钟，日期对上就用它；
     * - 否则是测试注入的日期：那一天的「现在的时刻」（系统时区）。
     * 截图要固定到具体时刻时，给 `AppModel` 传 `overviewNow`，不走这里。
     */
    fun derived(currentDate: () -> LocalDate, wall: () -> ZonedDateTime = ZonedDateTime::now): () -> Instant = {
        val now = wall()
        val date = currentDate()
        when {
            date == now.toLocalDate() -> now.toInstant()
            else -> {
                val again = wall()
                if (date == again.toLocalDate()) again.toInstant() else date.atTime(now.toLocalTime()).atZone(now.zone).toInstant()
            }
        }
    }
}
