package com.deadliner.windows.ui.overview.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.focusVisual

/**
 * 日期轴的柱状图：完成活动（按天）、专注时长（按天或按月）（overview-page §10.5、§10.13）。每个值占一个等宽的槽，柱宽 0.7 × 槽宽
 * （很长的范围里至少 1 个物理像素）。没有值时只占位。
 *
 * @param ticks X 刻度：槽的下标 → 标签，在槽的左缘画虚线，标签从刻度右边 4 开始。完成活动由 [chartDateTicks] 换算，专注时长每 ⌈n/6⌉ 个一个。
 * 与前一个标签重叠、或伸出图表框的标签不画。
 * @param yLabel Y 刻度的文字；默认 [ChartAxis.label]，专注时长传 `FocusTexts.compact`（值为分钟）。
 * @param barAlpha 每根柱的不透明度（专注时长悬停时其余柱 0.45）。
 * @param onHover 鼠标移动（专注时长）。
 * @param onSelect 按下或拖动时选中的下标（完成活动的 `chartXSelection`，松开后保留，gaps §3.4 N2）；点在绘图区左右两边之外为 null，
 * 拖出去时停在头尾。传了它图表就能用 Tab 聚焦，← / → 换一天、Home / End 到头尾（Windows 加的键盘操作，Mac 只能用鼠标）。
 * @param selectedIndex 当前选中的下标，只给键盘操作用；图上没有选中标记（同 Mac）。
 */
@Composable
fun DayBarChart(
    values: List<Double>,
    ticks: List<Pair<Int, String>>,
    color: Color,
    height: Dp,
    corner: Dp,
    modifier: Modifier = Modifier,
    gradient: Boolean = false,
    yLabel: ((Double) -> String)? = null,
    barAlpha: (Int) -> Float = { 1f },
    onHover: ((ChartHover?) -> Unit)? = null,
    onSelect: ((Int?) -> Unit)? = null,
    selectedIndex: Int? = null,
) {
    val frame = modifier.fillMaxWidth().height(height)
    if (values.isEmpty()) {
        Spacer(frame)
        return
    }
    val style = ChartStyle.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(CHART_TEXT_CACHE)
    val axis = niceAxis(values.max())
    val yAxis = ChartYAxis.measure(axis, measurer, style.axisLabel, yLabel ?: axis::label)
    val labels = ticks.map { (index, label) -> index to measurer.measure(label, style.axisLabel, softWrap = false, maxLines = 1) }
    val geometryOf = { width: Float -> yAxis.geometry(width, with(density) { height.toPx() }, density, null) }

    val hover = if (onHover == null) {
        Modifier
    } else {
        Modifier.chartHover(listOf(values, axis), onHover) { width, x ->
            val geometry = geometryOf(width)
            geometry.bandAt(x, values.size)?.let { ChartHover(it, geometry.bandCenter(it, values.size), geometry) }
        }
    }
    val selection = if (onSelect == null) Modifier else Modifier.daySelection(values.size, selectedIndex, geometryOf, onSelect)
    Canvas(frame.then(hover).then(selection)) {
        val geometry = yAxis.geometry(size.width, size.height, this, null)
        yAxis.draw(this, geometry, style)
        var occupied = 0f
        for ((index, label) in labels) {
            val tick = geometry.bandLeft(index, values.size)
            drawVerticalGrid(geometry, tick, style)
            val x = tick + ChartMetrics.dateLabelGap.toPx()
            if (x < occupied || x + label.size.width > size.width) continue
            drawXLabel(geometry, label, x)
            occupied = x + label.size.width
        }
        val barWidth = (geometry.bandWidth(values.size) * ChartMetrics.BAR_RATIO).coerceAtLeast(1f)
        values.forEachIndexed { i, value ->
            if (value <= 0) return@forEachIndexed
            val center = geometry.bandCenter(i, values.size)
            val rect = Rect(center - barWidth / 2, geometry.y(value, axis), center + barWidth / 2, geometry.plot.bottom)
            drawBar(rect, corner.toPx(), if (gradient) macGradient(color, rect.top, rect.bottom) else SolidColor(color), barAlpha(i))
        }
    }
}

@Composable
private fun Modifier.daySelection(count: Int, selected: Int?, geometryOf: (Float) -> ChartGeometry, onSelect: (Int?) -> Unit): Modifier {
    val geometryAt by rememberUpdatedState(geometryOf)
    val select by rememberUpdatedState(onSelect)
    val days by rememberUpdatedState(count)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    return this
        .focusVisual(focused, LocalPalette.current.onSurface)
        .onKeyEvent { event ->
            val target = selectionKeyTarget(event, count, selected) ?: return@onKeyEvent false
            if (event.type == KeyEventType.KeyDown && target != selected) onSelect(target)
            true
        }
        .focusable(interactionSource = source)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val width = size.width.toFloat()
                select(geometryAt(width).bandAt(down.position.x, days))
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val geometry = geometryAt(width)
                    select(geometry.bandAt(change.position.x.coerceIn(geometry.plot.left, geometry.plot.right), days))
                }
            }
        }
}

/** 键盘换一天：没有选中时 ← 从最后一天、→ 从第一天开始；到头不动（仍消费）。不是这几个键、或带修饰键（Ctrl+← 是翻月）时为 null。 */
private fun selectionKeyTarget(event: KeyEvent, count: Int, selected: Int?): Int? {
    if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed) return null
    return when (event.key) {
        Key.DirectionLeft -> (selected ?: count) - 1
        Key.DirectionRight -> (selected ?: -1) + 1
        Key.MoveHome -> 0
        Key.MoveEnd -> count - 1
        else -> return null
    }.coerceIn(0, count - 1)
}
