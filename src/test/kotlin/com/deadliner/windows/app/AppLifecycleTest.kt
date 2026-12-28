package com.deadliner.windows.app

import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.notifications.NoopNotificationPort
import com.deadliner.windows.notifications.NotificationPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class AppLifecycleTest {
    private class Notifications : NotificationPort by NoopNotificationPort {
        var starts = 0
        var closes = 0
        var failOnClose = false
        override fun start(model: AppModel) { starts++ }
        override fun close() {
            closes++
            if (failOnClose) error("test failure")
        }
    }

    private fun withModel(body: (AppModel, Notifications) -> Unit) {
        TestCore.open().use { core ->
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            val notifications = Notifications()
            runBlocking(Dispatchers.Main) {
                TestAppModels.create(settings, core, notifications = notifications).use { body(it, notifications) }
            }
        }
    }

    @Test
    fun onlyOneSubscriptionAndNoRestartAfterClose() = withModel { model, notifications ->
        var subscriptions = 0
        var unsubscriptions = 0
        val events = SystemWakeEvents { subscriptions++; AutoCloseable { unsubscriptions++ } }
        model.start(events)
        model.start(events)
        model.close()
        model.close()
        model.start(events)
        model.startDailyBrief(events)
        assertEquals(1, notifications.starts)
        assertEquals(1, notifications.closes)
        assertEquals(1, subscriptions)
        assertEquals(1, unsubscriptions)
    }

    @Test
    fun queuedActivationAndTrayDisposalCannotReopenClosedModel() = withModel { model, _ ->
        model.trayAvailabilityChanged(true)
        model.requestMainWindowClose { fail("registered tray should keep the app alive") }
        val tick = model.overviewRefreshTick
        model.close()
        model.trayAvailabilityChanged(false)
        model.showMainWindow()
        model.onActivated()
        assertFalse(model.mainWindowVisible)
        assertFalse(model.hasBeenActivated)
        assertEquals(tick, model.overviewRefreshTick)
    }

    @Test
    fun trayLostWhileBackgroundCommandIsPendingDoesNotCancelExit() = withModel { model, _ ->
        model.beginNotificationLaunch()
        model.trayAvailabilityChanged(true)
        model.trayAvailabilityChanged(false)
        assertTrue(model.waitingForNotification)
        assertFalse(model.mainWindowVisible)
        var exits = 0
        model.notificationHandled(true) { exits++ }
        assertEquals(1, exits)
    }

    @Test
    fun obsoleteWakeCannotConsumeTodaysBrief() = withModel { model, _ ->
        val callbacks = mutableListOf<() -> Unit>()
        val events = SystemWakeEvents { callbacks.add(it); AutoCloseable {} }
        model.dailyBriefHostReady = true
        model.startDailyBrief(events)
        model.startDailyBrief(events)
        model.settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        callbacks.first().invoke()
        assertFalse(model.dailyBriefOpen)
        assertFalse(model.settings.contains(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
        callbacks.last().invoke()
        assertTrue(model.dailyBriefOpen)
        assertTrue(model.settings.contains(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
    }

    @Test
    fun failingPortStillReleasesLaterSubscriptions() = withModel { model, notifications ->
        var stops = 0
        model.startDailyBrief(SystemWakeEvents { AutoCloseable { stops++ } })
        notifications.failOnClose = true
        try {
            assertFailsWith<IllegalStateException> { model.close() }
        } finally {
            notifications.failOnClose = false
        }
        assertEquals(1, stops)
        model.close()
        assertEquals(1, notifications.closes)
    }
}
