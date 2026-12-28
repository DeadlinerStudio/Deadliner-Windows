package com.deadliner.windows.ui.categories

import androidx.compose.runtime.Composable
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.stores.TaskCommandError
import com.deadliner.windows.stores.TaskCommandException
import com.deadliner.windows.stores.TaskListStore

/**
 * 分类相关的窗口内弹窗宿主（主窗口根部，与 `TaskSheetsHost` 并列），开关都在 [AppModel]：
 * - `showingNewCategory`：「文件 → 新建分类…」和任务页筛选菜单的「新建分类…」，保存后只关闭（Mac DeadlinerApp.swift:338-343、TaskListView.swift:168-172）；
 * - `showingCategoryBrowser`：任务页筛选菜单的「分类详情…」（TaskListView.swift:173-184）；
 * - `editorNewCategory`、`editorManageCategories`：任务编辑器里的「新建」「管理分类…」，叠在编辑器之上（TaskEditorSheet.swift:143-153）。
 */
@Composable
fun CategorySheetsHost(model: AppModel) {
    val commands = model.categoryCommands
    if (model.showingNewCategory) {
        val close = { model.showingNewCategory = false }
        NewCategorySheet(commands, onCreated = { close() }, onCancel = close)
    }
    if (model.showingCategoryBrowser) {
        CategoryBrowserSheet(
            commands = commands,
            onClose = { model.showingCategoryBrowser = false },
            // 先关弹窗再开编辑器，两个不同时出现。任务刚被删掉、读不到草稿时弹「操作失败」（gaps G5；Mac 只是关闭）。
            onOpenTask = { id ->
                model.showingCategoryBrowser = false
                model.taskList.perform {
                    val draft = model.taskCommands.draft(id) ?: throw TaskCommandException(TaskCommandError.NOT_FOUND)
                    model.taskList.editor = TaskListStore.EditorRequest(draft)
                }
            },
            onFilterTasks = { filter ->
                model.showingCategoryBrowser = false
                model.taskList.categoryFilter = filter
            },
        )
    }
    model.editorNewCategory?.let { onCreated ->
        NewCategorySheet(
            commands = commands,
            onCreated = { id ->
                model.editorNewCategory = null
                onCreated(id)
            },
            onCancel = { model.editorNewCategory = null },
        )
    }
    model.editorManageCategories?.let { onClosed ->
        CategoryManagerSheet(
            commands = commands,
            onClose = {
                model.editorManageCategories = null
                onClosed()
            },
        )
    }
}
