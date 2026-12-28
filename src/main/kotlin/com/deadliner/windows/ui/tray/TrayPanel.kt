package com.deadliner.windows.ui.tray

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.AppIcon
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.TodayDates
import com.deadliner.windows.tray.*
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.deadlinerGlass
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.habits.HabitCheckCircle
import com.deadliner.windows.ui.habits.HabitTexts
import com.deadliner.windows.ui.habits.ProgressRing
import com.deadliner.windows.ui.icons.AppIcons
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.Star
import io.github.composefluent.icons.regular.Add
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.ErrorCircle
import io.github.composefluent.icons.regular.Power
import io.github.composefluent.icons.regular.Window

internal data class TrayPanelActions(
    val menu: (TrayAction) -> Unit = {},
    val newTask: () -> Unit = {},
    val complete: (String) -> Unit = {},
    val check: (HabitItem) -> Unit = {},
)

@Composable
internal fun TrayPanelContent(
    summary: TraySummary,
    settings: TraySettings.Values,
    sync: SyncStatus,
    actions: TrayPanelActions = TrayPanelActions(),
    timerRow: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    val dashboard = settings.panelStyle == PanelStyle.DASHBOARD
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.width(if (dashboard) 360.dp else 330.dp).deadlinerGlass(shape).clip(shape).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(AppIcon.bitmap, null, Modifier.size(26.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                TrayText("Deadliner", DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight))
                Text(TodayDates.monthDayFullWeekday(summary.now), style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant)
            }
            if (summary.overdue > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SymbolIcon(Icons.Regular.ErrorCircle, 10f, t.error)
                    TrayText(tr("%lld 项逾期", summary.overdue), DeadlinerType.caption.copy(fontWeight = FontWeight.SemiBold), t.error)
                }
            }
        }
        if (timerRow != null) Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) { timerRow() }
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            for (section in settings.sections) {
                when (section) {
                    PanelSection.OVERVIEW -> Stats(summary, settings)
                    PanelSection.TASKS -> Tasks(summary, settings, actions.complete)
                    PanelSection.HABITS -> {
                        SectionTitle(tr("今日习惯 %lld/%lld", summary.habitsDone, summary.habitsTotal))
                        if (summary.habits.isEmpty()) EmptyLine(tr("今天没有需要打卡的习惯"))
                        else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            summary.habits.take(6).forEach { HabitLine(it, actions.check) }
                        }
                    }
                    PanelSection.FOCUS_CHART -> TrayFocusChart(summary, settings)
                    PanelSection.QUICK_ADD -> {
                        // Mac `.buttonStyle(.plain)`（MenuBarPanel.swift:332-342）：没有悬停、按下底色；键盘焦点照 Windows 画焦点框。
                        val source = remember { MutableInteractionSource() }
                        val focused by source.collectIsFocusedAsState()
                        Row(
                            Modifier.fillMaxWidth().height(30.dp).focusVisual(focused, t.onSurface, 15.dp)
                                .deadlinerGlass(CircleShape, t.accentFab).clip(CircleShape)
                                .clickable(source, indication = null, role = Role.Button, onClick = actions.newTask),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SymbolIcon(Icons.Regular.Add, 12f, Color.White)
                            TrayText(tr("新建任务…"), DeadlinerType.callout.copy(fontWeight = FontWeight.SemiBold), Color.White)
                        }
                    }
                    PanelSection.SYNC -> SyncLine(sync, summary)
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 14.dp), thickness = 0.5.dp, color = t.semantic.separatorColor)
        Footer(dashboard, actions.menu)
    }
}

@Composable
internal fun TrayText(text: String, style: TextStyle, color: Color = LocalPalette.current.onSurface, modifier: Modifier = Modifier) {
    Text(text, modifier, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = 2.dp), color = LocalPalette.current.onSurfaceVariant,
        style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight).copy(fontWeight = FontWeight.SemiBold))
}

@Composable
internal fun EmptyLine(text: String) = Text(text, style = DeadlinerType.callout, color = LocalPalette.current.onSurfaceVariant)

