package com.deadliner.windows.ui.brief

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.CommandShortcuts
import com.deadliner.windows.app.DailyBriefContent
import com.deadliner.windows.app.bringToFront
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.WindowsNative
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.isEscape
import com.deadliner.windows.ui.components.isPlainEnter
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.beans.PropertyChangeListener

/**
 * 每日概览弹窗（Mac `Window("今日概览")`，App/DeadlinerApp.swift:89-98；内容 `DailyBriefView` 置顶，App/DailyBrief.swift:88-168）。
 * `Main.kt` 在应用级 `if (model.dailyBriefOpen) DailyBriefWindow(model, prefs)` 挂载（与主窗口并列，主窗口最小化、被挡住时照样弹出），
 * 宿主就绪（`model.dailyBriefHostReady`）也由 `Main.kt` 设好。
 *
 * - 独立的 Compose `Window`：Win11 标准标题栏，标题 `tr("今日概览")`，内容 400×480 打包、不可调整大小、`alwaysOnTop = true`
 *   （`HWND_TOPMOST`，对应 Mac `.floating`，FocusTimerViews.swift:354-366）。不包 `DisplayScaled`（Mac 弹窗不随「显示大小」缩放）。
 * - 位置（[DailyBriefPlacement]）：第一次打开在鼠标所在显示器的工作区居中（Mac `.defaultPosition(.center)` 用有焦点的屏）；
 *   之后只在本次运行内记住位置，那个位置的标题栏仍在某块屏幕上就沿用，否则重新居中。不持久化。
 * - 带到前面（G10，[DailyBriefPresentation]）：出现时、以及开着时再次弹出（`model.dailyBriefActivation` 增加）——
 *   应用在前台就 `bringToFront(window, keepOnTop = true)`，约 200 ms 后应用仍不在前台就闪任务栏；应用在后台则不抢焦点
 *   （`isAutoRequestFocus = false` 后再显示，不吞掉用户在别的应用里打的字），保持置顶并 `FlashWindowEx` 闪到用户切过来
 *   （切到本应用的任何一个窗口都算，[DailyBriefFlash]）。刚启动时概览可能比主窗口先要显示，等主窗口拿到焦点再判断
 *   （[DailyBriefPresentation.decide]），用户自己打开应用时概览照 Mac 那样成为当前窗口。
 *   数据刷新不在这里：`model.openDailyBrief()` 弹出前已自动归档、全部刷新、核对计时，并 `prepareMenuBarPanel()`（Mac `.onAppear`，A49）。
 * - 关闭（标题栏关闭、Alt+F4、Esc、「知道了」）= `model.closeDailyBrief()`，不退出应用（G14）；「打开 Deadliner」=
 *   `closeDailyBrief()` + `showMainWindow()`（Mac DailyBrief.swift:136-139，不切换页面）。
 * - 按键（[DailyBriefKeys]）：Enter（焦点不在按钮上）=「知道了」（Mac 默认按钮）；Esc 关闭（Windows 新增，A16）；
 *   其他交给 `CommandShortcuts.handle`（Mac 菜单命令全局有效，同设置窗口）。
 * - 内容每分钟按 `rememberMinuteTick()` 重算（A27；Mac `TimelineView(.periodic(by: 60))`），任务 / 习惯 / 专注数据变化时立即重算。
 */
@Composable
fun DailyBriefWindow(model: AppModel, prefs: AppearancePrefs) {
    // 窗口创建前定位置：本次运行记住的位置，或按估计的外框尺寸在鼠标所在屏居中；显示前再按打包后的真实尺寸校正一次居中。
    val initial = remember { DailyBriefPlacement.initial() }
    val state = rememberWindowState(size = DpSize.Unspecified, position = WindowPosition(initial.origin.x.dp, initial.origin.y.dp))
    // 先不显示：显示前要按应用是否在前台设好 isAutoRequestFocus（Compose 的 Window 没有这个参数）。
    var shown by remember { mutableStateOf(false) }
    val close = model::closeDailyBrief
    Window(
        onCloseRequest = close,
        state = state,
        visible = shown,
        title = tr("今日概览"),
        resizable = false,
        alwaysOnTop = true,
        onKeyEvent = { DailyBriefKeys.handle(it, close) || CommandShortcuts.handle(it, model, close) },
    ) {
        PresentBriefWindow(
            model.dailyBriefActivation,
            recentre = !initial.remembered,
            manual = model.dailyBriefManual,
            justLaunched = { !model.hasBeenActivated },
            onReadyToShow = { shown = true },
        )
        DeadlinerTheme(prefs) {
            Box(Modifier.size(DailyBriefMetrics.WIDTH.dp, DailyBriefMetrics.HEIGHT.dp)) {
                DailyBriefHost(model)
            }
        }
    }
}

