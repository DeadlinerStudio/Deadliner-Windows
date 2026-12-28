package com.deadliner.windows.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.DayPeriod
import com.deadliner.windows.stores.FocusCategory
import com.deadliner.windows.stores.FocusPoint
import com.deadliner.windows.stores.FocusRange
import com.deadliner.windows.stores.HistoryCounts
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.OverviewToday
import com.deadliner.windows.stores.PeriodCount
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.overview.cards.ActivityCalendarCard
import com.deadliner.windows.ui.overview.cards.CompletionTimingCard
import com.deadliner.windows.ui.overview.cards.DonutChart
import com.deadliner.windows.ui.overview.cards.DonutSlice
import com.deadliner.windows.ui.overview.cards.FocusInvestmentCard
import com.deadliner.windows.ui.overview.cards.HistoryCard
import com.deadliner.windows.ui.overview.cards.MetricsCard
import com.deadliner.windows.ui.overview.cards.PeriodCard
import com.deadliner.windows.ui.overview.cards.TitlesCard
import com.deadliner.windows.ui.overview.cards.TodayCard
import com.deadliner.windows.ui.overview.cards.calendarAlpha
import com.deadliner.windows.ui.overview.cards.donutSector
import com.deadliner.windows.ui.overview.cards.timingSegments
import org.junit.Rule
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 05-U3 的统计卡片：月度活动、今日概况、完成时间分布、环图、数据汇总、时间投入、完成的任务、完成时机。
 * 布局断言用密度 1（1 dp = 1 像素）；高度取自参考图 `desktop-*`（overview-cards §4），文字内容用固定数据。
 */
@OptIn(ExperimentalTestApi::class)
class OverviewCardsTest {
    @get:Rule
    val formats = PinnedSystemFormats()

