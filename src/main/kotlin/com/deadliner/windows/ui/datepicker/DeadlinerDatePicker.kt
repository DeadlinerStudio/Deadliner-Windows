package com.deadliner.windows.ui.datepicker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.app.trackTextInputFocus
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.isPlainEnter
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.FormColors
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.LocalWindowDensity
import com.deadliner.windows.ui.components.SmallButton
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.softShadow
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.CalendarLtr
import io.github.composefluent.icons.regular.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.max

// Deadliner 风格的日期 / 时间选择（Mac `Features/Common/DeadlinerDatePicker.swift`；规格 02 §6、08 §8.8–§8.11、§D）：
// 圆角胶囊字段，点开在下方弹出面板（快捷日期、月历、时间行），改动即时写回。
// Windows：字段可 Tab 聚焦、Enter / 空格打开；面板是 Compose Popup（Flyout 外观，无箭头）。

/** 数字等宽（Mac `.monospacedDigit()`）。 */
private const val TABULAR_NUMBERS = "tnum"

/** 字段与面板文字：callout 12 Medium、等宽数字。 */
@Composable
private fun calloutMedium(): TextStyle = DeadlinerType.callout.weight(FontWeight.Medium).copy(fontFeatureSettings = TABULAR_NUMBERS)

/**
 * 胶囊（字段、面板小胶囊）里的文字：[calloutMedium] + 固定行高 [DeadlinerType.calloutLineHeight]。Compose 按回退字体排行框，
 * 「未设置」「明天 23:59」「下周一」这类含中文的文字在 26 高的胶囊里居中后会比 Mac 高约 0.5pt，纯数字不受影响
 * （参考图 datepicker-panel / editor 实测）。时间框是文本框，行高另算，不用这个。
 */
@Composable
private fun capsuleText(): TextStyle = calloutMedium().withLineHeight(DeadlinerType.calloutLineHeight)

/**
 * 日期 / 时间选择字段（Mac `DeadlinerDatePicker`，DeadlinerDatePicker.swift:163-217）。
 *
 * - 外观：胶囊，高 26、左右 10，图标（[DatePickerMode.TIME] 为时钟，否则日历；caption、`t.primary`）+ 文字，间距 6；
 *   文字 callout Medium 等宽数字，有值 `t.onSurface`、无值「未设置」`t.onSurfaceVariant`；
 *   底为 `t.primary` × 0.09（深色 0.18），面板打开时 × 0.18（深色 0.30）。
 * - 交互：点按 / Enter / 空格切换面板；面板在字段下方（放不下时在上方），水平居中对齐字段。
 *
 * @param allowsNone 可选值（Mac 的 `Binding<Date?>` 版）：面板里多一个「不设时间」。必填值传 false，并且 [selection] 不为 null。
 * @param defaultValue 没有值时点日期 / 常用时间所用的基准（任务编辑器：开始 = 下一个整点，截止 = 明天 23:59）；
 *   为 null 时可选值用「现在」、必填值用打开时的当前值（Mac 两个 init 的默认值）。
 */
