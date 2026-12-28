package com.deadliner.windows.ui.tasks.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFrom
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.db.DeadlinerDatabase
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.CategoryIcons
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormToggleRow
import com.deadliner.windows.ui.components.FormLink
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormPushButton
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.SymbolSlot
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.categoryColor
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDatePicker
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkCircle
import io.github.composefluent.icons.filled.LockClosed
import io.github.composefluent.icons.regular.Add
import io.github.composefluent.icons.regular.ChevronDown
import io.github.composefluent.icons.regular.ChevronUp
import io.github.composefluent.icons.regular.Circle
import io.github.composefluent.icons.regular.Dismiss
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

// 任务编辑器（Mac `Features/Tasks/TaskEditorSheet.swift`；规格 02 §5，editor-detail §5）：
// 窗口内 sheet 520×640，标题「新建任务」/「编辑任务」，底栏「取消」+「保存」；内容是分组表单 [TaskEditorForm]。

/** 编辑器尺寸（Mac `TaskEditorSheet.swift:141`；规格 02 §5.7 写的 660 是勘误 E12）。 */
private val EditorWidth = 520.dp
private val EditorHeight = 640.dp

/**
 * 编辑器的界面状态（Mac `TaskEditorSheet` 的 `@State`，TaskEditorSheet.swift:14-20）。
 * 草稿与标题框分开存：标题框要控制光标（打开时在末尾），[draft] 的 `title` 随它更新。
 */
@Stable
class TaskEditorState(initial: TaskDraft) {
    var draft by mutableStateOf(initial)
        private set

    /** 标题框（光标初始在末尾，editor-detail §1.4）。 */
    var title by mutableStateOf(TextFieldValue(initial.title, TextRange(initial.title.length)))
        private set

    /** 可选分类（未删除，按 sortOrder；打开时读一次，新建 / 管理分类之后重读，Mac :142-150）。 */
    var categories by mutableStateOf<List<CategoryItem>>(emptyList())

    /** 「添加子任务」框里还没回车的文字。 */
    var newSubtask by mutableStateOf("")

    /** 保存 / 删除失败时表单底部的红字（Mac :122-124）。 */
    var errorMessage by mutableStateOf<String?>(null)

    /** 删除确认框开着。 */
    var confirmDelete by mutableStateOf(false)

    /** 正在保存或删除（Mac 同步执行天然防重复，Windows 写库在后台，gaps §1.1）。 */
    var busy by mutableStateOf(false)

    /** 编辑已有任务（Mac `isEditing`，:33）。 */
    val isEditing: Boolean get() = draft.id != null

    fun changeTitle(value: TextFieldValue) {
        title = value
        if (value.text != draft.title) draft = draft.copy(title = value.text)
    }

    fun update(transform: (TaskDraft) -> TaskDraft) {
        draft = transform(draft)
    }

    /**
     * 把「添加子任务」框里的文字追加成子任务并清空输入框（Mac `addSubtask`，:171-176）：去首尾空白（含换行）后为空则不动。
     * 只改草稿，返回改后的草稿（保存时直接用它）。
     */
    fun addSubtask(newId: () -> String = { PlatformIdentity.newId() }): TaskDraft {
        val content = newSubtask.trimSwift()
        if (content.isNotEmpty()) {
            draft = draft.copy(subtasks = draft.subtasks + TaskDraft.Subtask(newId(), content, false))
            newSubtask = ""
        }
        return draft
    }

    fun updateSubtask(index: Int, transform: (TaskDraft.Subtask) -> TaskDraft.Subtask) = update { d ->
        d.copy(subtasks = d.subtasks.mapIndexed { i, s -> if (i == index) transform(s) else s })
    }

    /** 与相邻一项交换（Mac `swapAt`）。 */
    fun moveSubtask(index: Int, offset: Int) = update { d ->
        val target = index + offset
        if (index !in d.subtasks.indices || target !in d.subtasks.indices) return@update d
        val list = d.subtasks.toMutableList()
        list[index] = list[target].also { list[target] = list[index] }
        d.copy(subtasks = list)
    }

    fun removeSubtask(index: Int) = update { d -> d.copy(subtasks = d.subtasks.filterIndexed { i, _ -> i != index }) }

