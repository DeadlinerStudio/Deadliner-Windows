package com.deadliner.windows.ui.overview.cards

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.DeadlinerScrollbar
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import com.deadliner.windows.ui.overview.OverviewHoverBubble
import com.deadliner.windows.ui.overview.OverviewMetrics
import com.deadliner.windows.ui.overview.charts.CHART_TEXT_CACHE
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 活跃热力图（Mac `OverviewHeatmapCard`，OverviewCharts.swift:6-126；overview-cards §4.2、overview-page §10.12）。
 * [days] 今年 1 月 1 日到今天，[focus] 每天的专注秒数（键 `yyyy-MM-dd`，悬停用）。格子 8～22 随宽度变，放不下时横向滚动。
 * [contentWidth] 是工作台算好的卡片内容宽（列宽 − 36）：只在没有宽度约束时用；平时（包括等高行查询固有高度）按实际宽度算。
 */
@Composable
fun HeatmapCard(
    days: List<DayCount>,
    focus: Map<String, Long>,
    modifier: Modifier = Modifier,
    title: String = tr("活跃热力图"),
    contentWidth: Dp? = null,
) {
    OverviewCard(title, modifier, subtitle = if (days.isEmpty()) null else trGrouped("%lld 天内", days.size)) {
        if (days.isEmpty()) {
            OverviewEmptyChart()
            return@OverviewCard
        }
        Heatmap(days, focus, contentWidth ?: HeatmapMetrics.unboundedWidth)
        HeatmapLegend()
    }
}

internal object HeatmapMetrics {
    val gap = 3.dp
    val labelWidth = 18.dp
    val monthRow = 12.dp
    val minCell = 8.dp
    val maxCell = 22.dp

    /** Mac 测出宽度之前的初值；只在宽度没有约束时用。 */
    val unboundedWidth = 400.dp

    fun cell(width: Dp, weeks: Int): Dp = ((width - labelWidth - gap * weeks) / maxOf(1, weeks)).coerceIn(minCell, maxCell)

    /** 月份行 + 7 行格子。 */
    fun height(cell: Dp): Dp = monthRow + (gap + cell) * 7

    fun width(cell: Dp, weeks: Int): Dp = labelWidth + (gap + cell) * weeks

    /** 第 [week] 列第 [day] 行格子的左上角（相对网格）。 */
    fun left(cell: Dp, week: Int): Dp = labelWidth + gap + (cell + gap) * week

    fun top(cell: Dp, day: Int): Dp = monthRow + gap + (cell + gap) * day

    /** 格子颜色：没有日期透明，0 为 `onSurface × 0.07`，否则主色 0.25～1。 */
    fun color(t: DeadlinerPalette, count: Int?, peak: Int): Color = when {
        count == null -> Color.Transparent
        count <= 0 -> t.onSurface.opacity(0.07f)
        else -> t.primary.opacity(0.25f + 0.75f * count / peak)
    }
}

/** 悬停的格子（第几周、第几行）。 */
private data class HeatmapCell(val week: Int, val day: Int)

/**
 * 网格加悬停气泡。滚动区比内容区左右各宽一个卡片内边距：放不下时格子一直画到卡片边缘（Mac 的滚动区不裁剪，参考图 640 宽里
 * 最后一列伸进了内边距），静止时的位置不变。气泡画在滚动区外面，顶部两行的气泡不会被裁掉。
 */
@Composable
private fun Heatmap(days: List<DayCount>, focus: Map<String, Long>, unboundedWidth: Dp) {
    val weeks = remember(days) { OverviewChartData.weeks(days) }
    val scroll = rememberScrollState()
    var hovered by remember(days) { mutableStateOf<HeatmapCell?>(null) }
    val area = remember { MutableInteractionSource() }
    Layout(
        contents = listOf(
            {
                // 把滚动区的最小宽（可见宽 + 两侧内边距）传给网格，格子按它铺满整行；Box 默认把最小约束清零，格子就总是 8。
                Box(Modifier.hoverable(area).horizontalScroll(scroll), propagateMinConstraints = true) {
                    HeatmapGrid(weeks, focus, hovered, onHover = { hovered = it })
                }
            },
            { HeatmapScrollbar(scroll, area) },
            {
                hovered?.let { weeks.getOrNull(it.week)?.get(it.day) }?.let { day ->
                    val info = OverviewChartData.heatmapHover(day, focus[day.date] ?: 0)
                    OverviewHoverBubble(info.title, info.lines)
                }
            },
        ),
        modifier = Modifier.fillMaxWidth(),
        measurePolicy = remember(days, unboundedWidth, scroll) {
            HeatmapPolicy(weeks.size, unboundedWidth, scroll) { hovered }
        },
    )
}

