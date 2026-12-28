package com.deadliner.windows.ui.focus

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.BringToFrontOn
import com.deadliner.windows.app.CommandShortcuts
import com.deadliner.windows.app.TextInputFocus
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.WindowsNative
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.FocusTimerSnapshotState
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.FocusTimerTexts
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.brief.DailyBriefFlash
import com.deadliner.windows.ui.brief.DailyBriefPresentation
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.BOX_FACTOR
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.DropdownAnchor
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.components.FormPushButton
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.components.SpinButtons
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.rememberControlState
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkStarburst
import io.github.composefluent.icons.filled.Pin
import io.github.composefluent.icons.regular.Checkmark
import io.github.composefluent.icons.regular.LeafOne
import io.github.composefluent.icons.regular.Pin
import io.github.composefluent.icons.regular.TaskListLtr
import io.github.composefluent.icons.regular.Timer
import io.github.composefluent.icons.regular.Warning
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.beans.PropertyChangeListener

/** 计时窗内容区的固定尺寸（Mac `.frame(width: 320, height: 380)`，FocusTimerViews.swift:131；不随「显示大小」缩放）。 */
val FocusTimerWindowSize = DpSize(320.dp, 380.dp)

/** 计时窗的位置：放在应用级，关掉再打开还在原处；第一次在屏幕右上角（Mac `.defaultPosition(.topTrailing)`，DeadlinerApp.swift:73）。 */
@Composable
fun rememberFocusTimerWindowState(): WindowState =
    remember { WindowState(size = DpSize.Unspecified, position = WindowPosition(Alignment.TopEnd)) }

/**
 * 专注计时窗（Mac `Window("专注", id: "focus-timer")`，DeadlinerApp.swift:64-73、FocusTimerViews.swift:104-141）：`model.focusWindowOpen`
 * 时由 `Main.kt` 挂在应用级，按设置置顶；关闭窗口不会结束计时，也不清掉结果。
 *
 * 按键：Space 暂停 / 继续、Esc 关闭结果（[FocusTimerKeys]），其余交给 [CommandShortcuts]（A17）。进程内提醒到点时响一声、闪任务栏（[FocusAlarmSignal]）。
 */
@Composable
fun FocusTimerWindow(model: AppModel, prefs: AppearancePrefs, state: WindowState) {
    val revision by model.settings.revision.collectAsState()
    val pinned = remember(revision) { FocusSettings.pinned(model.settings) }
    val sheets = remember { SheetHostState() }
    val keys = remember(model) { FocusTimerKeys.of(model) }
    Window(
        onCloseRequest = model::closeFocusTimerWindow,
        state = state,
        title = tr("专注"),
        resizable = false,
        alwaysOnTop = pinned,
        // 窗口里没有控件有焦点时，按键不经过内容区，到这里处理（Compose 先派给焦点所在的控件、弹出菜单或对话框）。
        onKeyEvent = { !sheets.isModalOpen && (keys.handle(it, blocked = false) || CommandShortcuts.handle(it, model, model::closeFocusTimerWindow)) },
    ) {
        BringToFrontOn(model.focusWindowActivation, keepOnTop = pinned)
        FocusAlarmEffect(model)
        DeadlinerTheme(prefs) {
            ModalLayer(sheets) {
                FocusTimerWindowContent(model, Modifier.size(FocusTimerWindowSize), keys)
            }
        }
    }
}

// MARK: - 按键

/**
 * 计时窗的 Space 与 Esc（FocusTimerViews.swift:184-186、286；汇总 B6）：
 * - Space（不带修饰键）：计时中能继续就继续，否则能暂停就暂停。**总是吞掉**（按下和松开都吞），不让有焦点的按钮同时被触发；
 *   忙碌或两者都不能时只吞掉。按住不放只算一次。焦点在文本框、没有在计时时不处理。
 * - Esc：显示结果时等于「关闭」；计时中、空状态不处理（照 Mac）。
 *
 * 在两处调用同一个实例：内容区的 `onPreviewKeyEvent`（先于有焦点的按钮；菜单、对话框有自己的焦点，收不到），以及窗口的 `onKeyEvent`
 * （没有控件有焦点时）。后者要传 [handle] 的 `blocked`。只在 EDT 上用。
 */
