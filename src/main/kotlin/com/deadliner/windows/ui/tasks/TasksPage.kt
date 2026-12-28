package com.deadliner.windows.ui.tasks

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.ArchiveStore
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import java.time.Instant
import java.time.ZoneId

/**
 * 任务页（02 号规格 §1；Mac `Features/Tasks/TaskListView.swift`）：头部条（标题、副标题、命令、搜索框）+ 顶部氛围光 +
 * 卡片网格，底部浮层是多选的批量操作栏或提示胶囊。
 *
 * 页面状态（多选、批量删除确认）放在这里，离开页面即重置（Mac `@State`，勘误 6）；跨页的搜索、筛选、排序、编辑器等在 `TaskListStore`。
 * 「当前时间」每到整分钟更新（`rememberMinuteTick`，汇总 A27；Mac 是从出现起每 60 秒）。
 */
@Composable
fun TasksPage(model: AppModel) {
    val store = model.taskList
    val commands = model.taskCommands
    val settings = model.settings
    val t = LocalPalette.current
    val zone = LocalClock.current.zone

    val revision by settings.revision.collectAsState()
    val all by store.tasks.collectAsState()
    val categories by store.categories.collectAsState()
    val isLoading by store.isLoading.collectAsState()
    val errorMessage by store.errorMessage.collectAsState()
    val archived by model.archive.tasks.collectAsState()
    val now = rememberMinuteTick().toInstant()

    val layout = remember(revision) { CardLayout.fromStorage(settings.string(Tokens.CardLayout.storageKey)) }
    val tapOpensDetail = remember(revision) { settings.boolean(TaskDisplaySettings.TAP_OPENS_DETAIL_KEY, TaskDisplaySettings.TAP_OPENS_DETAIL_DEFAULT) }
    val showQuotes = remember(revision) { settings.boolean(MotivationalQuotes.ENABLED_KEY, MotivationalQuotes.ENABLED_DEFAULT) }
    val display = remember(revision) { TaskCardDisplay.read(settings) }

    val visible = TaskListStore.visible(
        all, categories, store.searchText, store.categoryFilter, store.starredOnly, store.timingFilter, store.hideFinished, store.sortOrder, zone,
    )

    /** 多选：null 表示不在多选状态（Mac `selection: Set<String>?`）。 */
    var selection by remember { mutableStateOf<Set<String>?>(null) }
    var pendingBatchDelete by remember { mutableStateOf(false) }
    val pageFocus = remember { FocusRequester() }

    // 离开任务页时进入新的一轮进度动画（Mac 148：放在离开时，切回来的第一帧就是新一轮）。
    DisposableEffect(store) { onDispose { store.sweep = store.sweep.nextGeneration() } }
    // 同步或筛选后，去掉已经不在列表中的选中项（Mac 149-152）。
    val visibleIds = visible.map { it.id }
    LaunchedEffect(visibleIds) { selection = selection?.let { current -> current.filterTo(LinkedHashSet()) { it in visibleIds } } }
    // 开始搜索时，归档如果过期先读一次（「归档中还有 N 个匹配的任务」要用；Mac `DeadlinerApp.swift:333`）。
    LaunchedEffect(store.searchText.isNotEmpty()) { if (store.searchText.isNotEmpty()) model.refreshIfStale(Page.ARCHIVE) }
    // 进入多选时让页面拿到焦点，Esc 才能退出多选（Mac `.onExitCommand`，TaskListView.swift:144：页面在前台就有效）。
    // 弹窗（批量删除确认、右键打开的详情 / 编辑器、「操作失败」等）把焦点拿走，关掉后卡片移除、焦点落回窗口根部，
    // 所以等模态层空了（退出动画结束、焦点陷阱撤掉）再要一次；运行时再看一次，期间又开了新弹窗就不抢。
    val modalLayerEmpty = model.sheets.isEmpty
    LaunchedEffect(selection != null, modalLayerEmpty) {
        if (selection != null && modalLayerEmpty && model.sheets.isEmpty) runCatching { pageFocus.requestFocus() }
    }

    val selectedTasks = selection?.let { current -> visible.filter { it.id in current } }.orEmpty()

    /**
     * 对选中的任务逐个执行；遇到错误停下并提示，已完成的不回滚；全部结束后退出多选（Mac 237-246）。
     * 在模型的作用域里跑（[AppModel.runTaskBatch]），中途离开任务页也会跑完；离开后页面状态已重置，结束时的退出多选无影响。
     */
    fun batch(targets: List<TaskItem>, body: suspend (TaskItem) -> Unit) {
        model.runTaskBatch(targets, body, onFinished = { selection = null })
    }

    val actionsFor: (TaskItem) -> TaskCardActions = { task ->
        store.cardActions(task, commands, tapOpensDetail, select = {
            val current = selection ?: emptySet()
            selection = if (task.id in current) current - task.id else current + task.id
        })
    }

    val subtitle = when {
        selection != null -> tr("已选 %lld 个", selection?.size ?: 0)
        store.searchText.isNotEmpty() || store.isFiltered -> tr("%lld / %lld 个任务", visible.size, all.size)
        else -> tr("%lld 个任务", all.size)
    }
    val onSetupSync: (() -> Unit)? = if (model.syncStatus == SyncStatus.Disabled) {
        {
            // Mac `SettingsCategory.requestOpen(.sync)` + 切到设置页（`DeadlinerApp.swift:304-307`）。
            SettingsCategory.requestOpen(settings, SettingsCategory.SYNC)
            model.page = Page.SETTINGS
        }
    } else {
        null
    }
    val archiveMatches = remember(archived, store.searchText) { ArchiveStore.matchCount(archived, store.searchText) }

    PageScaffold(
        header = {
            PageHeader(tr("任务"), subtitle) {
                TasksHeaderCommands(
                    store = store,
                    categories = categories,
                    layout = layout,
                    onLayoutChange = { settings.putString(Tokens.CardLayout.storageKey, it.storageValue) },
                    selecting = selection != null,
                    onToggleSelect = { selection = if (selection == null) emptySet() else null },
                    onNewCategory = { model.showingNewCategory = true },
                    onShowCategories = { model.showingCategoryBrowser = true },
                    onLifi = if (LifiAvailability.isAvailable) model::openLifi else null,
                    onQuickAdd = { model.showingQuickAdd = true },
                    onNewTask = { store.editor = TaskListStore.EditorRequest(TaskDraft()) },
                )
            }
        },
        atmosphereTone = atmosphereTone(visible, now, t, zone),
        modifier = Modifier
            .focusRequester(pageFocus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && selection != null) {
                    selection = null
                    true
                } else {
                    false
                }
            },
    ) {
        CompositionLocalProvider(LocalTaskCardDisplay provides display) {
            TaskListContent(
                tasks = visible,
                categories = categories,
                isLoading = isLoading,
                errorMessage = errorMessage,
                now = now,
                searchText = store.searchText,
                actionsFor = actionsFor,
                onSetupSync = onSetupSync,
                layout = layout,
                selection = selection,
                isFiltered = store.isFiltered,
                archiveMatches = archiveMatches,
                onShowArchive = {
                    model.archive.searchText = store.searchText
                    model.page = Page.ARCHIVE
                },
                sweep = store.sweep,
                motto = if (showQuotes && selection == null) MotivationalQuotes.quote(now) else null,
            )
        }
        val current = selection
        if (current != null) {
            val completable = selectedTasks.filter { it.state == TaskState.ACTIVE }
            val archivable = selectedTasks.filter { TaskCommands.canApply(TaskAction.MARK_ARCHIVE, it.state) }
            val allSelected = visible.isNotEmpty() && current.size == visible.size
            TaskBatchBar(
                busy = model.taskBatchRunning,
                allSelected = allSelected,
                completable = completable.size,
                archivable = archivable.size,
                selectedCount = selectedTasks.size,
                onToggleAll = { selection = if (allSelected) emptySet() else visible.mapTo(LinkedHashSet()) { it.id } },
                onComplete = { batch(completable) { commands.toggleComplete(it.id) } },
                onArchive = { batch(archivable) { commands.archive(it.id) } },
                onDelete = { pendingBatchDelete = true },
                onCancel = { selection = null },
            )
        }
        NoticeCapsule(if (current == null) store.notice else null)
    }

    if (pendingBatchDelete) {
        val count = selection?.size ?: 0
        ConfirmDialog(
            title = tr("确定要删除选中的 %lld 个任务吗？", count),
            message = tr("启用同步后，删除也会同步到手机。"),
            buttons = listOf(
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { batch(selectedTasks) { commands.delete(it.id) } },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { pendingBatchDelete = false },
        )
    }
}

/**
 * 氛围光颜色（Mac `TaskListView.tone`，28-33）：只看可见任务里进行中的——有逾期为 Error，有 24 小时内到期为 Tertiary，否则主色。
 * 用调色板角色色，不受自定义状态色影响。
 */
fun atmosphereTone(tasks: List<TaskItem>, now: Instant, palette: DeadlinerPalette, zone: ZoneId = ZoneId.systemDefault()): Color {
    val statuses = tasks.filter { it.state == TaskState.ACTIVE }.map { TaskStatus.indicator(it, now, zone) }
    if (IndicatorStatus.PASSED in statuses) return palette.error
    if (IndicatorStatus.NEAR in statuses) return palette.tertiary
    return palette.primary
}
