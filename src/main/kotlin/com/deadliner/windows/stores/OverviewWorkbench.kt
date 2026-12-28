package com.deadliner.windows.stores

import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 概览的分区（Mac `OverviewTab`，`OverviewWorkbench.swift:4-16`）。[rawValue] 保存在设置里，与界面语言无关。 */
enum class OverviewTab(val rawValue: String, private val titleKey: String) {
    DASHBOARD("dashboard", "总览"),
    TASKS("tasks", "任务统计"),
    TRENDS("trends", "趋势分析"),
    REVIEW("review", "月度复盘");

    val title: String get() = tr(titleKey)

    companion object {
        fun of(raw: String?): OverviewTab? = entries.firstOrNull { it.rawValue == raw }
    }
}

/** 任务统计的时间范围（Mac `OverviewScope`，:18-31）。 */
enum class OverviewScope(val rawValue: String, private val titleKey: String) {
    SELECTED_MONTH("selectedMonth", "所选月"),
    LAST_30_DAYS("last30Days", "近30天"),
    THIS_YEAR("thisYear", "本年"),
    CUSTOM("custom", "自定义"),
    ALL_TIME("allTime", "全部时间");

    val title: String get() = tr(titleKey)
}

/** 可以按顺序保存的卡片（`OverviewStorage.order` 的泛型约束）。 */
interface OverviewCard {
    val rawValue: String
}

/** 「全部时间」下可排序的卡片（:33-45，顺序保存在 `overview.desktop.taskOrder`）。 */
enum class OverviewTaskCard(override val rawValue: String, private val titleKey: String) : OverviewCard {
    TODAY("today", "今日概况"),
    TIME_OF_DAY("timeOfDay", "完成时间分布"),
    HISTORY("history", "历史统计");

    val title: String get() = tr(titleKey)
}

/** 趋势分析中可排序的卡片（:47-61，顺序保存在 `overview.desktop.trendOrder`）。 */
enum class OverviewTrendCard(override val rawValue: String, private val titleKey: String) : OverviewCard {
    ANNUAL("annual", "年度贡献"),
    DAILY("daily", "每日完成"),
    MONTHLY("monthly", "每月趋势"),
    WEEKLY("weekly", "每周完成"),
    FOCUS("focus", "专注时长");

    val title: String get() = tr(titleKey)
}

/** 概览设置的保存与读取（Mac `OverviewStorage`，:63-90）。 */
object OverviewStorage {
    const val TAB_KEY = "overview.desktop.tab"
    const val TASK_ORDER_KEY = "overview.desktop.taskOrder"
    const val TREND_ORDER_KEY = "overview.desktop.trendOrder"

    /**
     * 保存的顺序（逗号分隔）：按 `,` 拆开（保留空段，空段不认识、丢弃），去重，丢掉不认识的，缺少的按默认顺序补在后面（:68-74）。
     */
    fun <C : OverviewCard> order(raw: String, all: List<C>): List<C> {
        val saved = mutableListOf<C>()
        for (part in raw.split(",")) {
            val card = all.firstOrNull { it.rawValue == part } ?: continue
            if (card !in saved) saved += card
        }
        return saved + all.filter { it !in saved }
    }

    fun taskOrder(raw: String): List<OverviewTaskCard> = order(raw, OverviewTaskCard.entries)

    fun trendOrder(raw: String): List<OverviewTrendCard> = order(raw, OverviewTrendCard.entries)

    fun raw(order: List<OverviewCard>): String = order.joinToString(",") { it.rawValue }

    /** 「将『…』置顶」（:279-281）。 */
    fun <C : OverviewCard> pinned(order: List<C>, card: C): List<C> = listOf(card) + order.filter { it != card }

    /** 保存的分区；不认识或没有时为总览（`@AppStorage` 的缺省）。 */
    fun tab(settings: SettingsStore): OverviewTab = OverviewTab.of(settings.string(TAB_KEY)) ?: OverviewTab.DASHBOARD

