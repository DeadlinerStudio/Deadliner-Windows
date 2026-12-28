package com.deadliner.windows.platform

import com.deadliner.platform.FocusAlarmPort
import com.deadliner.platform.FocusAlarmResult
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * 倒计时结束提醒（Mac `FocusAlarmScheduler`，`Stores/FocusTimerStore.swift:326-352`），实现 Core 的 [FocusAlarmPort]。
 *
 * Core 何时调用（`FocusTimerService.kt`）：开始 / 继续倒计时时 schedule；暂停、结束、结束并完成任务、放弃、结束并打卡、解决冲突、
 * 倒计时到点结束时 cancel（正计时也会 cancel，所以要接受不认识的 sessionUid）；**每次 reconcile**（启动、每次应用激活）对仍在运行的
 * 倒计时再 schedule 一次同一个 id。调用在 db 线程上、持有 Core 的 `commandMutex`，所以这里不阻塞（加锁只护内存表）。
 *
 * 与 Mac 相同：
 * - 通知总开关 `notifications.enabled` 关着 →「通知未开启」；`fireAt` 解析不了 →「提醒时间无效」；Core 据此给出 `ALARM_UNAVAILABLE` 警告。
 * - 显示时间 `max(fireAt, 现在 + 1 秒)`（Mac `max(1, fireAt − now)`）；标题、正文按排程那一刻的界面语言生成。
 * - 排上之后不看系统的结果，总返回成功（Mac 不检查 `add` 的结果）。
 * - cancel 只撤还没送达的；关闭总开关时已排上的不撤（下一次 schedule 才因开关已关返回失败）。
 *
 * Windows 额外处理：
 * - **进程内后备**（gaps §1 #4、#5）：Toast 不可用或没排上时，由本对象自己的计时器到点提醒：那时 Toast 可用就 [ToastPort.show]，
 *   否则调 [onInAppAlarm]（AppModel：打开计时窗，界面闪烁任务栏、响一声）。应用退出后就没有了（A3 退回「只在运行时提醒」）。
 * - **幂等**：同一个 sessionUid、同一个 `fireAt` 不重排（Windows 上应用每次激活 Core 都会 reconcile、重排）。
 * - **到点不撤**：Core 在倒计时到点时立即 cancel，而计划 Toast 可能晚一两秒才送达。已到 `fireAt` 的 cancel 当作到点：
 *   计划 Toast 留着让它照常送达，进程内计时器还没响的立即响。
 *   Core 只在自己的系统时钟已到 `fireAt` 后才因到点而 cancel（`FocusTimerEngine.calculate` 的 `countdownElapsed`：整秒数
 *   ≥ 计划时长，即 now ≥ `countdownAlarmAt` → `FocusTimerService` reconcile → `cancelAlarm`），用的时钟与这里的 [now] 相同、
 *   且在调用本端口之前读取，所以不需要任何余量。早于 `fireAt` 的 cancel 只可能是暂停、手动结束、放弃（或解决冲突），
 *   照 Mac（FocusTimerStore.swift:347-350 总是撤）撤掉、不响（审查修复 04-habits-focus/0：原先 200 ms 余量会让最后 0.2 秒内的
 *   暂停也响「专注结束」，更早是 1 秒余量）。
 * - **内存里没有这一条时**（重启后、到点前就已结束的会话）仍按 id 撤：[ToastPort.removeScheduled] 的约定是只撤送达时间还在将来的，
 *   所以「关机 / 睡眠期间已到点、Windows 还没补发」的那一条不会被启动时的核对撤掉（01 实现时照此约定）。
 * - **端口不抛给 Core**：Core 先写库再调本端口（`FocusTimerService` discard / persistReconciledSession → cancelAlarm），
 *   端口抛出会让 Core 的界面状态停在旧的计时上。所以 [ToastPort] 的异常在这里全部吞掉、记 `[WARN][focus]`：
 *   `schedule` 抛出按「没排上」处理（改用进程内计时器），`removeScheduled` 抛出只记日志。
 * - [close] 只停进程内计时器；已排上的计划 Toast 保留（退出后照常提醒，A3=a）。
 *
 * [onInAppAlarm] 在 [dispatcher] 的线程上调用，调用方自己切到 EDT。
 */
