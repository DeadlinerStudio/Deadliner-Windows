package com.deadliner.windows.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.brief.DailyBriefPlacement
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.lifi.LifiChatActions
import com.deadliner.windows.ui.lifi.LifiChatContent
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/** 单实例窗口的开关由 AppModel 管理；关闭窗口时，store 的对话和输入草稿继续保留。 */
@Composable
fun LifiWindow(model: AppModel, prefs: AppearancePrefs) {
    val restored = remember(model) { LifiWindowBounds.read(model.settings) }
    val state = rememberWindowState(
        position = restored?.let { WindowPosition(it.x.dp, it.y.dp) } ?: WindowPosition(Alignment.Center),
        size = restored?.let { DpSize(it.width.dp, it.height.dp) } ?: DpSize.Unspecified,
    )
    val sheets = remember { SheetHostState() }
    Window(
        state = state, onCloseRequest = model::closeLifiWindow, title = "Lifi AI",
        onKeyEvent = { !sheets.isModalOpen && CommandShortcuts.handle(it, model, model::closeLifiWindow) },
    ) {
        MinimumContentSize(420, 480)
        BringToFrontOn(model.lifiWindowActivation)
        DisposableEffect(window, model) {
            val frame = window
            // Some window managers send an offscreen move or a zero size while closing/minimizing.
            var bounds: Rectangle? = restored
            fun record() {
                if (frame.isShowing && frame.extendedState == Frame.NORMAL && frame.width >= 420 && frame.height >= 480) {
                    bounds = frame.bounds
                }
            }
            val listener = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent) = record()
                override fun componentResized(e: ComponentEvent) = record()
                override fun componentShown(e: ComponentEvent) = record()
            }
            frame.addComponentListener(listener)
            record()
            onDispose {
                frame.removeComponentListener(listener)
                bounds?.let { LifiWindowBounds.write(model.settings, it) }
            }
        }
        // 撤回已在专注计时的任务或习惯时，确认框由主窗口持有。
        LaunchedEffect(model.timerConflict) {
            if (model.timerConflict != null && window.isFocused) model.showMainWindow()
        }
        val store = model.lifi
        val chat by store.state.collectAsState()
        val revision by model.settings.revision.collectAsState()
        val enabled = remember(model, revision) { LifiSettings.isEnabled(model.settings) }
        val actions = remember(model) {
            LifiChatActions(store::send, store::cancel, store::reset, store::resolve, store::toggleTask, store::toggleHabit,
                store::addAllTasks, model::openLifiSettings)
        }
        DeadlinerTheme(prefs) {
            // Unspecified packs the decorated window to this initial content size. A resized window supplies exact bounds.
            ModalLayer(sheets, Modifier.fillMaxSize().size(480.dp, 640.dp)) {
                LifiChatContent(chat, store.draft, { store.draft = it }, enabled, store.isAvailable, actions)
            }
        }
    }
}

internal object LifiWindowBounds {
    private const val KEY = "lifi.window."
    fun read(settings: SettingsStore, workAreas: List<Rectangle> = DailyBriefPlacement.screenWorkAreas()): Rectangle? {
        val width = settings.int(KEY + "width", 0)
        val height = settings.int(KEY + "height", 0)
        if (width < 420 || height < 480 || !settings.contains(KEY + "x") || !settings.contains(KEY + "y")) return null
        val saved = Rectangle(settings.int(KEY + "x", 0), settings.int(KEY + "y", 0), width, height)
        return saved.takeIf { DailyBriefPlacement.restore(it.location, it.size, workAreas) != null }
    }

    fun write(settings: SettingsStore, bounds: Rectangle) {
        settings.edit {
            putInt(KEY + "x", bounds.x)
            putInt(KEY + "y", bounds.y)
            putInt(KEY + "width", bounds.width)
            putInt(KEY + "height", bounds.height)
        }
    }
}
