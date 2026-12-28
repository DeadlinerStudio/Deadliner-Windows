package com.deadliner.windows.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.app.trackTextInputFocus
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronDown
import io.github.composefluent.icons.regular.Dismiss
import io.github.composefluent.icons.regular.Search

// Windows 11 风格的基础控件（08 §0「Windows 做法」、editor-detail §1.3）。
// 颜色：文字、强调色、错误色取调色板（LocalPalette / LocalControlAccent，与 Mac 参考图一致）；
// 控件自身的填充、描边、悬停与按下按 WinUI 3 的主题资源（ControlFill*、SubtleFill*、ControlStroke*）。
// 尺寸 1pt = 1dp；控件本身不额外缩放，放在页面主体里时随「显示大小」一起缩放（与 Mac 相同）。

/** WinUI 3 主题资源里控件用到的浅 / 深色值（只用于控件自身的底色与描边）。 */
object WinControlColors {
    /** ControlFillColorDefault：输入框、分段控件选中段静止时的底。 */
    fun fill(dark: Boolean) = if (dark) Color(0x0FFFFFFF) else Color(0xB3FFFFFF)

    /** ControlFillColorSecondary：输入框悬停。 */
    fun fillHover(dark: Boolean) = if (dark) Color(0x15FFFFFF) else Color(0x80F9F9F9)

    /** ControlFillColorInputActive：输入框获得焦点。 */
    fun fillInputActive(dark: Boolean) = if (dark) Color(0xFF1E1E1E) else Color(0xFFFFFFFF)

    /** ControlAltFillColorSecondary：开关关闭时的轨道、分段控件的槽。 */
    fun altFill(dark: Boolean) = if (dark) Color(0x19000000) else Color(0x06000000)

    /** ControlStrokeColorDefault：控件描边。 */
    fun stroke(dark: Boolean) = if (dark) Color(0x12FFFFFF) else Color(0x0F000000)

    /** ControlStrongStrokeColorDefault：输入框底边、开关关闭时的描边。 */
    fun strongStroke(dark: Boolean) = if (dark) Color(0x8BFFFFFF) else Color(0x72000000)

    /** SubtleFillColorSecondary：命令栏按钮、菜单项、无边框按钮的悬停底。 */
    fun subtleHover(dark: Boolean) = if (dark) Color(0x0FFFFFFF) else Color(0x0A000000)

    /** SubtleFillColorTertiary：按下。 */
    fun subtlePressed(dark: Boolean) = if (dark) Color(0x0AFFFFFF) else Color(0x06000000)

    /** 弹出层（菜单）的纯色底（Acrylic 的不透明近似，A18：不用系统材质）。 */
    fun flyout(dark: Boolean) = if (dark) Color(0xFF2C2C2C) else Color(0xFFF9F9F9)

    /** ContentDialog 底部按钮区的底（SolidBackgroundFillColorBase）。 */
    fun dialogFooter(dark: Boolean) = if (dark) Color(0xFF202020) else Color(0xFFF3F3F3)

    /** ContentDialog 内容区的底（SolidBackgroundFillColorTertiary 的近似）。 */
    fun dialogBody(dark: Boolean) = if (dark) Color(0xFF2B2B2B) else Color(0xFFFFFFFF)
}

/** 控件圆角（Windows 11 ControlCornerRadius）。 */
val ControlCornerRadius = 4.dp

/** 对话框、sheet 底部按钮的最小宽度（editor-detail §1.3）。 */
val DialogButtonMinWidth = 96.dp

/** 禁用控件的整体不透明度（editor-detail §1.3）。 */
const val DisabledAlpha = 0.4f

/**
 * 弹窗里的默认动作（主按钮可用时为它的点按，否则为 null）。由 `DeadlinerSheet` / `ConfirmDialog` 提供；
 * 单行 [DeadlinerTextField] 没有自己的 `onSubmit` 时，Enter 触发它。
 */
val LocalDefaultAction = compositionLocalOf<(() -> Unit)?> { null }

/**
 * Ctrl+F 计数（Mac `\.searchFocusRequest`，`Features/Tasks/TaskListView.swift:350-379`），主窗口提供 `AppModel.searchFocusRequest`。
 * [SearchField] 在它变化时（不含第一次的值，同 Mac `onChange`）获得焦点。
 */
val LocalSearchFocusRequest = compositionLocalOf { 0 }

internal class ControlState(val hovered: Boolean, val pressed: Boolean, val focused: Boolean)

@Composable
internal fun rememberControlState(source: MutableInteractionSource): ControlState {
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    return ControlState(hovered, pressed, focused)
}