internal class FocusTimerKeys(
    private val state: () -> FocusTimerSnapshotState,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onCloseResult: () -> Unit,
) {
    private var spaceHeld = false

    /** [blocked]：有对话框开着。返回 true 表示已处理。 */
    fun handle(event: KeyEvent, blocked: Boolean = false): Boolean = when (event.key) {
        Key.Spacebar -> handleSpace(event, blocked)
        Key.Escape -> handleEscape(event, blocked)
        else -> false
    }

    private fun handleSpace(event: KeyEvent, blocked: Boolean): Boolean {
        if (event.type == KeyEventType.KeyUp) return spaceHeld.also { spaceHeld = false }
        if (event.type != KeyEventType.KeyDown) return false
        if (spaceHeld) return true // 按住不放的自动重复
        if (blocked || event.hasModifier() || TextInputFocus.isActive) return false
        val snapshot = state()
        val running = snapshot.running ?: return false
        spaceHeld = true
        if (!snapshot.isBusy) {
            if (running.canResume) onResume() else if (running.canPause) onPause()
        }
        return true
    }

    private fun handleEscape(event: KeyEvent, blocked: Boolean): Boolean {
        if (event.type != KeyEventType.KeyDown || blocked || event.hasModifier()) return false
        val snapshot = state()
        if (snapshot.running != null || snapshot.result == null) return false
        onCloseResult()
        return true
    }

    /** 窗口失去焦点：按住的 Space 在别处松开，这里收不到。 */
    fun reset() {
        spaceHeld = false
    }

    private fun KeyEvent.hasModifier() = isCtrlPressed || isAltPressed || isShiftPressed || isMetaPressed

    companion object {
        fun of(model: AppModel) = FocusTimerKeys(
            state = { model.focusTimer.state.value },
            onPause = model.focusTimer::pause,
            onResume = model.focusTimer::resume,
            onCloseResult = model::closeFocusResult,
        )
    }
}

// MARK: - 到点提醒（进程内）

/**
 * 进程内提醒到点（`AppModel.pendingFocusAlarm`，Toast 不可用时）：先 [acknowledge]，等窗口显示出来（最多 [SHOW_WAIT_MILLIS]）响一声；
 * [FOCUS_CHECK_MILLIS] 后本应用仍不在前台就开始闪任务栏按钮，用户切回来时停（[DailyBriefFlash]）。
 */
internal class FocusAlarmSignal(
    private val isShowing: () -> Boolean,
    private val appIsActive: () -> Boolean,
    private val beep: () -> Unit,
    private val flash: DailyBriefFlash,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    suspend fun ring(acknowledge: () -> Unit) {
        acknowledge()
        var waited = 0L
        while (!isShowing() && waited < SHOW_WAIT_MILLIS) {
            wait(POLL_MILLIS)
            waited += POLL_MILLIS
        }
        beep()
        wait(FOCUS_CHECK_MILLIS)
        if (!appIsActive()) flash.begin()
    }

    /** 本应用的某个窗口到了前台。 */
    fun appActivated() = flash.appActivated()

    companion object {
        const val SHOW_WAIT_MILLIS = 2_000L
        const val FOCUS_CHECK_MILLIS = DailyBriefPresentation.FOCUS_CHECK_MILLIS
        private const val POLL_MILLIS = 16L
    }
}

@Composable
private fun FrameWindowScope.FocusAlarmEffect(model: AppModel) {
    val frame = window
    val signal = remember(frame) {
        FocusAlarmSignal(
            isShowing = frame::isShowing,
            appIsActive = DailyBriefPresentation::appIsActive,
            beep = { Toolkit.getDefaultToolkit().beep() },
            flash = DailyBriefFlash(start = { WindowsNative.flashUntilForeground(frame) }, stop = { WindowsNative.stopFlashing(frame) }),
        )
    }
    LaunchedEffect(model, signal) {
        snapshotFlow { model.pendingFocusAlarm }.filterNotNull().collect { signal.ring(model::acknowledgeFocusAlarm) }
    }
    DisposableEffect(signal) {
        val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val listener = PropertyChangeListener { if (it.newValue != null) signal.appActivated() }
        focusManager.addPropertyChangeListener(ACTIVE_WINDOW_PROPERTY, listener)
        onDispose { focusManager.removePropertyChangeListener(ACTIVE_WINDOW_PROPERTY, listener) }
    }
}

/** `KeyboardFocusManager.getActiveWindow()` 的属性名。 */
private const val ACTIVE_WINDOW_PROPERTY = "activeWindow"

// MARK: - 内容

