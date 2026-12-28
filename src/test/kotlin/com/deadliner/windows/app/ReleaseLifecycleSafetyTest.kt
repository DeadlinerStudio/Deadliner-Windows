package com.deadliner.windows.app

import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.platform.NetworkMonitor
import com.deadliner.windows.platform.PowerEvents
import com.deadliner.windows.sync.SyncController
import com.deadliner.windows.sync.SyncPorts
import kotlinx.coroutines.*
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ReleaseLifecycleSafetyTest {
    @Test fun anIncompleteLocalActivationDoesNotOutliveTheHost() {
        val root = TestDirs.newTempDir("shutdown-socket")
        val accepted = CountDownLatch(1)
        val listener = object : ServerSocket(0, 4, InetAddress.getLoopbackAddress()) {
            override fun accept(): Socket = super.accept().also { accepted.countDown() }
        }
        assertNotNull(SingleInstance.acquire(root) { listener }).use { host ->
            Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { waiting ->
                waiting.soTimeout = 800
                assertTrue(accepted.await(3, TimeUnit.SECONDS))
                host.close()
                assertEquals(-1, waiting.getInputStream().read(), "shutdown must close the pending read")
            }
        }
        assertNotNull(SingleInstance.acquire(root)).close()
    }

    @Test fun aFailedPowerSubscriptionCloseCannotSkipReleasingTheNetwork() = runBlocking(Dispatchers.Main) {
        val root = TestDirs.newTempDir("shutdown-sync")
        TestCore.open(root).use { core ->
            var powerCloses = 0
            var networkCloses = 0
            val power = object : PowerEvents {
                override fun subscribe(onSuspend: () -> Unit, onResume: () -> Unit) = AutoCloseable {
                    powerCloses++
                    throw IOException("synthetic release failure")
                }
            }
            val network = object : NetworkMonitor {
                override val isAvailable = false
                override fun subscribe(onChange: (Boolean) -> Unit) = AutoCloseable { networkCloses++ }
            }
            val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
            val disabled = SyncPorts.refusing()
            val sync = SyncController(core.database, SettingsStore(root.resolve("settings.json")), InMemoryCredentialStore(),
                SyncPorts(disabled.transport, disabled.http, network, power), root.resolve("cloud-backups"), scope) {}
            try {
                sync.start()
                assertFailsWith<IOException> { sync.stop() }
                sync.stop()
                assertEquals(1, powerCloses)
                assertEquals(1, networkCloses)
            } finally { scope.cancel() }
        }
    }
}
