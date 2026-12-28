package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath
import com.deadliner.windows.ui.overview.OverviewCard
import java.time.LocalDate

/** 一格的高、圆角、同一行格子的间距（OverviewWorkbench.swift:413-424）。 */
private val CellHeight = 34.dp
private val CellRadius = 7.dp
private val CellGap = 5.dp

/** 表头一行的间距是 `HStack` 的默认值 8，与格子行的 5 不同，所以表头中心与格子中心略有偏差，照 Mac。 */
private val HeaderGap = 8.dp
private val TodayStroke = 1.5.dp

/** 格子底色的不透明度（:422）：没有完成 0.04，否则 0.18 + 每项 0.09，最多 0.8。 */
internal fun calendarAlpha(completed: Int): Float =
    if (completed == 0) 0.04f else minOf(0.8, 0.18 + completed * 0.09).toFloat()

/**
 * 月度活动（Mac `OverviewActivityCalendar`，OverviewWorkbench.swift:405-433；overview-cards §4.1）：这个月的日历，每天按完成数着色。
 * [today] 描边标出，之后的日期变淡；[focus] 每天的专注秒数，用于悬停提示（复盘分区不传，A44 = a 照搬）。
 */
@Composable
fun ActivityCalendarCard(
    review: MonthReview,
    today: LocalDate,
    modifier: Modifier = Modifier,
    focus: Map<String, Long> = emptyMap(),
) {
    val t = LocalPalette.current
    val todayKey = OverviewPeriod.key(today)
    OverviewCard(tr("月度活动"), modifier, subtitle = tr("每日完成任务")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HeaderGap)) {
            for (name in DeadlinerDateMath.weekdayHeaders()) {
                FixedLineText(
                    name, DeadlinerType.caption.copy(textAlign = TextAlign.Center), DeadlinerType.captionLineHeight, t.onSurface, Modifier.weight(1f),
                )
            }
        }
        // 每周一行都是卡片的直接子项，行距是卡片的 14。
        for (week in OverviewChartData.weeks(review.daily)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CellGap)) {
                for (day in week) {
                    if (day == null) Spacer(Modifier.weight(1f).height(CellHeight)) else DayCell(day, todayKey, focus[day.date] ?: 0, Modifier.weight(1f))
                }
            }
        }
    }
}

/** 一天：日号居中；今天加骑在边线上的描边；之后的日期整格 0.55，没有悬停提示。读屏读的是整句提示（之后的日期也有）。 */
@Composable
private fun DayCell(day: DayCount, today: String, focusSeconds: Long, modifier: Modifier) {
    val t = LocalPalette.current
    val future = day.date > today
    val description = OverviewDates.dayTooltip(day, focusSeconds)
    HelpTooltip(description, modifier, enabled = !future) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(CellHeight)
                .alpha(if (future) 0.55f else 1f)
                .background(t.primary.opacity(calendarAlpha(day.completed)), RoundedCornerShape(CellRadius))
                .drawBehind {
                    if (day.date == today) drawRoundRect(t.primary, cornerRadius = CornerRadius(CellRadius.toPx()), style = Stroke(TodayStroke.toPx()))
                }
                .clearAndSetSemantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                OverviewDates.label(day.date, "d"),
                style = DeadlinerType.callout.copy(fontFeatureSettings = "tnum").withLineHeight(DeadlinerType.calloutLineHeight),
                color = t.onSurface,
                maxLines = 1,
            )
        }
    }
}