/**
 * 计时窗的内容：计时中 [FocusRunningView]、刚结束 [FocusResultView]、否则 [FocusIdleView]（FocusTimerViews.swift:112-131；Core 还没读完时也是空状态），
 * 内边距 20，右上角是置顶开关（Mac 在工具栏里，Windows 的标题栏放不进按钮）。
 */
@Composable
fun FocusTimerWindowContent(model: AppModel, modifier: Modifier = Modifier) =
    FocusTimerWindowContent(model, modifier, remember(model) { FocusTimerKeys.of(model) })

@Composable
internal fun FocusTimerWindowContent(model: AppModel, modifier: Modifier, keys: FocusTimerKeys) {
    val t = LocalPalette.current
    val timer = model.focusTimer
    val state by timer.state.collectAsState()
    val revision by model.settings.revision.collectAsState()
    val pinned = remember(revision) { FocusSettings.pinned(model.settings) }
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(keys, windowInfo) { snapshotFlow { windowInfo.isWindowFocused }.collect { if (!it) keys.reset() } }
    Box(modifier.background(t.pageBg).onPreviewKeyEvent { keys.handle(it) }) {
        val inner = Modifier.fillMaxSize().padding(20.dp)
        val running = state.running
        val result = state.result
        when {
            running != null -> FocusRunningView(
                running = running,
                modifier = inner,
                warning = state.warning,
                errorMessage = state.errorMessage,
                isBusy = state.isBusy,
                onPause = timer::pause,
                onResume = timer::resume,
                onFinish = timer::finish,
                onFinishAndComplete = timer::finishAndCompleteTask,
                onFinishAndRecord = timer::finishAndRecordHabit,
                onDiscard = timer::discard,
            )

            result != null -> FocusResultView(
                result = result,
                modifier = inner,
                errorMessage = state.errorMessage,
                isBusy = state.isBusy,
                onCompleteTask = timer::completeSavedTask,
                onClose = model::closeFocusResult,
            )

            else -> FocusIdleView(state.todaySeconds, inner)
        }
        FocusPinButton(pinned, { FocusSettings.setPinned(model.settings, it) }, Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

/** 置顶开关（FocusTimerViews.swift:133-138）：`pin.fill` / `pin`，提示是点了会发生什么，无障碍名称固定为「置顶」。 */
@Composable
internal fun FocusPinButton(pinned: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        CommandBarButton(
            icon = if (pinned) Icons.Filled.Pin else Icons.Regular.Pin,
            tooltip = if (pinned) tr("取消置顶") else tr("置顶计时窗"),
            onClick = { onChange(!pinned) },
            toggled = pinned,
            height = 28.dp,
            minWidth = 28.dp,
            contentDescription = tr("置顶"),
        )
    }
}

/**
 * 竖直居中的一列。内容比可用高度高时上下各超出一半（SwiftUI `VStack` 的做法：习惯 + 两行标题 + 警告时会用到窗口的内边距）；
 * Compose 的 `Column` 不这样写会把最后几行压没。
 */
@Composable
private fun CenteredColumn(modifier: Modifier, spacing: Int, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier) {
        Column(
            Modifier.fillMaxSize().wrapContentHeight(Alignment.CenterVertically, unbounded = true),
            verticalArrangement = Arrangement.spacedBy(spacing.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

/**
 * 计时中（Mac `FocusRunningView`，FocusTimerViews.swift:144-219），不依赖 Store，`focus-running-*` 截图直接用。
 * [onFinishAndRecord] 的参数是计量习惯的数量，打卡型习惯为 null。
 *
 * 间距 14 的一列：标题、170 的进度环（里面是时钟与状态）、警告、错误、「暂停 / 继续」「结束」「…」，习惯再加「结束并打卡」与「今日 x/y」。
 * 计量数量每次重新进入这个视图都从 1 开始（A59，照 Mac）。
 */
@Composable
fun FocusRunningView(
    running: FocusTimerStore.Running,
    modifier: Modifier = Modifier,
    warning: String? = null,
    errorMessage: String? = null,
    isBusy: Boolean = false,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onFinish: () -> Unit = {},
    onFinishAndComplete: () -> Unit = {},
    onFinishAndRecord: (amount: Int?) -> Unit = {},
    onDiscard: () -> Unit = {},
) {
    val t = LocalPalette.current
    var confirmDiscard by remember(running.sessionId) { mutableStateOf(false) }
    CenteredColumn(modifier, spacing = 14) {
        // 计时窗里标题旁的习惯图标是叶子，记录页是靶子（A63，照 Mac）。
        IconLabel(
            icon = if (running.isHabit) Icons.Regular.LeafOne else Icons.Regular.TaskListLtr,
            text = running.title,
            pointSize = 14f,
            style = DeadlinerType.headline.copy(textAlign = TextAlign.Center),
            lineHeight = 16,
            color = t.onSurface,
            spacing = 8,
            maxLines = 2,
        )
        FocusRing(running)
        if (warning != null) {
            IconLabel(Icons.Regular.Warning, warning, 10f, DeadlinerType.caption, lineHeight = 13, color = t.system.orange, spacing = 4)
        }
        if (errorMessage != null) CaptionText(errorMessage, t.error)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PauseResumeButton(running, isBusy, onPause, onResume)
            FocusEndButton(running, enabled = !isBusy, onFinish, onFinishAndComplete) { ProminentCapsuleLabel(tr("结束"), it) }
            MoreCapsule(enabled = !isBusy) { confirmDiscard = true }
        }
        val habit = running.habit
        if (habit != null && running.isHabit) {
            HabitRecordRow(running, habit, isBusy, onFinishAndRecord)
            CaptionText(FocusTimerTexts.habitToday(habit), t.onSurfaceVariant)
        }
    }
    if (confirmDiscard) {
        ConfirmDialog(
            title = tr("放弃这次专注？"),
            message = tr("这次计时不会保存为专注记录。"),
            buttons = listOf(
                DialogButton(tr("放弃"), DialogButtonRole.DESTRUCTIVE, onClick = onDiscard),
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { confirmDiscard = false },
            width = DISCARD_DIALOG_WIDTH,
        )
    }
}

/**
 * 进度环与里面的时钟（FocusTimerViews.swift:155-171）：底环主题色 × 0.12、宽 10（以 170 的圆为中线，外径 180）；倒计时再画剩余比例的圆头弧，
 * 从 12 点顺时针，随时间缩短。
 */
@Composable
private fun FocusRing(running: FocusTimerStore.Running) {
    val t = LocalPalette.current
    val progress = running.progress
    // 在 Canvas 绘制阶段读取进度，让动画只重绘圆环。
    val smooth = !LocalReduceMotion.current
    val animated = if (progress == null) null else {
        animateFloatAsState(progress.toFloat(), tween(if (smooth) 1_000 else 0, easing = LinearEasing), label = "focusProgress")
    }
    Box(Modifier.size(RING_SIZE), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(t.primary.opacity(0.12f), style = Stroke(RING_WIDTH.toPx()))
            val sweep = 360f * (1f - (animated?.value ?: 1f))
            // 0 度的圆头弧会画出一个点，SwiftUI `trim(from: 0, to: 0)` 什么都不画。
            if (sweep > 0f) drawArc(t.primary, -90f, sweep, useCenter = false, style = Stroke(RING_WIDTH.toPx(), cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // 计时超过 10 小时（10:05:09）时缩小，不压到环上。
            ShrinkingText(
                FocusTimerStore.clock(running.displaySeconds),
                DeadlinerType.rounded(CLOCK_SIZE, FontWeight.SemiBold, monospacedDigits = true).withLineHeight(CLOCK_LINE_HEIGHT),
                t.onSurface,
                minSize = 24f,
                modifier = Modifier.widthIn(max = CLOCK_MAX_WIDTH).height(CLOCK_LINE_HEIGHT),
            )
            CaptionText(FocusTimerTexts.state(running), t.onSurfaceVariant)
        }
    }
}

/** 一行放不下时缩小字号、最小 [minSize]，还放不下就省略（SwiftUI `.minimumScaleFactor`）。 */
@Composable
internal fun ShrinkingText(text: String, style: TextStyle, color: Color, minSize: Float, modifier: Modifier = Modifier) {
    BasicText(
        text,
        modifier,
        style = style,
        color = { color },
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minSize.sp, style.fontSize, 0.25.sp),
    )
}

@Composable
private fun CaptionText(text: String, color: Color) =
    FixedLineText(text, DeadlinerType.caption.copy(textAlign = TextAlign.Center), DeadlinerType.captionLineHeight, color)

/** 图标 + 文字（SwiftUI `Label`）：图标对着第一行，不占行高。 */
@Composable
private fun IconLabel(
    icon: ImageVector,
    text: String,
    pointSize: Float,
    style: TextStyle,
    lineHeight: Int,
    color: Color,
    spacing: Int,
    maxLines: Int = Int.MAX_VALUE,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(spacing.dp)) {
        Box(Modifier.width((pointSize * BOX_FACTOR).dp).height(lineHeight.dp), contentAlignment = Alignment.Center) {
            SymbolIcon(icon, pointSize, color, Modifier.wrapContentHeight(unbounded = true))
        }
        FixedLineText(text, style, lineHeight.dp, color, Modifier.weight(1f, fill = false), maxLines, TextOverflow.Ellipsis)
    }
}

/**
 * 「暂停」/「继续」（FocusTimerViews.swift:182-187）。是同一个按钮换文字，键盘焦点不会丢；命令执行的一瞬间按钮是禁用的、焦点会被收走，
 * 恢复可用时放回来，所以用键盘可以连续暂停 / 继续。
 */
@Composable
private fun PauseResumeButton(running: FocusTimerStore.Running, isBusy: Boolean, onPause: () -> Unit, onResume: () -> Unit) {
    val enabled = !isBusy && (running.canResume || running.canPause)
    val enabledNow by rememberUpdatedState(enabled)
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (enabled && restore) runCatching { requester.requestFocus() } }
    NeutralCapsule(
        onClick = {
            restore = focused
            if (running.canResume) onResume() else onPause()
        },
        enabled = enabled,
        modifier = Modifier.focusRequester(requester).onFocusChanged {
            // 得到焦点就不用再放；可用时失去焦点是用户自己移走的，也不放。
            if (it.isFocused || enabledNow) restore = false
            focused = it.isFocused
        },
    ) { color ->
        Text(
            if (running.canResume) tr("继续") else tr("暂停"),
            Modifier.padding(horizontal = 14.dp),
            style = DeadlinerType.body,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 「…」（FocusTimerViews.swift:191-195）：42×16.5 的小胶囊（参考图实测），点击区与旁边的按钮同高 28；菜单里只有「放弃这次专注」。
 */
@Composable
private fun MoreCapsule(enabled: Boolean, onDiscard: () -> Unit) {
    DropdownAnchor({ listOf(MenuEntry.Action(tr("放弃这次专注"), destructive = true, onClick = onDiscard)) }) { open, onClick ->
        NeutralCapsule(onClick, enabled, Modifier.semantics { contentDescription = tr("更多操作") }, visibleHeight = 16.5f, forcePressed = open) { color ->
            Canvas(Modifier.size(42.dp, 16.5.dp)) {
                for (index in -1..1) {
                    drawCircle(color, 1.3.dp.toPx(), Offset(center.x + (index * 4.6f).dp.toPx(), 8.25.dp.toPx()))
                }
            }
        }
    }
}

/**
 * macOS 大号普通按钮的中性胶囊（参考图 `focus-running-*`：高 28，底黑 × 0.078 / 白 × 0.075，没有描边），和旁边「结束」的胶囊成一组。
 * [visibleHeight] 是画出来的高度，点击区总是 28 高。悬停、按下底色加深；禁用时字变淡（tertiaryLabel），底不变。
 */
@Composable
private fun NeutralCapsule(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    visibleHeight: Float = CAPSULE_HEIGHT,
    forcePressed: Boolean = false,
    content: @Composable (color: Color) -> Unit,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val base = if (t.isDark) Color.White.copy(alpha = 0.075f) else Color.Black.copy(alpha = 0.078f)
    val factor = if (!enabled) 1f else if (state.pressed || forcePressed) 2f else if (state.hovered) 1.5f else 1f
    Box(
        modifier
            .height(CAPSULE_HEIGHT.dp)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .focusVisual(state.focused, t.onSurface, (visibleHeight / 2).dp)
                .height(visibleHeight.dp)
                .background(base.opacity(factor), CircleShape),
            contentAlignment = Alignment.Center,
        ) { content(if (enabled) t.onSurface else t.semantic.tertiaryLabelColor) }
    }
}

/** 习惯专注的「结束并打卡」（FocusTimerViews.swift:200-209）：计量习惯左边先有数量与步进（1…9999，数字不能直接输入）。 */
@Composable
private fun HabitRecordRow(
    running: FocusTimerStore.Running,
    habit: FocusTimerStore.HabitContext,
    isBusy: Boolean,
    onFinishAndRecord: (amount: Int?) -> Unit,
) {
    val t = LocalPalette.current
    val range = FocusTimerTexts.HABIT_AMOUNT_RANGE
    var amount by remember(running.sessionId) { mutableIntStateOf(range.first) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (habit.isQuantity) {
            Text(
                FocusTimerTexts.habitAmount(amount, habit),
                Modifier.weight(1f, fill = false),
                style = DeadlinerType.callout.copy(fontFeatureSettings = "tnum"),
                color = t.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SpinButtons(
                onUp = { amount = (amount + 1).coerceIn(range) },
                onDown = { amount = (amount - 1).coerceIn(range) },
                upEnabled = amount < range.last,
                downEnabled = amount > range.first,
            )
        }
        FormPushButton(
            tr("结束并打卡"),
            { onFinishAndRecord(FocusTimerTexts.recordAmount(amount, habit)) },
            enabled = running.canFinishAndRecord && !isBusy,
        )
    }
}

/**
 * 刚结束的一次专注（Mac `FocusResultView`，FocusTimerViews.swift:264-290；`focus-result-*` 截图）。[onClose] 接 `AppModel.closeFocusResult`，
 * Esc 同样（[FocusTimerKeys]）。习惯没打卡时不显示什么，也没有补打卡的按钮（照 Mac）。
 */
@Composable
fun FocusResultView(
    result: FocusTimerStore.Result,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    isBusy: Boolean = false,
    onCompleteTask: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    val t = LocalPalette.current
    CenteredColumn(modifier, spacing = 12) {
        Box(Modifier.height(SEAL_HEIGHT), contentAlignment = Alignment.Center) {
            SymbolIcon(Icons.Filled.CheckmarkStarburst, SEAL_POINT_SIZE, t.completedCheck)
        }
        FixedLineText(tr("专注完成"), DeadlinerType.title3.weight(FontWeight.SemiBold), RESULT_TITLE_LINE_HEIGHT, t.onSurface)
        FixedLineText(
            result.title,
            DeadlinerType.headline.copy(textAlign = TextAlign.Center),
            DeadlinerType.headlineLineHeight,
            t.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        FixedLineText(FocusTimerTexts.resultDuration(result), DeadlinerType.body, 16.dp, t.onSurfaceVariant)
        when {
            result.isHabit -> if (result.recordedHabit) DoneLabel(tr("已打卡"))
            result.taskCompleted -> DoneLabel(tr("任务已完成"))
            result.canCompleteTask -> AccentButton(tr("完成任务"), onCompleteTask, enabled = !isBusy, height = 24.dp)
        }
        if (errorMessage != null) CaptionText(errorMessage, t.error)
        FormPushButton(tr("关闭"), onClose)
    }
}

@Composable
private fun DoneLabel(text: String) =
    IconLabel(Icons.Regular.Checkmark, text, 13f, DeadlinerType.body, lineHeight = 16, color = LocalPalette.current.completedCheck, spacing = 6)

/** 没有进行中的专注（FocusTimerViews.swift:121-127）。 */
@Composable
fun FocusIdleView(todaySeconds: Long, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    CenteredColumn(modifier, spacing = 10) {
        SymbolIcon(Icons.Regular.Timer, 34f, t.primary)
        FixedLineText(tr("没有进行中的专注"), DeadlinerType.headline, DeadlinerType.headlineLineHeight, t.onSurface)
        FixedLineText(
            tr("打开任务或习惯，在「专注」中开始。"),
            DeadlinerType.callout.copy(textAlign = TextAlign.Center),
            DeadlinerType.calloutLineHeight,
            t.onSurfaceVariant,
        )
        CaptionText(FocusTimerTexts.todayFocused(todaySeconds), t.onSurfaceVariant)
    }
}

/** 放弃确认框的宽：默认的 400 比计时窗还宽。 */
private val DISCARD_DIALOG_WIDTH = 280.dp

private val RING_SIZE = 170.dp
private val RING_WIDTH = 10.dp

private const val CLOCK_SIZE = 40f
private val CLOCK_LINE_HEIGHT = 48.dp

/** 时钟最宽：环的内径 160 减去两侧留白。 */
private val CLOCK_MAX_WIDTH = 148.dp

/** 大号按钮（`.controlSize(.large)`）的高。 */
private const val CAPSULE_HEIGHT = 28f

/** 结果页的徽章（`checkmark.seal.fill` 40）与「专注完成」（title3）各占的高，从参考图的位置反推（合计 72）。 */
private val SEAL_HEIGHT = 52.5.dp
private const val SEAL_POINT_SIZE = 43f
private val RESULT_TITLE_LINE_HEIGHT = 19.5.dp
