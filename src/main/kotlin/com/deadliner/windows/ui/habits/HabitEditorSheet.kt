package com.deadliner.windows.ui.habits

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitEditorModel
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.CategoryIcons
import com.deadliner.windows.ui.components.ColorSwatch
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormPickerRow
import com.deadliner.windows.ui.components.FormPushButton
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.FormToggleRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.LocalPendingEdits
import com.deadliner.windows.ui.components.NumberStepperRow
import com.deadliner.windows.ui.components.PendingEdits
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.categoryColor
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.rememberControlState
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath
import com.deadliner.windows.ui.tasks.editor.CategoryChoiceChip
import com.deadliner.windows.ui.tasks.editor.FocusStartSection
import com.deadliner.windows.ui.tasks.editor.OptionalDateRow
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneOffset

/** 编辑器尺寸（HabitEditorSheet.swift:166；含标题行和底栏，同任务编辑器的取法）。 */
private val EditorWidth = 540.dp
private val EditorHeight = 700.dp

/**
 * 习惯编辑器（Mac `HabitEditorSheet`，Features/Habits/HabitEditorSheet.swift）：540×700 的 `DeadlinerSheet` + [HabitEditorForm]，
 * 状态与写库在 [HabitEditorModel]。经 [HabitSheetsHost] 打开（`habitList.editor`），任何页面都能显示。
 * 调用处离开组合即关闭（[onExited] 在退出动画结束后调用）；不同的请求用 `key(request.id)` 包起来以重置状态。
 *
 * - 保存 / 归档 / 删除：成功即 [onClose]，失败留着并在表单底部显示红字。写库不可取消，编辑器因别的原因先离开组合也会做完。
 *   进行中（包括保存之后的 [onSaved]，它可能写库）按钮禁用，「取消」和 Esc 不起作用，所以连点「保存」不会多建一个习惯。
 * - [onSaved] 原样交给 `HabitEditorModel.save`（它的失败只记日志、不算保存失败）。
 * - 归档或删除正在专注计时的习惯：不写入，编辑器关闭，由主窗口弹计时冲突确认（同 Mac）。
 * - 键盘（A16 a）：名称、单位、数字框里 Enter = 保存；描述框 Enter 换行；Ctrl+Enter = 保存；Esc = 取消（不保存、不询问）。
 *   保存前先提交数字框里正在改的数（[PendingEdits]），再看草稿能不能保存。所以键盘保存不受「保存」按钮此刻是否禁用的影响：
 *   把不合法的 0 改成 5 之后直接按 Ctrl+Enter 就能保存；草稿仍不合法时什么也不做。
 */
@Composable
fun HabitEditorSheet(
    model: AppModel,
    draft: HabitDraft,
    onClose: () -> Unit,
    onSaved: (suspend (uid: String) -> Unit)? = null,
    onExited: (() -> Unit)? = null,
) {
    val state = remember { HabitEditorModel(draft, model.habitCommands) }
    val edits = remember { PendingEdits() }
    val nameFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val categoryMap by model.taskList.categories.collectAsState()
    val categories = remember(categoryMap) { categoryMap.values.sortedBy { it.sortOrder } }

    /** 正在写库或在等 [onSaved]（`HabitEditorModel.busy` 只管写库）。 */
    var working by remember { mutableStateOf(false) }

    /** UNDISPATCHED + NonCancellable：立即开始，中途离开组合也会做完（同 `TaskEditorSheet`）。[write] 返回 true 时关闭。 */
    fun perform(write: suspend () -> Boolean) {
        if (working) return
        working = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val done = withContext(NonCancellable) {
                try {
                    write()
                } finally {
                    working = false
                }
            }
            if (done && isActive) close()
        }
    }

    fun save() {
        if (working) return
        edits.flush()
        if (state.canSave) perform { state.save(onSaved) }
    }

    fun cancel() {
        if (!working) onClose()
    }

    val saveEnabled = state.canSave && !working
    DeadlinerSheet(
        title = state.title,
        onDismissRequest = ::cancel,
        width = EditorWidth,
        height = EditorHeight,
        primaryEnabled = !working,
        onPrimary = ::save,
        initialFocus = nameFocus,
        onExited = onExited,
        footer = {
            StandardButton(tr("取消"), ::cancel, minWidth = DialogButtonMinWidth)
            AccentButton(tr("保存"), ::save, enabled = saveEnabled, minWidth = DialogButtonMinWidth)
        },
    ) {
        // 在弹窗内容里提供：模态内容画在 ModalLayer 的组合里，读不到这里外层的 Local。
        CompositionLocalProvider(LocalPendingEdits provides edits) {
            HabitEditorForm(
                state = state,
                categories = categories,
                modifier = Modifier.weight(1f),
                nameFocus = nameFocus,
                onArchive = { perform(state::archive) },
                onDelete = { if (!working) state.confirmDelete = true },
                onFocusStarted = {
                    // 有未保存的修改时留在编辑器里，除非设置了「开始专注后关闭编辑窗口」（:137-142）。没提交的数字也算修改。
                    edits.flush()
                    if (!working && state.closesOnFocusStart(FocusSettings.closeEditorOnStart(model.settings))) onClose()
                },
            )
        }
    }

    if (state.confirmDelete) {
        ConfirmDialog(
            title = tr("确定要删除这个习惯吗？"),
            message = tr("打卡记录会一并删除。启用同步后，删除也会同步到手机。"),
            buttons = listOf(
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { perform(state::delete) },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { state.confirmDelete = false },
        )
    }
}

