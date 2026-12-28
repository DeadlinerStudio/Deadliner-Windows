package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronDown
import io.github.composefluent.icons.regular.ChevronUp
import kotlinx.coroutines.delay

// 分组表单里的控件（04 习惯编辑器、专注区、计时窗、调整时长共用）：步进钮、数字步进行、推按钮；下拉选择行在 FormPicker.kt。
// 外观与手感同 Controls.kt：颜色取调色板，控件自身的底色、描边按 WinUI 3 主题资源。

// MARK: - 步进

/** 按住步进钮时先等这么久，再按 [SPIN_REPEAT_INTERVAL_MS] 连续步进（WinUI `RepeatButton` 的做法；Mac `Stepper` 按住同样连续步进）。 */
internal const val SPIN_REPEAT_DELAY_MS = 500L
internal const val SPIN_REPEAT_INTERVAL_MS = 50L

/**
 * 上下步进钮（Mac `Stepper` 右边的两个箭头；外观同 WinUI `NumberBox` 的上下钮）：竖排两个 20×11 的小钮，共 22×24（含描边）。
 * 到上下限时由调用方关掉对应的一个（[upEnabled] / [downEnabled]）。按住连续步进。
 * 整个控件只占一个 Tab 位，获得焦点后用上下方向键步进。文字（「25 分钟」）由调用方放在左边。
 */
@Composable
fun SpinButtons(
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
    upEnabled: Boolean = true,
    downEnabled: Boolean = true,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(ControlCornerRadius)
    Column(
        modifier
            .focusVisual(focused, t.onSurface)
            .clip(shape)
            .background(WinControlColors.fill(t.isDark), shape)
            .border(1.dp, WinControlColors.stroke(t.isDark), shape)
            .onKeyEvent { event -> handleSpinKey(event, upEnabled, downEnabled, onUp, onDown) }
            .focusable(upEnabled || downEnabled, source)
            .padding(1.dp),
    ) {
        SpinButton(Icons.Regular.ChevronUp, tr("stepper.increase"), upEnabled, onUp)
        SpinButton(Icons.Regular.ChevronDown, tr("stepper.decrease"), downEnabled, onDown)
    }
}

@Composable
private fun SpinButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val pressed by source.collectIsPressedAsState()
    val click by rememberUpdatedState(onClick)
    // 按住时已经连续步进过：松开那次点按不再多走一步。
    var repeated by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        repeated = false
        if (!pressed) return@LaunchedEffect
        delay(SPIN_REPEAT_DELAY_MS)
        repeated = true
        // 每次都看当前是否还按着：松开到这个效果重启之间可能正好到下一步。
        while (pressed) {
            click()
            delay(SPIN_REPEAT_INTERVAL_MS)
        }
    }
    Box(
        Modifier
            .size(20.dp, 11.dp)
            .background(
                when {
                    enabled && state.pressed -> WinControlColors.subtlePressed(t.isDark)
                    enabled && state.hovered -> WinControlColors.subtleHover(t.isDark)
                    else -> Color.Transparent
                },
            )
            .hoverable(source, enabled)
            .focusProperties { canFocus = false }
            .clickable(source, indication = null, enabled = enabled, role = Role.Button) { if (!repeated) click() }
            .semantics { contentDescription = description }
            .alpha(if (enabled) 1f else DisabledAlpha),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(9.dp), t.onSurface)
    }
}

/** 上下方向键步进（不带修饰键）；到上下限时也吞掉，免得把焦点移走。 */
internal fun handleSpinKey(event: KeyEvent, upEnabled: Boolean, downEnabled: Boolean, onUp: () -> Unit, onDown: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.isCtrlPressed || event.isAltPressed || event.isShiftPressed || event.isMetaPressed) return false
    when (event.key) {
        Key.DirectionUp -> if (upEnabled) onUp()
        Key.DirectionDown -> if (downEnabled) onDown()
        else -> return false
    }
    return true
}

/**
 * 弹窗里还没提交的输入（[NumberStepperRow] 数字框里正在改的数字，回车或失焦时才提交）。
 * 鼠标点按钮、Ctrl+Enter 都不会让数字框失焦（Compose 桌面版），所以弹窗的「保存」要先 [flush]，再读草稿：
 * 弹窗建一个实例，在**弹窗内容里**用 [LocalPendingEdits] 提供（模态内容画在 `ModalLayer` 的组合里，读不到调用处外层的 Local）。
 */
class PendingEdits {
    private val commits = mutableListOf<() -> Unit>()

    internal fun add(commit: () -> Unit) {
        commits += commit
    }

    internal fun remove(commit: () -> Unit) {
        commits -= commit
    }

    /** 立即提交所有没提交的输入（在 EDT 上调用）；返回后草稿就是最新的。 */
    fun flush() = commits.toList().forEach { it() }
}

/** 所在弹窗的 [PendingEdits]；没有提供时数字框只在回车、失焦、步进时提交。 */
val LocalPendingEdits = staticCompositionLocalOf<PendingEdits?> { null }

