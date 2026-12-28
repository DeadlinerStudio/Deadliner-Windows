package com.deadliner.windows.ui.tasks

import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.ui.components.MenuEntry
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Archive
import io.github.composefluent.icons.regular.ArrowUndo
import io.github.composefluent.icons.regular.CalendarAdd
import io.github.composefluent.icons.regular.CalendarClock
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.Delete
import io.github.composefluent.icons.regular.DocumentSearch
import io.github.composefluent.icons.regular.Edit
import io.github.composefluent.icons.regular.Link
import io.github.composefluent.icons.regular.Prohibited
import io.github.composefluent.icons.regular.Star
import io.github.composefluent.icons.regular.StarOff

/**
 * 卡片菜单（Mac `TaskCard.menu`，`Features/Tasks/TaskCard.swift:156-180`）：悬停「…」按钮与右键菜单共用，顺序与启用规则照抄。
 * [withToggle] 为 true 时（右键菜单，Mac 112-118）最前面多一项「标记完成 / 取消完成」，已放弃时禁用。
 */
fun taskCardMenu(task: TaskItem, actions: TaskCardActions, withToggle: Boolean): List<MenuEntry> = buildList {
    if (withToggle) {
        // Mac 用 arrow.uturn.backward.circle / checkmark.circle；Fluent 没有 ArrowUndoCircle，用 ArrowUndo（勘误 E11）。
        add(
            MenuEntry.Action(
                label = if (task.isCompleted) tr("取消完成") else tr("标记完成"),
                icon = if (task.isCompleted) Icons.Regular.ArrowUndo else Icons.Regular.CheckmarkCircle,
                enabled = !task.isAbandoned,
                onClick = actions.toggleComplete,
            ),
        )
    }
    actions.detail?.let { add(MenuEntry.Action(tr("查看详情"), Icons.Regular.DocumentSearch, onClick = it)) }
    add(MenuEntry.Action(tr("编辑"), Icons.Regular.Edit, onClick = actions.open))
    add(
        MenuEntry.Action(
            label = if (task.isStarred) tr("取消标星") else tr("标星"),
            icon = if (task.isStarred) Icons.Regular.StarOff else Icons.Regular.Star,
            onClick = actions.toggleStar,
        ),
    )
    if (task.state == TaskState.ACTIVE && task.dueAt != null) {
        add(
            MenuEntry.Submenu(
                label = tr("延期"),
                icon = Icons.Regular.CalendarClock,
                entries = TaskDisplaySettings.postponeOptions.map { option ->
                    MenuEntry.Action(option.title, onClick = { actions.postpone(option.amount, option.inHours) })
                },
            ),
        )
    }
    if (TaskCommands.canApply(TaskAction.MARK_GIVE_UP, task.state)) {
        add(
            MenuEntry.Action(
                label = if (task.isAbandoned) tr("取消放弃") else tr("放弃"),
                icon = if (task.isAbandoned) Icons.Regular.ArrowUndo else Icons.Regular.Prohibited,
                onClick = actions.toggleGiveUp,
            ),
        )
    }
    val archivable = TaskCommands.canApply(TaskAction.MARK_ARCHIVE, task.state)
    add(
        MenuEntry.Action(
            label = if (archivable) tr("归档") else tr("归档（需先完成或放弃）"),
            icon = Icons.Regular.Archive,
            enabled = archivable,
            onClick = actions.archive,
        ),
    )
    add(MenuEntry.Action(tr("复制分享链接"), Icons.Regular.Link, onClick = actions.share))
    add(MenuEntry.Action(tr("share.androidMenu"), Icons.Regular.Link, enabled = task.dueAt != null, onClick = actions.shareAndroid))
    val addToCalendar = actions.addToCalendar
    if (addToCalendar != null && task.dueAt != null) {
        add(MenuEntry.Action(tr("添加到日历"), Icons.Regular.CalendarAdd, onClick = addToCalendar))
    }
    add(MenuEntry.Divider)
    add(MenuEntry.Action(tr("选择"), Icons.Regular.CheckmarkCircle, onClick = actions.select))
    add(MenuEntry.Action(tr("删除"), Icons.Regular.Delete, destructive = true, onClick = actions.delete))
}
