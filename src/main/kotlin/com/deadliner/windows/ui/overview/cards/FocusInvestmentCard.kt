package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusRange
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import java.time.LocalDate

/**
 * 时间投入（Mac `OverviewFocusInvestmentCard`，OverviewStatCards.swift:199-237；overview-cards §4.12）：四个大数字加分类条
 * （`focus.shownCategories`）。日均按 [today] 算。
 */
@Composable
fun FocusInvestmentCard(
    focus: FocusRange,
    today: LocalDate,
    modifier: Modifier = Modifier,
) {
    val tint = OverviewColors.current.focus
    OverviewCard(tr("时间投入"), modifier, subtitle = tr("专注")) {
        if (focus.totalSeconds == 0L) {
            OverviewEmptyChart(text = tr("这段时间没有专注"))
            return@OverviewCard
        }
        BigNumberRow(
            Triple(tr("专注时长"), OverviewFormats.focusCompact(focus.totalSeconds), tint),
            Triple(tr("专注次数"), "${focus.sessions}", tint),
            Triple(tr("有专注的天数"), "${focus.activeDays}", tint),
            Triple(tr("日均专注"), OverviewFormats.focusCompact(OverviewFormats.focusDailyAverage(focus.daily, today)), tint),
        )
        val categories = focus.shownCategories
        val peak = maxOf(1L, categories.maxOfOrNull { it.seconds } ?: 1L)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (item in categories) {
                CapsuleBarRow(
                    item.title, 90.dp, item.seconds.toFloat() / peak, tint, OverviewFormats.focusCompact(item.seconds), 44.dp,
                    barHeight = 10.dp, minFill = 8.dp, singleLineLabel = true,
                )
            }
        }
    }
}