/**
 * Windows 11 的键盘焦点框：控件外 3 处画 2 宽的实线（TextFillColorPrimary），控件获得键盘焦点时出现。
 * Compose 1.13 里鼠标按下也会让可点的控件获得焦点（2026-12-14 用测试的鼠标事件实测），所以只在键盘输入模式下画，
 * 同 WinUI 和 Mac（鼠标点过的按钮不留框）；按 Tab 等键时输入模式回到键盘，框随之出现（规格 08 Q14）。
 */
fun Modifier.focusVisual(focused: Boolean, color: Color, cornerRadius: Dp = ControlCornerRadius): Modifier =
    if (!focused) this else composed {
        if (LocalInputModeManager.current.inputMode != InputMode.Keyboard) Modifier else Modifier.drawWithContent {
            drawContent()
            val stroke = 2.dp.toPx()
            val inset = 3.dp.toPx() - stroke / 2
            drawRoundRect(
                color = color,
                topLeft = Offset(-inset, -inset),
                size = Size(size.width + inset * 2, size.height + inset * 2),
                cornerRadius = CornerRadius(cornerRadius.toPx() + inset),
                style = Stroke(stroke),
            )
        }
    }

/**
 * 同一个焦点框画在节点**里面**：外缘离边 2、2 宽、圆角 [cornerRadius]。给整行宽、放在会裁切内容的分组（[FormGroup]，圆角 10）
 * 里的可点行用：画在外面的框会被分组裁掉，只剩一行的分组里一点都看不到（全面检查复检 g6）。离边 2 时圆角 4 的框在分组的圆角里也完整。
 * 行内容从 [FormMetrics.rowPadding] 开始，不会被框压住。
 *
 * 只在键盘输入模式下画（Windows 只给键盘焦点画焦点框）：Compose 1.13 里鼠标按下也会让可点的行获得焦点，
 * 这些行在 Mac 上是 `.plain` / NavigationLink，鼠标点过之后不能留一个框。按 Tab 等键时输入模式回到键盘，框随之出现。
 */
@Composable
fun Modifier.focusVisualInset(focused: Boolean, color: Color, cornerRadius: Dp = ControlCornerRadius): Modifier =
    if (!focused || LocalInputModeManager.current.inputMode != InputMode.Keyboard) this else drawWithContent {
        drawContent()
        val stroke = 2.dp.toPx()
        val inset = FocusInsetMargin.toPx() + stroke / 2
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset),
            size = Size((size.width - inset * 2).coerceAtLeast(0f), (size.height - inset * 2).coerceAtLeast(0f)),
            cornerRadius = CornerRadius((cornerRadius.toPx() - stroke / 2).coerceAtLeast(0f)),
            style = Stroke(stroke),
        )
    }

/** [focusVisualInset] 的框外缘到节点边的距离。 */
internal val FocusInsetMargin = 2.dp

// MARK: - 按钮

private enum class ButtonKind {
    ACCENT, STANDARD, DESTRUCTIVE, DESTRUCTIVE_FILLED, BORDERLESS;

    /** 禁用时自己画灰色样式（填充按钮），不再叠 [DisabledAlpha]。 */
    val drawsOwnDisabledStyle: Boolean get() = this == ACCENT || this == DESTRUCTIVE_FILLED
}

/**
 * 禁用的填充按钮的底（Mac 禁用的 `.borderedProminent`）：浅色黑 4%（白底上 245）、深色白 4%（#1E1E1E 上 38），
 * 半透明叠在所在的底色上。文字和图标用 tertiaryLabel。
 */
private object DisabledProminentFill {
    private val light = Color(0x0A000000)
    private val dark = Color(0x0AFFFFFF)
    fun of(isDark: Boolean) = if (isDark) dark else light
}

/**
 * 主按钮（Windows 11 AccentButton）：`LocalControlAccent` 填充、白字；悬停 90%、按下 80% 不透明；
 * 禁用时照 Mac 禁用的 `.borderedProminent` 画浅灰底、tertiaryLabel 字（不是强调色变淡）。
 * Mac 对应默认按钮 / `.borderedProminent`（sheet 的「保存」、空状态「配置同步」`Features/Tasks/TaskListView.swift:338-341`）。
 * 高 32、圆角 4、文字 13（editor-detail §1.3）；弹窗底栏按钮传 `minWidth = DialogButtonMinWidth`。
 * 页面内容里的小按钮（如灵感输入块的「保存灵感」，Mac 常规尺寸按钮高 24）传 `height = 24.dp`（WinUI 紧凑尺寸）。
 */
@Composable
fun AccentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    minWidth: Dp = 0.dp,
    height: Dp = 32.dp,
) = DeadlinerButton(ButtonKind.ACCENT, text, onClick, modifier, enabled, icon, minWidth, height = height)

