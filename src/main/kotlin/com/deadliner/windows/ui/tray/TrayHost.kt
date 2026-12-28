package com.deadliner.windows.ui.tray

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.CommandShortcuts
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.tray.*
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.focus.FocusPanelTimerRow
import com.deadliner.windows.ui.focus.FocusTrayStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.awt.GraphicsConfiguration
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.WindowConstants
import kotlin.math.roundToInt

private data class PanelRequest(val anchor: Point?)

@Composable
fun ApplicationScope.TrayHost(
    model: AppModel,
    prefs: AppearancePrefs,
    onActiveChange: (Boolean) -> Unit,
    onExit: () -> Unit,
    port: TrayPort? = remember { TrayPort.platform() },
) {
    val activeChange by rememberUpdatedState(onActiveChange)
    val exit by rememberUpdatedState(onExit)
    val revision by model.settings.revision.collectAsState()
    val settings = remember(model, revision) { TraySettings.read(model.settings) }
    val guard = remember { TrayToggleGuard() }
    val scope = rememberCoroutineScope()
    var panel by remember { mutableStateOf<PanelRequest?>(null) }
    var attached by remember(port) { mutableStateOf(false) }
    DisposableEffect(port, settings.enabled) {
        onDispose {
            panel = null
            port?.hide()
            if (attached) { attached = false; activeChange(false) }
        }
    }
    if (!settings.enabled || port == null) return
    val tasks by model.taskList.tasks.collectAsState()
    val habits by model.habitList.state.collectAsState()
    val focus by model.focus.summary.collectAsState()
    val timer by model.focusTimer.state.collectAsState()
    val now = rememberMinuteTick()
    val summary = remember(tasks, habits, focus, now) { TraySummary.make(tasks, habits, focus, now) }
    val sync = model.syncStatus
    val availableSync = sync !is SyncStatus.Disabled && !sync.isBusy
    val menu = remember(availableSync) {
        listOf(
            TrayMenuItem(TrayAction.OPEN, tr("打开 Deadliner")),
            TrayMenuItem(TrayAction.DAILY_BRIEF, tr("今日概览")),
            TrayMenuItem(TrayAction.SYNC, tr("立即同步"), availableSync),
            TrayMenuItem(TrayAction.SETTINGS, tr("设置…")),
            TrayMenuItem(TrayAction.QUIT, tr("退出 Deadliner")),
        )
    }
    val menuAction: (TrayAction) -> Unit = { action ->
        if (action != TrayAction.SYNC) panel = null
        when (action) {
            TrayAction.OPEN -> model.showMainWindow()
            TrayAction.DAILY_BRIEF -> model.openDailyBriefFromTray()
            TrayAction.SYNC -> model.syncNow()
            TrayAction.SETTINGS -> model.openPage(Page.SETTINGS)
            TrayAction.QUIT -> exit()
        }
    }
    val running = timer.running
    SideEffect {
        port.onToggle = { anchor ->
            if (panel != null) panel = null
            else if (guard.canOpen()) {
                model.prepareMenuBarPanel()
                panel = PanelRequest(anchor)
            }
        }
        port.onMenuOpening = { panel = null }
        port.onMenuAction = menuAction
        val success = port.update(TrayIconStyle.of(summary, settings, running), running?.let(FocusTrayStatus::tooltip) ?: summary.tooltip(settings), menu)
        if (success != attached) {
            attached = success
            if (!success) panel = null
            activeChange(success)
        }
    }
    val request = panel ?: return
    PanelWindow(
        request, settings.panelStyle, prefs, model, onClose = { panel = null },
        onLostFocus = { guard.lostFocus(); panel = null },
    ) { modifier ->
        TrayPanelContent(
            summary, settings, sync,
            actions = TrayPanelActions(
                menu = menuAction,
                newTask = { panel = null; model.newTask() },
                complete = { id ->
                    scope.launch { completePanelTask(model, id) { panel = null } }
                },
                check = model.habitList::applyPrimaryAction,
            ),
            timerRow = if (running == null) null else ({
                FocusPanelTimerRow(model.focusTimer, running, { panel = null; model.openFocusTimerWindow() }, Modifier.fillMaxWidth(), timer.isBusy)
            }),
            modifier = modifier,
        )
    }
}

/** 普通完成留在面板，只有需要与用户交互时才唤起承载确认框的主窗口。 */
internal suspend fun completePanelTask(model: AppModel, id: String, closePanel: () -> Unit) {
    try {
        model.taskCommands.completeIfActive(id)
        if (model.timerConflict?.targetId == id) {
            closePanel()
            model.showMainWindow()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        closePanel()
        if (model.page == Page.TODAY || model.page == Page.TASKS) model.showMainWindow() else model.openPage(Page.TASKS)
        model.taskList.actionError = e.message ?: e.toString()
    }
}

private data class PanelScreen(val config: GraphicsConfiguration, val area: Rectangle) {
    companion object {
        fun at(anchor: Point?): PanelScreen {
            val screens = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val config = screens.screenDevices.firstOrNull { anchor != null && it.defaultConfiguration.bounds.contains(anchor) }?.defaultConfiguration
                ?: screens.defaultScreenDevice.defaultConfiguration
            val rect = config.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
            return PanelScreen(config, Rectangle(rect.x + insets.left, rect.y + insets.top, rect.width - insets.left - insets.right, rect.height - insets.top - insets.bottom))
        }
    }
}

@Composable
private fun ApplicationScope.PanelWindow(
    request: PanelRequest,
    style: PanelStyle,
    prefs: AppearancePrefs,
    model: AppModel,
    onClose: () -> Unit,
    onLostFocus: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val screen = remember(request) { PanelScreen.at(request.anchor) }
    val maxHeight = (screen.area.height - 16).coerceAtLeast(1)
    val width = (if (style == PanelStyle.DASHBOARD) 360 else 330).coerceAtMost((screen.area.width - 16).coerceAtLeast(1))
    val close by rememberUpdatedState(onClose)
    val lostFocus by rememberUpdatedState(onLostFocus)
    fun updateSize(window: ComposeWindow, height: Int) {
        val size = Dimension(width, height.coerceIn(1, maxHeight))
        val pos = TrayPanelPlacement.place(request.anchor, screen.config.bounds, screen.area, size)
        val bounds = Rectangle(pos, size)
        if (window.bounds != bounds) window.bounds = bounds
    }
    Window(
        visible = true,
        onKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) { close(); true }
            else CommandShortcuts.handle(event, model)
        },
        create = {
            ComposeWindow(screen.config).apply {
                type = java.awt.Window.Type.UTILITY
                title = "Deadliner"
                isUndecorated = true
                isResizable = false
                isAlwaysOnTop = true
                if (screen.config.device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) isTransparent = true
                defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
                val listener = object : WindowAdapter() {
                    override fun windowClosing(event: WindowEvent) = close()
                    override fun windowLostFocus(event: WindowEvent) = lostFocus()
                }
                addWindowListener(listener)
                addWindowFocusListener(listener)
                updateSize(this, minOf(maxHeight, 520))
            }
        },
        dispose = ComposeWindow::dispose,
    ) {
        DeadlinerTheme(prefs, applyFontPreference = false) {
            ModalLayer(remember { SheetHostState() }) {
                val density = LocalDensity.current
                content(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).heightIn(min = minOf(200, maxHeight).dp, max = maxHeight.dp).onSizeChanged {
                    updateSize(window, (it.height / density.density).roundToInt())
                })
            }
        }
    }
}
