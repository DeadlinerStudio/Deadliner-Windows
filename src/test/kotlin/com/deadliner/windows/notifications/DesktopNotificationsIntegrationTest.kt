package com.deadliner.windows.notifications

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.DesktopToasts
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import java.io.StringReader
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.LinkedBlockingQueue
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*
import org.xml.sax.InputSource

class DesktopNotificationsIntegrationTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val memory = MemoryToastCenter()
    private val nativeCallback = CompletableDeferred<(String) -> Unit>()
    private val toasts = DesktopToasts(Instant::now) { activate -> nativeCallback.complete(activate); memory }
    private val notifications = DesktopNotifications(core.database, settings, toasts)
    private val model = TestAppModels.create(settings, core, notifications = notifications)

    @AfterTest fun close() { notifications.close(); model.close(); toasts.close(); core.close() }

    @Test fun compactOffsetInSyncedRowSchedulesBothRemindersWithoutRewritingTheTask() = runBlocking {
        settings.putBoolean(NotificationSettings.ENABLED_KEY, true)
        settings.putBoolean(NotificationSettings.DAYTIME_KEY, false)
        val due = Instant.now().truncatedTo(ChronoUnit.DAYS).plus(6, ChronoUnit.DAYS).plusSeconds(8 * 3600)
        val compact = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxx").format(due.atOffset(ZoneOffset.of("-03:30")))
        val uid = withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "外部截止时间")) }
        val tasks = core.database.tasks
        tasks.update(assertNotNull(tasks.find(uid)).copy(dueAt = compact))
        notifications.start(model)
        val expected = listOf(due.minusSeconds(86400), due)
        await { toasts.withCenter { it.pending().filter { p -> p.group == "core" }.map { p -> p.at }.sorted() } == expected }
        assertEquals(compact, assertNotNull(tasks.find(uid)).dueAt)
        withContext(Dispatchers.Swing) { model.taskCommands.completeIfActive(uid) }
        await { toasts.withCenter { it.pending().none { p -> p.group == "core" } } == true }
    }

    @Test fun coldStartDrainsBothBackgroundButtonsBeforeExiting() = runBlocking {
        val ids = withContext(Dispatchers.Swing) {
            (1..2).map { model.taskCommands.save(TaskDraft(title = "queued $it")) }
        }
        val click = nativeCallback.await()
        ids.forEach { click(ToastArguments("TASK_DUE", it, "complete").encode()) }
        val events = LinkedBlockingQueue<Pair<Boolean, Int>>()
        withContext(Dispatchers.Swing) {
            model.beginNotificationLaunch()
            var exits = 0
            notifications.onActivationHandled = { button ->
                val pending = notifications.hasPendingActivations
                model.notificationHandled(button) { exits++; notifications.close() }
                events.add(pending to exits)
            }
            notifications.start(model)
        }
        await { events.size == 2 }
        assertEquals(listOf(true to 0, false to 1), events.toList())
        ids.forEach { assertEquals(TaskState.COMPLETED, model.taskCommands.item(it)?.state) }
        assertFalse(model.waitingForNotification)
    }

    @Test fun coldStartButtonFollowedByBodyOpensTheRequestedPageWithoutExiting() = runBlocking {
        val uid = withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "example")) }
        val click = nativeCallback.await()
        click(ToastArguments("TASK_DUE", uid, "complete").encode())
        click("kind=DAILY_SUMMARY")
        val events = LinkedBlockingQueue<Boolean>()
        withContext(Dispatchers.Swing) {
            model.beginNotificationLaunch()
            notifications.onActivationHandled = { button ->
                model.notificationHandled(button) { notifications.close() }
                events.add(button)
            }
            notifications.start(model)
        }
        await { events.size == 2 }
        assertEquals(listOf(true, false), events.toList())
        assertEquals(TaskState.COMPLETED, model.taskCommands.item(uid)?.state)
        assertTrue(model.mainWindowVisible)
        assertEquals(Page.OVERVIEW, model.page)
    }

    @Test fun singleBackgroundButtonStillExitsAsSoonAsTheTaskIsComplete() = runBlocking {
        val uid = withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "single")) }
        nativeCallback.await()(ToastArguments("TASK_DUE", uid, "complete").encode())
        val exited = CompletableDeferred<Unit>()
        withContext(Dispatchers.Swing) {
            model.beginNotificationLaunch()
            notifications.onActivationHandled = { button ->
                model.notificationHandled(button) { notifications.close(); exited.complete(Unit) }
            }
            notifications.start(model)
        }
        withTimeout(5_000) { exited.await() }
        assertEquals(TaskState.COMPLETED, model.taskCommands.item(uid)?.state)
        assertFalse(model.mainWindowVisible)
    }

    @Test fun sqliteChangesScheduleAndCancelTasksAndSummaryThroughCoreMetadata() = runBlocking {
        settings.putBoolean(NotificationSettings.ENABLED_KEY, true)
        settings.putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, true)
        notifications.start(model)
        val uid = withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "example", dueAt = Instant.now().plusSeconds(5 * 86400))) }
        await {
            toasts.withCenter { it.pending().count { p -> p.group == "core" } == 2 && it.pending().any { p -> p.group == "summary" } } == true
        }
        withContext(Dispatchers.Swing) { model.taskCommands.completeIfActive(uid) }
        await { toasts.withCenter { it.pending().none { p -> p.group == "core" } } == true }
        settings.putBoolean(NotificationSettings.ENABLED_KEY, false)
        notifications.refresh(true)
        await { toasts.withCenter { it.pending().isEmpty() } == true }
    }

    @Test fun queuedBodyRoutesCorrectlyAndButtonsDoNotUndoCompletionOrOpenWindows() = runBlocking {
        val completed = LinkedBlockingQueue<Boolean>()
        notifications.onActivationHandled = { completed.add(it) }
        val click = nativeCallback.await()
        click("kind=DAILY_SUMMARY")
        notifications.start(model)
        await { completed.poll() == false }
        assertEquals(Page.OVERVIEW, model.page)
        click("kind=TASK_NEARBY&ownerUid=task")
        await { completed.poll() == false }
        assertEquals(Page.TASKS, model.page)
        click("kind=HABIT_DUE&ownerUid=habit")
        await { completed.poll() == false }
        assertEquals(Page.HABITS, model.page)
        val uid = withContext(Dispatchers.Swing) { model.taskCommands.save(TaskDraft(title = "notification action", dueAt = Instant.now().plusSeconds(5 * 3600))) }
        val args = ToastArguments("TASK_DUE", uid)
        click(args.copy(action = "later", body = "Original body").encode())
        await { completed.poll() == true }
        assertTrue(toasts.withCenter { it.pending().any { p -> p.group == "snooze" } } == true)
        repeat(2) { click(args.copy(action = "complete").encode()); await { completed.poll() == true } }
        assertEquals(TaskState.COMPLETED, model.taskCommands.item(uid)?.state)
        notifications.scheduleDailySummary()
        await { toasts.withCenter { it.pending().none { p -> p.group == "snooze" } } == true }
        assertEquals(Page.HABITS, model.page)
        click(args.copy(action = "delete").encode())
        await { completed.poll() == true }
        assertNull(model.taskCommands.item(uid))
        click("kind=FOCUS_TIMER")
        await { completed.poll() == false }
        assertTrue(model.focusWindowOpen)
        assertEquals(Page.HABITS, model.page)
    }

    @Test fun snoozeFromDeliveredToastRetainsOriginalTextAfterRenameAndIgnoresDeletedTask() = runBlocking {
        val handled = LinkedBlockingQueue<Boolean>()
        notifications.onActivationHandled = { handled.add(it) }
        notifications.start(model)
        val click = nativeCallback.await()
        val draft = TaskDraft(title = "旧标题 + 50% & 🌱", dueAt = Instant.now().plusSeconds(5 * 3600))
        val uid = withContext(Dispatchers.Swing) { model.taskCommands.save(draft) }
        val old = PlannedToast("deadliner.nearby.$uid", "TASK_NEARBY", uid, draft.title, "Original body", Instant.now())
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(ToastContent.xml(old))))
        val later = xml.getElementsByTagName("action").item(1).attributes.getNamedItem("arguments").nodeValue
        withContext(Dispatchers.Swing) { model.taskCommands.save(draft.copy(id = uid, title = "New title")) }
        assertEquals("New title", model.taskCommands.item(uid)?.title)
        click(later)
        await { handled.poll() == true }
        val item = assertNotNull(toasts.withCenter { memory.added.single { it.group == ToastGroup.SNOOZE } })
        assertEquals(old.copy(id = "snooze.$uid", group = ToastGroup.SNOOZE, at = item.at), item)
        withContext(Dispatchers.Swing) { model.taskCommands.delete(uid) }
        notifications.scheduleDailySummary()
        await { toasts.withCenter { it.pending().none { p -> p.group == "snooze" } } == true }
        click(later)
        await { handled.poll() == true }
        assertEquals(1, toasts.withCenter { memory.added.count { it.group == ToastGroup.SNOOZE } })
    }

    @Test fun absentBrokenOrClosedBackendCannotGrantPermission() = runBlocking {
        suspend fun checkUnavailable(factory: () -> ToastCenter?) {
            DesktopToasts(Instant::now) { factory() }.use { unavailable ->
                DesktopNotifications(core.database, settings, unavailable).use { controller ->
                    assertFalse(controller.requestAuthorization())
                    assertTrue(controller.isDenied())
                    assertFalse(unavailable.isAvailable)
                }
            }
        }
        checkUnavailable { null }
        checkUnavailable { error("registration failed") }
        checkUnavailable { throw UnsatisfiedLinkError("missing WinRT") }
        assertTrue(notifications.requestAuthorization())
        toasts.close()
        assertFalse(notifications.requestAuthorization())
        assertTrue(notifications.isDenied())
    }

    @Test fun nativePermissionFailureRevokesAvailabilityButCancellationPropagates() = runBlocking {
        val backend = object : ToastCenter by MemoryToastCenter() {
            var failure: Throwable? = null
            override fun setting(): ToastSetting {
                failure?.let { throw it }
                return ToastSetting.ENABLED
            }
        }
        DesktopToasts(Instant::now) { backend }.use { native ->
            DesktopNotifications(core.database, settings, native).use { controller ->
                assertTrue(controller.requestAuthorization())
                for (error in listOf(IllegalStateException(), UnsatisfiedLinkError())) {
                    native.withCenter { backend.failure = error }
                    assertFalse(controller.requestAuthorization())
                    assertFalse(native.isAvailable)
                    native.withCenter { backend.failure = null }
                    assertTrue(controller.requestAuthorization())
                    assertTrue(native.isAvailable)
                }
                native.withCenter { backend.failure = CancellationException("cancelled") }
                assertFailsWith<CancellationException> { controller.requestAuthorization() }
                controller.close()
                assertFalse(controller.requestAuthorization())
            }
        }
    }

    @Test fun focusPortChecksAuthorizationReplacesRegistrationsAndKeepsExpiredNotifications() = runBlocking {
        toasts.withCenter { memory.permission = ToastSetting.DISABLED }
        assertTrue(notifications.isDenied())
        assertFalse(toasts.isAvailable)
        toasts.withCenter { memory.permission = ToastSetting.UNKNOWN }
        assertTrue(notifications.requestAuthorization())
        val at = Instant.now().plusSeconds(60)
        val tag = "kind=FOCUS_TIMER&ownerUid=uid"
        assertTrue(toasts.schedule("focus-timer.uid", at, "test", "body", tag))
        assertTrue(toasts.schedule("focus-timer.uid", at, "test", "body", tag))
        assertEquals(1, toasts.withCenter { it.pending().size })
        assertTrue(toasts.schedule("focus-timer.uid", at.plusSeconds(5), "test", "body", tag))
        assertEquals(at.plusSeconds(5), toasts.withCenter { it.pending().single().at })
        toasts.removeScheduled("focus-timer.uid")
        await { toasts.withCenter { it.pending().isEmpty() } == true }
        val expired = PlannedToast("focus-timer.uid", "FOCUS_TIMER", "uid", "done", "", Instant.EPOCH, ToastGroup.FOCUS)
        toasts.withCenter { it.schedule(expired) }
        toasts.removeScheduled("focus-timer.uid")
        assertEquals(Instant.EPOCH, toasts.withCenter { it.pending().single().at })
    }

    private suspend fun await(predicate: suspend () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }
}