    private var previousLanguage = Strings.language
    private val today: LocalDate = LocalDate.of(2026, 12, 8)

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun ComposeUiTest.show(dark: Boolean = false, content: @Composable () -> Unit) = setContent {
        DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
            ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) { content() } }
        }
    }

    private fun near(expected: Dp, actual: Dp, message: String, tolerance: Float = 0.6f) =
        assertTrue(abs(expected.value - actual.value) <= tolerance, "$message: expected $expected, was $actual")

    private fun ComposeUiTest.height(tag: String): Dp = onNodeWithTag(tag).getBoundsInRoot().let { it.bottom - it.top }

    private fun ComposeUiTest.pixels(tag: String): PixelMap = onNodeWithTag(tag).captureToImage().toPixelMap()

    private fun near(expected: Color, actual: Color, message: String, tolerance: Float = 0.015f) = assertTrue(
        abs(expected.red - actual.red) <= tolerance && abs(expected.green - actual.green) <= tolerance && abs(expected.blue - actual.blue) <= tolerance,
        "$message: expected $expected, was $actual",
    )

    private fun december(completed: Map<Int, Int> = mapOf(8 to 6)) = (1..31).map { DayCount("2026-12-%02d".format(it), completed[it] ?: 0) }

    private val month = MonthReview(
        monthStart = "2026-12-01", daily = december(), totalTasks = 12, completedTasks = 6, completionRate = 50.0, overdueTasks = 6,
        mostActivePeriod = DayPeriod.EVENING, completedTitles = listOf(1, 3, 5, 7, 9, 11).map { "桌面布局示例任务 $it" },
    )
    private val monthHistory = HistoryCounts(completed = 6, pending = 6, overdue = 2)
    private val monthTiming = mapOf(CompletionTiming.EARLY to 3, CompletionTiming.ON_TIME to 1, CompletionTiming.LATE to 2)
    private val periods = DayPeriod.entries.map { PeriodCount(it, if (it == DayPeriod.EVENING) 6 else 0) }

    private val focus = FocusRange(
        totalSeconds = 75_300, sessions = 64, activeDays = 21, daily = listOf(FocusPoint("2026-12-01", 2400), FocusPoint("2026-12-31", 9_000)),
        categories = listOf(
            FocusCategory("高等数学", 37_200), FocusCategory("线性代数", 28_800), FocusCategory("Very long category name here", 9_000), FocusCategory("体育", 300),
        ),
    )

    // MARK: - 高度（参考图）

    /** 各卡片的自然高度与参考图相同（内容宽按参考图的列宽）。 */
    @Test
    fun cardHeightsMatchTheReferences() {
        for (language in AppLanguage.entries) {
            Strings.language = language
            runDesktopComposeUiTest(1450, 2400) {
                show {
                    Column(Modifier.width(592.dp)) {
                        ActivityCalendarCard(month, today, Modifier.testTag("calendar"))
                        HistoryCard(monthHistory, Modifier.testTag("history"), completedTiming = monthTiming)
                        MetricsCard(month, Modifier.testTag("metrics"), comparison = tr("较上一等长周期"))
                        PeriodCard(periods, Modifier.testTag("period"))
                        FocusInvestmentCard(FocusRange(), today, Modifier.testTag("focusEmpty"))
                        FocusInvestmentCard(focus, today, Modifier.testTag("focus"))
                        TodayCard(OverviewToday(3, 12, 2, 1), Modifier.testTag("today"))
                    }
                }
                near(319.dp, height("calendar"), "$language calendar")
                near(216.dp, height("history"), "$language history")
                // 英文的「较上一等长周期」在三列里折成两行，每行格子高 13（desktop-tasks-640）。
                near(if (language.isEnglish) 270.dp else 244.dp, height("metrics"), "$language metrics")
                near(if (language.isEnglish) 222.dp else 162.dp, height("period"), "$language period")
                near(186.dp, height("focusEmpty"), "$language empty focus")
                // 大数字一行的高度随圆体字体，SwiftUI 实测 50（整卡 220、116）。
                near(220.dp, height("focus"), "$language focus", 2f)
                near(116.dp, height("today"), "$language today", 2f)
            }
        }
    }

    /** 等高行里（固有高度测量）矮的卡片拉到最高的一张，标签卡的换行高度也算得对。 */
    @Test
    fun cardsWorkInsideEqualHeightRows() = runDesktopComposeUiTest(1402, 900) {
        val many = month.copy(completedTitles = List(60) { "示例任务标题 $it" })
        show {
            Column {
                OverviewRow(2, { m -> ActivityCalendarCard(month, today, m.testTag("calendar")) }, { m -> TitlesCard(month, m.testTag("titles")) })
                OverviewRow(3, { m -> TitlesCard(many, m.testTag("many")) }, { m -> PeriodCard(periods, m.testTag("period")) }, { m -> HistoryCard(monthHistory, m.testTag("history")) })
            }
        }
        near(319.dp, height("calendar"), "calendar")
        near(319.dp, height("titles"), "titles follow the calendar")
        near(height("many"), height("period"), "period follows the titles")
        near(height("many"), height("history"), "history follows the titles")
        val last = onNodeWithText("示例任务标题 59").getBoundsInRoot()
        // 文字框下面还有胶囊的内边距 5。
        near(23.dp, onNodeWithTag("many").getBoundsInRoot().bottom - last.bottom, "the last row of titles ends at the padding")
    }

    // MARK: - 月度活动

    @Test
    fun calendarStartsOnMondayAndDescribesEachDay() = runDesktopComposeUiTest(700, 500) {
        show { ActivityCalendarCard(month, today, Modifier.testTag("card"), focus = mapOf("2026-12-07" to 1500L)) }
        fun day(description: String) = onNodeWithContentDescription(description).getBoundsInRoot()
        val first = day("12月1日 周二\n完成 0 项任务\n专注 0 分钟")
        val monday = day("12月7日 周一\n完成 0 项任务\n专注 25分钟")
        val eighth = day("12月8日 周二\n完成 6 项任务\n专注 0 分钟")
        val future = day("12月31日 周四\n完成 0 项任务\n专注 0 分钟")
        near(18.dp, monday.left, "Monday is the first column")
        near(first.left, eighth.left, "both are Tuesdays")
        near(48.dp, eighth.top - first.top, "row pitch 34 + 14")
        near(5.dp, eighth.left - monday.right, "cell gap")
        near(34.dp, eighth.bottom - eighth.top, "cell height")
        near(future.left - monday.left, (eighth.left - monday.left) * 3, "Thursday is the fourth column", 1.2f)
        // 表头的间距是 8（格子行 5）：(664 − 48) / 7 = 88。
        near((18 + 96 + 44).dp, onNodeWithText("二").getBoundsInRoot().let { (it.left + it.right) / 2 }, "header centre")
    }

    @Test
    fun calendarColoursFollowTheCount() {
        assertEquals(0.04f, calendarAlpha(0))
        assertEquals(0.27f, calendarAlpha(1), 1e-5f)
        assertEquals(0.72f, calendarAlpha(6), 1e-5f)
        assertEquals(0.8f, calendarAlpha(7))
        assertEquals(0.8f, calendarAlpha(50))
        runDesktopComposeUiTest(700, 500) {
            show { ActivityCalendarCard(month, today, Modifier.testTag("card")) }
            val map = pixels("card")
            fun at(prefix: String): Color {
                val box = onNodeWithContentDescription(prefix, substring = true).getBoundsInRoot()
                return map[(box.left + 8.dp).value.toInt(), (box.top + 17.dp).value.toInt()]
            }
            // 参考图（sRGB）：过去且为 0 (246,250,255)，今天完成 6 项约 (94,168,255)；之后的日期再乘 0.55。
            near(Color(246, 250, 255), at("12月7日"), "past day")
            near(Color(71, 169, 255), at("12月8日"), "today")
            near(Color(250, 252, 255), at("12月9日"), "future day")
            // 描边骑在边线上：格子外面 0.5 处也有颜色。
            val box = onNodeWithContentDescription("12月8日", substring = true).getBoundsInRoot()
            val outside = map[(box.left.value).toInt() - 1, (box.top + 17.dp).value.toInt()]
            assertTrue(outside.red < 0.9f, "today's outline extends outside the cell: $outside")
        }
    }

    /** 悬停出提示；之后的日期没有（`.help("")`）。 */
    @Test
    fun calendarTooltipOnlyForElapsedDays() = runDesktopComposeUiTest(700, 500) {
        show { ActivityCalendarCard(month, today, focus = mapOf("2026-12-08" to 3600L)) }
        val text = "12月8日 周二\n完成 6 项任务\n专注 1小时"
        onAllNodesWithText(text).assertCountEquals(0)
        onNodeWithContentDescription(text).performMouseInput { enter(center); moveBy(Offset(1f, 1f)) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        onAllNodesWithText(text).assertCountEquals(1)
        onNodeWithContentDescription(text).performMouseInput { exit() }
        val future = "12月10日 周四\n完成 0 项任务\n专注 0 分钟"
        onNodeWithContentDescription(future).performMouseInput { enter(center); moveBy(Offset(1f, 1f)) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        onAllNodesWithText(future).assertCountEquals(0)
    }

    /** 今天在别的月份时不描边，整月都过去了就没有变淡的格子；没有数据时只剩表头。 */
    @Test
    fun calendarOfAnotherMonthAndWithoutDays() = runDesktopComposeUiTest(700, 900) {
        var review by mutableStateOf(month)
        show { ActivityCalendarCard(review, LocalDate.of(2027, 1, 5), Modifier.testTag("card")) }
        val box = onNodeWithContentDescription("12月31日", substring = true).getBoundsInRoot()
        near(Color(246, 250, 255), pixels("card")[(box.left + 8.dp).value.toInt(), (box.top + 17.dp).value.toInt()], "past day")
        review = MonthReview()
        waitForIdle()
        near(79.dp, height("card"), "header only")
    }

    // MARK: - 环图

    @Test
    fun donutSectorsFollowSwiftCharts() {
        val centre = Offset(75f, 75f)
        fun sector(from: Double, to: Double) = donutSector(centre, 75f, 46.5f, from * 2 * PI, to * 2 * PI, 1.5f, 4f)
        // 12 点起的四分之一圈：左边、下边各收 1.5。
        val quarter = assertNotNull(sector(0.0, 0.25)).getBounds()
        assertEquals(76.5f, quarter.left, 0.05f)
        assertEquals(73.5f, quarter.bottom, 0.05f)
        assertTrue(quarter.right in 149.5f..150.2f && quarter.top in -0.2f..0.5f, "$quarter")
        // 独占一圈时是整环，不收边。
        val full = assertNotNull(sector(0.0, 1.0)).getBounds()
        assertEquals(0f, full.left, 0.05f)
        assertEquals(150f, full.bottom, 0.05f)
        // 收边后什么都不剩（201 项里的 1 项），或只剩一条尖楔（100 项里的 1 项）；与 SectorMark 实测相同。
        assertNull(sector(0.0, 1.0 / 201))
        val wedge = assertNotNull(sector(0.99, 1.0)).getBounds()
        assertTrue(wedge.width in 1f..5f && wedge.bottom < 75f - 46.5f, "$wedge")
        assertNull(sector(0.5, 0.5))
        // 检查实际曲线，不把圆弧外侧的贝塞尔控制点算成画出来的像素。
        for (n in 3..199) {
            val bounds = assertNotNull(sector(0.3, 0.3 + n / 200.0)).asSkiaPath().computeTightBounds()
            assertTrue(bounds.left >= -0.05f && bounds.top >= -0.05f && bounds.right <= 150.05f && bounds.bottom <= 150.05f, "$n: $bounds")
        }
    }

    @Test
    fun historySplitsCompletedIntoTimings() = runDesktopComposeUiTest(700, 300) {
        var timing by mutableStateOf<Map<CompletionTiming, Int>?>(monthTiming)
        show { HistoryCard(monthHistory, Modifier.testTag("card"), completedTiming = timing) }
        onNodeWithText("历史统计").assertExists()
        onNodeWithText("总计").assertTextEquals("总计", "12")
        for ((name, count) in listOf("已完成" to 6, "超前完成" to 0, "提前完成" to 3, "未完成" to 4, "逾期" to 2, "已放弃" to 0)) {
            onNodeWithText(name).assertTextEquals(name, "$count")
        }
        // 12 点起顺时针：提前 3、其余 3、未完成 4、逾期 2。卡片内容宽 664，图从 (664 − 394) / 2 + 18 = 153 开始。
        val map = pixels("card")
        fun ring(clock: Double) = map[
            (153 + 75 + 61 * kotlin.math.sin(clock / 12 * 2 * PI)).toInt(), (48 + 75 - 61 * kotlin.math.cos(clock / 12 * 2 * PI)).toInt(),
        ]
        near(Color(0xFF00C3D0), ring(1.5), "early")
        near(Color(0xFF10B981), ring(4.5), "rest of the completed")
        near(Color(0xFF0088FF), ring(8.0), "not completed")
        near(Color(0xFFFF383C), ring(11.0), "overdue")
        near(Color.White, ring(0.0), "gap at 12 o'clock")
        near(Color.White, ring(3.0), "gap at 3 o'clock")

        // 没有超前、提前（或没有传）时不拆：图例四行，整块已完成是一种颜色。
        timing = mapOf(CompletionTiming.ON_TIME to 6)
        waitForIdle()
        onNodeWithText("提前完成").assertDoesNotExist()
        timing = null
        waitForIdle()
        onNodeWithText("超前完成").assertDoesNotExist()
        val plain = pixels("card")
        near(Color(0xFF10B981), plain[153 + 75 + 61, 48 + 75], "no gap inside completed")
    }

    @Test
    fun historyEmptyGroupingAndNarrowLegend() = runDesktopComposeUiTest(700, 300) {
        var history by mutableStateOf(HistoryCounts())
        var width by mutableStateOf(700.dp)
        show { Box(Modifier.width(width)) { HistoryCard(history, Modifier.testTag("card"), title = "状态", subtitle = "副标题") } }
        onNodeWithText("暂无数据").assertExists()
        onNodeWithText("副标题").assertExists()
        history = HistoryCounts(completed = 1005, pending = 20, overdue = 20)
        waitForIdle()
        onNodeWithText("总计").assertTextEquals("总计", "1,025")
        onNodeWithText("已完成").assertTextEquals("已完成", "1,005")
        onNodeWithText("未完成").assertTextEquals("未完成", "0")
        var row = onNodeWithText("已完成").getBoundsInRoot()
        near(220.dp, row.right - row.left, "legend is at most 220 wide")
        near((350 + 197).dp, row.right, "centred as a group")
        // 总览三列时内容宽 389：图例让到 215（参考图）。
        width = 425.dp
        waitForIdle()
        row = onNodeWithText("已完成").getBoundsInRoot()
        near(215.dp, row.right - row.left, "legend gives way")
        near((425 - 18).dp, row.right, "legend ends at the padding")
    }

    // MARK: - 数据汇总

    @Test
    fun metricsShowDeltasAgainstThePreviousMonth() = runDesktopComposeUiTest(900, 400) {
        val review = month.copy(
            totalTasks = 1200, completedTasks = 6, completionRate = 66.6, overdueTasks = 3, averageCompletionMinutes = 90,
            previousTotalTasks = 1188, previousCompletedTasks = 8, previousCompletionRate = 56.6, previousOverdueTasks = 3,
        )
        show { MetricsCard(review, headline = "说明") }
        onNodeWithText("2026 年 12 月").assertExists()
        onNodeWithText("说明").assertExists()
        onNodeWithText("任务总数").assertTextEquals("任务总数", "1200", "较前一月 +12")
        onNodeWithText("已完成").assertTextEquals("已完成", "6", "较前一月 -2")
        onNodeWithText("完成率").assertTextEquals("完成率", "67%", "较前一月 +10%")
        onNodeWithText("逾期").assertTextEquals("逾期", "3", " ")
        onNodeWithText("最活跃时段").assertTextEquals("最活跃时段", "晚上", " ")
        onNodeWithText("平均完成用时").assertTextEquals("平均完成用时", "1.5 小时", " ")
    }

    /** 变差才用错误色：任务、已完成减少，逾期增加；完成率下降不变色（Mac 没有给百分点差值判断好坏）。 */
    @Test
    fun metricsWarnOnlyWhenWorse() = runDesktopComposeUiTest(900, 400) {
        var review by mutableStateOf(month.copy(previousCompletedTasks = 7, previousCompletionRate = 80.0, previousOverdueTasks = 2, previousTotalTasks = 10))
        show { MetricsCard(review, Modifier.testTag("card")) }
        fun ComposeUiTest.isRed(title: String): Boolean {
            val box = onNodeWithText(title).getBoundsInRoot()
            val map = pixels("card")
            // 第三行文字的区域里有没有明显偏红的像素。
            return (box.left.value.toInt() + 12 until box.right.value.toInt() - 12).any { x ->
                (box.bottom.value.toInt() - 25 until box.bottom.value.toInt() - 12).any { y -> map[x, y].let { it.red - it.green > 0.4f && it.red - it.blue > 0.4f } }
            }
        }
        assertEquals(listOf(false, true, false, true), listOf("任务总数", "已完成", "完成率", "逾期").map { isRed(it) })
        review = month.copy(previousCompletedTasks = 1, previousOverdueTasks = 9, previousTotalTasks = 20)
        waitForIdle()
        assertEquals(listOf(true, false, false, false), listOf("任务总数", "已完成", "完成率", "逾期").map { isRed(it) })
    }

    @Test
    fun metricsEmptyAndWithoutMonth() = runDesktopComposeUiTest(900, 400) {
        var review by mutableStateOf(MonthReview(overdueTasks = 4))
        var subtitle by mutableStateOf<String?>(null)
        show { MetricsCard(review, subtitle = subtitle, emptyText = "这段时间没有任务") }
        onNodeWithText("这段时间没有任务").assertExists()
        onNodeWithText("任务总数").assertDoesNotExist()
        // 没有截止在这个月的任务、但有完成的：照样显示。
        review = MonthReview(monthStart = "2026-10-01", completedTasks = 1)
        subtitle = "范围"
        waitForIdle()
        onNodeWithText("平均完成用时").assertTextEquals("平均完成用时", "—", " ")
        onNodeWithText("范围").assertExists()
        onNodeWithText("2026 年 10 月").assertDoesNotExist()
    }

    /** 同一行里有的格子折行时，矮的格子垂直居中、不拉伸（参考图 en/desktop-tasks-640）。 */
    @Test
    fun metricCellsAreCentredNotStretched() {
        Strings.language = AppLanguage.EN
        runDesktopComposeUiTest(592, 400) {
            show { MetricsCard(month, comparison = tr("较上一等长周期")) }
            val overdue = onNodeWithText(tr("逾期")).getBoundsInRoot()
            val active = onNodeWithText(tr("最活跃时段")).getBoundsInRoot()
            near(97.dp, overdue.bottom - overdue.top, "wrapped cell")
            near(84.dp, active.bottom - active.top, "single line cell")
            near((overdue.top + overdue.bottom) / 2, (active.top + active.bottom) / 2, "centred")
        }
    }

    // MARK: - 时段、时间投入

    @Test
    fun periodBarsAreProportional() = runDesktopComposeUiTest(400, 260) {
        var items by mutableStateOf(listOf(PeriodCount(DayPeriod.OVERNIGHT, 0), PeriodCount(DayPeriod.MORNING, 1), PeriodCount(DayPeriod.AFTERNOON, 1000), PeriodCount(DayPeriod.EVENING, 2000)))
        show { PeriodCard(items, Modifier.testTag("card")) }
        onNodeWithText("晚上").assertTextEquals("晚上", "2,000")
        val map = pixels("card")
        val left = 18 + 36 + 12
        val track = map[left + 60, onNodeWithText("凌晨").getBoundsInRoot().let { ((it.top + it.bottom) / 2).value.toInt() }]
        near(Color(242, 242, 242), track, "track")
        fun filled(name: String): Int {
            val box = onNodeWithText(name).getBoundsInRoot()
            val y = ((box.top + box.bottom) / 2).value.toInt()
            return (left until 400).count { map[it, y].let { c -> c.blue - c.red > 0.5f } }
        }
        assertEquals(0, filled("凌晨"))
        assertTrue(filled("上午") in 9..10, "at least 10 wide: ${filled("上午")}")
        val full = filled("晚上")
        assertTrue(abs(filled("下午") - full / 2) <= 1, "half: ${filled("下午")} of $full")
        items = DayPeriod.ZERO
        waitForIdle()
        onNodeWithText("暂无已完成数据").assertExists()
    }

    @Test
    fun focusInvestmentNumbersAndCategories() = runDesktopComposeUiTest(640, 600) {
        var range by mutableStateOf(focus)
        show { FocusInvestmentCard(range, today, Modifier.testTag("card")) }
        // 日均：12 月 31 日在今天之后，不计入。
        for ((title, value) in listOf("专注时长" to "20h55", "专注次数" to "64", "有专注的天数" to "21", "日均专注" to "40m")) {
            onNodeWithText(title).assertExists()
            onNodeWithText(value).assertExists()
        }
        onNodeWithText("高等数学").assertTextEquals("高等数学", "10h20")
        val bar = pixels("card")
        val row = onNodeWithText("体育").getBoundsInRoot()
        val y = ((row.top + row.bottom) / 2).value.toInt()
        val filled = (120 until 566).count { bar[it, y].let { c -> c.green - c.red > 0.4f } }
        assertTrue(filled in 7..8, "at least 8 wide: $filled")

        range = focus.copy(categories = List(14) { FocusCategory("分类 $it", 1000L * (20 - it)) })
        waitForIdle()
        onNodeWithText("分类 10").assertExists()
        onNodeWithText("分类 11").assertDoesNotExist()
        // 第 12 类起合并：(9 + 8 + 7) × 1000 秒。
        onNodeWithText("其他").assertTextEquals("其他", "6h40")

        range = FocusRange()
        waitForIdle()
        onNodeWithText("这段时间没有专注").assertExists()
    }

    @Test
    fun todayShowsFiveNumbers() = runDesktopComposeUiTest(640, 200) {
        show { TodayCard(OverviewToday(completed = 3, pending = 1200, overdue = 2, abandoned = 1)) }
        for (text in listOf("今日完成", "待完成", "今日逾期", "已放弃", "今日专注", "3", "1200", "2", "1", "0m")) onNodeWithText(text).assertExists()
    }

    // MARK: - 完成的任务

    @Test
    fun titlesWrapAndTruncate() = runDesktopComposeUiTest(400, 400) {
        var review by mutableStateOf(month.copy(completedTitles = listOf("短", "a very long title ".repeat(12), "短", "尾")))
        var title by mutableStateOf<String?>(null)
        show { TitlesCard(review, Modifier.testTag("card"), title = title) }
        onNodeWithText("12月完成的任务").assertExists()
        onNodeWithText("4 个").assertExists()
        val long = onNodeWithText("a very long title", substring = true).getBoundsInRoot()
        // 量的是文字框：胶囊再加左右各 10、上下各 5。
        near(344.dp, long.right - long.left, "truncated to the card's width")
        near(13.dp, long.bottom - long.top, "one line")
        val tail = onNodeWithText("尾").getBoundsInRoot()
        near(16.dp, tail.top - long.bottom, "row gap 6 + padding")
        onAllNodesWithText("短").assertCountEquals(2)
        near(26.dp, tail.left - onAllNodesWithText("短")[1].getBoundsInRoot().right, "gap 6 + padding in a row")

        // 没有标题时卡片照样显示（A67 = a）；区间没有月份。
        review = MonthReview(completedTitles = emptyList())
        waitForIdle()
        onNodeWithText("所选区间完成的任务").assertExists()
        onNodeWithText("0 个").assertExists()
        near(66.dp, height("card"), "empty card")
        title = "近 30 天完成的任务"
        waitForIdle()
        onNodeWithText("近 30 天完成的任务").assertExists()
    }

    // MARK: - 完成时机

    @Test
    fun timingSegmentsLeaveTwoBetweenThem() {
        // 参考图（1450 宽，内容 1366）：提前 3 / 按时 1 / 逾期 2。
        assertEquals(listOf(0f to 681f, 683f to 909f, 911f to 1364f), timingSegments(listOf(3, 1, 2), 6, 1366f, 2f, 4f))
        assertEquals(listOf(0f to 98f), timingSegments(listOf(5), 5, 100f, 2f, 4f))
        // 太小的段至少 4。
        assertEquals(4f, timingSegments(listOf(1, 999), 1000, 500f, 2f, 4f).first().second)
    }

    @Test
    fun timingRowsShowCountsAndShares() = runDesktopComposeUiTest(640, 400) {
        var counts by mutableStateOf(monthTiming + (CompletionTiming.ON_TIME to 1003))
        show { CompletionTimingCard(counts, Modifier.testTag("card")) }
        onNodeWithText("按开始、截止与完成时间推算").assertExists()
        onNodeWithText("超前完成").assertTextEquals("超前完成", "0", "0%")
        onNodeWithText("按时完成").assertTextEquals("按时完成", "1,003", "100%")
        counts = monthTiming
        waitForIdle()
        onNodeWithText("提前完成").assertTextEquals("提前完成", "3", "50%")
        onNodeWithText("按时完成").assertTextEquals("按时完成", "1", "17%")
        onNodeWithText("逾期完成").assertTextEquals("逾期完成", "2", "33%")
        val map = pixels("card")
        val y = 18 + 16 + 14 + 6
        near(Color(0xFF00C3D0), map[100, y], "early")
        near(Color(0xFF34C759), map[18 + 302 + 40, y], "on time")
        near(Color(0xFFFF383C), map[500, y], "late")
        near(Color.White, map[18, 18 + 16 + 14], "capsule corner")
        counts = emptyMap()
        waitForIdle()
        onNodeWithText("这段时间没有可比较的已完成任务").assertExists()
    }

    // MARK: - 自检图

    private class Spot(val x: Double, val y: Double, val width: Double, val height: Double? = null, val content: @Composable (Modifier) -> Unit)

    @Composable
    private fun BoxScope.Place(spot: Spot) {
        val modifier = Modifier.offset(spot.x.dp, spot.y.dp).width(spot.width.dp)
        Box(modifier) { spot.content(if (spot.height != null) Modifier.size(spot.width.dp, spot.height.dp) else Modifier) }
    }

    /**
     * 把各卡片摆在参考图 `desktop-<分区>-<宽>.png` 里的位置（页面底色、没有氛围光和其他内容），可以直接逐像素比对卡片内部。
     * 数字与 [DesktopSeed] 相同。
     */
    @Test
    fun rendersCardsAtTheReferencePositions() {
        val shots = mutableListOf<java.nio.file.Path>()
        fun shoot(name: String, width: Int, dark: Boolean = false, spots: () -> List<Spot>) {
            shots += OverviewShots.renderLanguages("frame-overview-cards-$name", width, 950, dark) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) { for (spot in spots()) Place(spot) }
            }
        }
        val dashboard = {
            listOf(
                Spot(24.0, 79.5, 1382 / 3.0, 549.0) { m -> ActivityCalendarCard(month, today, m) },
                Spot(24 + 1382 / 3.0 + 10 + 18, 161.5, 1382 / 3.0 - 36) { m ->
                    HistoryCard(monthHistory, m, title = tr("所选月成果"), subtitle = tr("完成活动与当前状态"), completedTiming = monthTiming)
                },
                Spot(24.0, 647.5, 1402.0) { m -> FocusInvestmentCard(FocusRange(), today, m) },
                Spot(24.0, 851.5, 1402.0) { m -> CompletionTimingCard(monthTiming, m, subtitle = tr("%@内完成的任务", if (Strings.language.isEnglish) "Dec" else "12月")) },
            )
        }
        shoot("dashboard-1450", 1450, spots = dashboard)
        shoot("dashboard-dark", 1450, dark = true, spots = dashboard)
        shoot("tasks-1450", 1450) {
            listOf(
                Spot(24.0, 156.0, 1402.0) { m -> MetricsCard(month.copy(monthStart = null), m, comparison = tr("较上一等长周期")) },
                Spot(24.0, 418.0, 697.0, if (Strings.language.isEnglish) 222.0 else 216.0) { m ->
                    HistoryCard(monthHistory, m, title = tr("状态分布"), subtitle = tr("四种状态互斥"), completedTiming = monthTiming)
                },
                Spot(729.0, 418.0, 697.0, if (Strings.language.isEnglish) 222.0 else 216.0) { m -> PeriodCard(periods, m) },
            )
        }
        shoot("tasks-640", 640) {
            val shift = if (Strings.language.isEnglish) 26.0 else 0.0
            listOf(
                Spot(24.0, 156.0, 592.0) { m -> MetricsCard(month.copy(monthStart = null), m, comparison = tr("较上一等长周期")) },
                Spot(24.0, 418.0 + shift, 592.0) { m ->
                    HistoryCard(monthHistory, m, title = tr("状态分布"), subtitle = tr("四种状态互斥"), completedTiming = monthTiming)
                },
                Spot(24.0, 652.0 + shift, 592.0) { m -> PeriodCard(periods, m) },
            )
        }
        shoot("review-1450", 1450) {
            listOf(
                Spot(24.0, 254.0, 1402.0) { m -> MetricsCard(month, m) },
                Spot(24.0, 516.0, 696.0) { m -> ActivityCalendarCard(month, today, m) },
                Spot(730.0, 516.0, 696.0, 319.0) { m -> TitlesCard(month, m) },
            )
        }
        assertEquals(10, shots.size)
    }

    /** 没有参考图的状态：今日概况、有数据的时间投入和完成时机、环图的边界（整圈、很小的块）。 */
    @Test
    fun rendersCardsWithoutReferences() {
        val files = ReferenceShots.renderAll("frame-overview-cards-extra", 1100, 900) {
            val c = OverviewColors.current
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                Column(Modifier.padding(24.dp).width(640.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TodayCard(OverviewToday(3, 12, 2, 1))
                    FocusInvestmentCard(focus, today)
                    CompletionTimingCard(StatsShareFixtures.timing)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val cases = listOf(
                            listOf(5.0 to c.completed),
                            listOf(99.0 to c.completed, 1.0 to c.pending),
                            listOf(60.0 to c.completed, 3.0 to c.pending, 37.0 to c.overdue),
                            listOf(200.0 to c.completed, 1.0 to c.overdue),
                            listOf(30.0 to c.completed, 2.0 to c.pending, 2.0 to c.overdue, 2.0 to c.abandoned),
                            listOf(3.0 to c.completed, 0.0 to c.overdue, 3.0 to c.pending, 4.0 to c.ahead, 2.0 to c.early),
                        )
                        for (case in cases) DonutChart(case.map { DonutSlice(it.first, it.second) })
                    }
                }
                Column(Modifier.offset(690.dp, 24.dp).width(386.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PeriodCard(StatsShareFixtures.periods)
                    MetricsCard(StatsShareFixtures.month().let { _ -> month.copy(averageCompletionMinutes = 1500, previousCompletedTasks = 9, previousTotalTasks = 12) })
                    TitlesCard(MonthReview(monthStart = "2026-12-01"))
                }
            }
        }
        assertEquals(4, files.size)
    }
}
