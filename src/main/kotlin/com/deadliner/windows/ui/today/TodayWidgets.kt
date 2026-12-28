package com.deadliner.windows.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight

// 「今天」页各模块共用的小部件（Mac `TodayView.swift:578-602`、`TodayExtras.swift:173-208`）。共享文件：切片只用、不改。

/**
 * 「今天」页上浅色底板与概要格子的底色（Mac `t.onSurface.opacity(t.isDark ? 0.06 : 0.035)`）：乘在 onSurface 自带的不透明度上。
 */
@Composable
@ReadOnlyComposable
fun todayPanelFill(): Color {
    val t = LocalPalette.current
    return t.onSurface.opacity(if (t.isDark) 0.06f else 0.035f)
}

/**
 * 「今天」页上的浅色底板（Mac `todayPanel(_:padding:)`，TodayExtras.swift:202-208）：四周留 [padding]、占满宽度、
 * 底色 [todayPanelFill]、圆角 20（`MiuixRadius.group`）。7 天条、灵感卡片、Lifi 卡片用。
 * 修饰符顺序同 Mac：先占满宽度、画底，再留内边距；调用方的内容左对齐。
 */
@Composable
fun Modifier.todayPanel(padding: Dp = 14.dp): Modifier =
    fillMaxWidth().background(todayPanelFill(), RoundedCornerShape(Tokens.Radius.group.dp)).padding(padding)

/**
 * 概要中的一格（Mac `TodayStat`，TodayView.swift:577-602）：上面是数值（圆体 24 Bold、等宽数字、[tint] 色、一行，放不下时
 * 最小缩到 0.6 倍），下面是说明（callout、次要文字色、一行）；两行间距 2，左右 16、上下 12，底色 [todayPanelFill]、圆角 28。
 * 占满给它的宽度（Mac `frame(maxWidth: .infinity)`），一行几格由调用方（概要，`TodayPlan.summaryPerRow`）决定。
 */
@Composable
fun TodayStat(title: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Column(
        modifier
            .fillMaxWidth()
            .background(todayPanelFill(), RoundedCornerShape(Tokens.Radius.card.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            value,
            Modifier.clampLineBox(STAT_VALUE_LINE_HEIGHT),
            style = DeadlinerType.rounded(STAT_VALUE_SIZE, FontWeight.Bold, monospacedDigits = true)
                .withLineHeight(STAT_VALUE_LINE_HEIGHT)
                .copy(color = tint),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = (STAT_VALUE_SIZE * STAT_MIN_SCALE).sp, maxFontSize = STAT_VALUE_SIZE.sp, stepSize = 0.5.sp),
        )
        Text(
            title,
            style = DeadlinerType.callout.withLineHeight(STAT_TITLE_LINE_HEIGHT),
            color = t.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 概要数值的字号与最小缩放（Mac `.font(.system(size: 24, …))`、`.minimumScaleFactor(0.6)`）。 */
private const val STAT_VALUE_SIZE = 24f
private const val STAT_MIN_SCALE = 0.6f

/**
 * 概要格两行的固定行高（2026-12-09 对照 `today-standard-1300-light` 中英文实测）：数值 28.3、说明 14.32（SF 12pt 的自然行高），
 * 格子高 69、数值与说明的位置都与 Mac 相同（英文说明低 0.5）。不固定时含中文的数值（「1小时20分」）会因回退字体把格子撑高 2.5。
 */
private val STAT_VALUE_LINE_HEIGHT = 28.3.dp
private val STAT_TITLE_LINE_HEIGHT = 14.32.dp

/**
 * 把一行文字的行框限制在 [lineHeight]（取整到像素，同 Compose 排单行文字）以内，字形从顶上照常画。固定行高后，数值里有中文（「1小时20分」）时
 * 回退字体的上下伸部与圆体不同，Skia 按各段字体分别分配行高，合起来仍比 [lineHeight] 高约 0.5（2x 下 57 → 58px），
 * 格子变成 69.5、把下面的分组推低 0.5（`today-standard-1300` 实测）。不能直接给 `height`：那样自动缩放会把放得下的中文数值也缩一档。
 */
private fun Modifier.clampLineBox(lineHeight: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val height = minOf(placeable.height, lineHeight.roundToPx()).coerceIn(constraints.minHeight, constraints.maxHeight)
    layout(placeable.width, height) { placeable.place(0, 0) }
}

/**
 * 「今天」页上分区的小标题（Mac `TodaySectionTitle`，TodayExtras.swift:174-199）：13 SemiBold、次要文字色、左边留 4，
 * 按第一行基线对齐、间距 6 排：[title]，可选的 [count]（等宽数字，次要文字色 × 0.8），可选的 [detail]（caption、常规字重）；高 16。
 * 「接下来 7 天」「灵感」「Lifi 今日建议」等用；任务分组标题另有展开箭头，由 S1 自己画（Mac `taskSection`）。
 */
@Composable
fun TodaySectionTitle(title: String, modifier: Modifier = Modifier, count: Int? = null, detail: String? = null) {
    val t = LocalPalette.current
    val style = DeadlinerType.body.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.headlineLineHeight)
    // 整行固定 16 高（Mac 实测）：带数量时标题与数字按基线排，中英文行框差 0.5，不固定会把小标题撑到 16.5。
    Row(modifier.padding(start = 4.dp).height(DeadlinerType.headlineLineHeight), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.alignByBaseline(), style = style, color = t.onSurfaceVariant)
        if (count != null) {
            Text(
                tr("%lld", count),
                Modifier.alignByBaseline(),
                style = style.copy(fontFeatureSettings = "tnum"),
                color = t.onSurfaceVariant.opacity(0.8f),
            )
        }
        if (detail != null) {
            Text(
                detail,
                Modifier.alignByBaseline(),
                style = DeadlinerType.caption.weight(FontWeight.Normal).withLineHeight(DeadlinerType.captionLineHeight),
                color = t.onSurfaceVariant,
            )
        }
    }
}
