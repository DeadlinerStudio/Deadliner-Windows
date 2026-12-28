package com.deadliner.windows.ui.quickadd

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deadliner.domain.quickadd.QuickAddProposal
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.QuickAddCore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.TextFieldLook
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ArrowMaximizeVertical
import io.github.composefluent.icons.regular.Sparkle
import io.github.composefluent.icons.regular.Warning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** 快速添加的测试标签。 */
object QuickAddTags {
    const val INPUT = "quickAdd.input"
    const val ADD = "quickAdd.add"
    const val EXPAND = "quickAdd.expand"
    const val AI = "quickAdd.ai"
    const val MESSAGE = "quickAdd.message"
}

/** Mac 关掉 sheet 后等 0.35 秒（sheet 收起动画）再打开编辑器（DeadlinerApp.swift:347、354）。 */
private const val EDITOR_DELAY_MS = 350L

/**
 * 快速添加 sheet 的宿主（Mac `DeadlinerApp.swift:344-362`，`model.showingQuickAdd`）。
 * - 展开完整表单：关掉快速添加，0.35 秒后 当前页不是「今天」→ 切到任务页（习惯：习惯页），再打开预填的编辑器；
 * - 添加成功：关掉（Mac `onAdded` 只关 sheet，不提示）。
 * AI 识别与对话窗口使用同一份服务配置和凭据。
 */
@Composable
fun QuickAddHost(model: AppModel) {
    // 作用域在 return 之前取：sheet 关掉后宿主仍在组合里，延迟打开编辑器的协程不会被取消。
    val scope = rememberCoroutineScope()
    if (!model.showingQuickAdd) return
    val revision by model.settings.revision.collectAsState()
    val lifiEnabled = remember(model, revision) { LifiSettings.isEnabled(model.settings) }
    val service = remember(model) { AiServiceSettings.connectionRevision(model.settings) }
    val version = service.collectAsState().value
    QuickAddSheet(
        lifiEnabled = lifiEnabled,
        serviceVersion = version,
        serviceCurrent = { service.value == version && LifiSettings.isEnabled(model.settings) == lifiEnabled },
        recognize = model.lifi::extractQuickAdd,
        saveTask = { model.taskCommands.save(it) },
        saveHabit = { model.habitCommands.save(it) },
        openTaskEditor = { draft ->
            model.showingQuickAdd = false
            scope.launchAfterSheetClosed {
                if (model.page != Page.TODAY) model.page = Page.TASKS
                model.taskList.editor = TaskListStore.EditorRequest(draft)
            }
        },
        openHabitEditor = { draft ->
            model.showingQuickAdd = false
            scope.launchAfterSheetClosed {
                if (model.page != Page.TODAY) model.page = Page.HABITS
                model.openHabitEditor(draft)
            }
        },
        onAdded = { model.showingQuickAdd = false },
        onClose = { model.showingQuickAdd = false },
    )
}

/** 0.35 秒后在界面线程执行（sheet 收起后再打开编辑器）。 */
private fun CoroutineScope.launchAfterSheetClosed(block: () -> Unit) {
    launch {
        delay(EDITOR_DELAY_MS)
        block()
    }
}

/**
 * 快速添加（Mac `Features/Lifi/QuickAddSheet.swift`）：一句话 → 本地规则识别（Core `QuickAddParser`）实时预览成任务或习惯；
 * 复杂表达可以点「AI 识别」；随时可以展开完整表单。460×380。
 *
 * 布局（08 §0 工具栏映射）：标题行右侧放「展开完整表单」「AI 识别」（Mac 工具栏的 primaryAction），底栏「取消」「添加」。
 * 表单两组：① 输入框（Enter 添加）+「类型」任务/习惯；② 预览（组头「规则识别」/「AI 识别结果」），下方灰色小字提示，组脚说明。
 * 打开时焦点在输入框。文字或类型变化时重新识别（会盖掉 AI 结果，同 Mac）。
 * 「添加」之后写入完成前，取消、Esc、展开、AI 识别都不响应，写完成功才关（[QuickAddState.add]）。
 */
