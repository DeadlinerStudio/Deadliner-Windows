package com.deadliner.windows.ui.archive

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.ArchiveStore
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.icons.AppIcons
import com.deadliner.windows.ui.tasks.TaskCard
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Target
import java.time.Instant

@Composable
fun ArchiveContent(
    tasks: List<TaskItem>,
    habits: List<ArchiveStore.ArchivedHabit>,
    categories: Map<String, CategoryItem>,
    now: Instant,
    layout: CardLayout = CardLayout.SINGLE,
    loaded: Boolean = true,
    onTapTask: ((TaskItem) -> Unit)? = null,
    onRestoreHabit: ((ArchiveStore.ArchivedHabit) -> Unit)? = null,
    onDeleteHabit: ((ArchiveStore.ArchivedHabit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    if (!loaded) return
    if (tasks.isEmpty() && habits.isEmpty()) {
        Box(modifier.fillMaxSize().testTag(ArchiveTags.EMPTY), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(AppIcons.archive, null, Modifier.size(36.dp), t.onSurfaceVariant)
                Text(tr("还没有归档的内容。已完成或已放弃的任务可以在右键菜单中归档。"), style = DeadlinerType.callout, color = t.onSurfaceVariant)
            }
        }
        return
    }
    val scroll = rememberScrollState()
    val activity = rememberScrollbarActivity()
    Box(modifier.fillMaxSize().revealsScrollbar(activity)) {
        Column(
            Modifier.fillMaxSize().padding(end = scrollbarGutter()).verticalScroll(scroll)
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 32.dp)
                .readableWidth(layout.maxContentWidth.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (tasks.isNotEmpty()) {
                ArchiveSectionTitle(tr("任务"))
                CardGrid(tasks, layout.columnCount, TaskItem::id) { task ->
                    HelpTooltip(tr("点击取消归档或删除")) {
                        // Mac `.contentShape(RoundedRectangle).onTapGesture`（ArchiveView.swift:90-93）：没有悬停、按下底色，
                        // 只有卡片自己的悬停上浮。键盘焦点照 Windows 画焦点框（圆角同卡片）。
                        val source = remember { MutableInteractionSource() }
                        val focused by source.collectIsFocusedAsState()
                        val tap = if (onTapTask == null) Modifier else Modifier
                            .focusVisual(focused, t.onSurface, Tokens.Radius.card.dp)
                            .clickable(source, indication = null, role = Role.Button) { onTapTask(task) }
                        TaskCard(task, categories[task.categoryId], now, Modifier.then(tap).groupAlpha(0.72f))
                    }
                }
            }
            if (habits.isNotEmpty()) {
                ArchiveSectionTitle(tr("习惯"))
                GroupedSection {
                    for (habit in habits) key(habit.id) {
                        GroupedRow(habit.name, Icons.Regular.Target, categoryColor(habit.colorHex, t.primary)) {
                            PlainTextButton(tr("恢复"), t.primary, { onRestoreHabit?.invoke(habit) }, Modifier.testTag(ArchiveTags.restoreHabit(habit.id)), enabled = onRestoreHabit != null)
                            PlainTextButton(tr("删除"), t.error, { onDeleteHabit?.invoke(habit) }, Modifier.testTag(ArchiveTags.deleteHabit(habit.id)), enabled = onDeleteHabit != null)
                        }
                    }
                }
            }
        }
        OverlayVerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), activity, PlatformScrollbars.alwaysVisible)
    }
}

@Composable
private fun ArchiveSectionTitle(title: String) {
    Text(title, Modifier.padding(start = 4.dp), color = LocalPalette.current.onSurfaceVariant, style = DeadlinerType.body.weight(FontWeight.SemiBold))
}