/**
 * 次按钮（Windows 11 Button）：`t.fieldBg` 底 + 1 宽分隔线色描边、`t.onSurface` 字（editor-detail §1.3）。
 * 页面、表单内容里的小按钮（如专注区的「打开计时窗」，Mac 常规尺寸按钮高 24）传 `height = 24.dp`，同 [AccentButton]。
 */
@Composable
fun StandardButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    minWidth: Dp = 0.dp,
    height: Dp = 32.dp,
) = DeadlinerButton(ButtonKind.STANDARD, text, onClick, modifier, enabled, icon, minWidth, height = height)

/**
 * 破坏性按钮（Mac `role: .destructive` 是红字）。默认与 [StandardButton] 同底、文字和图标用 `t.error`；
 * [filled] 为 true 时红底白字（禁用时与 [AccentButton] 一样画灰）。删除确认框按 Mac 不设默认按钮（02 §3.5），用不填充的样式。
 */
@Composable
fun DestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    filled: Boolean = false,
    minWidth: Dp = 0.dp,
) = DeadlinerButton(if (filled) ButtonKind.DESTRUCTIVE_FILLED else ButtonKind.DESTRUCTIVE, text, onClick, modifier, enabled, icon, minWidth)

/**
 * 无边框按钮（Mac `.buttonStyle(.borderless)`，如撤销条的「撤销」`App/DeadlinerApp.swift:396`、批量操作栏）：
 * 透明底，悬停 / 按下时有浅色底；文字与图标默认 `LocalControlAccent`。
 */
@Composable
fun BorderlessButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    color: Color = LocalControlAccent.current,
    height: Dp = 28.dp,
) = DeadlinerButton(ButtonKind.BORDERLESS, text, onClick, modifier, enabled, icon, 0.dp, color, height)

/**
 * 行里的纯文字按钮（Mac `.buttonStyle(.plain)` / `.borderless` 的 `Button("恢复")`：归档页习惯行的「恢复」「删除」
 * `Features/Archive/ArchiveView.swift:98-112`，管理分类行的「编辑」「删除」`Features/Categories/CategoryManagerSheet.swift:69-74`）：
 * 只有 body 13 的字，没有底色和内边距，占的位置就是文字本身（[BorderlessButton] 高 28、带内边距，会撑开行里的间距）。
 * 按下时变淡（不透明度 × 0.6），不画悬停效果；键盘焦点照常画框。
 */
@Composable
fun PlainTextButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    Text(
        text,
        style = DeadlinerType.body,
        color = if (enabled && state.pressed) color.opacity(0.6f) else color,
        maxLines = 1,
        modifier = modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun DeadlinerButton(
    kind: ButtonKind,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    icon: ImageVector?,
    minWidth: Dp,
    color: Color = Color.Unspecified,
    height: Dp = 32.dp,
) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    val active = enabled
    val background: Color
    val border: Color?
    val content: Color
    when (kind) {
        ButtonKind.ACCENT, ButtonKind.DESTRUCTIVE_FILLED -> if (!enabled) {
            // 禁用的填充按钮画灰底灰字、不再整体变淡（Mac 禁用的 `.borderedProminent`，如「保存灵感」
            // `Features/Capture/CaptureView.swift:220-223`；参考图浅色底 245 / 字 182，深色底 38 / 字 92）。
            background = DisabledProminentFill.of(t.isDark)
            border = null
            content = t.semantic.tertiaryLabelColor
        } else {
            val base = if (kind == ButtonKind.ACCENT) accent else t.error
            val factor = when {
                active && state.pressed -> 0.8f
                active && state.hovered -> 0.9f
                else -> 1f
            }
            background = base.copy(alpha = base.alpha * factor)
            border = null
            content = Color.White
        }
        ButtonKind.STANDARD, ButtonKind.DESTRUCTIVE -> {
            val overlay = when {
                active && state.pressed -> WinControlColors.subtlePressed(t.isDark)
                active && state.hovered -> WinControlColors.subtleHover(t.isDark)
                else -> Color.Transparent
            }
            background = overlay.compositeOverOrSelf(t.fieldBg)
            border = t.semantic.separatorColor
            val base = if (kind == ButtonKind.DESTRUCTIVE) t.error else t.onSurface
            content = if (active && state.pressed) base.copy(alpha = base.alpha * 0.8f) else base
        }
        ButtonKind.BORDERLESS -> {
            background = when {
                active && state.pressed -> WinControlColors.subtlePressed(t.isDark)
                active && state.hovered -> WinControlColors.subtleHover(t.isDark)
                else -> Color.Transparent
            }
            border = null
            content = if (active && state.pressed) color.copy(alpha = color.alpha * 0.8f) else color
        }
    }
    Row(
        modifier
            .alpha(if (enabled || kind.drawsOwnDisabledStyle) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface)
            .height(height)
            .defaultMinSize(minWidth = minWidth)
            .clip(shape)
            .background(background, shape)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (kind == ButtonKind.BORDERLESS) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), content)
        Text(
            text,
            style = DeadlinerType.body,
            color = content,
            fontWeight = if (kind == ButtonKind.BORDERLESS) FontWeight.Normal else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 小号按钮（Mac `.controlSize(.small)`）：高 20、左右 10、11 号字、图标 13、图文间距 5（参考图实测高 20；日期选择器的「完成」、
 * 「今天」页 Lifi 卡片的「停止」「重新安排」「重试」与批准按钮）。外观按 Windows 11：[prominent] 为强调色填充白字
 * （`LocalControlAccent`，禁用时同 [AccentButton] 画浅灰底、tertiaryLabel 字），否则同 [StandardButton]：`fieldBg` 底 +
 * 分隔线色描边（禁用时整体 [DisabledAlpha]）；悬停 / 按下同其他按钮。
 */
@Composable
fun SmallButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    prominent: Boolean = false,
) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    val background: Color
    val content: Color
    var overlay = Color.Transparent
    if (prominent) {
        if (enabled) {
            val factor = if (state.pressed) 0.8f else if (state.hovered) 0.9f else 1f
            background = accent.copy(alpha = accent.alpha * factor)
            content = Color.White
        } else {
            background = DisabledProminentFill.of(t.isDark)
            content = t.semantic.tertiaryLabelColor
        }
    } else {
        background = t.fieldBg
        if (enabled) {
            overlay = when {
                state.pressed -> WinControlColors.subtlePressed(t.isDark)
                state.hovered -> WinControlColors.subtleHover(t.isDark)
                else -> Color.Transparent
            }
        }
        content = if (enabled && state.pressed) t.onSurface.copy(alpha = t.onSurface.alpha * 0.8f) else t.onSurface
    }
    Row(
        modifier
            .alpha(if (enabled || prominent) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface)
            .height(20.dp)
            .clip(shape)
            .background(background, shape)
            .background(overlay, shape)
            .then(if (prominent) Modifier else Modifier.border(1.dp, t.semantic.separatorColor, shape))
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(13.dp), content)
        Text(text, style = DeadlinerType.body.copy(fontSize = 11.sp), color = content, maxLines = 1, softWrap = false)
    }
}

