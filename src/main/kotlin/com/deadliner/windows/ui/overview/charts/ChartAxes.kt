package com.deadliner.windows.ui.overview.charts

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt

// 各图表共用的绘制：网格线、坐标轴文字、柱（overview-page §10.2–10.6）。坐标都是图表框里的 px。
// 文字按**基线**定位，不按行框，换字体（Segoe UI、中文回退）时数字仍对准网格线。

/** 量自参考图的基线位置（`desktop-trends-1450`）。 */
private object ChartBaselines {
    /** Y 标签的基线在网格线下 4：11pt 数字的墨迹高 8，上下居中。 */
    val yLabel = 4.dp

    /** X 标签的基线在绘图区底边下 15。 */
    val xLabel = 15.dp
}

/** Y 轴的范围、刻度和量好的刻度文字。 */
internal class ChartYAxis(val axis: ChartAxis, private val labels: List<TextLayoutResult>) {
    private val labelWidth: Float get() = labels.maxOfOrNull { it.size.width }?.toFloat() ?: 0f

    fun geometry(width: Float, height: Float, density: Density, legendSpacing: Dp?): ChartGeometry =
        ChartGeometry.of(width, height, labelWidth, density, legendSpacing)

    /** 每个刻度一条横向实线，标签在绘图区右边。 */
    fun draw(scope: DrawScope, geometry: ChartGeometry, style: ChartStyle) = with(scope) {
        axis.ticks.forEachIndexed { i, tick ->
            val y = geometry.y(tick, axis)
            val line = crisp(y)
            drawLine(style.grid, Offset(geometry.plot.left, line), Offset(geometry.plot.right, line), ChartStyle.HAIRLINE_PX)
            labels.getOrNull(i)?.let { drawTextAtBaseline(it, geometry.labelX, y + ChartBaselines.yLabel.toPx()) }
        }
    }

    companion object {
        fun measure(axis: ChartAxis, measurer: TextMeasurer, style: TextStyle, label: (Double) -> String = axis::label) =
            ChartYAxis(axis, axis.ticks.map { measurer.measure(label(it), style, softWrap = false, maxLines = 1) })
    }
}

/** 1 物理像素的线画在一整行（列）像素上；不取整时会被抗锯齿拆成两行浅色。 */
internal fun crisp(position: Float): Float = (position - 0.5f).roundToInt() + 0.5f

internal fun DrawScope.drawTextAtBaseline(text: TextLayoutResult, x: Float, baseline: Float) =
    drawText(text, topLeft = Offset(x, baseline - text.firstBaseline))

/** 竖虚线：从绘图区顶画到 X 轴区底。 */
internal fun DrawScope.drawVerticalGrid(geometry: ChartGeometry, x: Float, style: ChartStyle) {
    val line = crisp(x)
    drawLine(
        style.grid,
        Offset(line, geometry.plot.top),
        Offset(line, geometry.axisBand.bottom),
        ChartStyle.HAIRLINE_PX,
        pathEffect = ChartStyle.dash(this),
    )
}

/**
 * 类别 X 轴：类别带的边界（N + 1 条）画竖虚线，标签在带内居中。
 * 标签比类别带宽时每隔几个显示一个（从第一个起），互不重叠（Swift Charts 也会自动隐藏，具体规则未实测）。
 */
internal fun DrawScope.drawCategoryAxis(geometry: ChartGeometry, labels: List<TextLayoutResult>, style: ChartStyle) {
    for (i in 0..labels.size) drawVerticalGrid(geometry, geometry.bandLeft(i, labels.size), style)
    val every = labelStride(labels.maxOfOrNull { it.size.width }?.toFloat() ?: 0f, geometry.bandWidth(labels.size))
    labels.forEachIndexed { i, label ->
        if (i % every == 0) drawXLabel(geometry, label, geometry.bandCenter(i, labels.size) - label.size.width / 2f)
    }
}

internal fun labelStride(widest: Float, band: Float): Int = if (band <= 0f) 1 else ceil(widest / band).toInt().coerceAtLeast(1)

internal fun DrawScope.drawXLabel(geometry: ChartGeometry, label: TextLayoutResult, x: Float) =
    drawTextAtBaseline(label, x, geometry.plot.bottom + ChartBaselines.xLabel.toPx())

/** 一根柱（或堆叠的一段）：[corner] 只圆顶端两角，底端是直角；矮柱、窄柱的圆角收小。 */
internal fun DrawScope.drawBar(rect: Rect, corner: Float, brush: Brush, alpha: Float = 1f) {
    if (rect.width <= 0f || rect.height <= 0f) return
    val r = minOf(corner, rect.height / 2, rect.width / 2)
    if (r <= 0f) {
        drawRect(brush, rect.topLeft, rect.size, alpha)
        return
    }
    val top = CornerRadius(r)
    drawPath(Path().apply { addRoundRect(RoundRect(rect, topLeft = top, topRight = top)) }, brush, alpha)
}