private class HeatmapPolicy(
    private val weeks: Int,
    private val unboundedWidth: Dp,
    private val scroll: ScrollState,
    private val hovered: () -> HeatmapCell?,
) : MultiContentMeasurePolicy {
    override fun MeasureScope.measure(measurables: List<List<Measurable>>, constraints: Constraints): MeasureResult {
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else unboundedWidth.roundToPx()
        val bleed = OverviewMetrics.cardPadding.roundToPx()
        val grid = measurables[0].single().measure(Constraints.fixedWidth(width + bleed * 2))
        val bar = measurables[1].firstOrNull()?.measure(Constraints.fixedWidth(width))
        val bubble = measurables[2].firstOrNull()?.measure(Constraints())
        val cell = HeatmapMetrics.cell(width.toDp(), weeks)
        return layout(width, grid.height) {
            grid.place(-bleed, 0)
            bar?.place(0, grid.height + SCROLLBAR_GAP.roundToPx())
            val at = hovered()
            if (bubble == null || at == null) return@layout
            // 前 3 周左对齐、最后 3 周右对齐、其余居中；底边在格子上方 4。
            val left = HeatmapMetrics.left(cell, at.week).toPx() - scroll.value
            val x = when {
                at.week < 3 -> left
                at.week >= weeks - 3 -> left + cell.toPx() - bubble.width
                else -> left + (cell.toPx() - bubble.width) / 2
            }
            val y = HeatmapMetrics.top(cell, at.day).toPx() - 4.dp.toPx() - bubble.height
            // 滚动之后气泡不伸出卡片左右边缘。
            bubble.place(x.roundToInt().coerceIn(-bleed, maxOf(-bleed, width + bleed - bubble.width)), y.roundToInt(), zIndex = 1f)
        }
    }

    private fun Density.gridHeight(width: Int): Int {
        val available = if (width == Constraints.Infinity) unboundedWidth else width.toDp()
        return ceil(HeatmapMetrics.height(HeatmapMetrics.cell(available, weeks)).toPx()).toInt()
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int) = 0

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int) = unboundedWidth.roundToPx()

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) = gridHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) = gridHeight(width)
}

/** 网格本身（左右各带一个卡片内边距）。横向滚动把可见宽放在最小宽里，据此算格子大小。 */
@Composable
private fun HeatmapGrid(weeks: List<List<DayCount?>>, focus: Map<String, Long>, hovered: HeatmapCell?, onHover: (HeatmapCell?) -> Unit) {
    val t = LocalPalette.current
    val measurer = rememberTextMeasurer(CHART_TEXT_CACHE)
    val labelStyle = DeadlinerType.caption.copy(fontSize = 9.sp, color = t.onSurfaceVariant).withLineHeight(HeatmapMetrics.monthRow)
    val months = weeks.indices.map { measurer.measure(OverviewChartData.monthLabel(weeks, it), labelStyle, softWrap = false, maxLines = 1) }
    val weekdays = DeadlinerDateMath.weekdayHeaders().map { measurer.measure(it, labelStyle, softWrap = false, maxLines = 1) }
    val peak = maxOf(1, weeks.maxOfOrNull { week -> week.maxOf { it?.completed ?: 0 } } ?: 0)
    val currentHover by rememberUpdatedState(onHover)
    val currentWeeks by rememberUpdatedState(weeks)
    // 测量时写、绘制和命中时读；格子大小一变，网格的大小也变，会重画。
    val frame = remember { object { var cell = HeatmapMetrics.minCell } }

    Layout(
        // 每天一个只有无障碍说明的节点（Mac 每格一个 accessibilityLabel）。
        content = {
            for (week in weeks) for (day in week) {
                val label = day?.let { OverviewDates.dayTooltip(it, focus[it.date] ?: 0) }
                Spacer(if (label == null) Modifier else Modifier.semantics { contentDescription = label })
            }
        },
        modifier = Modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val cell = if (event.type == PointerEventType.Exit) null else hitCell(event.changes.first().position, frame.cell, currentWeeks)
                        currentHover(cell)
                    }
                }
            }
            .drawBehind {
                val cell = frame.cell
                val bleed = OverviewMetrics.cardPadding.roundToPx().toFloat()
                months.forEachIndexed { w, text -> drawLeading(text, bleed + HeatmapMetrics.left(cell, w).toPx(), 0f, HeatmapMetrics.monthRow.toPx()) }
                for (d in 0 until 7 step 2) drawLeading(weekdays[d], bleed, HeatmapMetrics.top(cell, d).toPx(), cell.toPx())
                weeks.forEachIndexed { w, week ->
                    week.forEachIndexed { d, day ->
                        if (day != null) drawCell(cellRect(cell, w, d), HeatmapMetrics.color(t, day.completed, peak))
                    }
                }
                // 描边骑在边线上，最后画，盖在旁边的格子上面。
                if (hovered != null) drawCell(cellRect(cell, hovered.week, hovered.day), t.onSurface.opacity(0.6f), Stroke(1.2.dp.toPx()))
            },
        measurePolicy = MeasurePolicy { measurables, constraints ->
            // 可见宽与 HeatmapPolicy 相同（整数像素的内边距），两边算出的格子一样大，等高行的固有高度、气泡位置都对得上。
            val bleed = OverviewMetrics.cardPadding.roundToPx()
            val viewport = (constraints.minWidth - bleed * 2).toDp()
            val cell = HeatmapMetrics.cell(viewport, weeks.size)
            frame.cell = cell
            // 放得下时正好是最小宽：按浮点算出的宽度可能多 1px，滚动区就会有 1px 的滚动量，悬停时冒出滚动条。
            val fits = HeatmapMetrics.width(HeatmapMetrics.minCell, weeks.size) <= viewport
            val width = if (fits) constraints.minWidth else maxOf(constraints.minWidth, ceil(HeatmapMetrics.width(cell, weeks.size).toPx()).toInt() + bleed * 2)
            val cells = measurables.mapIndexed { i, measurable ->
                val rect = cellRect(cell, i / 7, i % 7)
                rect to measurable.measure(Constraints.fixed(rect.width.roundToInt(), rect.height.roundToInt()))
            }
            layout(width, ceil(HeatmapMetrics.height(cell).toPx()).toInt()) {
                for ((rect, placeable) in cells) placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
            }
        },
    )
}