@Composable
private fun Stats(summary: TraySummary, settings: TraySettings.Values) {
    val stats = settings.stats.take(PanelStat.MAX_COUNT)
    if (settings.panelStyle == PanelStyle.LIST) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            stats.forEach { StatTile(summary, it, Modifier.weight(1f)) }
        }
    } else Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ProgressRing(if (summary.habitsTotal == 0) 0.0 else summary.habitsDone.toDouble() / summary.habitsTotal, size = 78.dp)
            TrayText(tr("习惯"), DeadlinerType.caption2, LocalPalette.current.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (pair in stats.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                pair.forEach { StatTile(summary, it, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatTile(summary: TraySummary, stat: PanelStat, modifier: Modifier) {
    val t = LocalPalette.current
    val tint = when (stat) {
        PanelStat.DUE_TODAY, PanelStat.DUE_TOMORROW, PanelStat.DUE_THIS_WEEK, PanelStat.PENDING_THIS_WEEK -> t.tertiary
        PanelStat.OVERDUE -> t.error
        PanelStat.FOCUS_TODAY, PanelStat.FOCUS_THIS_WEEK -> Color(0xFF10B981)
        else -> t.primary
    }
    Column(modifier.background(t.onSurface.copy(alpha = 0.06f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // 四格并排时允许标题自然换行，数值则优先在同一行显示完整。
        Text(stat.title, Modifier.fillMaxWidth(), color = tint,
            style = DeadlinerType.caption2.withLineHeight(DeadlinerType.captionLineHeight).copy(letterSpacing = 0.1.sp))
        val valueStyle = DeadlinerType.title3.withLineHeight(19.dp).copy(color = t.onSurface, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
        BasicText(summary.value(stat), Modifier.fillMaxWidth(), style = valueStyle, autoSize = StatValueSize(valueStyle.fontSize))
    }
}

/** 只缩小放不下的数值，避免 39h50 的末位单独换行。极长的计数在最小字号下仍能换行，不裁掉数字。 */
private data class StatValueSize(val normal: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = normal.value
        while (size > 10f && performLayout(constraints, text, size.sp).lineCount > 1) size -= 0.5f
        return size.sp
    }
}

@Composable
private fun Tasks(summary: TraySummary, settings: TraySettings.Values, complete: (String) -> Unit) {
    val range = settings.upcomingRange
    val rangeTitle = if (range == UpcomingRange.CUSTOM) settings.upcomingCustomRange?.label(summary.now.toLocalDate()) ?: range.title else range.title
    val tasks = summary.upcoming(range, settings.upcomingCustomRange)
    val limit = if (settings.panelStyle == PanelStyle.DASHBOARD) 4 else 6
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(if (range == UpcomingRange.ALL) tr("即将到期") else tr("即将到期 · %@", rangeTitle), Modifier.weight(1f, fill = false))
        if (tasks.size > limit) TrayText(tr("还有 %lld 个", tasks.size - limit),
            DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), LocalPalette.current.onSurfaceVariant, Modifier.padding(top = 2.dp))
    }
    if (tasks.isEmpty()) EmptyLine(if (range == UpcomingRange.ALL) tr("没有有截止时间的待办") else tr("%@没有到期的待办", rangeTitle))
    else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        tasks.take(limit).forEach { TaskLine(it, summary, complete) }
    }
}

@Composable
private fun TaskLine(task: TaskItem, summary: TraySummary, complete: (String) -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val active = hovered || focused
    val status = TaskStatus.indicator(task, summary.now.toInstant(), summary.now.zone)
    Row(
        Modifier.fillMaxWidth().height(28.dp).hoverable(source)
            .background(t.onSurface.copy(alpha = if (active) 0.08f else 0f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(status.solid(t), CircleShape))
        if (task.isStarred) SymbolIcon(Icons.Filled.Star, 10f, status.solid(t))
        TrayText(task.title, DeadlinerType.callout, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        // 保留可聚焦的按钮，Tab 与鼠标悬停都能显示完成控件。
        val help = tr("标记完成")
        HelpTooltip(help) {
            Box(Modifier.clip(CircleShape).clickable(source, indication = null, role = Role.Button) { complete(task.id) }
                .semantics { contentDescription = help }, contentAlignment = Alignment.Center) {
                if (active) SymbolIcon(Icons.Regular.CheckmarkCircle, 13f, t.onSurfaceVariant)
                else TrayText(TaskStatus.remainingText(task, summary.now.toInstant(), zone = summary.now.zone), DeadlinerType.caption, if (status == IndicatorStatus.PASSED) t.error else t.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HabitLine(habit: HabitItem, check: (HabitItem) -> Unit) {
    val t = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        HelpTooltip(HabitTexts.actionHelp(habit)) {
            // Mac `.buttonStyle(.plain)`（MenuBarPanel.swift:411-422）：没有悬停、按下底色；键盘焦点照 Windows 画焦点框。
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            Box(Modifier.focusVisual(focused, t.onSurface, 9.dp).clip(CircleShape)
                .clickable(source, indication = null, enabled = habit.canApplyPrimaryAction, role = Role.Button) { check(habit) }
                .semantics { contentDescription = HabitTexts.actionHelp(habit) }, contentAlignment = Alignment.Center) {
                if (habit.actionKind == HabitPrimaryActionKind.ADD_QUANTITY && !habit.isCompleted) {
                    Box(Modifier.height(18.dp).background(t.primary.copy(alpha = if (habit.canApplyPrimaryAction) 1f else 0.3f), CircleShape).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                        TrayText("+${habit.actionAmount}", DeadlinerType.caption2.copy(fontWeight = FontWeight.Bold), Color.White)
                    }
                } else HabitCheckCircle(habit.isCompleted, if (habit.isCompleted) t.completedCheck else t.onSurfaceVariant, Modifier.size(16.dp), 12.dp, 0.dp)
            }
        }
        TrayText(habit.name, DeadlinerType.callout, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        TrayText(HabitTexts.progress(habit), DeadlinerType.caption, t.onSurfaceVariant)
    }
}

@Composable
private fun SyncLine(status: SyncStatus, summary: TraySummary) {
    val t = LocalPalette.current
    val (icon, text, color) = when (status) {
        SyncStatus.Disabled -> Triple(AppIcons.syncDisabled, tr("未启用同步"), t.onSurfaceVariant)
        SyncStatus.BackingUp -> Triple(AppIcons.syncBackingUp, tr("正在备份云端…"), t.primary)
        SyncStatus.AwaitingConfirmation -> Triple(AppIcons.syncAwaiting, tr("同步等待确认"), t.system.orange)
        SyncStatus.Idle -> Triple(AppIcons.syncIdle, tr("等待同步"), t.onSurfaceVariant)
        SyncStatus.Syncing -> Triple(AppIcons.syncing, tr("正在同步…"), t.primary)
        is SyncStatus.Succeeded -> Triple(AppIcons.syncSucceeded, tr("已同步 %@", TimeFormats.shortTime(status.at.atZone(summary.now.zone))), t.system.green)
        is SyncStatus.Failed -> Triple(AppIcons.syncFailed, tr("同步失败：%@", status.message), t.error)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        SymbolIcon(icon, 10f, color)
        TrayText(text, DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color)
    }
}

private data class FooterItem(val action: TrayAction, val title: String, val icon: ImageVector, val shortcut: String? = null)

@Composable
private fun Footer(dashboard: Boolean, action: (TrayAction) -> Unit) {
    val items = listOf(
        FooterItem(TrayAction.OPEN, tr(if (dashboard) "打开" else "打开 Deadliner"), Icons.Regular.Window),
        FooterItem(TrayAction.SYNC, tr(if (dashboard) "同步" else "立即同步"), AppIcons.syncing, "Ctrl+R"),
        FooterItem(TrayAction.SETTINGS, tr(if (dashboard) "设置" else "设置…"), AppIcons.settings, "Ctrl+,"),
        FooterItem(TrayAction.QUIT, tr(if (dashboard) "退出" else "退出 Deadliner"), Icons.Regular.Power),
    )
    // 紧凑底栏总高为 caption 行高 + 上下各 10，按钮点击范围可伸入留白。
    if (dashboard) Row(Modifier.fillMaxWidth().height(DeadlinerType.captionLineHeight + 20.dp).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach {
            if (it.action == TrayAction.QUIT) Spacer(Modifier.weight(1f))
            HelpTooltip(it.title) { FooterButton(it, true, action) }
        }
    } else Column(Modifier.fillMaxWidth().padding(6.dp)) {
        items.forEach { FooterButton(it, false, action) }
    }
}

@Composable
private fun FooterButton(item: FooterItem, compact: Boolean, action: (TrayAction) -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val size = if (compact) Modifier.height(22.dp) else Modifier.fillMaxWidth().height(28.dp)
    val tint = if (compact && !hovered && !focused) t.onSurfaceVariant else t.onSurface
    Row(size.clip(RoundedCornerShape(8.dp)).background(t.onSurface.copy(alpha = if (hovered || focused) 0.08f else 0f))
        .hoverable(source).clickable(source, null, role = Role.Button) { action(item.action) }
        .padding(horizontal = if (compact) 0.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (compact) SymbolIcon(item.icon, 11f, tint)
        else Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) { SymbolIcon(item.icon, 13f, tint) }
        TrayText(item.title, if (compact) DeadlinerType.caption.copy(fontWeight = FontWeight.Medium) else DeadlinerType.callout, tint)
        if (!compact && item.shortcut != null) {
            Spacer(Modifier.weight(1f))
            TrayText(item.shortcut, DeadlinerType.callout, t.onSurfaceVariant)
        }
    }
}
