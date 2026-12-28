package com.deadliner.windows.ui.archive

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.Grouped
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.ArchiveStore
import com.deadliner.windows.stores.TaskCommandError
import com.deadliner.windows.stores.TaskCommandException
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.tasks.LocalTaskCardDisplay
import com.deadliner.windows.ui.tasks.TaskCardDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object ArchiveTags {
    const val SEARCH = "archive.search"
    const val EMPTY = "archive.empty"
    fun restoreHabit(id: String) = "archive.habit.$id.restore"
    fun deleteHabit(id: String) = "archive.habit.$id.delete"
}

@Composable
fun ArchivePage(model: AppModel) {
    val store = model.archive
    val tasks by store.tasks.collectAsState()
    val habits by store.habits.collectAsState()
    val categories by store.categories.collectAsState()
    val loaded by store.loaded.collectAsState()
    val revision by model.settings.revision.collectAsState()
    val layout = remember(revision) { CardLayout.fromStorage(model.settings.string(Tokens.CardLayout.storageKey)) }
    val display = remember(revision) { TaskCardDisplay.read(model.settings) }
    val now = rememberMinuteTick().toInstant()
    var selected by remember { mutableStateOf<TaskItem?>(null) }
    var deleteTask by remember { mutableStateOf<TaskItem?>(null) }
    var deleteHabit by remember { mutableStateOf<ArchiveStore.ArchivedHabit?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: TaskCommandException) {
                error = e.message
                // 操作基于过期列表时，提示原因并重读，避免继续对失效的行重试。
                if (e.error == TaskCommandError.INVALID_TRANSITION || e.error == TaskCommandError.NOT_FOUND)
                    store.refresh()
            }
            catch (e: Exception) { error = e.message ?: tr("操作失败") }
            finally { busy = false }
        }
    }
    LaunchedEffect(store) {
        try { store.reload() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: tr("操作失败") }
    }
    PageScaffold(header = {
        PageHeader(Page.ARCHIVE.title, tr("近 %lld 天归档的 %lld 个任务 · %lld 个习惯", Grouped(ArchiveStore.VISIBLE_DAYS), Grouped(tasks.size), Grouped(habits.size))) {
            SearchField(store.searchText, { store.searchText = it }, tr("搜索归档"), Modifier.widthIn(max = 220.dp).testTag(ArchiveTags.SEARCH))
        }
    }, atmosphereTone = LocalPalette.current.secondary) {
        CompositionLocalProvider(LocalTaskCardDisplay provides display) {
            ArchiveContent(store.visibleTasks(tasks), store.visibleHabits(habits), categories, now, layout, loaded,
                onTapTask = { if (!busy) selected = it },
                onRestoreHabit = { habit -> perform { store.restoreHabit(habit.id) } },
                onDeleteHabit = { if (!busy) deleteHabit = it })
        }
    }
    selected?.let { task ->
        ConfirmDialog(task.title, null, listOf(
            DialogButton(tr("取消归档"), DialogButtonRole.DEFAULT) { perform { model.taskCommands.unarchive(task.id) } },
            DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { deleteTask = task },
            DialogButton(tr("取消"), DialogButtonRole.CANCEL),
        ), { selected = null })
    }
    deleteTask?.let { task ->
        ConfirmDialog(tr("确定要删除「%@」吗？", task.title), tr("启用同步后，删除也会同步到手机。"), listOf(
            DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { perform { model.taskCommands.delete(task.id) } },
            DialogButton(tr("取消"), DialogButtonRole.CANCEL),
        ), { deleteTask = null })
    }
    deleteHabit?.let { habit ->
        ConfirmDialog(tr("确定要删除习惯「%@」吗？", habit.name), tr("打卡记录会一并删除。启用同步后，删除也会同步到手机。"), listOf(
            DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { perform { store.deleteHabit(habit.id) } },
            DialogButton(tr("取消"), DialogButtonRole.CANCEL),
        ), { deleteHabit = null })
    }
    error?.let { AlertDialog(tr("操作失败"), it, { error = null }) }
}
