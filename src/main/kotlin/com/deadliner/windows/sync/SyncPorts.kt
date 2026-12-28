package com.deadliner.windows.sync

import com.deadliner.sync.transport.SyncBlobTransport
import com.deadliner.sync.webdav.WebDavSyncTransport
import com.deadliner.sync.webdav.WebDavTransportConfiguration
import com.deadliner.windows.platform.AlwaysAvailableNetwork
import com.deadliner.windows.platform.NetworkMonitor
import com.deadliner.windows.platform.NoopPowerEvents
import com.deadliner.windows.platform.PowerEvents

/**
 * 同步接触外界的四个口子（gaps C4）：Core 用的传输、备份与检测用的 HTTP、网络状态、睡眠唤醒。
 * [com.deadliner.windows.app.AppModel] 和所有测试默认用 [refusing]，只有 `Main.kt` 传 [production]；不探测「是不是在测试」。
 */
class SyncPorts(
    /** 按配置建 Core 的传输。每次配置同步时建一个，`disable()` 时丢掉引用，不主动关（G13）。 */
    val transport: (WebDavTransportConfiguration) -> SyncBlobTransport,
    val http: WebDavHttp,
    val network: NetworkMonitor = AlwaysAvailableNetwork,
    val power: PowerEvents = NoopPowerEvents,
) {
    companion object {
        /** 一联网就抛 `IllegalStateException`：谁漏了注入，测试里立刻能看见，不会连到真实的服务器。 */
        fun refusing(): SyncPorts = SyncPorts(
            transport = { refuse() },
            http = object : WebDavHttp {
                override suspend fun send(
                    method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long,
                ): WebDavHttp.Response = refuse()
            },
        )

        /** 真实的网络与系统事件。 */
        fun production(): SyncPorts = SyncPorts(
            transport = { configuration -> ClassifyingSyncTransport(WebDavSyncTransport(configuration)) },
            http = OkHttpWebDav(),
            network = NetworkMonitor.platformDefault(),
            power = PowerEvents.platformDefault(),
        )

        private fun refuse(): Nothing = error("Network access is refused: pass SyncPorts.production() or a fake")
    }
}