    /** 「保存」可用：标题非空、没有锁定、不在保存中（Mac :137 `.disabled(!draft.isValid || isLocked)`）。 */
    fun canSave(locked: Boolean): Boolean = draft.isValid && !locked && !busy
}

/** 编辑器里日期的默认值（Mac `TaskEditorSheet.swift:161-169`）。 */
object TaskEditorDefaults {
    /**
     * 开始时间的默认值：下一个整点（14:37 → 15:00，23:30 → 次日 00:00）；正好在整点（分钟为 0）时就是现在
     * （Mac `Calendar.date(bySetting: .minute, value: 0, of: Date())`）。面板只取它的日期与时分。
     */
    fun defaultStart(now: ZonedDateTime): ZonedDateTime =
        if (now.minute == 0) now else now.truncatedTo(ChronoUnit.HOURS).plusHours(1)

    /** 截止时间的默认值：明天 23:59:00。 */
    fun defaultDue(now: ZonedDateTime): ZonedDateTime =
        now.toLocalDate().plusDays(1).atTime(23, 59).atZone(now.zone)
}

/** 编辑器的分类列表：未删除、按 sortOrder（同序保持 Core 的顺序；Mac `CategoryCommands.list()`，CategoryCommands.swift:39-41）。 */
suspend fun loadEditorCategories(database: DeadlinerDatabase): List<CategoryItem> =
    withContext(CoreDispatchers.db) { CategoryItem.dictionary(database.categories.list()).values.sortedBy { it.sortOrder } }

/**
 * 任务编辑器（与主窗口状态接好的版本）：分类从数据库读，「新建」「管理分类…」交给 [AppModel]（由 `CategorySheetsHost` 叠在编辑器之上）。
 * 经 `TaskSheetsHost` 打开（任务页、今天页，以及灵感「整理成任务」——它的 `EditorRequest.onSaved` 由宿主经 [onSavedTask] 调用，Mac `CaptureView.swift:110`）。
 * 调用处离开组合即关闭（[onExited] 在退出动画结束后调用）；不同的请求要用 `key(request.id)` 包起来以重置状态。
 */
@Composable
fun TaskEditorSheet(
    model: AppModel,
    draft: TaskDraft,
    onClose: () -> Unit,
    onSaved: (() -> Unit)? = null,
    onSavedTask: ((String) -> Unit)? = null,
    onExited: (() -> Unit)? = null,
) = TaskEditorSheet(
    initialDraft = draft,
    commands = model.taskCommands,
    loadCategories = { loadEditorCategories(model.container.database) },
    onClose = onClose,
    onSaved = onSaved,
    onSavedTask = onSavedTask,
    onCreateCategory = { done -> model.createCategoryForEditor(done) },
    onManageCategories = { done -> model.manageCategoriesForEditor(done) },
    onExited = onExited,
)

/**
 * 任务编辑器（Mac `TaskEditorSheet`）。
 *
 * - 保存（Mac :133-136, 178-185）：先把「添加子任务」框里没回车的文字追加成子任务，再 [TaskCommands.save]；成功后依次
 *   [onSavedTask]（任务 id）、[onSaved]、[onClose]；失败不关闭，表单底部红字显示原因。保存中「保存」禁用，Enter / Ctrl+Enter 无效。
 * - 删除（仅编辑已有任务）：确认框「确定要删除这个任务吗？」，没有默认按钮；成功即关闭，失败显示红字。
 * - 保存 / 删除进行中「取消」和 Esc 不起作用（Mac 在主线程上同步写库，取消打断不了保存）；写库连同之后的刷新、回调不可取消，
 *   编辑器因别的原因先离开组合（如切页）时也会做完，只是不再 [onClose]。
 * - 键盘（A16 a）：标题框、子任务内容框 Enter = 保存；备注框 Enter 换行；「添加子任务」框 Enter = 追加子任务；Ctrl+Enter = 保存；
 *   Esc = 取消（不保存、不询问）。日期面板里的 Enter / Esc 只作用于面板。
 * - 打开时焦点在标题框（光标在末尾）；锁定（正在专注这个任务）时标题框禁用，焦点放在卡片上，Esc /「取消」照常可用（Mac :129-137 只禁用「保存」）。
 *
 * @param loadCategories 读取可选分类（在后台线程上），打开时和新建 / 管理分类之后调用。
 * @param onCreateCategory 「新建」：在编辑器之上打开新建分类，创建成功后回调新分类 id（编辑器重读分类并选中它）。
 * @param onManageCategories 「管理分类…」：打开分类管理，关闭时回调（编辑器重读分类）。
 */
