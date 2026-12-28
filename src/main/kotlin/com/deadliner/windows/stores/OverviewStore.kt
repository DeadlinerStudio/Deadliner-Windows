package com.deadliner.windows.stores

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.statistics.FocusStatisticsDateRange
import com.deadliner.domain.statistics.FocusStatisticsQuery
import com.deadliner.domain.statistics.FocusStatisticsRepository
import com.deadliner.viewmodel.overview.OverviewViewModel
import com.deadliner.windows.core.CoreDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap

/**
 * 概览页的订阅层（Mac `Stores/OverviewStore.swift`；Mac 经 Core appleMain 的 `IosOverviewStateBridge`，JVM jar 里没有这个桥，
 * 这里直接调 `OverviewViewModel.load*Now` 并复刻桥的兜底文案）。
 *
 * 所有统计（今日、历史、时间段、每日 / 每周 / 每月、热力图、上月回顾、所选月份、任意区间）都由 Core `OverviewViewModel` 计算；
 * Windows 只做值类型换算。本机推算的只有完成时机（[CompletionTiming]，与 Mac 相同）。每次刷新取一次快照，不常驻订阅。
 *
 * 线程与并发：
 * - Core 读（`loadNow` / `loadMonthNow` / `loadRangeNow`、`focusStatistics`、`tasks.list()`）全部排在 [dispatcher]（单线程
 *   [CoreDispatchers.db]）上，先进先出，旧请求的结果总是先到。Mac 在主线程同步读的完成时机与专注（`refreshTimings`、`timing`、
 *   `focusRange`、`refreshFocus`）也放到这条线程。
 * - 每类请求有一个代次号（Mac `generation` / `monthGeneration` / `intervalGeneration` / `annualGeneration`）。发起时代次加一，
 *   并把「请求开始」的状态一次写进 [state]；结果在锁内比对代次后才发布，检查与发布之间不会插进新的请求，「最新选择优先」。
 *   公开方法可以在任何线程调用（界面在 EDT 上调用），结果按 `StateFlow` 发布，Compose 用 `collectAsState()`。
 * - 一次 [refresh] 内，主快照、所选月份、所选区间的完成时机共用同一份任务列表（只读一次 `tasks.list()`）。
 *
 * 时间：[clock] / [zone] 可注入（测试、离屏截图固定时刻）。Core 解析本地时间用的是 JVM 默认时区（`OverviewViewModel.kt:447`
 * `TimeZone.currentSystemDefault()`），所以 [zone] 必须与 JVM 默认时区相同，不能只改 provider（05 笔记 §1.1）。
 * 专注统计 `overview()` / `snapshot()` 用 Core 的系统时钟，不能注入。
 *
 * [focusStatistics] 缺省是 `database.focusStatistics`；测试换成会出错的替身，验证读取失败时保留旧值（gaps §2.1-11）。
 *
 * 出错：Core 读取连 `Error`（`NotImplementedError`、`StackOverflowError` 等）一起接住，转成错误文案发布，加载标志一定会落下
 * （Mac 的桥 `IosOverviewStateBridge.kt:84-85/95-96` 是 `catch (error: Throwable)`；Core 自己的 `loadNow` 也是）。
 */
