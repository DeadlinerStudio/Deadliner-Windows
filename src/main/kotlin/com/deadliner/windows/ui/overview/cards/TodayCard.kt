package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.stores.OverviewToday
import com.deadliner.windows.ui.overview.OverviewBigNumber
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors

/** 一行大数字的间距：`HStack` 的默认值。 */
internal val BigNumberGap = 8.dp

/**
 * 今日概况（Mac `OverviewTodayCard`，OverviewStatCards.swift:6-23；overview-cards §4.8）：五个大数字。
 * [focusSeconds] 默认 0：Mac 的工作台没有传这一项，照搬（A43 = a，恒为 `0m`）。
 */
@Composable
fun TodayCard(
    today: OverviewToday,
    modifier: Modifier = Modifier,
    focusSeconds: Long = 0,
) {
    val c = OverviewColors.current
    OverviewCard(tr("今日概况"), modifier) {
        BigNumberRow(
            Triple(tr("今日完成"), "${today.completed}", c.completed),
            Triple(tr("待完成"), "${today.pending}", c.pending),
            Triple(tr("今日逾期"), "${today.overdue}", c.overdue),
            Triple(tr("已放弃"), "${today.abandoned}", c.abandoned),
            Triple(tr("今日专注"), OverviewFormats.focusCompact(focusSeconds), c.focus),
        )
    }
}

/** 均分一行的大数字（标题、数值、颜色）；标题折行时其余的垂直居中（`HStack` 的默认对齐）。 */
@Composable
internal fun BigNumberRow(vararg items: Triple<String, String, Color>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BigNumberGap), verticalAlignment = Alignment.CenterVertically) {
        for ((title, value, tint) in items) OverviewBigNumber(title, value, tint, Modifier.weight(1f))
    }
}
