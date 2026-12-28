package com.deadliner.windows.stores

import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.windows.ai.MonthlyAnalysisGenerator
import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.SwiftNumbers
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/** 某月的 AI 洞察（Mac `MonthlyInsight`，MonthlyInsightStore.swift:5-9）。[month] 为 `yyyy-MM-01`。 */
@Serializable
data class MonthlyInsight(val month: String, val summary: String, val keywords: List<String>)

/** [MonthlyInsightStore] 的快照（Mac 的五个只读属性，:16-22）。 */
data class MonthlyInsightState(
    val result: MonthlyInsight? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** 所选月份还没有洞察，等用户点「生成洞察」（`generate = false` 时不自动发起请求）。 */
    val awaitingRequest: Boolean = false,
    /** 所选月份还没结束，暂不生成洞察。 */
    val monthInProgress: Boolean = false,
)

/**
 * 月度洞察（Mac `Stores/MonthlyInsightStore.swift`）：每月的结果保存在 `{数据目录}/MonthlyReviews/{yyyy-MM-01}.json`，
 * 保存过的月份直接显示（这份文件就是缓存，不再请求）；发起生成前先写 `{"attempted":true}`，生成中断（失败、退出）后
 * 不自动重试，提示「上次分析未完成，请点击重试」。
 *
 * 由 `AppModel` 持有，随应用存活：切页面、关窗口都不取消在途的分析（Mac `static let shared`，:11-15）；切换月份也不取消，
 * 结果照样写进那个月的文件，同一月份有在途请求时不重复发起。
 *
 * 线程：[resolve] 同步读写文件（几 KB，同 Mac 在主线程上做），返回时状态已定；生成在 [ioDispatcher] 上进行，结束后在锁内更新状态。
 * 可以在任何线程调用。AI 相关的依赖都可注入：[configuration]（`MonthlyInsightSettings.configuration`）、
 * [generator]（06 号模块提供 Lifi 实现）、[aiAvailable]（`LifiAvailability.isAvailable`）、[currentMonth]（本月月初）。
 */