@Composable
fun TaskEditorSheet(
    initialDraft: TaskDraft,
    commands: TaskCommands,
    loadCategories: suspend () -> List<CategoryItem>,
    onClose: () -> Unit,
    onSaved: (() -> Unit)? = null,
    onSavedTask: ((String) -> Unit)? = null,
    onCreateCategory: ((onCreated: (String) -> Unit) -> Unit)? = null,
    onManageCategories: ((onClosed: () -> Unit) -> Unit)? = null,
    onExited: (() -> Unit)? = null,
) {
    val state = remember { TaskEditorState(initialDraft) }
    val scope = rememberCoroutineScope()
    val titleFocus = remember { FocusRequester() }
    val locked = LocalRunningFocus.current.locks(state.draft.id)
    val load by rememberUpdatedState(loadCategories)
    val close by rememberUpdatedState(onClose)

    fun reloadCategories(then: () -> Unit = {}) {
        scope.launch {
            try {
                state.categories = load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][editor] category read failed: ${e.javaClass.simpleName}: ${e.message}")
            }
            then()
        }
    }
    LaunchedEffect(Unit) { reloadCategories() }

    /**
     * 执行一次写库（保存 / 删除）：[write] 连同它之后的 didChange 与回调都不可取消，成功且编辑器还在时关闭，失败显示红字。
     * UNDISPATCHED：立即进入不可取消的部分，不会因为同一帧里编辑器离开组合而一次也没执行。
     */
    fun perform(write: suspend () -> Unit) {
        state.busy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val succeeded = withContext(NonCancellable) {
                try {
                    write()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    state.errorMessage = e.message ?: e.toString()
                    false
                } finally {
                    state.busy = false
                }
            }
            if (succeeded && isActive) close()
        }
    }

    fun save() {
        if (!state.canSave(locked)) return
        val draft = state.addSubtask()
        perform {
            val id = commands.save(draft)
            onSavedTask?.invoke(id)
            onSaved?.invoke()
        }
    }

    fun delete() {
        val id = state.draft.id ?: return
        if (state.busy) return
        perform { commands.delete(id) }
    }

    /** 「取消」/ Esc：保存或删除进行中不起作用（见上）。 */
    fun cancel() {
        if (!state.busy) onClose()
    }

    DeadlinerSheet(
        title = if (state.isEditing) tr("编辑任务") else tr("新建任务"),
        onDismissRequest = ::cancel,
        width = EditorWidth,
        height = EditorHeight,
        primaryEnabled = state.canSave(locked),
        onPrimary = ::save,
        // 锁定时标题框禁用、没有焦点目标，请求它的焦点什么也不会发生；交给卡片本身，Esc 才能收到。
        initialFocus = if (locked) null else titleFocus,
        onExited = onExited,
        footer = {
            StandardButton(tr("取消"), ::cancel, minWidth = DialogButtonMinWidth)
            AccentButton(tr("保存"), ::save, enabled = state.canSave(locked), minWidth = DialogButtonMinWidth)
        },
    ) {
        TaskEditorForm(
            state = state,
            locked = locked,
            titleFocus = titleFocus,
            onCreateCategory = onCreateCategory?.let { create ->
                {
                    create { id ->
                        reloadCategories { state.update { it.copy(categoryId = id) } }
                    }
                }
            },
            onManageCategories = onManageCategories?.let { manage -> { manage { reloadCategories() } } },
            onDelete = { state.confirmDelete = true },
            onDismiss = onClose,
        )
    }

    if (state.confirmDelete) {
        ConfirmDialog(
            title = tr("确定要删除这个任务吗？"),
            message = tr("启用同步后，删除也会同步到手机。"),
            buttons = listOf(
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE, onClick = ::delete),
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { state.confirmDelete = false },
        )
    }
}