    fun setTab(settings: SettingsStore, tab: OverviewTab) = settings.putString(TAB_KEY, tab.rawValue)

    private val legacyNames = mapOf(
        "总览" to OverviewTab.DASHBOARD.rawValue, "任务统计" to OverviewTab.TASKS.rawValue,
        "趋势分析" to OverviewTab.TRENDS.rawValue, "月度复盘" to OverviewTab.REVIEW.rawValue,
        "今日概况" to OverviewTaskCard.TODAY.rawValue, "完成时间分布" to OverviewTaskCard.TIME_OF_DAY.rawValue,
        "历史统计" to OverviewTaskCard.HISTORY.rawValue,
        "年度贡献" to OverviewTrendCard.ANNUAL.rawValue, "每日完成" to OverviewTrendCard.DAILY.rawValue,
        "每月趋势" to OverviewTrendCard.MONTHLY.rawValue, "每周完成" to OverviewTrendCard.WEEKLY.rawValue,
        "专注时长" to OverviewTrendCard.FOCUS.rawValue,
    )

    /**
     * 早期版本用中文名作标识；启动时换成英文标识（:76-89，Mac `AppModel.swift:84`）。Windows 没有旧数据，
     * 但设置文件可能从 Mac 复制过来，保留无害。已经是新标识时不改动。
     */
    fun migrate(settings: SettingsStore) {
        settings.string(TAB_KEY)?.let { tab -> legacyNames[tab]?.let { settings.putString(TAB_KEY, it) } }
        for (key in listOf(TASK_ORDER_KEY, TREND_ORDER_KEY)) {
            val raw = settings.string(key) ?: continue
            val items = raw.split(",")
            if (items.none { it in legacyNames }) continue
            settings.putString(key, items.joinToString(",") { legacyNames[it] ?: it })
        }
    }
}

/**
 * 工作台不持久的选择（Mac `OverviewWorkbench` 的 `@State`，:105-112）。日期都是本地日期；[end] 为最后一天（包含）。
 */
data class OverviewSelection(
    /** 所选月份的月初。 */
    val selectedMonth: LocalDate,
    val scope: OverviewScope = OverviewScope.SELECTED_MONTH,
    val start: LocalDate,
    val end: LocalDate,
    /** 自定义范围的两个日期选择器（点「应用范围」才生效）。 */
    val draftStart: LocalDate,
    val draftEnd: LocalDate,
    val rangeError: String? = null,
)

/** 结果卡的「较上月同期」一行：[delta] > 0 绿、< 0 红、= 0 次要色（OverviewWorkbench.swift:213-217、233-238）。 */
data class MonthComparison(val text: String, val delta: Int)

/**
 * 概览工作台的逻辑（Mac `Features/Overview/OverviewWorkbench.swift` 里与界面无关的部分）：月份翻页、任务统计的范围、
 * 刷新时机、月度洞察的触发、分享数据与几处文案。界面（05 UI）持有一份（`remember`），只在 EDT 上调用。
 *
 * 生命周期（:154-162）：页面出现时 [appear]；回到前台、跨天、系统时区变化时 [refresh]；页面显示期间 [bind] 跟随
 * `store.month` / `store.lastMonth` 的变化读取洞察。「现在」来自注入的 [clock] / [zone]（离屏截图固定时刻）。
 * 应用里必须传 `clock = model.overviewClock`（与 `OverviewStore`、`MonthlyInsightStore` 同一个时钟），不要用缺省的 `Instant::now`。
 */
