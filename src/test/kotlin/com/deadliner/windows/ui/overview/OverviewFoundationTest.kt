package com.deadliner.windows.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.HistoryCounts
import com.deadliner.windows.stores.OverviewTab
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.BusyLabel
import com.deadliner.windows.ui.components.DeadlinerCheckBox
import com.deadliner.windows.ui.components.DropDownButton
import com.deadliner.windows.ui.components.LabeledComboBox
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 05 阶段 0 的共享部分：卡片、等高行、网格、页面外框与概览页的接线、`desktop-*` 的种子数据，以及自检图。 */
@OptIn(ExperimentalTestApi::class)
class OverviewFoundationTest {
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

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize()) { content() } }
        }
    }

    private fun near(expected: Dp, actual: Dp, message: String) =
        assertTrue(abs(expected.value - actual.value) <= 0.6f, "$message: expected $expected, was $actual")

    /** 一行里矮的卡片拉到最高的一张那么高；单列时各按自己的高度。 */
    @Test
    fun rowCardsShareTheTallestHeight() = runDesktopComposeUiTest(800, 600) {
        var columns by mutableStateOf(2)
        setContent {
            Themed {
                OverviewRow(
                    columns,
                    { m -> OverviewCard("a", m.testTag("a")) { Box(Modifier.height(60.dp)) } },
                    { m -> OverviewCard("b", m.testTag("b")) { Box(Modifier.height(160.dp)) } },
                )
            }
        }
        var a = onNodeWithTag("a").getBoundsInRoot()
        var b = onNodeWithTag("b").getBoundsInRoot()
        // 18 + 16 + 14 + 160 + 18
        near(226.dp, b.bottom - b.top, "tallest card")
        near(b.bottom - b.top, a.bottom - a.top, "equal heights")
        near(10.dp, b.left - a.right, "gap")
        near(b.right - b.left, a.right - a.left, "equal widths")
        columns = 1
        waitForIdle()
        a = onNodeWithTag("a").getBoundsInRoot()
        b = onNodeWithTag("b").getBoundsInRoot()
        near(126.dp, a.bottom - a.top, "natural height in one column")
        near(10.dp, b.top - a.bottom, "vertical gap")
        near(800.dp, a.right - a.left, "full width")
    }

    /** 最后一行不满时卡片不变宽；列间距 8，行间距 18。 */
    @Test
    fun gridKeepsTheWidthOfTheLastCard() = runDesktopComposeUiTest(800, 600) {
        setContent {
            Themed {
                OverviewGrid(2, listOf(40, 80, 30).mapIndexed { i, h -> { m -> OverviewCard("$i", m.testTag("card$i")) { Box(Modifier.height(h.dp)) } } })
            }
        }
        val cards = List(3) { onNodeWithTag("card$it").getBoundsInRoot() }
        near(396.dp, cards[0].right - cards[0].left, "column width")
        near(8.dp, cards[1].left - cards[0].right, "column gap")
        near(cards[1].bottom, cards[0].bottom, "equal heights in a row")
        near(18.dp, cards[2].top - cards[0].bottom, "row gap")
        near(cards[0].right, cards[2].right, "last card keeps the column width")
    }

    /** 分区切换在头部条整宽里居中，不受两边内容宽度影响。 */
    @Test
    fun headerCentresItsMiddleContent() = runDesktopComposeUiTest(900, 200) {
        setContent {
            Themed {
                PageHeader("概览", center = { Box(Modifier.width(200.dp).height(28.dp).testTag("center")) }) {
                    Box(Modifier.width(120.dp).height(28.dp))
                }
            }
        }
        val center = onNodeWithTag("center").getBoundsInRoot()
        near(450.dp, (center.left + center.right) / 2, "horizontal centre")
    }

    /** `header = null`（`desktop-*` 的写法）：主体从 y = 0 开始，氛围光也从顶边开始。 */
    @Test
    fun scaffoldWithoutHeaderStartsAtTheTop() = runDesktopComposeUiTest(900, 400) {
        setContent {
            Themed { PageScaffold(header = null, atmosphereTone = Color.Red) { Box(Modifier.width(10.dp).height(10.dp).testTag("body")) } }
        }
        near(0.dp, onNodeWithTag("body").getBoundsInRoot().top, "body")
        val top = onNodeWithTag("body").captureToImage().toPixelMap()[5, 1]
        assertTrue(top.red - top.green > 0.02f, "atmosphere at the top edge: $top")
    }

    /** 页面显示时注册翻月快捷键、离开后清除；刷新信号变化会重新读取。 */
    @Test
    fun overviewPageRegistersMonthStepAndFollowsTheRefreshTick() {
        val seed = DesktopSeed.open()
        try {
            runDesktopComposeUiTest(900, 600) {
                var shown by mutableStateOf(true)
                setContent { Themed { if (shown) OverviewPage(seed.model) } }
                waitForIdle()
                val step = assertNotNull(seed.model.overviewMonthStep)
                assertFalse(step(1), "本月时不能往后翻")
                assertTrue(step(-1))
                waitUntil(timeoutMillis = 5_000) { seed.model.overview.state.value.month?.review?.monthStart == "2026-11-01" }
                waitUntil(timeoutMillis = 5_000) { !seed.model.overview.state.value.isLoading }

                val before = seed.model.overview.state.value
                runOnIdle { seed.model.onActivated() }
                waitUntil(timeoutMillis = 5_000) { seed.model.overview.state.value.let { it !== before && !it.isLoading && it.month != null } }

                shown = false
                waitForIdle()
                assertEquals(null, seed.model.overviewMonthStep)
            }
        } finally {
            seed.close()
        }
    }

    /** 种子数据与参考图上的数字一致（shots05 §1.2；2026-12-14 重新导出的 `desktop-*`：完成时机按时 4、逾期 2），四类数据都已就绪。 */
    @Test
    fun desktopSeedMatchesTheReferenceNumbers() {
        DesktopSeed.open().use { seed ->
            val state = seed.model.overview.state.value
            assertFalse(state.isLoading || state.monthLoading || state.intervalLoading || state.annualLoading)
            val month = assertNotNull(state.month)
            assertEquals("2026-12-01", month.review.monthStart)
            assertEquals(12, month.review.totalTasks)
            assertEquals(6, month.review.completedTasks)
            assertEquals(6, month.review.overdueTasks)
            assertEquals(50.0, month.review.completionRate)
            assertEquals(null, month.review.averageCompletionMinutes)
            assertEquals(HistoryCounts(completed = 6, pending = 6, abandoned = 0, overdue = 2), month.distribution)
            assertEquals(
                mapOf(CompletionTiming.ON_TIME to 4, CompletionTiming.LATE to 2),
                state.monthTiming.filterValues { it > 0 },
            )
            assertEquals("较上月同期新增 6 项", seed.workbench.comparison(month, assertNotNull(state.previousMonth)).text)
            assertEquals(348, state.annual.size, "12 月 14 日是第 348 天")
            assertEquals(31, assertNotNull(state.interval).daily.size)
            assertEquals(listOf("2026-11-17", "2026-11-24", "2026-12-01", "2026-12-08"), state.weekly.takeLast(4).map { it.date })
            assertTrue(seed.model.insight.state.value.monthInProgress)
            seed.show(OverviewTab.REVIEW)
            assertEquals(OverviewTab.REVIEW, seed.workbench.tabState.value)
        }
    }

    @Test
    fun retryButtonOfTheErrorCallsBack() = runDesktopComposeUiTest(400, 200) {
        var retries = 0
        setContent { Themed { OverviewError("示例错误", { retries++ }) } }
        onNodeWithText("重试").performClick()
        assertEquals(1, retries)
    }

    /** 自检图（没有参考图）：05 的公共控件与卡片外观。 */
    @Test
    fun rendersComponentGallery() {
        val files = ReferenceShots.renderAll("frame-overview-components", 900, 620) {
            val t = LocalPalette.current
            val c = OverviewColors.current
            PageScaffold(header = {
                PageHeader(Page.OVERVIEW.title, center = { Text("center", style = DeadlinerType.callout, color = t.onSurfaceVariant) }) {
                    DropDownButton(tr("卡片排序"), { emptyList() })
                }
            }, atmosphereTone = t.primary) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        DeadlinerCheckBox(true, {}, tr("显示逾期"), textStyle = DeadlinerType.caption)
                        DeadlinerCheckBox(false, {}, tr("显示逾期"))
                        DeadlinerCheckBox(true, {}, tr("显示逾期"), enabled = false)
                        LabeledComboBox(tr("范围"), listOf(Segment(0, tr("所选月")), Segment(1, tr("全部时间"))), 0, {}, Modifier.background(t.groupBg))
                        BusyLabel(tr("加载同期数据…"))
                    }
                    OverviewRow(
                        3,
                        { m ->
                            OverviewCard(tr("今日概况"), m) {
                                Row(Modifier.fillMaxWidth()) {
                                    OverviewBigNumber(tr("已完成"), "12", c.completed, Modifier.weight(1f))
                                    OverviewBigNumber(tr("逾期"), "3", c.overdue, Modifier.weight(1f))
                                    OverviewBigNumber(tr("专注时长"), "1.5h", c.focus, Modifier.weight(1f))
                                }
                            }
                        },
                        { m -> OverviewCard(tr("每日完成"), m, subtitle = tr("近 7 天")) { OverviewEmptyChart() } },
                        { m -> OverviewCard(tr("每月趋势"), m) { OverviewError("示例错误", {}) } },
                    )
                    OverviewHoverBubble("12月8日", listOf("6", "3"))
                    OverviewLoading(tr("加载月份…"), minHeight = 120.dp)
                }
            }
        }
        assertEquals(4, files.size)
    }
}