class FocusAlarmScheduler(
    private val settings: SettingsStore,
    private val toasts: ToastPort = NoopToastPort,
    private val onInAppAlarm: (sessionUid: String) -> Unit = {},
    private val now: () -> Instant = Instant::now,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : FocusAlarmPort, AutoCloseable {
    /** 这一条现在由谁负责提醒。 */
    enum class Route { TOAST, IN_APP }

    private class Pending(val fireAt: Instant, val title: String, val body: String, var route: Route) {
        var timer: Job? = null
        var directAlert = false
        var naturallyEnded = false
    }

    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    /** sessionUid → 已排上的提醒；只在持有本对象的锁时读写。 */
    private val pending = HashMap<String, Pending>()

    @Synchronized
    override fun scheduleCountdown(sessionUid: String, fireAt: String, taskTitle: String): FocusAlarmResult {
        if (!FocusSettings.notificationsEnabled(settings)) return FocusAlarmResult(false, tr("通知未开启"))
        val at = CoreDates.parseInstant(fireAt) ?: return FocusAlarmResult(false, tr("提醒时间无效"))
        val old = pending[sessionUid]
        if (old != null && old.fireAt == at) return FocusAlarmResult(true, null)
        old?.timer?.cancel()
        val title = tr("专注结束")
        val body = tr("「%@」的倒计时已经结束", taskTitle)
        val deliverAt = maxOf(at, now().plusSeconds(1))
        val entry = Pending(at, title, body, Route.TOAST)
        pending[sessionUid] = entry
        val scheduled = guarded("schedule", false) {
            toasts.isAvailable && toasts.schedule(id(sessionUid), deliverAt, title, body, tag(sessionUid)) {
                fallBack(sessionUid, entry, deliverAt, directAlert = true)
            }
        }
        if (!scheduled) {
            // 换成进程内计时器前撤掉可能残留的旧计划（例如时间变了、Toast 刚变得不可用）。
            if (old?.route == Route.TOAST) removeToast(sessionUid)
            fallBack(sessionUid, entry, deliverAt, directAlert = false)
        }
        return FocusAlarmResult(true, null)
    }

    @Synchronized private fun fallBack(uid: String, entry: Pending, at: Instant, directAlert: Boolean) {
        if (entry.route != Route.TOAST || !scope.isActive) return
        if (pending[uid] !== entry) {
            // Core already recognised the natural deadline while AddToSchedule was blocked. A definitive failure still owes one alert.
            if (directAlert && entry.naturallyEnded && pending[uid] == null) {
                entry.naturallyEnded = false
                scope.launch { onInAppAlarm(uid) }
            }
            return
        }
        entry.route = Route.IN_APP
        entry.directAlert = directAlert
        entry.timer = startTimer(uid, entry, at)
    }

    @Synchronized
    override fun cancelCountdown(sessionUid: String): FocusAlarmResult {
        val p = pending.remove(sessionUid)
        if (p != null && !now().isBefore(p.fireAt)) {
            p.naturallyEnded = true
            // 到点：计划 Toast 留着照常送达；进程内计时器还没响的立即响。
            if (p.route == Route.IN_APP && p.timer?.isActive == true) {
                p.timer?.cancel()
                scope.launch { ring(sessionUid, p) }
            }
        } else {
            // 只撤还没送达的（重启后内存里没有记录时也按 id 撤一次；送达时间已过的由 ToastPort 约定保留）。
            removeToast(sessionUid)
            p?.timer?.cancel()
        }
        return FocusAlarmResult(true, null)
    }

    /** 当前由谁负责这一条（测试与诊断用）；没有为 null。 */
    @Synchronized
    fun route(sessionUid: String): Route? = pending[sessionUid]?.route

    /** 停掉进程内计时器（已排上的计划 Toast 保留）。 */
    override fun close() {
        synchronized(this) { pending.clear() }
        scope.cancel()
    }

    /** 先登记再启动：延迟为 0 时协程可能立即执行。到点时只有表里仍是这一条才响。 */
    private fun startTimer(sessionUid: String, entry: Pending, at: Instant): Job {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(Duration.between(now(), at).toMillis().coerceAtLeast(0))
            val due = synchronized(this@FocusAlarmScheduler) {
                (pending[sessionUid] === entry).also { if (it) entry.timer = null }
            }
            if (due) ring(sessionUid, entry)
        }
        entry.timer = job
        job.start()
        return job
    }

    private fun ring(sessionUid: String, entry: Pending) {
        try {
            if (!entry.directAlert && toasts.isAvailable) toasts.show(entry.title, entry.body, tag(sessionUid)) else onInAppAlarm(sessionUid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[WARN][focus] alarm failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun removeToast(sessionUid: String) {
        guarded("removeScheduled", Unit) { toasts.removeScheduled(id(sessionUid)) }
    }

    /** 调 [ToastPort]：异常不传给 Core（端口是同步调用，这里的 CancellationException 也不是协程取消），记日志后返回 [fallback]。 */
    private inline fun <T> guarded(what: String, fallback: T, body: () -> T): T = try {
        body()
    } catch (e: Exception) {
        System.err.println("[WARN][focus] toast $what failed: ${e.javaClass.simpleName}: ${e.message}")
        fallback
    }

    companion object {
        /** 通知标识前缀（Mac `FocusAlarmScheduler.prefix`，FocusTimerStore.swift:329）。 */
        const val PREFIX = "focus-timer."

        /** 点击后由 01 的激活路由识别（Mac `userInfo["kind"]`）。 */
        const val KIND = "FOCUS_TIMER"

        fun id(sessionUid: String): String = PREFIX + sessionUid

        fun tag(sessionUid: String): String = "kind=$KIND&ownerUid=$sessionUid"
    }
}
