package com.deadliner.windows.ui.tasks

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.MenuButton
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.SearchField
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Add
import io.github.composefluent.icons.regular.ArrowSort
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.ColumnTriple
import io.github.composefluent.icons.regular.Filter
import io.github.composefluent.icons.regular.Flash
import io.github.composefluent.icons.regular.Grid
import io.github.composefluent.icons.regular.RowTriple
import io.github.composefluent.icons.regular.Sparkle
import io.github.composefluent.icons.regular.Star
import io.github.composefluent.icons.filled.CheckmarkCircle as CheckmarkCircleFilled
import io.github.composefluent.icons.filled.Filter as FilterFilled

/** 头部条里便于测试定位的标记。 */
object TasksHeaderTags {
    const val LAYOUT = "tasks.header.layout"
    const val FILTER = "tasks.header.filter"
    const val SELECT = "tasks.header.select"
    const val SORT = "tasks.header.sort"
    const val LIFI = "tasks.header.lifi"
    const val QUICK_ADD = "tasks.header.quickAdd"
    const val NEW_TASK = "tasks.header.newTask"
    const val SEARCH = "tasks.header.search"
}

/** 搜索框宽度（参考图实测约 287，窄窗口可以缩到 160）。 */
private val SearchWidth = 287.dp
private val SearchMinWidth = 160.dp

/** 「显示方式」三段的图标（Mac `rectangle.grid.1x2` / `square.grid.2x2` / `square.grid.3x2`；Fluent 没有同名图标，勘误 E11）。 */
internal val CardLayout.icon: ImageVector
    get() = when (this) {
        CardLayout.SINGLE -> Icons.Regular.RowTriple
        CardLayout.DOUBLE -> Icons.Regular.Grid
        CardLayout.TRIPLE -> Icons.Regular.ColumnTriple
    }

/**
 * 任务页头部条右侧的命令（Mac 工具栏，`Features/Tasks/TaskListView.swift:60-136`；外观按 Windows 11 命令栏）。从左到右：
 * 显示方式 ｜ 筛选 ｜ 选择 ｜ 排序 ｜ Lifi AI（有 Lifi 时）｜ 快速添加 ｜ 新建任务 ｜ 搜索框。
 * 「从日历导入」不做（Windows 没有系统日历读取接口）。
 */
@Composable
internal fun RowScope.TasksHeaderCommands(
    store: TaskListStore,
    categories: Map<String, CategoryItem>,
    layout: CardLayout,
    onLayoutChange: (CardLayout) -> Unit,
    selecting: Boolean,
    onToggleSelect: () -> Unit,
    onNewCategory: () -> Unit,
    onShowCategories: () -> Unit,
    onLifi: (() -> Unit)?,
    onQuickAdd: () -> Unit,
    onNewTask: () -> Unit,
) {
    HelpTooltip(tr("显示方式")) {
        SegmentedControl(
            segments = CardLayout.entries.map { Segment(it, icon = it.icon, contentDescription = it.title) },
            selected = layout,
            onSelect = onLayoutChange,
            modifier = Modifier.testTag(TasksHeaderTags.LAYOUT),
        )
    }
    MenuButton(
        icon = if (store.isFiltered) Icons.Filled.FilterFilled else Icons.Regular.Filter,
        tooltip = tr("只看星标，或按分类、完成时机筛选"),
        entries = { filterMenu(store, categories, onNewCategory, onShowCategories) },
        modifier = Modifier.testTag(TasksHeaderTags.FILTER),
    )
    CommandBarButton(
        icon = if (selecting) Icons.Filled.CheckmarkCircleFilled else Icons.Regular.CheckmarkCircle,
        tooltip = tr("多选任务（也可以按住 ⌘ 点按卡片）"),
        onClick = onToggleSelect,
        modifier = Modifier.testTag(TasksHeaderTags.SELECT),
        contentDescription = if (selecting) tr("完成选择") else tr("选择"),
    )
    MenuButton(
        icon = Icons.Regular.ArrowSort,
        tooltip = tr("排序"),
        entries = {
            TaskListStore.SortOrder.entries.map { order ->
                MenuEntry.Radio(order.label, selected = store.sortOrder == order, onClick = { store.sortOrder = order })
            }
        },
        modifier = Modifier.testTag(TasksHeaderTags.SORT),
    )
    if (onLifi != null) {
        CommandBarButton(
            Icons.Regular.Sparkle,
            tr("和 Lifi AI 对话（⌘L）"),
            onLifi,
            Modifier.testTag(TasksHeaderTags.LIFI),
            contentDescription = tr("Lifi AI"),
        )
    }
    CommandBarButton(
        Icons.Regular.Flash,
        tr("一句话快速添加任务或习惯（⌥⌘N）"),
        onQuickAdd,
        Modifier.testTag(TasksHeaderTags.QUICK_ADD),
        contentDescription = tr("快速添加"),
    )
    CommandBarButton(
        Icons.Regular.Add,
        tr("新建任务（⌘N）"),
        onNewTask,
        Modifier.testTag(TasksHeaderTags.NEW_TASK),
        contentDescription = tr("新建任务"),
    )
    SearchField(
        value = store.searchText,
        onValueChange = { store.searchText = it },
        placeholder = tr("搜索任务"),
        modifier = Modifier.testTag(TasksHeaderTags.SEARCH).weight(1f, fill = false).widthIn(min = SearchMinWidth, max = SearchWidth),
    )
}

/**
 * 「筛选」菜单（Mac 72-98，02 §1.3）：只看星标 ｜ 分类（全部分类 ｜ 按 sortOrder 的分类、未分类）、新建分类…、分类详情…、
 * 完成时机（全部任务 ｜ 超前 / 提前 / 按时 / 逾期完成）。内联单选的组名不显示（Mac 内联 Picker）。
 */
internal fun filterMenu(
    store: TaskListStore,
    categories: Map<String, CategoryItem>,
    onNewCategory: () -> Unit,
    onShowCategories: () -> Unit,
): List<MenuEntry> = buildList {
    add(MenuEntry.Toggle(tr("只看星标"), checked = store.starredOnly, icon = Icons.Regular.Star, onClick = { store.starredOnly = !store.starredOnly }))
    add(MenuEntry.Divider)
    add(MenuEntry.Radio(tr("全部分类"), selected = store.categoryFilter == null, onClick = { store.categoryFilter = null }))
    add(MenuEntry.Divider)
    categories.values.sortedBy { it.sortOrder }.forEach { category ->
        add(MenuEntry.Radio(category.name, selected = store.categoryFilter == category.id, onClick = { store.categoryFilter = category.id }))
    }
    add(
        MenuEntry.Radio(
            tr("未分类"),
            selected = store.categoryFilter == TaskListStore.UNCATEGORIZED,
            onClick = { store.categoryFilter = TaskListStore.UNCATEGORIZED },
        ),
    )
    add(MenuEntry.Action(tr("新建分类…"), onClick = onNewCategory))
    add(MenuEntry.Action(tr("分类详情…"), onClick = onShowCategories))
    add(MenuEntry.Radio(tr("全部任务"), selected = store.timingFilter == null, onClick = { store.timingFilter = null }))
    add(MenuEntry.Divider)
    CompletionTiming.entries.forEach { timing ->
        add(MenuEntry.Radio(timing.title, selected = store.timingFilter == timing, onClick = { store.timingFilter = timing }))
    }
}
