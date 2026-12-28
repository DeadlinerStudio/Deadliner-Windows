package com.deadliner.windows.app

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.notifications.DesktopNotifications
import com.deadliner.windows.notifications.MemoryToastCenter
import com.deadliner.windows.notifications.ToastArguments
import com.deadliner.windows.platform.DesktopToasts
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 通知冷启动（COM 以 `-Embedding` 启动，`Main.kt` 调 [AppModel.beginNotificationLaunch]）之后，不能留下一个什么都看不见的进程
 * （A9：托盘关闭时没有窗口就退出；Mac 冷启动总会打开主窗口，DeadlinerApp.swift:10-14、157-162、262-268）。
 *
 * 激活走真实的 [DesktopNotifications] 与内存 Toast 中心，接法同 `Main.kt`：`onActivationHandled` → [AppModel.notificationHandled]，
 * 退出回调登记在 [AppModel.exitHandler]。托盘开、关各跑一遍；辅助窗口是专注计时窗、每日概览、Lifi、设置和 CLI 任务窗口，
 * 关闭用各窗口实际调用的入口（`SettingsWindow` / `CliTasksWindow` 的关闭直接把开关设为 false）。
 */
class NotificationColdStartTest {
    private enum class Aux(val open: (AppModel) -> Unit, val close: (AppModel) -> Unit, val isOpen: (AppModel) -> Boolean) {
        FOCUS({ it.openFocusTimerWindow() }, { it.closeFocusTimerWindow() }, { it.focusWindowOpen }),
        DAILY_BRIEF({ it.dailyBriefHostReady = true; assertTrue(it.openDailyBriefFromTray()) }, { it.closeDailyBrief() }, { it.dailyBriefOpen }),
        LIFI({ it.openLifi() }, { it.closeLifiWindow() }, { it.lifiWindowOpen }),
        SETTINGS({ it.openSettingsWindow() }, { it.settingsWindowOpen = false }, { it.settingsWindowOpen }),
        CLI({ it.openCliTasks() }, { it.cliTasksWindowOpen = false }, { it.cliTasksWindowOpen }),
    }

    /** 一次冷启动：临时库、内存 Toast 中心，退出只计数。 */
    private class ColdStart(val tray: Boolean) : AutoCloseable {
        val core = TestCore.open()
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        private val memory = MemoryToastCenter()
        private val nativeCallback = CompletableDeferred<(String) -> Unit>()
        private val toasts = DesktopToasts(Instant::now) { activate -> nativeCallback.complete(activate); memory }
        val notifications = DesktopNotifications(core.database, settings, toasts)
        val model = TestAppModels.create(settings, core, notifications = notifications)
        var exits = 0
        val handled = LinkedBlockingQueue<Boolean>()

        /** `Main.kt`：模型建好后 `beginNotificationLaunch()`，界面组合时登记退出与激活回调，再 `start()`（这里只启动通知）。 */
        suspend fun launch(vararg windows: Aux) = onEdt {
            model.beginNotificationLaunch()
            if (tray) model.trayAvailabilityChanged(true)
            windows.forEach { it.open(model) }
            model.installExit { exits++ }
            notifications.onActivationHandled = { button ->
                model.notificationHandled(button) { exits++ }
                handled.add(button)
            }
            notifications.start(model)
        }

        suspend fun click(arguments: String) {
            nativeCallback.await()(arguments)
            withTimeout(5_000) { while (handled.isEmpty()) delay(10) }
            handled.clear()
        }

        /** 在 EDT 上执行，再排一次空任务：关闭窗口后延后到同一轮事件之后的检查也已执行。 */
        suspend fun <T> onEdt(block: suspend () -> T): T = withContext(Dispatchers.Swing) { block() }.also { withContext(Dispatchers.Swing) {} }

        fun state() = "main=${model.mainWindowVisible} tray=${model.trayActive} waiting=${model.waitingForNotification} " +
            Aux.entries.joinToString(" ") { "${it.name.lowercase()}=${it.isOpen(model)}" } + " exits=$exits"

        override fun close() { notifications.close(); model.close(); toasts.close(); core.close() }
    }

    private fun coldStart(tray: Boolean, body: suspend ColdStart.() -> Unit) = runBlocking { ColdStart(tray).use { it.body() } }

