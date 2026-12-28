package com.deadliner.windows.ui.overview.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.DeadlinerCheckBox
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import com.deadliner.windows.ui.overview.OverviewHoverBubble
import com.deadliner.windows.ui.overview.charts.CategoryBarChart
import com.deadliner.windows.ui.overview.charts.ChartBarSegment
import com.deadliner.windows.ui.overview.charts.ChartBubblePlacement
import com.deadliner.windows.ui.overview.charts.ChartHover
import com.deadliner.windows.ui.overview.charts.ChartHoverBox
import com.deadliner.windows.ui.overview.charts.ChartLegendItem

/** 「显示逾期」的设置（Mac `@AppStorage("overview.showOverdue")`，默认开）。 */
internal const val SHOW_OVERDUE_KEY = "overview.showOverdue"

/**
 * 每日完成（Mac `OverviewDailyCard`，OverviewCharts.swift:128-187；overview-cards §4.3）：近 7 天的堆叠柱，上方「显示逾期」复选框
 * （caption，`overview.showOverdue`，默认开）。坐标范围始终包含逾期，开关不改变它；图例始终有两项。
 */
@Composable
fun DailyCard(
    days: List<DayCount>,
    settings: SettingsStore,
    modifier: Modifier = Modifier,
) {
    val colors = OverviewColors.current
    val revision by settings.revision.collectAsState()
    val showOverdue = remember(revision) { settings.boolean(SHOW_OVERDUE_KEY, true) }
    var hover by remember { mutableStateOf<ChartHover?>(null) }
    OverviewCard(tr("每日完成"), modifier, subtitle = tr("近 7 天")) {
        if (days.isEmpty()) {
            OverviewEmptyChart()
            return@OverviewCard
        }
        DeadlinerCheckBox(
            checked = showOverdue,
            onCheckedChange = { settings.putBoolean(SHOW_OVERDUE_KEY, it) },
            label = tr("显示逾期"),
            textStyle = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
        )
        fun lines(day: DayCount) = listOfNotNull(
            trGrouped("完成 %lld 项", day.completed),
            if (showOverdue) trGrouped("逾期 %lld 项", day.overdue) else null,
        )
        fun title(day: DayCount) = OverviewDates.labelKey(day.date, "M月d日 EEE")
        val description = chartDescription(days.map { title(it) to lines(it) })
        ChartHoverBox(
            hover,
            ChartBubblePlacement.PLOT_TOP,
            bubble = { at -> days.getOrNull(at.index)?.let { OverviewHoverBubble(title(it), lines(it)) } },
        ) {
            CategoryBarChart(
                categories = days.map { OverviewDates.label(it.date, "EEE") },
                stacks = days.map { day ->
                    listOfNotNull(
                        ChartBarSegment(day.completed.toDouble(), colors.completed),
                        if (showOverdue) ChartBarSegment(day.overdue.toDouble(), colors.overdue) else null,
                    )
                },
                height = 200.dp,
                corner = 4.dp,
                modifier = Modifier.semantics { contentDescription = description },
                yMax = maxOf(1, days.maxOf { it.completed + it.overdue }).toDouble(),
                legend = listOf(ChartLegendItem(tr("已完成"), colors.completed), ChartLegendItem(tr("逾期"), colors.overdue)),
                onHover = { hover = it },
            )
        }
    }
}

/** 图表的无障碍说明（Swift Charts 会给每个图元生成）：每个类别一行「标题 内容, 内容」，文字与悬停气泡相同。 */
internal fun chartDescription(items: List<Pair<String, List<String>>>): String =
    items.joinToString("\n") { (title, lines) -> "$title ${lines.joinToString(", ")}" }
