package com.deadliner.windows.stores

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.theme.IndicatorStatus
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 卡片状态、进度、剩余时间文字与完成时机（Mac `TaskStatusTests.swift`、`CompletionTimingTests.swift`、
 * `TaskListFeatureTests.testDisplaySettings`；规格业务规则 §6～§8、§13）。
 */
class TaskStatusTest {
    private val now: Instant = Instant.ofEpochSecond(1_800_000_000)
    private val berlin: ZoneId = ZoneId.of("Europe/Berlin")
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun task(state: TaskState = TaskState.ACTIVE, start: Long? = null, due: Long?, created: Long = -86400L * 10) = TaskItem(
        id = "t", title = "t", note = "", startAt = start?.let { now.plusSeconds(it) }, dueAt = due?.let { now.plusSeconds(it) },
        state = state, isStarred = false, categoryId = null, subtaskDone = 0, subtaskTotal = 0,
        createdAt = now.plusSeconds(created), updatedAt = null,
    )

    private fun date(day: Int, hour: Int, minute: Int = 0): Instant = LocalDateTime.of(2026, 11, day, hour, minute).atZone(berlin).toInstant()

    private fun done(start: Instant? = null, due: Instant?, done: Instant?, state: TaskState = TaskState.COMPLETED) = TaskItem(
        id = "t", title = "示例", note = "", startAt = start, dueAt = due, state = state, isStarred = false, categoryId = null,
        subtaskDone = 0, subtaskTotal = 0, createdAt = date(1, 9), updatedAt = null, completedAt = done,
    )

    @Test
    fun indicatorStatus() {
        assertEquals(IndicatorStatus.UNDERGO, TaskStatus.indicator(task(due = null), now))
        assertEquals(IndicatorStatus.UNDERGO, TaskStatus.indicator(task(due = 86400L * 3), now))
        assertEquals(IndicatorStatus.NEAR, TaskStatus.indicator(task(due = 3600), now))
        assertEquals(IndicatorStatus.NEAR, TaskStatus.indicator(task(due = 86400), now), "正好 24 小时算即将到期")
        assertEquals(IndicatorStatus.UNDERGO, TaskStatus.indicator(task(due = 86401), now))
        assertEquals(IndicatorStatus.PASSED, TaskStatus.indicator(task(due = -60), now))
        assertEquals(IndicatorStatus.COMPLETED, TaskStatus.indicator(task(state = TaskState.COMPLETED, due = -60), now))
        assertEquals(IndicatorStatus.ABANDONED, TaskStatus.indicator(task(state = TaskState.ABANDONED, due = 60), now))
        assertEquals(IndicatorStatus.ABANDONED, TaskStatus.indicator(task(state = TaskState.ABANDONED_ARCHIVED, due = 60), now))
        assertEquals(IndicatorStatus.NOT_STARTED, TaskStatus.indicator(task(start = 3600, due = 7200), now))
        assertEquals(IndicatorStatus.UNDERGO, TaskStatus.indicator(task(start = -3600, due = 86400L * 3), now))
        assertEquals(IndicatorStatus.COMPLETED, TaskStatus.indicator(task(state = TaskState.COMPLETED, start = 3600, due = 7200), now))
    }

    @Test
    fun remainingProgressIsRemainingFraction() {
        assertEquals(0.5, TaskStatus.remainingProgress(task(due = 86400L * 10, created = -86400L * 10), now), 0.001)
        assertEquals(1.0, TaskStatus.remainingProgress(task(start = 3600, due = 7200), now))
        assertEquals(0.0, TaskStatus.remainingProgress(task(due = -1), now))
        assertEquals(0.0, TaskStatus.remainingProgress(task(due = 0), now), "到达截止的那一刻为 0")
        assertEquals(0.0, TaskStatus.remainingProgress(task(due = null), now))
        assertEquals(0.0, TaskStatus.remainingProgress(task(state = TaskState.COMPLETED, due = 3600), now))
        assertEquals(1.0, TaskStatus.remainingProgress(task(due = 3600, created = 7200), now), "截止不晚于起点时为满格")
    }