/** 把（可能半透明的）[this] 叠在 [base] 上，得到一个颜色（两层 alpha 合成）。 */
private fun Color.compositeOverOrSelf(base: Color): Color {
    if (alpha == 0f) return base
    // 两层半透明叠加：结果 alpha = a1 + a2(1 - a1)，颜色按预乘混合。
    val a = alpha + base.alpha * (1 - alpha)
    if (a == 0f) return Color.Transparent
    fun mix(top: Float, bottom: Float) = (top * alpha + bottom * base.alpha * (1 - alpha)) / a
    return Color(mix(red, base.red), mix(green, base.green), mix(blue, base.blue), a)
}

// MARK: - 命令栏按钮

/**
 * 命令栏按钮（Windows 11 CommandBar 的 AppBarButton，用于页面头部条、sheet 标题行的图标按钮；
 * 对应 Mac 工具栏里的图标按钮，`Features/Tasks/TaskListView.swift:64-136`）：
 * 扁平透明底，悬停 SubtleFillColorSecondary、按下 SubtleFillColorTertiary 且图标变淡；圆角 4、图标 16。
 * [toggled] 为 true 时按 AppBarToggleButton 的选中样式：强调色填充、白色图标。
 * [label] 非空时图标右侧带文字；[showChevron] 在右侧加下拉箭头（菜单按钮）。[tooltip] 用 [HelpTooltip]。
 *
 * @param height 头部条用 32；sheet 标题行的小按钮用 28（editor-detail §1.3，见 `SheetHeaderButton`）。
 */
@Composable
fun CommandBarButton(
    icon: ImageVector,
    tooltip: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    toggled: Boolean = false,
    label: String? = null,
    showChevron: Boolean = false,
    height: Dp = 32.dp,
    minWidth: Dp = height + 4.dp,
    iconTint: Color? = null,
    contentDescription: String? = tooltip ?: label,
) = CommandBarButtonImpl(icon, tooltip, onClick, modifier, enabled, toggled, label, showChevron, height, minWidth, iconTint, contentDescription, false, true)

/**
 * 只有文字的命令栏按钮（Mac 工具栏里的文字按钮，如习惯页的「今天」，`Features/Habits/HabitsView.swift:45-47`）：外观与图标版相同
 * （透明底，悬停 / 按下有浅底），左右 8、文字 body 13；禁用时整体 [DisabledAlpha]。无障碍名称就是 [text]，[tooltip] 是悬停提示。
 */