class MonthlyInsightStore(
    private val directory: Path? = defaultDirectory(),
    private val configuration: () -> AIConfig? = { null },
    private val generator: MonthlyAnalysisGenerator = MonthlyAnalysisGenerator.Unavailable,
    private val aiAvailable: () -> Boolean = { LifiAvailability.isAvailable },
    private val currentMonth: () -> String = { OverviewPeriod.key(OverviewPeriod.month(LocalDate.now())) },
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val connectionRevision: StateFlow<Long>? = null,
) : AutoCloseable {
    @Serializable
    private data class Record(val attempted: Boolean, val result: MonthlyInsight? = null)

    private val scope = CoroutineScope(ioDispatcher + SupervisorJob())
    private val lock = Any()
    private val _state = MutableStateFlow(MonthlyInsightState())

    val state: StateFlow<MonthlyInsightState> = _state.asStateFlow()

    // 以下字段只在持有 [lock] 时读写。
    private var activeMonth: String? = null
    private val pending = HashMap<String, Job>()
    private var service = connectionRevision?.value

    init {
        if (connectionRevision != null) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connectionRevision.collect { synchronized(lock) { refreshService() } }
        }
    }

    // 切换月份保留请求。换服务、密钥或关闭洞察时仅保留 attempted 标记，已保存的历史月份不变。
    // resolve/finish 也同步检查，避免新请求或旧结果先于观察协程到达。
    private fun refreshService() {
        val latest = connectionRevision?.value
        if (service == latest) return
        service = latest
        val previous = pending.values.toList()
        pending.clear()
        if (_state.value.loading) _state.value = MonthlyInsightState(error = tr("上次分析未完成，请点击重试"))
        previous.forEach { it.cancel() }
    }

    /**
     * 显示某月的洞察（:33-80）：已保存的直接显示；没有保存过时，[generate] 为 true（或 [retry]）才向 AI 服务发起生成。
     * [retry] 表示用户主动要求（「生成洞察」「重试」、保存配置之后）。[MonthReview.monthStart] 为 null 时什么都不做。
     */
    fun resolve(review: MonthReview, retry: Boolean = false, generate: Boolean = true): Unit = synchronized(lock) {
        val month = review.monthStart ?: return
        if (!scope.isActive) return
        refreshService()
        activeMonth = month
        var next = MonthlyInsightState(monthInProgress = month >= currentMonth())
        var request: Job? = null
        try {
            if (next.monthInProgress) return
            next = next.copy(loading = month in pending)
            val directory = directory ?: run {
                next = next.copy(error = tr("无法打开复盘存储目录"))
                return
            }
            val file = directory.resolve("$month.json")
            try {
                if (Files.exists(file)) {
                    val record = json.decodeFromString(Record.serializer(), Files.readString(file, StandardCharsets.UTF_8))
                    val saved = record.result
                    if (saved != null && saved.month == month && saved.summary.trimSwift().isNotEmpty()) {
                        next = next.copy(result = saved, loading = false)
                        return
                    }
                    if (record.attempted && !retry && month !in pending) {
                        next = next.copy(error = tr("上次分析未完成，请点击重试"))
                        return
                    }
                }
                if (month in pending) return
                if (!generate && !retry) {
                    next = next.copy(awaitingRequest = true)
                    return
                }
                if (!aiAvailable()) {
                    next = next.copy(error = tr("当前构建未包含 AI 服务"))
                    return
                }
                val config = configuration() ?: run {
                    next = next.copy(error = tr("配置 AI 服务后可生成月度洞察"))
                    return
                }
                Files.createDirectories(directory)
                write(file, Record(attempted = true))
                request = prepare(month, file, config, review)
                pending[month] = request
                next = next.copy(loading = true)
            } catch (e: Exception) {
                next = next.copy(error = tr("复盘存储读写失败，请重试"), loading = false)
            }
        } finally {
            _state.value = next
            // 即使生成器同步完成，也应先登记请求并发出 loading。
            request?.start()
        }
    }

    private fun prepare(month: String, file: Path, config: AIConfig, review: MonthReview): Job = scope.launch(start = CoroutineStart.LAZY) {
        val request = coroutineContext[Job]!!
        synchronized(lock) {
            refreshService()
            if (pending[month] !== request) return@launch
        }
        val outcome = try {
            Result.success(generator.generate(config, month.take(7), metrics(review), review.completedTitles))
        } catch (e: Throwable) {
            // 应用关闭（close）时取消：文件停在 {"attempted":true}，下次显示「上次分析未完成」（同 Mac 退出时）。
            if (e is CancellationException && !currentCoroutineContext().isActive) throw e
            Result.failure(e)
        }
        finish(month, request, file, outcome.getOrNull()?.let { MonthlyInsight(month, it.summary, it.keywords) })
    }

    /** 生成结束（:62-78）：成功时写入文件，再更新仍在看这个月的界面；失败的提示固定中文（桥的文案，不经 strings.json）。 */
    private fun finish(month: String, request: Job, file: Path, value: MonthlyInsight?) = synchronized(lock) {
        refreshService()
        if (!request.isActive || pending[month] !== request) return
        pending.remove(month)
        val current = activeMonth == month
        if (value == null) {
            if (current) _state.value = _state.value.copy(error = OverviewBridgeTexts.ANALYSIS_FAILED, loading = false)
            return
        }
        val saved = try {
            if (value.summary.trimSwift().isEmpty()) false else {
                write(file, Record(attempted = true, result = value))
                true
            }
        } catch (e: Exception) {
            false
        }
        if (!current) return
        _state.value = if (saved) {
            _state.value.copy(result = value, error = null, loading = false)
        } else {
            _state.value.copy(error = tr("无法保存月度洞察，请重试"), loading = false)
        }
    }

    /** 原子写：同目录临时文件再改名（照 `SettingsStore.persist`）。 */
    private fun write(file: Path, record: Record) {
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(tmp, json.encodeToString(Record.serializer(), record), StandardCharsets.UTF_8)
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** 取消在途的生成（应用退出）。 */
    override fun close() = synchronized(lock) {
        pending.clear()
        scope.cancel()
        if (_state.value.loading) _state.value = MonthlyInsightState()
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        /** `AppPaths.root()/MonthlyReviews`；拿不到数据目录时为 null（Mac `try? AppPaths.applicationSupportDirectory()`）。 */
        fun defaultDirectory(): Path? = try {
            AppPaths.root().resolve("MonthlyReviews")
        } catch (e: Exception) {
            null
        }

        /**
         * 发给 AI 的指标（:61）：固定中文、不本地化（A29 = a）；数字是普通插值（不分组），完成率是 Swift `Double` 的写法（`75.0`、`81.25`）。
         */
        fun metrics(review: MonthReview): String =
            "任务总数：${review.totalTasks}\n已完成：${review.completedTasks}\n完成率：${SwiftNumbers.description(review.completionRate)}%\n" +
                "逾期（含放弃）：${review.overdueTasks}\n平均完成用时：${review.averageCompletionMinutes?.let { "$it 分钟" } ?: "无数据"}"
    }
}
