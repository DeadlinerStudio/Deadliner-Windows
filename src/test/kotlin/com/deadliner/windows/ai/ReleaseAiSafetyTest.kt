package com.deadliner.windows.ai

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import java.io.IOException
import java.net.InetSocketAddress
import java.net.http.HttpTimeoutException
import java.net.URI
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ReleaseAiSafetyTest {
    @Test fun disabledConnectionCannotPersistCredentialsFromAnAddress() = runBlocking {
        val file = TestDirs.newTempDir("ai-address").resolve(SettingsStore.FILE_NAME)
        val settings = SettingsStore(file)
        val credentials = InMemoryCredentialStore()
        val address = "https://user:fixture-secret@ai.example.test/v1"
        val disabled = MonthlyInsightSettings.Form(false, address, "gpt-5", "")
        // Turning off insights ignores even invalid connection fields and writes only the independent flag.
        assertNull(MonthlyInsightSettings.save(disabled, settings, credentials))
        assertFalse(settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true))
        assertNull(settings.string(AiServiceSettings.URL_KEY))
        assertNull(settings.string(AiServiceSettings.MODEL_KEY))
        assertFalse(Files.exists(file) && "fixture-secret" in Files.readString(file))
        var sent = false
        MonthlyInsightSettings.probe(address, "gpt-5", "test", ProbeTransport { _, _, _, _ ->
            sent = true
            ProbeResponse(200, ByteArray(0))
        })
        assertFalse(sent)
        settings.putBoolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true)
        settings.putString(AiServiceSettings.URL_KEY, address)
        settings.putString(AiServiceSettings.MODEL_KEY, "model")
        credentials.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(address), "fixture")
        assertNull(MonthlyInsightSettings.configuration(settings, credentials))
    }

    @Test fun queryAndFragmentSecretsCannotReachTheProbeTransportOrSettings() = runBlocking {
        val file = TestDirs.newTempDir("ai-address-token").resolve(SettingsStore.FILE_NAME)
        val settings = SettingsStore(file)
        val credentials = InMemoryCredentialStore()
        for (suffix in listOf("?secret=synthetic-token", "#synthetic-token")) {
            val url = "https://ai.example.test/v1$suffix"
            var sent = false
            MonthlyInsightSettings.probe(url, "model", "key", ProbeTransport { _, _, _, _ ->
                sent = true
                ProbeResponse(200, byteArrayOf())
            })
            assertFalse(sent)
            assertNotNull(AiServiceSettings.saveConnection(url, "model", "key", settings, credentials, true))
            assertNotNull(AiServiceSettings.saveConnection(url, "model", "key", settings, credentials))
            assertNull(AiServiceSettings.saveConnection(url, "model", "key", settings, credentials, false))
            assertNull(settings.string(AiServiceSettings.URL_KEY))
            assertNull(credentials.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url)))
        }
        assertFalse(Files.exists(file) && "synthetic-token" in Files.readString(file))
    }

    @Test fun cancellingAConnectionTestDoesNotWaitForAnUnresponsiveBody() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val started = CompletableDeferred<Unit>()
        val gate = CountDownLatch(1)
        server.createContext("/") { exchange ->
            exchange.use {
                it.sendResponseHeaders(200, 0)
                it.responseBody.write(32)
                it.responseBody.flush()
                started.complete(Unit)
                gate.await(5, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val post = launch {
                JdkProbeTransport.post(URI("http://127.0.0.1:${server.address.port}/"), emptyMap(), "{}", Duration.ofSeconds(10))
            }
            withTimeout(5_000) { started.await() }
            post.cancel()
            assertNotNull(withTimeoutOrNull(1_500) { post.join() }, "A cancelled probe is still holding the worker")
        } finally {
            gate.countDown()
            server.stop(0)
        }
    }

    @Test fun connectionTestTimeoutAlsoCoversAStalledResponseBody() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val gate = CountDownLatch(1)
        server.createContext("/") { exchange ->
            exchange.use {
                it.sendResponseHeaders(200, 0)
                it.responseBody.write(32)
                it.responseBody.flush()
                gate.await(4, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val url = URI("http://127.0.0.1:${server.address.port}/")
            withTimeout(3_000) {
                assertFailsWith<HttpTimeoutException> {
                    JdkProbeTransport.post(url, emptyMap(), "{}", Duration.ofMillis(700))
                }
            }
            Unit
        } finally {
            gate.countDown()
            server.stop(0)
        }
    }

    @Test fun connectionTestsDoNotAcceptAnUnboundedResponse() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val reply = ByteArray(1024 * 1024 + 1)
        server.createContext("/") { exchange ->
            exchange.use {
                it.sendResponseHeaders(200, reply.size.toLong())
                it.responseBody.write(reply)
            }
        }
        server.start()
        try {
            val url = URI("http://127.0.0.1:${server.address.port}/")
            assertFailsWith<IOException> {
                JdkProbeTransport.post(url, emptyMap(), "{}", Duration.ofSeconds(5))
            }
            Unit
        } finally { server.stop(0) }
    }
}
