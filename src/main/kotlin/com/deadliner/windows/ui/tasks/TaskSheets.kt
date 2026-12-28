package com.deadliner.windows.ui.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.tasks.detail.TaskDetailSheet
import com.deadliner.windows.ui.tasks.editor.TaskEditorSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 任务相关的窗口内弹窗宿主（主窗口根部，不缩放；Mac `TaskSheets`，`Features/Tasks/TaskInteractions.swift:60-114`）：
 * 编辑器（`taskList.editor`）、详情（`taskList.detail`）、卡片的删除确认（`taskList.pendingDelete`）与「操作失败」（`taskList.actionError`）。
 *
 * - Mac 把这些挂在任务页和今天页上（`TaskListView.swift:160`、`TodayView.swift:200`），切到别的页面弹窗随页面消失：
 *   详情、删除确认、「操作失败」只在这两页显示，切走时清掉（不保存编辑器里的修改，同 Mac）。
 * - 任务页与今天页互切：Mac 两页各挂一套弹窗、共用同一个 store。删除确认与「操作失败」用 `isPresented` 的 Binding，离开时
 *   写回 nil，不会带到另一页；编辑器与详情用 `.sheet(item:)`，`item` 不变，在另一页接着显示（2026-12-10 在 macOS 27.2 上用
 *   同样写法的小程序实测）。这里相同，只是编辑器不重建，未保存的修改还在。离开之后才到的出错提示留着，回来时显示（同 `HabitSheetsHost`）。
 * - 编辑器也用于灵感「整理成任务」（Mac 由 `CaptureView` 自己弹同一个 `TaskEditorSheet`，`CaptureView.swift:109-110`）：
 *   编辑器在任何页面都显示，归属打开它时所在的页面；切到别的页面时关掉（任务页与今天页之间互切不关，两页共用这一套弹窗）。
 * - 保存成功后（Mac `TaskEditorSheet.swift:178-185`：先存、再回调、再关）：任务页 / 今天页打开的编辑器只让被编辑的卡片
 *   重播进度动画（`sweep.editing(id)`，TaskInteractions.swift:67-68；灵感页的编辑器没有这一步）；请求带的 `onSaved`
 *   （灵感标记为已整理）在宿主的协程里执行，编辑器关闭不会打断它。
 * - 详情 → 编辑（Mac :64-65, 76-78, 84-87）：点「编辑」先记下 id、关闭详情；详情退出动画结束后再读草稿打开编辑器，
 *   读不到（已删除）就不开。两个弹窗任何时刻不同时出现。
 * - 专注计时冲突（Mac `DeadlinerApp.swift:377-387`，应用根部）在 `GlobalOverlays`。
 */
@Composable
fun TaskSheetsHost(model: AppModel) {
    val store = model.taskList
    val commands = model.taskCommands
    val scope = rememberCoroutineScope()
    var editAfterDetail by remember { mutableStateOf<String?>(null) }
    val page = model.page
    val onTaskPage = page.hostsTaskSheets
    val editor = store.editor
    // 编辑器归属的页面：请求第一次组合时所在的页面（打开编辑器的命令先切页、再设请求，两步在同一帧里完成）。
    val editorHome = remember(editor?.id) { page }

    DisposableEffect(page) {
        onDispose {
            if (onTaskPage) {
                store.pendingDelete = null
                store.pendingAndroidShare = null
                store.actionError = null
            }
        }
    }
    LaunchedEffect(page) {
        if (!onTaskPage) {
            store.detail = null
            editAfterDetail = null
        }
        if (store.editor != null && !sameSheetPage(editorHome, page)) store.editor = null
    }

    editor?.let { request ->
        key(request.id) {
            TaskEditorSheet(
                model = model,
                draft = request.draft,
                onClose = { if (store.editor?.id == request.id) store.editor = null },
                onSavedTask = { id ->
                    if (editorHome.hostsTaskSheets) store.sweep = store.sweep.editing(id)
                    request.onSaved?.let { callback ->
                        scope.launch {
                            try {
                                callback(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                System.err.println("[WARN][editor] onSaved failed: ${e.javaClass.simpleName}: ${e.message}")
                            }
                        }
                    }
                },
            )
        }
    }
    if (!onTaskPage) return

    store.detail?.let { request ->
        key(request) {
            TaskDetailSheet(
                model = model,
                taskId = request.id,
                onEdit = {
                    editAfterDetail = request.id
                    store.detail = null
                },
                onClose = { store.detail = null },
                onExited = {
                    val id = editAfterDetail
                    editAfterDetail = null
                    if (id != null) {
                        scope.launch {
                            val draft = try {
                                commands.draft(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                System.err.println("[WARN][detail] draft read failed: ${e.javaClass.simpleName}: ${e.message}")
                                null
                            }
                            if (draft != null) store.editor = TaskListStore.EditorRequest(draft)
                        }
                    }
                },
            )
        }
    }

    store.pendingAndroidShare?.let { taskId ->
        ConfirmDialog(
            title = tr("share.androidCopy"),
            message = tr("share.androidSummary"),
            buttons = listOf(
                DialogButton(tr("share.copy"), DialogButtonRole.DEFAULT) {
                    store.perform {
                        commands.copyShareLink(taskId, TaskShareLink.Format.ANDROID_V6)
                        store.show(tr("已复制分享链接"))
                    }
                },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { store.pendingAndroidShare = null },
        )
    }

    store.pendingDelete?.let { task ->
        ConfirmDialog(
            title = tr("确定要删除「%@」吗？", task.title),
            message = tr("启用同步后，删除也会同步到手机。"),
            buttons = listOf(
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { store.perform { commands.delete(task.id) } },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { store.pendingDelete = null },
        )
    }

    store.actionError?.let { message ->
        AlertDialog(tr("操作失败"), message, onDismissRequest = { store.actionError = null })
    }
}

/** 挂着任务弹窗（详情、删除确认、「操作失败」）的页面：任务页与今天页（Mac `TaskListView.swift:160`、`TodayView.swift:200`）。 */
private val Page.hostsTaskSheets: Boolean get() = this == Page.TASKS || this == Page.TODAY

/** 编辑器在两页之间切换时是否保留：同一页，或任务页与今天页互切。 */
private fun sameSheetPage(a: Page, b: Page): Boolean = a == b || (a.hostsTaskSheets && b.hostsTaskSheets)