@Composable
fun QuickAddSheet(
    lifiEnabled: Boolean,
    recognize: suspend (text: String, kind: String) -> String,
    saveTask: suspend (TaskDraft) -> String,
    saveHabit: suspend (HabitDraft) -> String,
    openTaskEditor: (TaskDraft) -> Unit,
    openHabitEditor: (HabitDraft) -> Unit,
    onAdded: () -> Unit,
    onClose: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    /** 打开时输入框里的文字（截图与测试用；Mac 总是空）。 */
    initialText: String = "",
    /** 截图固定相对日期。实际输入使用当前时间。 */
    fixedNow: Instant? = null,
    serviceVersion: Long = 0L,
    serviceCurrent: () -> Boolean = { true },
) {
    val scope = rememberCoroutineScope()
    val state = remember { QuickAddState(initialText, zone, fixedNow) }
    DisposableEffect(lifiEnabled, serviceVersion) {
        onDispose { state.invalidateRecognition() }
    }
    fun add() {
        if (serviceCurrent()) state.add(scope, saveTask, saveHabit, onAdded)
    }

    fun recognizeNow() {
        if (lifiEnabled && serviceCurrent()) state.recognize(scope, recognize, serviceCurrent)
    }

    fun expand() {
        if (state.adding || !serviceCurrent()) return
        // Mac：没有提案时用空提案（同类型）；习惯 → 习惯编辑器，否则任务编辑器；名称为空时用原始输入。
        val current = state.proposal ?: QuickAddCore.empty(state.kind)
        if (QuickAddCore.isHabit(current)) {
            val draft = QuickAddLogic.habitDraft(current)
            openHabitEditor(if (draft.name.isEmpty()) draft.copy(name = state.text) else draft)
        } else {
            val draft = QuickAddCore.taskDraft(current, zone)
            openTaskEditor(if (draft.title.isEmpty()) draft.copy(title = state.text) else draft)
        }
    }

    QuickAddContent(state, zone, lifiEnabled, ::recognizeNow, ::add, ::expand, onClose)
}

