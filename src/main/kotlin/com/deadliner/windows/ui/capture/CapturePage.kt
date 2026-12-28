package com.deadliner.windows.ui.capture

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.BatchBarCapsule
import com.deadliner.windows.ui.components.BatchBarDivider
import com.deadliner.windows.ui.components.BorderlessButton
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DeadlinerDropdown
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.SearchField
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.Delete
import io.github.composefluent.icons.regular.Stack
import io.github.composefluent.icons.regular.Wand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import io.github.composefluent.icons.filled.CheckmarkCircle as CheckmarkCircleFilled

/** 灵感页头部与批量栏的测试标签。 */
object CapturePageTags {
    const val SELECT = "capture.select"
    const val SEARCH = "capture.search"
    const val SELECT_ALL = "capture.batch.selectAll"
    const val ORGANIZE = "capture.batch.organize"
    const val DELETE = "capture.batch.delete"
    const val CANCEL = "capture.batch.cancel"
}

/**
 * 灵感页（Mac `Features/Capture/CaptureView.swift:4-158`）：先把想法记下来，之后再整理成任务或习惯。
 *
 * - 头部条：标题「灵感」，副标题 多选中「已选 N 条」否则「N 条未整理」（不受搜索影响）；右侧「选择 / 完成选择」与搜索框（Ctrl+F）。
 * - 主体：[CaptureContent]；多选时底部居中是批量操作栏（随「显示大小」缩放）。顶部浮光固定用 tertiary（`CaptureView.swift:43`）。
 * - 离开页面会清空未提交的草稿、多选、正在查看的灵感及删除确认。正在保存或失败待重试的草稿由 Store 保留。
 * - Esc：退出多选（`CaptureView.swift:59`；有弹窗或菜单时它们先处理）。出现时重读一次（`CaptureView.swift:60`，gaps §2.3）。
 *
 * 确认过的写入即使切页也执行完。离开后完成合并时，合并结果留在灵感列表里，避免弹窗出现在其他页面。
 */