/**
 * 编辑器的表单（Mac `TaskEditorSheet.swift:43-125`，行高按参考图实测，editor-detail §5.3）。离屏截图只渲染这一部分
 * （Mac 参考图是去掉工具栏的纯表单）。锁定（正在专注这个任务）时各组变淡且不可操作。
 *
 * @param onDismiss 关闭所在弹窗（Mac 专注分组里的 `@Environment(\.dismiss)`）：交给「专注」分组，开始专注后按设置
 *   「开始专注后关闭编辑窗口」决定是否调用（Mac `FocusTimerViews.swift:50`）。
 * @param zone 日期字段的时区（界面用系统时区）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskEditorForm(
    state: TaskEditorState,
    locked: Boolean = false,
    titleFocus: FocusRequester? = null,
    onCreateCategory: (() -> Unit)? = null,
    onManageCategories: (() -> Unit)? = null,
    onDelete: () -> Unit = {},
    onDismiss: (() -> Unit)? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    val clock = LocalClock.current
    val draft = state.draft
    val enabled = !locked
    val lockedAlpha = Modifier.alpha(if (locked) DisabledAlpha else 1f)
    GroupedForm(modifier) {
        if (locked) {
            FormGroup {
                FormRow {
                    SymbolIcon(Icons.Filled.LockClosed, 13f, t.onSurfaceVariant)
                    Text(tr("正在专注这个任务，结束专注后才能编辑"), style = DeadlinerType.body, color = t.onSurfaceVariant)
                }
            }
        }

        // 标题与备注（Mac :50-60）。
        FormGroup(lockedAlpha) {
            FormRow(minHeight = FormMetrics.titleRowHeight) {
                val label = tr("任务名称")
                DeadlinerTextField(
                    value = state.title,
                    onValueChange = state::changeTitle,
                    modifier = Modifier.weight(1f).semantics { contentDescription = label },
                    placeholder = label,
                    enabled = enabled,
                    look = TextFieldLook.PLAIN,
                    textStyle = DeadlinerType.title3.weight(FontWeight.SemiBold),
                    focusRequester = titleFocus,
                )
            }
            FormDivider()
            // 行高 16、上下各 10，与 Mac 相同：3 行 68，6 行 116 后滚动（中英文一样）。
            Box(Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = FormMetrics.notesPadding)) {
                val label = tr("备注（可选）")
                DeadlinerTextField(
                    value = draft.note,
                    onValueChange = { note -> state.update { it.copy(note = note) } },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                    placeholder = tr("备注"),
                    singleLine = false,
                    minLines = 3,
                    maxLines = 6,
                    enabled = enabled,
                    look = TextFieldLook.PLAIN,
                    textStyle = DeadlinerType.body.withLineHeight(FormMetrics.notesLineHeight),
                )
            }
        }

        // 时间（Mac :62-67）。三行高按参考图实测为 42.5 / 42 / 36.5（Mac 表单按内容算出半点）；日期行的内容偏上（上 6～6.5、下 10）。
        FormGroup(lockedAlpha, header = tr("时间")) {
            OptionalDateRow(
                title = tr("开始时间"),
                value = draft.startAt,
                onValueChange = { v -> state.update { it.copy(startAt = v) } },
                defaultValue = { TaskEditorDefaults.defaultStart(ZonedDateTime.now(clock).withZoneSameInstant(zone)) },
                enabled = enabled,
                zone = zone,
                topInset = 6.5.dp,
            )
            FormDivider()
            OptionalDateRow(
                title = tr("截止时间"),
                value = draft.dueAt,
                onValueChange = { v -> state.update { it.copy(dueAt = v) } },
                defaultValue = { TaskEditorDefaults.defaultDue(ZonedDateTime.now(clock).withZoneSameInstant(zone)) },
                enabled = enabled,
                zone = zone,
            )
            FormDivider()
            FormToggleRow(tr("标星"), draft.isStarred, { v -> state.update { it.copy(isStarred = v) } }, enabled = enabled)
        }

        // 专注（Mac :69-71：编辑进行中的已有任务；isActive 是打开时的状态）。
        val id = draft.id
        if (id != null && draft.isActive) FocusStartSection(targetId = id, isHabit = false, onDismiss = onDismiss)

        // 分类（Mac :73-95）。
        FormGroup(
            lockedAlpha,
            header = tr("分类"),
            headerAccessory = { FormLink(tr("管理分类…"), { onManageCategories?.invoke() }, enabled = enabled) },
        ) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryChoiceChip(tr("无分类"), selected = draft.categoryId == null, enabled = enabled) {
                    state.update { it.copy(categoryId = null) }
                }
                for (category in state.categories) {
                    key(category.id) {
                        CategoryChoiceChip(
                            title = category.name,
                            icon = CategoryIcons.icon(category.iconKey),
                            iconWidth = CategoryIcons.symbolWidth(category.iconKey),
                            iconPointSize = CategoryIcons.glyphPointSize(category.iconKey),
                            color = categoryColor(category.colorHex, t.onSurfaceVariant),
                            selected = draft.categoryId == category.id,
                            enabled = enabled,
                        ) { state.update { it.copy(categoryId = category.id) } }
                    }
                }
                CategoryChoiceChip(
                    tr("新建"),
                    icon = Icons.Regular.Add,
                    iconWidth = CategoryIcons.plusSymbolWidth,
                    iconPointSize = NewCategoryPlusPointSize,
                    selected = false,
                    enabled = enabled,
                ) { onCreateCategory?.invoke() }
            }
        }

        // 子任务（Mac :97-113）。
        FormGroup(lockedAlpha, header = tr("子任务")) {
            val subtasks = draft.subtasks
            subtasks.forEachIndexed { index, subtask ->
                key(subtask.id) {
                    SubtaskRow(
                        subtask = subtask,
                        canMoveUp = index > 0,
                        canMoveDown = index < subtasks.lastIndex,
                        enabled = enabled,
                        onChange = { updated -> state.updateSubtask(index) { updated } },
                        onMoveUp = { state.moveSubtask(index, -1) },
                        onMoveDown = { state.moveSubtask(index, 1) },
                        onRemove = { state.removeSubtask(index) },
                    )
                    FormDivider()
                }
            }
            FormRow {
                val label = tr("添加子任务")
                DeadlinerTextField(
                    value = state.newSubtask,
                    onValueChange = { state.newSubtask = it },
                    modifier = Modifier.weight(1f).semantics { contentDescription = label },
                    placeholder = tr("添加子任务，回车确认"),
                    enabled = enabled,
                    look = TextFieldLook.PLAIN,
                    onSubmit = { state.addSubtask() },
                )
            }
        }

        // 删除（Mac :115-120）。
        if (state.isEditing) {
            FormGroup {
                FormRow(minHeight = 44.dp) {
                    FormPushButton(tr("删除任务"), onDelete, enabled = enabled && !state.busy, color = t.error)
                }
            }
        }

        // 出错（Mac :122-124）。
        state.errorMessage?.let { message ->
            FormGroup {
                FormRow { Text(message, style = DeadlinerType.body, color = t.error) }
            }
        }
    }
}

/**
 * 可选日期的一行（Mac `OptionalDateRow`，TaskEditorSheet.swift:188-200）：左标题，右 [DeadlinerDatePicker]（面板里有「不设时间」）。
 * 行高 = 上 [topInset] + 胶囊 26 + 下 10（参考图实测：42.5 / 42）。[value] 为 null 表示未设置。
 * [allowsNone] 为 false 时是必填的日期 / 时间（习惯编辑器的「开始日期」「提醒时间」）：面板里没有「不设时间」，不会回调 null。
 *
 * 标题不随胶囊居中：Mac `LabeledContent` 里标题的基线到行顶的距离两行一样（不管胶囊上边是 6 还是 6.5），比胶囊文字的基线略高。
 * 参考图 editor（2x）：en「Start time」「Deadline」基线 417 / 504，行顶 370 / 457，即 23.5；中文标题 Mac 排得高 0.85pt
 * （CoreText 按 PingFang 的度量排这一行），Compose 按基线定位不分中英文，取中间值 [DateRowLabelBaseline] = 23：
 * en 高 0.5pt、zh 低约 0.4pt（组标题 [com.deadliner.windows.ui.components.FormSectionHeader] 同样处理）。
 */
