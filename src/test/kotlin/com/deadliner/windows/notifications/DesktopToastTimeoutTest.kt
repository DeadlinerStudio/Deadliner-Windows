package com.deadliner.windows.notifications

import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.DesktopToasts
import com.deadliner.windows.platform.FocusAlarmScheduler
import kotlinx.coroutines.*
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*

class DesktopToastTimeoutTest {
    @Test fun queuedNativeRequestTimesOutWithoutAddingAndStartedRequestHasOnlyOneOwner() = runBlocking {
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val delivered = mutableListOf<String>()
        val failed = AtomicInteger()
        val native = object : ToastCenter by MemoryToastCenter() {
            override fun schedule(item: PlannedToast) {
                entered.countDown()
                check(gate.await(8, TimeUnit.SECONDS))
                delivered += item.id
            }
        }
        DesktopToasts(Instant::now) { native }.use { toasts ->
            toasts.setting()
            fun send(id: String) = toasts.schedule(id, Instant.now().plusSeconds(3600), "", "", "kind=FOCUS_TIMER") { failed.incrementAndGet() }
            val started = async(Dispatchers.IO) { send("first") }
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                val queued = async(Dispatchers.IO) { send("second") }
                withTimeout(1_800) {
                    assertTrue(started.await())
                    assertFalse(queued.await())
                }
                assertEquals(0, failed.get())
                assertEquals(1L, gate.count)
            } finally { gate.countDown() }
            assertEquals(listOf("first"), toasts.withCenter { delivered.toList() })
            assertEquals(0, failed.get())
        }
    }

    @Test fun lateFailureAfterNaturalDeadlineAlertsExactlyOnceWhileExplicitCancelRemainsSilent() = runBlocking {
        for (natural in listOf(true, false)) {
            val clock = AtomicReference(Instant.parse("2026-03-26T08:00:00Z"))
            val at = clock.get().plusSeconds(5)
            val gate = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val rings = AtomicInteger()
            val native = object : ToastCenter by MemoryToastCenter() {
                override fun schedule(item: PlannedToast) {
                    entered.countDown()
                    check(gate.await(8, TimeUnit.SECONDS))
                    throw IllegalStateException("simulated failure")
                }
                override fun show(item: PlannedToast) { fail("definitive native failure should use the in-app alert") }
            }
            val settings = SettingsStore(TestDirs.newTempDir("late-focus").resolve("settings.json"))
            settings.putBoolean(NotificationSettings.ENABLED_KEY, true)
            DesktopToasts(clock::get) { native }.use { toasts ->
                toasts.setting()
                FocusAlarmScheduler(settings, toasts, onInAppAlarm = { rings.incrementAndGet() }, now = clock::get).use { focus ->
                    val start = async(Dispatchers.IO) { focus.scheduleCountdown("uid", at.toString(), "") }
                    try {
                        assertTrue(entered.await(2, TimeUnit.SECONDS))
                        withTimeout(1_800) { start.await() }
                        assertEquals(FocusAlarmScheduler.Route.TOAST, focus.route("uid"))
                        if (natural) clock.set(at)
                        focus.cancelCountdown("uid")
                    } finally { gate.countDown() }
                    toasts.withCenter { Unit }
                    if (natural) withTimeout(2_000) { while (rings.get() == 0) delay(10) }
                    assertEquals(if (natural) 1 else 0, rings.get())
                }
            }
        }
    }

    @Test fun closingNotificationsReturnsWhileNativeApartmentIsBlocked() = runBlocking {
        val core = TestCore.open()
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        val model = TestAppModels.create(settings, core)
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val native = object : ToastCenter by MemoryToastCenter() {
            override fun pending(): List<ToastReceipt> {
                entered.countDown()
                check(gate.await(8, TimeUnit.SECONDS))
                return emptyList()
            }
        }
        DesktopToasts(Instant::now) { native }.use { toasts ->
            val notifications = DesktopNotifications(core.database, settings, toasts)
            try {
                notifications.start(model)
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                withTimeout(2_500) { async(Dispatchers.IO) { notifications.close() }.await() }
                assertEquals(1L, gate.count)
            } finally {
                gate.countDown()
                notifications.close()
                model.close()
                core.close()
            }
        }
    }
}
