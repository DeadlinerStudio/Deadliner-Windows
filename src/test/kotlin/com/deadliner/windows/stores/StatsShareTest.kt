package com.deadliner.windows.stores

import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import org.junit.Rule
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 任务统计分享卡片的数据（Mac `Tests/CoreTests/StatsShareTests.swift:8-200` 的数据部分；渲染测试归 05 UI）。
 * 固定数据与 Mac 相同：今天 2026-12-07。
 */
class StatsShareTest {
    @get:Rule
    val formats = PinnedSystemFormats()

    private var previousLanguage = Strings.language
    private val now = LocalDate.of(2026, 12, 7)

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun date(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)

    private fun days(start: LocalDate, end: LocalDate, count: (Int) -> Int): List<DayCount> {
        val result = mutableListOf<DayCount>()
        var day = start
        var index = 0
        while (day <= end) {
            result += DayCount(OverviewPeriod.key(day), count(index))
            day = day.plusDays(1)
            index++
        }
        return result
    }

    private fun review(daily: List<DayCount>) = MonthReview(
        daily = daily, totalTasks = 48, completedTasks = 39, completionRate = 81.25, overdueTasks = 3,
        mostActivePeriod = DayPeriod.EVENING, averageCompletionMinutes = 1500, previousTotalTasks = 40,
        previousCompletedTasks = 29, previousCompletionRate = 72.5, previousOverdueTasks = 5,
    )

    private val periods = listOf(
        PeriodCount(DayPeriod.OVERNIGHT, 2), PeriodCount(DayPeriod.MORNING, 11),
        PeriodCount(DayPeriod.AFTERNOON, 9), PeriodCount(DayPeriod.EVENING, 17),
    )
    private val timing = mapOf(CompletionTiming.AHEAD to 4, CompletionTiming.EARLY to 12, CompletionTiming.ON_TIME to 18, CompletionTiming.LATE to 5)
    private val distribution = HistoryCounts(completed = 39, pending = 9, abandoned = 2, overdue = 3)

    private val courses = listOf(
        "高等数学" to 620, "线性代数" to 480, "大学物理" to 455, "程序设计" to 390, "数据结构" to 300,
        "大学英语" to 240, "概率论" to 180, "思想政治" to 95, "体育" to 40,
    )

    private fun focus(categories: List<Pair<String, Int>> = courses): FocusRange {
        val items = categories.map { FocusCategory(it.first, it.second * 60L) }
        return FocusRange(totalSeconds = items.sumOf { it.seconds }, sessions = 64, activeDays = 21, categories = items)
    }

    private fun month(focus: FocusRange? = null): StatsShareData {
        val pattern = listOf(0, 2, 1, 3, 0, 4, 2, 1, 0, 5, 3, 2, 1, 0, 2, 6, 3, 1, 2, 0, 1, 2, 3, 4, 0, 1, 2, 2, 3, 1)
        return StatsShareData.range(
            OverviewScope.SELECTED_MONTH, date(2026, 11, 1), date(2026, 11, 30),
            review(days(date(2026, 11, 1), date(2026, 11, 30)) { pattern[it] }), distribution, periods, timing, focus ?: focus(), now,
        )
    }

    private fun year() = StatsShareData.range(
        OverviewScope.THIS_YEAR, date(2026, 1, 1), date(2026, 12, 31),
        review(days(date(2026, 1, 1), date(2026, 12, 31)) { (it * 7 % 11) % 5 }), distribution, periods, timing,
        focus(listOf("工作" to 3200, "学习" to 2100, "阅读" to 900, "运动" to 400)), now,
    )

    private fun long() = StatsShareData.range(
        OverviewScope.CUSTOM, date(2024, 3, 1), date(2026, 11, 30),
        review(days(date(2024, 3, 1), date(2026, 11, 30)) { (it * 5 % 13) % 4 }), distribution, periods, timing, null, now,
    )

    private fun allTime(): StatsShareData {
        val counts = listOf(12, 18, 9, 22, 30, 25, 14, 19, 27, 33, 21, 8)
        val months = counts.mapIndexed { index, count ->
            MonthCount(OverviewPeriod.key(date(2026, 12, 1).plusMonths(index - 11L)), count + 4, count, 1)
        }
        return StatsShareData.allTime(HistoryCounts(completed = 412, pending = 23, abandoned = 17, overdue = 6), periods, months, timing, now)
    }