/**
 * 数字步进行（Mac `Stepper(value:in:) { LabeledContent(label) { TextField(…, format: .number.grouping(.never)).frame(width: 80) } }`，
 * `Features/Habits/HabitEditorSheet.swift:120-131`）：标题，隔 8 一个 [fieldWidth] 宽、右对齐、无边框的数字框（不分千位），
 * 最右是 [SpinButtons]。行高同 [FormRow]。
 *
 * - 提交（[onCommit]）：数字框在**回车或失焦**时提交，输入过程中不提交；步进每点一下就提交（以框里正在改的数为基数）。
 *   值没变时不回调。解析不了的文字恢复原值（Swift `Int()`：只认 ASCII 数字，可带正负号）。
 * - 回车先提交，再触发所在弹窗的默认动作（[LocalDefaultAction]，保存读到的就是新值）。提交前主按钮是禁用的话，
 *   这次回车只提交，再按一次才保存。点「保存」、Ctrl+Enter 的情况见 [PendingEdits]。
 * - [range] 只限制步进；直接输入的值不受它限制，交给调用方校验（习惯目标：0 和负数由校验拦下，大于上限的不拦，同 Mac）。
 * - 数字框里上下方向键也能步进（WinUI `NumberBox`）；用 Tab 进入时全选。
 */
@Composable
fun NumberStepperRow(
    label: String,
    value: Int,
    onCommit: (Int) -> Unit,
    range: IntRange,
    modifier: Modifier = Modifier,
    fieldWidth: Dp = 80.dp,
    enabled: Boolean = true,
) {
    val t = LocalPalette.current
    val defaultAction = LocalDefaultAction.current
    val pending = LocalPendingEdits.current
    var text by remember(value) { mutableStateOf(numberText(value)) }
    // 已经提交的值：回车提交后紧接着 flush 时 [value] 还没重组成新值，用它避免重复回调。
    var committed by remember(value) { mutableIntStateOf(value) }
    var focused by remember { mutableStateOf(false) }

    /** 框里正在改的数；解析不了时是原值。 */
    fun current(): Int = SwiftText.parseInt(text.text.trimSwift()) ?: committed

    fun put(next: Int) {
        // 显示的文字总是规范写法（「007」→「7」，解析不了 → 原值）；值真的变了时下一帧按新值重建。
        if (text.text != next.toString()) text = numberText(next)
        if (next == committed) return
        committed = next
        onCommit(next)
    }

    fun step(delta: Int) = put((current().toLong() + delta).coerceIn(range.first.toLong(), range.last.toLong()).toInt())

    val commit by rememberUpdatedState({ put(current()) })
    DisposableEffect(pending) {
        val flush = { commit() }
        pending?.add(flush)
        onDispose { pending?.remove(flush) }
    }
    val canStepUp = enabled && current() < range.last
    val canStepDown = enabled && current() > range.first
    FormRow(modifier) {
        Text(label, style = DeadlinerType.body, color = t.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        DeadlinerTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .width(fieldWidth)
                .onFocusChanged { state ->
                    if (state.isFocused && !focused) text = text.copy(selection = TextRange(0, text.text.length))
                    if (!state.isFocused && focused) commit()
                    focused = state.isFocused
                }
                .semantics { contentDescription = label },
            enabled = enabled,
            look = TextFieldLook.PLAIN,
            textStyle = DeadlinerType.body.copy(textAlign = TextAlign.End),
            onSubmit = {
                commit()
                defaultAction?.invoke()
            },
            onPreviewKey = { event -> handleSpinKey(event, canStepUp, canStepDown, { step(1) }, { step(-1) }) },
        )
        Spacer(Modifier.weight(1f))
        SpinButtons({ step(1) }, { step(-1) }, upEnabled = canStepUp, downEnabled = canStepDown)
    }
}

/** 数字框的文字：不分千位，光标在末尾。 */
private fun numberText(value: Int): TextFieldValue = value.toString().let { TextFieldValue(it, TextRange(it.length)) }

// MARK: - 推按钮

/**
 * 表单、小窗口里的推按钮（Mac 分组表单里的普通 `Button`：任务编辑器的「删除任务」，习惯编辑器的「归档习惯」「删除习惯」；
 * macOS 标准推按钮，不是胶囊）：高 24、左右 12、圆角 6，底黑 × 0.077（深色白 × 0.078），body 13，没有描边；悬停、按下底色加深。
 * 尺寸与底色按参考图实测（editor 底部只露出上 4 行；同样式的 settings-backup「导出…」完整可量：高 48px、圆角 12px、
 * 浅 228 / 深 54 叠在组底 247 / 37 上，2x）。放在 `FormRow(minHeight = 44.dp)` 里，靠左。
 *
 * @param color 文字色，默认 `t.onSurface`；破坏性动作（Mac `role: .destructive`）传 `t.error`。
 */
@Composable
fun FormPushButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val base = if (t.isDark) Color.White.copy(alpha = 0.078f) else Color.Black.copy(alpha = 0.077f)
    val shape = RoundedCornerShape(6.dp)
    val fill = when {
        enabled && state.pressed -> base.copy(alpha = base.alpha * 2f)
        enabled && state.hovered -> base.copy(alpha = base.alpha * 1.5f)
        else -> base
    }
    Box(
        modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface, 6.dp)
            .height(24.dp)
            .clip(shape)
            .background(fill, shape)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = DeadlinerType.body, color = if (color == Color.Unspecified) t.onSurface else color, maxLines = 1)
    }
}
