package com.deadliner.windows.ui.overview.charts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

// Swift Charts 默认外观的常量与纯函数（overview-page §10，量自参考图 `desktop-*`；横向网格线与竖虚线以 gaps §1.1、§1.2 为准）。
// 这里只算不画，Canvas 绘制在同目录的各图表里。几何都是像素（Canvas 坐标，原点在图表框左上角），常量是 dp。

/** 图表框的尺寸常量（overview-page §10.1–10.8）。 */
object ChartMetrics {
    /** X 轴区（类别 / 日期标签，竖虚线画到这里）。 */
    val xAxisHeight = 18.dp

    /** 图例行高，和它与 X 轴区的默认间距（近期趋势显式给 6）。 */
    val legendRow = 14.dp
    val legendSpacing = 4.dp
    val legendSpacingRecent = 6.dp

    /** 图例的圆点直径、圆点到文字、项与项的间距。 */
    val legendDot = 8.dp
    val legendDotGap = 5.5.dp
    val legendItemGap = 9.dp

    /** Y 标签列宽 = 最宽标签 + 5；标签左缘 = 绘图区右边 + 4.5。 */
    val yLabelColumnExtra = 5.dp
    val yLabelGap = 4.5.dp

    /** X 标签行框的顶在绘图区底边下 4.3；日期轴标签的左缘 = 刻度 + 4。 */
    val xLabelTop = 4.3.dp
    val dateLabelGap = 4.dp

    /** 竖虚线：3 实 3 空，从绘图区顶画到底边下 17.5。 */
    val dashOn = 3.dp
    val dashOff = 3.dp
    val dashOverhang = 17.5.dp

    /** 柱宽占类别带（或日槽）的比例。 */
    const val BAR_RATIO = 0.7f

    /** 折线线宽；圆点外径（描边中线半径 = 外径/2 − 线宽/2 = 3）。 */
    val lineWidth = 2.dp
    val symbolDiameter = 8.dp

    /** 柱顶标注占的高度（caption 一行 13 + 间距 2），算 Y 轴范围时给它留位置。 */
    val annotationHeight = 15.dp
}

/** 图表的文字样式与线条颜色（随深浅色）。 */
@Immutable
class ChartStyle(
    /** 坐标轴、图例文字：11sp 常规、次要色。 */
    val axisLabel: TextStyle,
    /** 横向网格线（1 个物理像素实线）和竖虚线的颜色。 */
    val grid: Color,
) {
    companion object {
        val current: ChartStyle
            @Composable
            get() {
                val t = LocalPalette.current
                return ChartStyle(
                    axisLabel = DeadlinerType.subheadline.withLineHeight(DeadlinerType.subheadlineLineHeight).copy(color = t.onSurfaceVariant),
                    grid = t.semantic.tertiaryLabelColor,
                )
            }

        /** 网格线、虚线的线宽：1 个物理像素（2 倍图里 0.5pt）。 */
        const val HAIRLINE_PX = 1f

        fun dash(density: Density): PathEffect = with(density) {
            PathEffect.dashPathEffect(floatArrayOf(ChartMetrics.dashOn.toPx(), ChartMetrics.dashOff.toPx()), 0f)
        }
    }
}

/**
 * 图表框的分区（px）：[plot] 绘图区、[axisBand] X 轴区（与绘图区同宽）、[legend] 图例行（没有图例为 null，占整个图表框宽）、
 * [labelX] Y 标签的左缘。
 */
@Immutable
data class ChartGeometry(val plot: Rect, val axisBand: Rect, val legend: Rect?, val labelX: Float) {
    /** 第 [index] 个类别带（共 [count] 个，平分绘图区宽）的左边缘。 */
    fun bandLeft(index: Int, count: Int): Float = plot.left + plot.width * index / count

    fun bandCenter(index: Int, count: Int): Float = plot.left + plot.width * (index + 0.5f) / count

    fun bandWidth(count: Int): Float = plot.width / count

    /** 图表框里 [x] 落在第几个类别带；超出绘图区左右边界为 null（悬停清空，overview-page §10.10）。 */
    fun bandAt(x: Float, count: Int): Int? {
        if (count <= 0 || x < plot.left || x > plot.right || plot.width <= 0f) return null
        return ((x - plot.left) / plot.width * count).toInt().coerceIn(0, count - 1)
    }

    /** 数值 [value] 在 [axis] 上的 y。 */
    fun y(value: Double, axis: ChartAxis): Float = plot.bottom - (plot.height * (value / axis.top)).toFloat()

