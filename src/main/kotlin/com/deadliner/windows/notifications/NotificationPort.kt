package com.deadliner.windows.notifications

import com.deadliner.windows.app.AppModel

/**
 * 系统通知的端口（Mac `NotificationController`；07 gaps G3、G11）。07 的设置界面和 [com.deadliner.windows.app.AppModel] 只经它调用；
 * 01 用真正的 Toast 实现（授权、排程、每日摘要），接入前用 [NoopNotificationPort]。与 04 的 `ToastPort`（发一条 Toast）是两层，不合并。
 *
 * [refresh] / [scheduleDailySummary] 在 EDT 上调，实现不能阻塞，也不抛异常。
 */
interface NotificationPort : AutoCloseable {
    fun start(model: AppModel) {}
    override fun close() {}

    /** 已经从系统收到、仍在排队或执行中的点击。冷启动不应在这些操作完成前退出。 */
    val hasPendingActivations: Boolean get() = false

    /**
     * 打开「启用通知」时请求授权，返回是否允许；返回 false 时开关保持关闭并显示「Windows 设置中没有允许…」（SettingsView.swift:677-690）。
     * Windows 没有授权弹窗。通知中心不可用或明确禁用时返回 false。中心可用但系统开关状态未知时默认允许（汇总 B1 第 4 条）。
     */
    suspend fun requestAuthorization(): Boolean

    /** 打开通知设置时（总开关已开）查一次是否被系统关掉（SettingsView.swift:657-659）。 */
    suspend fun isDenied(): Boolean

    /** 重新排通知。[force]：设置变了，不看「内容没变」也要重排。回到前台时不带 force。 */
    fun refresh(force: Boolean = false)

    /** 重排每日摘要（数字随数据变化）；`AppModel.refreshAll()` 的最后一步（Mac App/AppModel.swift:258）。 */
    fun scheduleDailySummary()
}

/**
 * 01 接入前的空实现：授权总是成功、没有被拒绝，排程什么也不做。必须允许打开：04 的 `FocusAlarmScheduler` 在
 * `notifications.enabled = false` 时直接拒绝安排提醒，开着才会退回进程内提醒（G3；所以不能用 `NoopToastPort.isAvailable`）。
 */
object NoopNotificationPort : NotificationPort {
    override suspend fun requestAuthorization(): Boolean = true
    override suspend fun isDenied(): Boolean = false
    override fun refresh(force: Boolean) = Unit
    override fun scheduleDailySummary() = Unit
}
