package com.deadliner.windows.sync

import com.deadliner.sync.webdav.WebDavSyncTransport
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.AlwaysAvailableNetwork
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.platform.PowerEvents
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/**
 * 07-settings-sync/0（「仅手动」照 Mac）与 /1（A37 照 Mac）的回归测试。走生产用的 Core `WebDavSyncTransport` 和 [OkHttpWebDav]，
 * 服务器是绑在 127.0.0.1 的进程内假 WebDAV（[LoopbackWebDav]），不连外网、不读真实凭据。
 *
 * Mac 依据：`SyncController.swift` 的 `setForeground`（:164-168，只转发给 Core）、`restartBackgroundTimer`（:177-188，间隔只管计时器）、
 * `didWake`（:329-342，后台总是补一次 `startBackgroundSync()`）、`record`（:272-293，第一次临时错误在后台总会 60 秒后重试）、
 * `save`（:101-135，先确认钥匙串有密码再 `disable()`，没有密码时只抛错，状态和正在运行的配置都不动）。
 */
class SyncMacParityLoopbackTest {
    private val dir = TestDirs.newTempDir("sync-loopback")
    private val core = TestCore.open(dir)
    private val settings = SettingsStore(dir.resolve("settings.json"))
    private val credentials = InMemoryCredentialStore()
    private val server = LoopbackWebDav()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val commands = TaskCommands(core.database) {}
    private val previousLanguage = Strings.language
    private var sync: SyncController? = null

    private val account get() = SyncSettings(server.base, "tester", enabled = true)

    @BeforeTest fun language() { Strings.language = AppLanguage.ZH_HANS }