    @Test
    fun rangeTitlesAndSpansFollowTheScope() {
        assertEquals("2026年11月", StatsShareData.title(OverviewScope.SELECTED_MONTH, date(2026, 11, 1), date(2026, 11, 30), now))
        assertEquals("2026年", StatsShareData.title(OverviewScope.THIS_YEAR, date(2026, 1, 1), date(2026, 12, 7), now))
        assertEquals("近 30 天", StatsShareData.title(OverviewScope.LAST_30_DAYS, date(2026, 11, 8), date(2026, 12, 7), now))
        assertEquals("5月1日 – 6月2日", StatsShareData.title(OverviewScope.CUSTOM, date(2026, 5, 1), date(2026, 6, 2), now))
        assertEquals("2025年12月20日 – 2026年1月3日", StatsShareData.title(OverviewScope.CUSTOM, date(2025, 12, 20), date(2026, 1, 3), now))
        assertEquals("2026年11月1日 – 11月30日", StatsShareData.span(date(2026, 11, 1), date(2026, 11, 30)))
        assertEquals("2025年12月1日 – 2026年1月31日", StatsShareData.span(date(2025, 12, 1), date(2026, 1, 31)))
        assertEquals("2026年11月1日 – 11月30日", month().span)
        assertEquals("截至 2026年12月7日", allTime().span)
        assertEquals("生成于 2026年12月7日", month().generated)
    }

    @Test
    fun englishTitlesUseTheEnglishTemplates() {
        Strings.language = AppLanguage.EN
        assertEquals("Last 30 days", StatsShareData.title(OverviewScope.LAST_30_DAYS, date(2026, 11, 8), date(2026, 12, 7), now))
        assertEquals("1,005 days", long().span)
    }

    @Test
    fun derivedNumbersOnlyCountDaysUpToToday() {
        val data = month()
        assertEquals(57, data.completed)
        assertEquals(24, data.activeDays)
        assertEquals(5, data.longestStreak)
        assertEquals(6, data.bestDay?.completed)
        assertEquals("2026-11-16", data.bestDay?.date)
        assertEquals(57.0 / 30, data.dailyAverage, 1e-9)
        assertEquals("+9%", data.completionRateDelta)
        assertEquals("-2", data.overdueDelta)
        assertEquals("较前一时段", data.comparisonLabel)
        assertEquals(6, data.pending)

        val year = year()
        assertEquals("2026-12-07", year.elapsedDays.last().date)
        assertEquals(year.elapsedDays.sumOf { it.completed }, year.completed)

        val all = allTime()
        assertEquals(412.0 / 452.0 * 100, all.completionRate, 1e-9)
        assertEquals(33, all.bestMonth?.completed)
        assertEquals(238.0 / 12, all.monthlyAverage, 1e-9)
        assertNull(all.comparisonLabel)
        assertEquals(DayPeriod.EVENING, all.mostActivePeriod)
        assertTrue(all.focusSlices.isEmpty())
    }

    @Test
    fun comparisonNeedsPreviousTasksAndLast30DaysHasItsOwnLabel() {
        val empty = StatsShareData.range(
            OverviewScope.LAST_30_DAYS, date(2026, 11, 8), date(2026, 12, 7),
            MonthReview(daily = days(date(2026, 11, 8), date(2026, 12, 7)) { 1 }, totalTasks = 5, completionRate = 81.0),
            distribution, periods, timing, null, now,
        )
        assertEquals("较前 30 天", empty.comparisonLabel)
        assertNull(empty.previousCompletionRate, "前一时段没有任务时不比较完成率")
        assertNull(empty.completionRateDelta)
        assertNull(empty.overdueDelta, "逾期 0 → 0 没有变化")
    }

    @Test
    fun activityShapeFollowsTheLengthOfTheRange() {
        assertEquals(StatsShareData.ActivityShape.CALENDAR, month().activityShape)
        assertEquals(StatsShareData.ActivityShape.MONTH_ROWS, year().activityShape)
        assertEquals(StatsShareData.ActivityShape.MONTH_BARS, allTime().activityShape)
        assertEquals(StatsShareData.ActivityShape.YEAR_ROWS, long().activityShape)
        assertEquals("共 1,005 天", long().span)
        assertFalse(month().weekly)
        assertTrue(year().weekly)
        assertEquals(0.0, StatsShareData.level(0, 8))
        assertEquals(0.25, StatsShareData.level(1, 8))
        assertEquals(0.5, StatsShareData.level(3, 8))
        assertEquals(1.0, StatsShareData.level(8, 8))
    }

