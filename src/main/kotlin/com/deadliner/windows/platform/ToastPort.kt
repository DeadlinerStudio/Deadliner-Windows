package com.deadliner.windows.platform

import java.time.Instant

/**
 * Toast 通知端口（04 定义接口，gaps §1 #4、§5 F0-6；01 / 09 号模块用 WinRT `ToastNotifier` / `ScheduledToastNotification`、
 * AUMID `com.deadliner.windows` 实现，接入前用 [NoopToastPort]）。
 *
 * - [id]：这一条通知的标识，用来撤掉还没送达的计划（专注提醒为 `focus-timer.<sessionUid>`，48 个字符，可直接当 Toast 的 Tag）。
 * - [tag]：点击通知后交给 01 激活路由的参数（专注提醒为 `kind=FOCUS_TIMER&ownerUid=<sessionUid>`，对应 Mac 通知的 `userInfo`，
 *   FocusTimerStore.swift:342）；01 据此调 `AppModel.openFocusTimerWindow()`，不改主窗口页面（Mac DeadlinerApp.swift:157-162）。
 *
 * 线程：调用方可能在 db 线程上（Core 执行计时命令、持有 `commandMutex` 时调倒计时提醒端口），实现不得长时间阻塞，
 * 必要时自己切线程。不抛异常：失败时返回 false / 只记日志（[FocusAlarmScheduler] 另外兜底捕获，不让异常传进 Core）。
 */
interface ToastPort {
    /** AUMID 已注册、系统里本应用的通知没被关掉（读不到时视为 true）。为 false 时专注提醒改用进程内计时器。 */
    val isAvailable: Boolean

    /** 在 [fireAt] 显示一条计划 Toast（有默认提示音）；同 [id] 的旧计划先撤掉再加。返回是否排上。 */
    fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String): Boolean

    /** A slow native operation can take ownership before its final result is known. A later definitive failure returns that alarm. */
    fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String, onLateFailure: () -> Unit): Boolean =
        schedule(id, fireAt, title, body, tag)

    /**
     * 撤掉还没送达的计划（已显示在通知中心的不动，同 Mac `removePendingNotificationRequests`）。不存在时什么也不做。
     * 只撤**送达时间还在将来**的计划：送达时间已过、系统还没补发的（例如睡眠 / 关机期间到点）要留着让它照常送达——
     * 应用启动时 Core 核对到点结束的会话会按 id 调这里一次（[FocusAlarmScheduler] 内存里已没有这一条）。
     */
    fun removeScheduled(id: String)

    /** 立即显示一条 Toast（进程内计时器到点时用）。 */
    fun show(title: String, body: String, tag: String)
}

/** 01 / 09 接入前的替身：不可用，什么也不做。 */
object NoopToastPort : ToastPort {
    override val isAvailable: Boolean get() = false
    override fun schedule(id: String, fireAt: Instant, title: String, body: String, tag: String): Boolean = false
    override fun removeScheduled(id: String) = Unit
    override fun show(title: String, body: String, tag: String) = Unit
}