@Composable
fun CapturePage(model: AppModel) {
    val store = model.capture
    val all by store.items.collectAsState()
    val visible = CaptureStore.visible(all, store.searchText)
    val visibleIds = visible.map { it.id }
    val visibleSet = remember(visibleIds) { visibleIds.toHashSet() }
    val revision by model.settings.revision.collectAsState()
    val layout = remember(revision) { CardLayout.fromStorage(model.settings.string(Tokens.CardLayout.storageKey)) }
    // 相对时间的基准：每分钟刷新一次，列表变化时（刚存的、合并出的新灵感）也取一次真实的现在。只用整分钟的刷新时刻
    // 当基准的话，之后存的灵感 createdAt 晚于基准，会显示成「41秒钟后」；Mac 每次重绘都以当时为准（CaptureView.swift:249）。
    val clock = LocalClock.current
    val tick = rememberMinuteTick()
    val now = remember(all, tick) { ZonedDateTime.now(clock) }
    val scope = rememberCoroutineScope()

    var merging by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<Set<String>?>(null) }
    var editing by remember { mutableStateOf<CaptureStore.Idea?>(null) }
    var deleteAfterEditing by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<List<String>>(emptyList()) }
    val pageFocus = remember { FocusRequester() }
    val selected = selection?.intersect(visibleSet)

    // Search or sync can hide ideas during selection. Do not recall hidden selections when filters are cleared.
    LaunchedEffect(visibleSet, merging) {
        if (!merging) selection = selection?.intersect(visibleSet)
        if (!visibleSet.containsAll(pendingDelete)) pendingDelete = emptyList()
    }

    // A queued click can run before the next recomposition. Recheck IDs immediately before submitting a write.
    fun currentVisibleIds() = CaptureStore.visible(store.items.value, store.searchText).mapTo(HashSet()) { it.id }

    DisposableEffect(store) {
        store.refresh()
        onDispose { store.leavePage() }
    }
    // 多选时让页面拿到焦点，Esc 才能到达页面（没有控件有焦点时按键不经过页面；Mac `.onExitCommand` 在多选期间一直有效，
    // CaptureView.swift:59）。弹窗（删除确认、右键打开的详情）把焦点拿走，关掉后卡片移除、焦点落回窗口根部，
    // 所以等模态层空了（退出动画结束、焦点陷阱撤掉）再要一次；运行时再看一次，期间又开了新弹窗就不抢（同任务页）。
    val modalLayerEmpty = model.sheets.isEmpty
    LaunchedEffect(selection != null, modalLayerEmpty) {
        if (selection != null && modalLayerEmpty && model.sheets.isEmpty) runCatching { pageFocus.requestFocus() }
    }

    fun toggle(idea: CaptureStore.Idea) {
        if (merging) return
        val current = selection ?: emptySet()
        selection = if (idea.id in current) current - idea.id else current + idea.id
    }

    fun organize(ideaId: String, text: String, target: OrganizeTarget) =
        openOrganizeEditor(model, store, ideaId, text, target)

    fun merge(target: OrganizeTarget?) {
        val ids = selection?.intersect(currentVisibleIds()) ?: return
        if (merging || ids.isEmpty()) return
        selection = ids
        merging = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val merged = withContext(NonCancellable) { store.merge(ids) }
                if (!isActive || selection != ids) return@launch
                if (merged == null) {
                    // 合并前同步可能已经移除部分灵感。保留有效的选择，避免用户反复提交旧 ID。
                    selection = ids.intersect(currentVisibleIds())
                    actionError = tr("capture.mergeFailed")
                    return@launch
                }
                selection = null
                if (target != null) organize(merged.id, merged.text, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionError = tr("capture.mergeFailed")
            } finally {
                merging = false
            }
        }
    }

    val subtitle = selected?.let { tr("已选 %lld 条", it.size) } ?: tr("%lld 条未整理", all.size)
    val t = LocalPalette.current
    PageScaffold(
        header = {
            PageHeader(tr("灵感"), subtitle) {
                CommandBarButton(
                    icon = if (selection == null) Icons.Regular.CheckmarkCircle else Icons.Filled.CheckmarkCircleFilled,
                    tooltip = tr("多选后可以合并整理或批量删除"),
                    onClick = { selection = if (selection == null) emptySet() else null },
                    enabled = !merging,
                    modifier = Modifier.testTag(CapturePageTags.SELECT),
                    contentDescription = if (selection == null) tr("选择") else tr("完成选择"),
                )
                SearchField(
                    value = store.searchText,
                    onValueChange = { store.searchText = it },
                    placeholder = tr("搜索灵感"),
                    modifier = Modifier.width(SEARCH_WIDTH).testTag(CapturePageTags.SEARCH),
                )
            }
        },
        atmosphereTone = t.tertiary,
        // onKeyEvent 在 focusable 之前：页面本身或其中任一控件有焦点时都能收到 Esc（控件没处理时）。
        modifier = Modifier
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && selection != null) {
                    selection = null
                    true
                } else {
                    false
                }
            }
            .focusRequester(pageFocus)
            .focusable(),
    ) {
        CaptureContent(
            items = visible,
            draft = store.draft,
            onDraftChange = store::editDraft,
            now = now.toInstant(),
            searchText = store.searchText,
            selection = selected,
            layout = layout,
            zone = now.zone,
            draftState = store.draftState,
            onSave = store::submitDraft,
            onOpen = { editing = it },
            onOrganize = { idea, target -> organize(idea.id, idea.text, target) },
            onDelete = { pendingDelete = listOf(it.id) },
            onToggle = ::toggle,
        )
        selected?.let { current ->
            BatchBar(
                selection = current,
                visibleIds = visibleIds,
                onSelect = { selection = it },
                onOrganize = ::merge,
                onMergeOnly = { merge(null) },
                merging = merging,
                onDelete = { pendingDelete = current.toList() },
                onCancel = { selection = null },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            )
        }
    }

    val idea = editing
    if (idea != null) {
        CaptureEditSheet(
            idea = idea,
            onSave = { text ->
                // Mac：没改也写库（updatedAt 变，勘误 E25）；写完关闭。
                try {
                    if (store.update(idea.id, text)) editing = null else actionError = tr("capture.saveFailed")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    actionError = tr("capture.saveFailed")
                }
            },
            onDelete = {
                // 先关详情，退出后再弹删除确认（Mac 同时置两个状态，系统在 sheet 收起后才显示确认框）。
                deleteAfterEditing = idea.id
                editing = null
            },
            onCancel = { editing = null },
            onExited = {
                deleteAfterEditing?.let { pendingDelete = listOf(it) }
                deleteAfterEditing = null
            },
        )
    }

    if (pendingDelete.isNotEmpty()) {
        val ids = pendingDelete
        ConfirmDialog(
            title = if (ids.size > 1) tr("删除选中的 %lld 条灵感？", ids.size) else tr("删除这条灵感？"),
            message = tr("此操作不可撤销。启用同步后，删除也会同步到其他设备。"),
            buttons = listOf(
                // 删除没有默认按钮：Enter 不触发（02 §3.5）。
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) {
                    if (!currentVisibleIds().containsAll(ids)) return@DialogButton
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            withContext(NonCancellable) { store.delete(ids) }
                            selection = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionError = tr("capture.deleteFailed")
                        }
                    }
                },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { pendingDelete = emptyList() },
        )
    }
    actionError?.let { message -> AlertDialog(tr("操作失败"), message, onDismissRequest = { actionError = null }) }
}

