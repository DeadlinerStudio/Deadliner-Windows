package com.deadliner.windows.ui.overview.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusPoint
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import com.deadliner.windows.ui.overview.OverviewHoverBubble
import com.deadliner.windows.ui.overview.charts.ChartBubblePlacement
import com.deadliner.windows.ui.overview.charts.ChartHover
import com.deadliner.windows.ui.overview.charts.ChartHoverBox
import com.deadliner.windows.ui.overview.charts.DayBarChart
import java.time.LocalDate

/**
 * 专注时长（Mac `OverviewFocusBarsCard`，OverviewCharts.swift:289-366；overview-cards §4.15）：每天（[byMonth] 时每月）的专注柱状图，
 * 副标题为「[subtitle] · 合计 X · 日均 Y」（没有专注时只有 [subtitle]）。日均用 `FocusTexts.dailyAverage` 按 [today] 算。
 */
@Composable
fun FocusBarsCard(
    points: List<FocusPoint>,
    subtitle: String,
    today: LocalDate,
    modifier: Modifier = Modifier,
    byMonth: Boolean = false,
) {
    val total = points.sumOf { it.seconds }
    val fullSubtitle = if (total > 0) {
        val average = OverviewFormats.focusDailyAverage(points, today, byMonth)
        tr("%@ · 合计 %@ · 日均 %@", subtitle, OverviewFormats.focusDuration(total), OverviewFormats.focusDuration(average))
    } else {
        subtitle
    }
    var hover by remember { mutableStateOf<ChartHover?>(null) }
    OverviewCard(tr("专注时长"), modifier, subtitle = fullSubtitle) {
        if (total == 0L) {
            OverviewEmptyChart(text = tr("这段时间没有专注"))
            return@OverviewCard
        }
        fun title(point: FocusPoint) = OverviewDates.labelKey(point.start, if (byMonth) "yyyy年M月" else "M月d日")
        fun lines(point: FocusPoint) = listOf(OverviewFormats.focusDuration(point.seconds))
        val description = chartDescription(points.filter { it.seconds > 0 }.map { title(it) to lines(it) })
        ChartHoverBox(
            hover,
            ChartBubblePlacement.ABOVE_PLOT,
            bubble = { at -> points.getOrNull(at.index)?.let { OverviewHoverBubble(title(it), lines(it)) } },
        ) {
            val hovered = hover?.index
            DayBarChart(
                values = points.map { it.seconds / 60.0 },
                ticks = focusTicks(points, byMonth),
                color = OverviewColors.current.focus,
                height = 160.dp,
                corner = 3.dp,
                modifier = Modifier.semantics { contentDescription = description },
                gradient = true,
                yLabel = { minutes -> OverviewFormats.focusCompact((minutes * 60).toLong()) },
                barAlpha = { if (hovered == null || hovered == it) 1f else 0.45f },
                onHover = { hover = it },
            )
        }
    }
}

/** 最多约 6 个刻度：每 ⌈n/6⌉ 个点一个；按天「12/8」（不本地化），按月「12月」/「M12」。 */
internal fun focusTicks(points: List<FocusPoint>, byMonth: Boolean): List<Pair<Int, String>> {
    val stride = maxOf(1, (points.size + 5) / 6)
    return points.indices.step(stride).mapNotNull { i ->
        val date = OverviewDates.date(points[i].start) ?: return@mapNotNull null
        i to if (byMonth) tr("%lld月", date.monthValue) else "${date.monthValue}/${date.dayOfMonth}"
    }
}
