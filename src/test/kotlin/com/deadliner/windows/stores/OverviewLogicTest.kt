package com.deadliner.windows.stores

import com.deadliner.domain.statistics.FocusCategoryStatistic
import com.deadliner.domain.statistics.FocusDurationPoint
import com.deadliner.domain.statistics.FocusStatisticsDateRange
import com.deadliner.domain.statistics.FocusStatisticsQuery
import com.deadliner.domain.statistics.FocusStatisticsSnapshot
import com.deadliner.domain.statistics.FocusStatisticsSummary
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Grouped
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.SwiftNumbers
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.i18n.swiftOneDecimal
import com.deadliner.windows.i18n.swiftRound
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.safeFileName
import org.junit.Rule
import java.time.LocalDate
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 概览的纯函数（Mac `OverviewTests.swift` 的 comparison / 设置迁移 / 热力图 / 数字格式、`OverviewMonthTests.testMonthlyHoverLines`，
 * 以及 05 笔记 §10.4 的取整、千分位与 metrics 模板）。
 */
class OverviewLogicTest {
    @get:Rule
    val formats = PinnedSystemFormats()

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

    @Test
    fun samePeriodComparisonHandlesShortMonthsAndZeroBaseline() {
        assertEquals("较上月同期持平", OverviewPeriod.comparison(listOf(2, 3, 100), listOf(1, 4, 0), 2))
        assertEquals("较上月同期新增 3 项", OverviewPeriod.comparison(listOf(3), listOf(0), 31))
        assertEquals("较上月同期增长 100.0%", OverviewPeriod.comparison(listOf(1, 1), listOf(1), 31))
        assertEquals("较上月同期减少 100.0%", OverviewPeriod.comparison(emptyList(), listOf(2), 1))
        assertEquals("较上月同期新增 1,200 项", OverviewPeriod.comparison(listOf(1200), emptyList(), 1))
        Strings.language = AppLanguage.EN
        assertEquals("Increase 100.0% vs. the same period last month", OverviewPeriod.comparison(listOf(1, 1), listOf(1), 31))
    }

    @Test
    fun oldChineseOverviewSettingsMigrateToStableIdentifiers() {
        val settings = SettingsStore(TestDirs.newTempDir("overview-migration").resolve(SettingsStore.FILE_NAME))
        settings.putString(OverviewStorage.TAB_KEY, "趋势分析")
        settings.putString(OverviewStorage.TASK_ORDER_KEY, "历史统计,今日概况")
        settings.putString(OverviewStorage.TREND_ORDER_KEY, "专注时长,每日完成,已删除的卡片")
        OverviewStorage.migrate(settings)
        assertEquals(OverviewTab.TRENDS.rawValue, settings.string(OverviewStorage.TAB_KEY))
        assertEquals(OverviewTab.TRENDS, OverviewStorage.tab(settings))
        assertEquals(
            listOf(OverviewTaskCard.HISTORY, OverviewTaskCard.TODAY, OverviewTaskCard.TIME_OF_DAY),
            OverviewStorage.taskOrder(settings.string(OverviewStorage.TASK_ORDER_KEY) ?: ""),
        )
        assertEquals(
            listOf(OverviewTrendCard.FOCUS, OverviewTrendCard.DAILY, OverviewTrendCard.ANNUAL, OverviewTrendCard.MONTHLY, OverviewTrendCard.WEEKLY),
            OverviewStorage.trendOrder(settings.string(OverviewStorage.TREND_ORDER_KEY) ?: ""),
        )
        val revision = settings.revision.value
        OverviewStorage.migrate(settings)
        assertEquals(OverviewTab.TRENDS.rawValue, settings.string(OverviewStorage.TAB_KEY))
        assertEquals(revision, settings.revision.value, "已经是新标识时不再写入")
        assertEquals(OverviewTaskCard.entries, OverviewStorage.taskOrder(""))
        assertEquals("history,today,timeOfDay", OverviewStorage.raw(OverviewStorage.taskOrder("history,history,,today")))
        assertEquals(
            listOf(OverviewTrendCard.WEEKLY, OverviewTrendCard.ANNUAL, OverviewTrendCard.DAILY, OverviewTrendCard.MONTHLY, OverviewTrendCard.FOCUS),
            OverviewStorage.pinned(OverviewTrendCard.entries, OverviewTrendCard.WEEKLY),
        )
        settings.putString(OverviewStorage.TAB_KEY, "unknown")
        assertEquals(OverviewTab.DASHBOARD, OverviewStorage.tab(settings))
    }