@Composable
fun DeadlinerDatePicker(
    selection: ZonedDateTime?,
    onSelectionChange: (ZonedDateTime?) -> Unit,
    modifier: Modifier = Modifier,
    mode: DatePickerMode = DatePickerMode.DATE_AND_TIME,
    bounds: DatePickerBounds = DatePickerBounds.UNBOUNDED,
    allowsNone: Boolean = true,
    enabled: Boolean = true,
    zone: ZoneId = ZoneId.systemDefault(),
    defaultValue: (() -> ZonedDateTime)? = null,
) {
    val clock = LocalClock.current
    var open by remember { mutableStateOf(false) }
    var dismissedAt by remember { mutableLongStateOf(0L) }
    val now = rememberMinuteTick().withZoneSameInstant(zone)
    val text = selection?.let { DeadlinerDateMath.label(it.withZoneSameInstant(zone), mode, now) } ?: tr("未设置")
    Box(modifier) {
        DatePickerField(
            text = text,
            isSet = selection != null,
            icon = if (mode == DatePickerMode.TIME) Icons.Regular.Clock else Icons.Regular.CalendarLtr,
            open = open,
            enabled = enabled,
            onClick = {
                // 点外部关闭面板的那次按下若落在字段上，不要立刻重新打开（同 MenuButton）。
                if (open) open = false else if (System.currentTimeMillis() - dismissedAt > 300) open = true
            },
        )
        if (open && enabled) {
            val current = selection?.withZoneSameInstant(zone)
            val fallback: () -> ZonedDateTime = remember(defaultValue, allowsNone) {
                val required = current
                defaultValue ?: if (!allowsNone && required != null) ({ required }) else ({ ZonedDateTime.now(clock).withZoneSameInstant(zone) })
            }
            val panelNow = remember { ZonedDateTime.now(clock).withZoneSameInstant(zone) }
            val state = rememberDatePickerPanelState(current, mode, bounds, fallback)
            val close = {
                open = false
                dismissedAt = System.currentTimeMillis()
            }
            DatePickerPopup(
                onDismissRequest = {
                    // 点外部关闭 = 时间框失焦：先提交时间框（editor-detail §6.2）。
                    state.commitTime()
                    close()
                },
            ) {
                DeadlinerDatePickerPanel(
                    selection = current,
                    onSelectionChange = onSelectionChange,
                    mode = mode,
                    bounds = bounds,
                    allowsNone = allowsNone,
                    defaultValue = fallback,
                    now = panelNow,
                    onClose = close,
                    state = state,
                    requestInitialFocus = true,
                )
            }
        }
    }
}

/** 字段本体（胶囊按钮）。 */
@Composable
private fun DatePickerField(
    text: String,
    isSet: Boolean,
    icon: ImageVector,
    open: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val alpha = when {
        open -> if (t.isDark) Tokens.ComponentAlphas.datePickerFieldOpenDark else Tokens.ComponentAlphas.datePickerFieldOpenLight
        else -> if (t.isDark) Tokens.ComponentAlphas.datePickerFieldClosedDark else Tokens.ComponentAlphas.datePickerFieldClosedLight
    }
    val spec = Tokens.Spacing.DeadlinerDatePicker
    Row(
        Modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(focused, t.onSurface, (spec.height / 2).dp)
            .height(spec.height.dp)
            .clip(CircleShape)
            .background(t.primary.copy(alpha = alpha), CircleShape)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClickLabel = tr("选择日期"), onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = spec.paddingHorizontal.dp),
        horizontalArrangement = Arrangement.spacedBy(spec.iconTextSpacing.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolIcon(icon, 10f, t.primary)
        Text(
            text,
            style = capsuleText(),
            color = if (isSet) t.onSurface else t.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 面板的弹出层（Windows Flyout 外观：`t.pageBg` 底、圆角 8、1 宽分隔线色描边、阴影，无箭头；editor-detail §6.2）。
 * 点外部 [onDismissRequest]；Esc 由面板自己处理。不随「显示大小」缩放（与菜单、悬停提示一样用窗口 Density）。
 */
@Composable
private fun DatePickerPopup(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val t = LocalPalette.current
    val density = LocalWindowDensity.current ?: LocalDensity.current
    val provider = remember(density) { DatePickerPositionProvider(density) }
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true, dismissOnBackPress = false, dismissOnClickOutside = true),
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .softShadow(shape, Color.Black.copy(alpha = if (t.isDark) 0.26f else 0.14f), 16.dp, y = 8.dp)
                    .clip(shape)
                    .background(t.pageBg, shape)
                    .border(1.dp, t.semantic.separatorColor, shape),
            ) {
                content()
            }
        }
    }
}

