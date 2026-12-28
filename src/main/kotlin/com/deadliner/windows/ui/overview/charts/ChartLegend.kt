package com.deadliner.windows.ui.overview.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** 图例的一项；顺序即 Mac `chartForegroundStyleScale` 的声明顺序。 */
@Immutable
data class ChartLegendItem(val label: String, val color: Color)

/** 图例文字的基线在圆点中心下 4（量自参考图，同 Y 标签与网格线）。 */
private val legendBaseline = 4.dp

/**
 * 画图例行（overview-page §10.8）：从 [area] 左边开始一行横排，实心圆点 8、到文字 5.5、项间距 9，文字用 [ChartStyle.axisLabel]。
 * 只有一行：放不下时最后一项省略，再往后的不画（现有的图表在最窄的窗口里也放得下）。
 */
internal fun DrawScope.drawChartLegend(items: List<ChartLegendItem>, area: Rect, style: ChartStyle, measurer: TextMeasurer) {
    val dot = ChartMetrics.legendDot.toPx()
    val centerY = area.center.y
    var x = area.left
    for (item in items) {
        val textX = x + dot + ChartMetrics.legendDotGap.toPx()
        val room = (area.right - textX).toInt()
        if (room <= 0) return
        drawCircle(item.color, dot / 2, Offset(x + dot / 2, centerY))
        val text = measurer.measure(
            item.label,
            style.axisLabel,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints(maxWidth = room),
        )
        drawTextAtBaseline(text, textX, centerY + legendBaseline.toPx())
        x = textX + text.size.width + ChartMetrics.legendItemGap.toPx()
    }
}
