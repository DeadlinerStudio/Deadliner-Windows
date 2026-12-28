package com.deadliner.windows.ui.overview.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity

/** 一条折线；[values] 与类别一一对应。 */
@Immutable
data class ChartLine(val label: String, val color: Color, val values: List<Double>)

/** 悬停竖线的线宽。 */
private val hoverLineWidth = 1.dp

/**
 * 类别轴的折线图：每月趋势（overview-page §10.7）。线宽 2、空心圆点外径 8，按 [lines] 的顺序先后画，图例也是这个顺序。
 * 圆圈里是**挖空**的：只去掉折线，下面的网格线还在（参考图里 0 值的圈中间有底线穿过）。
 * [hoveredIndex] 非空时在该类别中心画竖虚线（1pt、3/3、`onSurfaceVariant × 0.35`）。没有类别时只占位。
 */
@Composable
fun CategoryLineChart(
    categories: List<String>,
    lines: List<ChartLine>,
    height: Dp,
    modifier: Modifier = Modifier,
    legendSpacing: Dp = ChartMetrics.legendSpacing,
    hoveredIndex: Int? = null,
    onHover: ((ChartHover?) -> Unit)? = null,
) {
    val frame = modifier.fillMaxWidth().height(height)
    if (categories.isEmpty()) {
        Spacer(frame)
        return
    }
    val style = ChartStyle.current
    val hoverColor = LocalPalette.current.onSurfaceVariant.opacity(0.35f)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(CHART_TEXT_CACHE)
    val axis = niceAxis(lines.maxOfOrNull { it.values.maxOrNull() ?: 0.0 } ?: 0.0)
    val yAxis = ChartYAxis.measure(axis, measurer, style.axisLabel)
    val labels = categories.map { measurer.measure(it, style.axisLabel, softWrap = false, maxLines = 1) }
    val legend = lines.map { ChartLegendItem(it.label, it.color) }

    val hover = if (onHover == null) {
        Modifier
    } else {
        Modifier.chartHover(listOf(categories, axis), onHover) { width, x ->
            val geometry = yAxis.geometry(width, with(density) { height.toPx() }, density, legendSpacing)
            geometry.bandAt(x, categories.size)?.let { ChartHover(it, geometry.bandCenter(it, categories.size), geometry) }
        }
    }
    Canvas(frame.then(hover)) {
        val geometry = yAxis.geometry(size.width, size.height, this, legendSpacing)
        yAxis.draw(this, geometry, style)
        drawCategoryAxis(geometry, labels, style)

        val lineWidth = ChartMetrics.lineWidth.toPx()
        val ringRadius = (ChartMetrics.symbolDiameter.toPx() - lineWidth) / 2
        val stroke = Stroke(lineWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawIntoCanvas { canvas ->
            // 折线画在单独一层里，圆点只擦掉这一层。
            canvas.saveLayer(Rect(Offset.Zero, size).inflate(ChartMetrics.symbolDiameter.toPx()), Paint())
            for (line in lines) {
                val points = line.values.take(categories.size).mapIndexed { i, value ->
                    Offset(geometry.bandCenter(i, categories.size), geometry.y(value, axis))
                }
                val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                drawPath(path, line.color, style = stroke)
                for (point in points) {
                    drawCircle(Color.Black, ringRadius, point, blendMode = BlendMode.Clear)
                    drawCircle(line.color, ringRadius, point, style = Stroke(lineWidth))
                }
            }
            canvas.restore()
        }

        if (hoveredIndex != null && hoveredIndex in categories.indices) {
            val x = geometry.bandCenter(hoveredIndex, categories.size)
            drawLine(
                hoverColor,
                Offset(x, geometry.plot.top),
                Offset(x, geometry.plot.bottom),
                hoverLineWidth.toPx(),
                pathEffect = ChartStyle.dash(this),
            )
        }
        drawChartLegend(legend, geometry.legend!!, style, measurer)
    }
}
