package com.deadliner.windows.ui.share.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.MonthCount
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.StatsShareData
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.theme.LocalPlatformFonts
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath

@Composable
fun StatsShareActivity(
    data: StatsShareData, style: StatsShareStyle, theme: StatsShareTheme, width: Dp,
    modifier: Modifier = Modifier, roomy: Boolean = false,
) {
    val font = ShareFont(LocalPlatformFonts.current.forStyle(style), style == StatsShareStyle.EDITORIAL, 9f)
    val shape = when (style) {
        StatsShareStyle.MINIMAL -> CircleShape
        StatsShareStyle.EDITORIAL -> RectangleShape
        else -> RoundedCornerShape(2.dp)
    }
    Column(modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val activity = data.activity) {
            is StatsShareData.Activity.Months -> {
                if (style == StatsShareStyle.RECEIPT) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Barcode(activity.months.map { Bar(it.completed, false) }, width, roomy, theme)
                        Row(Modifier.fillMaxWidth()) {
                            for (month in activity.months) ShareText(OverviewDates.labelKey(month.monthStart, "M月"),
                                font.copy(size = 8f), theme.secondary, Modifier.weight(1f), minScale = .5f, align = .5f)
                        }
                    }
                } else MonthBars(activity.months, style, roomy, theme, font)
            }
            is StatsShareData.Activity.Days -> {
                val days = activity.days
                if (style == StatsShareStyle.RECEIPT) {
                    val bars = remember(days, data.today) {
                        val daily = days.map { Bar(it.completed, it.date > data.today) }
                        if (data.weekly) daily.chunked(7).map { week ->
                            Bar(week.sumOf { if (it.future) 0 else it.count }, week.all { it.future })
                        } else daily
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Barcode(bars, width, roomy, theme)
                        if (days.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            ShareText(OverviewDates.labelKey(days.first().date, "M月d日"), font, theme.secondary)
                            ShareText(OverviewDates.labelKey(days.last().date, "M月d日"), font, theme.secondary)
                        }
                    }
                } else {
                    when (data.activityShape) {
                        StatsShareData.ActivityShape.CALENDAR -> CalendarDays(days, data.today, roomy, style, theme, font)
                        StatsShareData.ActivityShape.MONTH_ROWS -> MonthRows(days, data.today, width, roomy, shape, theme, font)
                        else -> YearRows(days, data.today, width, roomy, shape, theme, font)
                    }
                    if (!(roomy && data.activityShape == StatsShareData.ActivityShape.CALENDAR)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically) {
                            ShareText(tr("少"), font, theme.secondary)
                            for (i in 0..4) Spacer(Modifier.size(9.dp).background(heat(i, 4, false, theme), shape))
                            ShareText(tr("多"), font, theme.secondary)
                        }
                    }
                }
            }
        }
    }
}

private fun heat(count: Int, peak: Int, future: Boolean, theme: StatsShareTheme): Color {
    val level = StatsShareData.level(if (future) 0 else count, peak)
    return if (level == 0.0) theme.track.opacity(if (future) .45f else 1f) else theme.heat.opacity((.22 + .78 * level).toFloat())
}

@Composable
private fun CalendarDays(days: List<DayCount>, today: String, roomy: Boolean, style: StatsShareStyle, th: StatsShareTheme, font: ShareFont) {
    val weeks = remember(days) { OverviewChartData.weeks(days) }
    val peak = remember(days, today) { days.filter { it.date <= today }.maxOfOrNull { it.completed } ?: 0 }
    val h = if (!roomy) 22.dp else if (weeks.size > 5) 19.dp else 24.dp
    val gap = Arrangement.spacedBy(5.dp)
    val shape = if (style == StatsShareStyle.EDITORIAL) RectangleShape else RoundedCornerShape(if (roomy) 7.dp else 5.dp)
    Column(verticalArrangement = gap) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
            for (name in DeadlinerDateMath.weekdayHeaders()) ShareText(name, font, th.secondary, Modifier.weight(1f), align = .5f)
        }
        for (week in weeks) Row(Modifier.fillMaxWidth(), horizontalArrangement = gap) {
            for (day in week) Box(Modifier.weight(1f).height(h), contentAlignment = Alignment.Center) {
                if (day != null) {
                    val future = day.date > today
                    val fill = heat(day.completed, peak, future, th)
                    if (style == StatsShareStyle.MINIMAL) Spacer(Modifier.size(h).background(fill, CircleShape))
                    else Spacer(Modifier.matchParentSize().background(fill, shape))
                    val ink = if (!future && StatsShareData.level(day.completed, peak) >= .5) th.onHeat
                        else th.secondary.opacity(if (future) .5f else 1f)
                    ShareText(OverviewDates.label(day.date, "d"), font.copy(size = if (roomy) 10f else 8.5f, weight = FontWeight.Medium), ink)
                }
            }
        }
    }
}

