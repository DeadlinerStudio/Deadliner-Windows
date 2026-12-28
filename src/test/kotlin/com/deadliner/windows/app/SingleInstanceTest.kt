package com.deadliner.windows.app

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.AtomicFiles
import java.net.BindException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingleInstanceTest {
    @Test
    fun launchDuringEndpointInitializationWaitsForPublicationAndIgnoresStaleEndpoint() {
        val root = TestDirs.newTempDir("instance-starting")
        val port = root.resolve(SingleInstance.PORT_FILE)
        Files.writeString(port, "file")
        val started = CountDownLatch(1)
        val publish = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit<SingleInstance> {
                assertNotNull(SingleInstance.acquire(root) {
                    started.countDown()
                    check(publish.await(5, TimeUnit.SECONDS))
                    throw BindException()
                })
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertFalse(Files.exists(port))
            val second = pool.submit<SingleInstance?> {
                SingleInstance.acquire(root) { error("must not acquire the primary lock") }
            }
            assertNull(second.get(3, TimeUnit.SECONDS))
            assertTrue(Files.exists(root.resolve(SingleInstance.SIGNAL_FILE)))
            publish.countDown()
            first.get(5, TimeUnit.SECONDS).use { primary ->
                val activated = CountDownLatch(1)
                primary.onActivate = { activated.countDown() }
                assertTrue(activated.await(3, TimeUnit.SECONDS))
            }
        } finally {
            publish.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun activationConsumedBeforeUiIsReadyReplaysOnceAndFutureRequestsStillWork() {
        val root = TestDirs.newTempDir("instance-before-ui")
        assertNotNull(SingleInstance.acquire(root) { throw BindException() }).use { primary ->
            assertNull(SingleInstance.acquire(root))
            val signal = root.resolve(SingleInstance.SIGNAL_FILE)
            val start = System.nanoTime()
            while (Files.exists(signal) && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3)) Thread.sleep(10)
            assertFalse(Files.exists(signal))
            val first = CountDownLatch(1)
            primary.onActivate = { first.countDown() }
            assertTrue(first.await(3, TimeUnit.SECONDS))
            val next = CountDownLatch(1)
            primary.onActivate = { next.countDown() }
            assertEquals(1L, next.count)
            assertNull(SingleInstance.acquire(root))
            assertTrue(next.await(3, TimeUnit.SECONDS))
        }
    }

    @Test
    fun secondLaunchActivatesTheFirstAndExits() {
        val root = TestDirs.newTempDir("instance")
        val first = assertNotNull(SingleInstance.acquire(root))
        try {
            val activated = CountDownLatch(1)
            first.onActivate = { activated.countDown() }
            assertNull(SingleInstance.acquire(root), "second instance must not start")
            assertTrue(activated.await(5, TimeUnit.SECONDS), "first instance was not activated")
        } finally {
            first.close()
        }
        assertFalse(Files.exists(root.resolve(SingleInstance.PORT_FILE)))
        // 第一个实例退出后可以再启动。
        SingleInstance.acquire(root)!!.close()
    }

    @Test
    fun ignoresUnknownMessages() {
        val root = TestDirs.newTempDir("instance")
        val first = assertNotNull(SingleInstance.acquire(root))
        try {
            val activated = CountDownLatch(1)
            first.onActivate = { activated.countDown() }
            val endpoint = Files.readString(root.resolve(SingleInstance.PORT_FILE)).trim()
            if (endpoint == "file") {
                AtomicFiles.writeString(root.resolve(SingleInstance.SIGNAL_FILE), "open /etc/passwd")
            } else {
                java.net.Socket(java.net.InetAddress.getLoopbackAddress(), endpoint.toInt()).use {
                    it.getOutputStream().write("open /etc/passwd\n".toByteArray())
                }
            }
            assertFalse(activated.await(500, TimeUnit.MILLISECONDS))
        } finally {
            first.close()
        }
    }

    @Test
    fun deniedLoopbackPreservesTheLockAndOnlyConsumesNewActivationSignals() {
        val root = TestDirs.newTempDir("instance")
        val signal = root.resolve(SingleInstance.SIGNAL_FILE)
        Files.writeString(signal, "activate")
        val first = assertNotNull(SingleInstance.acquire(root) { throw BindException("listener unavailable") })
        first.use {
            assertEquals("file", Files.readString(root.resolve(SingleInstance.PORT_FILE)))
            assertFalse(Files.exists(signal))
            val activated = CountDownLatch(1)
            first.onActivate = { activated.countDown() }
            AtomicFiles.writeString(signal, "abcdefgh")
            assertFalse(activated.await(650, TimeUnit.MILLISECONDS))
            assertFalse(Files.exists(signal))
            assertNull(SingleInstance.acquire(root))
            assertTrue(activated.await(5, TimeUnit.SECONDS))
            assertFalse(Files.exists(signal))
        }
        assertNotNull(SingleInstance.acquire(root) { throw SecurityException("denied") }).use {
            first.close()
            assertTrue(Files.exists(root.resolve(SingleInstance.PORT_FILE)))
        }
    }

    @Test
    fun startupFailureDoesNotKeepTheLock() {
        val root = TestDirs.newTempDir("instance")
        val invalid = Files.createDirectory(root.resolve(SingleInstance.PORT_FILE))
        assertFailsWith<java.io.IOException> { SingleInstance.acquire(root) { throw BindException() } }
        Files.delete(invalid)
        assertNotNull(SingleInstance.acquire(root)).close()
    }
}