class OverviewWorkbenchModel(
    private val store: OverviewStore,
    private val insight: MonthlyInsightStore,
    private val settings: SettingsStore,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val _selection: MutableStateFlow<OverviewSelection>

    init {
        val today = today()
        val month = OverviewPeriod.month(today)
        _selection = MutableStateFlow(OverviewSelection(month, OverviewScope.SELECTED_MONTH, month, today, month, today))
    }

    val selection: StateFlow<OverviewSelection> = _selection.asStateFlow()

    private val _tab = MutableStateFlow(OverviewStorage.tab(settings))

    /**
     * 当前分区，可观察（Mac `@AppStorage`，改了界面就重画）。工作台自己也会改它（结果卡的「任务统计」按钮，
     * [showTasksForSelectedMonth]），所以界面要 `collectAsState()` 这一项，不要只读一次 [tab]。
     */
    val tabState: StateFlow<OverviewTab> = _tab.asStateFlow()

    /** 当前分区；写入时同时更新 [tabState] 和设置（`overview.desktop.tab`）。 */
    var tab: OverviewTab
        get() = _tab.value
        set(value) {
            _tab.value = value
            OverviewStorage.setTab(settings, value)
        }

    /** [onRefreshTick] 第一次看到的信号值（页面进入时）；之后变了才刷新。 */
    private var seenRefreshTick: Int? = null

    fun today(): LocalDate = LocalDate.ofInstant(clock(), zone())

    /** 页面出现（:154-157）：先读所选月份，再全部刷新。 */
    fun appear() {
        store.loadMonth(OverviewPeriod.key(_selection.value.selectedMonth))
        refresh()
    }

    /** 刷新所有概览数据（:370）：store、当前范围、月度洞察。 */
    fun refresh() {
        store.refresh()
        loadRange()
        loadInsight()
    }

    /**
     * `AppModel.overviewRefreshTick`（回到前台、跨天、时区变化）的接收点：页面里写
     * `LaunchedEffect(model.overviewRefreshTick) { workbench.onRefreshTick(model.overviewRefreshTick) }`。
     * 第一次只记下当前值、不刷新（进入页面由 [appear] 读取；Mac 的 `onAppear` 只跑一次，:154-157），之后值变了才 [refresh]。
     * 返回是否刷新了。工作台随页面 `remember`，每次进入页面重新计起（审查修复：原写法 `if (it > 0) refresh()` 每次进入都重复刷新）。
     */
    fun onRefreshTick(tick: Int): Boolean {
        val previous = seenRefreshTick
        seenRefreshTick = tick
        if (previous == null || previous == tick) return false
        refresh()
        return true
    }

    /** 上一个月：年份 ≤ 1900 时禁用（:176）。 */
    fun canGoToPreviousMonth(): Boolean = _selection.value.selectedMonth.year > 1900

    /** 下一个月：已经是本月（或更晚）时禁用（:181）。 */
    fun canGoToNextMonth(): Boolean = _selection.value.selectedMonth < OverviewPeriod.month(today())

    /** 所选月份是本月（「本月进行中」/「历史月份 · 按当前任务状态统计」，:169）。 */
    fun isCurrentMonth(): Boolean = _selection.value.selectedMonth == OverviewPeriod.month(today())

    /**
     * 前后翻月（:365）。带上按钮的禁用条件（:173-180：「‹」在年份 ≤ 1900 时、「›」在本月时禁用，禁用的按钮快捷键也不触发）：
     * 不能翻时什么都不做、返回 false，不会去读未来的月份（Core 会报英文的 `Future months are unavailable`）。
     */
    fun changeMonth(offset: Int): Boolean {
        if (offset < 0 && !canGoToPreviousMonth() || offset > 0 && !canGoToNextMonth()) return false
        _selection.update { it.copy(selectedMonth = OverviewPeriod.shift(it.selectedMonth, offset.toLong())) }
        selectMonth()
        return true
    }

    /** 当前分区有没有月份条：总览、月度复盘，以及范围为「所选月」的任务统计（gaps §2.1-4）。 */
    fun hasMonthBar(): Boolean = when (tab) {
        OverviewTab.TRENDS -> false
        OverviewTab.TASKS -> _selection.value.scope == OverviewScope.SELECTED_MONTH
        OverviewTab.DASHBOARD, OverviewTab.REVIEW -> true
    }

    /**
     * Ctrl+←/→（Mac ⌘←/⌘→）：当前分区没有月份条、或按钮禁用时返回 false（不消费按键）。
     * `OverviewPage` 直接注册 `model.overviewMonthStep = workbench::monthStep`（gaps §2.1-2）。
     */
    fun monthStep(offset: Int): Boolean = hasMonthBar() && changeMonth(offset)

    /** 「本月」按钮（:178）。 */
    fun goToCurrentMonth() {
        _selection.update { it.copy(selectedMonth = OverviewPeriod.month(today())) }
        selectMonth()
    }

    /** 读取所选月份；范围是「所选月」时同时重算范围（:366-369）。 */
    fun selectMonth() {
        store.loadMonth(OverviewPeriod.key(_selection.value.selectedMonth))
        if (_selection.value.scope == OverviewScope.SELECTED_MONTH) loadRange()
    }

    /** 切换范围（Picker 的 `onChange(of: scope)`，:267）：变了才重算。 */
    fun setScope(scope: OverviewScope) {
        if (_selection.value.scope == scope) return
        _selection.update { it.copy(scope = scope) }
        loadRange()
    }

    fun setDraftStart(date: LocalDate) = _selection.update { it.copy(draftStart = date) }

    fun setDraftEnd(date: LocalDate) = _selection.update { it.copy(draftEnd = date) }

    /** 「应用范围」（:277）。 */
    fun applyCustomRange() = loadRange()

    /** 结果卡的「任务统计」按钮（:224）：切到任务统计、范围设为所选月并重算（Mac 在 scope 变化时还会再算一次，结果相同）。 */
    fun showTasksForSelectedMonth() {
        tab = OverviewTab.TASKS
        setScope(OverviewScope.SELECTED_MONTH)
        loadRange()
    }

    /**
     * 按范围算出起止并读取区间（:377-391）：所选月为整月（可以晚于今天）；近 30 天为今天往前 29 天到今天；本年为 1 月 1 日到**今天**；
     * 自定义为两个选择器的日期；全部时间**直接返回**（不清除之前的范围错误，A45 = a 照搬）。跨度不在 0..3659 天时
     * 显示「请选择 1 至 3660 天的有效日期范围」。
     */
    fun loadRange() {
        val today = today()
        val current = _selection.value
        val (start, end) = when (current.scope) {
            OverviewScope.SELECTED_MONTH -> current.selectedMonth to OverviewPeriod.shift(current.selectedMonth, 1).minusDays(1)
            OverviewScope.LAST_30_DAYS -> today.minusDays(29) to today
            OverviewScope.THIS_YEAR -> today.withDayOfYear(1) to today
            OverviewScope.ALL_TIME -> return
            OverviewScope.CUSTOM -> current.draftStart to current.draftEnd
        }
        val days = ChronoUnit.DAYS.between(start, end)
        if (days !in 0 until MAX_RANGE_DAYS) {
            _selection.update { it.copy(start = start, end = end, rangeError = tr("请选择 1 至 3660 天的有效日期范围")) }
            return
        }
        _selection.update { it.copy(start = start, end = end, rangeError = null) }
        store.loadInterval(OverviewPeriod.key(start), OverviewPeriod.key(end.plusDays(1)))
    }

    /**
     * 读取所选月份已保存的洞察（:373-376）。只有最近一个完整月（Core 的 `lastMonth`）会自动生成；其他月份要点「生成洞察」。
     */
    fun loadInsight(state: OverviewState = store.state.value) {
        val review = state.month?.review ?: return
        if (review.monthStart == null) return
        insight.resolve(review, generate = review.monthStart == state.lastMonth.monthStart)
    }

    /** `store.month` 或 `store.lastMonth` 变化时 [loadInsight]（:161-162）。在页面的协程里启动（Compose `LaunchedEffect`）。 */
    fun bind(scope: CoroutineScope): Job = store.state
        .map { it.month to it.lastMonth }
        .distinctUntilChanged()
        .onEach { loadInsight() }
        .launchIn(scope)

    /** 结果卡的「较上月同期」（:213-217）：本月按今天的日号比，历史月份按整月比。 */
    fun comparison(detail: MonthDetail, previous: MonthReview): MonthComparison {
        val current = detail.review.daily.map { it.completed }
        val baseline = previous.daily.map { it.completed }
        val day = if (isCurrentMonth()) today().dayOfMonth else detail.review.daily.size
        val delta = current.take(day).sum() - baseline.take(day).sum()
        return MonthComparison(OverviewPeriod.comparison(current, baseline, day), delta)
    }

    /**
     * 分享卡片的数据（:322-333）：全部时间要求主快照没有出错；其他范围要求区间已加载、没有错误。没有时「分享」按钮禁用。
     * [now] 取点击的时刻。
     */
    fun shareData(state: OverviewState = store.state.value, now: LocalDate = today()): StatsShareData? {
        val current = _selection.value
        if (current.scope == OverviewScope.ALL_TIME) {
            if (state.errorMessage != null) return null
            return StatsShareData.allTime(state.history, state.periods, state.monthly, state.allTimeTiming, now)
        }
        if (current.rangeError != null || state.intervalLoading || state.intervalError != null) return null
        val review = state.interval ?: return null
        return StatsShareData.range(
            current.scope, current.start, current.end, review, state.intervalDistribution,
            state.intervalPeriods, state.intervalTiming, state.focusInterval, now,
        )
    }

    /** 当前范围的说法：「11月」「近30天」「2026年」「5月1日–6月2日」（en dash、无空格）「全部时间」（:336-349）。 */
    fun rangePhrase(): String {
        val current = _selection.value
        val today = today()
        return when (current.scope) {
            OverviewScope.SELECTED_MONTH -> monthPhrase(current.selectedMonth, today)
            OverviewScope.LAST_30_DAYS -> tr("近30天")
            OverviewScope.THIS_YEAR -> OverviewDates.labelKey(OverviewPeriod.key(today), "yyyy年")
            OverviewScope.CUSTOM -> {
                val sameYear = current.start.year == today.year && current.end.year == today.year
                val format = if (sameYear) "M月d日" else "yyyy年M月d日"
                OverviewDates.labelKey(OverviewPeriod.key(current.start), format) + "–" +
                    OverviewDates.labelKey(OverviewPeriod.key(current.end), format)
            }
            OverviewScope.ALL_TIME -> tr("全部时间")
        }
    }

    /** 任务统计区间的说明行「2026-12-01 — 2026-12-31 · 指标较前一个等长周期」（:296，em dash，ISO 日期）。 */
    fun intervalCaption(): String {
        val current = _selection.value
        return tr("%@ — %@ · 指标较前一个等长周期", OverviewPeriod.key(current.start), OverviewPeriod.key(current.end))
    }

    /** 所选月份每天的专注秒数（总览日历的悬停；复盘分区传空，A44 = a 照搬）。 */
    fun monthFocus(state: OverviewState = store.state.value): Map<String, Long> = state.focusMonth?.dailyMap.orEmpty()

    companion object {
        /** Core `MAX_RANGE_DAYS`；Mac 判断 `0 <= days < 3660`（days 为终点减起点）。 */
        const val MAX_RANGE_DAYS = 3660L

        /** 「11月」；不是今年时「2026年11月」（:352-356）。 */
        fun monthPhrase(month: LocalDate, today: LocalDate): String =
            OverviewDates.labelKey(OverviewPeriod.key(month), if (month.year == today.year) "M月" else "yyyy年M月")
    }
}
