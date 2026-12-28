package com.deadliner.windows.ui.brief

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.DailyBriefContent
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import com.deadliner.windows.ui.components.scrollbarGutter
import com.deadliner.windows.ui.habits.HabitCheckCircle

/** 每日概览内容的尺寸（Mac `DailyBriefView`，App/DailyBrief.swift:97-145；1pt = 1dp）。 */
object DailyBriefMetrics {
    /** 内容区（Mac `.frame(width: 400, height: 480)`，:145）；窗口按它打包，不可拉伸。 */
    const val WIDTH = 400
    const val HEIGHT = 480

    /** 四周内边距（`.padding(20)`，:144）。 */
    val padding = 20.dp

    /** 头部、滚动区、按钮行之间（`VStack(spacing: 14)`，:97）。 */
    val sectionSpacing = 14.dp

    /** 标题与日期之间（`VStack(spacing: 2)`，:99）。 */
    val headerSpacing = 2.dp

    /** 两组之间（`VStack(spacing: 16)`，:106）。 */
    val groupSpacing = 16.dp

    /** 组标题与内容之间（`VStack(spacing: 8)`，:152）。 */
    val groupInnerSpacing = 8.dp

    /** 组内行间距（`VStack(spacing: 7)`，:160）。 */
    val rowSpacing = 7.dp

    /** 组底块内边距（`.padding(12)`，:162）。 */
    val blockPadding = 12.dp

    /** 行内元素间距（`HStack(spacing: 8)`；`Spacer(minLength: 8)` 两侧也有这 8，标题到右侧文字至少 24，:110-117）。 */
    val rowItemSpacing = 8.dp

    /** 任务状态圆点（`.frame(width: 8, height: 8)`，:111）。 */
    val dotSize = 8.dp

    /** title2（17pt Bold）一行的高度：SwiftUI 在 2x 下实测 20.5pt，中英文相同（2026-12-10 按 :97-145 的结构离屏排版）。 */
    val title2LineHeight = 20.5.dp

    /**
     * 习惯行的圈 / 勾（`Image(systemName:)` 跟组的 `.callout` 走，:123、:161）：SF Symbols 的框 14 × 14、圆直径 12，
     * 名称因此从底块内 22 处起（2026-12-10 同上实测：框 x 32–46，圆的墨迹 33–45，名称 54）。
     */
    val habitIconFrame = 14.dp
    val habitIconDiameter = 12.dp
}

/** 测试用标签。 */
object DailyBriefTags {
    const val ROOT = "dailyBrief.root"
    const val SCROLL = "dailyBrief.scroll"
    const val TASK_ROW = "dailyBrief.task"
    const val HABIT_ROW = "dailyBrief.habit"
    const val TASK_BLOCK = "dailyBrief.tasks"
    const val HABIT_BLOCK = "dailyBrief.habits"
}

/**
 * 每日概览的内容（Mac `DailyBriefView`，App/DailyBrief.swift:88-150）：不依赖 AppModel，截图与交互测试直接渲染。
 * 名字用 Mac 的 `DailyBriefView`，避免与数据类 [DailyBriefContent]（`app/DailyBrief.kt`）同名。
 *
 * 结构（daily-brief §6、§10.9）：
 * ```
 * Column(padding 20, spacedBy 14)
 * ├ 头部：「今日概览」（title2 Bold）/ 日期（callout，secondary），间距 2
 * ├ 滚动区（占据剩余高度，两组一起滚，spacedBy 16）
 * │   ├「正在进行的任务」N：圆点（状态色）· 标题一行 · 剩余时间（caption 等宽数字，逾期用错误色）
 * │   └「今天的习惯」N：勾 / 圈 · 名称一行 · 进度「done/target单位」
 * └ 按钮行（右对齐）：「打开 Deadliner」（普通按钮）「知道了」（强调按钮，Mac 默认按钮）
 * ```
 * 组为空时只显示一行空状态文字（无底块）。行不可点击、没有悬停和右键菜单（同 Mac）。
 * 底色用 `pageBg`（Mac 窗口底色）；分组底块 `groupBg` 与它同色，只体现为 12 的内边距（daily-brief §6 表注，不要「修正」）。
 * 按键（Enter =「知道了」、Esc 关闭）由窗口处理（[DailyBriefKeys]）；焦点在按钮上时 Enter / 空格按那个按钮。
 */
@Composable
fun DailyBriefView(
    content: DailyBriefContent,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    Column(
        modifier
            .fillMaxSize()
            .background(t.pageBg)
            .padding(DailyBriefMetrics.padding)
            .testTag(DailyBriefTags.ROOT),
        verticalArrangement = Arrangement.spacedBy(DailyBriefMetrics.sectionSpacing),
    ) {
        BriefHeader(content.date)
        BriefGroups(content, Modifier.weight(1f).fillMaxWidth())
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            // 顺序照 Mac（:134-142）：普通按钮在左、默认按钮在右；最小宽度 96 是 Win11 对话框手感（daily-brief §10.9）。
            StandardButton(tr("打开 Deadliner"), onOpenApp, minWidth = DialogButtonMinWidth)
            AccentButton(tr("知道了"), onDismiss, minWidth = DialogButtonMinWidth)
        }
    }
}