@Composable
fun CommandBarButton(
    text: String,
    tooltip: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 32.dp,
) = CommandBarButtonImpl(null, tooltip, onClick, modifier, enabled, false, text, false, height, height + 4.dp, null, null, false, true)

/** 命令栏按钮的共同实现；[icon] 与 [label] 至少有一个。 */
@Composable
internal fun CommandBarButtonImpl(
    icon: ImageVector?,
    tooltip: String?,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    toggled: Boolean,
    label: String?,
    showChevron: Boolean,
    height: Dp,
    minWidth: Dp,
    iconTint: Color?,
    contentDescription: String?,
    forcePressed: Boolean,
    tooltipEnabled: Boolean,
) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    val pressed = enabled && (state.pressed || forcePressed)
    val hovered = enabled && state.hovered
    val background = when {
        toggled -> accent.copy(alpha = accent.alpha * if (pressed) 0.8f else if (hovered) 0.9f else 1f)
        pressed -> WinControlColors.subtlePressed(t.isDark)
        hovered -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    val baseTint = if (toggled) Color.White else iconTint ?: t.onSurface
    val tint = if (pressed && !toggled) baseTint.copy(alpha = baseTint.alpha * 0.6f) else baseTint
    val button = @Composable {
        Row(
            modifier
                .alpha(if (enabled) 1f else DisabledAlpha)
                .focusVisual(state.focused, t.onSurface)
                .height(height)
                .defaultMinSize(minWidth = minWidth)
                .clip(shape)
                .background(background, shape)
                .hoverable(source, enabled)
                .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics {
                    if (contentDescription != null) this.contentDescription = contentDescription
                    selected = toggled
                }
                .padding(horizontal = if (label != null || showChevron) 8.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(if (label != null) 8.dp else 4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint)
            if (label != null) Text(label, style = DeadlinerType.body, color = tint, maxLines = 1)
            if (showChevron) Icon(Icons.Regular.ChevronDown, null, Modifier.size(10.dp), tint)
        }
    }
    // 菜单开着时只关掉提示、不换调用点（[HelpTooltip] 的 enabled），按钮不重建，关菜单后焦点回到按钮上。
    if (tooltip != null) HelpTooltip(tooltip, enabled = tooltipEnabled) { button() } else button()
}

/** 命令栏里的竖分隔线（Windows 11 AppBarSeparator：1 宽、高 16、分隔线色）。 */
@Composable
fun CommandBarSeparator(modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Box(modifier.padding(horizontal = 4.dp).width(1.dp).height(16.dp).background(t.semantic.separatorColor))
}

// MARK: - 开关

/**
 * 开关（Windows 11 ToggleSwitch，对应 Mac `Toggle` 的开关样式）：轨道 40×20、圆角 10。
 * 关：轨道 ControlAltFill 底 + 强描边，圆点 12（悬停 14）为次要文字色；开：`LocalControlAccent` 填充，白色圆点。
 * 圆点移动 150 ms；减少动态效果时直接到位。
 */
@Composable
fun ToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val reduce = LocalReduceMotion.current
    val spec = tween<Dp>(if (reduce) 0 else 150)
    val knob by animateDpAsState(if (enabled && (state.hovered || state.pressed)) 14.dp else 12.dp, spec, label = "knob")
    val travel by animateDpAsState(if (checked) 20.dp else 0.dp, spec, label = "travel")
    val track by animateColorAsState(if (checked) accent else WinControlColors.altFill(t.isDark), tween(if (reduce) 0 else 150), label = "track")
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(state.focused, t.onSurface, 10.dp)
            .size(40.dp, 20.dp)
            .clip(shape)
            .background(track, shape)
            .then(if (checked) Modifier else Modifier.border(1.dp, WinControlColors.strongStroke(t.isDark), shape))
            .hoverable(source, enabled)
            .toggleable(checked, source, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) {
        val inset = (20.dp - knob) / 2
        Box(
            Modifier
                .padding(start = 4.dp + travel + (12.dp - knob) / 2, top = inset)
                .size(knob)
                .background(if (checked) Color.White else t.onSurfaceVariant, CircleShape),
        )
    }
}

// MARK: - 分段控件

/**
 * 分段控件的一段：文字、图标至少有一个；[tooltip] 用于只有图标的段。
 * [contentDescription] 是无障碍名称（默认取 [tooltip] 或 [label]）；只有图标、悬停提示放在整个控件上时
 * （Mac `Picker("显示方式")` 的 `.help`，选项名「单列」等只作无障碍名称）单独给它。
 */
class Segment<T>(
    val value: T,
    val label: String? = null,
    val icon: ImageVector? = null,
    val tooltip: String? = null,
    val contentDescription: String? = tooltip ?: label,
)