/**
 * 编辑器的表单（不含标题行与底栏，`habit-editor-*` 截图直接用；HabitEditorSheet.swift:34-155）：基本信息、颜色与分类、打卡周期、
 * 目标与记录方式、提醒，编辑时再加专注、归档 / 删除，最后是红字。行高按参考图实测（habits-ui §5.3）。
 *
 * [state] 读写草稿；[onArchive] / [onDelete] 是「归档习惯」「删除习惯」两个按钮（仅编辑时显示），[onFocusStarted] 交给「专注」分组的
 * `onStarted`（仅编辑时，`LocalFocusStartSection` 没有提供时不画）。[categories] 按调用方给的顺序排，没有任务编辑器的「新建」「管理分类…」。
 * 「今天」与时区取 `LocalClock`。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HabitEditorForm(
    state: HabitEditorModel,
    categories: List<CategoryItem>,
    modifier: Modifier = Modifier,
    nameFocus: FocusRequester? = null,
    onArchive: () -> Unit = {},
    onDelete: () -> Unit = {},
    onFocusStarted: () -> Unit = {},
) {
    val t = LocalPalette.current
    val clock = LocalClock.current
    val zone = clock.zone
    val draft = state.draft
    // 名称框要控制光标（打开时在末尾），文字随改随写进草稿。
    var name by remember(state) { mutableStateOf(TextFieldValue(state.draft.name, TextRange(state.draft.name.length))) }

    GroupedForm(modifier) {
        // 基本信息（:34-44）。
        FormGroup {
            FormRow(minHeight = FormMetrics.titleRowHeight) {
                val label = tr("名称")
                DeadlinerTextField(
                    value = name,
                    onValueChange = { value ->
                        name = value
                        if (value.text != state.draft.name) state.update { it.copy(name = value.text) }
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = label },
                    placeholder = tr("习惯名称"),
                    look = TextFieldLook.PLAIN,
                    textStyle = DeadlinerType.title3.weight(FontWeight.SemiBold),
                    focusRequester = nameFocus,
                )
            }
            FormDivider()
            // Mac `.lineLimit(2...5)`（HabitEditorSheet.swift:40-43）：行高 16、上下各 10，空着时两行 52，五行 100 后滚动（中英文一样）。
            Box(Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = FormMetrics.notesPadding)) {
                val label = tr("描述")
                DeadlinerTextField(
                    value = draft.note,
                    onValueChange = { note -> state.update { it.copy(note = note) } },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                    placeholder = label,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 5,
                    look = TextFieldLook.PLAIN,
                    textStyle = DeadlinerType.body.withLineHeight(FormMetrics.notesLineHeight),
                )
            }
        }

        // 颜色与分类（:46-66）。
        FormGroup(header = tr("颜色与分类")) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (hex in HabitEditorModel.COLORS) {
                    key(hex) { ColorSwatch(hex, selected = state.isColorSelected(hex), onClick = { state.selectColor(hex) }) }
                }
            }
            FormDivider()
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryChoiceChip(tr("无分类"), selected = draft.categoryId == null) { state.update { it.copy(categoryId = null) } }
                for (category in categories) {
                    key(category.id) {
                        CategoryChoiceChip(
                            title = category.name,
                            icon = CategoryIcons.icon(category.iconKey),
                            iconWidth = CategoryIcons.symbolWidth(category.iconKey),
                            iconPointSize = CategoryIcons.glyphPointSize(category.iconKey),
                            color = categoryColor(category.colorHex, t.onSurfaceVariant),
                            selected = draft.categoryId == category.id,
                        ) { state.update { it.copy(categoryId = category.id) } }
                    }
                }
            }
        }

        // 打卡周期（:68-95）。
        FormGroup(header = tr("打卡周期")) {
            FormLabeledRow(tr("周期"), minHeight = SegmentedRowHeight) {
                SegmentedControl(
                    segments = listOf(
                        Segment(HabitScheduleKind.WEEKLY_DAYS, tr("按星期")),
                        Segment(HabitScheduleKind.ONCE, tr("一次")),
                        Segment(HabitScheduleKind.ALGORITHM, tr("复习计划")),
                    ),
                    selected = draft.scheduleKind,
                    onSelect = { kind -> state.update { it.copy(scheduleKind = kind) } },
                    height = 24.dp,
                    equalWidths = true,
                )
            }
            when (draft.scheduleKind) {
                HabitScheduleKind.WEEKLY_DAYS -> {
                    FormDivider()
                    FormRow(minHeight = WeekdayRowHeight) {
                        DeadlinerDateMath.weekdayHeaders().forEachIndexed { index, title ->
                            WeekdayToggle(title, state.isWeekdayOn(index), { state.toggleWeekday(index) })
                        }
                    }
                }
                HabitScheduleKind.ALGORITHM -> {
                    FormDivider()
                    FormRow {
                        Text(tr("按艾宾浩斯遗忘曲线安排复习日期（与手机相同的算法）。"), style = DeadlinerType.caption, color = t.onSurfaceVariant)
                    }
                }
                HabitScheduleKind.ONCE -> Unit
            }
            FormDivider()
            OptionalDateRow(
                title = if (draft.scheduleKind == HabitScheduleKind.ONCE) tr("日期") else tr("开始日期"),
                value = draft.startOn.atStartOfDay(zone).toInstant(),
                onValueChange = { value -> if (value != null) state.update { it.copy(startOn = value.atZone(zone).toLocalDate()) } },
                defaultValue = { state.draft.startOn.atStartOfDay(zone) },
                mode = DatePickerMode.DATE,
                zone = zone,
                topInset = 6.5.dp,
                allowsNone = false,
            )
            if (draft.scheduleKind != HabitScheduleKind.ONCE) {
                FormDivider()
                OptionalDateRow(
                    title = tr("结束日期"),
                    value = draft.endOn?.atStartOfDay(zone)?.toInstant(),
                    onValueChange = { value -> state.update { it.copy(endOn = value?.atZone(zone)?.toLocalDate()) } },
                    defaultValue = { state.defaultEndOn().atStartOfDay(zone) },
                    mode = DatePickerMode.DATE,
                    zone = zone,
                )
            }
        }

        // 目标与记录方式（:97-124）。
        FormGroup(header = tr("目标与记录方式")) {
            FormLabeledRow(tr("记录方式"), minHeight = SegmentedRowHeight) {
                SegmentedControl(
                    segments = listOf(Segment(HabitTrackingMode.CHECK_OFF, tr("打卡")), Segment(HabitTrackingMode.QUANTITY, tr("计量"))),
                    selected = draft.trackingMode,
                    onSelect = { mode -> state.update { it.copy(trackingMode = mode) } },
                    height = 24.dp,
                    equalWidths = true,
                )
            }
            FormDivider()
            FormPickerRow(
                label = tr("统计范围"),
                options = listOf(
                    Segment(HabitGoalWindow.SCHEDULED_DAY, tr("每个打卡日")),
                    Segment(HabitGoalWindow.WEEK, tr("每周")),
                    Segment(HabitGoalWindow.MONTH, tr("每月")),
                    Segment(HabitGoalWindow.LIFETIME, tr("累计")),
                ),
                selected = draft.goalWindow,
                onSelect = { window -> state.update { it.copy(goalWindow = window) } },
            )
            FormDivider()
            NumberStepperRow(
                label = state.targetLabel,
                value = draft.targetCount,
                onCommit = { value -> state.update { it.copy(targetCount = value) } },
                range = HabitEditorModel.NUMBER_RANGE,
            )
            if (state.showsQuantityRows) {
                FormDivider()
                NumberStepperRow(
                    label = tr("每次记录"),
                    value = draft.defaultIncrement,
                    onCommit = { value -> state.update { it.copy(defaultIncrement = value) } },
                    range = HabitEditorModel.NUMBER_RANGE,
                )
                FormDivider()
                FormRow {
                    val label = tr("单位")
                    DeadlinerTextField(
                        value = draft.unit,
                        onValueChange = { unit -> state.update { it.copy(unit = unit) } },
                        modifier = Modifier.weight(1f).semantics { contentDescription = label },
                        placeholder = tr("例如 ml、页、分钟"),
                        look = TextFieldLook.PLAIN,
                    )
                }
            }
        }

        // 提醒（:126-135）。
        FormGroup(
            header = tr("提醒"),
            footer = tr("提醒会随同步保存到手机；开启「设置 → 通知 → 习惯打卡提醒」后，Mac 也会在提醒时间发送系统通知。"),
        ) {
            FormToggleRow(tr("每天提醒"), draft.reminderEnabled, { on -> state.update { it.copy(reminderEnabled = on) } })
            if (draft.reminderEnabled) {
                FormDivider()
                // 提醒时间是钟面时间，与日期、时区无关：按 UTC 换算，不会在夏令时跳过的那一小时里变样。
                OptionalDateRow(
                    title = tr("提醒时间"),
                    value = draft.reminderTime.atDate(LocalDate.EPOCH).toInstant(ZoneOffset.UTC),
                    onValueChange = { value -> if (value != null) state.update { it.copy(reminderTime = value.atZone(ZoneOffset.UTC).toLocalTime()) } },
                    defaultValue = { state.draft.reminderTime.atDate(LocalDate.EPOCH).atZone(ZoneOffset.UTC) },
                    mode = DatePickerMode.TIME,
                    zone = ZoneOffset.UTC,
                    allowsNone = false,
                )
            }
        }

        // 专注（:137-142）。
        draft.id?.let { id -> FocusStartSection(targetId = id, isHabit = true, onStarted = onFocusStarted) }

        // 归档、删除（:144-149）。
        if (state.isEditing) {
            FormGroup {
                FormRow(minHeight = 44.dp) { FormPushButton(tr("归档习惯"), onArchive, enabled = !state.busy) }
                FormDivider()
                FormRow(minHeight = 44.dp) { FormPushButton(tr("删除习惯"), onDelete, enabled = !state.busy, color = t.error) }
            }
        }

        // 校验与失败（:151-153）。
        state.shownError?.let { message ->
            FormGroup {
                FormRow { Text(message, style = DeadlinerType.body, color = t.error) }
            }
        }
    }
}

/** 分段控件的行（控件高 24）。 */
private val SegmentedRowHeight = 40.dp

