package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewColors

/**
 * 完成的任务（Mac `OverviewTitlesCard`，OverviewStatCards.swift:239-259；overview-cards §4.13）：标题胶囊自动换行。
 * [title] 为 null 时是「M月完成的任务」。没有标题时卡片照样显示，副标题「0 个」（A67 = a）。
 * 比一行还长的标题在末尾截断（Mac 的 `FlowLayout` 会让它伸出卡片）。
 */
@Composable
fun TitlesCard(
    review: MonthReview,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    val t = LocalPalette.current
    val tint = OverviewColors.current.completed.opacity(0.14f)
    val heading = title ?: tr("%@完成的任务", review.monthStart?.let { OverviewDates.labelKey(it, "M月") } ?: tr("所选区间"))
    OverviewCard(heading, modifier, subtitle = trGrouped("%lld 个", review.completedTitles.size)) {
        WrappingRow(6.dp, Modifier.fillMaxWidth()) {
            for (name in review.completedTitles) {
                FixedLineText(
                    name, DeadlinerType.caption, DeadlinerType.captionLineHeight, t.onSurface,
                    Modifier.background(tint, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Mac `FlowLayout`（CommonControls.swift:53-93）：从左到右排，放不下就换行；行距与列距都是 [spacing]，每行高取最高的一项。
 * 不用 Compose 的 `FlowRow`：在 `IntrinsicSize.Max` 的等高行里，它算出的高度比实际排出来的大很多，整行卡片会被撑高。
 */
@Composable
private fun WrappingRow(spacing: Dp, modifier: Modifier, content: @Composable () -> Unit) =
    Layout(content, modifier, remember(spacing) { WrapPolicy(spacing) })

/** [WrappingRow] 的测量：实际排布与固有高度用同一个 [arrange]，所以等高行里两者一致。 */
private class WrapPolicy(private val spacing: Dp) : MeasurePolicy {
    private class Rows(val positions: List<IntOffset>, val height: Int)

    private fun arrange(sizes: List<IntSize>, width: Int, gap: Int): Rows {
        var x = 0
        var y = 0
        var rowHeight = 0
        val positions = sizes.map { size ->
            if (x > 0 && x + gap + size.width > width) {
                y += rowHeight + gap
                x = 0
                rowHeight = 0
            }
            val left = if (x > 0) x + gap else 0
            x = left + size.width
            rowHeight = maxOf(rowHeight, size.height)
            IntOffset(left, y)
        }
        return Rows(positions, y + rowHeight)
    }

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val item = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(item) }
        val result = arrange(placeables.map { IntSize(it.width, it.height) }, constraints.maxWidth, spacing.roundToPx())
        return layout(constraints.maxWidth, constraints.constrainHeight(result.height)) {
            placeables.forEachIndexed { i, placeable -> placeable.place(result.positions[i]) }
        }
    }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = height(measurables, width)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = height(measurables, width)

    private fun IntrinsicMeasureScope.height(measurables: List<IntrinsicMeasurable>, width: Int): Int {
        val sizes = measurables.map {
            val itemWidth = minOf(width, it.maxIntrinsicWidth(Constraints.Infinity))
            IntSize(itemWidth, it.maxIntrinsicHeight(itemWidth))
        }
        return arrange(sizes, width, spacing.roundToPx()).height
    }
}