/** 面板位置：优先放字段下方、水平以字段中心对齐、间距 6；下方放不下放上方；再放不下贴窗口边（editor-detail §6.2）。 */
private class DatePickerPositionProvider(density: Density) : PopupPositionProvider {
    private val gap = with(density) { 6.dp.roundToPx() }
    private val margin = with(density) { 8.dp.roundToPx() }

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val x = (anchorBounds.center.x - w / 2).coerceIn(margin, max(margin, windowSize.width - w - margin))
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - h
        val y = when {
            below + h <= windowSize.height - margin -> below
            above >= margin -> above
            else -> max(margin, windowSize.height - h - margin)
        }
        return IntOffset(x, y)
    }
}

// MARK: - 面板

/**
 * 面板的界面状态：显示的月份、时间框文字。字段打开面板时新建一份（关闭即丢弃）。
 * [commitTime] 供「点外部关闭」时先提交时间框。
 */
@Stable
class DatePickerPanelState internal constructor(initialMonth: YearMonth, initialTimeText: String) {
    /** 月历显示的月份。 */
    var month by mutableStateOf(initialMonth)

    /** 时间框里的文字。 */
    var timeText by mutableStateOf(initialTimeText)

    internal var timeFocused by mutableStateOf(false)

    /** 面板已关闭（Esc / 完成之后时间框随面板一起失焦，不再提交）。 */
    internal var closed = false

    internal var commit: () -> Unit = {}

    /** 把时间框的文字写回（无法解析时恢复为当前值）。 */
    fun commitTime() = commit()
}

/**
 * 打开时的面板状态（DeadlinerDatePicker.swift:242-244）：月份 = 当前值所在月，没有值时为「默认值（钳到范围内）」所在月；
 * 时间框 = 当前值的 `HH:mm`，没有值时为空。
 */
@Composable
fun rememberDatePickerPanelState(
    selection: ZonedDateTime?,
    mode: DatePickerMode,
    bounds: DatePickerBounds,
    defaultValue: () -> ZonedDateTime,
): DatePickerPanelState = remember {
    val shown = selection ?: DeadlinerDateMath.clamp(defaultValue(), bounds, mode)
    DatePickerPanelState(YearMonth.from(shown), selection?.let(DeadlinerDateMath::timeString) ?: "")
}