class OverviewStore(
    private val database: DeadlinerDatabase,
    private val dispatcher: CoroutineDispatcher = CoreDispatchers.db,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val focusStatistics: FocusStatisticsRepository = database.focusStatistics,
) : AutoCloseable {
    private val worker = CoroutineScope(dispatcher + SupervisorJob())
    private val lock = Any()
    private val _state = MutableStateFlow(OverviewState())

    /** 当前快照（见 [OverviewState]）。 */
    val state: StateFlow<OverviewState> = _state.asStateFlow()

    @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
    private val viewModel = OverviewViewModel(
        database.tasks,
        database.habits,
        worker,
        { kotlinx.datetime.Instant.fromEpochMilliseconds(clock().toEpochMilli()) },
        { TimeZone.of(zone().id) },
    )

    // 以下字段只在持有 [lock] 时读写。
    private var generation = 0
    private var monthGeneration = 0
    private var intervalGeneration = 0
    private var annualGeneration = 0
    private var selectedMonth: String? = null
    private var selectedInterval: Pair<String, String>? = null
    private var stopped = false

    /**
     * 重新读取全部（OverviewStore.swift:200-216）：主快照与完成时机 → 已选月份 → 已选区间 → 今年 → 专注。
     * 写入后（`AppModel.refreshAll` 在概览显示时）、回到前台、跨天、时区变化时调用。
     */
    fun refresh() {
        val request: Int
        val month: String?
        val interval: Pair<String, String>?
        synchronized(lock) {
            if (stopped) return
            request = ++generation
            month = selectedMonth
            interval = selectedInterval
            _state.update { it.copy(isLoading = true) }
        }
        // 这一轮共用的任务列表：完成时机（全部、所选月、所选区间）只读一次。
        val tasks = worker.async { readTasks() }
        worker.launch {
            val snapshot = viewModel.loadNow()
            val items = tasks.await()
            val (days, months) = timings(items)
            publish({ generation == request }) {
                apply(it, snapshot).copy(dayTimings = days, monthTimings = months)
            }
        }
        if (month != null) loadMonth(month, tasks)
        if (interval != null) loadInterval(interval.first, interval.second, tasks)
        loadAnnual()
        refreshFocus(request)
    }

    /**
     * 读取某个月（`yyyy-MM-01`；OverviewStore.swift:254-302）。结果在 [OverviewState.month]，失败在 [OverviewState.monthError]；
     * 同时读上一个月给「较上月同期」（[OverviewState.previousMonth] / [OverviewState.comparisonError]），不影响 `monthLoading`。
     * 该月的完成时机与专注和结果同一次发布。[monthStart] 不是日期时只发 Core 请求（Core 报错，进入 monthError）。
     */
    fun loadMonth(monthStart: String) = loadMonth(monthStart, null)

    /**
     * 读取区间 `[start, end)`（`yyyy-MM-dd`；OverviewStore.swift:331-360）。结果在 [OverviewState.interval] 等，
     * 失败（起点不早于终点、超过 3660 天）在 [OverviewState.intervalError]。专注只在 `start < end`（字符串比较）时读取，
     * 避免 Core 的专注统计抛异常。
     */
    fun loadInterval(start: String, end: String) = loadInterval(start, end, null)

    private fun loadMonth(monthStart: String, batch: Deferred<List<TaskItem>>?) {
        val request: Int
        synchronized(lock) {
            if (stopped) return
            selectedMonth = monthStart
            request = ++monthGeneration
            _state.update { it.copy(monthError = null, comparisonError = null, monthLoading = true, month = null, previousMonth = null) }
        }
        worker.launch {
            val start = OverviewDates.date(monthStart)
            // Mac 解析失败时不更新这两项（:256-266）。
            val timing = start?.let { timing(batch?.await() ?: readTasks(), it, it.plusMonths(1)) }
            val focus = start?.let { focusRange(OverviewPeriod.key(it), OverviewPeriod.key(it.plusMonths(1))) }
            val result = readCore(MONTH_FALLBACK) { viewModel.loadMonthNow(monthStart) }
            publish({ monthGeneration == request }) { s ->
                val base = s.copy(
                    monthTiming = timing ?: s.monthTiming,
                    focusMonth = if (start != null) focus else s.focusMonth,
                    monthLoading = false,
                )
                result.fold(
                    onSuccess = { m ->
                        base.copy(
                            month = MonthDetail(
                                review = MonthReview.from(m.review),
                                distribution = HistoryCounts.exclusive(m.statusDistribution),
                                archivedTasks = m.archivedTaskCount,
                                archivedHabits = m.archivedHabitCount,
                            ),
                        )
                    },
                    onFailure = { base.copy(monthError = it.message) },
                )
            }
            if (start == null) return@launch
            val previous = OverviewPeriod.key(OverviewPeriod.shift(start, -1))
            val earlier = readCore(MONTH_FALLBACK) { viewModel.loadMonthNow(previous) }
            publish({ monthGeneration == request }) { s ->
                earlier.fold(
                    onSuccess = { s.copy(previousMonth = MonthReview.from(it.review)) },
                    onFailure = { s.copy(comparisonError = it.message) },
                )
            }
        }
    }

    private fun loadInterval(start: String, end: String, batch: Deferred<List<TaskItem>>?) {
        val request: Int
        synchronized(lock) {
            if (stopped) return
            selectedInterval = start to end
            request = ++intervalGeneration
            _state.update { it.copy(intervalLoading = true, intervalError = null, interval = null) }
        }
        worker.launch {
            // 无效范围交给 Core 的 loadRangeNow 报错；不传给专注统计（:339-340）。
            val focus = if (start < end) focusRange(start, end) else null
            val from = OverviewDates.date(start)
            val to = OverviewDates.date(end)
            val timing = if (from != null && to != null) timing(batch?.await() ?: readTasks(), from, to) else emptyMap()
            val result = readCore(RANGE_FALLBACK) { viewModel.loadRangeNow(start, end) }
            publish({ intervalGeneration == request }) { s ->
                val base = s.copy(focusInterval = focus, intervalTiming = timing, intervalLoading = false)
                result.fold(
                    onSuccess = { r ->
                        base.copy(
                            interval = MonthReview.from(r.metrics, null, r.daily, r.completedTaskTitles),
                            intervalDistribution = HistoryCounts.exclusive(r.statusDistribution),
                            intervalPeriods = DayPeriod.counts(r.completionBuckets),
                        )
                    },
                    onFailure = { base.copy(intervalError = it.message) },
                )
            }
        }
    }

    /** 今年 1 月 1 日到明天（不含）的每日完成与专注（年度贡献；OverviewStore.swift:362-385）。 */
    private fun loadAnnual() {
        val request: Int
        synchronized(lock) {
            if (stopped) return
            request = ++annualGeneration
            _state.update { it.copy(annualLoading = true, annualError = null) }
        }
        worker.launch {
            val today = today()
            val start = OverviewPeriod.key(today.withDayOfYear(1))
            val end = OverviewPeriod.key(today.plusDays(1))
            val focus = focusRange(start, end)?.dailyMap.orEmpty()
            val result = readCore(RANGE_FALLBACK) { viewModel.loadRangeNow(start, end) }
            publish({ annualGeneration == request }) { s ->
                val base = s.copy(annualFocus = focus, annualLoading = false)
                result.fold(
                    onSuccess = { r -> base.copy(annual = r.daily.map { DayCount(it.date, it.completedCount) }) },
                    onFailure = { base.copy(annualError = it.message) },
                )
            }
        }
    }

    /**
     * 趋势用的专注序列与近 30 天（OverviewStore.swift:218-229）。今天 / 本周合计复用 [FocusSummary.from]（03 的专注汇总）。
     * Mac 的专注读取没有错误处理（出错即崩溃）；这里记日志，保留旧值。
     */
    private fun refreshFocus(request: Int) {
        worker.launch {
            val overview = try {
                focusStatistics.overview()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                warn("focus overview", e)
                null
            }
            val today = today()
            val last30 = focusRange(OverviewPeriod.key(today.minusDays(29)), OverviewPeriod.key(today.plusDays(1)))
            publish({ generation == request }) { s ->
                if (overview == null) return@publish s.copy(focusLast30 = last30 ?: s.focusLast30)
                val summary = FocusSummary.from(overview)
                fun points(list: List<com.deadliner.domain.statistics.FocusDurationPoint>) = list.map { FocusPoint(it.startDate, it.durationSeconds) }
                s.copy(
                    focus = FocusTrend(
                        todaySeconds = summary.today.totalSeconds,
                        weekSeconds = summary.thisWeek.totalSeconds,
                        daily = points(overview.daily),
                        monthly = points(overview.monthly),
                        rollingWeekly = points(overview.rollingWeekly),
                    ),
                    focusLast30 = last30 ?: s.focusLast30,
                )
            }
        }
    }

    /**
     * 停止（OverviewStore.swift:416-423，`AppModel.close()` 调用）：所有代次加一，在途结果不再发布，之后的请求忽略。
     * 可在任意线程调用（含关闭钩子线程）。
     */
    fun stop() {
        synchronized(lock) {
            stopped = true
            generation++
            monthGeneration++
            intervalGeneration++
            annualGeneration++
        }
        worker.cancel()
    }

    override fun close() = stop()

    /**
     * 等待此前排进 db 线程的读取都执行完、结果已发布（测试与需要立即读到结果的调用方用）。
     * 每个请求在 db 线程上一次跑完（读 → 发布），没有中途挂起，所以排 [SETTLE_HOPS] 次空任务足够。
     */
    suspend fun settle() {
        repeat(SETTLE_HOPS) { withContext(dispatcher) {} }
    }

    // region 完成时机（Mac 本机推算，OverviewStore.swift:393-414）

    /** 未删除任务的界面快照；读取失败记日志并当作空（Core 的统计自己会报错）。 */
    private fun readTasks(): List<TaskItem> = try {
        val zone = zone()
        database.tasks.list().filter { !it.isDeleted }.map { TaskItem.from(it, zone) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        warn("tasks", e)
        emptyList()
    }

    /** 每天 / 每月完成的任务按完成时机计数（键为本地日期 / 月初），不限范围，含已归档的任务。 */
    private fun timings(tasks: List<TaskItem>): Pair<Map<String, Map<CompletionTiming, Int>>, Map<String, Map<CompletionTiming, Int>>> {
        val zone = zone()
        val days = TreeMap<String, MutableMap<CompletionTiming, Int>>()
        val months = TreeMap<String, MutableMap<CompletionTiming, Int>>()
        for (task in tasks) {
            val done = task.completedAt ?: continue
            val timing = CompletionTiming.of(task, zone) ?: continue
            val day = LocalDate.ofInstant(done, zone)
            days.getOrPut(OverviewPeriod.key(day)) { LinkedHashMap() }.merge(timing, 1, Int::plus)
            months.getOrPut(OverviewPeriod.key(OverviewPeriod.month(day))) { LinkedHashMap() }.merge(timing, 1, Int::plus)
        }
        return days to months
    }

    /** 完成时间在本地日期 `[start, end)` 内的任务按完成时机计数（OverviewStore.swift:410-414）。 */
    private fun timing(tasks: List<TaskItem>, start: LocalDate, end: LocalDate): Map<CompletionTiming, Int> {
        val zone = zone()
        return CompletionTiming.counts(tasks, start.atStartOfDay(zone).toInstant(), end.atStartOfDay(zone).toInstant(), zone)
    }

    // endregion

    /** 某个日期范围的专注统计（`yyyy-MM-dd`，结束不含；OverviewStore.swift:237-251）。读取失败记日志，返回 null。 */
    private fun focusRange(start: String, endExclusive: String): FocusRange? = try {
        val range = FocusStatisticsDateRange(start, endExclusive)
        FocusRange.from(focusStatistics.snapshot(FocusStatisticsQuery(range, null, null, null, null)))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        warn("focus range $start..$endExclusive", e)
        null
    }

    private fun apply(s: OverviewState, state: com.deadliner.viewmodel.overview.OverviewUiState): OverviewState {
        val summary = state.summary
        return s.copy(
            today = OverviewToday(summary.completedToday, summary.pendingDueFromNow, summary.overdueToday, summary.activeAbandoned),
            history = HistoryCounts.from(state.history),
            periods = DayPeriod.counts(state.completionBuckets),
            daily = state.daily.map(DayCount::from),
            weekly = state.weekly.map { DayCount(it.weekStart, it.completedCount) },
            monthly = state.monthly.map { MonthCount(it.monthStart, it.totalCount, it.completedCount, it.overdueCompletedCount) },
            contribution = state.contribution.map { DayCount(it.date, it.completedCount) },
            lastMonth = MonthReview.from(state.lastMonth),
            isLoading = false,
            errorMessage = state.error,
        )
    }

    /** 代次仍相同时更新快照；检查与更新都在锁内。 */
    private inline fun publish(current: () -> Boolean, transform: (OverviewState) -> OverviewState) {
        synchronized(lock) {
            if (stopped || !current()) return
            _state.update(transform)
        }
    }

    /**
     * Core 读取：出错时 `e.message ?: 兜底文案`（桥的 `IosOverviewStateBridge.kt:85/96`，兜底文案固定中文、不经 strings.json，
     * 英文界面也显示中文，同 Mac）。取消照常抛出；其余连 `Error` 一起接住（同桥的 `catch (error: Throwable)`），
     * 否则异常会越过 `worker.launch` 落到 db 线程，`monthLoading` 等一直为 true、界面永远转圈。
     */
    private inline fun <T> readCore(fallback: String, read: () -> T): Result<T> = try {
        Result.success(read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(IllegalStateException(e.message ?: fallback, e))
    }

    private fun today(): LocalDate = LocalDate.ofInstant(clock(), zone())

    private fun warn(what: String, e: Throwable) {
        System.err.println("[WARN][overview] $what read failed: ${e.javaClass.simpleName}: ${e.message}")
    }

    companion object {
        private const val MONTH_FALLBACK = OverviewBridgeTexts.MONTH_FAILED
        private const val RANGE_FALLBACK = OverviewBridgeTexts.RANGE_FAILED
        private const val SETTLE_HOPS = 2
    }
}