@Composable
fun OptionalDateRow(
    title: String,
    value: Instant?,
    onValueChange: (Instant?) -> Unit,
    defaultValue: () -> ZonedDateTime,
    modifier: Modifier = Modifier,
    mode: DatePickerMode = DatePickerMode.DATE_AND_TIME,
    enabled: Boolean = true,
    zone: ZoneId = ZoneId.systemDefault(),
    topInset: Dp = 6.dp,
    allowsNone: Boolean = true,
) {
    val t = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = DeadlinerType.body,
            color = t.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).paddingFrom(FirstBaseline, before = DateRowLabelBaseline),
        )
        Box(Modifier.padding(top = topInset, bottom = 10.dp)) {
            DeadlinerDatePicker(
                selection = value?.atZone(zone),
                onSelectionChange = { onValueChange(it?.toInstant()) },
                mode = mode,
                allowsNone = allowsNone,
                enabled = enabled,
                zone = zone,
                defaultValue = defaultValue,
            )
        }
    }
}

/** 日期行标题的基线到行顶的距离（见 [OptionalDateRow]）。 */
private val DateRowLabelBaseline = 23.dp

/**
 * 子任务行（Mac `SubtaskRow`，TaskEditorSheet.swift:203-234）：勾选按钮、内容框（单行、无边框、Enter = 保存）、上移 / 下移 / 删除。
 * 完成的子任务：Mac 源码给内容框加了 `.strikethrough`，但 macOS 的 TextField 不画删除线（参考图 `editor-*.png` 里没有），
 * 这里照实际效果不加。
 */
