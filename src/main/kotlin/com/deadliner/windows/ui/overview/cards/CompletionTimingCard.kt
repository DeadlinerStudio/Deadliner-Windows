package com.deadliner.windows.ui.overview.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.groupedString
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.overview.OverviewCard
import com.deadliner.windows.ui.overview.OverviewEmptyChart
import kotlin.math.roundToInt

/** 分段条：高、段间距、一段至少多宽（OverviewStatCards.swift:274-286）。 */
private val BarHeight = 12.dp
private val SegmentGap = 2.dp
private val SegmentMin = 4.dp

/**
 * 完成时机（Mac `OverviewCompletionTimingCard`，OverviewStatCards.swift:263-307；overview-cards §4.14）：分段胶囊条、四行计数和说明。
 * [subtitle] 为 null 时是「按开始、截止与完成时间推算」。
 */
@Composable
fun CompletionTimingCard(
    counts: Map<CompletionTiming, Int>,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val t = LocalPalette.current
    val total = CompletionTiming.entries.sumOf { counts[it] ?: 0 }
    OverviewCard(tr("完成时机"), modifier, subtitle = subtitle ?: tr("按开始、截止与完成时间推算")) {
        if (total == 0) {
            OverviewEmptyChart(text = tr("这段时间没有可比较的已完成任务"))
            return@OverviewCard
        }
        SegmentBar(CompletionTiming.entries.mapNotNull { timing -> (counts[timing] ?: 0).takeIf { it > 0 }?.let { it to timing.status.solid(t) } }, total)
        for (timing in CompletionTiming.entries) TimingRow(timing, counts[timing] ?: 0, total)
        FixedLineText(
            tr("超前：开始前就完成；提前：比截止日早至少一天。没有截止时间的任务只计超前完成。"),
            DeadlinerType.caption, DeadlinerType.captionLineHeight, t.onSurfaceVariant,
        )
    }
}

/**
 * 分段条的各段 (左, 右)，px：每段宽 `max(4, 总宽 × 占比 − 2)`，段间 2。总长因此比 [width] 短 2（最后一段也减了 2），照 Mac；
 * 边缘取整到像素，缝才清晰。
 */
internal fun timingSegments(values: List<Int>, total: Int, width: Float, gap: Float, min: Float): List<Pair<Float, Float>> {
    var x = 0f
    return values.map { value ->
        val right = x + maxOf(min, width * value / total - gap)
        val segment = x.roundToInt().toFloat() to right.roundToInt().toFloat()
        x = right + gap
        segment
    }
}

/** 整条裁成胶囊（`.clipShape(Capsule())`），中间各段是直角。 */
@Composable
private fun SegmentBar(segments: List<Pair<Int, Color>>, total: Int) {
    Box(
        Modifier.fillMaxWidth().height(BarHeight).drawBehind {
            val spans = timingSegments(segments.map { it.first }, total, size.width, SegmentGap.toPx(), SegmentMin.toPx())
            val end = spans.last().second
            val capsule = Path().apply { addRoundRect(RoundRect(Rect(0f, 0f, end, size.height), CornerRadius(minOf(end, size.height) / 2))) }
            clipPath(capsule) {
                spans.forEachIndexed { i, (left, right) -> drawRect(segments[i].second, Offset(left, 0f), Size(right - left, size.height)) }
            }
        },
    )
}

/** 一种时机：圆点、名称、数量（半粗）、占比（宽 44，右对齐）。数量为 0 也显示。 */
@Composable
private fun TimingRow(timing: CompletionTiming, count: Int, total: Int) {
    val t = LocalPalette.current
    val digits = DeadlinerType.callout.copy(fontFeatureSettings = "tnum")
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).background(timing.status.solid(t), CircleShape))
        FixedLineText(timing.title, DeadlinerType.callout, DeadlinerType.calloutLineHeight, t.onSurface, Modifier.weight(1f))
        FixedLineText(groupedString(count), digits.weight(FontWeight.SemiBold), DeadlinerType.calloutLineHeight, t.onSurface, maxLines = 1)
        FixedLineText(
            OverviewFormats.timingPercent(count, total), digits.copy(textAlign = TextAlign.End), DeadlinerType.calloutLineHeight, t.onSurfaceVariant,
            Modifier.width(44.dp), maxLines = 1,
        )
    }
}