/**
 * 窗口里的内容与数据接线（不含窗口本身，交互测试直接渲染）：收集任务、习惯、专注汇总，按每分钟的「现在」重算
 * [DailyBriefContent]（同 `model.dailyBriefContent(now)`，但这里订阅了数据流，数据变化时立即重绘）。
 */
@Composable
internal fun DailyBriefHost(model: AppModel, modifier: Modifier = Modifier) {
    val now = rememberMinuteTick()
    val tasks by model.taskList.tasks.collectAsState()
    val habits by model.habitList.state.collectAsState()
    val focus by model.focus.summary.collectAsState()
    val language = Strings.language
    val content = remember(tasks, habits, focus, now, language) {
        DailyBriefContent.build(tasks, habits, focus, now.toInstant(), now.zone)
    }
    DailyBriefView(
        content,
        onOpenApp = {
            model.closeDailyBrief()
            model.showMainWindow()
        },
        onDismiss = model::closeDailyBrief,
        modifier = modifier,
    )
}

/** 窗口级按键（daily-brief §10.8）：焦点控件先处理（按钮自己吃掉 Enter / 空格），没处理的到这里。 */
internal object DailyBriefKeys {
    /** Esc、不带修饰键的 Enter →「知道了」（[onDismiss]）；返回 true 表示已处理。 */
    fun handle(event: KeyEvent, onDismiss: () -> Unit): Boolean {
        if (!event.isEscape() && !event.isPlainEnter()) return false
        onDismiss()
        return true
    }
}

/**
 * 出现与再次弹出时怎样带到前面（gaps G10、决定 N7；B4「（Windows 验证）」：用户在别的应用里打的字不被吞掉，解锁触发时能否拿到焦点）。
 */
internal enum class DailyBriefPresentation {
    /** 应用在前台：正常显示并激活（`bringToFront(keepOnTop = true)`），应用仍不在前台再闪任务栏。 */
    ACTIVATE,

    /** 应用在后台：不抢焦点地显示在最上层（置顶），闪任务栏按钮直到用户切过来。 */
    SHOW_WITHOUT_FOCUS;

    companion object {
        /** 拿焦点后多久检查是否真的拿到（daily-brief §10.5：150–200 ms）。 */
        const val FOCUS_CHECK_MILLIS = 200L

        /** 刚启动时最多等主窗口拿到焦点多久。 */
        const val LAUNCH_SETTLE_MILLIS = 2_000L

        fun of(appActive: Boolean): DailyBriefPresentation = if (appActive) ACTIVATE else SHOW_WITHOUT_FOCUS

        /**
         * 出现时用哪种方式。本次运行应用还没到过前台（[justLaunched]，启动检查比主窗口显示得早）时，先等第一次激活，
         * 最多 [LAUNCH_SETTLE_MILLIS]；等不到（开机自启动、启动时用户已切到别的应用）才按后台处理。
         */
        suspend fun decide(
            justLaunched: Boolean,
            appActive: () -> Boolean = ::appIsActive,
            wait: suspend (Long) -> Unit = { delay(it) },
        ): DailyBriefPresentation {
            var waited = 0L
            while (justLaunched && !appActive() && waited < LAUNCH_SETTLE_MILLIS) {
                wait(POLL_MILLIS)
                waited += POLL_MILLIS
            }
            return of(appActive())
        }

        private const val POLL_MILLIS = 20L

        /** 本应用现在是否在前台：有本应用的活动窗口（AWT 只在焦点属于本应用时给出 `activeWindow`）。 */
        fun appIsActive(): Boolean = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null
    }
}