@Composable
private fun SubtaskRow(
    subtask: TaskDraft.Subtask,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    enabled: Boolean,
    onChange: (TaskDraft.Subtask) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val t = LocalPalette.current
    FormRow {
        val checkLabel = if (subtask.isCompleted) tr("标记未完成") else tr("标记完成")
        SubtaskIconButton(
            icon = if (subtask.isCompleted) Icons.Filled.CheckmarkCircle else Icons.Regular.Circle,
            label = checkLabel,
            tooltip = null,
            tint = if (subtask.isCompleted) t.completedCheck else t.onSurfaceVariant,
            enabled = enabled,
            width = SubtaskCheckWidth,
            pointSize = SubtaskCheckPointSize,
        ) { onChange(subtask.copy(isCompleted = !subtask.isCompleted)) }
        val label = tr("子任务")
        DeadlinerTextField(
            value = subtask.content,
            onValueChange = { onChange(subtask.copy(content = it)) },
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            enabled = enabled,
            look = TextFieldLook.PLAIN,
        )
        val disabledTint = t.semantic.tertiaryLabelColor
        SubtaskIconButton(Icons.Regular.ChevronUp, tr("上移"), tr("上移"), if (canMoveUp) t.onSurfaceVariant else disabledTint, enabled && canMoveUp, onClick = onMoveUp)
        SubtaskIconButton(Icons.Regular.ChevronDown, tr("下移"), tr("下移"), if (canMoveDown) t.onSurfaceVariant else disabledTint, enabled && canMoveDown, onClick = onMoveDown)
        SubtaskIconButton(Icons.Regular.Dismiss, tr("删除子任务"), tr("删除子任务"), t.onSurfaceVariant, enabled, onClick = onRemove)
    }
}

/**
 * 勾选按钮占宽：Mac `checkmark.circle.fill` / `circle` 按 body 13pt 排版宽 15（2x 屏实测，SwiftUI 布局宽度），
 * 文字墨迹因此从 53.5pt 开始（参考图 editor-* 2x 的 107 列）。
 */
private const val SubtaskCheckWidth = 15

/**
 * 勾选图标的字号：Mac 两个圆圈的墨迹直径 13pt（参考图 2x 26px）；Fluent 的圆在 24 格里占 20 格，按 13 画（16.25 方框）
 * 墨迹有 14.5pt。取 12 时墨迹与参考图逐像素同位（editor-* 2x：(62,1039)–(88,1065)，文字从 107 起）。
 */