@Composable
private fun MonthRows(days: List<DayCount>, today: String, width: Dp, roomy: Boolean, shape: Shape, th: StatsShareTheme, font: ShareFont) {
    val rows = remember(days) { days.groupBy { it.date.take(7) }.mapValues { (_, month) -> month.associateBy { it.date.takeLast(2).toIntOrNull() } } }
    val peak = remember(days, today) { days.filter { it.date <= today }.maxOfOrNull { it.completed } ?: 0 }
    val gap = if (roomy) 2.dp else 1.5.dp
    val cell = minOf(if (roomy) 12.dp else 9.dp, (width - 30.dp - gap * 30) / 31)
    Column(verticalArrangement = Arrangement.spacedBy(gap + 1.dp)) {
        for ((month, byDay) in rows) Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(30.dp - gap).height(cell), contentAlignment = Alignment.CenterStart) {
                ShareText(OverviewDates.labelKey(month + "-01", "M月"), font.copy(size = 8f), th.secondary)
            }
            for (number in 1..31) {
                val day = byDay[number]
                Spacer(Modifier.size(cell).background(day?.let { heat(it.completed, peak, it.date > today, th) } ?: Color.Transparent, shape))
            }
        }
    }
}

@Composable
private fun YearRows(days: List<DayCount>, today: String, width: Dp, roomy: Boolean, shape: Shape, th: StatsShareTheme, font: ShareFont) {
    val totals = remember(days, today) { days.groupBy { it.date.take(7) }.mapValues { (_, month) -> month.sumOf { if (it.date <= today) it.completed else 0 } } }
    val years = remember(totals) { totals.keys.map { it.take(4) }.toSortedSet() }
    val peak = totals.values.maxOrNull() ?: 0
    val cell = minOf(if (roomy) 20.dp else 16.dp, (width - 38.dp - 4.dp * 11) / 12)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (year in years) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ShareText(year, font, th.secondary, Modifier.width(34.dp))
            for (number in 1..12) {
                val count = totals[year + "-" + number.toString().padStart(2, '0')]
                Spacer(Modifier.size(cell).background(count?.let { heat(it, peak, false, th) } ?: Color.Transparent, shape))
            }
        }
    }
}

@Composable
private fun MonthBars(months: List<MonthCount>, style: StatsShareStyle, roomy: Boolean, th: StatsShareTheme, font: ShareFont) {
    val height = if (roomy) 136.dp else 96.dp
    val peak = (months.maxOfOrNull { it.completed } ?: 1).coerceAtLeast(1)
    val radius = when (style) { StatsShareStyle.CARDS -> 4.dp; StatsShareStyle.MINIMAL -> 1.dp; else -> 0.dp }
    Row(Modifier.fillMaxWidth().height(height + if (roomy) 34.dp else 20.dp), verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(if (style == StatsShareStyle.MINIMAL) 10.dp else 6.dp)) {
        for (month in months) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val proportion = month.completed.toFloat() / peak
            if (roomy && month.completed > 0) ShareText(month.completed.toString(), font.copy(size=8.5f, weight=FontWeight.SemiBold), th.secondary)
            Spacer(Modifier.fillMaxWidth().height(maxOf(4.dp, height * proportion)).background(
                if (month.completed == 0) th.track else th.accent.opacity(.4f + .6f * proportion), RoundedCornerShape(radius)))
            ShareText(OverviewDates.labelKey(month.monthStart, "M月"), font.copy(size=8.5f), th.secondary, minScale=.6f)
        }
    }
}

private data class Bar(val count: Int, val future: Boolean)

@Composable
private fun Barcode(bars: List<Bar>, width: Dp, roomy: Boolean, th: StatsShareTheme) {
    val peak = (bars.filterNot { it.future }.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)
    Canvas(Modifier.width(width).height(if (roomy) 120.dp else 64.dp)) {
        val gap = if (bars.size > 90) 1.dp.toPx() else 2.dp.toPx()
        val bar = ((size.width - gap * (bars.size - 1).coerceAtLeast(0)) / bars.size.coerceAtLeast(1)).coerceAtLeast(1.dp.toPx())
        bars.forEachIndexed { index, item ->
            val h = if (item.count == 0) 2.dp.toPx() else maxOf(3.dp.toPx(), size.height * item.count / peak)
            drawRect(if (item.future || item.count == 0) th.secondary.opacity(.35f) else th.text,
                Offset((bar + gap) * index, size.height - h), Size(bar, h))
        }
    }
}
