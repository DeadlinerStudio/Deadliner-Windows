package com.deadliner.windows.notifications

import com.deadliner.sync.transport.SyncBlob
import com.deadliner.sync.transport.SyncBlobTransport
import com.deadliner.sync.transport.SyncWriteCondition
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.DesktopToasts
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 仅用临时数据库、合成的 Core 变更日志与内存通知中心，无系统通知和网络访问。 */
class NotificationLifecycleTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)).apply {
        putBoolean(NotificationSettings.ENABLED_KEY, true)
        putBoolean(NotificationSettings.DAYTIME_KEY, false)
    }
    private val memory = MemoryToastCenter()
    private val toasts = DesktopToasts(Instant::now) { memory }
    private val notifications = DesktopNotifications(core.database, settings, toasts)
    private val model = TestAppModels.create(settings, core, notifications = notifications)

    @AfterTest fun close() {
        model.close()
        toasts.close()
        core.close()
    }

    private suspend fun await(predicate: suspend () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    @Test fun remoteMergeReplacesBothScheduledRemindersWithoutManualRefresh() = runBlocking(Dispatchers.Swing) {
        val due = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(5 * 86400)
        val uid = model.taskCommands.save(TaskDraft(title = "原计划", dueAt = due))
        notifications.start(model)
        suspend fun scheduled() = toasts.withCenter { center ->
            center.pending().filter { it.group == ToastGroup.CORE.key }.map { it.at }.sorted()
        }
        await { scheduled() == listOf(due.minusSeconds(86400), due) }
        val changed = due.plusSeconds(3 * 86400)
        val payload = TestCore.open().use { source ->
            source.database.sync.mergeRemotePayload(core.database.sync.mergeRemotePayload(null).payload)
            val commands = TaskCommands(source.database, clock = { Instant.now().plusSeconds(5) }) {}
            commands.save(assertNotNull(commands.draft(uid)).copy(title = "新计划", dueAt = changed))
            assertNotNull(source.database.sync.mergeRemotePayload(null).payload).encodeToByteArray()
        }
        model.sync.configureForTesting(object : SyncBlobTransport {
            private var blob = SyncBlob(payload, "v1")
            override suspend fun ensureCollection(path: String) = true
            override suspend fun read(path: String) = blob
            override suspend fun write(path: String, bytes: ByteArray, condition: SyncWriteCondition) {
                blob = SyncBlob(bytes.copyOf(), "v2")
            }
        })
        model.sync.syncNow()
        await { model.sync.log.any { it.succeeded && it.applied > 0 } }
        assertEquals("新计划", model.taskCommands.item(uid)?.title)
        await { scheduled() == listOf(changed.minusSeconds(86400), changed) }
        assertTrue(toasts.withCenter { memory.added.takeLast(2).all { it.title == "新计划" && it.uid == uid } } == true)
    }

    @Test fun passedSummaryTimeUsesTomorrowAndReplacesOnlyTheLatestCountsUntilDisabled() = runBlocking {
        val now = Instant.parse("2026-03-26T14:00:00Z")
        val next = Instant.parse("2026-03-27T09:00:00Z")
        settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, true)
        DesktopNotifications(core.database, settings, toasts, { now }, { ZoneOffset.UTC }).use { controller ->
            controller.start(model)
            suspend fun summary() = toasts.withCenter { center ->
                center.pending().singleOrNull { it.group == ToastGroup.SUMMARY.key }
            }
            val empty = ToastContent.receipt(NotificationPlanner.summary(emptyList(), 540, now, ZoneOffset.UTC))
            assertEquals(next, empty.at)
            await { summary() == empty }
            val id = withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "进行中")) }
            val one = ToastContent.receipt(NotificationPlanner.summary(listOf(null), 540, now, ZoneOffset.UTC))
            assertTrue(empty.signature != one.signature)
            await { summary() == one }
            withContext(Dispatchers.Swing) { model.taskCommands.completeIfActive(id) }
            await { summary() == empty }
            settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, false)
            controller.refresh()
            await { toasts.withCenter { it.pending().none { p -> p.group == ToastGroup.SUMMARY.key } } == true }
        }
    }

    @Test fun failedReminderSurvivesUntilNextReconciliationWithoutDuplicatingTheSuccessfulOne() = runBlocking {
        val center = object : ToastCenter by memory {
            var failFirst = true
            override fun schedule(item: PlannedToast) {
                if (failFirst) {
                    failFirst = false
                    error("simulated transient failure")
                }
                memory.schedule(item)
            }
        }
        val due = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(5 * 86400)
        withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "补排", dueAt = due)) }
        DesktopToasts(Instant::now) { center }.use { backend ->
            DesktopNotifications(core.database, settings, backend).use { controller ->
                controller.start(model)
                suspend fun times() = backend.withCenter { it.pending().map { entry -> entry.at }.sorted() }
                await { times() == listOf(due) }
                controller.scheduleDailySummary()
                await { times() == listOf(due.minusSeconds(86400), due) }
                assertEquals(2, backend.withCenter { memory.added.size })
            }
        }
    }

    @Test fun disableImmediatelyBeforeExitClearsCoreAndSummaryEvenWhenRefreshIsQueued() = runBlocking {
        settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, true)
        withContext(Dispatchers.Swing) {
            model.taskCommands.save(TaskDraft(title = "退出前关闭通知", dueAt = Instant.now().plusSeconds(5 * 86400)))
        }
        notifications.start(model)
        await { toasts.withCenter { it.pending().size == 3 } == true }
        // 等待上一轮排程收尾。让接下来的设置刷新排在别的数据库工作之后。
        withContext(CoreDispatchers.db) {}
        settings.putBoolean(NotificationSettings.ENABLED_KEY, false)
        CoreDispatchers.db.executor.execute { Thread.sleep(150) }
        notifications.refresh(force = true)
        notifications.close()
        assertEquals(emptyList(), toasts.withCenter { it.pending() })
    }

    @Test fun delayedCenterQueryCannotRecreateADisabledSummary() = runBlocking {
        settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, true)
        val gate = CountDownLatch(1)
        val started = CountDownLatch(1)
        val holdNextRead = AtomicBoolean()
        val center = object : ToastCenter by memory {
            override fun pending(): List<ToastReceipt> {
                val snapshot = memory.pending()
                if (holdNextRead.compareAndSet(true, false)) {
                    started.countDown()
                    check(gate.await(5, TimeUnit.SECONDS))
                }
                return snapshot
            }
        }
        DesktopToasts(Instant::now) { center }.use { backend ->
            DesktopNotifications(core.database, settings, backend).use { controller ->
                controller.start(model)
                await { backend.withCenter { it.pending().any { row -> row.group == ToastGroup.SUMMARY.key } } == true }
                withContext(CoreDispatchers.db) {}
                backend.withCenter { memory.added.clear() }
                settings.putInt(NotificationSettings.DAILY_SUMMARY_MINUTES_KEY, 720)
                holdNextRead.set(true)
                controller.scheduleDailySummary()
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, false)
                    controller.refresh()
                } finally { gate.countDown() }
                await { backend.withCenter { it.pending().none { row -> row.group == ToastGroup.SUMMARY.key } } == true }
                assertEquals(emptyList(), backend.withCenter { memory.added.filter { item -> item.group == ToastGroup.SUMMARY } })
            }
        }
    }
}