private const val SubtaskCheckPointSize = 12f

/**
 * 子任务行里的无边框图标按钮（Mac `.buttonStyle(.borderless)` + 13pt 符号）：占宽 [width]（参考图里按钮中心相距 22），
 * 图标按 [pointSize]（默认 13pt）画、可超出占位；禁用时颜色由调用方给（三级标签色），不再叠透明度。
 */
@Composable
private fun SubtaskIconButton(
    icon: ImageVector,
    label: String,
    tooltip: String?,
    tint: Color,
    enabled: Boolean,
    width: Int = 14,
    pointSize: Float = 13f,
    onClick: () -> Unit,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val button = @Composable {
        Box(
            Modifier
                .focusVisual(focused, t.onSurface, 3.dp)
                .size(width.dp, 24.dp)
                .hoverable(source, enabled)
                .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            SymbolIcon(icon, pointSize, if (pressed) tint.copy(alpha = tint.alpha * 0.7f) else tint, Modifier.wrapContentSize(unbounded = true))
        }
    }
    if (tooltip != null) HelpTooltip(tooltip) { button() } else button()
}

/**
 * 「新建」胶囊里加号的字号：Mac `plus`（caption Semibold）墨迹约 8pt（参考图 editor-* 2x 511–528 × 842–859），Fluent `Add`
 * 的十字占 24 格里的 18 格，按分类图标的 11 画是 10pt；取 9 时墨迹与参考图同位。
 */
private const val NewCategoryPlusPointSize = 9f

/**
 * 分类选择胶囊（Mac `CategoryChoiceChip`，TaskEditorSheet.swift:237-262；08 §6，习惯编辑器共用）：
 * 图标（caption SemiBold）+ 名称，间距 4；callout 12 Medium（固定行高 15）；高 26、左右 10、胶囊。`tint = color ?: t.onSurfaceVariant`；
 * 选中填充 tint、白字，未选中 tint × 0.12（深色 0.22）底、tint 字。可 Tab 聚焦，Enter / 空格选中。
 * 图标占位宽 [iconWidth] 取 Mac SF Symbol 的排版宽度（[CategoryIcons.symbolWidth]、[CategoryIcons.plusSymbolWidth]），
 * 胶囊宽度与 Mac 一致；字形按 [iconPointSize] 画（分类图标用 [CategoryIcons.glyphPointSize]）。
 */
@Composable
fun CategoryChoiceChip(
    title: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconWidth: Dp = CategoryIcons.symbolWidth(null),
    iconPointSize: Float = CategoryIcons.glyphPointSize(null),
    color: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val t = LocalPalette.current
    val tint = color ?: t.onSurfaceVariant
    val spec = Tokens.Spacing.CategoryChoiceChip
    val a = Tokens.ComponentAlphas
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val content = if (selected) Color.White else tint
    Row(
        modifier
            .focusVisual(focused, t.onSurface, (spec.height / 2).dp)
            .height(spec.height.dp)
            .clip(CircleShape)
            .background(if (selected) tint else tint.copy(alpha = tint.alpha * if (t.isDark) a.categoryChoiceChipUnselectedDark else a.categoryChoiceChipUnselectedLight), CircleShape)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = spec.paddingHorizontal.dp),
        horizontalArrangement = Arrangement.spacedBy(spec.iconTextSpacing.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Mac 图标是 caption（10pt）SemiBold 的 SF Symbol，与同字号的 Fluent 图标大小不一，字形按各自的墨迹放缩（[iconPointSize]）；
        // 占位宽按 SF Symbol 各自的宽度（[iconWidth]）。
        if (icon != null) SymbolSlot(icon, iconPointSize, content, iconWidth)
        // 固定行高：中文分类名不随 PingFang 回退上移（同日期字段，见 [DeadlinerType.calloutLineHeight]）。
        Text(
            title,
            style = DeadlinerType.callout.weight(FontWeight.Medium).withLineHeight(DeadlinerType.calloutLineHeight),
            color = content,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}