/**
 * 任务栏闪烁的开关。`FLASHW_TIMERNOFG` 只在概览自己来到前台时停；用户切到本应用的其他窗口时概览已经看得到（置顶），
 * 不该在用户用着 Deadliner 时一直闪，由 [appActivated] 停掉。
 */
internal class DailyBriefFlash(private val start: () -> Unit, private val stop: () -> Unit) {
    private var flashing = false

    fun begin() {
        flashing = true
        start()
    }

    /** 本应用的某个窗口到了前台。 */
    fun appActivated() {
        if (!flashing) return
        flashing = false
        stop()
    }
}

/**
 * 首次显示与 [activation] 增加时把窗口带到前面；记录用户拖动后的位置。[recentre] 为 true 时显示前按打包后的真实外框重新居中。
 * [justLaunched]：应用本次运行还没到过前台（[DailyBriefPresentation.decide]）。
 * [onReadyToShow] 让外面把 `Window(visible)` 设为 true（此前已按前台 / 后台设好 `isAutoRequestFocus`）。
 */
@Composable
private fun FrameWindowScope.PresentBriefWindow(
    activation: Int,
    recentre: Boolean,
    manual: Boolean,
    justLaunched: () -> Boolean,
    onReadyToShow: () -> Unit,
) {
    val frame = window
    val flash = remember(frame) {
        DailyBriefFlash(start = { WindowsNative.flashUntilForeground(frame) }, stop = { WindowsNative.stopFlashing(frame) })
    }
    val initialActivation = remember { activation }
    LaunchedEffect(frame) {
        val mode = if (manual) DailyBriefPresentation.ACTIVATE else DailyBriefPresentation.decide(justLaunched())
        if (recentre) DailyBriefPlacement.centreOnPointerScreen(frame)
        frame.isAutoRequestFocus = mode == DailyBriefPresentation.ACTIVATE
        onReadyToShow()
        // Compose 在下一次 AWT 事件里才 setVisible(true)；等它真的显示了再带到前面 / 闪烁（最多等 2 秒）。
        var waited = 0L
        while (!frame.isShowing && waited < 2_000L) {
            delay(16)
            waited += 16
        }
        if (frame.isShowing) DailyBriefPlacement.record(frame.location)
        present(frame, mode, flash)
    }
    LaunchedEffect(activation) {
        if (activation != initialActivation) present(frame, DailyBriefPresentation.of(manual || DailyBriefPresentation.appIsActive()), flash)
    }
    DisposableEffect(frame) {
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) {
                if (frame.isShowing && frame.extendedState and Frame.ICONIFIED == 0) DailyBriefPlacement.record(frame.location)
            }
        }
        frame.addComponentListener(listener)
        // `activeWindow` 从空变成本应用的某个窗口 = 应用到了前台（EDT 上通知）。
        val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val activeListener = PropertyChangeListener { if (it.newValue != null) flash.appActivated() }
        focusManager.addPropertyChangeListener(ACTIVE_WINDOW_PROPERTY, activeListener)
        onDispose {
            frame.removeComponentListener(listener)
            focusManager.removePropertyChangeListener(ACTIVE_WINDOW_PROPERTY, activeListener)
        }
    }
}

/** `KeyboardFocusManager.getActiveWindow()` 的属性名。 */
private const val ACTIVE_WINDOW_PROPERTY = "activeWindow"

private suspend fun present(window: java.awt.Window, mode: DailyBriefPresentation, flash: DailyBriefFlash) {
    when (mode) {
        DailyBriefPresentation.ACTIVATE -> {
            window.isAutoRequestFocus = true
            bringToFront(window, keepOnTop = true)
            delay(DailyBriefPresentation.FOCUS_CHECK_MILLIS)
            // 焦点在本应用的其他窗口上时不闪：概览置顶，用户已经看得到。
            if (window.isShowing && !window.isFocused && !DailyBriefPresentation.appIsActive()) flash.begin()
        }
        DailyBriefPresentation.SHOW_WITHOUT_FOCUS -> {
            // isAutoRequestFocus = false 时 toFront() 只调整 Z 序、不激活（AWT `Window.setAutoRequestFocus` 文档）。
            window.isAutoRequestFocus = false
            if (window is Frame && window.extendedState and Frame.ICONIFIED != 0) {
                window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
            }
            if (!window.isVisible) window.isVisible = true
            if (!window.isAlwaysOnTop) window.isAlwaysOnTop = true
            window.toFront()
            // 判定之后、显示之前用户可能已切回本应用，那时不会再有激活事件来停掉闪烁。
            if (!DailyBriefPresentation.appIsActive()) flash.begin()
        }
    }
}