/**
 * 选择面板（Mac `DeadlinerDatePickerPanel`，DeadlinerDatePicker.swift:220-342；08 §8.9）：宽 332、内边距 14、竖排间距 12。
 * 1. 快捷行（有日期或可清空时）：今天 / 明天 / 本周末 / 下周一（范围外禁用），可清空时再加「不设时间」（清空并关闭）；
 * 2. 月历（有日期时）；3. 时间行（有时间时）：9:00 / 12:00 / 18:00 / 23:59 + 时间框；4. 底行：当前值文字 +「完成」。
 *
 * 改动即时经 [onSelectionChange] 写回。键盘：Enter（焦点不在按钮上）= 提交时间框并关闭；Esc = 直接关闭（不提交时间框，
 * 已写回的改动保留）。两键都在面板里消费，不传给外层弹窗。
 *
 * 快捷行照 Mac 是一行、不压缩的胶囊（DeadlinerDatePicker.swift:250-261）。一行放得下时（中文）与 Mac 完全相同；放不下时（英文在离屏替身字体下要 409，
 * 内容宽只有 304）照搬会像 Mac 英文参考图那样把整块内容推出面板、两端被裁掉，所以只在这时把放不下的胶囊挪到下一行。
 * 有意保留这种换行。
 *
 * @param now 打开面板的时刻：今天的描边、快捷日期、底行文字都以它为准。
 * @param requestInitialFocus 打开时把焦点放在面板本身（弹出层用；离屏截图不需要）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeadlinerDatePickerPanel(
    selection: ZonedDateTime?,
    onSelectionChange: (ZonedDateTime?) -> Unit,
    mode: DatePickerMode,
    bounds: DatePickerBounds,
    allowsNone: Boolean,
    defaultValue: () -> ZonedDateTime,
    now: ZonedDateTime,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    state: DatePickerPanelState = rememberDatePickerPanelState(selection, mode, bounds, defaultValue),
    requestInitialFocus: Boolean = false,
) {
    val t = LocalPalette.current
    val zone = now.zone
    val currentSelection by rememberUpdatedState(selection?.withZoneSameInstant(zone))
    val change by rememberUpdatedState(onSelectionChange)
    val fallback by rememberUpdatedState(defaultValue)
    val close by rememberUpdatedState(onClose)
    val spec = Tokens.Spacing.DeadlinerDatePickerPanel
    val contentWidth = (spec.width - spec.padding * 2).dp

    fun closePanel() {
        state.closed = true
        close()
    }

    fun setTime(hour: Int, minute: Int) {
        val base = currentSelection ?: fallback().withZoneSameInstant(zone)
        val updated = DeadlinerDateMath.clamp(DeadlinerDateMath.setTime(hour, minute, base.toLocalDate(), zone), bounds, mode)
        change(updated)
        state.timeText = DeadlinerDateMath.timeString(updated)
    }

    fun commitTime() {
        if (!mode.hasTime || state.closed) return
        val parsed = DeadlinerDateMath.parseTime(state.timeText)
        if (parsed != null) setTime(parsed.first, parsed.second) else state.timeText = currentSelection?.let(DeadlinerDateMath::timeString) ?: ""
    }

    fun pick(day: LocalDate) {
        val base = currentSelection ?: fallback().withZoneSameInstant(zone)
        change(DeadlinerDateMath.clamp(DeadlinerDateMath.combine(day, base, zone), bounds, mode))
        state.month = YearMonth.from(day)
        if (mode == DatePickerMode.DATE) closePanel()
    }

    SideEffect { state.commit = ::commitTime }
    // 值从别处改变、时间框没有焦点时跟着更新（DeadlinerDatePicker.swift:284）。
    LaunchedEffect(selection) {
        if (!state.timeFocused) state.timeText = currentSelection?.let(DeadlinerDateMath::timeString) ?: ""
    }

    val focus = remember { FocusRequester() }
    if (requestInitialFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Box(
        modifier
            .width(spec.width.dp)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    closePanel()
                    true
                } else {
                    false
                }
            }
            .onKeyEvent { event ->
                if (event.isPlainEnter()) {
                    commitTime()
                    closePanel()
                    true
                } else {
                    false
                }
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        Column(
            // 弹出层不能超出窗口（Mac 的 popover 可以）：窗口比面板矮时（小屏高缩放）仍可滚到时间框和「完成」。面板放得下时没有任何效果。
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(spec.padding.dp),
            verticalArrangement = Arrangement.spacedBy(spec.spacing.dp),
        ) {
            val sel = currentSelection
            if (mode.hasDate || allowsNone) {
                // FlowRow 在一行放得下时就是 Mac 的 HStack(spacing: 6)；只有放不下才换行（见上面的说明）。
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spec.chipRowSpacing.dp),
                    verticalArrangement = Arrangement.spacedBy(spec.chipRowSpacing.dp),
                ) {
                    if (mode.hasDate) {
                        for (quick in DeadlinerDateMath.QuickDay.entries) {
                            val day = DeadlinerDateMath.day(quick, now.toLocalDate())
                            PickerChip(
                                title = quick.title,
                                selected = sel?.toLocalDate() == day,
                                enabled = DeadlinerDateMath.isSelectable(day, bounds, zone),
                            ) { pick(day) }
                        }
                    }
                    if (allowsNone) {
                        PickerChip(title = tr("不设时间"), selected = false, tint = t.onSurfaceVariant) {
                            change(null)
                            closePanel()
                        }
                    }
                }
            }
            if (mode.hasDate) {
                DeadlinerMonthGrid(
                    month = state.month,
                    today = now.toLocalDate(),
                    zone = zone,
                    bounds = bounds,
                    isEndpoint = { sel?.toLocalDate() == it },
                    onPage = { state.month = state.month.plusMonths(it.toLong()) },
                    onPick = ::pick,
                    modifier = Modifier.width(contentWidth),
                )
            }
            if (mode.hasTime) {
                Row(
                    Modifier.width(contentWidth),
                    horizontalArrangement = Arrangement.spacedBy(spec.chipRowSpacing.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for ((hour, minute) in DeadlinerDateMath.commonTimes) {
                        PickerChip(
                            title = DeadlinerDateMath.commonTimeTitle(hour, minute),
                            selected = sel != null && sel.hour == hour && sel.minute == minute,
                        ) { setTime(hour, minute) }
                    }
                    Spacer(Modifier.weight(1f).widthIn(min = spec.timeRowSpacerMin.dp))
                    TimeField(
                        state = state,
                        onCommit = ::commitTime,
                        onSubmit = {
                            commitTime()
                            closePanel()
                        },
                    )
                }
            }
            Row(Modifier.width(contentWidth), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    sel?.let { DeadlinerDateMath.label(it, mode, now) } ?: tr("未设置"),
                    style = DeadlinerType.callout.copy(fontFeatureSettings = TABULAR_NUMBERS).withLineHeight(DeadlinerType.calloutLineHeight),
                    color = t.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                DoneButton {
                    commitTime()
                    closePanel()
                }
            }
        }
    }
}

/**
 * 时间框（DeadlinerDatePicker.swift:297-307）：52×26、无边框、居中、callout Medium 等宽数字，底 `t.fieldBg` 圆角 7，
 * 聚焦时 1.5 宽 `t.primary` 描边（[strokeOverlay]，骑在边框上，同 Mac :304）；占位「时:分」。失焦时提交，Enter 提交并关闭面板。
 */
