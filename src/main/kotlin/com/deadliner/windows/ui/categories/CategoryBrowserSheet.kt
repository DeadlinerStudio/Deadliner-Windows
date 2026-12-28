package com.deadliner.windows.ui.categories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.Grouped
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.*
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.Star
import io.github.composefluent.icons.regular.ArrowLeft
import io.github.composefluent.icons.regular.ChevronRight
import io.github.composefluent.icons.regular.Filter
import io.github.composefluent.icons.regular.Options
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId

@Composable
fun CategoryBrowserSheet(
    commands: CategoryCommands,
    onClose: () -> Unit,
    onOpenTask: (taskId: String) -> Unit,
    onFilterTasks: (filter: String) -> Unit,
) {
    var entries by remember { mutableStateOf(emptyList<CategoryCommands.BrowserEntry>()) }
    var selected by remember { mutableStateOf<CategoryCommands.BrowserEntry?>(null) }
    var manager by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val entry = selected
    var contents by remember(entry, revision) { mutableStateOf<CategoryCommands.Contents?>(null) }
    LaunchedEffect(commands, revision) {
        try { entries = commands.browserEntries() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: tr("操作失败") }
    }
    LaunchedEffect(commands, revision, entry) {
        if (entry != null) {
            try { contents = commands.contents(entry.category?.id) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: tr("操作失败") }
        }
    }
    val now = rememberMinuteTick().toInstant()
    val zone = LocalClock.current.zone
    DeadlinerSheet(title = if (entry == null) tr("分类") else entry.category?.name ?: tr("未分类"),
        onDismissRequest = onClose, width = 520.dp, height = 600.dp,
        onPrimary = if (entry == null) onClose else null, pageKey = entry,
        onPreviewKey = { event ->
            val back = entry != null && event.type == KeyEventType.KeyDown && event.isAltPressed &&
                !event.isCtrlPressed && !event.isMetaPressed && !event.isShiftPressed && event.key == Key.DirectionLeft
            if (back) selected = null
            back
        },
        navigationIcon = if (entry == null) null else { { CommandBarButton(Icons.Regular.ArrowLeft, tr("nav.back"), { selected = null }) } },
        headerActions = {
            if (entry == null) CommandBarButton(Icons.Regular.Options, tr("管理分类"), { manager = true })
            else CommandBarButton(Icons.Regular.Filter, tr("在任务页只看这个分类"), { onFilterTasks(entry.category?.id ?: TaskListStore.UNCATEGORIZED) })
        },
        footer = if (entry != null) null else { { AccentButton(tr("完成"), onClose, minWidth = DialogButtonMinWidth) } }) {
        key(entry) {
            GroupedForm(Modifier.fillMaxSize()) {
                if (entry == null) CategoryBrowserList(entries) { selected = it }
                else contents?.let { CategoryContentsView(it, now, zone, onOpenTask) }
            }
        }
    }
    if (manager) CategoryManagerSheet(commands, { manager = false }, onExited = { revision++ })
    error?.let { AlertDialog(tr("操作失败"), it, { error = null }) }
}

@Composable
fun CategoryBrowserList(entries: List<CategoryCommands.BrowserEntry>, onSelect: (CategoryCommands.BrowserEntry) -> Unit) {
    val t = LocalPalette.current
    FormGroup {
        entries.forEachIndexed { index, entry ->
            if (index > 0) FormDivider()
            // Mac grouped Form 里的 NavigationLink（CategoryBrowserSheet.swift:24-26）：没有 Material 涟漪；键盘焦点照 Windows 画焦点框，
            // 画在行里面（分组会裁掉行外的部分）。
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            Row(Modifier.fillMaxWidth().focusVisualInset(focused, t.onSurface)
                .clickable(source, indication = null, role = Role.Button) { onSelect(entry) }
                .heightIn(min = 46.dp).padding(horizontal = FormMetrics.rowPadding),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CategoryCircle(entry.category, fallback = t.system.gray)
                Text(entry.category?.name ?: tr("未分类"), Modifier.weight(1f), color = t.onSurface,
                    style = DeadlinerType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tr("%lld 个进行中 · %lld 个任务 · %lld 个习惯", Grouped(entry.active), Grouped(entry.tasks), Grouped(entry.habits)),
                    color = t.onSurfaceVariant, style = DeadlinerType.caption)
                Icon(Icons.Regular.ChevronRight, null, Modifier.size(12.dp), t.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun CategoryContentsView(contents: CategoryCommands.Contents, now: Instant, zone: ZoneId, onOpenTask: (taskId: String) -> Unit) {
    val t = LocalPalette.current
    if (contents.isEmpty) {
        FormGroup { FormRow { Text(tr("这个分类里还没有任务或习惯。"), style = DeadlinerType.body, color = t.onSurfaceVariant) } }
        return
    }
    val (active, finished) = contents.tasks.partition { it.state == TaskState.ACTIVE }
    CategoryTaskSection("进行中的任务（%lld）", active, now, zone, onOpenTask)
    if (contents.habits.isNotEmpty()) {
        FormGroup(header = tr("习惯（%lld）", Grouped(contents.habits.size))) {
            contents.habits.forEachIndexed { index, habit ->
                if (index > 0) FormDivider()
                // 与任务行相同的 HStack(spacing: 10)（CategoryBrowserSheet.swift:95），名字与任务标题左对齐。
                FormRow(spacing = 10.dp) {
                    Box(Modifier.size(10.dp).background(categoryColor(habit.colorHex, t.primary), CircleShape))
                    Text(habit.name, Modifier.weight(1f), style = DeadlinerType.body, color = t.onSurface)
                    if (habit.isArchived) Text(tr("已归档"), style = DeadlinerType.caption, color = t.onSurfaceVariant)
                }
            }
        }
    }
    CategoryTaskSection("已结束的任务（%lld）", finished, now, zone, onOpenTask)
}

@Composable
private fun CategoryTaskSection(title: String, tasks: List<TaskItem>, now: Instant, zone: ZoneId, open: (String) -> Unit) {
    if (tasks.isEmpty()) return
    val t = LocalPalette.current
    FormGroup(header = tr(title, Grouped(tasks.size))) {
        tasks.forEachIndexed { index, task ->
            if (index > 0) FormDivider()
            val color = TaskStatus.indicator(task, now, zone).solid(t)
            // Mac `.buttonStyle(.plain)`（CategoryBrowserSheet.swift:137）：悬停、按下都不画底色；键盘焦点照 Windows 画焦点框（画在行里面）。
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            HelpTooltip(tr("编辑任务")) {
                Row(Modifier.fillMaxWidth().focusVisualInset(focused, t.onSurface)
                    .clickable(source, indication = null, role = Role.Button) { open(task.id) }
                    .heightIn(min = FormMetrics.rowHeight).padding(horizontal = FormMetrics.rowPadding),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).background(color, CircleShape))
                    if (task.isStarred) Icon(Icons.Filled.Star, null, Modifier.size(10.dp), color)
                    Text(task.title, Modifier.weight(1f), style = DeadlinerType.body,
                        color = if (task.isCompleted || task.isAbandoned) t.onSurfaceVariant else t.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val archived = task.state == TaskState.ARCHIVED || task.state == TaskState.ABANDONED_ARCHIVED
                    Text(if (archived) tr("已归档") else TaskStatus.remainingText(task, now, zone = zone),
                        style = DeadlinerType.caption, color = t.onSurfaceVariant)
                }
            }
        }
    }
}