/** 一格在网格里的位置（px，含左侧内边距；内边距取整数像素，与 HeatmapPolicy 放网格的偏移一致）；边缘对齐到物理像素，小格子也清楚。 */
private fun Density.cellRect(cell: Dp, week: Int, day: Int): Rect {
    val left = OverviewMetrics.cardPadding.roundToPx() + HeatmapMetrics.left(cell, week).toPx()
    val top = HeatmapMetrics.top(cell, day).toPx()
    val side = cell.toPx()
    return Rect(left.roundToInt().toFloat(), top.roundToInt().toFloat(), (left + side).roundToInt().toFloat(), (top + side).roundToInt().toFloat())
}

/** 指针在哪一天的格子上；格子之间的空隙和没有日期的格子为 null。 */
private fun Density.hitCell(position: Offset, cell: Dp, weeks: List<List<DayCount?>>): HeatmapCell? {
    val pitch = (cell + HeatmapMetrics.gap).toPx()
    val x = position.x - OverviewMetrics.cardPadding.roundToPx() - (HeatmapMetrics.labelWidth + HeatmapMetrics.gap).toPx()
    val y = position.y - (HeatmapMetrics.monthRow + HeatmapMetrics.gap).toPx()
    if (x < 0 || y < 0) return null
    val at = HeatmapCell((x / pitch).toInt(), (y / pitch).toInt())
    if (x - at.week * pitch >= cell.toPx() || y - at.day * pitch >= cell.toPx()) return null
    return at.takeIf { weeks.getOrNull(it.week)?.getOrNull(it.day) != null }
}

private fun DrawScope.drawCell(rect: Rect, color: Color, style: DrawStyle = Fill) =
    drawRoundRect(color, rect.topLeft, rect.size, CornerRadius(rect.width / 4), style)

/** 9pt 的标签：左对齐，在 [height] 高里竖直居中，可以伸出自己的格子。 */
private fun DrawScope.drawLeading(text: TextLayoutResult, x: Float, top: Float, height: Float) =
    drawText(text, topLeft = Offset(x, top + (height - text.size.height) / 2))

private val SCROLLBAR_GAP = 4.dp

/** 叠在网格与图例之间的横向滚动条：放不下、且指针在网格或滚动条上（或正在滚动）时才出现，静止时不画（同参考图）。 */
@Composable
private fun HeatmapScrollbar(scroll: ScrollState, area: MutableInteractionSource) {
    if (scroll.maxValue <= 0 || scroll.maxValue == Int.MAX_VALUE) return
    val bar = remember { MutableInteractionSource() }
    val overArea by area.collectIsHoveredAsState()
    val overBar by bar.collectIsHoveredAsState()
    val dragged by bar.collectIsDraggedAsState()
    val visible = overArea || overBar || dragged || scroll.isScrollInProgress
    val reduce = LocalReduceMotion.current
    val alpha by animateFloatAsState(
        if (visible) 1f else 0f,
        tween(if (reduce) 0 else if (visible) DeadlinerScrollbar.FADE_IN_MILLIS else DeadlinerScrollbar.FADE_OUT_MILLIS),
        label = "heatmapScrollbar",
    )
    HorizontalScrollbar(rememberScrollbarAdapter(scroll), Modifier.graphicsLayer { this.alpha = alpha }, interactionSource = bar)
}

/** 「少 ▢▢▢▢▢ 多」，右对齐；方块按 peak = 4 的 0～4 级。 */
@Composable
private fun HeatmapLegend() {
    val t = LocalPalette.current
    val style = DeadlinerType.caption2.withLineHeight(DeadlinerType.captionLineHeight)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp, Alignment.End), Alignment.CenterVertically) {
        Text(tr("少"), style = style, color = t.onSurfaceVariant)
        for (level in 0..4) Spacer(Modifier.size(10.dp).background(HeatmapMetrics.color(t, level, 4), RoundedCornerShape(2.dp)))
        Text(tr("多"), style = style, color = t.onSurfaceVariant)
    }
}