/** 头部条搜索框宽度（与任务页相同，tasks-page §2.1 实测约 287）。 */
private val SEARCH_WIDTH = 287.dp

/**
 * 整理一条灵感（Mac `organizeSheet`，`CaptureView.swift:99-121`）：按 [CaptureStore.titleAndNote] 拆出标题和备注，
 * 打开新建任务编辑器（就地打开，不切页）或新建习惯编辑器（04 号规格）；保存成功后把灵感标记为已整理，取消则什么都不变。
 */
internal fun openOrganizeEditor(model: AppModel, store: CaptureStore, ideaId: String, text: String, target: OrganizeTarget) {
    val (title, note) = CaptureStore.titleAndNote(text)
    val markConsumed: suspend (String) -> Unit = { store.markConsumed(ideaId) }
    when (target) {
        OrganizeTarget.TASK -> model.taskList.editor = TaskListStore.EditorRequest(TaskDraft(title = title, note = note), onSaved = markConsumed)
        OrganizeTarget.HABIT -> model.openHabitEditor(HabitDraft(name = title, note = note), onSaved = markConsumed)
    }
}

/**
 * 多选时的底部操作栏（`CaptureView.swift:124-151`）：外壳与间距见 [BatchBarCapsule]（与任务页共用），无边框按钮（强调色；删除红色）：
 * 全选 / 全不选 ｜「整理」或「合并整理 N」菜单（整理成任务、整理成习惯、只合并）、删除 ｜ 取消。无进出动画。
 *
 * 选择**不**与可见列表取交集（A32 a）：被搜索隐藏的已选条目也会被合并、删除。
 */
@Composable
internal fun BatchBar(
    selection: Set<String>,
    visibleIds: List<String>,
    onSelect: (Set<String>) -> Unit,
    onOrganize: (OrganizeTarget) -> Unit,
    onMergeOnly: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    merging: Boolean = false,
) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    var menuOpen by remember { mutableStateOf(false) }
    BatchBarCapsule(modifier.testTag(CaptureTags.BATCH_BAR)) {
        val allSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selection }
        BorderlessButton(
            if (allSelected && selection.isNotEmpty()) tr("全不选") else tr("全选"),
            onClick = { onSelect(if (allSelected) emptySet() else visibleIds.toSet()) },
            enabled = !merging,
            modifier = Modifier.testTag(CapturePageTags.SELECT_ALL),
        )
        BatchBarDivider()
        Box {
            MenuTrigger(
                icon = Icons.Regular.Wand,
                label = if (selection.size > 1) tr("合并整理 %lld", selection.size) else tr("整理"),
                color = accent,
                textStyle = DeadlinerType.body,
                iconSize = 16.dp,
                height = 28.dp,
                enabled = !merging && selection.isNotEmpty(),
                modifier = Modifier.testTag(CapturePageTags.ORGANIZE),
                onClick = { menuOpen = true },
            )
            DeadlinerDropdown(menuOpen, { menuOpen = false }, entries = {
                organizeEntries(onOrganize) + listOf(
                    MenuEntry.Divider,
                    MenuEntry.Action(tr("只合并"), Icons.Regular.Stack, enabled = selection.size >= 2, onClick = onMergeOnly),
                )
            })
        }
        BorderlessButton(
            tr("删除"),
            onClick = onDelete,
            enabled = !merging && selection.isNotEmpty(),
            icon = Icons.Regular.Delete,
            color = t.error,
            modifier = Modifier.testTag(CapturePageTags.DELETE),
        )
        BatchBarDivider()
        BorderlessButton(tr("取消"), onClick = onCancel, modifier = Modifier.testTag(CapturePageTags.CANCEL))
    }
}