/**
 * 分段控件（Mac `Picker(.segmented)`，如任务页的「显示方式」`Features/Tasks/TaskListView.swift:65-69`、快速添加的「类型」）。
 * 外观按 Windows 11（Windows Community Toolkit `Segmented`）：圆角 4 的槽（ControlAltFill + 描边），
 * 选中段为凸起的控件底 + 底部 16×3 的强调色指示条，未选中段悬停有浅色底。高 32，只有图标的段宽 36。
 *
 * [equalWidths]：各段等宽、都取最宽一段的宽度（Mac 分组表单里的 `.segmented`：习惯编辑器的「周期」「记录方式」、专注区的「计时方式」，
 * 高传 24）；外面给了更大的固定宽度时平分它。默认每段按自己的内容宽。
 */
@Composable
fun <T> SegmentedControl(
    segments: List<Segment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 32.dp,
    equalWidths: Boolean = false,
) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(ControlCornerRadius)
    Row(
        modifier
            // 按固有宽度量：带 weight 的各段取「最宽一段 × 段数」，放不下时仍受外面的最大宽度限制。
            .then(if (equalWidths) Modifier.width(IntrinsicSize.Max) else Modifier)
            .alpha(if (enabled) 1f else DisabledAlpha)
            .height(height)
            .clip(shape)
            .background(WinControlColors.altFill(t.isDark), shape)
            .border(1.dp, WinControlColors.stroke(t.isDark), shape)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (segment in segments) {
            SegmentItem(segment, segment.value == selected, enabled, if (equalWidths) Modifier.weight(1f) else null) { onSelect(segment.value) }
        }
    }
}

/** [slot] 非空时是等宽的一格（`Modifier.weight(1f)`，要放在最外层），段填满它；为空时按内容宽。 */
@Composable
private fun <T> SegmentItem(segment: Segment<T>, isSelected: Boolean, enabled: Boolean, slot: Modifier?, onClick: () -> Unit) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(3.dp)
    val background = when {
        isSelected -> if (t.isDark) Color(0x15FFFFFF) else Color.White
        enabled && state.pressed -> WinControlColors.subtlePressed(t.isDark)
        enabled && state.hovered -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    val textColor = if (isSelected) t.onSurface else t.onSurfaceVariant
    val item = @Composable { outer: Modifier ->
        Box(
            outer
                .focusVisual(state.focused, t.onSurface, 3.dp)
                .fillMaxHeight()
                .defaultMinSize(minWidth = 36.dp)
                .clip(shape)
                .background(background, shape)
                .then(if (isSelected) Modifier.border(1.dp, WinControlColors.stroke(t.isDark), shape) else Modifier)
                .hoverable(source, enabled)
                .selectable(isSelected, source, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick)
                .semantics { segment.contentDescription?.let { contentDescription = it } }
                .padding(horizontal = if (segment.label != null) 12.dp else 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                segment.icon?.let { Icon(it, null, Modifier.size(16.dp), textColor) }
                segment.label?.let { Text(it, style = DeadlinerType.body, color = textColor, maxLines = 1) }
            }
            if (isSelected) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 1.dp)
                        .size(16.dp, 3.dp)
                        .background(accent, RoundedCornerShape(1.5.dp)),
                )
            }
        }
    }
    if (segment.tooltip != null) {
        HelpTooltip(segment.tooltip, slot ?: Modifier) { item(if (slot != null) Modifier.fillMaxWidth() else Modifier) }
    } else {
        item(slot ?: Modifier)
    }
}

// MARK: - 文本框

/** 文本框外观：[STANDARD] 为 Windows 11 TextBox；[PLAIN] 无底无框，用在分组表单的行里（Mac `Form` 里的 `TextField`）。 */
enum class TextFieldLook { STANDARD, PLAIN }

/**
 * 文本框（字符串版）。所有文本框都挂 `trackTextInputFocus()`（汇总 A14、A15：菜单快捷键据此把冲突键让给文本框）。
 *
 * 键盘（editor-detail §1.4）：
 * - 单行：Enter（无修饰键）= [onSubmit]；没有 [onSubmit] 时 = 所在弹窗的默认动作（[LocalDefaultAction]），都没有则不处理。
 * - 多行：Enter 换行；Ctrl+Enter = [onSubmit]（在弹窗里由弹窗先处理为主按钮）。
 * - [onPreviewKey] 先于上面的规则拿到按键（如灵感输入框的 Enter / Shift+Enter），返回 true 表示已处理。
 * 输入法组字时的 Enter 归输入法（Windows 验证，B 组）。
 */