@Composable
private fun TimeField(state: DatePickerPanelState, onCommit: () -> Unit, onSubmit: () -> Unit) {
    val t = LocalPalette.current
    val spec = Tokens.Spacing.DeadlinerDatePickerPanel
    val shape = RoundedCornerShape(7.dp)
    // 文字色同 AppKit 文本框（表单输入色），比 `t.onSurface` 深。
    val style = calloutMedium().copy(color = FormColors.of(t.isDark).inputText, textAlign = TextAlign.Center)
    var wasFocused by remember { mutableStateOf(false) }
    val label = tr("时间，时:分")
    BasicTextField(
        value = state.timeText,
        onValueChange = { state.timeText = it },
        modifier = Modifier
            .size(spec.timeFieldWidth.dp, spec.timeFieldHeight.dp)
            .then(if (state.timeFocused) Modifier.strokeOverlay(1.5.dp, t.primary, 7.dp) else Modifier)
            .background(t.fieldBg, shape)
            .trackTextInputFocus()
            .onFocusChanged {
                state.timeFocused = it.isFocused
                if (wasFocused && !it.isFocused) onCommit()
                wasFocused = it.isFocused
            }
            .onPreviewKeyEvent { event ->
                if (event.isPlainEnter()) {
                    onSubmit()
                    true
                } else {
                    false
                }
            }
            .semantics { contentDescription = label },
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(t.onSurface),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                if (state.timeText.isEmpty()) {
                    Text(tr("时:分"), style = style.copy(color = t.onSurfaceVariant), maxLines = 1, softWrap = false)
                }
                inner()
            }
        },
    )
}

/**
 * 「完成」（Mac 默认按钮 + `.controlSize(.small)`）：[SmallButton] 的强调色样式，高 20、左右 10、11 号字；按 Windows 默认按钮
 * 用强调色填充白字（参考图里是灰色，是离屏窗口非激活时的画法，editor-detail §10 / R4）。
 */
@Composable
private fun DoneButton(onClick: () -> Unit) = SmallButton(tr("完成"), onClick, prominent = true)

// MARK: - 月历

