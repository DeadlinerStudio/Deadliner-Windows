package com.deadliner.windows.ui.tasks.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.HourCycle
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.CategoryChip
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DeadlinerTextSelection
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.MenuButton
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.SheetHeaderButton
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.tasks.addToCalendar
import com.deadliner.windows.ui.tasks.editor.FocusStartSection
import com.deadliner.windows.ui.tasks.editor.LocalRunningFocus
import com.deadliner.windows.ui.tasks.editor.locks
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.LockClosed
import io.github.composefluent.icons.filled.Star
import io.github.composefluent.icons.regular.ArrowUndo
import io.github.composefluent.icons.regular.CalendarAdd
import io.github.composefluent.icons.regular.Checkmark
import io.github.composefluent.icons.regular.Link
import io.github.composefluent.icons.regular.QuestionCircle
import io.github.composefluent.icons.regular.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import io.github.composefluent.icons.regular.Star as StarOutline

// 任务详情（Mac `Features/Tasks/TaskDetailSheet.swift`；规格 02 §4，editor-detail §4）：
// 只读查看时间进度、备注和子任务；子任务可以直接勾选、添加（立即写库）。修改标题、时间、分类在编辑器里做。

/** 详情尺寸（Mac `TaskDetailSheet.swift:76`）。 */
private val DetailWidth = 480.dp
private val DetailHeight = 600.dp

/**
 * 任务详情（与主窗口状态接好的版本）：任务取自任务页列表，不在列表里（已归档）时读库（Mac `TaskInteractions.swift:81`）；
 * 分类取自 `taskList.categories`（已删分类不显示标签）；「复制分享链接」「添加到日历」的结果用底部提示 / 「操作失败」告知。
 * 调用处离开组合即关闭，[onExited] 在退出动画结束后调用（详情 → 编辑用它，editor-detail §1.6）。
 */