    @Test
    fun remainingText() {
        assertEquals("2天 5小时", TaskStatus.remainingText(task(due = 86400L * 2 + 3600 * 5), now))
        assertEquals("3小时", TaskStatus.remainingText(task(due = 3600L * 3), now))
        assertEquals("10分钟", TaskStatus.remainingText(task(due = 600), now))
        assertEquals("1分钟", TaskStatus.remainingText(task(due = 0), now), "到达截止的那一刻")
        assertEquals("2天", TaskStatus.remainingText(task(due = 86400L * 2 + 59 * 60), now), "分钟在有天时舍去")
        assertEquals("已逾期 1天", TaskStatus.remainingText(task(due = -86400), now))
        assertEquals("2小时后开始", TaskStatus.remainingText(task(start = 7200, due = 86400), now))
        assertEquals("已完成", TaskStatus.remainingText(task(state = TaskState.COMPLETED, due = 60), now))
        assertEquals("已放弃", TaskStatus.remainingText(task(state = TaskState.ABANDONED, due = 60), now))
        assertEquals("", TaskStatus.remainingText(task(due = null), now))
    }

    @Test
    fun displaySettings() {
        val t = task(due = 86400L * 2 + 3 * 3600, created = -86400L * 2)
        assertEquals("2天 3小时", TaskStatus.remainingText(t, now, detailed = true))
        assertEquals("2天", TaskStatus.remainingText(t, now, detailed = false))
        assertEquals("已逾期 2天", TaskStatus.remainingText(task(due = -(86400L * 2 + 3 * 3600)), now, detailed = false))
        assertEquals("3小时", TaskStatus.remainingText(task(due = 3 * 3600), now, detailed = false))
        val remaining = TaskStatus.displayedProgress(t, now, forward = false)
        assertEquals(1 - remaining, TaskStatus.displayedProgress(t, now, forward = true), 0.0001)
        // 逾期任务在正向模式下为满格，未开始为 0。
        assertEquals(1.0, TaskStatus.displayedProgress(task(due = -60), now, forward = true))
        assertEquals(0.0, TaskStatus.displayedProgress(task(start = 60, due = 120), now, forward = true))
    }

    @Test
    fun detailedOffUsesOnlyTheLargestUnitInEnglish() {
        Strings.language = AppLanguage.EN
        val t = task(due = 86400L * 2 + 3 * 3600)
        assertEquals("2d 3h", TaskStatus.remainingText(t, now, detailed = true))
        assertEquals("2d", TaskStatus.remainingText(t, now, detailed = false))
        val interval = 86400L * 2 + 3 * 3600
        assertEquals("Overdue by 2d", TaskStatus.remainingText(task(due = -interval), now, detailed = false))
        assertEquals("Starts in 2d", TaskStatus.remainingText(task(start = interval, due = null), now, detailed = false))
        Strings.language = AppLanguage.ZH_HANS
        assertEquals("2天后开始", TaskStatus.remainingText(task(start = interval, due = null), now, detailed = false))
    }

    @Test
    fun syncedTaskProgressWithOffsetDates() {
        val item = task(due = null).copy(
            startAt = CoreDates.parseLocal("2026-11-23T09:30:00+08:00")?.toInstant(),
            dueAt = CoreDates.parseLocal("2026-11-23T18:30:00+08:00")?.toInstant(),
        )
        val sample = CoreDates.parseInstant("2026-11-23T03:58:00Z")!!
        assertEquals(392.0 / 540, TaskStatus.displayedProgress(item, sample, forward = false), 0.000001)
        assertEquals(148.0 / 540, TaskStatus.displayedProgress(item, sample, forward = true), 0.000001)
    }