    @AfterTest fun close() {
        sync?.stop()
        scope.cancel()
        core.close()
        server.close()
        Strings.language = previousLanguage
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

    private fun controller(power: PowerEvents = TestPower(), transientRetry: Duration = Duration.ofSeconds(60)) = SyncController(
        core.database, settings, credentials,
        SyncPorts(
            transport = { ClassifyingSyncTransport(WebDavSyncTransport(it)) },
            http = OkHttpWebDav(),
            network = AlwaysAvailableNetwork,
            power = power,
        ),
        dir.resolve("cloud-backups"), scope, wakeGrace = Duration.ofMillis(40), transientRetry = transientRetry,
    ) {}.also { sync = it }

    /** 已启用、密码已存、没有未完成的预检：冷启动直接连 Core（与 Mac `start()` → `applyConfiguration()` 相同）。窗口在后台。 */
    private suspend fun startConfiguredInBackground(interval: Int, make: () -> SyncController = { controller() }): SyncController {
        account.copy(backgroundInterval = interval).save(settings)
        assertTrue(SyncCredentials.setPassword(credentials, account, LoopbackWebDav.PASSWORD))
        val controller = make()
        controller.setForeground(false)
        controller.start()
        waitFor { controller.status == SyncStatus.Idle }
        return controller
    }

    @Test fun loginPageReturnedWith200CannotAuthorizeOrReplaceTheRemote() = checkRejectedRemote("<html>login required</html>")

    @Test fun blank200CannotAuthorizeOrReplaceTheRemote() = checkRejectedRemote("")

    @Test fun errorObjectReturnedWith200CannotAuthorizeOrReplaceTheRemote() = checkRejectedRemote("""{"error":"server-secret-fixture"}""")

    private fun checkRejectedRemote(body: String) = runBlocking(Dispatchers.Main) {
        server.putRemote(body)
        val sync = controller()
        sync.setForeground(false)
        sync.save(account, LoopbackWebDav.PASSWORD)
        waitFor { sync.status != SyncStatus.BackingUp }
        assertIs<SyncStatus.Failed>(sync.status)
        assertFalse("server-secret-fixture" in sync.status.toString())
        assertNull(sync.lastBackup)
        assertTrue(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
        sync.stop()
        val reopened = controller()
        reopened.setForeground(false)
        reopened.start()
        waitFor { server.requests.size >= 2 && reopened.status != SyncStatus.BackingUp }
        assertIs<SyncStatus.Failed>(reopened.status)
        assertNull(reopened.lastBackup)
        assertEquals(body, server.remoteText())
        assertTrue(server.requests.all { it.startsWith("GET ") })
        assertTrue(java.nio.file.Files.list(dir.resolve("cloud-backups")).use { it.count() } == 0L)
        server.putRemote("""{"formatVersion":6,"snapshot":{"format_version":6},"changes":[]}""")
        reopened.syncNow()
        waitFor { reopened.lastBackup != null }
        assertFalse(settings.boolean(SyncSettings.PREFLIGHT_KEY, false))
    }

    @Test fun preflightAcceptsTheUnmodifiedOutputOfTheRealCore() = runBlocking(Dispatchers.Main) {
        val sync = startConfiguredInBackground(0)
        commands.save(TaskDraft(title = "generated synthetic record"))
        waitFor { server.remoteText()?.contains("generated synthetic record") == true }
        val raw = assertNotNull(server.remoteText())
        assertTrue(raw.contains(""""formatVersion":6"""))
        val directory = dir.resolve("cloud-backups")
        val backup = RemoteBackup(account, LoopbackWebDav.PASSWORD, OkHttpWebDav(), directory)
        val file = assertIs<RemoteBackup.Result.Saved>(backup.run()).file
        assertEquals(raw, java.nio.file.Files.readString(file))
    }

    @Test fun manualOnlyStillUploadsLocalChangesMadeInTheBackground() = runBlocking(Dispatchers.Main) {
        val sync = startConfiguredInBackground(0)
        commands.save(TaskDraft(title = "background change"))
        // Core 在写入 0.4 秒后上传；Mac 不论前后台、不论间隔都把真实网络状态交给 Core。
        waitFor { server.remoteText()?.contains("background change") == true }
        waitFor { sync.status is SyncStatus.Succeeded }
        assertTrue(sync.log.first().succeeded)
    }

    @Test fun manualOnlyStillCatchesUpOnceAfterWakingInTheBackground() = runBlocking(Dispatchers.Main) {
        val power = TestPower()
        val sync = startConfiguredInBackground(0) { controller(power) }
        delay(600)
        assertTrue(sync.log.isEmpty())
        val before = server.requests.size
        power.sleep()
        yield()
        power.resume()
        // 等待期（这里 40 ms）结束后在后台补一次 PERIODIC，Mac `didWake` 不看间隔。
        waitFor { sync.log.isNotEmpty() }
        assertTrue(sync.log.single().succeeded)
        assertTrue(server.requests.drop(before).any { it.endsWith(SyncSettings.REMOTE_FILE_PATH) }, server.requests.toString())
    }

    @Test fun manualOnlyRetriesTheFirstTransientFailureInTheBackground() = runBlocking(Dispatchers.Main) {
        val sync = startConfiguredInBackground(0) { controller(transientRetry = Duration.ofMillis(400)) }
        server.dropConnections = true
        commands.save(TaskDraft(title = "offline change"))
        waitFor { sync.log.isNotEmpty() }
        // 第一次临时错误静默（次要色），不显示失败。
        assertEquals(SyncController.transientMessage, sync.log.last().message)
        assertIsNot<SyncStatus.Failed>(sync.status)
        server.dropConnections = false
        // 后台 60 秒（这里 0.4 秒）后自己重试，不需要用户操作。
        waitFor { sync.status is SyncStatus.Succeeded }
        assertTrue(server.remoteText()?.contains("offline change") == true)
    }

    @Test fun savingAnAccountWithoutPasswordKeepsTheRunningSyncAndItsStatus() = runBlocking(Dispatchers.Main) {
        val sync = startConfiguredInBackground(15)
        sync.syncNow()
        waitFor { sync.status is SyncStatus.Succeeded }
        val before = sync.status
        val error = assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = "other"), null) }
        assertEquals(tr("请填写应用密码"), error.message)
        // Mac：设置已保存为 enabled，但状态不变（spec 07:376），旧配置继续同步。
        assertEquals(before, sync.status)
        assertEquals(SyncSettings(server.base, "other", enabled = true), SyncSettings.load(settings))
        assertFalse(sync.hasPassword)
        commands.save(TaskDraft(title = "after the failed save"))
        waitFor { server.remoteText()?.contains("after the failed save") == true }
        assertTrue(server.authorizedUsers.all { it == "tester" }, server.authorizedUsers.toString())
    }

    @Test fun savingWithoutPasswordDuringABackupNeverConfiguresEitherAccount() = runBlocking(Dispatchers.Main) {
        server.putRemote("""{"formatVersion":6,"snapshot":{},"changes":[]}""")
        val sync = controller()
        sync.setForeground(false)
        sync.start()
        val gate = server.holdGets()
        sync.save(account, LoopbackWebDav.PASSWORD)
        assertEquals(SyncStatus.BackingUp, sync.status)
        withContext(Dispatchers.IO) { assertTrue(server.getStarted.await(5, TimeUnit.SECONDS)) }
        assertFailsWith<SyncSettingsException> { sync.save(account.copy(username = "other"), null) }
        assertEquals(SyncStatus.BackingUp, sync.status)
        gate.countDown()
        // Mac：备份完成后 applyConfiguration() 用的是当前设置（other），钥匙串里没有它的密码 → 同步设置不完整。
        waitFor { sync.status is SyncStatus.Failed }
        assertEquals(SyncStatus.Failed(tr("同步设置不完整")), sync.status)
        assertNotNull(sync.lastBackup)
        delay(600)
        assertEquals(listOf("GET /dav/" + SyncSettings.REMOTE_FILE_PATH), server.requests.toList())
    }

    private suspend fun waitFor(condition: suspend () -> Boolean) {
        try {
            withTimeout(8_000) { while (!condition()) delay(10) }
        } catch (e: TimeoutCancellationException) {
            fail("Timed out: status=${sync?.status} log=${sync?.log?.map { it.message }} requests=${server.requests}")
        }
    }
}

