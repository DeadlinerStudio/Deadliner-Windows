package com.deadliner.windows.ui.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.overview.cards.HeatmapCard
import com.deadliner.windows.ui.overview.cards.HeatmapMetrics
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 活跃热力图的格子按卡片内容宽铺满整行（Mac OverviewCharts.swift:36-39，8～22）。复核表 `desktop-trends-1450-*`：
 * 修复前网格拿不到滚动区的最小宽，格子总是 8，Mac 在 1450 宽的工作台里约 9.6。
 */
@OptIn(ExperimentalTestApi::class)
class HeatmapLayoutTest {
    /** 1 月 1 日到 12 月 14 日（与参考图同一年内天数）。 */
    private val days = (0 until 348).map { DayCount(LocalDate.of(2026, 1, 1).plusDays(it.toLong()).toString(), it % 5) }
    private val weeks = OverviewChartData.weeks(days).size

    /** 卡片宽 [card] 时第 200 天那一格的边长和最后一周那一格的右边（density 1，dp = px）。 */
    private fun measure(card: Int): Pair<Float, Float> {
        var result = 0f to 0f
        runDesktopComposeUiTest(card + 40, 400) {
            setContent {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    Box(Modifier.width(card.dp)) { HeatmapCard(days, emptyMap()) }
                }
            }
            val cell = onNodeWithContentDescription(OverviewDates.dayTooltip(days[200], 0)).getBoundsInRoot()
            val last = onNodeWithContentDescription(OverviewDates.dayTooltip(days.last(), 0)).getBoundsInRoot()
            result = (cell.right - cell.left).value to last.right.value
        }
        return result
    }

    @Test
    fun cellsFillTheCardWidthLikeMac() {
        for (card in listOf(1000, 800, 640)) {
            val content = card - 2 * OverviewMetrics.cardPadding.value.toInt()
            val expected = HeatmapMetrics.cell(content.dp, weeks).value
            val (cell, right) = measure(card)
            assertEquals(expected, cell, 1f, "card $card: cell")
            if (expected > HeatmapMetrics.minCell.value) {
                // 铺满：最后一列停在内容区右边缘以内，不需要横向滚动。
                assertTrue(right <= card - OverviewMetrics.cardPadding.value + 1, "card $card: last column ends at $right")
                assertTrue(right >= card - OverviewMetrics.cardPadding.value - expected, "card $card: grid does not fill the row ($right)")
            }
        }
        assertTrue(HeatmapMetrics.cell((1000 - 36).dp, weeks) > HeatmapMetrics.minCell)
    }

    @Test
    fun narrowCardsKeepTheMinimumCell() {
        assertEquals(HeatmapMetrics.minCell.value, measure(400).first, 1f)
    }

    /**
     * 铺满时不出现 1px 的滚动量（浮点误差会让网格比可见区宽 1px，悬停时冒出滚动条），放不下时可以横向滚动；实际高度总等于
     * 等高行查询的固有高度（125%、175% 缩放下卡片内边距不是整数像素，网格和外层以前各算各的格子大小）。
     * 宽度从放不下扫到铺满，含 100%～200% 缩放；是否放得下按代码的算法判断（内边距取整数像素）。
     */
    @Test
    fun fittedGridNeitherScrollsNorOutgrowsItsIntrinsicHeight() = runDesktopComposeUiTest(2100, 700) {
        var card by mutableStateOf(600)
        var scale by mutableStateOf(1f)
        var intrinsic = -1
        var actual = -2
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    Layout(content = { HeatmapCard(days, emptyMap()) }, modifier = Modifier.width(card.dp)) { measurables, constraints ->
                        val heatmap = measurables.single()
                        intrinsic = heatmap.minIntrinsicHeight(constraints.maxWidth)
                        val placeable = heatmap.measure(Constraints.fixedWidth(constraints.maxWidth))
                        actual = placeable.height
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
                }
            }
        }
        val range = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        var fitted = 0
        var scrolled = 0
        for (s in listOf(1f, 1.25f, 1.5f, 1.75f, 2f)) {
            for (width in (560..640) + (643..1000 step 3)) {
                scale = s
                card = width
                waitForIdle()
                val padding = (OverviewMetrics.cardPadding.value * s).roundToInt()
                val viewport = ((width * s).roundToInt() - 2 * padding) / s
                val fits = HeatmapMetrics.width(HeatmapMetrics.minCell, weeks).value <= viewport
                val max = onNode(range).fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].maxValue()
                if (fits) {
                    fitted++
                    assertEquals(0f, max, "scale $s card $width: fitted grid must not scroll")
                } else {
                    scrolled++
                    assertTrue(max > 0f, "scale $s card $width: a grid that does not fit must scroll")
                }
                assertEquals(intrinsic, actual, "scale $s card $width: intrinsic vs measured height")
            }
        }
        assertTrue(fitted > 0 && scrolled > 0, "sweep covers both sides of the threshold ($fitted fitted, $scrolled scrolled)")
    }
}