    companion object {
        /**
         * [width] / [height] 为图表框（px），[yLabelWidth] 为最宽的 Y 标签（px）；[legendSpacing] 为图例与 X 轴区的间距，没有图例传 null。
         * plotH = H − 18，有图例再减「间距 + 14」。
         */
        fun of(width: Float, height: Float, yLabelWidth: Float, density: Density, legendSpacing: Dp? = null): ChartGeometry = with(density) {
            val axis = ChartMetrics.xAxisHeight.toPx()
            val legendHeight = ChartMetrics.legendRow.toPx()
            val below = if (legendSpacing == null) 0f else legendSpacing.toPx() + legendHeight
            val plotHeight = (height - axis - below).coerceAtLeast(0f)
            val right = (width - yLabelWidth - ChartMetrics.yLabelColumnExtra.toPx()).coerceAtLeast(0f)
            ChartGeometry(
                plot = Rect(0f, 0f, right, plotHeight),
                axisBand = Rect(0f, plotHeight, right, plotHeight + axis),
                legend = if (legendSpacing == null) null else Rect(Offset(0f, height - legendHeight), Offset(width, height)),
                labelX = right + ChartMetrics.yLabelGap.toPx(),
            )
        }
    }
}

/** Y 轴：范围 0…[top]，刻度每 [step] 一个。 */
@Immutable
data class ChartAxis(val top: Double, val step: Double) {
    /** 0 到 [top]（含）的刻度；[top] 不是 [step] 的倍数时最上面没有刻度。 */
    val ticks: List<Double>
        get() = List(floor(top / step + EPSILON).toInt() + 1) { BigDecimal(step).multiply(BigDecimal(it)).setScale(10, RoundingMode.HALF_EVEN).toDouble() }

