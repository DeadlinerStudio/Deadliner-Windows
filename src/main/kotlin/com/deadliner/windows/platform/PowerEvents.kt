package com.deadliner.windows.platform

/**
 * 系统睡眠与唤醒（Mac `willSleepNotification` / `didWakeNotification`，`Sync/SyncController.swift:312-342`）。只给同步用：睡眠前告诉 Core
 * 停下，唤醒后等 30 秒再同步。**解锁、点亮显示器不算唤醒**（每日概览用的 [SessionEvents] 才包含它们），否则每次解锁同步都停 30 秒。
 */
interface PowerEvents {
    /** 订阅；回调线程不限（[com.deadliner.windows.sync.SyncController] 自己转到 EDT），不能阻塞。`close()` 后不再回调。 */
    fun subscribe(onSuspend: () -> Unit, onResume: () -> Unit): AutoCloseable

    companion object {
        /** Windows 上是 [WindowsPowerEvents]，其他系统（Mac 开发）没有事件。 */
        fun platformDefault(): PowerEvents = if (isWindows) WindowsPowerEvents() else NoopPowerEvents
    }
}

/** 没有事件。退化后的行为：唤醒后第一次同步可能失败，按第一次临时错误安静处理，几秒后由 Core 重试（sync §5.7）。 */
object NoopPowerEvents : PowerEvents {
    override fun subscribe(onSuspend: () -> Unit, onResume: () -> Unit): AutoCloseable = AutoCloseable { }
}
