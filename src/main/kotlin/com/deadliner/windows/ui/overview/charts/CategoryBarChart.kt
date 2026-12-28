package com.deadliner.windows.ui.overview.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight

/** 堆叠柱的一段；值为 0 的段不画。 */
@Immutable
data class ChartBarSegment(val value: Double, val color: Color)

/** 柱顶标注：caption 一行 13，下面留 4（基线在柱顶上 7，量自参考图）。 */
private val annotationSpacing = 4.dp
private val annotationBaseline = 7.dp

/** 图表里量文字的缓存条数（默认 8，一张图就有十几个标签）。 */
internal const val CHART_TEXT_CACHE = 64

/**
 * 类别轴的（堆叠）柱状图：近期趋势、每日完成、近 4 周（overview-page §10.4、§10.6、§10.13）。
 * [stacks] 与 [categories] 一一对应，每个类别的各段**从下往上**累加，只有最上面一段非 0 的顶端有圆角 [corner]。
 * 宽占满，高 [height]（含 X 轴区与图例）。只用 Canvas，支持固有尺寸。没有类别时只占位，没有坐标轴和图例。
 *
 * @param yMax 显式的 Y 上界（`chartYScale`）；null 时按数据自动取（[topLabels] 非空时给标注留位置）。
 * @param gradient 柱子用 [macGradient]（近 4 周），否则纯色。
 * @param topLabels 柱顶的标注文字（近 4 周的数值；caption、次要色），值为 0 的类别标在底线上方。
 * @param legend 图例；null 没有图例行。
 * @param onHover 鼠标所在的类别，离开时为 null；不传则不接收鼠标。
 */
@Composable
fun CategoryBarChart(
    categories: List<String>,
    stacks: List<List<ChartBarSegment>>,
    height: Dp,
    corner: Dp,
    modifier: Modifier = Modifier,
    yMax: Double? = null,
    barRatio: Float = ChartMetrics.BAR_RATIO,
    gradient: Boolean = false,
    topLabels: List<String>? = null,
    legend: List<ChartLegendItem>? = null,
    legendSpacing: Dp = ChartMetrics.legendSpacing,
    onHover: ((ChartHover?) -> Unit)? = null,
) {
    val frame = modifier.fillMaxWidth().height(height)
    if (categories.isEmpty()) {
        Spacer(frame)
        return
    }
    val style = ChartStyle.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(CHART_TEXT_CACHE)
    val spacing = legendSpacing.takeIf { legend != null }
    val largest = stacks.maxOfOrNull { stack -> stack.sumOf { it.value.coerceAtLeast(0.0) } } ?: 0.0
    val axis = when {
        yMax != null -> ChartAxis.explicit(yMax)
        topLabels != null -> {
            val plotHeight = ChartGeometry.of(0f, with(density) { height.toPx() }, 0f, density, spacing).plot.height
            niceAxisWithAnnotation(largest, plotHeight, with(density) { (DeadlinerType.captionLineHeight + annotationSpacing).toPx() })
        }
        else -> niceAxis(largest)
    }
    val yAxis = ChartYAxis.measure(axis, measurer, style.axisLabel)
    val labels = categories.map { measurer.measure(it, style.axisLabel, softWrap = false, maxLines = 1) }
    val annotationStyle = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight).copy(color = LocalPalette.current.onSurfaceVariant)
    val annotations = topLabels?.map { measurer.measure(it, annotationStyle, softWrap = false, maxLines = 1) }

    val hover = if (onHover == null) {
        Modifier
    } else {
        Modifier.chartHover(listOf(categories, stacks, axis), onHover) { width, x ->
            val geometry = yAxis.geometry(width, with(density) { height.toPx() }, density, spacing)
            geometry.bandAt(x, categories.size)?.let { ChartHover(it, geometry.bandCenter(it, categories.size), geometry) }
        }
    }
    Canvas(frame.then(hover)) {
        val geometry = yAxis.geometry(size.width, size.height, this, spacing)
        yAxis.draw(this, geometry, style)
        drawCategoryAxis(geometry, labels, style)
        val barWidth = geometry.bandWidth(categories.size) * barRatio
        categories.indices.forEach { i ->
            val segments = stacks.getOrNull(i).orEmpty().filter { it.value > 0 }
            val center = geometry.bandCenter(i, categories.size)
            var total = 0.0
            segments.forEachIndexed { s, segment ->
                val bottom = geometry.y(total, axis)
                total += segment.value
                val rect = Rect(center - barWidth / 2, geometry.y(total, axis), center + barWidth / 2, bottom)
                val brush = if (gradient) macGradient(segment.color, rect.top, rect.bottom) else SolidColor(segment.color)
                drawBar(rect, if (s == segments.lastIndex) corner.toPx() else 0f, brush)
            }
            annotations?.getOrNull(i)?.let {
                drawTextAtBaseline(it, center - it.size.width / 2f, geometry.y(total, axis) - annotationBaseline.toPx())
            }
        }
        if (legend != null) drawChartLegend(legend, geometry.legend!!, style, measurer)
    }
}