@Suppress("DEPRECATION") // 值版 BasicTextField：与 String / TextFieldValue 状态直接绑定，调用处最简单。
@Composable
fun DeadlinerTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    look: TextFieldLook = TextFieldLook.STANDARD,
    textStyle: TextStyle = DeadlinerType.body,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
    onPreviewKey: ((KeyEvent) -> Boolean)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    // 05：密码框传 PasswordVisualTransformation()（Mac `SecureField`）
    visualTransformation: VisualTransformation = VisualTransformation.None,
    // 07：密码框传 `KeyboardOptions(keyboardType = KeyboardType.Password)`
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val holder = rememberFieldHolder(look, textStyle, enabled)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = holder.modifier(modifier, focusRequester, singleLine, onSubmit, onPreviewKey),
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = holder.style,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        cursorBrush = SolidColor(holder.cursor),
        interactionSource = holder.source,
        decorationBox = { inner -> holder.Decoration(value.isEmpty(), placeholder, singleLine, leading, trailing, inner) },
    )
}

/** 文本框（[TextFieldValue] 版，需要控制光标 / 选区时用，如编辑器打开时光标放在标题末尾）。其余同上。 */
@Suppress("DEPRECATION") // 值版 BasicTextField：与 String / TextFieldValue 状态直接绑定，调用处最简单。
@Composable
fun DeadlinerTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    look: TextFieldLook = TextFieldLook.STANDARD,
    textStyle: TextStyle = DeadlinerType.body,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
    onPreviewKey: ((KeyEvent) -> Boolean)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    // 05：密码框传 PasswordVisualTransformation()（Mac `SecureField`）
    visualTransformation: VisualTransformation = VisualTransformation.None,
    // 07：密码框传 `KeyboardOptions(keyboardType = KeyboardType.Password)`
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val holder = rememberFieldHolder(look, textStyle, enabled)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = holder.modifier(modifier, focusRequester, singleLine, onSubmit, onPreviewKey),
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = holder.style,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        cursorBrush = SolidColor(holder.cursor),
        interactionSource = holder.source,
        decorationBox = { inner -> holder.Decoration(value.text.isEmpty(), placeholder, singleLine, leading, trailing, inner) },
    )
}

