package com.deadliner.windows.sync

import com.deadliner.domain.task.TaskState
import com.deadliner.sync.SyncTrigger
import com.deadliner.sync.transport.SyncBlob
import com.deadliner.sync.transport.SyncBlobTransport
import com.deadliner.sync.transport.SyncTransportPreconditionFailedException
import com.deadliner.sync.transport.SyncWriteCondition
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.notifications.DesktopNotifications
import com.deadliner.windows.notifications.MemoryToastCenter
import com.deadliner.windows.notifications.ToastArguments
import com.deadliner.windows.platform.DesktopToasts
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.platform.PowerEvents
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.*
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.*

class SyncMigrationControllerTest {
    private val dir = TestDirs.newTempDir("sync-controller")
    private val core = TestCore.open(dir)
    private val settings = SettingsStore(dir.resolve("settings.json"))
    private val credentials = InMemoryCredentialStore()
    private val account = SyncSettings("HTTPS://dav.example.test/folder/", "tester", true)
    private val cloud = MemoryCloud()
    private val transportCalls = AtomicInteger()
    private val httpCalls = AtomicInteger()
    private var response: suspend () -> WebDavHttp.Response = { WebDavHttp.Response(404) }
    private val ports = SyncPorts(
        transport = {
            assertTrue(it.baseUrl.startsWith("https://"))
            transportCalls.incrementAndGet()
            cloud
        },
        http = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                assertEquals("GET", method)
                httpCalls.incrementAndGet()
                return response()
            }
        },
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private fun controller() = SyncController(core.database, settings, credentials, ports, dir.resolve("cloud-backups"), scope) {}
    private var sync = controller()

    @AfterTest fun close() {
        sync.stop()
        scope.cancel()
        core.close()
    }

    @Test fun missingRemoteMustBeConfirmedEvenAfterRestart() = runBlocking(Dispatchers.Main) {
        sync.setBackgroundInterval(60)
        sync.save(account, "sample-app-password")
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        assertEquals(0, transportCalls.get())
        assertEquals(60, SyncSettings.load(settings).backgroundInterval)
        assertFalse(Files.readString(dir.resolve("settings.json")).contains("sample-app-password"))
        sync.stop()
        sync = controller()
        sync.start()
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        assertEquals(2, httpCalls.get())
        assertEquals(0, transportCalls.get())
        sync.cancelPendingSync()
        assertFalse(SyncSettings.load(settings).enabled)
        assertEquals(SyncStatus.Disabled, sync.status)
    }

    @Test fun confirmedFirstDeviceSyncsAndManualCallbackIsRecordedOnce() = runBlocking(Dispatchers.Main) {
        TaskCommands(core.database) {}.save(TaskDraft(title = "test task"))
        sync.setForeground(false)
        sync.save(account, "fixture")
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        sync.confirmCreatingRemoteFile()
        waitFor { transportCalls.get() == 1 && sync.status == SyncStatus.Idle }
        sync.syncNow()
        waitFor { sync.status is SyncStatus.Succeeded }
        delay(100)
        assertEquals(1, sync.log.size)
        assertTrue(cloud.read(SyncSettings.REMOTE_FILE_PATH)?.bytes?.decodeToString()?.contains("test task") == true)
        assertFalse(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
    }

    @Test fun disablingDuringRemoteBackupCannotEnableItAgain() = runBlocking(Dispatchers.Main) {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<WebDavHttp.Response>()
        response = { started.complete(Unit); withContext(NonCancellable) { finish.await() } }
        sync.save(account, "fixture")
        withTimeout(3_000) { started.await() }
        sync.save(account.copy(enabled = false), null)
        finish.complete(WebDavHttp.Response(200, body = """{"formatVersion":6,"snapshot":{"note":"remote"},"changes":[]}""".toByteArray()))
        delay(100)
        assertEquals(SyncStatus.Disabled, sync.status)
        assertEquals(0, transportCalls.get())
        assertNull(sync.lastBackup)
    }

    @Test fun manualRetryAfterBackupFailurePreservesConfirmationAndCoalescesClicks() = runBlocking(Dispatchers.Main) {
        response = { WebDavHttp.Response(401) }
        sync.save(account, "fixture")
        waitFor { sync.status is SyncStatus.Failed }
        val result = CompletableDeferred<WebDavHttp.Response>()
        response = { result.await() }
        sync.syncNow()
        sync.syncNow()
        assertEquals(SyncStatus.BackingUp, sync.status)
        waitFor { httpCalls.get() == 2 }
        result.complete(WebDavHttp.Response(404))
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        sync.syncNow()
        assertEquals(SyncStatus.AwaitingConfirmation, sync.status)
        assertTrue(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
        assertEquals(2, httpCalls.get())
        assertEquals(0, transportCalls.get())
        sync.cancelPendingSync()
        sync.syncNow()
        assertEquals(SyncStatus.Disabled, sync.status)
    }

    @Test fun retryBacksUpBeforeUploadingEvenWhenTheWindowIsInTheBackground() = runBlocking(Dispatchers.Main) {
        sync.setForeground(false)
        sync.setBackgroundInterval(0)
        response = { WebDavHttp.Response(503) }
        sync.save(account, "fixture")
        waitFor { sync.status is SyncStatus.Failed }
        val raw = """{"formatVersion":6,"snapshot":{"note":"original cloud file"},"changes":[]}""".encodeToByteArray()
        response = { WebDavHttp.Response(200, body = raw) }
        TaskCommands(core.database) {}.save(TaskDraft(title = "retry task"))
        sync.syncNow()
        waitFor { sync.status is SyncStatus.Succeeded }
        assertEquals(2, httpCalls.get())
        assertEquals(1, transportCalls.get())
        assertContentEquals(raw, Files.readAllBytes(assertNotNull(sync.lastBackup)))
        assertFalse(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
        assertTrue(cloud.read(SyncSettings.REMOTE_FILE_PATH)!!.bytes.decodeToString().contains("retry task"))
    }

    private class TestPower : PowerEvents {
        lateinit var sleep: () -> Unit
        lateinit var resume: () -> Unit
        override fun subscribe(onSuspend: () -> Unit, onResume: () -> Unit): AutoCloseable {
            sleep = onSuspend
            resume = onResume
            return AutoCloseable { }
        }
    }

    private fun startWithPowerEvents(): TestPower {
        val power = TestPower()
        sync.stop()
        sync = SyncController(
            core.database, settings, credentials, SyncPorts(ports.transport, ports.http, power = power),
            dir.resolve("cloud-backups"), scope, wakeGrace = Duration.ofMillis(40),
        ) {}
        sync.start()
        sync.setForeground(false)
        sync.setBackgroundInterval(0)
        return power
    }

    /** Mac `didWake`：后台唤醒后总补一次，与「后台同步」间隔无关；「仅手动」只是不建计时器（照 Mac）。 */
    @Test fun manualOnlyStillCatchesUpAfterBackgroundWakeAndUploadsLocalChanges() = runBlocking(Dispatchers.Main) {
        val power = startWithPowerEvents()
        sync.configureForTesting(cloud)
        delay(300)
        assertTrue(sync.log.isEmpty())
        power.resume()
        waitFor { sync.log.size == 1 }
        assertTrue(sync.log.single().succeeded)
        val commands = TaskCommands(core.database) {}
        commands.save(TaskDraft(title = "manual-only change"))
        waitFor { cloud.read(SyncSettings.REMOTE_FILE_PATH)?.bytes?.decodeToString()?.contains("manual-only change") == true }
        sync.syncNow()
        waitFor { sync.status is SyncStatus.Succeeded && sync.log.size >= 3 }
    }

    @Test fun suspendedBackupAndManualRetryResumeOnlyAfterWake() = runBlocking(Dispatchers.Main) {
        val power = startWithPowerEvents()
        power.sleep()
        yield()
        response = { WebDavHttp.Response(503) }
        sync.save(account, "fixture")
        delay(150)
        assertEquals(0, httpCalls.get(), "Save should not start a backup while suspended")
        power.resume()
        waitFor { sync.status is SyncStatus.Failed }
        assertEquals(1, httpCalls.get())
        power.sleep()
        yield()
        response = { WebDavHttp.Response(200, body = """{"formatVersion":6,"snapshot":{"note":"remote"},"changes":[]}""".encodeToByteArray()) }
        sync.syncNow()
        sync.syncNow()
        delay(150)
        assertEquals(1, httpCalls.get())
        power.resume()
        waitFor { sync.status is SyncStatus.Succeeded }
        assertEquals(2, httpCalls.get())
        assertEquals(1, sync.log.size)
    }

    @Test fun suspendedManualSyncRunsOnceAfterWakeAndDoesNotFollowAChangedAccount() = runBlocking(Dispatchers.Main) {
        val power = startWithPowerEvents()
        sync.configureForTesting(cloud)
        power.sleep()
        yield()
        sync.syncNow()
        sync.syncNow()
        delay(150)
        assertTrue(sync.log.isEmpty())
        power.resume()
        waitFor { sync.status is SyncStatus.Succeeded }
        assertEquals(1, sync.log.size)

        power.sleep()
        yield()
        sync.syncNow()
        val replacementReads = AtomicInteger()
        sync.configureForTesting(object : SyncBlobTransport by MemoryCloud() {
            override suspend fun read(path: String): SyncBlob? {
                replacementReads.incrementAndGet()
                throw TransientNetworkException("fixture: connection refused")
            }
        })
        power.resume()
        // 等待期里点的手动请求随换账号作废；后台照 Mac 补的是 PERIODIC，第一次临时错误只静默记录，不按手动结果显示失败。
        waitFor { sync.log.size == 2 }
        delay(150)
        assertEquals(2, sync.log.size)
        assertEquals(1, replacementReads.get())
        assertEquals(SyncController.transientMessage, sync.log.first().message)
        assertIsNot<SyncStatus.Failed>(sync.status)
    }

    @Test fun manualSyncJoiningBackgroundWakeReportsOneManualFailure() = runBlocking(Dispatchers.Main) {
        val power = startWithPowerEvents()
        sync.setBackgroundInterval(15)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val reads = AtomicInteger()
        val cause = "fixture: connection refused"
        sync.configureForTesting(object : SyncBlobTransport by cloud {
            override suspend fun read(path: String): SyncBlob? {
                reads.incrementAndGet()
                started.complete(Unit)
                finish.await()
                throw TransientNetworkException(cause)
            }
        })
        power.resume()
        withTimeout(3_000) { started.await() }
        sync.syncNow()
        sync.syncNow()
        finish.complete(Unit)
        waitFor { sync.status is SyncStatus.Failed }
        delay(150)
        assertEquals(1, reads.get())
        assertEquals(tr("连不上服务器，请检查网络或 VPN（%@）", cause), sync.log.single().message)
    }

    @Test fun stopBeforeQueuedSaveDoesNotOverwriteCredentials() = runBlocking(Dispatchers.Main) {
        sync.stop()
        val queued = ArrayDeque<Runnable>()
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { queued.addLast(block) }
        }
        sync = SyncController(core.database, settings, credentials, ports, dir.resolve("cloud-backups"), scope, io) {}
        val saved = account.copy(serverURL = "https://dav.example.test/folder/")
        assertTrue(SyncCredentials.setPassword(credentials, saved, "old"))
        val saving = launch(start = CoroutineStart.UNDISPATCHED) { sync.save(account, "new") }
        sync.stop()
        queued.removeFirst().run()
        withTimeout(3_000) { saving.join() }
        assertEquals("old", SyncCredentials.password(credentials, saved))
        assertFalse(SyncSettings.load(settings).enabled)
    }

    @Test fun stopCancelsInFlightProbeAndRejectsLateProbes() = runBlocking(Dispatchers.Main) {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val http = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }
        sync.stop()
        sync = SyncController(core.database, settings, credentials, SyncPorts(ports.transport, http), dir.resolve("cloud-backups"), scope) {}
        val checking = async { sync.probe(account, "fixture") }
        withTimeout(3_000) { started.await() }
        sync.stop()
        withTimeout(3_000) { cancelled.await() }
        assertFailsWith<CancellationException> { checking.await() }
        assertFailsWith<CancellationException> { sync.probe(account, "fixture") }
        Unit
    }

    /** Mac 不论前后台、不论间隔都把真实网络状态交给 Core：「仅手动」时后台的本地修改照样在 0.4 秒后上传，同步途中的修改不丢。 */
    @Test fun manualOnlyUploadsBackgroundChangesIncludingThoseMadeDuringASync() = runBlocking(Dispatchers.Main) {
        val commands = TaskCommands(core.database) {}
        val readStarted = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        sync.setForeground(false)
        sync.configureForTesting(object : SyncBlobTransport by cloud {
            override suspend fun read(path: String): SyncBlob? {
                readStarted.complete(Unit)
                resume.await()
                return cloud.read(path)
            }
        })
        sync.setBackgroundInterval(0)
        commands.save(TaskDraft(title = "background"))
        withTimeout(5_000) { readStarted.await() }
        commands.save(TaskDraft(title = "during sync"))
        resume.complete(Unit)
        waitFor { sync.status is SyncStatus.Succeeded }
        val path = SyncSettings.REMOTE_FILE_PATH
        waitFor { cloud.read(path)?.bytes?.decodeToString()?.contains("during sync") == true }
        commands.save(TaskDraft(title = "after sync"))
        waitFor { cloud.read(path)?.bytes?.decodeToString()?.contains("after sync") == true }
        assertTrue(sync.log.all { it.succeeded })
    }

    /** 通知按钮的修改照 Mac 在后台上传，「仅手动」不拦（冷启动、主窗口失焦后都一样）。 */
    @Test fun manualOnlyStillUploadsNotificationCompletionsOnColdStartAndAfterDeactivation() = runBlocking(Dispatchers.Main) {
        sync.stop()
        val saved = account.copy(serverURL = "https://dav.example.test/folder/", backgroundInterval = 0)
        saved.save(settings)
        assertTrue(SyncCredentials.setPassword(credentials, saved, "fixture"))
        val callback = CompletableDeferred<(String) -> Unit>()
        val toasts = DesktopToasts(Instant::now) { activate -> callback.complete(activate); MemoryToastCenter() }
        val notifications = DesktopNotifications(core.database, settings, toasts)
        val model = TestAppModels.create(settings, core, credentials = credentials, notifications = notifications, syncPorts = ports)
        try {
            val click = withTimeout(5_000) { callback.await() }
            val first = model.taskCommands.save(TaskDraft(title = "cold start"))
            val second = model.taskCommands.save(TaskDraft(title = "minimized"))
            model.beginNotificationLaunch()
            click(ToastArguments("TASK_DUE", first, "complete").encode())
            model.start()
            waitFor { transportCalls.get() == 1 && model.taskCommands.item(first)?.state == TaskState.COMPLETED }
            val path = SyncSettings.REMOTE_FILE_PATH
            waitFor { cloud.read(path) != null && model.sync.status is SyncStatus.Succeeded }
            settle { model.sync.log.size }
            val previous = assertNotNull(cloud.read(path))
            model.onDeactivated()
            click(ToastArguments("TASK_DUE", second, "complete").encode())
            waitFor { model.taskCommands.item(second)?.state == TaskState.COMPLETED }
            waitFor { cloud.read(path)?.version != previous.version }
            assertTrue(model.sync.log.all { it.succeeded })
        } finally {
            model.close()
            toasts.close()
        }
    }

    private suspend fun startWithUnfinishedBackup() {
        sync.stop()
        val saved = account.copy(serverURL = "https://dav.example.test/folder/", backgroundInterval = 0)
        saved.save(settings, requiresPreflight = true)
        assertTrue(SyncCredentials.setPassword(credentials, saved, "fixture"))
        sync = controller()
        sync.setForeground(false)
        sync.start()
    }

    /** 未完成的预检在后台冷启动时照常先备份（「仅手动」只管后台计时器）；404 仍要用户确认才写云端。 */
    @Test fun unfinishedBackupRunsOnBackgroundColdStartEvenInManualOnlyMode() = runBlocking(Dispatchers.Main) {
        startWithUnfinishedBackup()
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        sync.syncNow()
        sync.syncNow()
        sync.setForeground(true)
        sync.setBackgroundInterval(15)
        delay(150)
        assertEquals(SyncStatus.AwaitingConfirmation, sync.status)
        assertEquals(1, httpCalls.get())
        assertEquals(0, transportCalls.get())
        assertTrue(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
        sync.cancelPendingSync()
        assertEquals(SyncStatus.Disabled, sync.status)
        assertEquals(0, transportCalls.get())
    }

    @Test fun accountChangeResetsRetriesAndClearsOldLogAndBackupReference() = runBlocking(Dispatchers.Main) {
        sync.stop()
        sync = SyncController(
            core.database, settings, credentials, ports, dir.resolve("cloud-backups"), scope,
            transientRetry = Duration.ofMillis(500),
        ) {}
        sync.setForeground(false)
        response = { WebDavHttp.Response(200, body = """{"formatVersion":6,"snapshot":{"note":"backup A"},"changes":[]}""".encodeToByteArray()) }
        sync.save(account, "fixture A")
        waitFor { sync.status == SyncStatus.Idle }
        val oldBackup = assertNotNull(sync.lastBackup)
        core.database.setSyncNetworkAvailable(false)
        sync.syncNow()
        waitFor { sync.log.size == 1 }
        assertEquals(SyncController.transientMessage, sync.log.single().message)

        response = { WebDavHttp.Response(404) }
        val second = account.copy(username = "second")
        sync.save(second, "fixture B")
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        assertTrue(sync.log.isEmpty())
        assertNull(sync.lastBackup)
        assertEquals("""{"formatVersion":6,"snapshot":{"note":"backup A"},"changes":[]}""", Files.readString(oldBackup))
        sync.confirmCreatingRemoteFile()
        waitFor { transportCalls.get() == 2 }
        core.database.setSyncNetworkAvailable(false)
        sync.syncNow()
        waitFor { sync.log.size == 1 }
        assertEquals(SyncStatus.Idle, sync.status)
        assertEquals(SyncController.transientMessage, sync.log.single().message)
        core.database.setSyncNetworkAvailable(true)
        waitFor { sync.status is SyncStatus.Succeeded }
        assertEquals(2, sync.log.size)

        response = { WebDavHttp.Response(401) }
        sync.save(second.copy(serverURL = "https://second.example.test/"), "fixture C")
        waitFor { sync.status is SyncStatus.Failed }
        assertTrue(sync.log.isEmpty())
        assertNull(sync.lastBackup)
    }

    @Test fun existingRemoteIsCopiedBeforeTheFirstSync() = runBlocking(Dispatchers.Main) {
        val raw = " { \"formatVersion\" : 6, \"snapshot\": {}, \"changes\": [] }\r\n".encodeToByteArray()
        val finish = CompletableDeferred<WebDavHttp.Response>()
        response = { finish.await() }
        sync.setForeground(false)
        sync.save(account, "fixture")
        assertEquals(SyncStatus.BackingUp, sync.status)
        assertNull(sync.lastBackup)
        assertEquals(0, transportCalls.get())
        finish.complete(WebDavHttp.Response(200, body = raw))
        waitFor { sync.status == SyncStatus.Idle && transportCalls.get() == 1 }
        val file = assertNotNull(sync.lastBackup)
        assertEquals(dir.resolve("cloud-backups"), file.parent)
        assertTrue(file.fileName.toString().matches(Regex("""kmp-changelog-v1-\d{4}-\d{2}-\d{2}T\d{2}-\d{2}-\d{2}Z\.json""")))
        assertContentEquals(raw, Files.readAllBytes(file))
        sync.syncNow()
        assertEquals(SyncStatus.Syncing, sync.status)
        waitFor { sync.status is SyncStatus.Succeeded }
        assertEquals(1, sync.log.size)
    }

    @Test fun manualFailureAfterStartingTransportShowsTheReasonOnce() = runBlocking(Dispatchers.Main) {
        sync.setForeground(false)
        val cause = "fixture: connection refused"
        sync.configureForTesting(object : SyncBlobTransport by cloud {
            override suspend fun read(path: String): SyncBlob? = throw TransientNetworkException(cause)
        })
        sync.syncNow()
        waitFor { sync.log.isNotEmpty() }
        assertEquals(tr("连不上服务器，请检查网络或 VPN（%@）", cause), assertIs<SyncStatus.Failed>(sync.status).message)
        assertEquals(1, sync.log.size)
        assertEquals((sync.status as SyncStatus.Failed).message, sync.log.single().message)
    }

    @Test fun queuedAutomaticSuccessDoesNotConsumeTheNextManualFailure() = runBlocking(Dispatchers.Main) {
        val reads = AtomicInteger()
        val cause = "fixture: connection refused"
        sync.configureForTesting(object : SyncBlobTransport by cloud {
            override suspend fun read(path: String): SyncBlob? {
                if (reads.incrementAndGet() > 1) throw TransientNetworkException(cause)
                return cloud.read(path)
            }
        })
        // 等 Core 的自动任务结束，但让它已排入 EDT 的回调留在队列里，模拟用户先点到同步。
        runBlocking(Dispatchers.Default) {
            withTimeout(5_000) { assertTrue(core.database.requestSync(SyncTrigger.PERIODIC).succeeded) }
        }
        sync.syncNow()
        sync.syncNow()
        waitFor { sync.log.size >= 2 }
        assertEquals(2, reads.get())
        assertEquals(2, sync.log.size)
        assertTrue(sync.log.last().succeeded)
        assertEquals(tr("连不上服务器，请检查网络或 VPN（%@）", cause), assertIs<SyncStatus.Failed>(sync.status).message)
        assertEquals((sync.status as SyncStatus.Failed).message, sync.log.first().message)
    }

    @Test fun secondOfflineFailureSupersedesTheFirstBackgroundRetry() = runBlocking(Dispatchers.Main) {
        sync.stop()
        sync = SyncController(
            core.database, settings, credentials, ports, dir.resolve("cloud-backups"), scope,
            transientRetry = Duration.ofMillis(350),
        ) {}
        sync.setForeground(false)
        sync.configureForTesting(cloud)
        core.database.setSyncNetworkAvailable(false)
        sync.syncNow()
        waitFor { sync.log.size == 1 }
        sync.syncNow()
        waitFor { sync.log.size == 2 }
        assertIs<SyncStatus.Failed>(sync.status)
        core.database.setSyncNetworkAvailable(true)
        delay(700)
        assertEquals(2, sync.log.size)
        assertTrue(sync.status is SyncStatus.Failed)
    }

    @Test fun stoppedControllerCannotChangeTheBackgroundInterval() = runBlocking(Dispatchers.Main) {
        sync.setBackgroundInterval(60)
        sync.stop()
        sync.setBackgroundInterval(0)
        assertEquals(60, SyncSettings.load(settings).backgroundInterval)
        assertEquals(60, sync.settings.backgroundInterval)
    }

    @Test fun confirmingMissingRemoteAfterManualRetryStillRunsTheRequestedSync() = runBlocking(Dispatchers.Main) {
        response = { WebDavHttp.Response(503) }
        startWithUnfinishedBackup()
        waitFor { sync.status is SyncStatus.Failed }
        response = { WebDavHttp.Response(404) }
        TaskCommands(core.database) {}.save(TaskDraft(title = "retry task"))
        sync.syncNow()
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        assertNull(cloud.read(SyncSettings.REMOTE_FILE_PATH))
        sync.confirmCreatingRemoteFile()
        waitFor { transportCalls.get() == 1 }
        waitFor { sync.status is SyncStatus.Succeeded }
        assertEquals(1, sync.log.size)
        assertTrue(cloud.read(SyncSettings.REMOTE_FILE_PATH)!!.bytes.decodeToString().contains("retry task"))
    }

    @Test fun twoOfflineRequestsGoFromQuietToFailedWithoutTouchingTransport() = runBlocking(Dispatchers.Main) {
        sync.setForeground(false)
        val reads = AtomicInteger()
        sync.configureForTesting(object : SyncBlobTransport by cloud {
            override suspend fun read(path: String): SyncBlob? {
                reads.incrementAndGet()
                return cloud.read(path)
            }
        })
        core.database.setSyncNetworkAvailable(false)
        sync.syncNow()
        waitFor { sync.log.size == 1 }
        assertEquals(SyncStatus.Idle, sync.status)
        assertEquals(SyncController.transientMessage, sync.log.single().message)
        sync.syncNow()
        waitFor { sync.log.size == 2 }
        assertEquals(tr("连不上服务器，请检查网络或 VPN（%@）", "Network is unavailable"), assertIs<SyncStatus.Failed>(sync.status).message)
        assertEquals((sync.status as SyncStatus.Failed).message, sync.log.first().message)
        assertEquals(SyncController.transientMessage, sync.log.last().message)
        assertEquals(0, reads.get())
    }

    @Test fun invalidSettingsAndFailedPreflightNeverAttachATransport() = runBlocking(Dispatchers.Main) {
        assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = ""), "pw") }
        assertFalse(SyncSettings.load(settings).enabled)
        assertFailsWith<SyncSettingsException> { sync.save(account, null) }
        assertTrue(SyncSettings.load(settings).enabled)
        assertEquals(0, httpCalls.get())
        for (status in listOf(401, 403)) {
            response = { WebDavHttp.Response(status) }
            sync.save(account, "fixture")
            waitFor { sync.status is SyncStatus.Failed }
            assertEquals(tr("备份云端数据失败：用户名或应用密码不正确"), assertIs<SyncStatus.Failed>(sync.status).message)
            assertEquals(0, transportCalls.get())
        }
        assertFalse(sync.log.any())
    }

    /** A37 a（照 Mac `save` :110-113）：启用却没有密码时只抛错；设置已保存为 enabled，状态不变，旧配置继续同步，不为新账号发任何请求。 */
    @Test fun changingToAnAccountWithoutACredentialKeepsThePreviousSyncAndStatus() = runBlocking(Dispatchers.Main) {
        sync.setForeground(false)
        sync.configureForTesting(cloud)
        sync.syncNow()
        waitFor { sync.status is SyncStatus.Succeeded }
        val before = sync.status
        val error = assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = "new account"), null) }
        assertEquals(tr("请填写应用密码"), error.message)
        assertEquals(before, sync.status)
        assertEquals("new account", SyncSettings.load(settings).username)
        assertTrue(SyncSettings.load(settings).enabled)
        TaskCommands(core.database) {}.save(TaskDraft(title = "kept syncing"))
        waitFor { cloud.read(SyncSettings.REMOTE_FILE_PATH)?.bytes?.decodeToString()?.contains("kept syncing") == true }
        assertEquals(0, httpCalls.get())
        assertEquals(0, transportCalls.get())
    }

    /**
     * 复审 stores-data/0：启用却没填密码地改成另一个账号时只抛错（A37 a），原账号照常同步，所以它的同步日志和「启用前的云端备份」
     * 都要留着（Mac `save` 从不清这两项）。只有真的换了账号（已停掉旧配置）才清，见 [accountChangeResetsRetriesAndClearsOldLogAndBackupReference]。
     */
    @Test fun failedSaveWithoutPasswordKeepsTheRunningAccountsLogAndBackup() = runBlocking(Dispatchers.Main) {
        sync.setForeground(false)
        response = { WebDavHttp.Response(200, body = """{"formatVersion":6,"snapshot":{"note":"backup A"},"changes":[]}""".encodeToByteArray()) }
        sync.save(account, "fixture A")
        waitFor { sync.status == SyncStatus.Idle && transportCalls.get() == 1 }
        val backup = assertNotNull(sync.lastBackup)
        sync.syncNow()
        waitFor { sync.status is SyncStatus.Succeeded }
        val log = sync.log
        assertEquals(1, log.size)

        assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = "other"), null) }
        assertIs<SyncStatus.Succeeded>(sync.status)
        assertEquals(log, sync.log)
        assertEquals(backup, sync.lastBackup)
        // 原账号继续同步，结果接着记在同一份日志里。
        TaskCommands(core.database) {}.save(TaskDraft(title = "still syncing"))
        waitFor { sync.log.size == 2 }
        assertEquals(backup, sync.lastBackup)
        // 之后带密码再保存这个已存的新账号，才真的换账号：这时清掉原账号的日志和备份引用。
        response = { WebDavHttp.Response(404) }
        sync.save(account.copy(username = "other"), "fixture B")
        waitFor { sync.status == SyncStatus.AwaitingConfirmation }
        assertTrue(sync.log.isEmpty())
        assertNull(sync.lastBackup)
    }

    /**
     * 复审 stores-data/1：启动时读已存（未启用）账号的密码还没回来，用户就保存了没有密码的另一个账号（A37 a，代数不变）。
     * 晚到的读取结果属于原账号，不能把 hasPassword 改回 true（否则密码框显示「已保存在钥匙串」、「检测服务器」可以点）。
     */
    @Test fun lateStartupCredentialReadDoesNotOverrideALaterSave() = runBlocking(Dispatchers.Main) {
        sync.stop()
        val saved = account.copy(enabled = false)
        saved.save(settings, requiresPreflight = false)
        assertTrue(SyncCredentials.setPassword(credentials, saved, "fixture A"))
        val release = java.util.concurrent.CountDownLatch(1)
        val lateRead = CompletableDeferred<Unit>()
        val blocking = object : com.deadliner.windows.platform.CredentialStore by credentials {
            override fun read(service: String, account: String): String? {
                if (account != SyncCredentials.account(saved)) return credentials.read(service, account)
                release.await()
                return credentials.read(service, account).also { lateRead.complete(Unit) }
            }
        }
        sync = SyncController(core.database, settings, blocking, ports, dir.resolve("cloud-backups"), scope) {}
        sync.start()
        assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = "other"), null) }
        assertFalse(sync.hasPassword)
        release.countDown()
        lateRead.await()
        repeat(20) { yield(); delay(10) }
        assertFalse(sync.hasPassword, "no password is stored for the saved account \"other\"")
        assertEquals(SyncStatus.Disabled, sync.status)
        assertEquals("other", sync.settings.username)
    }

    private suspend fun waitFor(condition: suspend () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(10)
    }

    /** 等到 [value] 连续 1 秒不变（Core 写入后 0.4 秒合并上传，上传途中的修改会再排一次）。 */
    private suspend fun settle(value: () -> Int) = withTimeout(10_000) {
        while (true) {
            val before = value()
            delay(1_000)
            if (value() == before) break
        }
    }

    private class MemoryCloud : SyncBlobTransport {
        private val files = mutableMapOf<String, SyncBlob>()
        private var version = 0

        override suspend fun read(path: String): SyncBlob? = synchronized(files) { files[path] }

        override suspend fun write(path: String, bytes: ByteArray, condition: SyncWriteCondition) {
            synchronized(files) {
                val current = files[path]
                if (condition == SyncWriteCondition.CreateOnly && current != null ||
                    condition is SyncWriteCondition.MatchVersion && current?.version != condition.value) {
                    throw SyncTransportPreconditionFailedException()
                }
                files[path] = SyncBlob(bytes.copyOf(), "v${++version}")
            }
        }

        override suspend fun ensureCollection(path: String) = true
    }
}