    @Test
    fun focusCategoriesShowUpToTwelve() {
        val slices = month().focusSlices
        assertEquals(courses.map { it.first }, slices.map { it.title })
        assertFalse(slices.any { it.isOther })

        val many = (1..15).map { "分类$it" to 100 - it }
        val shown = focus(many).shownCategories
        assertEquals(FocusRange.CATEGORY_LIMIT, shown.size)
        assertEquals(many.take(11).map { it.first }, shown.take(11).map { it.title })
        assertEquals("其他", shown.last().title)
        assertTrue(shown.last().isOther)
        assertEquals(many.drop(11).sumOf { it.second * 60L }, shown.last().seconds)
        assertEquals(many.sumOf { it.second * 60L }, shown.sumOf { it.seconds })

        val named = month(focus(listOf("其他" to 50) + many)).focusSlices
        assertEquals(named.size, named.map { it.id }.toSet().size)

        val ranges = StatsShareData.donutRanges(slices)
        assertEquals(0.0, ranges.first().start)
        assertEquals(1.0, ranges.last().endInclusive, 1e-9)
        assertTrue(StatsShareData.donutRanges(emptyList()).isEmpty())
    }

    @Test
    fun metricsFollowSelectionAvailabilityAndCapacity() {
        val picked = StatsShareOptions(
            listOf(StatsShareItem.FOCUS_TIME, StatsShareItem.TOTAL, StatsShareItem.BEST_MONTH, StatsShareItem.OVERDUE, StatsShareItem.ACTIVE_DAYS),
        )
        assertEquals(
            listOf(StatsShareItem.TOTAL, StatsShareItem.OVERDUE, StatsShareItem.ACTIVE_DAYS),
            StatsShareMetric.metrics(month(), StatsShareLayout.SUMMARY, picked).map { it.item },
        )
        assertEquals(
            listOf(StatsShareItem.TOTAL, StatsShareItem.OVERDUE, StatsShareItem.ACTIVE_DAYS, StatsShareItem.FOCUS_TIME),
            StatsShareMetric.metrics(month(), StatsShareLayout.REPORT, picked).map { it.item },
        )
        assertEquals(
            listOf(StatsShareItem.TOTAL, StatsShareItem.OVERDUE, StatsShareItem.BEST_MONTH),
            StatsShareMetric.metrics(allTime(), StatsShareLayout.ACTIVITY, picked).map { it.item },
        )

        val rate = StatsShareOptions(listOf(StatsShareItem.COMPLETION_RATE, StatsShareItem.OVERDUE, StatsShareItem.BEST_DAY))
        val metrics = StatsShareMetric.metrics(month(), StatsShareLayout.SUMMARY, rate)
        assertEquals(listOf("+9%", "-2", null), metrics.map { it.delta })
        assertEquals(listOf(true, true, true), metrics.map { it.deltaGood })
        assertEquals("6 项", metrics[2].value)
        assertEquals("11月16日", metrics[2].note)
        val off = rate.copy(comparison = false)
        assertEquals(listOf<String?>(null, null, null), StatsShareMetric.metrics(month(), StatsShareLayout.SUMMARY, off).map { it.delta })
        assertEquals(listOf<String?>(null, null), StatsShareMetric.metrics(allTime(), StatsShareLayout.SUMMARY, rate).map { it.delta })
    }

    @Test
    fun metricValuesFollowMacFormatting() {
        val data = month()
        fun value(item: StatsShareItem, d: StatsShareData = data) = StatsShareMetric.metric(item, d, true).value
        assertEquals("48", value(StatsShareItem.TOTAL))
        assertEquals("81%", value(StatsShareItem.COMPLETION_RATE))
        assertEquals("24 天", value(StatsShareItem.ACTIVE_DAYS))
        assertEquals("1.9", value(StatsShareItem.DAILY_AVERAGE)) // 57/30 = 1.9
        assertEquals("1.0 天", value(StatsShareItem.AVERAGE_TIME)) // 1500 分钟 = 1.04 天
        assertEquals("晚上", value(StatsShareItem.BUSIEST_PERIOD))
        assertEquals("4", value(StatsShareItem.AHEAD))
        assertEquals("46h40", value(StatsShareItem.FOCUS_TIME)) // 2800 分钟
        assertEquals("64 次", value(StatsShareItem.FOCUS_SESSIONS))
        assertEquals("19.8", value(StatsShareItem.MONTHLY_AVERAGE, allTime()))
        assertEquals("33 项", value(StatsShareItem.BEST_MONTH, allTime()))
        assertEquals("2026年10月", StatsShareMetric.metric(StatsShareItem.BEST_MONTH, allTime(), true).note)
        assertEquals("—", value(StatsShareItem.BEST_DAY, allTime()))
        // 任务数是普通插值：不分组。
        assertEquals("1005", StatsShareMetric.metric(StatsShareItem.TOTAL, data.copy(total = 1005), true).value)
        assertTrue(StatsShareMetric.metric(StatsShareItem.OVERDUE, data, true).negative)
    }

