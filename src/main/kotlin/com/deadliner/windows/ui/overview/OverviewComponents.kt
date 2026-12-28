package com.deadliner.windows.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.BusyLabel
import com.deadliner.windows.ui.components.MiuixCardShape
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.softShadow
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Warning

// 概览各卡片共用的容器（Mac Features/Overview/OverviewView.swift:26-166、OverviewWorkbench.swift:394-403；overview-page §4）。
//
// 卡片会放进等高的行（[OverviewRow]、[OverviewGrid] 用 `IntrinsicSize.Max`），所以卡片内部**不能**用 `BoxWithConstraints`、
// `LazyRow` / `LazyColumn`、`SubcomposeLayout`（查询固有尺寸时直接抛异常）；需要宽度时在 Canvas 里取 `size`，或写自定义 `Layout`（gaps §1.13）。

/** 概览里各状态的颜色（OverviewView.swift:43-51）。 */
@Immutable
class OverviewColors(private val t: DeadlinerPalette) {
    val completed: Color get() = Color(0xFF10B981)
    val pending: Color get() = t.primary
    val overdue: Color get() = t.error
    val abandoned: Color get() = t.abandoned

    /** 专注统一用青绿色，与菜单栏和专注页一致。 */
    val focus: Color get() = Color(0xFF14B8A6)

    /** 超前完成、提前完成（Mac `IndicatorStatus.completedAhead / completedEarly.solid(t)`，跟自定义状态色走）。 */
    val ahead: Color get() = IndicatorStatus.COMPLETED_AHEAD.solid(t)
    val early: Color get() = IndicatorStatus.COMPLETED_EARLY.solid(t)

    companion object {
        val current: OverviewColors
            @Composable @ReadOnlyComposable
            get() = OverviewColors(LocalPalette.current)
    }
}

/** 概览的间距（Mac `MiuixCard.gap` = 10；网格列间距是 `LazyVGrid` 的默认值 8，行间距 18）。 */
object OverviewMetrics {
    val cardPadding = 18.dp
    val cardSpacing = 14.dp
    val rowGap = 10.dp
    val gridColumnGap = 8.dp
    val gridRowGap = 18.dp

    /** 页面里的按钮高（Mac 常规尺寸 24）。 */
    val buttonHeight = 24.dp
}

/**
 * 概览卡片的底色与描边（OverviewView.swift:131-140）：`t.groupBg`、圆角 28、内侧 1 宽描边。不裁剪（悬停气泡要能伸出卡片），
 * 没有阴影和悬停上浮。Mac 深色时在底色下面再铺一层 `onSurface × 0.035`，被不透明的 groupBg 盖住，省略。
 */
@Composable
fun Modifier.overviewCardBackground(): Modifier {
    val t = LocalPalette.current
    return background(t.groupBg, MiuixCardShape).border(1.dp, t.onSurface.opacity(if (t.isDark) 0.10f else 0.07f), MiuixCardShape)
}

/**
 * 概览卡片（OverviewView.swift:84-104）：内边距 18、间距 14；标题行（headline 行高 16，右侧 caption 副标题，基线对齐）+ [content]。
 * 占满给的宽度；放进等高行时由 [modifier]（`weight(1f).fillMaxHeight()`）拉高，内容贴顶。
 */
@Composable
fun OverviewCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalPalette.current
    Column(
        modifier.fillMaxWidth().overviewCardBackground().padding(OverviewMetrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(OverviewMetrics.cardSpacing),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight),
                color = t.onSurface,
                modifier = Modifier.weight(1f).alignByBaseline(),
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
                    color = t.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        content()
    }
}

/**
 * 一行卡片（OverviewView.swift:26-38）：[columns] > 1 时并排、等宽等高（取最高的一张），间距 10；单列时纵向排列，间距 10，不拉伸。
 * 每一项收到要套在最外层的 Modifier：`OverviewRow(columns, { m -> TodayCard(…, modifier = m) }, { m -> … })`。
 * 多列时所有项排成一行（[columns] 只决定横排还是竖排，同 Mac）。
 */