    @Test
    fun completionTimingsDoNotOverlap() {
        // 开始前完成：超前，即使也比截止早很多天，也不算提前。
        assertEquals(CompletionTiming.AHEAD, CompletionTiming.of(done(date(10, 9), date(14, 23, 59), date(9, 20)), berlin))
        // 开始后、比截止日早一天以上：提前。
        assertEquals(CompletionTiming.EARLY, CompletionTiming.of(done(date(8, 9), date(14, 23, 59), date(12, 10)), berlin))
        // 截止当天、截止前：按时（不算提前）。
        assertEquals(CompletionTiming.ON_TIME, CompletionTiming.of(done(due = date(14, 23, 59), done = date(14, 8)), berlin))
        // 截止后：逾期。
        assertEquals(CompletionTiming.LATE, CompletionTiming.of(done(due = date(14, 12), done = date(14, 13)), berlin))
        // 没有截止时间：只能是超前，否则没有完成时机。
        assertEquals(CompletionTiming.AHEAD, CompletionTiming.of(done(date(10, 9), null, date(9, 9)), berlin))
        assertNull(CompletionTiming.of(done(due = null, done = date(9, 9)), berlin))
        // 未完成或没有完成时间（例如完成后又取消）不算。
        assertNull(CompletionTiming.of(done(due = date(14, 12), done = null), berlin))
        assertNull(CompletionTiming.of(done(due = date(14, 12), done = date(9, 9), state = TaskState.ACTIVE), berlin))
        // 归档后仍按完成时间计算。
        assertEquals(CompletionTiming.EARLY, CompletionTiming.of(done(due = date(14, 12), done = date(9, 9), state = TaskState.ARCHIVED), berlin))
    }

    @Test
    fun daysBeforeDueUseLocalDates() {
        // 13 日 23:00 完成、14 日 08:00 截止：只差 9 小时，但按日期早一天。
        val t = done(due = date(14, 8), done = date(13, 23))
        assertEquals(CompletionTiming.EARLY, CompletionTiming.of(t, berlin))
        assertEquals(1, CompletionTiming.daysBeforeDue(t, berlin))
        // 换到 UTC+9，两个时刻落在同一天：按时。
        assertEquals(CompletionTiming.ON_TIME, CompletionTiming.of(t, ZoneId.of("Asia/Tokyo")))
    }

    @Test
    fun countsOnlyCompletionsInRange() {
        val tasks = listOf(
            done(date(10, 9), date(14, 12), date(9, 9)),        // 超前，范围内
            done(due = date(14, 12), done = date(12, 9)),        // 提前，范围内
            done(due = date(14, 12), done = date(15, 9)),        // 逾期，范围外
            done(due = null, done = date(9, 9)),                 // 没有完成时机
        )
        assertEquals(mapOf(CompletionTiming.AHEAD to 1, CompletionTiming.EARLY to 1), CompletionTiming.counts(tasks, date(1, 0), date(15, 0), berlin))
    }

    @Test
    fun cardStatusAndText() {
        val now = date(9, 21)
        val ahead = done(date(10, 9), date(14, 12), date(9, 20))
        assertEquals(IndicatorStatus.COMPLETED_AHEAD, TaskStatus.indicator(ahead, now, berlin))
        assertEquals("超前完成", TaskStatus.remainingText(ahead, now, zone = berlin))
        val early = done(due = date(12, 12), done = date(9, 20))
        assertEquals(IndicatorStatus.COMPLETED_EARLY, TaskStatus.indicator(early, now, berlin))
        assertEquals("提前 3 天完成", TaskStatus.remainingText(early, now, zone = berlin))
        // 按时、逾期完成仍是「已完成」的卡片颜色。
        val late = done(due = date(9, 12), done = date(9, 20))
        assertEquals(IndicatorStatus.COMPLETED, TaskStatus.indicator(late, now, berlin))
        assertEquals("逾期完成", TaskStatus.remainingText(late, now, zone = berlin))
        assertEquals("已完成", TaskStatus.remainingText(done(due = date(9, 23), done = date(9, 20)), now, zone = berlin))
        assertEquals(IndicatorStatus.PASSED, CompletionTiming.LATE.status, "图表里逾期完成用「已逾期」色")
        assertEquals("逾期完成", CompletionTiming.LATE.title)
    }

    @Test
    fun cardSweepKeys() {
        var sweep = CardSweep()
        assertEquals("0-0", sweep.key("a"))
        sweep = sweep.editing("a")
        assertEquals("0-1", sweep.key("a"))
        assertEquals("0-0", sweep.key("b"))
        sweep = sweep.nextGeneration()
        assertEquals("1-0", sweep.key("b"))
    }
}