/** 两个文本框重载共用的外观与按键处理。 */
private class FieldHolder(
    val look: TextFieldLook,
    val style: TextStyle,
    val cursor: Color,
    val source: MutableInteractionSource,
    val enabled: Boolean,
    val defaultAction: (() -> Unit)?,
    val trackModifier: Modifier,
    val focused: Boolean,
    val hovered: Boolean,
) {
    fun modifier(
        outer: Modifier,
        focusRequester: FocusRequester?,
        singleLine: Boolean,
        onSubmit: (() -> Unit)?,
        onPreviewKey: ((KeyEvent) -> Boolean)?,
    ): Modifier = outer
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .then(trackModifier)
        .onPreviewKeyEvent { event -> handleFieldKey(event, singleLine, onSubmit, defaultAction, onPreviewKey) }

    @Composable
    fun Decoration(
        isEmpty: Boolean,
        placeholder: String?,
        singleLine: Boolean,
        leading: (@Composable () -> Unit)?,
        trailing: (@Composable () -> Unit)?,
        inner: @Composable () -> Unit,
    ) {
        val t = LocalPalette.current
        val accent = LocalControlAccent.current
        val placeholderColor = if (look == TextFieldLook.PLAIN) FormColors.of(t.isDark).placeholder else t.onSurfaceVariant
        val body = @Composable { boxModifier: Modifier ->
            Row(boxModifier, verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top) {
                if (leading != null) {
                    leading()
                    Box(Modifier.width(8.dp))
                }
                // 不是左对齐时（设置里的文本行，右对齐）把宽度传给文字和占位：实测不传时，`String` 版的单行文本框文字贴在左边
                // （`TextFieldValue` 版的 NumberStepperRow 传不传都是右对齐）。
                val aligned = style.textAlign != TextAlign.Unspecified && style.textAlign != TextAlign.Start
                Box(
                    Modifier.weight(1f),
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                    propagateMinConstraints = aligned,
                ) {
                    if (isEmpty && placeholder != null) {
                        Text(
                            placeholder,
                            style = style.copy(color = placeholderColor),
                            maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
                if (trailing != null) trailing()
            }
        }
        when (look) {
            TextFieldLook.PLAIN -> body(Modifier.fillMaxWidth())
            TextFieldLook.STANDARD -> {
                val shape = RoundedCornerShape(ControlCornerRadius)
                val fill = when {
                    focused -> WinControlColors.fillInputActive(t.isDark)
                    hovered && enabled -> WinControlColors.fillHover(t.isDark)
                    else -> WinControlColors.fill(t.isDark)
                }
                val bottom = if (focused) accent else WinControlColors.strongStroke(t.isDark)
                val bottomWidth = if (focused) 2.dp else 1.dp
                body(
                    Modifier
                        .alpha(if (enabled) 1f else DisabledAlpha)
                        .heightIn(min = 32.dp)
                        .clip(shape)
                        .background(fill, shape)
                        .drawWithContent {
                            drawContent()
                            val w = bottomWidth.toPx()
                            drawRect(bottom, topLeft = Offset(0f, size.height - w), size = Size(size.width, w))
                        }
                        .border(1.dp, WinControlColors.stroke(t.isDark), shape)
                        .padding(start = 10.dp, end = if (trailing != null) 4.dp else 10.dp, top = if (singleLine) 0.dp else 6.dp, bottom = if (singleLine) 0.dp else 6.dp),
                )
            }
        }
    }
}

@Composable
private fun rememberFieldHolder(look: TextFieldLook, textStyle: TextStyle, enabled: Boolean): FieldHolder {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val textColor = if (look == TextFieldLook.PLAIN) FormColors.of(t.isDark).inputText else t.onSurface
    val style = textStyle.copy(color = if (textStyle.color == Color.Unspecified) textColor else textStyle.color)
    return FieldHolder(
        look = look,
        style = style,
        cursor = textColor,
        source = source,
        enabled = enabled,
        defaultAction = LocalDefaultAction.current,
        trackModifier = Modifier.trackTextInputFocus().hoverable(source, enabled),
        focused = focused,
        hovered = hovered,
    )
}

/** 文本框的 Enter / Ctrl+Enter（见 [DeadlinerTextField]）。只处理按下，不带 Alt / Shift / Win。 */
internal fun handleFieldKey(
    event: KeyEvent,
    singleLine: Boolean,
    onSubmit: (() -> Unit)?,
    defaultAction: (() -> Unit)?,
    onPreviewKey: ((KeyEvent) -> Boolean)?,
): Boolean {
    if (onPreviewKey?.invoke(event) == true) return true
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key != Key.Enter && event.key != Key.NumPadEnter) return false
    if (event.isAltPressed || event.isShiftPressed || event.isMetaPressed) return false
    val action = onSubmit ?: (if (singleLine) defaultAction else null) ?: return false
    if (!singleLine && !event.isCtrlPressed) return false
    action()
    return true
}

/** 文本选中色：强调色 35% 底（Windows 11 的选中是强调色底）。 */
@Composable
fun DeadlinerTextSelection(content: @Composable () -> Unit) {
    val accent = LocalControlAccent.current
    CompositionLocalProvider(
        LocalTextSelectionColors provides TextSelectionColors(handleColor = accent, backgroundColor = accent.copy(alpha = 0.35f)),
        content = content,
    )
}

// MARK: - 搜索框

/**
 * 搜索框（Mac `.searchable`，任务 / 习惯 / 灵感 / 归档页工具栏）：Windows 11 TextBox 外观，前导放大镜、有字时尾部清空按钮。
 * - Ctrl+F：[respondToSearchShortcut] 时随 [LocalSearchFocusRequest] 变化获得焦点（跳过第一次的值，
 *   Mac `SearchFocusOnRequest`，`Features/Tasks/TaskListView.swift:350-363`）；也可以拿 [focusRequester] 自己请求。
 * - 框内 Esc：有字清空，无字失焦（tasks-page §2.1）；其他键照常给文本框。
 * - 单行，挂 `trackTextInputFocus()`（经 [DeadlinerTextField]）。
 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    respondToSearchShortcut: Boolean = true,
) {
    val t = LocalPalette.current
    val focusManager = LocalFocusManager.current
    if (respondToSearchShortcut) {
        val request = LocalSearchFocusRequest.current
        var last by remember { mutableStateOf(request) }
        LaunchedEffect(request) {
            if (request != last) {
                last = request
                runCatching { focusRequester.requestFocus() }
            }
        }
    }
    DeadlinerTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.semantics { contentDescription = placeholder },
        placeholder = placeholder,
        focusRequester = focusRequester,
        onPreviewKey = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                if (value.isNotEmpty()) onValueChange("") else focusManager.clearFocus()
                true
            } else {
                false
            }
        },
        leading = { Icon(Icons.Regular.Search, null, Modifier.size(16.dp), t.onSurfaceVariant) },
        trailing = if (value.isEmpty()) null else {
            { ClearButton { onValueChange("") } }
        },
    )
}

@Composable
private fun ClearButton(onClick: () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    Box(
        Modifier
            .size(24.dp)
            .clip(shape)
            .background(
                when {
                    state.pressed -> WinControlColors.subtlePressed(t.isDark)
                    state.hovered -> WinControlColors.subtleHover(t.isDark)
                    else -> Color.Transparent
                },
                shape,
            )
            .hoverable(source)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("清空") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Regular.Dismiss, null, Modifier.size(12.dp), t.onSurfaceVariant)
    }
}
