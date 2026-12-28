package com.deadliner.windows.sync

import com.deadliner.windows.i18n.tr
import com.deadliner.sync.transport.SyncBlob
import com.deadliner.sync.transport.SyncBlobTransport
import com.deadliner.sync.transport.SyncWriteCondition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.ConnectException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.*

class SyncMigrationProbeTest {
    private val form = SyncSettings("https://example.test/dav/", "user", true)

    private class Http(val respond: suspend (String, String, Map<String, String>, ByteArray?) -> WebDavHttp.Response) : WebDavHttp {
        val history = mutableListOf<Pair<String, String>>()
        override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
            history.add(method to url)
            assertEquals("user", auth.username)
            assertEquals(15_000L, timeoutMillis)
            return respond(method, url, headers, body)
        }
    }

    @Test fun allConditionalOperationsUseOnlyTheTemporaryFile() = runBlocking {
        var puts = 0
        val fake = Http { method, url, headers, body ->
            when {
                method == "PROPFIND" -> WebDavHttp.Response(if (url.endsWith("Deadliner/")) 404 else 207)
                method == "MKCOL" -> WebDavHttp.Response(201)
                url == form.remoteFileURL -> { assertEquals("HEAD", method); WebDavHttp.Response(404) }
                method == "PUT" -> {
                    assertTrue(url.matches(Regex(".*/\\.win-probe-[0-9A-F]{8}\\.txt")))
                    puts++
                    assertEquals("probe-$puts", body?.decodeToString())
                    val accepted = when (puts) {
                        1, 2 -> { assertEquals("*", headers["If-None-Match"]); puts == 1 }
                        3 -> { assertNotEquals("current", headers["If-Match"]); false }
                        else -> headers["If-Match"] == "current"
                    }
                    WebDavHttp.Response(if (accepted) 201 else 412)
                }
                method == "GET" -> WebDavHttp.Response(200, etag = "current")
                else -> WebDavHttp.Response(200)
            }
        }
        val checks = WebDavProbe(form, "sample", fake).run()
        assertEquals(listOf("https", "auth", "dir", "syncFile", "write", "createOnly", "etag", "ifMatch", "matchWrite"), checks.map { it.id })
        assertTrue(checks.filter { it.id != "syncFile" }.all { it.state == ProbeCheck.State.OK })
        assertEquals(ProbeCheck.State.WARNING, checks.single { it.id == "syncFile" }.state)
        assertEquals("DELETE", fake.history.last().first)
    }

    @Test fun unsuccessfulLoginOrPathCollisionDoesNotDeleteAnything() = runBlocking {
        val denied = Http { _, _, _, _ -> WebDavHttp.Response(401) }
        val checks = WebDavProbe(form.copy(serverURL = "http://example.test/"), "sample", denied).run()
        assertEquals(ProbeCheck.State.WARNING, checks.first().state)
        assertEquals(tr("没有使用 HTTPS，密码和数据会以明文传输"), checks.first().detail)
        assertEquals(ProbeCheck.State.FAILED, checks.last().state)
        assertEquals("auth", checks.last().id)
        assertEquals(tr("用户名或应用密码不正确（HTTP %lld）", 401), checks.last().detail)
        assertEquals(listOf("PROPFIND"), denied.history.map { it.first })
        val collision = Http { method, _, _, _ -> WebDavHttp.Response(if (method == "PUT") 412 else 200) }
        assertEquals("write", WebDavProbe(form, "sample", collision).run().last().id)
        assertFalse(collision.history.any { it.first == "DELETE" })
    }

    @Test fun serverThatOnlySuppliesGetTagsAndIgnoresCreateConditionsReportsItsLimitations() = runBlocking {
        var puts = 0
        val fake = Http { method, url, _, _ ->
            when {
                url == form.remoteFileURL -> { assertEquals("HEAD", method); WebDavHttp.Response(404) }
                method == "PUT" -> WebDavHttp.Response(if (++puts == 3) 412 else 201)
                method == "GET" -> WebDavHttp.Response(200, etag = "v1")
                else -> WebDavHttp.Response(200)
            }
        }
        val checks = WebDavProbe(form, "sample", fake).run()
        assertEquals(listOf("syncFile", "createOnly"), checks.filter { it.state == ProbeCheck.State.WARNING }.map { it.id })
        assertEquals(9, checks.size)
        assertTrue(checks.none { it.state == ProbeCheck.State.FAILED })
        assertEquals(tr("仅 GET 返回 ETag"), checks.single { it.id == "etag" }.detail)
    }

    @Test fun cancelledDetectionWaitsForProbeCleanup() = runBlocking {
        val writing = CompletableDeferred<Unit>()
        val fake = Http { method, _, _, _ ->
            if (method == "PUT") { writing.complete(Unit); awaitCancellation() }
            WebDavHttp.Response(200)
        }
        val job = launch { WebDavProbe(form, "fixture", fake).run() }
        writing.await()
        job.cancelAndJoin()
        assertEquals("DELETE", fake.history.last().first)
    }

    @Test fun onlyNetworkFailuresAreRetried() = runBlocking {
        var failure: Exception = ConnectException("连接被拒绝")
        val transport = ClassifyingSyncTransport(object : SyncBlobTransport {
            override suspend fun read(path: String): SyncBlob? = throw failure
            override suspend fun write(path: String, bytes: ByteArray, condition: SyncWriteCondition): Unit = throw failure
            override suspend fun ensureCollection(path: String): Boolean = throw failure
        })
        val transient = assertFailsWith<TransientNetworkException> { transport.read("item") }
        assertTrue(SyncErrors.isTransient(transient.message))
        assertFalse(SyncErrors.friendly(transient.message).contains(TransientNetworkException.PREFIX))
        failure = SSLHandshakeException("bad certificate").apply { initCause(ConnectException()) }
        assertSame(failure, assertFailsWith<SSLHandshakeException> { transport.ensureCollection("folder") })
        assertFalse(SyncErrors.isTransient("Sync transport HTTP 401"))
        assertTrue(SyncErrors.isTransient("Failed: Code=-1001"))
    }
}