@Composable
internal fun QuickAddContent(
    state: QuickAddState,
    zone: ZoneId,
    lifiEnabled: Boolean,
    recognizeNow: () -> Unit,
    add: () -> Unit,
    expand: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalPalette.current
    val focus = remember { FocusRequester() }
    val text = state.text
    val kind = state.kind
    val proposal = state.proposal
    val recognizing = state.recognizing
    val canAdd = state.canAdd
    val deadline = remember(proposal?.dueAt, zone) { QuickAddCore.parseDue(proposal?.dueAt, zone) }
    val invalidDeadline = proposal != null && !QuickAddCore.isHabit(proposal) && !proposal.dueAt.isNullOrBlank() && deadline == null

    // 点了「添加」后到写完之前不响应关闭（Mac 同步写入，写完才关）。按钮外观不变（Mac 写入期间按钮也不变暗）。
    val close = { if (!state.adding) onClose() }
    DeadlinerSheet(
        title = tr("快速添加"),
        onDismissRequest = close,
        width = 460.dp,
        height = 380.dp,
        primaryEnabled = canAdd,
        onPrimary = add,
        initialFocus = focus,
        headerActions = {
            CommandBarButton(
                icon = Icons.Regular.ArrowMaximizeVertical,
                tooltip = null,
                onClick = expand,
                label = tr("展开完整表单"),
                height = 28.dp,
                modifier = Modifier.testTag(QuickAddTags.EXPAND),
            )
            if (lifiEnabled) {
                CommandBarButton(
                    icon = Icons.Regular.Sparkle,
                    tooltip = null,
                    onClick = recognizeNow,
                    enabled = !recognizing && text.trimSwiftSpaces().isNotEmpty(),
                    label = if (recognizing) tr("识别中…") else tr("AI 识别"),
                    height = 28.dp,
                    modifier = Modifier.testTag(QuickAddTags.AI),
                )
            }
        },
        footer = {
            // 提示紧邻「添加」且不随预览滚动。长标题、长备注也不能把无截止时间的警告挤走。
            if (invalidDeadline) {
                Icon(Icons.Regular.Warning, null, Modifier.size(16.dp), t.system.red)
                Text(
                    tr("quickAdd.invalidDeadline"),
                    style = DeadlinerType.caption,
                    color = t.onSurface,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            StandardButton(tr("取消"), close)
            AccentButton(tr("添加"), add, Modifier.testTag(QuickAddTags.ADD), enabled = canAdd)
        },
    ) {
        GroupedForm(Modifier.weight(1f)) {
            FormGroup {
                FormRow(minHeight = FormMetrics.titleRowHeight) {
                    val label = tr("一句话，安排得明明白白")
                    DeadlinerTextField(
                        value = text,
                        onValueChange = { state.changeInput(it, state.kind) },
                        modifier = Modifier.weight(1f).testTag(QuickAddTags.INPUT).semantics { contentDescription = label },
                        placeholder = tr("例如：明天下午3点交报告 / 每天读书"),
                        look = TextFieldLook.PLAIN,
                        focusRequester = focus,
                        onSubmit = add,
                    )
                }
                FormDivider()
                FormLabeledRow(tr("类型")) {
                    SegmentedControl(
                        segments = listOf(Segment(QuickAddCore.TASK, tr("任务")), Segment(QuickAddCore.HABIT, tr("习惯"))),
                        selected = kind,
                        onSelect = { state.changeInput(state.text, it) },
                    )
                }
            }
            val p = proposal
            FormGroup(
                header = if (p?.source == "AI") tr("AI 识别结果") else tr("规则识别"),
                footer = if (lifiEnabled) {
                    tr("复杂表达可以点「AI 识别」。识别结果只是预览，点「添加」后才保存。")
                } else {
                    tr("复杂表达需要 AI（在「设置 → Lifi AI」中启用），也可以展开完整表单添加。")
                },
            ) {
                if (p != null && p.title.isNotEmpty()) {
                    Preview(p, deadline, zone)
                } else {
                    FormRow {
                        Text(tr("输入后在这里实时预览"), style = DeadlinerType.body, color = t.onSurfaceVariant)
                    }
                }
                state.message?.let {
                    FormDivider()
                    FormRow(minHeight = 28.dp) {
                        Text(it, style = DeadlinerType.caption, color = t.onSurfaceVariant, modifier = Modifier.testTag(QuickAddTags.MESSAGE))
                    }
                }
            }
        }
    }
}

/** 识别结果预览（QuickAddSheet.swift:85-93）：任务 / 习惯名；习惯显示目标摘要，任务显示截止（没有为「未指定」）；有备注时显示备注。 */
@Composable
private fun Preview(p: QuickAddProposal, due: Instant?, zone: ZoneId) {
    val habit = QuickAddCore.isHabit(p)
    PreviewRow(if (habit) tr("习惯") else tr("任务"), p.title)
    FormDivider()
    if (habit) {
        PreviewRow(tr("目标"), QuickAddLogic.habitSummary(QuickAddLogic.habitDraft(p)))
    } else {
        PreviewRow(tr("截止"), due?.let { QuickAddLogic.due(it, zone) } ?: tr("未指定"))
    }
    if (p.note.isNotEmpty()) {
        FormDivider()
        PreviewRow(tr("备注"), p.note)
    }
}

/** Mac `LabeledContent`：左标签、右侧次要色的值（可换行，右对齐）。 */
@Composable
private fun PreviewRow(label: String, value: String) {
    val t = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = FormMetrics.rowHeight).padding(horizontal = FormMetrics.rowPadding, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = DeadlinerType.body, color = t.onSurface, maxLines = 1)
        Text(value, style = DeadlinerType.body, color = t.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}