/**
 * 进程内的最小 WebDAV（只绑 127.0.0.1）：GET/HEAD 带 ETag，PUT 照 `If-Match` / `If-None-Match` 返回 412，MKCOL、PROPFIND 认目录。
 * [dropConnections] 时不回响应直接断开（客户端看到 unexpected end of stream，属临时网络错误）。
 */
internal class LoopbackWebDav : AutoCloseable {
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val files = ConcurrentHashMap<String, Pair<ByteArray, String>>()
    private val collections = ConcurrentHashMap.newKeySet<String>().apply { add("/dav/") }
    private val version = AtomicInteger()
    @Volatile private var gate: CountDownLatch? = null
    @Volatile var dropConnections = false
    val requests = CopyOnWriteArrayList<String>()
    val authorizedUsers = CopyOnWriteArrayList<String>()
    val getStarted = CountDownLatch(1)

    val base: String get() = "http://127.0.0.1:${server.address.port}/dav/"

    init {
        server.executor = executor
        server.createContext("/") { exchange -> exchange.use { handle(it) } }
        server.start()
    }

    fun putRemote(text: String) {
        files["/dav/" + SyncSettings.REMOTE_FILE_PATH] = text.toByteArray() to "\"v${version.incrementAndGet()}\""
    }

    fun remoteText(): String? = files["/dav/" + SyncSettings.REMOTE_FILE_PATH]?.first?.decodeToString()

    /** 之后的 GET 等 [CountDownLatch.countDown] 再回。 */
    fun holdGets(): CountDownLatch = CountDownLatch(1).also { gate = it }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        requests += "${exchange.requestMethod} $path"
        exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Basic ")?.let {
            authorizedUsers += Base64.getDecoder().decode(it).decodeToString().substringBefore(':')
        }
        if (dropConnections) return
        val body = exchange.requestBody.readAllBytes()
        when (exchange.requestMethod) {
            "GET", "HEAD" -> {
                if (exchange.requestMethod == "GET") {
                    getStarted.countDown()
                    gate?.await(10, TimeUnit.SECONDS)
                }
                val file = files[path] ?: return respond(exchange, if (path in collections) 200 else 404)
                exchange.responseHeaders.add("ETag", file.second)
                if (exchange.requestMethod == "HEAD") respond(exchange, 200) else respond(exchange, 200, file.first)
            }
            "PUT" -> {
                val current = files[path]
                val ifMatch = exchange.requestHeaders.getFirst("If-Match")
                val ifNoneMatch = exchange.requestHeaders.getFirst("If-None-Match")
                if (ifNoneMatch == "*" && current != null || ifMatch != null && current?.second != ifMatch) return respond(exchange, 412)
                val etag = "\"v${version.incrementAndGet()}\""
                files[path] = body to etag
                exchange.responseHeaders.add("ETag", etag)
                respond(exchange, if (current == null) 201 else 204)
            }
            "MKCOL" -> respond(exchange, if (collections.add(path.trimEnd('/') + "/")) 201 else 405)
            "PROPFIND" -> {
                val exists = path.trimEnd('/') + "/" in collections || files.containsKey(path)
                if (!exists) return respond(exchange, 404)
                respond(exchange, 207, """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>$path</d:href><d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""".toByteArray())
            }
            else -> respond(exchange, 405)
        }
    }

    private fun respond(exchange: HttpExchange, status: Int, body: ByteArray? = null) {
        if (body == null || body.isEmpty()) {
            exchange.sendResponseHeaders(status, -1)
        } else {
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.write(body)
        }
    }

    override fun close() {
        gate?.countDown()
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        const val PASSWORD = "loopback-fixture"
    }
}