/**
 * 弹窗位置（daily-brief §10.4、决定 N6）：AWT 用户空间坐标（= Compose dp）。只在本次运行内记住，不写设置文件。
 * 只在 EDT 上使用。
 */
internal object DailyBriefPlacement {
    /** 窗口创建前用来估计外框的标题栏 + 边框（Win11 有标题栏的不可拉伸窗口约 31 + 1 / 边各约 1–8），显示前再按真实尺寸校正。 */
    private val estimatedChrome = Dimension(16, 39)

    /** 标题栏在屏幕上才算「仍可见」时，从窗口顶边往下取的高度（拖得动窗口的那一条）。 */
    private const val TITLE_STRIP = 32

    private var last: Point? = null

    /** 打开时用的左上角；[remembered] 为 true 表示沿用本次运行记住的位置（不再重新居中）。 */
    data class Initial(val origin: Point, val remembered: Boolean)

    fun initial(): Initial {
        val size = Dimension(DailyBriefMetrics.WIDTH + estimatedChrome.width, DailyBriefMetrics.HEIGHT + estimatedChrome.height)
        restore(last, size, screenWorkAreas())?.let { return Initial(it, remembered = true) }
        val area = pointerWorkArea() ?: return Initial(Point(0, 0), remembered = false)
        return Initial(centred(area, size), remembered = false)
    }

    /** 记下窗口现在的位置（首次显示后、用户拖动后）。 */
    fun record(origin: Point) {
        last = Point(origin)
    }

    /** 测试用：忘掉记住的位置。 */
    internal fun reset() {
        last = null
    }

    /** 按窗口打包后的真实外框，在鼠标所在显示器的工作区居中（窗口还没显示）。 */
    fun centreOnPointerScreen(window: java.awt.Window) {
        val area = pointerWorkArea() ?: return
        val size = window.size.takeIf { it.width > 0 && it.height > 0 } ?: return
        window.location = centred(area, size)
    }

    /** 在 [area] 里居中；比工作区大时贴左上（不跑到屏幕外）。 */
    fun centred(area: Rectangle, size: Dimension): Point = Point(
        area.x + ((area.width - size.width) / 2).coerceAtLeast(0),
        area.y + ((area.height - size.height) / 2).coerceAtLeast(0),
    )

    /**
     * 记住的位置还能不能用：窗口顶部标题栏那一条（[TITLE_STRIP] 高）与某块屏幕的工作区有足够的重叠（至少 [TITLE_STRIP] 宽），
     * 用户能拖得动它。显示器拔掉、分辨率变了或者最小化时记到的坐标（-32000）都会落空，改为重新居中。
     */
    fun restore(last: Point?, size: Dimension, workAreas: List<Rectangle>): Point? {
        last ?: return null
        val strip = Rectangle(last.x, last.y, size.width, TITLE_STRIP)
        val visible = workAreas.any { area ->
            val overlap = area.intersection(strip)
            !overlap.isEmpty && overlap.width >= TITLE_STRIP && overlap.height >= TITLE_STRIP / 2
        }
        return if (visible) Point(last) else null
    }

    /** 鼠标所在显示器的工作区（扣掉任务栏）；拿不到鼠标位置时用主显示器；无图形环境时为 null。 */
    private fun pointerWorkArea(): Rectangle? = runCatching {
        val config = MouseInfo.getPointerInfo()?.device?.defaultConfiguration
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        workArea(config)
    }.getOrNull()

    fun screenWorkAreas(): List<Rectangle> = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { workArea(it.defaultConfiguration) }
    }.getOrDefault(emptyList())

    private fun workArea(config: java.awt.GraphicsConfiguration): Rectangle {
        val bounds = config.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
        return Rectangle(
            bounds.x + insets.left,
            bounds.y + insets.top,
            bounds.width - insets.left - insets.right,
            bounds.height - insets.top - insets.bottom,
        )
    }
}