    @Test
    fun heatmapWeeksStartOnMonday() {
        val days = listOf("2026-10-28", "2026-10-29", "2026-10-30", "2026-10-31", "2026-11-01", "2026-11-02").map { DayCount(it, 1) }
        val weeks = OverviewChartData.weeks(days)
        assertEquals(2, weeks.size)
        assertNull(weeks[0][0])
        assertNull(weeks[0][1])
        assertEquals("2026-10-28", weeks[0][2]?.date)
        assertEquals("2026-11-01", weeks[0][6]?.date)
        assertEquals("2026-11-02", weeks[1][0]?.date)
        weeks.forEach { assertEquals(7, it.size) }
        assertEquals("11月", OverviewChartData.monthLabel(weeks, 0), "这一列有 1 号时取 1 号的月份")
        assertEquals("", OverviewChartData.monthLabel(weeks, 1))
        assertEquals(emptyList(), OverviewChartData.weeks(emptyList()))
    }

    @Test
    fun metricFormatting() {
        assertEquals("67%", OverviewFormats.percent(66.6))
        assertEquals("+10%", OverviewFormats.pointDelta(10.0))
        assertNull(OverviewFormats.pointDelta(0.1))
        assertEquals("45 分钟", OverviewFormats.minutes(45))
        assertEquals("1.5 小时", OverviewFormats.minutes(90))
        assertEquals("2.0 天", OverviewFormats.minutes(2880))
        // 05 笔记 §10.4：.5 远离 0，一位小数取半到偶。
        assertEquals("3%", OverviewFormats.percent(2.5))
        assertEquals("1%", OverviewFormats.percent(0.5))
        assertEquals("-3%", OverviewFormats.pointDelta(-2.5))
        assertNull(OverviewFormats.pointDelta(-0.4))
        assertEquals("+1%", OverviewFormats.pointDelta(0.5))
        assertEquals("1.2 小时", OverviewFormats.minutes(75))
        assertEquals("25%", OverviewFormats.timingPercent(1, 4))
        assertEquals("–", OverviewFormats.timingPercent(0, 0))
        assertEquals("1,005 项", OverviewFormats.items(1005))
        assertEquals("2h", OverviewFormats.focusCompact(7200))
        assertEquals("1h20", OverviewFormats.focusCompact(4800))
        assertEquals("45m", OverviewFormats.focusCompact(2700))
        assertEquals("1小时30分", OverviewFormats.focusDuration(5400))
        assertEquals("25分钟", OverviewFormats.focusDuration(1500))
        assertEquals("40秒", OverviewFormats.focusDuration(40))
    }

    @Test
    fun swiftNumbersMatchSwift() {
        assertEquals(0, swiftRound(0.49999999999999994))
        assertEquals(-3, swiftRound(-2.5))
        assertEquals(3, swiftRound(2.5))
        assertEquals("1.2", swiftOneDecimal(1.25))
        assertEquals("0.1", swiftOneDecimal(0.15))
        assertEquals("19.8", swiftOneDecimal(238.0 / 12))
        assertEquals("75.0", SwiftNumbers.description(75.0))
        assertEquals("81.25", SwiftNumbers.description(81.25))
        assertEquals("100.0", SwiftNumbers.description(100.0))
        assertEquals("0.0005", SwiftNumbers.description(0.0005))
        assertEquals("10000000.0", SwiftNumbers.description(1e7))
        assertEquals("1e-05", SwiftNumbers.description(1e-5))
        assertEquals("1.5e+16", SwiftNumbers.description(1.5e16))
    }

    @Test
    fun groupingFollowsTheSystemRegion() {
        assertEquals("1,005", groupedString(1005))
        assertEquals("共 1,005 天", tr("共 %lld 天", Grouped(1005)))
        assertEquals("共 1005 天", tr("共 %lld 天", 1005), "String(format:) 不分组")
        assertEquals("较上月同期 增加 1,005 项", tr("较上月同期 %@ %lld 项", "增加", Grouped(1005)), "带序号的占位符")
        val saved = TimeFormats.systemFormatLocale
        try {
            TimeFormats.systemFormatLocale = { Locale.GERMANY }
            assertEquals("共 1.005 天", tr("共 %lld 天", Grouped(1005)))
        } finally {
            TimeFormats.systemFormatLocale = saved
        }
    }