@Composable
fun TaskDetailSheet(
    model: AppModel,
    taskId: String,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    onExited: (() -> Unit)? = null,
) {
    val store = model.taskList
    val commands = model.taskCommands
    val tasks by store.tasks.collectAsState()
    val categories by store.categories.collectAsState()
    val listItem = tasks.firstOrNull { it.id == taskId }
    // 列表每次变化都重新解析一次（列表里没有时读库）；解析中沿用上一次的结果，不闪「任务已不存在」。
    var resolved by remember(taskId) { mutableStateOf<TaskItem?>(null) }
    var resolvedOnce by remember(taskId) { mutableStateOf(false) }
    // 详情自己的写入（标星、完成、子任务）之后也重读：不在列表里的任务（列表不变）同样拿到最新值（Mac 每次重绘都重新取 `task(id)`）。
    var written by remember(taskId) { mutableIntStateOf(0) }
    LaunchedEffect(taskId, tasks, written) {
        resolved = tasks.firstOrNull { it.id == taskId } ?: try {
            commands.item(taskId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[WARN][detail] task read failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
        resolvedOnce = true
    }
    val item = listItem ?: resolved
    val revision by model.settings.revision.collectAsState()
    val forward = remember(revision) { model.settings.boolean(TaskDisplaySettings.FORWARD_PROGRESS_KEY, TaskDisplaySettings.FORWARD_PROGRESS_DEFAULT) }
    val detailed = remember(revision) { model.settings.boolean(TaskDisplaySettings.DETAILED_REMAINING_KEY, TaskDisplaySettings.DETAILED_REMAINING_DEFAULT) }
    TaskDetailSheet(
        taskId = taskId,
        item = item,
        itemResolved = listItem != null || resolvedOnce,
        category = item?.categoryId?.let { categories[it] },
        commands = commands,
        forwardProgress = forward,
        detailedRemaining = detailed,
        onEdit = onEdit,
        onShareAndroid = { store.pendingAndroidShare = taskId },
        onShare = {
            store.perform {
                commands.copyShareLink(taskId)
                store.show(tr("已复制分享链接"))
            }
        },
        onAddToCalendar = { store.addToCalendar(taskId, commands) },
        onClose = onClose,
        onExited = onExited,
        onWritten = { written++ },
    )
}

/**
 * 任务详情（Mac `TaskDetailSheet`）。
 *
 * - 标题行右侧（有任务时）：标星、分享菜单（分享 v1 / 分享 Android v6 / 添加到日历，没有截止时间时后两者禁用）、完成 / 取消完成（已放弃的没有）。
 * - 底栏：「关闭」+「编辑」（任务不存在时没有「编辑」）。键盘：Enter / Ctrl+Enter = 编辑（「添加子任务」框里 Enter 是添加），Esc = 关闭。
 * - 写操作（标星、完成、子任务）依次执行（gaps §1.1：避免连点同时写两次）；失败弹详情自己的「操作失败」。
 *   写库连同之后的刷新不可取消：写入还在排队或进行中就关掉详情（Esc、「关闭」「编辑」），它们照样做完（Mac 同步写库，关不掉一半）。
 * - 草稿在打开时、任务 `updatedAt` 变化时、每次写入之后重读（Mac :77-78, 188-191）；还有写入排队时先不重读，等最后一个写完再读，
 *   免得连点时界面先跳回中间状态。子任务勾选 / 添加先重读草稿再保存（三方合并只写这一项，Mac :172-191）。
 * - Mac 的写入是同步的：第二次点击 / 回车看到的已是写完后的状态。Windows 写库在后台排队，所以界面上先改好：勾选先改本地草稿
 *   （连点两下 = 勾上再取消，同 Mac），「添加子任务」先清空输入框（连按回车不会把同一条加两次）。
 *
 * @param item 当前任务（列表或数据库里的最新值）；null 且 [itemResolved] 时显示「任务已不存在」。
 * @param itemResolved [item] 已经解析过（列表里有，或读过一次库）；之前先显示空白。
 * @param onWritten 每次写入（无论成败）之后调用，调用方据此重新取 [item]。
 */
@Composable
fun TaskDetailSheet(
    taskId: String,
    item: TaskItem?,
    itemResolved: Boolean,
    category: CategoryItem?,
    commands: TaskCommands,
    forwardProgress: Boolean,
    detailedRemaining: Boolean,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onAddToCalendar: () -> Unit,
    onClose: () -> Unit,
    onExited: (() -> Unit)? = null,
    onWritten: () -> Unit = {},
    onShareAndroid: () -> Unit = {},
) {
    var draft by remember(taskId) { mutableStateOf<TaskDraft?>(null) }
    var draftLoaded by remember(taskId) { mutableStateOf(false) }
    var newSubtask by remember(taskId) { mutableStateOf("") }
    var errorMessage by remember(taskId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    // 已提交、还没写完的写入数（只在 EDT 上读写）。
    var pendingWrites by remember { mutableIntStateOf(0) }
    val locked = LocalRunningFocus.current.locks(taskId)
    val currentCommands by rememberUpdatedState(commands)
    val written by rememberUpdatedState(onWritten)

    suspend fun reload() {
        try {
            draft = currentCommands.draft(taskId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[WARN][detail] draft read failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        draftLoaded = true
    }

    /**
     * 执行一个写入（依次排队）；失败时显示「操作失败」（Mac `run`，:193-195）。写入与 [written] 不可取消（见上）；
     * 最后一个写入结束后重读草稿（Mac `save` 之后 `reload()`，:188-191）。UNDISPATCHED：立即进入不可取消的部分。
     */
    fun run(body: suspend () -> Unit) {
        pendingWrites++
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                writes.withLock {
                    try {
                        body()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorMessage = e.message ?: e.toString()
                    } finally {
                        pendingWrites--
                    }
                    written()
                }
            }
            if (pendingWrites == 0) reload()
        }
    }

    /** 勾选 / 取消勾选一个子任务：先改本地草稿，再读最新草稿只改这一项后保存（Mac `setSubtask`，:172-176）。 */
    fun setSubtask(id: String, completed: Boolean) {
        draft = draft?.let { d -> d.copy(subtasks = d.subtasks.map { if (it.id == id) it.copy(isCompleted = completed) else it }) }
        run {
            val current = currentCommands.draft(taskId) ?: return@run
            val index = current.subtasks.indexOfFirst { it.id == id }
            if (index < 0) return@run
            currentCommands.save(current.copy(subtasks = current.subtasks.mapIndexed { i, s -> if (i == index) s.copy(isCompleted = completed) else s }))
        }
    }

    /**
     * 「添加子任务」（Mac `addSubtask`，:180-186）：去首尾空白后为空则不动；先清空输入框，再读最新草稿追加后保存。
     * 读不到草稿（任务已删除或读库失败）时把文字放回去（Mac 读不到就不清空），排队期间又输入了新文字就不覆盖。
     */
    fun addSubtask() {
        val text = newSubtask
        val content = text.trimSwift()
        if (content.isEmpty()) return
        newSubtask = ""
        run {
            var current: TaskDraft? = null
            try {
                current = currentCommands.draft(taskId)
            } finally {
                if (current == null && newSubtask.isEmpty()) newSubtask = text
            }
            val latest = current ?: return@run
            currentCommands.save(latest.copy(subtasks = latest.subtasks + TaskDraft.Subtask(PlatformIdentity.newId(), content, false)))
        }
    }

    // 打开时、任务变化时重读；有写入在排队时由最后一个写入读（见 [run]）。
    LaunchedEffect(taskId, item?.updatedAt) { if (pendingWrites == 0) reload() }

    DeadlinerSheet(
        title = tr("任务详情"),
        onDismissRequest = onClose,
        width = DetailWidth,
        height = DetailHeight,
        primaryEnabled = item != null && !locked,
        onPrimary = if (item != null) onEdit else null,
        onExited = onExited,
        headerActions = if (item == null) null else {
            {
                DetailHeaderActions(
                    item = item,
                    locked = locked,
                    onToggleStar = { run { currentCommands.setStarred(taskId, !item.isStarred) } },
                    onToggleComplete = { run { currentCommands.toggleComplete(taskId) } },
                    onShare = onShare,
                    onShareAndroid = onShareAndroid,
                    onAddToCalendar = onAddToCalendar,
                )
            }
        },
        footer = {
            StandardButton(tr("关闭"), onClose, minWidth = DialogButtonMinWidth)
            if (item != null) AccentButton(tr("编辑"), onEdit, enabled = !locked, minWidth = DialogButtonMinWidth)
        },
    ) {
        val d = draft
        when {
            item != null && d != null -> DetailContent(
                item = item,
                draft = d,
                category = category,
                locked = locked,
                forwardProgress = forwardProgress,
                detailedRemaining = detailedRemaining,
                newSubtask = newSubtask,
                onNewSubtaskChange = { newSubtask = it },
                onAddSubtask = ::addSubtask,
                onSetSubtask = ::setSubtask,
                onFocusStarted = onClose,
            )
            !itemResolved || (item != null && !draftLoaded) -> Box(Modifier.fillMaxSize())
            else -> TaskMissing()
        }
    }

    errorMessage?.let { message ->
        AlertDialog(tr("操作失败"), message, onDismissRequest = { errorMessage = null })
    }
}

/** 标题行右侧的按钮（Mac 工具栏，:41-74）。 */
@Composable
private fun DetailHeaderActions(
    item: TaskItem,
    locked: Boolean,
    onToggleStar: () -> Unit,
    onToggleComplete: () -> Unit,
    onShare: () -> Unit,
    onShareAndroid: () -> Unit,
    onAddToCalendar: () -> Unit,
) {
    SheetHeaderButton(
        icon = if (item.isStarred) Icons.Filled.Star else Icons.Regular.StarOutline,
        tooltip = if (item.isStarred) tr("取消标星") else tr("标星（置顶到列表前面）"),
        onClick = onToggleStar,
        enabled = !locked,
    )
    MenuButton(
        icon = Icons.Regular.Share,
        tooltip = tr("复制分享链接或添加到日历"),
        entries = {
            listOf(
                MenuEntry.Action(tr("复制分享链接"), Icons.Regular.Link, onClick = onShare),
                MenuEntry.Action(tr("share.androidMenu"), Icons.Regular.Link, enabled = item.dueAt != null, onClick = onShareAndroid),
                MenuEntry.Action(tr("添加到日历"), Icons.Regular.CalendarAdd, enabled = item.dueAt != null, onClick = onAddToCalendar),
            )
        },
        showChevron = false,
        height = 28.dp,
    )
    if (!item.isAbandoned) {
        // Mac 对已归档（ARCHIVED）任务也显示「取消完成」，点了报「当前状态下不能执行这个操作」（editor-detail §4.6，照搬）。
        SheetHeaderButton(
            icon = if (item.isCompleted) Icons.Regular.ArrowUndo else Icons.Regular.Checkmark,
            tooltip = if (item.isCompleted) tr("取消完成") else tr("完成"),
            onClick = onToggleComplete,
            enabled = !(locked && !item.isCompleted),
        )
    }
}

/** 详情内容（Mac `content`，:87-166）。 */
@Composable
private fun DetailContent(
    item: TaskItem,
    draft: TaskDraft,
    category: CategoryItem?,
    locked: Boolean,
    forwardProgress: Boolean,
    detailedRemaining: Boolean,
    newSubtask: String,
    onNewSubtaskChange: (String) -> Unit,
    onAddSubtask: () -> Unit,
    onSetSubtask: (String, Boolean) -> Unit,
    onFocusStarted: () -> Unit,
) {
    val t = LocalPalette.current
    val now = rememberMinuteTick().toInstant()
    val status = TaskStatus.indicator(item, now)
    val zone = ZoneId.systemDefault()
    GroupedForm(Modifier.fillMaxSize()) {
        if (locked) {
            FormGroup {
                FormRow {
                    SymbolIcon(Icons.Filled.LockClosed, 13f, t.onSurfaceVariant)
                    Text(tr("正在专注这个任务，结束专注后才能修改"), style = DeadlinerType.body, color = t.onSurfaceVariant)
                }
            }
        }

        // 标题与状态（Mac :97-113）。
        FormGroup {
            FormRow(Modifier.padding(vertical = 8.dp), minHeight = 20.dp) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item.isStarred) {
                        SymbolIcon(Icons.Filled.Star, 15f, status.solid(t), Modifier.alignByBaseline())
                    }
                    DeadlinerTextSelection {
                        SelectionContainer(Modifier.weight(1f, fill = false).alignByBaseline()) {
                            Text(item.title, style = DeadlinerType.title3.weight(FontWeight.Bold), color = t.onSurface)
                        }
                    }
                    Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                    if (category != null) CategoryChip(category, Modifier.alignByBaseline())
                }
            }
            FormDivider()
            FormRow {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(status.solid(t), CircleShape))
                    Text(status.title, style = DeadlinerType.callout, color = t.onSurface)
                    val remaining = TaskStatus.remainingText(item, now, detailedRemaining)
                    if (remaining.isNotEmpty()) Text(tr("· %@", remaining), style = DeadlinerType.callout, color = t.onSurfaceVariant)
                }
            }
        }

        // 时间（Mac :114-131）。
        FormGroup(header = tr("时间")) {
            ValueRow(tr("开始"), item.startAt?.let { formatDetailDate(it, zone) } ?: tr("未设置"))
            FormDivider()
            ValueRow(tr("截止"), item.dueAt?.let { formatDetailDate(it, zone) } ?: tr("未设置"))
            val done = item.completedAt
            if (done != null && item.isCompleted) {
                FormDivider()
                ValueRow(tr("完成于"), formatDetailDate(done, zone))
            }
            if (item.state == TaskState.ACTIVE && item.dueAt != null) {
                FormDivider()
                val progress = TaskStatus.displayedProgress(item, now, forwardProgress)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ProgressBar(progress.coerceIn(0.0, 1.0).toFloat(), status.solid(t))
                    val percent = (progress * 100).roundToInt()
                    Text(
                        if (forwardProgress) tr("已过去 %lld%% 的时间", percent) else tr("还剩 %lld%% 的时间", percent),
                        style = DeadlinerType.caption,
                        color = t.onSurfaceVariant,
                    )
                }
            }
        }

        // 备注（Mac :132-138）。
        FormGroup(header = tr("备注")) {
            FormRow(Modifier.padding(vertical = 8.dp), minHeight = 20.dp) {
                if (item.note.isEmpty()) {
                    Text(tr("无备注"), style = DeadlinerType.body, color = t.onSurfaceVariant)
                } else {
                    DeadlinerTextSelection {
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(item.note, style = DeadlinerType.body, color = t.onSurface, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        // 子任务（Mac :139-158；标题按草稿计数）。
        val done = draft.subtasks.count { it.isCompleted }
        FormGroup(
            Modifier.alpha(if (locked) DisabledAlpha else 1f),
            header = if (draft.subtasks.isEmpty()) tr("子任务") else tr("子任务（已完成 %lld / %lld）", done, draft.subtasks.size),
        ) {
            if (draft.subtasks.isEmpty()) {
                FormRow { Text(tr("还没有子任务"), style = DeadlinerType.body, color = t.onSurfaceVariant) }
                FormDivider()
            }
            for (subtask in draft.subtasks) {
                SubtaskCheckRow(subtask, enabled = !locked) { onSetSubtask(subtask.id, it) }
                FormDivider()
            }
            FormRow {
                val label = tr("添加子任务")
                DeadlinerTextField(
                    value = newSubtask,
                    onValueChange = onNewSubtaskChange,
                    modifier = Modifier.weight(1f).semantics { contentDescription = label },
                    placeholder = tr("添加子任务，回车确认"),
                    enabled = !locked,
                    look = TextFieldLook.PLAIN,
                    onSubmit = onAddSubtask,
                )
            }
        }

        // 专注（Mac :159-162：进行中的任务；开始后关闭详情）。
        if (item.state == TaskState.ACTIVE) FocusStartSection(targetId = item.id, isHabit = false, onStarted = onFocusStarted)
    }
}

/** 「标签 …… 值」一行（Mac `LabeledContent(_, value:)`：值在右、次要色）。 */
@Composable
private fun ValueRow(label: String, value: String) {
    val t = LocalPalette.current
    FormLabeledRow(label) {
        Text(value, style = DeadlinerType.body, color = t.onSurfaceVariant, maxLines = 1)
    }
}

/** 线性进度条（Mac `ProgressView(value:)` + `.tint`）：高 4、圆角 2，轨道 `t.fieldBg`。 */
@Composable
private fun ProgressBar(fraction: Float, color: Color) {
    val t = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.fieldBg)) {
        Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
    }
}

/**
 * 子任务勾选行（Mac `Toggle(.checkbox)`，:143-150）：复选框（16×16、圆角 4，勾选 = 强调色填充白勾）+ 文字
 * （完成：删除线 + 次要色）；点整行切换，可 Tab 聚焦、空格 / Enter 切换。
 */
@Composable
private fun SubtaskCheckRow(subtask: TaskDraft.Subtask, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    FormRow(
        Modifier
            .focusVisual(focused, t.onSurface, 4.dp)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Checkbox) { onToggle(!subtask.isCompleted) }
            .semantics {
                toggleableState = ToggleableState(subtask.isCompleted)
                stateDescription = if (subtask.isCompleted) tr("标记未完成") else tr("标记完成")
            },
    ) {
        val shape = RoundedCornerShape(4.dp)
        Box(
            Modifier
                .size(16.dp)
                .clip(shape)
                .then(
                    if (subtask.isCompleted) Modifier.background(accent, shape)
                    else Modifier.background(WinControlColors.fill(t.isDark), shape).border(1.dp, WinControlColors.strongStroke(t.isDark), shape),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (subtask.isCompleted) CheckGlyph()
        }
        Text(
            subtask.content,
            style = DeadlinerType.body.copy(textDecoration = if (subtask.isCompleted) TextDecoration.LineThrough else null),
            color = if (subtask.isCompleted) t.onSurfaceVariant else t.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 复选框里的白勾（10×8、线宽 1.5）。 */
@Composable
private fun CheckGlyph() {
    Canvas(Modifier.size(10.dp, 8.dp)) {
        val stroke = 1.5.dp.toPx()
        val path = Path().apply {
            moveTo(stroke / 2, size.height * 0.5f)
            lineTo(size.width * 0.38f, size.height - stroke / 2)
            lineTo(size.width - stroke / 2, stroke / 2)
        }
        drawPath(path, Color.White, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** 任务不存在（Mac `ContentUnavailableView`，:36-37；无参考图，按文字规格）。 */
@Composable
private fun TaskMissing() {
    val t = LocalPalette.current
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Regular.QuestionCircle, null, Modifier.size(40.dp), t.onSurfaceVariant)
        Text(tr("任务已不存在"), style = DeadlinerType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = t.onSurface)
        Text(tr("可能已在其他设备上删除。"), style = DeadlinerType.body, color = t.onSurfaceVariant)
    }
}

/**
 * 详情里的日期（Mac `.dateTime.year().month().day().weekday(.abbreviated).hour().minute()`，:168-170），与快速添加预览是同一个格式
 * （[TimeFormats.dateTime]）：时分随系统 12/24 小时制，中文界面「2027年1月18日 周一 09:00」/「2027年1月18日 周一 上午9:00」；
 * 英文界面日期按「英语 + 系统地区」，如「Mon, Jan 18, 2027 at 9:00 AM」（en_US）、「Mon, 18 Jan 2027 at 09:00」（en_GB）。
 */
internal fun formatDetailDate(
    instant: Instant,
    zone: ZoneId,
    cycle: HourCycle = TimeFormats.hourCycle(),
): String = TimeFormats.dateTime(instant.atZone(zone), weekday = true, Strings.language, cycle)
