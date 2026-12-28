package com.deadliner.windows.ui.tray

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.window.ApplicationScope
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.tray.*
import kotlinx.coroutines.runBlocking
import java.awt.Point
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TrayHostTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val model = TestAppModels.create(settings, core)

    @AfterTest
    fun close() { model.close(); core.close() }

    private class FakeTray : TrayPort {
        override var onToggle: (Point?) -> Unit = {}
        override var onMenuOpening: () -> Unit = {}
        override var onMenuAction: (TrayAction) -> Unit = {}
        var succeeds = false
        var showing = false
        var menu = emptyList<TrayMenuItem>()
        override fun update(style: TrayIconStyle, tooltip: String, menu: List<TrayMenuItem>): Boolean {
            this.menu = menu
            showing = succeeds
            return succeeds
        }
        override fun hide() { showing = false }
    }

    @Test
    fun closingMainWindowRequiresAnInstalledTrayIconAndSettingsCanBringItBack() = runDesktopComposeUiTest(480, 360) {
        val port = FakeTray()
        var exits = 0
        val desktop = object : ApplicationScope { override fun exitApplication() { exits++ } }
        setContent { desktop.TrayHost(model, AppearancePrefs(), model::trayAvailabilityChanged, desktop::exitApplication, port = port) }
        waitForIdle()
        model.requestMainWindowClose(desktop::exitApplication)
        assertEquals(1, exits)
        assertTrue(model.mainWindowVisible)

        port.succeeds = true
        settings.putString(TraySettings.STYLE_KEY, StatusItemStyle.ICON.rawValue)
        waitUntil(timeoutMillis = 5_000) { port.showing && model.trayActive }
        assertEquals(TrayAction.entries, port.menu.map { it.action })
        assertFalse(port.menu.single { it.action == TrayAction.SYNC }.enabled)
        model.requestMainWindowClose(desktop::exitApplication)
        assertFalse(model.mainWindowVisible)
        port.onMenuAction(TrayAction.SETTINGS)
        assertEquals(Page.SETTINGS, model.page)
        assertTrue(model.mainWindowVisible)
        model.requestMainWindowClose(desktop::exitApplication)
        settings.putBoolean(TraySettings.ENABLED_KEY, false)
        waitUntil(timeoutMillis = 5_000) { !port.showing && !model.trayActive && model.mainWindowVisible }
        assertEquals(1, exits)
    }

    @Test
    fun completingTasksFromThePanelOnlyOpensTheMainWindowForConfirmation() = runBlocking {
        model.trayAvailabilityChanged(true)
        model.requestMainWindowClose { error("unexpected exit") }
        var panelCloses = 0
        val plain = model.taskCommands.save(TaskDraft(title = "直接完成"))
        completePanelTask(model, plain) { panelCloses++ }
        assertEquals(TaskState.COMPLETED, model.taskCommands.currentState(plain))
        assertFalse(model.mainWindowVisible)
        assertEquals(0, panelCloses)

        val active = model.taskCommands.save(TaskDraft(title = "正在专注"))
        @Suppress("DEPRECATION")
        val now = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis())
        core.database.createFocusTimerService().execute(FocusTimerCommand.Start(active, FocusTimerMode.STOPWATCH, null), now)
        completePanelTask(model, active) { panelCloses++ }
        assertEquals(active, assertNotNull(model.timerConflict).targetId)
        assertTrue(model.mainWindowVisible)
        assertEquals(1, panelCloses)
        assertEquals(TaskState.ACTIVE, model.taskCommands.currentState(active))
    }
}
