package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** 环图的一块；[value] 为 0 时不画，也不留缝。 */
@Immutable
data class DonutSlice(val value: Double, val color: Color)

/** 内半径占外半径的比例（`innerRadius: .ratio(0.62)`）。 */
private const val INNER_RATIO = 0.62f

/** 每块两边各向内收的距离（`angularInset: 1.5`）、圆角（`cornerRadius(4)`）。 */
private val Inset = 1.5.dp
private val Corner = 4.dp

/**
 * 环图（Swift Charts `SectorMark(innerRadius: .ratio(0.62), angularInset: 1.5).cornerRadius(4)`；overview-page §10.11）：
 * 从 12 点起顺时针，块间是等宽 3 的平行缝，四个角圆角 4。[center] 画在圆心（「总计」与总数）。
 * 只有一块时是没有缝的整环；比缝还窄的块看不见（都与 Swift Charts 实测相同）。读屏由旁边的图例说明，这里不重复。
 * 只给概览的 [HistoryCard] 用；分享卡片的环图（`StatsShareDonut`）几何不同，属于 U5。
 */
@Composable
fun DonutChart(
    slices: List<DonutSlice>,
    modifier: Modifier = Modifier,
    size: Dp = 150.dp,
    center: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val shown = slices.filter { it.value > 0 }
            val total = shown.sumOf { it.value }
            val middle = Offset(this.size.width / 2, this.size.height / 2)
            val outer = this.size.minDimension / 2
            var from = 0.0
            for (slice in shown) {
                val to = from + slice.value
                val path = donutSector(middle, outer, outer * INNER_RATIO, from / total * 2 * PI, to / total * 2 * PI, Inset.toPx(), Corner.toPx())
                if (path != null) drawPath(path, slice.color)
                from = to
            }
        }
        center()
    }
}

/**
 * 环图一块的轮廓（px）：[start]、[end] 是从 12 点起顺时针的弧度，两条直边与所在半径平行、各向内收 [inset]，四角圆角 [corner]（放不下时缩小）。
 * 占满一圈时是整环（不收边、没有圆角）；收边后没有剩余时为 null。
 */
internal fun donutSector(center: Offset, outer: Float, inner: Float, start: Double, end: Double, inset: Float, corner: Float): Path? {
    val sweep = end - start
    if (sweep <= 0) return null
    if (sweep >= 2 * PI - 1e-9) {
        return Path().apply {
            fillType = PathFillType.EvenOdd
            addOval(Rect(center, outer))
            addOval(Rect(center, inner))
        }
    }
    val half = if (sweep >= PI) 1.0 else sin(sweep / 2)
    // 两条边相交处到圆心的距离 = inset / half：在外圆之外就什么都不剩。
    if (inset >= outer * half) return null
    // 圆角与弧相切、又与收边后的直边相切：圆心到所在半径的距离是 inset + 圆角，两端的圆角不能互相重叠。
    val thickness = (outer - inner) / 2.0
    val outerCorner = minOf(corner.toDouble(), thickness, (outer * half - inset) / (1 + half))
    val innerCorner = if (half >= 1) minOf(corner.toDouble(), thickness) else minOf(corner.toDouble(), thickness, (inner * half - inset) / (1 - half)).coerceAtLeast(0.0)

    fun point(angle: Double, radius: Double) = Offset(center.x + (radius * sin(angle)).toFloat(), center.y - (radius * cos(angle)).toFloat())
    // Compose 的角度从 3 点起顺时针，这里的从 12 点起。
    fun Path.arc(middle: Offset, radius: Double, from: Double, to: Double) =
        arcTo(Rect(middle, radius.toFloat()), Math.toDegrees(from).toFloat() - 90f, Math.toDegrees(to - from).toFloat(), forceMoveTo = false)

    val outerOffset = asin((inset + outerCorner) / (outer - outerCorner))
    val quarter = PI / 2
    return Path().apply {
        val startAngle = start + outerOffset
        val endAngle = end - outerOffset
        arc(point(startAngle, outer - outerCorner), outerCorner, start - quarter, startAngle)
        arc(center, outer.toDouble(), startAngle, endAngle)
        arc(point(endAngle, outer - outerCorner), outerCorner, endAngle, end + quarter)
        if (inner * half <= inset) {
            val tip = point((start + end) / 2, inset / half)
            lineTo(tip.x, tip.y)
        } else {
            val innerOffset = asin((inset + innerCorner) / (inner + innerCorner))
            val innerEnd = end - innerOffset
            val innerStart = start + innerOffset
            arc(point(innerEnd, inner + innerCorner), innerCorner, end + quarter, innerEnd + PI)
            arc(center, inner.toDouble(), innerEnd, innerStart)
            arc(point(innerStart, inner + innerCorner), innerCorner, innerStart + PI, start + 3 * quarter)
        }
        close()
    }
}