    @Test
    fun monthlyHoverLines() {
        val month = MonthCount("2026-10-01", total = 12, completed = 9, overdueCompleted = 2)
        assertEquals(5, OverviewChartData.monthlyHover(month, mapOf(CompletionTiming.AHEAD to 1, CompletionTiming.EARLY to 3)).size)
        val day = DayCount("2026-10-05", 3, 0)
        assertEquals(1, OverviewChartData.heatmapHover(day, 0).lines.size)
        assertEquals(2, OverviewChartData.heatmapHover(day, 1800).lines.size)
        assertEquals(listOf("完成 3 项", "专注 30分钟"), OverviewChartData.heatmapHover(day, 1800).lines)
    }

    @Test
    fun metricsTemplateIsFixedChinese() {
        Strings.language = AppLanguage.EN
        val review = MonthReview(totalTasks = 4, completedTasks = 3, completionRate = 75.0, overdueTasks = 1, averageCompletionMinutes = 42)
        assertEquals("任务总数：4\n已完成：3\n完成率：75.0%\n逾期（含放弃）：1\n平均完成用时：42 分钟", MonthlyInsightStore.metrics(review))
        assertEquals(
            "任务总数：1200\n已完成：975\n完成率：81.25%\n逾期（含放弃）：0\n平均完成用时：无数据",
            MonthlyInsightStore.metrics(MonthReview(totalTasks = 1200, completedTasks = 975, completionRate = 81.25)),
        )
        assertEquals("完成率：100.0%", MonthlyInsightStore.metrics(review.copy(completionRate = 100.0)).lines()[2])
    }

    @Test
    fun windowsFileNamesAreCleaned() {
        assertEquals("a-b-c-d-e-f-g-h-i", safeFileName("a\\b/c:d*e?f\"g<h>i"))
        assertEquals("tab-x", safeFileName("tab\tx"))
        assertEquals("name", safeFileName("name. . "))
        assertEquals("CON_", safeFileName("CON"))
        assertEquals("lpt9_", safeFileName("lpt9"))
        assertEquals("CONSOLE", safeFileName("CONSOLE"))
    }

    @Test
    fun reviewPosterContent() {
        val days = (1..31).map { DayCount("2026-10-%02d".format(it), if (it == 5) 3 else 0) }
        val review = MonthReview(
            monthStart = "2026-10-01", daily = days, totalTasks = 12, completedTasks = 9, completionRate = 75.0, overdueTasks = 2,
            mostActivePeriod = DayPeriod.EVENING, averageCompletionMinutes = 90,
        )
        val poster = ReviewPosterData.from(review, MonthlyInsight("2026-10-01", "示例总结", listOf("专注", "复盘")))
        assertEquals("2026 年 10 月", poster.title)
        assertEquals("示例总结", poster.summary)
        assertEquals("专注 · 复盘", poster.keywords)
        assertEquals(listOf("12", "9", "75%"), poster.metrics[0].map { it.second })
        assertEquals(listOf("2", "晚上", "1.5 小时"), poster.metrics[1].map { it.second })
        assertEquals(5, poster.weeks.size) // 10 月 1 日是周四
        assertNull(ReviewPosterData.from(review, MonthlyInsight("2026-09-01", "别的月", emptyList())).summary)
        assertEquals("上月", ReviewPosterData.from(MonthReview(), null).title)
        assertEquals(0.0, ReviewPosterData.cellOpacity(null))
        assertEquals(0.08, ReviewPosterData.cellOpacity(DayCount("2026-10-01", 0)))
        assertEquals(0.5, ReviewPosterData.cellOpacity(DayCount("2026-10-01", 3)), 1e-9)
        assertEquals(0.75, ReviewPosterData.cellOpacity(DayCount("2026-10-01", 12)))
        assertEquals("5", ReviewPosterData.dayLabel(DayCount("2026-10-05", 3)))
        assertEquals(" ", ReviewPosterData.dayLabel(null))
    }

    // region 审查修复

