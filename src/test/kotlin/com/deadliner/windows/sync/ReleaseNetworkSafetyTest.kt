package com.deadliner.windows.sync

import com.deadliner.windows.TestDirs
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class ReleaseNetworkSafetyTest {
    @Test fun failedEntityRequestsCannotAdvertiseVersionsOfErrorResponses() = runBlocking {
        var puts = 0
        val fake = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response =
                when (method) {
                    "HEAD", "GET" -> WebDavHttp.Response(503, etag = "error-page")
                    "PUT" -> WebDavHttp.Response(if (++puts == 1) 201 else 412)
                    else -> WebDavHttp.Response(200)
                }
        }
        val checks = WebDavProbe(SyncSettings("https://example.test/dav/", "test"), "fixture", fake).run()
        assertEquals(ProbeCheck.State.FAILED, checks.single { it.id == "etag" }.state)
        assertEquals(2, puts, "Do not attempt conditional writes with an unrelated error document's ETag")
    }

    @Test fun redirectionCannotSendAProbeWriteToAnotherPath() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        server.createContext("/") { exchange ->
            exchange.use {
                val path = it.requestURI.path
                requests.add(it.requestMethod + " " + path)
                it.requestBody.readAllBytes()
                if (it.requestMethod == "PUT" && path.startsWith("/dav/Deadliner/.win-probe-")) {
                    it.responseHeaders.add("Location", "/different-file")
                    it.sendResponseHeaders(307, -1)
                } else it.sendResponseHeaders(200, -1)
            }
        }
        server.start()
        try {
            val settings = SyncSettings("http://127.0.0.1:${server.address.port}/dav/", "test")
            val checks = WebDavProbe(settings, "fixture", OkHttpWebDav()).run()
            assertFalse(requests.any { it.endsWith(" /different-file") }, requests.toString())
            assertEquals("write", checks.last().id)
            assertEquals(ProbeCheck.State.FAILED, checks.last().state)
            assertFalse(requests.any { it.startsWith("DELETE ") })
        } finally { server.stop(0) }
    }

    @Test fun aSuccessfulHttpStatusStillRequiresASyncEnvelope() = runBlocking {
        val directory = TestDirs.newTempDir("bad-remotes")
        val settings = SyncSettings("https://dav.example.test/folder/", "u", true)
        val bad = listOf(
            "", "  ", "<html>Sign in</html>", "{}", "[]", "null", """{"error":"server-secret-fixture"}""",
            """{"formatVersion":1,"snapshot":{},"changes":[]}""",
            """{"formatVersion":7,"snapshot":{}}""",
            """{"snapshot":{"format_version":2}}""",
            """{"snapshot":{"format_version":"5"}}""",
            """{"snapshot":null}""",
            """{"formatVersion":null}""",
            """{"formatVersion":false}""",
            """{"formatVersion":5,"error":null}""",
            """{"formatVersion":5,"changes":null}""",
            """{"formatVersion":5,"changes":["unexpected"]}""",
            """{"formatVersion":6,"snapshot":[],"changes":[]}""",
            """{"formatVersion":6,"snapshot":{"format_version":6},"changes":{}}""",
            """{"formatVersion":"6","snapshot":{"format_version":6},"changes":[]}""",
            """{"formatVersion":6,"snapshot":{"format_version":6},"changes":[]} trailing""",
            """{"formatVersion":6,"snapshot":{"format_version":6},"changes":[null]}""",
        ).map(String::encodeToByteArray) + listOf(
            byteArrayOf(0xc3.toByte(), 0x28),
            """{"formatVersion":5,"note":"X"}""".encodeToByteArray().apply { set(indexOf(88.toByte()), 0xff.toByte()) },
        )
        for ((index, raw) in bad.withIndex()) {
            val http = object : WebDavHttp {
                override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long) =
                    WebDavHttp.Response(200, body = raw)
            }
            val failure = assertFailsWith<SyncSettingsException>("invalid response $index") {
                RemoteBackup(settings, "fixture", http, directory).run()
            }
            assertFalse("server-secret-fixture" in failure.message.orEmpty())
            assertEquals(0, Files.list(directory).use { it.count() })
        }
    }

    @Test fun preflightKeepsLegacyAndCurrentSyncBytesUnchanged() = runBlocking {
        val directory = TestDirs.newTempDir("good-remotes")
        val settings = SyncSettings("https://dav.example.test/folder/", "u", true)
        val envelopes = (3..6).map { version ->
            """ { "formatVersion":$version, "snapshot":{"format_version":$version}, "changes":[] }""" + "\r\n"
        } + listOf(
            """{"formatVersion":6,"snapshot":{}}""",
            """{"snapshot":{}}""",
            """{"changes":[]}""",
            """{"changes":[{"type":"task"}],"snapshot":null}""",
            """{"formatVersion":5}""",
            "\uFEFF" + """{"formatVersion":6,"snapshot":null,"changes":[]}""",
        )
        for (source in envelopes) {
            val raw = source.encodeToByteArray()
            val http = object : WebDavHttp {
                override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long) =
                    WebDavHttp.Response(200, body = raw)
            }
            val file = assertIs<RemoteBackup.Result.Saved>(RemoteBackup(settings, "fixture", http, directory).run()).file
            assertContentEquals(raw, Files.readAllBytes(file))
        }
    }

    @Test fun interruptedDownloadDoesNotPublishAPartialRecoveryPoint() = runBlocking {
        val directory = TestDirs.newTempDir("partial-remote")
        val existing = directory.resolve("retain.json")
        Files.writeString(existing, "old")
        val ok = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val payload = ("""{"formatVersion":6,"snapshot":{"format_version":6,"note":"""" +
            "x".repeat(2 * 1024 * 1024 + 97) + """"},"changes":[]}""").encodeToByteArray()
        server.createContext("/") { exchange ->
            runCatching {
                exchange.use {
                    it.sendResponseHeaders(200, payload.size.toLong())
                    it.responseBody.write(payload, 0, if (ok.get() == 0) 1024 else payload.size)
                }
            }
        }
        server.start()
        try {
            val settings = SyncSettings("http://127.0.0.1:${server.address.port}/dav/", "test")
            val backup = RemoteBackup(settings, "fixture", OkHttpWebDav(), directory)
            assertFailsWith<java.io.IOException> { backup.run() }
            assertEquals(listOf(existing), Files.list(directory).use { it.toList() })
            ok.incrementAndGet()
            val file = assertIs<RemoteBackup.Result.Saved>(backup.run()).file
            assertContentEquals(payload, Files.readAllBytes(file))
            assertEquals("old", Files.readString(existing))
        } finally { server.stop(0) }
    }

    @Test fun errorHeadTagsDoNotMaskASuccessfulGetVersion() = runBlocking {
        val versions = mutableListOf<String>()
        val fake = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                headers["If-Match"]?.let(versions::add)
                return when (method) {
                    "HEAD" -> WebDavHttp.Response(503, etag = "error-page")
                    "GET" -> WebDavHttp.Response(200, etag = "actual")
                    else -> WebDavHttp.Response(200)
                }
            }
        }
        val checks = WebDavProbe(SyncSettings("https://example.test/dav/", "test"), "fixture", fake).run()
        assertEquals(ProbeCheck.State.OK, checks.single { it.id == "etag" }.state)
        assertEquals("actual", versions.last())
    }

    @Test fun aRedirectCannotPresentAnUnrelated404AsAnEmptyRemote() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        server.createContext("/") { exchange ->
            exchange.use {
                requests += it.requestURI.path
                if (it.requestURI.path == "/moved") {
                    it.sendResponseHeaders(404, -1)
                } else {
                    it.responseHeaders.add("Location", "/moved")
                    it.sendResponseHeaders(302, -1)
                }
            }
        }
        server.start()
        try {
            val directory = TestDirs.newTempDir("redirect-remote")
            val settings = SyncSettings("http://127.0.0.1:${server.address.port}/dav/", "test")
            val backup = RemoteBackup(settings, "fixture", OkHttpWebDav(), directory)
            assertFailsWith<SyncSettingsException> { backup.run() }
            assertEquals(listOf("/dav/Deadliner/kmp-changelog-v1.json"), requests.toList())
            assertEquals(0, Files.list(directory).use { it.count() })
        } finally { server.stop(0) }
    }

    @Test fun failedCreationWithoutAResponseDoesNotDeleteAnUnknownObject() = runBlocking {
        val calls = mutableListOf<String>()
        val fake = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                calls += method
                if (method == "PUT") throw java.net.ConnectException("local test refusal")
                return WebDavHttp.Response(200)
            }
        }
        val checks = WebDavProbe(SyncSettings("https://example.test/dav/", "test"), "fixture", fake).run()
        assertEquals(ProbeCheck.State.FAILED, checks.last().state)
        assertEquals("PUT", calls.last(), "No confirmed object to remove")
    }
}
