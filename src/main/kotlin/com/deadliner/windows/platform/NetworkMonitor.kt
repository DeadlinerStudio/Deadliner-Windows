package com.deadliner.windows.platform

/**
 * 网络是否可用（Mac `NWPathMonitor`，`Sync/SyncController.swift:254-266`）。只给同步用：报「不可用」时 Core 完全不发请求，
 * 手动同步也直接失败，所以**拿不准一律报可用**（误报在线只是多几次失败）。
 */
interface NetworkMonitor {
    /** 当前是否可用；取不到时为 true。任何线程都能读，不能阻塞。 */
    val isAvailable: Boolean

    /** 变化时回调（线程不限，[com.deadliner.windows.sync.SyncController] 自己转到 EDT）。不回放当前值。`close()` 后不再回调。 */
    fun subscribe(onChange: (Boolean) -> Unit): AutoCloseable

    companion object {
        /** Windows 上是 [WindowsNetworkMonitor]，其他系统（Mac 开发）总是可用。 */
        fun platformDefault(): NetworkMonitor = if (isWindows) WindowsNetworkMonitor() else AlwaysAvailableNetwork
    }
}

/** 总是可用（Mac 开发、测试的默认值、取不到网络状态时的退路）。 */
object AlwaysAvailableNetwork : NetworkMonitor {
    override val isAvailable: Boolean get() = true
    override fun subscribe(onChange: (Boolean) -> Unit): AutoCloseable = AutoCloseable { }
}