    /** 英文输出（Mac 用 en 运行的结果；数字分组按系统地区 en_US）。 */
    @Test
    fun englishOutputs() {
        Strings.language = AppLanguage.EN
        assertEquals("1,000h", OverviewFormats.focusDuration(3_600_000))
        assertEquals("1h 30m", OverviewFormats.focusDuration(5400))
        assertEquals("Tue, Dec 8\nCompleted 1,234 tasks\nFocus 0 min", OverviewDates.dayTooltip(DayCount("2026-12-08", 1234), 0))
        assertEquals("Increase 100.0% vs. the same period last month", OverviewPeriod.comparison(listOf(1, 1), listOf(1), 31))
        assertEquals("3,000 more than the same period last month", OverviewPeriod.comparison(listOf(3000), emptyList(), 1))
        assertEquals("Dec 1, 2025 – Jan 31, 2026", StatsShareData.span(LocalDate.of(2025, 12, 1), LocalDate.of(2026, 1, 31)))
        assertEquals("Deadliner-Review-Last month.png", StatsShareExport.reviewFileName(null))
        assertEquals("1.2 hours", OverviewFormats.minutes(75))
        assertEquals("1.0 days", OverviewFormats.minutes(1500))
        assertEquals("45 min", OverviewFormats.minutes(45))
        assertEquals("Nov", OverviewWorkbenchModel.monthPhrase(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 8)))
    }

    /** 专注时长 ≥ 1000 小时带千分位（Mac `String(localized: "\\(minutes / 60)小时")`，FocusView.swift:248-252；04 的副本不分组，合并时注意）。 */
    @Test
    fun focusDurationGroupsLargeHours() {
        assertEquals("1,000小时", OverviewFormats.focusDuration(3_600_000))
        assertEquals("1,000小时1分", OverviewFormats.focusDuration(3_600_060))
        assertEquals("999小时", OverviewFormats.focusDuration(3_596_400))
    }

    /** 规格 C.17：超前、提前截到已完成数以内，三段都不为负（OverviewStatCards.swift:74-75、OverviewCharts.swift:383-386）。 */
    @Test
    fun timingSplitIsClampedToCompleted() {
        val ahead = CompletionTiming.AHEAD
        val early = CompletionTiming.EARLY
        assertEquals(OverviewChartData.TimingSplit(plain = 0, early = 0, ahead = 2), OverviewChartData.split(2, mapOf(ahead to 3, early to 1)))
        assertEquals(OverviewChartData.TimingSplit(plain = 3, early = 1, ahead = 1), OverviewChartData.split(5, mapOf(ahead to 1, early to 1)))
        assertEquals(OverviewChartData.TimingSplit(plain = 0, early = 3, ahead = 0), OverviewChartData.split(3, mapOf(early to 5, CompletionTiming.ON_TIME to 9)))
        assertEquals(OverviewChartData.TimingSplit(plain = 4, early = 0, ahead = 0), OverviewChartData.split(4, null))
        assertEquals(OverviewChartData.TimingSplit(0, 0, 0), OverviewChartData.split(0, mapOf(ahead to 2)))
        assertTrue(OverviewChartData.split(2, mapOf(ahead to 3)).splits)
        assertFalse(OverviewChartData.split(4, null).splits)
    }

    /** data05 §10.4：两个没有标题的分类各显示一行「未分类」，不合并（OverviewStore.swift:237-251）。 */
    @Test
    fun untitledFocusCategoriesAreNotMerged() {
        val snapshot = FocusStatisticsSnapshot(
            query = FocusStatisticsQuery(FocusStatisticsDateRange("2026-12-01", "2027-01-01"), null, null, null, null),
            timeZoneId = "GMT+01:00",
            summary = FocusStatisticsSummary(totalDurationSeconds = 4200, sessionCount = 4, activeDayCount = 2),
            daily = listOf(FocusDurationPoint("2026-12-02", "2026-12-03", 1200), FocusDurationPoint("2026-12-02", "2026-12-03", 600), FocusDurationPoint("2026-12-05", "2026-12-06", 2400)),
            categories = listOf(
                FocusCategoryStatistic("c1", null, 1500, 1),
                FocusCategoryStatistic("c2", "课程", 2400, 2),
                FocusCategoryStatistic("c3", null, 300, 1),
                FocusCategoryStatistic("c4", "空", 0, 0),
            ),
        )
        val range = FocusRange.from(snapshot)
        assertEquals(listOf("课程" to 2400L, "未分类" to 1500L, "未分类" to 300L), range.categories.map { it.title to it.seconds })
        assertEquals(3, range.shownCategories.size)
        assertEquals(4200, range.totalSeconds)
        assertEquals(mapOf("2026-12-02" to 1800L, "2026-12-05" to 2400L), range.dailyMap)
    }

    // endregion
}