@Composable
fun OverviewRow(columns: Int, vararg items: @Composable (Modifier) -> Unit, modifier: Modifier = Modifier) {
    if (columns > 1) {
        Row(
            modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(OverviewMetrics.rowGap),
        ) {
            for (item in items) item(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OverviewMetrics.rowGap)) {
            for (item in items) item(Modifier.fillMaxWidth())
        }
    }
}

/**
 * 卡片网格（Mac `LazyVGrid(columns: … count: min(columns, 2), spacing: 18)`，OverviewWorkbench.swift:307、474）：
 * 列间距 8、行间距 18；同一行等高；最后一行不满时空着，卡片宽度不变。[items] 同 [OverviewRow]。
 */
@Composable
fun OverviewGrid(columns: Int, items: List<@Composable (Modifier) -> Unit>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OverviewMetrics.gridRowGap)) {
        if (columns <= 1) {
            for (item in items) item(Modifier.fillMaxWidth())
            return@Column
        }
        for (row in items.chunked(columns)) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(OverviewMetrics.gridColumnGap),
            ) {
                for (item in row) item(Modifier.weight(1f).fillMaxHeight())
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * 悬停气泡（OverviewView.swift:108-129）：标题 caption2 次要色，每行 caption 半粗、等宽数字；内边距 7 / 4、圆角 7、1 宽描边、
 * 阴影黑 0.18。不折行，不响应鼠标，出现消失都没有动画。位置由图表的覆盖层决定。
 */
@Composable
fun OverviewHoverBubble(title: String, lines: List<String>, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(7.dp)
    Column(
        modifier
            .softShadow(shape, Color.Black.copy(alpha = 0.18f), 4.dp, y = 1.dp)
            .background(t.groupBg, shape)
            .border(1.dp, t.onSurface.opacity(0.12f), shape)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            title,
            style = DeadlinerType.caption2.withLineHeight(DeadlinerType.captionLineHeight),
            color = t.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        for (line in lines) {
            Text(
                line,
                style = DeadlinerType.caption.weight(FontWeight.SemiBold).copy(fontFeatureSettings = "tnum").withLineHeight(DeadlinerType.captionLineHeight),
                color = t.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** 没有数据时的占位（OverviewView.swift:142-152）：callout 次要色，最小高 120，居中。 */
@Composable
fun OverviewEmptyChart(modifier: Modifier = Modifier, text: String = tr("暂无数据")) {
    val t = LocalPalette.current
    Box(modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
        Text(text, style = DeadlinerType.callout, color = t.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/**
 * 标题 + 大数字（OverviewView.swift:154-166）：标题 caption 次要色，数字圆体 28 Bold、[tint] 色，间距 4，居中。
 * [value] 原样显示（Mac 是普通插值，不带千分位）。多个并排时每个传 `Modifier.weight(1f)`。
 */
@Composable
fun OverviewBigNumber(title: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
            color = t.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Text(value, style = DeadlinerType.rounded(28f, FontWeight.Bold), color = tint, maxLines = 1)
    }
}

/** 读取失败（OverviewWorkbench.swift:394-403）：警告图标 + 说明，下面「重试」。左对齐，按内容宽。 */
@Composable
fun OverviewError(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Regular.Warning, null, Modifier.size(14.dp), t.onSurfaceVariant)
            Text(message, style = DeadlinerType.body, color = t.onSurfaceVariant)
        }
        StandardButton(tr("重试"), onRetry, height = OverviewMetrics.buttonHeight)
    }
}

/**
 * 整块的加载中（Mac `ProgressView("加载月份…").frame(maxWidth: .infinity, minHeight: 240)`）：32 的环加文字，居中。
 * [minHeight]：「加载月份…」240，「计算所选区间…」「加载复盘…」200，「加载年度贡献…」不设（gaps §1.21）。
 * 小号的（「加载同期数据…」「正在生成月度洞察…」）直接用 `BusyLabel(text)`。
 */
@Composable
fun OverviewLoading(text: String, modifier: Modifier = Modifier, minHeight: Dp = 0.dp) {
    Box(modifier.fillMaxWidth().heightIn(min = minHeight), contentAlignment = Alignment.Center) {
        BusyLabel(text, size = 32.dp)
    }
}