/**
 * 月历（Mac `DeadlinerMonthGrid`，DeadlinerDatePicker.swift:345-430；08 §8.10）：周一开头，固定 6 行 × 7 列，
 * 竖排间距 6、格间距 4；日期格高 30、圆角 7。选中（端点）填 `t.primary` 白字 SemiBold；范围内（日期范围用）
 * `t.primary` × 0.16（深色 0.30）；其他 `t.primary` × 0.04；今天且未选中描边 1.5 `t.primary`（[strokeOverlay]，骑在格子边上、
 * 外沿 42×32，同 Mac :398）、字 `t.primary` SemiBold；
 * 不可选的禁用、不透明度 0.35。日期范围（08 §8.13）复用时用 [isInRange] / [showsPrevious] / [showsNext]。
 */
@Composable
fun DeadlinerMonthGrid(
    month: YearMonth,
    today: LocalDate,
    zone: ZoneId,
    isEndpoint: (LocalDate) -> Boolean,
    onPage: (Int) -> Unit,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    bounds: DatePickerBounds = DatePickerBounds.UNBOUNDED,
    isInRange: (LocalDate) -> Boolean = { false },
    showsPrevious: Boolean = true,
    showsNext: Boolean = true,
) {
    val t = LocalPalette.current
    val spec = Tokens.Spacing.DeadlinerMonthGrid
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spec.verticalSpacing.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PageButton(-1, tr("上个月"), showsPrevious, showsPrevious && DeadlinerDateMath.canPage(month, -1, bounds, zone), onPage)
            Spacer(Modifier.weight(1f))
            Text(
                DeadlinerDateMath.monthTitle(month),
                style = DeadlinerType.headline.copy(fontFeatureSettings = TABULAR_NUMBERS),
                color = t.onSurface,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            PageButton(1, tr("下个月"), showsNext, showsNext && DeadlinerDateMath.canPage(month, 1, bounds, zone), onPage)
        }
        // 星期表头：caption、次要色、各列等宽（行高同 Mac 的 13）。
        Row(Modifier.fillMaxWidth().height(13.dp), horizontalArrangement = Arrangement.spacedBy(spec.columnSpacing.dp)) {
            for (symbol in DeadlinerDateMath.weekdayHeaders()) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(symbol, style = DeadlinerType.caption, color = t.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
            }
        }
        for (week in DeadlinerDateMath.monthGrid(month)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spec.columnSpacing.dp)) {
                for (day in week) {
                    if (day == null) {
                        Spacer(Modifier.weight(1f).height(spec.cellHeight.dp))
                    } else {
                        DayCell(
                            day = day,
                            selected = isEndpoint(day),
                            inRange = isInRange(day),
                            isToday = day == today,
                            enabled = DeadlinerDateMath.isSelectable(day, bounds, zone),
                            label = DeadlinerDateMath.label(day.atStartOfDay(zone), DatePickerMode.DATE, today.atStartOfDay(zone)),
                            onClick = { onPick(day) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: LocalDate,
    selected: Boolean,
    inRange: Boolean,
    isToday: Boolean,
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val t = LocalPalette.current
    val a = Tokens.ComponentAlphas
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(7.dp)
    val fill = when {
        selected -> t.primary
        inRange -> t.primary.copy(alpha = if (t.isDark) a.monthGridCellInRangeDark else a.monthGridCellInRangeLight)
        else -> t.primary.copy(alpha = a.monthGridCellOther)
    }
    Box(
        modifier
            .alpha(if (enabled) 1f else a.monthGridCellDisabledOpacity)
            .focusVisual(focused, t.onSurface, 7.dp)
            .height(Tokens.Spacing.DeadlinerMonthGrid.cellHeight.dp)
            .then(if (isToday && !selected) Modifier.strokeOverlay(a.monthGridCellTodayStrokeWidth.dp, t.primary, 7.dp) else Modifier)
            .clip(shape)
            .background(fill, shape)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            day.dayOfMonth.toString(),
            style = DeadlinerType.callout.copy(
                fontFeatureSettings = TABULAR_NUMBERS,
                fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = when {
                selected -> Color.White
                isToday -> t.primary
                else -> t.onSurface
            },
            maxLines = 1,
        )
    }
}

/** 翻页按钮：直径 26 的圆，`t.primary` 箭头（caption Bold），底 `t.primary` × 0.09（深色 0.18）；隐藏时不透明度 0 且禁用。 */
@Composable
private fun PageButton(offset: Int, help: String, visible: Boolean, enabled: Boolean, onPage: (Int) -> Unit) {
    val t = LocalPalette.current
    val a = Tokens.ComponentAlphas
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val size = Tokens.Spacing.DeadlinerMonthGrid.pageButtonSize.dp
    val button = @Composable {
        Box(
            Modifier
                .alpha(if (!visible) 0f else if (enabled) 1f else DisabledAlpha)
                .focusVisual(focused, t.onSurface, size / 2)
                .size(size)
                .clip(CircleShape)
                .background(t.primary.copy(alpha = if (t.isDark) a.monthGridPageButtonDark else a.monthGridPageButtonLight), CircleShape)
                .hoverable(source, enabled)
                .clickable(source, indication = null, enabled = enabled, role = Role.Button) { onPage(offset) }
                .semantics { contentDescription = help },
            contentAlignment = Alignment.Center,
        ) {
            BoldChevron(pointsLeft = offset < 0, color = t.primary)
        }
    }
    if (visible) HelpTooltip(help) { button() } else button()
}

/**
 * 粗箭头（SF `chevron.left/right` caption Bold 的替身：Fluent 的 Chevron 即使 Filled 也只有约 1pt 粗，参考图约 2pt）：
 * 6×9、线宽 1.7、圆头圆角。
 */
@Composable
private fun BoldChevron(pointsLeft: Boolean, color: Color) {
    Canvas(Modifier.size(6.dp, 9.dp)) {
        val stroke = 1.7.dp.toPx()
        val half = stroke / 2
        val tipX = if (pointsLeft) half else size.width - half
        val tailX = if (pointsLeft) size.width - half else half
        val path = Path().apply {
            moveTo(tailX, half)
            lineTo(tipX, size.height / 2)
            lineTo(tailX, size.height - half)
        }
        drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * 骑在边框上的描边（SwiftUI `.overlay(RoundedRectangle(cornerRadius:).stroke(lineWidth:))`：以轮廓为中线，一半画在外面）。
 * `Modifier.border` 把描边整个收在里面，会比 Mac 小一圈；要放在 `clip` 之前，外面那一半才不会被裁掉。
 */
private fun Modifier.strokeOverlay(width: Dp, color: Color, cornerRadius: Dp): Modifier = drawWithContent {
    drawContent()
    val radius = cornerRadius.toPx()
    drawRoundRect(color, cornerRadius = CornerRadius(radius, radius), style = Stroke(width.toPx()))
}

// MARK: - 小胶囊

/**
 * 面板里的小胶囊（Mac `PickerChip`，DeadlinerDatePicker.swift:433-457；08 §8.11）：callout Medium、等宽数字、单行不压缩；
 * 高 26、左右 9、胶囊形；颜色 [tint]（默认 `t.primary`）；选中填充 tint 白字，未选中 tint × 0.12（深色 0.22）底、tint 字。
 */
@Composable
fun PickerChip(
    title: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val t = LocalPalette.current
    val color = tint ?: t.primary
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val spec = Tokens.Spacing.PickerChip
    val unselected = if (t.isDark) Tokens.ComponentAlphas.pickerChipUnselectedDark else Tokens.ComponentAlphas.pickerChipUnselectedLight
    Box(
        modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .focusVisual(focused, t.onSurface, (spec.height / 2).dp)
            .height(spec.height.dp)
            .clip(CircleShape)
            .background(if (selected) color else color.copy(alpha = color.alpha * unselected), CircleShape)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = spec.paddingHorizontal.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = capsuleText(), color = if (selected) Color.White else color, maxLines = 1, softWrap = false)
    }
}
