package com.deadliner.windows.ui.overview.charts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** 鼠标停在第 [index] 个类别（或日槽）上。[anchorX] 为它的中心，是图表框里的 px；[geometry] 供气泡定位。 */
@Immutable
data class ChartHover(val index: Int, val anchorX: Float, val geometry: ChartGeometry)

/** 气泡相对图表的位置（overview-page §10.10）；横向超出图表框时都推回框内。 */
enum class ChartBubblePlacement {
    /** 顶边贴绘图区顶，水平以类别中心居中（每日完成）。 */
    PLOT_TOP,

    /** 在类别中心的竖线右侧 6，相对绘图区垂直居中（每月趋势）。 */
    RIGHT_OF_LINE,

    /**
     * 绘图区顶边上方、间距 0，竖向不收，伸出图表框盖住卡片标题行（专注时长）。Mac 的气泡挂在贯穿绘图区的透明 `RuleMark` 上，
     * 所以高度与柱高无关。
     */
    ABOVE_PLOT,
}

/**
 * 图表加悬停气泡：[chart] 在下，[hover] 非空时把 [bubble] 按 [placement] 叠在上面。气泡不占布局、不裁剪、不响应鼠标，出现消失没有动画。
 * 内部用自定义 `Layout`，固有尺寸就是图表的。
 */
@Composable
fun ChartHoverBox(
    hover: ChartHover?,
    placement: ChartBubblePlacement,
    bubble: @Composable (ChartHover) -> Unit,
    modifier: Modifier = Modifier,
    chart: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(chart, { if (hover != null) bubble(hover) }),
        modifier = modifier,
        measurePolicy = HoverBoxPolicy(hover, placement),
    )
}

private val lineToBubble = 6.dp

private data class HoverBoxPolicy(val hover: ChartHover?, val placement: ChartBubblePlacement) : MultiContentMeasurePolicy {
    override fun MeasureScope.measure(measurables: List<List<Measurable>>, constraints: Constraints): MeasureResult {
        val chart = measurables[0].single().measure(constraints)
        val bubble = measurables[1].firstOrNull()?.measure(Constraints())
        return layout(chart.width, chart.height) {
            chart.place(0, 0)
            if (bubble == null || hover == null) return@layout
            val plot = hover.geometry.plot
            val x = if (placement == ChartBubblePlacement.RIGHT_OF_LINE) hover.anchorX + lineToBubble.toPx() else hover.anchorX - bubble.width / 2f
            val y = when (placement) {
                ChartBubblePlacement.PLOT_TOP -> plot.top
                ChartBubblePlacement.RIGHT_OF_LINE -> plot.center.y - bubble.height / 2f
                ChartBubblePlacement.ABOVE_PLOT -> plot.top - bubble.height
            }
            bubble.place(x.roundToInt().coerceIn(0, (chart.width - bubble.width).coerceAtLeast(0)), y.roundToInt(), zIndex = 1f)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int) =
        measurables[0].single().minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int) =
        measurables[0].single().maxIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) =
        measurables[0].single().minIntrinsicHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) =
        measurables[0].single().maxIntrinsicHeight(width)
}

/**
 * 整个图表框（含 X 轴区与图例）上的鼠标移动：把 x 交给 [onMove]，离开时给 null。只观察，不消费事件。
 * [onMove] 只取第一次的，要用最新数据时由调用处包一层（见 [chartHover]）。
 */
internal fun Modifier.chartPointer(onMove: (x: Float?) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            // 按住拖出图表框时仍会收到移动，也算离开。
            val position = event.changes.first().position
            val inside = position.x >= 0f && position.y >= 0f && position.x < size.width && position.y < size.height
            onMove(if (event.type == PointerEventType.Exit || !inside) null else position.x)
        }
    }
}

/**
 * 图表的悬停：鼠标移动、离开时按最新的数据算出 [hoverAt]（图表框宽，x）交给 [onHover]。鼠标不动而数据（[key]）或图表大小变了，
 * 也重新算一次，气泡不会停在旧的位置；图表消失时给 null。
 */
@Composable
internal fun Modifier.chartHover(key: Any?, onHover: (ChartHover?) -> Unit, hoverAt: (width: Float, x: Float) -> ChartHover?): Modifier {
    val report by rememberUpdatedState(onHover)
    val compute by rememberUpdatedState(hoverAt)
    val pointer = remember {
        object {
            var x: Float? = null
            var size = IntSize.Zero

            fun update() = report(x?.let { compute(size.width.toFloat(), it) })
        }
    }
    LaunchedEffect(key) { if (pointer.x != null) pointer.update() }
    DisposableEffect(Unit) { onDispose { report(null) } }
    return this
        .onSizeChanged {
            pointer.size = it
            if (pointer.x != null) pointer.update()
        }
        .chartPointer {
            pointer.x = it
            pointer.update()
        }
}
