package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.HistoryCounts
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.OverviewEmptyChart

/**
 * 状态分布的环图加图例（Mac `OverviewHistoryCard`，OverviewStatCards.swift:57-129；overview-cards §4.10、overview-page §10.11）：
 * 历史统计、状态分布、所选月成果。[completedTiming] 非空且有超前或提前时，把它们从「已完成」中分出来（`OverviewChartData.split`）。
 */
@Composable
fun HistoryCard(
    history: HistoryCounts,
    modifier: Modifier = Modifier,
    title: String = tr("历史统计"),
    subtitle: String? = null,
    completedTiming: Map<CompletionTiming, Int>? = null,
) {
    val t = LocalPalette.current
    val c = OverviewColors.current
    OverviewCard(title, modifier, subtitle = subtitle) {
        if (history.total == 0) {
            OverviewEmptyChart()
            return@OverviewCard
        }
        val split = OverviewChartData.split(history.completed, completedTiming)
        // 没有超前、提前时 split.plain 就是全部已完成，前两块为 0 不画，所以拆不拆都是同一个列表。
        val slices = listOf(
            DonutSlice(split.ahead.toDouble(), c.ahead),
            DonutSlice(split.early.toDouble(), c.early),
            DonutSlice(split.plain.toDouble(), c.completed),
            DonutSlice(history.onTime.toDouble(), c.pending),
            DonutSlice(history.overdue.toDouble(), c.overdue),
            DonutSlice(history.abandoned.toDouble(), c.abandoned),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DonutChart(slices) {
                Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    FixedLineText(tr("总计"), DeadlinerType.caption, DeadlinerType.captionLineHeight, t.onSurfaceVariant)
                    Text(
                        groupedString(history.total),
                        style = DeadlinerType.title2.weight(FontWeight.Bold).withLineHeight(DeadlinerType.title2LineHeight),
                        color = t.onSurface,
                        maxLines = 1,
                    )
                }
            }
            // 图例最宽 220，卡片窄时让出宽度（`.frame(maxWidth: 220)`）。
            Column(Modifier.weight(1f, fill = false).widthIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LegendRow(tr("已完成"), history.completed, c.completed)
                if (split.splits) {
                    LegendRow(tr("超前完成"), split.ahead, c.ahead, indented = true)
                    LegendRow(tr("提前完成"), split.early, c.early, indented = true)
                }
                LegendRow(tr("未完成"), history.onTime, c.pending)
                LegendRow(tr("逾期"), history.overdue, c.overdue)
                LegendRow(tr("已放弃"), history.abandoned, c.abandoned)
            }
        }
    }
}

/** 图例一行：圆点、名称、数量（右对齐）；[indented] 的是「已完成」的细分，字小一号、次要色。 */
@Composable
private fun LegendRow(name: String, count: Int, color: Color, indented: Boolean = false) {
    val t = LocalPalette.current
    val style = if (indented) DeadlinerType.caption else DeadlinerType.callout
    val lineHeight = if (indented) DeadlinerType.captionLineHeight else DeadlinerType.calloutLineHeight
    Row(
        Modifier.fillMaxWidth().padding(start = if (indented) 16.dp else 0.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(if (indented) 7.dp else 9.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        FixedLineText(name, style, lineHeight, if (indented) t.onSurfaceVariant else t.onSurface, Modifier.weight(1f))
        // `Spacer(minLength: 12)` 加两边各 8 的间距。
        Spacer(Modifier.width(28.dp))
        FixedLineText(groupedString(count), style.copy(fontFeatureSettings = "tnum"), lineHeight, t.onSurfaceVariant, maxLines = 1)
    }
}