    @Test
    fun defaultsAreAvailableAndFit() {
        for (layout in StatsShareLayout.entries) {
            for (all in listOf(false, true)) {
                val items = StatsShareItem.defaults(layout, all)
                assertTrue(items.all { it.isAvailable(all) }, "$layout $all")
                layout.capacity?.let { assertTrue(items.size <= it) }
                assertEquals(items.size, items.toSet().size)
            }
        }
        assertFalse(StatsShareSection.FOCUS_CATEGORIES.isAvailable(true))
        assertEquals(StatsShareItem.entries, StatsShareItem.Group.entries.flatMap { it.items })
    }

    @Test
    fun settingsRoundTrip() {
        val items = listOf(StatsShareItem.OVERDUE, StatsShareItem.TOTAL, StatsShareItem.FOCUS_TIME)
        val encoded = StatsShareSettings.encode(items)
        assertEquals("overdue,total,focusTime", encoded)
        assertEquals(listOf(StatsShareItem.TOTAL, StatsShareItem.OVERDUE, StatsShareItem.FOCUS_TIME), StatsShareSettings.decode("$encoded,unknown", StatsShareItem.entries))
        assertEquals(emptyList(), StatsShareSettings.decode("", StatsShareItem.entries))
        assertNull(StatsShareSettings.decode(null, StatsShareItem.entries))
        assertEquals("overview.share.items.summary.all", StatsShareSettings.itemsKey(StatsShareLayout.SUMMARY, true))
    }

    @Test
    fun settingsStoreKeepsChoicesPerLayoutAndResetsContent() {
        val settings = SettingsStore(TestDirs.newTempDir("share").resolve(SettingsStore.FILE_NAME))
        assertEquals(StatsShareLayout.SUMMARY, StatsShareSettings.layout(settings))
        assertEquals(StatsShareItem.defaults(StatsShareLayout.SUMMARY, false), StatsShareSettings.items(settings, StatsShareLayout.SUMMARY, false))
        val next = StatsShareSettings.toggle(
            settings, StatsShareLayout.SUMMARY, false, listOf(StatsShareItem.OVERDUE), StatsShareItem.TOTAL, true,
        )
        assertEquals(listOf(StatsShareItem.TOTAL, StatsShareItem.OVERDUE), next)
        assertEquals("total,overdue", settings.string("overview.share.items.summary.range"))
        assertEquals(next, StatsShareSettings.items(settings, StatsShareLayout.SUMMARY, false))
        assertEquals(StatsShareItem.defaults(StatsShareLayout.REPORT, false), StatsShareSettings.items(settings, StatsShareLayout.REPORT, false))
        assertTrue(StatsShareSettings.isFull(StatsShareLayout.SUMMARY, next + StatsShareItem.ACTIVE_DAYS, false))
        assertFalse(StatsShareSettings.isFull(StatsShareLayout.SUMMARY, next + StatsShareItem.BEST_MONTH, false), "不可用的项不占位")
        assertFalse(StatsShareSettings.isFull(StatsShareLayout.REPORT, StatsShareItem.entries, false))

        val sections = StatsShareSettings.setSection(settings, StatsShareSettings.sections(settings), StatsShareSection.TIMING, false)
        assertEquals(listOf(StatsShareSection.ACTIVITY, StatsShareSection.FOCUS_CATEGORIES, StatsShareSection.PERIODS), sections)
        settings.putBoolean(StatsShareSettings.BRAND_KEY, false)
        settings.putString(StatsShareSettings.STYLE_KEY, "receipt")
        settings.putString(StatsShareSettings.PALETTE_KEY, "unknown")
        assertFalse(StatsShareSettings.options(settings, StatsShareLayout.SUMMARY, false).brand)

        StatsShareSettings.resetContent(settings, StatsShareLayout.SUMMARY, false)
        val reset = StatsShareSettings.options(settings, StatsShareLayout.SUMMARY, false)
        assertEquals(StatsShareOptions.defaults(StatsShareLayout.SUMMARY, false), reset)
        assertEquals(StatsShareStyle.RECEIPT, StatsShareSettings.style(settings), "恢复默认不动风格")
        assertEquals(StatsSharePalette.FRESH, StatsShareSettings.palette(settings))
    }

    @Test
    fun exportFileNamesAreSafeOnWindows() {
        assertEquals("Deadliner 任务统计 2026年11月.png", StatsShareExport.fileName("2026年11月"))
        assertEquals("Deadliner 任务统计 5-1 – 6-2.png", StatsShareExport.fileName("5/1 – 6:2"))
        assertEquals("Deadliner-复盘-2026-10-01.png", StatsShareExport.reviewFileName("2026-10-01"))
        assertEquals("Deadliner-复盘-上月.png", StatsShareExport.reviewFileName(null))
    }
}