/** 头部（:98-104）：标题 + 日期，左对齐。 */
@Composable
private fun BriefHeader(date: String) {
    val t = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(DailyBriefMetrics.headerSpacing)) {
        FixedLineText(
            tr("今日概览"),
            style = DeadlinerType.title2.weight(FontWeight.Bold),
            lineHeight = DailyBriefMetrics.title2LineHeight,
            color = t.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FixedLineText(
            date,
            style = DeadlinerType.callout,
            lineHeight = DeadlinerType.calloutLineHeight,
            color = t.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 滚动区（:105-133）：两组一起滚，头部和按钮行固定。滚动条叠在右侧、静止时不显示（Mac 叠放滚动条）；
 * Windows「始终显示滚动条」时内容让出 [scrollbarGutter]，滚动条常显在这段空白里（C13）。
 */
@Composable
private fun BriefGroups(content: DailyBriefContent, modifier: Modifier) {
    val scroll = rememberScrollState()
    val activity = rememberScrollbarActivity()
    val gutter = scrollbarGutter()
    Box(modifier.revealsScrollbar(activity)) {
        Column(
            Modifier.fillMaxSize().padding(end = gutter).verticalScroll(scroll).testTag(DailyBriefTags.SCROLL),
            verticalArrangement = Arrangement.spacedBy(DailyBriefMetrics.groupSpacing),
        ) {
            BriefGroup(
                title = tr("正在进行的任务"),
                count = content.tasks.size,
                empty = tr("没有进行中的任务"),
                blockTag = DailyBriefTags.TASK_BLOCK,
            ) {
                content.tasks.forEach { TaskLineRow(it) }
            }
            BriefGroup(
                title = tr("今天的习惯"),
                count = content.habits.size,
                empty = tr("今天没有要打卡的习惯"),
                blockTag = DailyBriefTags.HABIT_BLOCK,
            ) {
                content.habits.forEach { HabitLineRow(it) }
            }
        }
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(scroll),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            activity,
            alwaysVisible = PlatformScrollbars.alwaysVisible,
        )
    }
}

/**
 * 分组模板（Mac `group(title:count:empty:content:)`，:151-167）：标题行「标题 数量」（HStack 默认间距 8、竖直居中），
 * 下面是空状态文字，或 12 内边距、16 圆角的底块（行间距 7，占满宽度）。数量是原样数字（key `%lld`，无千分位）。
 */
@Composable
private fun BriefGroup(
    title: String,
    count: Int,
    empty: String,
    blockTag: String,
    rows: @Composable () -> Unit,
) {
    val t = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(DailyBriefMetrics.groupInnerSpacing)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FixedLineText(title, DeadlinerType.headline, DeadlinerType.headlineLineHeight, t.onSurface, maxLines = 1)
            FixedLineText(
                count.toString(),
                style = DeadlinerType.caption.weight(FontWeight.SemiBold),
                lineHeight = DeadlinerType.captionLineHeight,
                color = t.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (count == 0) {
            FixedLineText(empty, DeadlinerType.callout, DeadlinerType.calloutLineHeight, t.onSurfaceVariant)
        } else {
            val shape = RoundedCornerShape(Tokens.Radius.field.dp)
            Column(
                Modifier
                    .testTag(blockTag)
                    .fillMaxWidth()
                    .background(t.groupBg, shape)
                    .padding(DailyBriefMetrics.blockPadding),
                verticalArrangement = Arrangement.spacedBy(DailyBriefMetrics.rowSpacing),
            ) { rows() }
        }
    }
}

/**
 * 任务行（:109-118）：圆点用状态色（`status.solid`，跟设置里的自定义状态色）；剩余时间逾期时用 `t.error`
 * （不跟自定义色），否则 secondary。`HStack(spacing: 8)` + `Spacer(minLength: 8)`：标题最多到右侧文字前 24。
 */
@Composable
private fun TaskLineRow(line: DailyBriefContent.TaskLine) {
    val t = LocalPalette.current
    BriefRow(
        leading = { Box(Modifier.size(DailyBriefMetrics.dotSize).background(line.status.solid(t), CircleShape)) },
        title = line.task.title,
        trailing = line.remaining,
        trailingColor = if (line.isOverdue) t.error else t.onSurfaceVariant,
        tag = DailyBriefTags.TASK_ROW,
    )
}

/** 习惯行（:121-130）：已完成实心勾（`completedCheck`）、未完成空心圈（secondary），右侧「完成数/目标数单位」。 */
@Composable
private fun HabitLineRow(line: DailyBriefContent.HabitLine) {
    val t = LocalPalette.current
    BriefRow(
        leading = {
            HabitCheckCircle(
                completed = line.isCompleted,
                color = if (line.isCompleted) t.completedCheck else t.onSurfaceVariant,
                modifier = Modifier.size(DailyBriefMetrics.habitIconFrame),
                diameter = DailyBriefMetrics.habitIconDiameter,
                inkShift = 0.dp,
            )
        },
        title = line.habit.name,
        trailing = line.progress,
        trailingColor = t.onSurfaceVariant,
        tag = DailyBriefTags.HABIT_ROW,
    )
}

/** 一行（15 高）：前导图形 · 标题（callout，一行尾部省略）· 至少 8 的空白 · 右侧文字（caption 等宽数字）。 */
@Composable
private fun BriefRow(
    leading: @Composable () -> Unit,
    title: String,
    trailing: String,
    trailingColor: Color,
    tag: String,
) {
    val t = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(DailyBriefMetrics.rowItemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        FixedLineText(
            title,
            style = DeadlinerType.callout,
            lineHeight = DeadlinerType.calloutLineHeight,
            color = t.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(DailyBriefMetrics.rowItemSpacing))
        FixedLineText(
            trailing,
            style = DeadlinerType.caption.copy(fontFeatureSettings = "tnum"),
            lineHeight = DeadlinerType.captionLineHeight,
            color = trailingColor,
            maxLines = 1,
        )
    }
}