    @Test
    fun focusToastBodyShowsTheMainWindowLikeTheMacColdLaunch() {
        for (tray in listOf(false, true)) coldStart(tray) {
            launch()
            val activation = model.mainWindowActivation
            click(ToastArguments("FOCUS_TIMER", "session").encode())
            assertTrue(model.focusWindowOpen, state())
            assertTrue(model.mainWindowVisible, "tray=$tray: ${state()}")
            assertFalse(model.waitingForNotification)
            // 主窗口只是出现，不再置前：计时窗是这次点击要看的窗口，留在最前（Mac 先有主窗口，再在其上打开计时窗）。
            assertEquals(activation, model.mainWindowActivation)
            onEdt { model.closeFocusTimerWindow() }
            assertTrue(model.mainWindowVisible)
            assertEquals(0, exits, state())
        }
    }

    @Test
    fun closingTheLastWindowAfterABackgroundButtonExitsWithoutTray() {
        // 五种窗口都跑完再断言，一次看到全部结果。
        val wrong = Aux.entries.mapNotNull { aux ->
            var result: String? = null
            coldStart(tray = false) {
                val uid = onEdt { model.taskCommands.save(TaskDraft(title = "cold start ${aux.name}")) }
                launch(aux)
                click(ToastArguments("TASK_DUE", uid, "complete").encode())
                assertEquals(TaskState.COMPLETED, model.taskCommands.item(uid)?.state)
                // 窗口还开着：操作做完后不退出。
                assertEquals(0, exits, "$aux: ${state()}")
                assertFalse(model.mainWindowVisible)
                onEdt { aux.close(model) }
                if (exits != 1 || model.mainWindowVisible) result = "$aux closed: ${state()}"
            }
            result
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun closingTheLastWindowWithTheTrayKeepsTheAppInTheTray() {
        for (aux in Aux.entries) coldStart(tray = true) {
            val uid = onEdt { model.taskCommands.save(TaskDraft(title = "tray ${aux.name}")) }
            launch(aux)
            click(ToastArguments("TASK_DUE", uid, "complete").encode())
            onEdt { aux.close(model) }
            assertEquals(0, exits, "$aux: ${state()}")
            assertFalse(model.mainWindowVisible)
            // 托盘随后注销（例如在设置里关掉）：主窗口出现，仍不退出。
            onEdt { model.trayAvailabilityChanged(false) }
            assertTrue(model.mainWindowVisible)
            assertEquals(0, exits)
        }
    }

    @Test
    fun onlyTheLastOfSeveralWindowsEndsTheProcess() = coldStart(tray = false) {
        val uid = onEdt { model.taskCommands.save(TaskDraft(title = "several")) }
        launch(Aux.DAILY_BRIEF, Aux.FOCUS, Aux.SETTINGS)
        click(ToastArguments("TASK_DUE", uid, "complete").encode())
        onEdt { Aux.DAILY_BRIEF.close(model) }
        onEdt { Aux.SETTINGS.close(model) }
        assertEquals(0, exits, state())
        onEdt { Aux.FOCUS.close(model) }
        assertEquals(1, exits, state())
        // 重复的关闭请求（例如 Esc 之后的标题栏关闭）不再退出第二次。
        onEdt { Aux.FOCUS.close(model) }
        assertEquals(1, exits)
    }

    @Test
    fun dailyBriefOpenAppShowsTheMainWindowInsteadOfExiting() = coldStart(tray = false) {
        val uid = onEdt { model.taskCommands.save(TaskDraft(title = "open app")) }
        launch(Aux.DAILY_BRIEF)
        click(ToastArguments("TASK_DUE", uid, "complete").encode())
        // DailyBriefWindow 的「打开 Deadliner」：先关闭，再显示主窗口（同一次点击里）。
        onEdt {
            model.closeDailyBrief()
            model.showMainWindow()
        }
        assertTrue(model.mainWindowVisible)
        assertEquals(0, exits, state())
    }

    @Test
    fun ordinaryWindowsDoNotEndAVisibleApp() = runBlocking {
        ColdStart(tray = false).use { app ->
            app.onEdt { app.model.installExit { app.exits++ } }
            for (aux in Aux.entries) {
                app.onEdt { aux.open(app.model) }
                app.onEdt { aux.close(app.model) }
            }
            assertTrue(app.model.mainWindowVisible)
            assertEquals(0, app.exits, app.state())
        }
    }
}

/** 登记退出回调（`Main.kt` 登记关闭模型并结束应用的同一个回调）。 */
private fun AppModel.installExit(exit: () -> Unit) {
    exitHandler = exit
}