/** 星期圆钮的行（圆 32，上下各 10）。 */
private val WeekdayRowHeight = 52.dp

/**
 * 星期选择的圆钮（Mac `WeekdayToggle`，HabitEditorSheet.swift:192-212）：32 圆，开时主题色底白字，关时 `fieldBg` 底；
 * 文字 callout SemiBold。无障碍名称「周%@」，带选中状态；可以用 Tab 聚焦，空格 / Enter 切换；悬停、按下时叠一层浅色
 * （Windows 的手感，Mac 没有）。
 */
@Composable
internal fun WeekdayToggle(title: String, isOn: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val control = rememberControlState(source)
    val label = tr("周%@", title)
    val overlay = when {
        !enabled -> Color.Transparent
        // 主色底上用白色提亮，`subtleHover` 的黑 / 白 4% 在主色上看不出来。
        control.pressed -> if (isOn) Color.White.copy(alpha = 0.22f) else WinControlColors.subtlePressed(t.isDark)
        control.hovered -> if (isOn) Color.White.copy(alpha = 0.12f) else WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    Box(
        modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(control.focused, t.onSurface, 16.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(if (isOn) t.primary else t.fieldBg)
            .background(overlay)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onToggle)
            .semantics {
                contentDescription = label
                selected = isOn
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            style = DeadlinerType.callout.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.calloutLineHeight),
            color = if (isOn) Color.White else t.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}
