package com.deadliner.windows.platform

import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Observe active interfaces without doing DNS or contacting a remote service. Unknown state is treated as online. */
class WindowsNetworkMonitor : NetworkMonitor {
    @Volatile private var available = true
    override val isAvailable: Boolean get() = available

    override fun subscribe(onChange: (Boolean) -> Unit): AutoCloseable {
        val executor = Executors.newSingleThreadScheduledExecutor { run ->
            Thread(run, "deadliner-network").apply { isDaemon = true }
        }
        val gate = Any()
        var closed = false
        executor.scheduleWithFixedDelay({
            val online = try {
                NetworkInterface.getNetworkInterfaces()?.asSequence()?.any { adapter ->
                    adapter.isUp && !adapter.isLoopback && adapter.inetAddresses.asSequence().any {
                        !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress
                    }
                } ?: true
            } catch (_: SocketException) {
                true
            } catch (_: SecurityException) {
                true
            }
            synchronized(gate) {
                if (!closed && online != available) {
                    available = online
                    onChange(online)
                }
            }
        }, 0, 5, TimeUnit.SECONDS)
        return AutoCloseable {
            synchronized(gate) { closed = true }
            executor.shutdownNow()
        }
    }
}
