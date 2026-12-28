package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.PeriodCount
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import com.deadliner.windows.ui.overview.charts.macGradient

/**
 * 完成时间分布（Mac `OverviewPeriodCard`，OverviewStatCards.swift:25-55；overview-cards §4.9）：各时段的胶囊条。
 * 英文时段名比 36 宽，在单词中间断开（Overn / ight），照 Mac（N1）。
 */
@Composable
fun PeriodCard(
    periods: List<PeriodCount>,
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    OverviewCard(tr("完成时间分布"), modifier) {
        if (periods.all { it.count == 0 }) {
            OverviewEmptyChart(text = tr("暂无已完成数据"))
            return@OverviewCard
        }
        val peak = maxOf(1, periods.maxOf { it.count })
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (item in periods) {
                CapsuleBarRow(
                    item.period.title, 36.dp, if (item.count == 0) 0f else item.count.toFloat() / peak, t.primary,
                    groupedString(item.count), 24.dp, barHeight = 12.dp, minFill = 10.dp,
                )
            }
        }
    }
}

/**
 * 名称、胶囊条、数值一行（完成时间分布、时间投入的分类）：底是整条淡色胶囊，前景按 [fraction] 取宽、至少 [minFill]，为 0 时不画；
 * 前景是 SwiftUI `Color.gradient` 的竖向渐变。宽度在绘制时取，所以可以放进等高行。
 * [labelWidth] 固定，[singleLineLabel] 时放不下就截断；数值右对齐，至少宽 [valueWidth]。
 */
@Composable
internal fun CapsuleBarRow(
    label: String,
    labelWidth: Dp,
    fraction: Float,
    color: Color,
    value: String,
    valueWidth: Dp,
    barHeight: Dp,
    minFill: Dp,
    singleLineLabel: Boolean = false,
) {
    val t = LocalPalette.current
    val track = t.onSurface.opacity(0.06f)
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FixedLineText(
            label, DeadlinerType.callout, DeadlinerType.calloutLineHeight, t.onSurface, Modifier.width(labelWidth),
            maxLines = if (singleLineLabel) 1 else Int.MAX_VALUE,
            overflow = if (singleLineLabel) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
        Box(
            Modifier.weight(1f).height(barHeight).drawBehind {
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
                if (fraction <= 0f) return@drawBehind
                val fill = maxOf(minFill.toPx(), size.width * fraction)
                drawRoundRect(macGradient(color, 0f, size.height), size = Size(fill, size.height), cornerRadius = CornerRadius(minOf(fill, size.height) / 2))
            },
        )
        FixedLineText(
            value, DeadlinerType.callout.copy(fontFeatureSettings = "tnum", textAlign = TextAlign.End), DeadlinerType.calloutLineHeight,
            t.onSurfaceVariant, Modifier.widthIn(min = valueWidth), maxLines = 1,
        )
    }
}
