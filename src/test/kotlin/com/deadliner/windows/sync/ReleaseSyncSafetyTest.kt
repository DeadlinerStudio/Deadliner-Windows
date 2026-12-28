package com.deadliner.windows.sync

import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.*
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Only the process-local 127.0.0.1 fixture receives HTTP requests. All credentials are synthetic. */
class ReleaseSyncSafetyTest {
    private val dir = TestDirs.newTempDir("sync-safety")
    private val core = TestCore.open(dir)
    private val settings = SettingsStore(dir.resolve("settings.json"))
    private val credentials = InMemoryCredentialStore()
    private val server = LoopbackWebDav()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val account = SyncSettings(server.base, "tester", true)
    private var attached = 0
    private val sync = SyncController(core.database, settings, credentials,
        SyncPorts({ attached++; throw IllegalArgumentException("no transport may be configured") }, OkHttpWebDav()),
        dir.resolve("cloud-backups"), scope) {}

    @AfterTest
    fun close() {
        sync.stop()
        scope.cancel()
        server.close()
        core.close()
    }

    private suspend fun awaitResult(check: () -> Boolean) = withTimeout(5_000) {
        while (!check()) delay(10)
    }

    @Test fun probeNeverTreatsAFragmentOrQueryAsAWebDavDirectory() = runBlocking {
        for (suffix in listOf("#folder", "?folder", "folder?q=1", "folder#tab")) {
            val form = account.copy(serverURL = server.base + suffix)
            val checks = sync.probe(form, "sample")
            assertEquals(emptyList(), server.requests.toList(), "Invalid base must not allow PUT or DELETE at the directory path")
            assertEquals("url", checks.single().id)
            assertEquals(ProbeCheck.State.FAILED, checks.single().state)
            assertNotNull(form.validationError)
            assertFailsWith<SyncSettingsException> { sync.save(form, "sample") }
            assertFailsWith<SyncSettingsException> {
                RemoteBackup(form, "sample", OkHttpWebDav(), dir).run()
            }
        }
        assertEquals(0, attached)
        assertTrue(server.requests.isEmpty())
        assertNull(account.copy(serverURL = server.base + "name%23sub%3Fdir/电子 邮件@home/").validationError)
    }

    @Test fun savedUrlsCannotExposeCredentialsEvenWhenSyncIsOff() = runBlocking {
        val embedded = server.base.replace("://", "://test:synthetic-secret@")
        for (enabled in listOf(false, true)) {
            val form = account.copy(serverURL = embedded, enabled = enabled)
            assertFailsWith<SyncSettingsException> { sync.save(form, "sample") }
            assertNull(SyncCredentials.password(credentials, form))
            assertFailsWith<SyncSettingsException> { form.save(settings) }
            assertNotNull(form.validationError)
        }
        assertFalse(Files.readString(dir.resolve("settings.json")).contains("synthetic-secret"))
        assertTrue(server.requests.isEmpty())
    }

    @Test fun validProbeWritesAndDeletesOnlyItsOwnTemporaryFile() = runBlocking {
        server.putRemote("existing sync data")
        sync.probe(account, "sample")
        val changes = server.requests.filter { it.startsWith("PUT ") || it.startsWith("DELETE ") }
        assertTrue(changes.any { it.startsWith("PUT ") })
        assertTrue(changes.last().startsWith("DELETE "))
        assertTrue(changes.all { it.substringAfter(' ').matches(Regex("/dav/Deadliner/\\.win-probe-[0-9A-F]{8}\\.txt")) })
        assertEquals(1, changes.map { it.substringAfter(' ') }.distinct().size)
        assertEquals("existing sync data", server.remoteText())
    }

    @Test fun delayed404CannotPromptForADifferentAccount() = runBlocking(Dispatchers.Main) {
        val gate = server.holdGets()
        try {
            sync.save(account, "sample")
            withContext(Dispatchers.IO) { assertTrue(server.getStarted.await(5, TimeUnit.SECONDS)) }
            assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = "second"), null) }
            assertEquals(SyncStatus.BackingUp, sync.status)
        } finally { gate.countDown() }
        awaitResult { sync.status != SyncStatus.BackingUp }
        assertIs<SyncStatus.Failed>(sync.status)
        assertTrue(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
        assertEquals(0, attached)
        assertEquals(listOf("tester"), server.authorizedUsers.toList())
    }

    @Test fun old404DoesNotApproveAnotherAccountIfItsPasswordBecomesAvailable() = runBlocking(Dispatchers.Main) {
        sync.save(account, "sample")
        awaitResult { sync.status == SyncStatus.AwaitingConfirmation }
        val other = account.copy(username = "second")
        assertFailsWith<SyncSettingsException> { sync.save(other, null) }
        assertTrue(SyncCredentials.setPassword(credentials, other, "second-sample"))
        sync.confirmCreatingRemoteFile()
        awaitResult { attached > 0 || server.requests.size > 1 || sync.status is SyncStatus.Failed }
        assertEquals(0, attached)
        assertTrue(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
        if (server.requests.size > 1) {
            awaitResult { sync.status == SyncStatus.AwaitingConfirmation }
            assertEquals(listOf("tester", "second"), server.authorizedUsers.toList())
        }
    }

    @Test fun onlyTheCurrentlyDisplayed404MayBeConfirmedOrCancelled() = runBlocking(Dispatchers.Main) {
        sync.save(account, "sample")
        awaitResult { sync.status == SyncStatus.AwaitingConfirmation }
        val old = assertNotNull(sync.confirmation)
        sync.save(account.copy(username = "second"), "second-sample")
        awaitResult { sync.status == SyncStatus.AwaitingConfirmation }
        val current = assertNotNull(sync.confirmation)
        assertNotSame(old, current)
        sync.cancelPendingSync(old)
        sync.confirmCreatingRemoteFile(old)
        assertTrue(SyncSettings.load(settings).enabled)
        assertEquals(SyncStatus.AwaitingConfirmation, sync.status)
        assertEquals(0, attached)
        assertSame(current, sync.confirmation)
        sync.cancelPendingSync(current)
        assertEquals(SyncStatus.Disabled, sync.status)
        assertFalse(SyncSettings.load(settings).enabled)
    }

    @Test fun importedUtf8BackupWithBomRestoresAndKeepsTheOriginalData() = runBlocking {
        val commands = TaskCommands(core.database) {}
        val uid = commands.save(TaskDraft(title = "example task"))
        val raw = "\uFEFF" + core.database.backups.export()
        val current = commands.save(TaskDraft(title = "newer task"))
        val backup = LocalBackup(core.database, dir.resolve("safety"))
        val safety = backup.restore(LocalBackup.check(raw.encodeToByteArray()))
        assertNotNull(core.database.tasks.find(uid))
        assertNull(core.database.tasks.find(current))
        assertTrue(Files.readString(safety).contains("newer task"))
    }

    @Test fun incompleteDisabledAddressesCannotStoreUserInfo() = runBlocking {
        for (prefix in listOf("https:/", "//", "https:", "https:////")) {
            val form = account.copy(serverURL = prefix + "test:synthetic-secret@example.test/dav/", enabled = false)
            assertFailsWith<SyncSettingsException> { sync.save(form, "sample") }
            assertFailsWith<SyncSettingsException> { form.save(settings) }
        }
        assertFalse(Files.readString(dir.resolve("settings.json")).contains("synthetic-secret"))
    }
}
