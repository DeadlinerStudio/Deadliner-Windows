package com.deadliner.windows.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.handleWindowKey
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.OverviewScope
import com.deadliner.windows.stores.OverviewState
import com.deadliner.windows.stores.OverviewStorage
import com.deadliner.windows.stores.OverviewTab
import com.deadliner.windows.stores.OverviewWorkbenchModel
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.SheetHostState
import org.junit.Rule
import java.nio.file.Files
import java.time.LocalDate
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 概览页的外框（头部条、列数、滚动、最大宽）和四个分区的排布与行为（05-U1）。数据是 [DesktopSeed]，出错、加载中的状态直接传 [OverviewState]。 */
@OptIn(ExperimentalTestApi::class)
class OverviewPageTest {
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
        PlatformScrollbars.alwaysVisible = false
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides OverviewShots.desktopClock) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize()) { content() } }
            }
        }
    }

    private fun near(expected: Dp, actual: Dp, message: String) =
        assertTrue(abs(expected.value - actual.value) <= 0.6f, "$message: expected $expected, was $actual")

    /** 可点的按钮（按钮文字可能与卡片标题、分段控件相同）。 */
    private fun ComposeUiTest.button(text: String, within: String = OverviewTags.CONTENT): SemanticsNodeInteraction =
        onNode(hasText(text) and hasClickAction() and hasAnyAncestor(hasTestTag(within)))

    private fun ComposeUiTest.tab(title: String) = button(title, OverviewTags.TABS)

    private fun ComposeUiTest.monthTitle(title: String) =
        onNode(hasText(title) and hasAnyAncestor(hasTestTag(OverviewTags.MONTH_CONTROLS)))

    private fun ComposeUiTest.count(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun ComposeUiTest.monthLoaded(seed: DesktopSeed, key: String) =
        waitUntil(timeoutMillis = 5_000) { seed.model.overview.state.value.let { it.month?.review?.monthStart == key && !it.monthLoading } }

    // MARK: 外框

    @Test
    fun columnsFollowTheWidthIncludingThePadding() {
        assertEquals(listOf(1, 1, 2, 2, 3), listOf(640, 849, 850, 1199, 1200).map { OverviewPageMetrics.columns(it.dp) })
    }

    /** 内容最宽 1800、居中；四周 24；各分区第一块从 24 开始（Mac `.frame(maxWidth: 1800).padding(24)`）。 */
    @Test
    fun contentIsCentredAndCapped() {
        DesktopSeed.open().use { seed ->
            runDesktopComposeUiTest(2100, 700) {
                var width by mutableStateOf(2000.dp)
                setContent { Themed { Box(Modifier.width(width).fillMaxHeight()) { OverviewWorkbenchBody(seed.model, seed.workbench) } } }
                var content = onNodeWithTag(OverviewTags.CONTENT).getBoundsInRoot()
                near(100.dp, content.left, "centred")
                near(1900.dp, content.right, "capped at 1800")
                near(24.dp, content.top, "top padding")
                width = 1450.dp
                waitForIdle()
                content = onNodeWithTag(OverviewTags.CONTENT).getBoundsInRoot()
                near(24.dp, content.left, "left padding")
                near(1426.dp, content.right, "right padding")
                // 「始终显示滚动条」：内容让出 12，不压在滚动条下面；列数不变。
                PlatformScrollbars.alwaysVisible = true
                waitForIdle()
                near(1414.dp, onNodeWithTag(OverviewTags.CONTENT).getBoundsInRoot().right, "scrollbar gutter")
            }
        }
    }

    /** 分区切换在头部条正中，最窄窗口（820 减侧栏 210）的英文界面下也不碰标题和刷新按钮；点按切换并保存。 */
    @Test
    fun headerSwitchesSectionsAndFitsTheNarrowestWindow() {
        Strings.language = AppLanguage.EN
        DesktopSeed.open().use { seed ->
            runDesktopComposeUiTest(610, 520) {
                setContent { Themed { OverviewPageContent(seed.model, seed.workbench) } }
                val tabs = onNodeWithContentDescription("Overview sections").getBoundsInRoot()
                near(305.dp, (tabs.left + tabs.right) / 2, "centred")
                near(26.dp, (tabs.top + tabs.bottom) / 2, "vertical centre")
                val title = onNode(hasText("Overview") and !hasClickAction()).getBoundsInRoot()
                assertTrue(tabs.left > 20.dp + 62.dp && title.top >= 0.dp, "title: $title, tabs: $tabs")
                assertTrue(tabs.right < onNodeWithContentDescription("Refresh").getBoundsInRoot().left, "refresh button: $tabs")
                tab("Overview").assertIsSelected()
                tab("Trend Analysis").performClick()
                tab("Trend Analysis").assertIsSelected()
                tab("Overview").assertIsNotSelected()
                onNodeWithText("Anchored to today · doesn't follow the selected month").assertExists()
                assertEquals("trends", seed.model.settings.string(OverviewStorage.TAB_KEY))
            }
        }
    }

    /** 换分区时重建：滚动位置回到顶部（Mac `.id(tab)`）。 */
    @Test
    fun switchingSectionsScrollsBackToTheTop() {
        DesktopSeed.open().use { seed ->
            runDesktopComposeUiTest(640, 400) {
                setContent { Themed { OverviewPageContent(seed.model, seed.workbench) } }
                val value = { onNodeWithTag(OverviewTags.SCROLL).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() }
                onNodeWithTag(OverviewTags.SCROLL).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 300f) }
                waitForIdle()
                assertTrue(value() > 200f)
                tab("任务统计").performClick()
                waitForIdle()
                assertEquals(0f, value())
                tab("总览").performClick()
                waitForIdle()
                assertEquals(0f, value(), "回来时也从顶部开始")
            }
        }
    }

    /** 加载中显示转圈；「刷新」重新读取。 */
    @Test
    fun refreshButtonReloadsAndShowsProgress() {
        TestCore.open().use { core ->
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            val model = TestAppModels.create(settings, core)
            try {
                val workbench = OverviewWorkbenchModel(model.overview, model.insight, settings, clock = model.overviewClock)
                runDesktopComposeUiTest(900, 500) {
                    mainClock.autoAdvance = false // 转圈一直在动，不等它停下。
                    setContent { Themed { OverviewPageContent(model, workbench) } }
                    mainClock.advanceTimeByFrame()
                    onNodeWithTag(OverviewTags.LOADING).assertExists()
                    onNodeWithText("加载月份…").assertExists()
                    onNodeWithContentDescription("刷新").performClick()
                    waitUntil(timeoutMillis = 5_000) { !model.overview.state.value.isLoading }
                    mainClock.advanceTimeByFrame()
                    waitForIdle()
                    onNodeWithTag(OverviewTags.LOADING).assertDoesNotExist()
                }
            } finally {
                model.close()
            }
        }
    }

    // MARK: 月份条

    /** 「‹」「本月」「›」：翻月、回到本月、本月时「›」禁用；悬停提示写的是 Windows 的快捷键。 */
    @Test
    fun monthControlsMoveBetweenMonths() {
        DesktopSeed.open().use { seed ->
            runDesktopComposeUiTest(900, 600) {
                setContent { Themed { OverviewWorkbenchBody(seed.model, seed.workbench) } }
                monthTitle("2026 年 12 月").assertExists()
                onNodeWithText("本月进行中").assertExists()
                val previous = onNodeWithContentDescription("上个月（Ctrl+←）")
                val next = onNodeWithContentDescription("下个月（Ctrl+→）")
                next.assertIsNotEnabled()
                previous.performClick()
                monthLoaded(seed, "2026-11-01")
                waitForIdle()
                monthTitle("2026 年 11 月").assertExists()
                onNodeWithText("历史月份 · 按当前任务状态统计").assertExists()
                next.assertIsEnabled()
                // 键盘：焦点在按钮上时 Enter 翻月，读取期间月份条不重建，焦点还在。
                previous.requestFocus()
                previous.performKeyInput { pressKey(Key.Enter) }
                monthLoaded(seed, "2026-10-01")
                waitForIdle()
                previous.assertIsFocused()
                next.performClick()
                monthLoaded(seed, "2026-11-01")
                button("本月").performClick()
                monthLoaded(seed, "2026-12-01")
                waitForIdle()
                next.assertIsNotEnabled()

                previous.performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(700)
                waitForIdle()
                onNodeWithText("上个月（Ctrl+←）").assertExists()
            }
        }
    }

    /** Ctrl+← 在整个窗口里生效；趋势分析没有月份条，按键不消费。 */
    @Test
    fun monthShortcutDependsOnTheSection() {
        val seed = DesktopSeed.open()
        try {
            runDesktopComposeUiTest(900, 600) {
                var consumed = false
                setContent {
                    Themed {
                        Box(Modifier.fillMaxSize().onKeyEvent { handleWindowKey(it, seed.model).also { used -> consumed = used } }) { OverviewPage(seed.model) }
                    }
                }
                waitUntil(timeoutMillis = 5_000) { !seed.model.overview.state.value.let { it.isLoading || it.monthLoading || it.annualLoading } }
                val refresh = onNodeWithContentDescription("刷新")
                refresh.requestFocus()
                refresh.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionLeft) } }
                monthLoaded(seed, "2026-11-01")
                waitForIdle()
                monthTitle("2026 年 11 月").assertExists()
                tab("趋势分析").performClick()
                onNodeWithTag(OverviewTags.MONTH_CONTROLS).assertDoesNotExist()
                refresh.requestFocus()
                consumed = true
                refresh.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionLeft) } }
                assertFalse(consumed)
                assertEquals("2026-11-01", seed.model.overview.state.value.month?.review?.monthStart)
            }
        } finally {
            seed.close()
        }
    }

    // MARK: 总览

    /** 三列、两列、一列的排法：间距 10、等高，三列时结果卡与近期趋势在中间一列上下排。 */
    @Test
    fun dashboardArrangesItsCardsByColumns() {
        DesktopSeed.open().use { seed ->
            runDesktopComposeUiTest(1500, 1400) {
                var width by mutableStateOf(1450.dp)
                setContent { Themed { Box(Modifier.width(width).fillMaxHeight()) { OverviewWorkbenchBody(seed.model, seed.workbench) } } }
                var result = onNodeWithTag(OverviewTags.RESULT).getBoundsInRoot()
                var preview = onNodeWithTag(OverviewTags.PREVIEW).getBoundsInRoot()
                var review = onNodeWithTag(OverviewTags.REVIEW_PREVIEW).getBoundsInRoot()
                // 参考图 desktop-dashboard-1450：第一行从 79.5 开始，列 494.5–955.5 / 965.5–1426。
                near(79.5.dp, result.top, "first row")
                near(494.5.dp, result.left, "second column")
                near(955.5.dp, result.right, "second column")
                near(965.5.dp, review.left, "third column")
                near(1426.dp, review.right, "third column")
                near(10.dp, preview.top - result.bottom, "gap in the middle column")
                near(review.bottom, preview.bottom, "equal heights")
                near(review.top, result.top, "same row")

                width = 900.dp
                waitForIdle()
                result = onNodeWithTag(OverviewTags.RESULT).getBoundsInRoot()
                preview = onNodeWithTag(OverviewTags.PREVIEW).getBoundsInRoot()
                review = onNodeWithTag(OverviewTags.REVIEW_PREVIEW).getBoundsInRoot()
                near(455.dp, result.left, "two columns: result on the right")
                near(24.dp, preview.left, "two columns: trend on the left")
                near(18.dp, preview.top - result.bottom, "two rows")
                near(review.bottom, preview.bottom, "equal heights")

                width = 640.dp
                waitForIdle()
                result = onNodeWithTag(OverviewTags.RESULT).getBoundsInRoot()
                preview = onNodeWithTag(OverviewTags.PREVIEW).getBoundsInRoot()
                review = onNodeWithTag(OverviewTags.REVIEW_PREVIEW).getBoundsInRoot()
                near(24.dp, result.left, "one column")
                near(616.dp, result.right, "one column")
                near(18.dp, preview.top - result.bottom, "between the rows")
                near(10.dp, review.top - preview.bottom, "inside a row")
                onNodeWithText("12月内完成的任务").assertExists()
            }
        }
    }

    /** 中间一列被拉高时按 SwiftUI `VStack` 分：先一半，高的那张不压缩，其余给第二张。 */
    @Test
    fun middleColumnSharesExtraHeight() = runDesktopComposeUiTest(900, 900) {
        var other by mutableStateOf(100.dp)
        setContent {
            Themed {
                OverviewRow(
                    2,
                    { m ->
                        StretchingStack(m, { Box(Modifier.testTag("a").fillMaxWidth().height(300.dp)) }, { Column(Modifier.testTag("b")) { Box(Modifier.height(200.dp)) } })
                    },
                    { m -> Column(m.testTag("other")) { Box(Modifier.height(other)) } },
                )
            }
        }
        fun heights() = listOf("a", "b", "other").map { onNodeWithTag(it).getBoundsInRoot().let { b -> b.bottom - b.top } }
        heights().let { (a, b, o) -> near(300.dp, a, "natural"); near(200.dp, b, "natural"); near(510.dp, o, "row") }
        other = 560.dp
        waitForIdle()
        heights().let { (a, b, _) -> near(300.dp, a, "not below natural"); near(250.dp, b, "takes the rest") }
        other = 710.dp
        waitForIdle()
        near(360.dp, onNodeWithTag("b").getBoundsInRoot().top, "half each")
        near(350.dp, heights()[1], "half each")
    }

    /** 月份读取失败、加载中、同期比较的三种样子，以及各个按钮。 */
    @Test
    fun dashboardStatesAndButtons() {
        DesktopSeed.open().use { seed ->
            val ready = seed.model.overview.state.value
            runDesktopComposeUiTest(700, 1600) {
                var state by mutableStateOf(ready)
                setContent { Themed { Section { OverviewDashboardSection(seed.model, seed.workbench, state, 1) } } }
                onNodeWithText("6 项").assertExists()
                onNodeWithText("较上月同期新增 6 项").assertExists()

                state = ready.copy(previousMonth = null, comparisonError = "示例错误")
                onNodeWithText("同期比较：示例错误").assertExists()
                state = ready.copy(errorMessage = "主快照错误")
                onNodeWithText("主快照错误").assertExists()
                assertEquals(0, count("展开趋势分析"))
                state = ready.copy(monthError = "月度数据加载失败")
                onNodeWithText("月度数据加载失败").assertExists()
                onNodeWithTag(OverviewTags.RESULT).assertDoesNotExist()
                button("重试").performClick()
                waitUntil(timeoutMillis = 5_000) { seed.model.overview.state.value.let { it !== ready && it.month != null && !it.monthLoading } }

                state = ready
                button("展开趋势分析").performClick()
                assertEquals(OverviewTab.TRENDS, seed.workbench.tab)
                button("查看完整复盘与分享").performClick()
                assertEquals(OverviewTab.REVIEW, seed.workbench.tab)
                runOnIdle { seed.workbench.setScope(OverviewScope.ALL_TIME) }
                button("任务统计").performClick()
                assertEquals(OverviewTab.TASKS, seed.workbench.tab)
                assertEquals(OverviewScope.SELECTED_MONTH, seed.workbench.selection.value.scope)
            }
        }
    }

    // MARK: 任务统计

    /** 「范围」换成自定义：没有月份条，多出起止日期；选了无效范围只显示错误，分享禁用。 */
    @Test
    fun customRangeAppliesOnlyOnDemand() {
        DesktopSeed.open().use { seed ->
            seed.show(OverviewTab.TASKS)
            runDesktopComposeUiTest(640, 900) {
                setContent { Themed { OverviewWorkbenchBody(seed.model, seed.workbench) } }
                onNodeWithTag(OverviewTags.MONTH_CONTROLS).assertExists()
                button("分享").assertIsEnabled()
                // 键盘：组合框上按 ↓ 切到下一项。
                val range = onNodeWithContentDescription("范围")
                range.requestFocus()
                range.performKeyInput { repeat(3) { pressKey(Key.DirectionDown) } }
                assertEquals(OverviewScope.CUSTOM, seed.workbench.selection.value.scope)
                waitUntil(timeoutMillis = 5_000) { !seed.model.overview.state.value.intervalLoading }
                waitForIdle()
                onNodeWithTag(OverviewTags.MONTH_CONTROLS).assertDoesNotExist()
                onNodeWithText("开始").assertExists()
                onNodeWithText("结束（含）").assertExists()
                onNodeWithText("2026-12-01 — 2026-12-14 · 指标较前一个等长周期").assertExists()
                onNodeWithText("12月1日–12月14日完成活动").assertExists()

                runOnIdle { seed.workbench.setDraftEnd(LocalDate.of(2026, 11, 1)) }
                onNodeWithText("12月1日–12月14日完成活动").assertExists()
                button("应用范围").performClick()
                waitForIdle()
                onNodeWithText("请选择 1 至 3660 天的有效日期范围").assertExists()
                assertEquals(0, count("12月1日–12月14日完成活动"), "范围无效时不显示上一次的结果")
                button("分享").assertIsNotEnabled()
            }
        }
    }

    /** 区间加载中、读取失败；没有完成的任务时不显示标题卡。 */
    @Test
    fun intervalStates() {
        DesktopSeed.open().use { seed ->
            seed.show(OverviewTab.TASKS)
            val ready = seed.model.overview.state.value
            runDesktopComposeUiTest(700, 2600) {
                var state by mutableStateOf(ready)
                setContent { Themed { Section { OverviewTasksSection(seed.model, seed.workbench, state, 1) } } }
                assertTrue(count("数据汇总") == 1 && count("状态分布") == 1 && count("完成时间分布") == 1 && count("12月完成活动") == 1)
                val titled = count("12月内完成的任务")
                state = ready.copy(interval = ready.interval?.copy(completedTitles = emptyList()))
                waitForIdle()
                assertEquals(titled - 1, count("12月内完成的任务"))
                state = ready.copy(intervalError = "时间范围数据加载失败")
                waitForIdle()
                onNodeWithText("时间范围数据加载失败").assertExists()
                button("分享").assertIsNotEnabled()
                assertEquals(0, count("数据汇总"))
                mainClock.autoAdvance = false // 转圈一直在动。
                state = ready.copy(intervalLoading = true)
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
                onNodeWithText("计算所选区间…").assertExists()
                button("分享").assertIsNotEnabled()
            }
        }
    }

    /** 「全部时间」：三张卡始终一列，「卡片排序」置顶后立即换位并保存。 */
    @Test
    fun allTimeCardsCanBeReordered() {
        DesktopSeed.open().use { seed ->
            seed.show(OverviewTab.TASKS)
            seed.workbench.setScope(OverviewScope.ALL_TIME)
            runDesktopComposeUiTest(1450, 1400) {
                setContent { Themed { OverviewWorkbenchBody(seed.model, seed.workbench) } }
                fun top(title: String) = onNodeWithText(title).getBoundsInRoot()
                assertTrue(top("今日概况").top < top("完成时间分布").top && top("完成时间分布").top < top("历史统计").top)
                near(top("今日概况").left, top("历史统计").left, "one column")
                button("卡片排序").performClick()
                waitForIdle()
                onNodeWithText("将「历史统计」置顶").performClick()
                waitForIdle()
                assertTrue(top("历史统计").top < top("今日概况").top && top("今日概况").top < top("完成时间分布").top)
                assertEquals("history,today,timeOfDay", seed.model.settings.string(OverviewStorage.TASK_ORDER_KEY))
            }
        }
    }

    // MARK: 趋势分析

    /** 最多两列，列间距 8、行间距 18；年度贡献的加载中、出错占一格，另一张卡仍在旁边；排序保存。 */
    @Test
    fun trendsUseATwoColumnGrid() {
        DesktopSeed.open().use { seed ->
            seed.show(OverviewTab.TRENDS)
            val ready = seed.model.overview.state.value
            runDesktopComposeUiTest(1450, 1600) {
                var state by mutableStateOf(ready)
                setContent { Themed { Section { OverviewTrendsSection(seed.model, seed.workbench, state, 3, 1402.dp) } } }
                fun at(title: String) = onNodeWithText(title).getBoundsInRoot()
                // 参考图 desktop-trends-1450：卡片 24–721 / 729–1426，第一行从 77 开始；标题在卡片里内缩 18。
                near((24 + 18).dp, at("活跃热力图").left, "first column")
                near((729 + 18).dp, at("每日完成").left, "second column")
                // 参考图 2× 下该行在 77 dp；此 1× 测试里 1.5 dp 的标题间距单独取整，卡片起点在 78 dp。
                near((78 + 18).dp, at("活跃热力图").top, "first row")
                near(at("活跃热力图").top, at("每日完成").top, "same row")
                assertTrue(at("每月趋势").top > at("活跃热力图").top)
                near(at("活跃热力图").left, at("专注时长").left, "last row starts in the first column")

                state = ready.copy(annualError = "年度错误", errorMessage = "主快照错误")
                waitForIdle()
                onNodeWithText("主快照错误").assertExists()
                onNodeWithText("年度错误").assertExists()
                assertEquals(0, count("活跃热力图"))
                assertEquals(1, count("每日完成"))

                state = ready
                waitForIdle()
                button("卡片排序").performClick()
                waitForIdle()
                onNodeWithText("将「专注时长」置顶").performClick()
                waitForIdle()
                near((24 + 18).dp, at("专注时长").left, "pinned card first")
                near((78 + 18).dp, at("专注时长").top, "pinned card first")
                assertEquals("focus,annual,daily,monthly,weekly", seed.model.settings.string(OverviewStorage.TREND_ORDER_KEY))
            }
        }
    }

    // MARK: 月度复盘

    /** 说明随月份变；没有数据时「导出与分享」禁用；出错可以重试；末尾比最后一块多一个 18 的间距。 */
    @Test
    fun reviewSectionStates() {
        DesktopSeed.open().use { seed ->
            seed.show(OverviewTab.REVIEW)
            val ready = seed.model.overview.state.value
            runDesktopComposeUiTest(900, 1400) {
                var state by mutableStateOf(ready)
                setContent { Themed { Section { OverviewReviewSection(seed.model, seed.workbench, state, 2) } } }
                button("导出与分享").assertIsEnabled()
                button("AI 配置").assertIsEnabled()
                onNodeWithText("AI 月度洞察").assertExists()
                onNodeWithText("本月进行中，数据统计到今天 · 指标按截止日期，活动按完成日期；逾期指标含放弃任务。").assertExists()
                // 参考图 desktop-review-1450：第一张卡从 154 开始，卡片标题内缩 18。
                // At 2× the border is at 154dp. Rounding the fractional header gaps at 1× adds 1px.
                near((155 + 18).dp, onNodeWithText("AI 月度洞察").getBoundsInRoot().top, "first card")

                state = ready.copy(month = null, monthError = "示例错误")
                waitForIdle()
                button("导出与分享").assertIsNotEnabled()
                onNodeWithText("示例错误").assertExists()
                val retry = button("重试").getBoundsInRoot()
                near(retry.bottom + 18.dp, onNodeWithTag(OverviewTags.CONTENT).getBoundsInRoot().bottom, "trailing spacing")

                runOnIdle { seed.workbench.changeMonth(-1) }
                monthLoaded(seed, "2026-11-01")
                waitForIdle()
                onNodeWithText("指标按截止日期，活动按完成日期；逾期指标含放弃任务。").assertExists()
                mainClock.autoAdvance = false // 转圈一直在动。
                state = ready.copy(monthLoading = true)
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
                onNodeWithText("加载复盘…").assertExists()
                button("导出与分享").assertIsNotEnabled()
            }
        }
    }

    /** 分区直接画进内容列（`OverviewWorkbenchBody` 的外框去掉滚动）。 */
    @Composable
    private fun Section(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
        Column(
            Modifier.padding(24.dp).testTag(OverviewTags.CONTENT).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            content = content,
        )
    }

    /** 自检图：带头部条的整页（参考图没有头部条）。 */
    @Test
    fun rendersPagesWithTheHeader() {
        DesktopSeed.open().use { seed ->
            for (tab in OverviewTab.entries) {
                seed.show(tab)
                val files = ReferenceShots.renderAll("frame-overview-${tab.rawValue}", 1070, 748, clock = OverviewShots.desktopClock) {
                    OverviewPageContent(seed.model, seed.workbench)
                }
                assertTrue(files.size == 4 && files.all { Files.size(it) > 10_000 })
            }
        }
    }
}