    /** 默认的刻度文字：整数带系统地区的千分位（Swift Charts 用 `.number` 格式；四位数以上未实测），小数如「0.5」。 */
    fun label(tick: Double): String =
        if (tick == floor(tick)) groupedString(tick.toLong()) else BigDecimal(tick).setScale(6, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()

    companion object {
        internal const val EPSILON = 1e-9

        /** 显式范围（每日完成的 `chartYScale(domain: 0...max)`）：范围就是 [top]，只用算法取步长。 */
        fun explicit(top: Double): ChartAxis = ChartAxis(if (top > 0) top else 1.0, niceAxis(top).step)
    }
}

/**
 * Swift Charts 自动的范围与刻度（overview-page §10.3，由参考图推断）：步长取 {1, 2, 5} × 10^k 中最小、且区间数 ≤ 5 的，
 * 上界进到步长的整数倍。最大值为 0（全部没有数据）或正好 1 时是 0…1、步长 0.5（gaps §3.4 N6，未实测）。
 */
fun niceAxis(max: Double): ChartAxis {
    if (!(max > 0) || max == 1.0 || max.isInfinite()) return ChartAxis(1.0, 0.5)
    fun intervals(step: Double) = ceil(max / step - ChartAxis.EPSILON)
    var k = floor(log10(max)).toInt() - 1
    while (true) {
        for (base in STEP_BASES) {
            val step = if (k >= 0) base * 10.0.pow(k) else base / 10.0.pow(-k)
            val n = intervals(step)
            if (n <= 5) return ChartAxis(n * step, step)
        }
        k++
    }
}

private val STEP_BASES = doubleArrayOf(1.0, 2.0, 5.0)

/**
 * 柱顶有标注的图（近 4 周）：先把范围放大到标注放得进绘图区，再取 [niceAxis]（最大 6、绘图区高 142 → 0…8，与参考图一致）。
 * 两个高度单位相同即可。
 */
fun niceAxisWithAnnotation(max: Double, plotHeight: Float, annotationHeight: Float): ChartAxis {
    if (!(max > 0) || plotHeight <= annotationHeight) return niceAxis(max)
    return niceAxis(max * plotHeight / (plotHeight - annotationHeight))
}

// MARK: - 日期轴

/** 日期轴的一个刻度：在 [date] 当天 00:00（日槽左缘）画虚线，标签从刻度右边开始。 */
@Immutable
data class ChartDateTick(val date: LocalDate, val label: String)

/**
 * 日期轴上一周的第一天（gaps §3.4 N7）：跟系统「区域格式」的地区走（Mac 图表用 `Calendar.current`），与 [OverviewPeriod] 固定的周一无关。
 * 测试里是 en_US，即周日。用户在 Windows 区域设置里另外改的「一周的第一天」读不到。
 */
fun chartFirstDayOfWeek(): DayOfWeek = WeekFields.of(TimeFormats.systemFormatLocale()).firstDayOfWeek

/**
 * 按天的图（完成活动）的 X 刻度，范围 [start]…[end]（都包含；overview-page §10.5）：
 * - ≤ 35 天：每周第一天，「M月d日」；
 * - ≤ 200 天：每月 1 日，「M月」；
 * - ≤ 3 年：每季度首月 1 日，「M月」，1 月写「yyyy年」；
 * - 更长：每年 1 月 1 日，「yyyy」。
 * 只有一个月的范围对过参考图，其余是推断（§2.2）。
 */
fun chartDateTicks(start: LocalDate, end: LocalDate, firstDayOfWeek: DayOfWeek = chartFirstDayOfWeek()): List<ChartDateTick> {
    val days = ChronoUnit.DAYS.between(start, end) + 1
    if (days <= 0) return emptyList()
    fun firstOfMonthFrom(date: LocalDate) = if (date.dayOfMonth == 1) date else date.withDayOfMonth(1).plusMonths(1)
    fun sequence(first: LocalDate, next: (LocalDate) -> LocalDate) = generateSequence(first, next).takeWhile { it <= end }.toList()
    fun label(date: LocalDate, key: String) = OverviewDates.labelKey(OverviewPeriod.key(date), key)
    return when {
        days <= 35 -> sequence(start.with(TemporalAdjusters.nextOrSame(firstDayOfWeek))) { it.plusWeeks(1) }.map { ChartDateTick(it, label(it, "M月d日")) }
        days <= 200 -> sequence(firstOfMonthFrom(start)) { it.plusMonths(1) }.map { ChartDateTick(it, label(it, "M月")) }
        days <= 3 * 366 -> {
            var first = firstOfMonthFrom(start)
            while ((first.monthValue - 1) % 3 != 0) first = first.plusMonths(1)
            sequence(first) { it.plusMonths(3) }.map { ChartDateTick(it, label(it, if (it.monthValue == 1) "yyyy年" else "M月")) }
        }
        else -> {
            val first = if (start.dayOfYear == 1) start else start.withDayOfYear(1).plusYears(1)
            sequence(first) { it.plusYears(1) }.map { ChartDateTick(it, OverviewDates.label(OverviewPeriod.key(it), "yyyy")) }
        }
    }
}

// MARK: - 渐变

/**
 * SwiftUI `Color.gradient` 顶端的颜色（gaps §1.3）：OKLCH 里 L + 0.0815、C × 0.845、h − 7.2°，转回 sRGB 后截断到色域。
 * 蓝色（#0088FF → 约 #2EA9FF；深色 #0091FF）量自参考图，统计页的柱子和侧栏头像都与 Mac 吻合。别的颜色按同一公式推断，没有核对过：
 * 托盘专注图的绿色 #10B981 实测顶端约 #46D3A4，公式给出的是 #6DCE93，所以那里另用实测值（TrayFocusChart.kt）；
 * 蓝、绿两组实测找不到同一组 OKLCH 系数同时吻合（最好也差 7 级以上）。不透明度不变。
 */
fun Color.macGradientTop(): Color {
    val (l, a, b) = toOklab(red.toDouble(), green.toDouble(), blue.toDouble())
    val chroma = hypot(a, b) * 0.845
    val hue = atan2(b, a) - 7.2 * PI / 180
    val (r, g, bl) = fromOklab(l + 0.0815, chroma * cos(hue), chroma * sin(hue))
    return Color(r.toFloat(), g.toFloat(), bl.toFloat(), alpha)
}

/**
 * SwiftUI `Color.gradient` 的竖向渐变（近 4 周、专注时长的柱，完成时间分布的胶囊）：从单个图形的顶端 [top] 线性过渡到 70% 高处的原色，
 * 下面 30% 是原色。[top] / [bottom] 为这个图形的上下边（Canvas 坐标 px）。
 */
fun macGradient(base: Color, top: Float, bottom: Float): Brush =
    Brush.verticalGradient(0f to base.macGradientTop(), 0.7f to base, 1f to base, startY = top, endY = bottom)

private fun toLinear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

private fun fromLinear(c: Double): Double {
    val v = c.coerceIn(0.0, 1.0)
    return if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
}

private fun toOklab(red: Double, green: Double, blue: Double): Triple<Double, Double, Double> {
    val r = toLinear(red)
    val g = toLinear(green)
    val b = toLinear(blue)
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return Triple(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

private fun fromOklab(lightness: Double, a: Double, b: Double): Triple<Double, Double, Double> {
    val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
    val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
    val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
    return Triple(
        fromLinear(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
        fromLinear(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
        fromLinear(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s),
    )
}
