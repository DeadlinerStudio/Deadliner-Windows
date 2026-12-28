package com.deadliner.windows.stores

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.focus.FocusCompletionKind
import com.deadliner.domain.focus.FocusSession
import com.deadliner.domain.focus.FocusTargetKind
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.statistics.FocusOverviewStatistics
import com.deadliner.platform.FocusAlarmPort
import com.deadliner.viewmodel.focus.FocusTimerViewModel
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * 专注统计的汇总（Mac `FocusStore` 的 today / thisWeek / thisMonth / allTime / recentDays，`Stores/FocusStore.swift:37-43`）。
 * 只统计已保存的专注记录，正在进行的计时不算（Core `overview()` 的口径）。
 */
data class FocusSummary(
    val today: Totals = Totals.ZERO,
    val thisWeek: Totals = Totals.ZERO,
    val thisMonth: Totals = Totals.ZERO,
    val allTime: Totals = Totals.ZERO,
    /** 最近 7 天每天的专注时长（Core `overview.daily` 的最后 7 项，旧 → 新）。 */
    val recentDays: List<DayPoint> = emptyList(),
) {
    /** 一段时间内的总时长与次数（Mac `FocusStore.Summary`）。 */
    data class Totals(val totalSeconds: Long, val sessionCount: Int) {
        companion object {
            val ZERO = Totals(0, 0)
        }
    }

    /** 某一天（`yyyy-MM-dd`）的专注秒数（Mac `FocusStore.DayPoint`）。 */
    data class DayPoint(val date: String, val seconds: Long)

    companion object {
        /** FocusStore.swift:83-90。 */
        fun from(overview: FocusOverviewStatistics): FocusSummary = FocusSummary(
            today = Totals(overview.today.totalDurationSeconds, overview.today.sessionCount),
            thisWeek = Totals(overview.thisWeek.totalDurationSeconds, overview.thisWeek.sessionCount),
            thisMonth = Totals(overview.thisMonth.summary.totalDurationSeconds, overview.thisMonth.summary.sessionCount),
            allTime = Totals(overview.allTime.totalDurationSeconds, overview.allTime.sessionCount),
            recentDays = overview.daily.takeLast(7).map { DayPoint(it.startDate, it.durationSeconds) },
        )
    }
}

/**
 * 专注记录（Mac `Stores/FocusStore.swift`）：汇总 [summary]（今天页的「今日专注」、菜单栏、每日简报）来自 Core
 * `LocalFocusStatisticsRepository.overview()`；记录列表 [sessions]、改时长 [adjust]、删除 [delete] 给专注页用。
 * 都在 [CoreDispatchers.db] 上读写。
 *
 * 汇总的「今天」以 Core 的系统时钟与系统时区为准，不能注入。
 */
