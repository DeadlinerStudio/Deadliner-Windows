package com.deadliner.windows.notifications

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.*
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.DesktopToasts
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Core owns recurrence and database change observation; this controller owns local delivery and activation. */
class DesktopNotifications(
    private val database: DeadlinerDatabase,
    private val settings: SettingsStore,
    private val toasts: DesktopToasts,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : NotificationPort, AutoCloseable {
    private val db = CoroutineScope(SupervisorJob() + CoreDispatchers.db)
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val started = AtomicBoolean()
    private val closed = AtomicBoolean()
    private val latest = AtomicReference<NotificationMetadata?>(null)
    private val actionLock = Mutex()
    private val pendingActivations = AtomicInteger()
    override val hasPendingActivations get() = !closed.get() && pendingActivations.get() > 0
    private var reconcileJob: Job? = null
    private var deliveryJob: Job? = null
    private val nextTimes = mutableMapOf<ToastGroup, Instant>()
    /** Called on the UI thread after a notification starts the app. True denotes a button, false denotes a body click. */
    var onActivationHandled: ((Boolean) -> Unit)? = null

    override fun start(model: AppModel) {
        if (closed.get() || !started.compareAndSet(false, true)) return
        toasts.setActivationHandler { raw ->
            // 在切到 EDT 前就计入排队的回调。第一条操作完成时，后续协程可能还没有开始。
            pendingActivations.incrementAndGet()
            ui.launch {
                actionLock.withLock {
                    val args = ToastArguments.parse(raw)
                    try {
                        guarded("activation") { handle(args, model) }
                    } finally {
                        pendingActivations.decrementAndGet()
                    }
                    onActivationHandled?.invoke(args?.action != null)
                }
            }
        }
        db.launch {
            guarded("configure") {
                database.configureNotificationUpdates(DesktopNotificationGateway(::submit),
                    policyProvider = { NotificationPlanner.policy(NotificationSettings.read(settings)) })
            }
            scheduleDailySummary()
            while (isActive) {
                delay(Duration.ofMinutes(30).toMillis())
                refresh()
            }
        }
    }

    override suspend fun requestAuthorization(): Boolean = !isDenied()
    override suspend fun isDenied(): Boolean = closed.get() || !toasts.setting().allowsNotifications

    override fun refresh(force: Boolean) {
        if (!started.get() || closed.get()) return
        // 先登记本次刷新。立即退出时，数据库队列里尚未开始的 Core 刷新会被取消，
        // 但关闭总开关、撤销摘要不依赖 Core 的新元数据，close 仍须把它们写到通知中心。
        if (NotificationSettings.enabled(settings)) scheduleDailySummary() else submit(emptyMetadata())
        db.launch {
            guarded("refresh") { database.triggerNotificationInfoUpdate(force) }
        }
    }

    @Synchronized private fun submit(metadata: NotificationMetadata) {
        if (closed.get()) return
        latest.set(metadata)
        scheduleDailySummary()
    }

    @Synchronized override fun scheduleDailySummary() {
        if (!started.get() || closed.get()) return
        reconcileJob?.cancel()
        reconcileJob = db.launch {
            delay(500)
            guarded("reminders") { writePending() }
        }
    }

    // Core 的回调可能在任意线程到达。到数据库线程再做补排，和每日摘要共用同一次任务读取。
    private suspend fun writePending() {
        val metadata = latest.get()
        val options = NotificationSettings.read(settings)
        val job = currentCoroutineContext().job
        fun current() = job.isActive && NotificationSettings.read(settings) == options
        val active = database.tasks.list().filter { !it.isDeleted && it.state == TaskState.ACTIVE }
        val zone = zone()
        val at = now()
        if (metadata != null) guarded("core reminders") {
            val plan = NotificationPlanner.plan(metadata, options, at, zone, active)
            // 部分写入失败时保留元数据。下一轮重排只补缺失项，若已有更新则以更新为准。
            val applied = toasts.withCenter { it.reconcile(ToastGroup.CORE, plan, at, isCurrent = ::current) }
            if (applied == true) latest.compareAndSet(metadata, null)
            scheduleDeliveryRefresh(ToastGroup.CORE, plan.firstOrNull()?.at)
        }
        val summary = if (options.enabled && options.dailySummary) {
            NotificationPlanner.summary(active.map { CoreDates.parseLocal(it.dueAt, zone)?.toInstant() }, options.dailySummaryMinutes, at, zone)
        } else null
        val snoozes = active.mapTo(HashSet()) { ToastContent.tag("snooze.${it.uid}") }
        toasts.withCenter { center ->
            center.reconcile(ToastGroup.SUMMARY, listOfNotNull(summary), at, isCurrent = ::current)
            if (!current()) return@withCenter
            val obsolete = center.pending().filter { it.group == ToastGroup.SNOOZE.key && it.tag !in snoozes && it.at > at }
            if (obsolete.isNotEmpty() && current()) center.remove(obsolete)
        }
        scheduleDeliveryRefresh(ToastGroup.SUMMARY, summary?.at)
    }

    /** Scheduled Toasts are delivered by Windows even after exit; while running, advance the next habit/daily occurrence. */
    @Synchronized private fun scheduleDeliveryRefresh(group: ToastGroup, next: Instant?) {
        if (closed.get()) return
        if (next != null) nextTimes[group] = next else nextTimes.remove(group)
        deliveryJob?.cancel()
        val nextAt = nextTimes.values.minOrNull() ?: return
        deliveryJob = db.launch {
            delay(Duration.between(now(), nextAt.plusSeconds(2)).toMillis().coerceAtLeast(1))
            synchronized(this@DesktopNotifications) { nextTimes.entries.removeIf { it.value <= nextAt } }
            refresh()
        }
    }

    private suspend fun handle(args: ToastArguments?, model: AppModel) {
        if (args?.action == null) {
            refresh()
            when {
                args == null -> model.showMainWindow()
                args.kind == "FOCUS_TIMER" -> model.openFocusTimerWindow()
                args.kind.startsWith("HABIT") -> model.openPage(Page.HABITS)
                args.kind == "DAILY_SUMMARY" -> model.openPage(Page.OVERVIEW)
                else -> model.openPage(Page.TASKS)
            }
            return
        }
        if (args.uid.isEmpty() || args.kind !in setOf("TASK_DUE", "TASK_NEARBY")) return
        when (args.action) {
            "complete" -> { model.taskCommands.completeIfActive(args.uid); refresh() }
            "delete" -> { model.taskCommands.delete(args.uid); refresh() }
            "later" -> {
                val task = model.taskCommands.item(args.uid)?.takeIf { it.state == TaskState.ACTIVE } ?: return
                val at = now()
                val item = NotificationPlanner.snooze(args, task.title, task.dueAt, at)
                toasts.withCenter { it.reconcile(ToastGroup.SNOOZE, listOf(item), at, upsertOnly = true) }
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        toasts.setActivationHandler(null)
        ui.cancel()
        val pending = synchronized(this) { reconcileJob?.isActive == true || latest.get() != null }
        runBlocking {
            db.coroutineContext.job.cancelAndJoin()
            if (started.get() && pending) withContext(CoreDispatchers.db) {
                withTimeoutOrNull(1_000) {
                    guarded("flush") { writePending() }
                }
            }
        }
    }

    private suspend inline fun guarded(step: String, block: () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { System.err.println("[WARN][notifications] $step failed: ${e.javaClass.simpleName}") }
        catch (e: LinkageError) { System.err.println("[WARN][notifications] $step failed: ${e.javaClass.simpleName}") }
    }
}

private fun emptyMetadata() = NotificationMetadata(emptyList(), emptyList(), null)

/** With a policy provider installed Core calls only the metadata and cancelAll entry points. */
private class DesktopNotificationGateway(
    private val replace: (NotificationMetadata) -> Unit,
) : NotificationGateway {
    override fun applyNotificationMetadata(metadata: NotificationMetadata) = replace(metadata)
    override fun cancelAll() = replace(emptyMetadata())
    override fun cancelAllHabitNotifications() = Unit
    override fun cancelAllTaskNotifications() = Unit
    override fun cancelDailySummaryNotification() = Unit
    override fun cancelHabitNotification(habitUid: String) = Unit
    override fun cancelTaskNotification(taskUid: String) = Unit
    override fun cancelUpcomingLiveUpdate(taskUid: String) = Unit
    override fun refreshAll(tasks: List<TaskNotificationInfo>, habits: List<HabitNotificationInfo>) = Unit
    override fun setDailySummaryNotification(config: DailySummaryConfig) = Unit
    override fun setHabitNotification(config: HabitNotificationConfig) = Unit
    override fun setTaskNotification(config: TaskNotificationConfig) = Unit
    override fun setUpcomingLiveUpdate(config: UpcomingLiveUpdateConfig) = Unit
}
