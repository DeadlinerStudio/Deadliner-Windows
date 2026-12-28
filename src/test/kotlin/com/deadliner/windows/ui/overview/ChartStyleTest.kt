package com.deadliner.windows.ui.overview

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.ui.overview.charts.ChartAxis
import com.deadliner.windows.ui.overview.charts.ChartGeometry
import com.deadliner.windows.ui.overview.charts.chartDateTicks
import com.deadliner.windows.ui.overview.charts.chartFirstDayOfWeek
import com.deadliner.windows.ui.overview.charts.macGradientTop
import com.deadliner.windows.ui.overview.charts.niceAxis
import com.deadliner.windows.ui.overview.charts.niceAxisWithAnnotation
import org.junit.Rule
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 图表的坐标轴、几何、日期刻度与渐变（overview-page §10，数值量自参考图）。 */
class ChartStyleTest {
    @get:Rule
    val formats = PinnedSystemFormats()

    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun axisRangesMatchTheReferenceImages() {
        assertEquals(ChartAxis(6.0, 2.0), niceAxis(6.0))
        assertEquals(listOf(0.0, 2.0, 4.0, 6.0), niceAxis(6.0).ticks)
        assertEquals(ChartAxis(15.0, 5.0), niceAxis(12.0))
        assertEquals(ChartAxis(1.0, 0.5), niceAxis(0.0))
        assertEquals(ChartAxis(1.0, 0.5), niceAxis(1.0))
        assertEquals(listOf("0", "0.5", "1"), niceAxis(1.0).let { axis -> axis.ticks.map(axis::label) })
        assertEquals(ChartAxis(8.0, 2.0), ChartAxis.explicit(8.0))
        assertEquals(listOf(0.0, 2.0, 4.0, 6.0), ChartAxis.explicit(7.0).ticks, "显式范围不放大到步长的倍数")
        assertEquals(ChartAxis(8.0, 2.0), niceAxisWithAnnotation(6.0, 142f, 15f))
        for (max in 1..2000) {
            val axis = niceAxis(max.toDouble())
            assertTrue(axis.top >= max && axis.ticks.size in 2..6, "max=$max: $axis")
            assertEquals(axis.top, axis.ticks.last(), 1e-6)
        }
    }

    @Test
    fun geometryMatchesTheMeasuredPlots() {
        val density = Density(1f)
        fun geometry(height: Float, spacing: Int? = null) = ChartGeometry.of(400f, height, 10f, density, spacing?.dp)
        assertEquals(82f, geometry(120f, 6).plot.height)
        assertEquals(164f, geometry(200f, 4).plot.height)
        assertEquals(142f, geometry(160f).plot.height)
        assertEquals(202f, geometry(220f).plot.height)
        assertEquals(106f to 120f, geometry(120f, 6).legend!!.let { it.top to it.bottom })
        assertEquals(186f to 200f, geometry(200f, 4).legend!!.let { it.top to it.bottom })
        assertNull(geometry(160f).legend)

        val g = geometry(160f)
        assertEquals(385f, g.plot.width)
        assertEquals(389.5f, g.labelX)
        assertEquals(27.5f, g.bandCenter(0, 7))
        assertEquals(0, g.bandAt(0f, 7))
        assertEquals(6, g.bandAt(385f, 7))
        assertNull(g.bandAt(386f, 7))
        assertNull(g.bandAt(-1f, 7))
        assertEquals(71f, g.y(3.0, niceAxis(6.0)))
        // 2 倍图里同样的 dp
        assertEquals(164f, ChartGeometry.of(800f, 240f, 20f, Density(2f), 6.dp).plot.height)
    }

    @Test
    fun dateTicksFollowTheLengthOfTheRange() {
        fun ticks(start: LocalDate, end: LocalDate, first: DayOfWeek = DayOfWeek.SUNDAY) = chartDateTicks(start, end, first)
        val december = ticks(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf(6, 13, 20, 27), december.map { it.date.dayOfMonth })
        assertEquals("12月6日", december.first().label)
        assertEquals(listOf(7, 14, 21, 28), ticks(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), DayOfWeek.MONDAY).map { it.date.dayOfMonth })
        assertEquals(listOf("10月", "11月", "12月"), ticks(LocalDate.of(2026, 9, 10), LocalDate.of(2026, 12, 8)).map { it.label })
        assertEquals(listOf("2026年", "4月", "7月", "10月"), ticks(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 8)).map { it.label })
        assertEquals(listOf("2021", "2022", "2023", "2024", "2025", "2026"), ticks(LocalDate.of(2020, 3, 1), LocalDate.of(2026, 12, 8)).map { it.label })
        assertEquals(emptyList(), ticks(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 7)))
        assertEquals(DayOfWeek.SUNDAY, chartFirstDayOfWeek(), "测试固定为 en_US")
    }

    @Test
    fun gradientTopMatchesTheMeasuredBlue() {
        fun check(base: Long, r: Int, g: Int, b: Int) {
            val top = Color(base).macGradientTop()
            val actual = listOf(top.red, top.green, top.blue).map { (it * 255).roundToInt() }
            assertTrue(actual.zip(listOf(r, g, b)).all { (a, e) -> abs(a - e) <= 1 }, "${base.toString(16)}: $actual")
        }
        check(0xFF0088FF, 46, 169, 255)
        check(0xFF14B8A6, 104, 207, 182)
        check(0xFF10B981, 109, 206, 147)
        check(0xFF0091FF, 54, 177, 255)
    }
}