class FocusStore(
    private val database: DeadlinerDatabase,
    private val dispatcher: CoroutineDispatcher = CoreDispatchers.db,
    // region 04：记录的完成时机按这个时区算（Mac `Calendar.current`）；测试注入固定时区
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    // endregion 04
) : AutoCloseable {
    private val worker = CoroutineScope(dispatcher + SupervisorJob())
    private val _summary = MutableStateFlow(FocusSummary())

    /** 汇总；读取失败时保留上一次的值。 */
    val summary: StateFlow<FocusSummary> = _summary.asStateFlow()

    /** 只更新汇总（今天 / 本周 / 本月 / 累计与最近 7 天），不读取记录列表（FocusStore.swift:82-90）。不等待。 */
    fun refreshSummary() {
        worker.launch { readSummary() }
    }

    // region 04：专注页的完整刷新（原为 `refresh() = refreshSummary()`）

    /** 专注页用的完整刷新：汇总 + 最近 [FocusRecords.LIST_LIMIT] 条记录（FocusStore.swift:93-112）。不等待。 */
    fun refresh() {
        worker.launch {
            readSummary()
            readSessions()
        }
    }

    // endregion 04

    /** 在 db 线程上读取汇总并返回（测试、每日简报等需要立即拿到结果的调用方用）。 */
    suspend fun loadSummary(): FocusSummary = withContext(dispatcher) {
        readSummary()
        _summary.value
    }

    private fun readSummary() {
        try {
            _summary.value = FocusSummary.from(database.focusStatistics.overview())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Mac 在这里不会出错（Core 未声明异常时直接崩溃）；Windows 记一条日志，保留旧值。
            System.err.println("[WARN][focus] summary read failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // region 04：记录列表、改时长、删除（Mac FocusStore.swift:24-35, 58-80, 93-112）

    /**
     * 专注记录页的一条记录（Mac `FocusStore.Session`，`Stores/FocusStore.swift:24-35`；名字照 Mac，gaps §1 #9）。
     * 与 Core 的 `com.deadliner.domain.focus.FocusSession` 是两回事：界面只用这个。完成方式直接用 Core 的枚举（Mac 存 `.name` 字符串）。
     */
    data class Session(
        val id: String,
        /** 开始时的标题快照（习惯计时为习惯名；可能为空字符串，显示时换成「（未命名）」/「未命名」）。 */
        val title: String,
        val isHabit: Boolean,
        val isCountdown: Boolean,
        val startedAt: Instant?,
        val endedAt: Instant?,
        val durationSeconds: Long,
        val completionKind: FocusCompletionKind = FocusCompletionKind.FOCUS_ONLY,
        /** 所专注的任务已完成时的完成时机（FocusStore.swift:33-34、109）；习惯、未完成或已删除的任务为 null。 */
        val timing: CompletionTiming? = null,
    ) {
        /** 列表行标题：空标题为「（未命名）」（FocusView.swift:162）。 */
        val displayTitle: String get() = title.ifEmpty { tr("（未命名）") }

        /** 调整框、删除确认用的标题：空标题为「未命名」（FocusView.swift:33、62）。 */
        val plainTitle: String get() = title.ifEmpty { tr("未命名") }

        /** 右键「调整时长…」可用：时长至少 2 分钟（FocusView.swift:180）。 */
        val canAdjust: Boolean get() = durationSeconds >= ADJUST_MIN_SECONDS

        /** 行标题旁的完成时机标签：只有超前、提前完成才显示（FocusView.swift:164-173）。 */
        val timingBadge: CompletionTiming? get() = timing?.takeIf { it == CompletionTiming.AHEAD || it == CompletionTiming.EARLY }

        companion object {
            /** 「调整时长…」可用的最短时长（秒）。 */
            const val ADJUST_MIN_SECONDS = 120L

            /**
             * FocusStore.swift:99-110。[tasks] 是未删除任务的 uid → [TaskItem]（只用来算完成时机）。
             * 开始 / 结束时间用 [CoreDates.parseInstant] 读（解析失败为 null，列表里归入「未知日期」）。
             */
            fun from(session: FocusSession, tasks: Map<String, TaskItem>, zone: ZoneId): Session {
                val target = session.boundTarget
                return Session(
                    id = session.uid,
                    title = session.targetTitleSnapshot,
                    isHabit = target.kind == FocusTargetKind.HABIT,
                    isCountdown = session.mode == FocusTimerMode.COUNTDOWN,
                    startedAt = CoreDates.parseInstant(session.startedAt),
                    endedAt = CoreDates.parseInstant(session.endedAt),
                    durationSeconds = session.durationSeconds,
                    completionKind = session.completionKind,
                    timing = if (target.kind == FocusTargetKind.TASK) tasks[target.uid]?.let { CompletionTiming.of(it, zone) } else null,
                )
            }
        }
    }

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())

    /** 最近的专注记录（已按开始时间倒序，不含已删除的）；只在 [refresh] 时读取，读取失败时保留上一次的值。 */
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    /**
     * 把一条记录的时长改成 [minutes] 分钟（调整框的值；Mac 传 `minutes * 60`，FocusView.swift:40）。Core 只允许改短，且不超过墙钟时长与 24 小时。返回失败说明，成功或无变化为 null（FocusStore.swift:58-60）。
     * 返回前已刷新汇总与列表；只刷新本 Store，不调 `refreshAll`（Mac 同：计时窗的「今天已专注」等下一次 Core 发布状态再更新）。
     */
    suspend fun adjust(id: String, minutes: Int): String? = mutate(id, minutes * 60L)

    /** 删除一条记录（软删除，会同步到其他设备）。返回失败说明，成功为 null（FocusStore.swift:62-65）。 */
    suspend fun delete(id: String): String? = mutate(id, null)

    /** 等待此前排进 db 线程的读取都执行完（测试用；读取直接写 StateFlow，两跳足够）。 */
    suspend fun settle() {
        repeat(2) { withContext(dispatcher) {} }
    }

    /**
     * 照 Core appleMain `IosOverviewStateBridge.mutateFocusSession`：每次新建一个 VM（提醒端口 `NONE`，不碰进行中的计时），
     * 调 `adjustSessionDurationNow` / `deleteSessionNow`（suspend，没有忙碌保护）；之后先刷新再给出结果（FocusStore.swift:68-80）。
     * VM 内部 `runCatching`：抛异常时 `lastOutcome` 仍是初值 null、`error` 是异常文字，结果按 INVALID_STATE + 异常文字。
     */
    private suspend fun mutate(id: String, seconds: Long?): String? {
        val (outcome, error) = withContext(dispatcher) {
            val result = try {
                val vm = FocusTimerViewModel(database.createFocusTimerService(FocusAlarmPort.NONE), database.focusSessions, database.tasks, worker)
                val state = if (seconds == null) vm.deleteSessionNow(id) else vm.adjustSessionDurationNow(id, seconds)
                (state.lastOutcome ?: FocusTimerOutcome.INVALID_STATE) to state.error
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FocusTimerOutcome.INVALID_STATE to e.message
            }
            readSummary()
            readSessions()
            result
        }
        return when (outcome) {
            FocusTimerOutcome.APPLIED, FocusTimerOutcome.NO_OP -> null
            FocusTimerOutcome.INVALID_DURATION -> tr("时长只能改短，且不能为 0")
            else -> error?.takeIf { it.isNotEmpty() } ?: tr("操作失败（%@）", outcome.name)
        }
    }

    /** FocusStore.swift:95-111：未删除任务（重复 uid 保留第一个）用来算完成时机；记录取最近 300 条、去掉已删除的。 */
    private fun readSessions() {
        try {
            val zone = zone()
            val tasks = LinkedHashMap<String, TaskItem>()
            for (task in database.tasks.list()) {
                if (!task.isDeleted) tasks.putIfAbsent(task.uid, TaskItem.from(task, zone))
            }
            _sessions.value = database.focusSessions.recent(FocusRecords.LIST_LIMIT)
                .filter { !it.isDeleted }
                .map { Session.from(it, tasks, zone) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[WARN][focus] sessions read failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // endregion 04

    override fun close() {
        worker.cancel()
    }
}
