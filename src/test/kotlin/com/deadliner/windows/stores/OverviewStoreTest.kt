package com.deadliner.windows.stores

import com.deadliner.domain.statistics.FocusOverviewStatistics
import com.deadliner.domain.statistics.FocusStatisticsQuery
import com.deadliner.domain.statistics.FocusStatisticsRepository
import com.deadliner.domain.statistics.FocusStatisticsSnapshot
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 概览数据来自 Core（Mac `Tests/CoreTests/OverviewTests.swift` 的 store 部分：:29-163、:264-286），以及工作台的范围、翻月、
 * 洞察触发与分享数据（`OverviewWorkbench.swift`）。数据库是临时目录里的新库，时区 GMT+01:00（Gradle 测试参数）。
 */
class OverviewStoreTest {
    @get:Rule
    val formats = PinnedSystemFormats()

    private lateinit var core: DesktopCoreContainer
    private lateinit var commands: TaskCommands
    private val closeables = mutableListOf<AutoCloseable>()
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
        commands = TaskCommands(core.database) {}
    }

    @AfterTest
    fun tearDown() {
        closeables.asReversed().forEach { it.close() }
        core.close()
        Strings.language = previousLanguage
    }

    private fun <T : AutoCloseable> T.closing(): T = also { closeables += it }

    private fun store(clock: () -> Instant = Instant::now) = OverviewStore(core.database, clock = clock).closing()

    private fun add(title: String, dueInSeconds: Long?, startInSeconds: Long? = null, complete: Boolean = false): String = runBlocking {
        val now = Instant.now()
        val id = commands.save(TaskDraft(title = title, startAt = startInSeconds?.let { now.plusSeconds(it) }, dueAt = dueInSeconds?.let { now.plusSeconds(it) }))
        if (complete) commands.toggleComplete(id)
        id
    }

    private fun OverviewStore.settled(): OverviewState = runBlocking { settle(); state.value }

    private val today: LocalDate get() = LocalDate.now()
    private val todayKey: String get() = OverviewPeriod.key(today)
    private val monthKey: String get() = OverviewPeriod.key(OverviewPeriod.month(today))

    @Test
    fun lastThirtyFocusDaysSpanMarchThirdThroughAprilFirstEvenAfterTheClockChange() {
        val zone = ZoneId.of("Europe/Berlin")
        val clock = LocalDateTime.of(2026, 4, 1, 0, 15).atZone(zone).toInstant()
        val queries = ConcurrentLinkedQueue<FocusStatisticsQuery>()
        val repository = object : FocusStatisticsRepository by core.database.focusStatistics {
            override fun snapshot(query: FocusStatisticsQuery): FocusStatisticsSnapshot {
                queries += query
                return core.database.focusStatistics.snapshot(query)
            }
        }
        val store = OverviewStore(core.database, clock = { clock }, zone = { zone }, focusStatistics = repository).closing()
        store.refresh()
        assertNotNull(store.settled().focusLast30)
        val range = com.deadliner.domain.statistics.FocusStatisticsDateRange("2026-03-03", "2026-04-02")
        assertTrue(FocusStatisticsQuery(range, null, null, null, null) in queries)
    }

    @Test
    fun overviewCountsComeFromCore() {
        add("示例已完成", 4 * 3600L, complete = true)
        add("示例待办", 2 * 86400L)
        add("示例逾期", -30 * 3600L)
        val store = store()
        store.refresh()
        var state = store.settled()
        assertNull(state.errorMessage)
        assertFalse(state.isLoading)
        assertEquals(1, state.today.completed)
        assertEquals(1, state.history.completed)
        assertEquals(3, state.history.total)
        assertEquals(1, state.history.overdue)
        assertEquals(1, state.history.onTime)
        assertEquals(1, state.periods.sumOf { it.count })
        assertTrue(state.contribution.isNotEmpty())
        assertEquals(1, state.contribution.sumOf { it.completed })

        store.loadMonth(monthKey)
        store.loadInterval(OverviewPeriod.key(today.minusDays(29)), OverviewPeriod.key(today.plusDays(1)))
        state = store.settled()
        assertEquals(monthKey, state.month?.review?.monthStart)
        assertFalse(state.monthLoading)
        assertTrue(assertNotNull(state.interval).daily.isNotEmpty())
        assertFalse(state.intervalLoading)
    }

    @Test
    fun customRangeComesFromCore() {
        add("示例范围内完成", 3600L, complete = true)
        add("示例未来任务", 20 * 86400L)
        val store = store()
        store.loadInterval(OverviewPeriod.key(today.minusDays(10)), OverviewPeriod.key(today.plusDays(31)))
        val state = store.settled()
        val interval = assertNotNull(state.interval)
        assertNull(state.intervalError)
        assertEquals(41, interval.daily.size)
        assertEquals(1, state.intervalDistribution.completed)
        assertEquals(1, state.intervalDistribution.onTime)
        assertEquals(1, state.intervalPeriods.sumOf { it.count })
        assertTrue(interval.daily.any { it.date > todayKey })
        assertEquals(11, interval.daily.count { it.date <= todayKey })
        assertEquals(listOf("示例范围内完成"), interval.completedTitles)
        assertNotNull(state.focusInterval)
    }

    @Test
    fun monthStatusAndRefreshUseExclusiveCoreStates() {
        val id = add("示例刚刚逾期", -1L)
        val store = store()
        store.loadMonth(monthKey)
        var month = assertNotNull(store.settled().month)
        assertEquals(1, month.distribution.overdue)
        assertEquals(0, month.distribution.onTime)
        assertEquals(1, month.distribution.total)

        runBlocking { commands.toggleComplete(id) }
        store.refresh()
        val state = store.settled()
        month = assertNotNull(state.month)
        assertEquals(1, month.distribution.completed)
        assertEquals(0, month.distribution.overdue)
        assertEquals(todayKey, state.annual.last().date)
        assertEquals(1, state.annual.sumOf { it.completed })
    }

    @Test
    fun rangeLatestSelectionWinsAndFailureRecovers() {
        val store = store()
        store.loadInterval(OverviewPeriod.key(today.plusDays(1)), todayKey)
        var state = store.settled()
        assertNotNull(state.intervalError)
        assertNull(state.interval)
        assertNull(state.focusInterval, "起点不早于终点时不读专注")
        assertTrue(state.intervalPeriods.isEmpty())

        store.loadInterval("2020-01-01", "2021-01-01")
        store.loadInterval(todayKey, OverviewPeriod.key(today.plusDays(1)))
        state = store.settled()
        assertNull(state.intervalError)
        assertEquals(listOf(todayKey), state.interval?.daily?.map { it.date })
        runBlocking { delay(150) }
        assertEquals(listOf(todayKey), store.state.value.interval?.daily?.map { it.date })

        store.loadInterval("2020-01-01", "2031-01-01")
        assertEquals("Range must contain 1..3660 days", store.settled().intervalError)
        store.loadInterval("bad", "2021-01-01")
        assertNotNull(store.settled().intervalError)
    }

    @Test
    fun monthLatestSelectionWinsAndFutureMonthFails() {
        val store = store()
        val previous = OverviewPeriod.key(OverviewPeriod.shift(today, -1))
        store.loadMonth(previous)
        store.loadMonth(monthKey)
        var state = store.settled()
        assertEquals(monthKey, state.month?.review?.monthStart)
        assertEquals(previous, state.previousMonth?.monthStart)
        assertNull(state.comparisonError)

        store.loadMonth(OverviewPeriod.key(OverviewPeriod.shift(today, 1)))
        state = store.settled()
        assertNull(state.month)
        assertEquals("Future months are unavailable", state.monthError)
        assertFalse(state.monthLoading)
    }

    @Test
    fun completionTimingFeedsMonthResultAndTrends() {
        add("示例超前完成", 5 * 86400L, startInSeconds = 2 * 86400L, complete = true)
        add("示例提前完成", 3 * 86400L, complete = true)
        val store = store()
        store.refresh()
        store.loadMonth(monthKey)
        val state = store.settled()
        val expected = mapOf(CompletionTiming.AHEAD to 1, CompletionTiming.EARLY to 1)
        assertEquals(expected, state.dayTimings[todayKey])
        assertEquals(expected, state.monthTimings[monthKey])
        assertEquals(expected, state.monthTiming)
        assertEquals(expected, state.allTimeTiming)
        assertEquals(2, state.month?.distribution?.completed)
    }

    @Test
    fun stopDropsLaterRequests() {
        val store = store()
        store.refresh()
        store.settled()
        store.stop()
        store.loadMonth(monthKey)
        store.loadInterval(todayKey, OverviewPeriod.key(today.plusDays(1)))
        store.refresh()
        val state = store.state.value
        assertNull(state.month)
        assertFalse(state.monthLoading)
        assertNull(state.interval)
        assertFalse(state.isLoading)
    }

    // region 工作台（OverviewWorkbench.swift）

    private val fixedNow: Instant = LocalDateTime.of(2026, 12, 8, 21, 30).atZone(ZoneId.of("GMT+01:00")).toInstant()

    private fun workbench(): Triple<OverviewWorkbenchModel, OverviewStore, MonthlyInsightStore> {
        val store = store { fixedNow }
        val insight = MonthlyInsightStore(
            directory = TestDirs.newTempDir("reviews"), configuration = { null }, aiAvailable = { true }, currentMonth = { "2026-12-01" },
        ).closing()
        val settings = SettingsStore(TestDirs.newTempDir("workbench").resolve(SettingsStore.FILE_NAME))
        return Triple(OverviewWorkbenchModel(store, insight, settings, clock = { fixedNow }), store, insight)
    }

    @Test
    fun workbenchRangesFollowTheScope() {
        val (model, store, _) = workbench()
        val d = { m: Int, day: Int -> LocalDate.of(2026, m, day) }
        assertEquals(d(12, 1), model.selection.value.selectedMonth)
        assertFalse(model.canGoToNextMonth())
        assertTrue(model.canGoToPreviousMonth())

        model.loadRange()
        assertEquals(d(12, 1) to d(12, 31), model.selection.value.let { it.start to it.end })
        assertEquals(31, store.settled().interval?.daily?.size)
        assertEquals("12月", model.rangePhrase())
        assertEquals("2026-12-01 — 2026-12-31 · 指标较前一个等长周期", model.intervalCaption())

        model.setScope(OverviewScope.LAST_30_DAYS)
        assertEquals(d(11, 9) to d(12, 8), model.selection.value.let { it.start to it.end })
        assertEquals(30, store.settled().interval?.daily?.size)
        assertEquals("近30天", model.rangePhrase())

        model.setScope(OverviewScope.THIS_YEAR)
        assertEquals(d(1, 1) to d(12, 8), model.selection.value.let { it.start to it.end })
        assertEquals("2026年", model.rangePhrase())

        model.setScope(OverviewScope.CUSTOM)
        model.setDraftStart(d(5, 1))
        model.setDraftEnd(d(6, 2))
        model.applyCustomRange()
        assertEquals("5月1日–6月2日", model.rangePhrase())
        assertEquals(33, store.settled().interval?.daily?.size)

        model.setDraftEnd(d(4, 30))
        model.applyCustomRange()
        assertEquals("请选择 1 至 3660 天的有效日期范围", model.selection.value.rangeError)
        assertNull(model.shareData(store.settled()), "范围无效时不能分享")
        model.setScope(OverviewScope.ALL_TIME)
        assertEquals("请选择 1 至 3660 天的有效日期范围", model.selection.value.rangeError, "A45：全部时间不清除范围错误")
        assertEquals("全部时间", model.rangePhrase())
        assertTrue(assertNotNull(model.shareData(store.settled())).isAllTime)
    }

    @Test
    fun workbenchMonthPagingAndShare() {
        val (model, store, _) = workbench()
        model.changeMonth(-1)
        assertEquals(LocalDate.of(2026, 11, 1), model.selection.value.selectedMonth)
        assertTrue(model.canGoToNextMonth())
        assertFalse(model.isCurrentMonth())
        var state = store.settled()
        assertEquals("2026-11-01", state.month?.review?.monthStart)
        assertEquals(LocalDate.of(2026, 11, 30), model.selection.value.end)
        assertEquals("11月", model.rangePhrase())
        val share = assertNotNull(model.shareData(state))
        assertEquals("2026年11月", share.title)
        assertEquals("生成于 2026年12月8日", share.generated)

        model.goToCurrentMonth()
        state = store.settled()
        assertEquals("2026-12-01", state.month?.review?.monthStart)
        val detail = assertNotNull(state.month)
        val previous = assertNotNull(state.previousMonth)
        assertEquals(MonthComparison("较上月同期持平", 0), model.comparison(detail, previous))

        assertEquals("2025年11月", OverviewWorkbenchModel.monthPhrase(LocalDate.of(2025, 11, 1), LocalDate.of(2026, 12, 8)))

        model.tab = OverviewTab.REVIEW
        model.showTasksForSelectedMonth()
        assertEquals(OverviewTab.TASKS, model.tab)
        assertEquals(OverviewScope.SELECTED_MONTH, model.selection.value.scope)
    }

    @Test
    fun onlyTheLastCompleteMonthGeneratesAutomatically() {
        val (model, store, insight) = workbench()
        model.appear()
        model.changeMonth(-1)
        var state = store.settled()
        assertEquals("2026-11-01", state.lastMonth.monthStart)
        model.loadInsight(state)
        assertEquals("配置 AI 服务后可生成月度洞察", insight.state.value.error, "上月自动生成（未配置时提示配置）")

        model.changeMonth(-1)
        state = store.settled()
        model.loadInsight(state)
        assertTrue(insight.state.value.awaitingRequest, "更早的月份等用户点「生成洞察」")

        model.goToCurrentMonth()
        model.loadInsight(store.settled())
        assertTrue(insight.state.value.monthInProgress)
    }

    // endregion

    // region 审查修复

    /** 手动执行的调度器：排队的任务由测试一个个跑，用来看「被取代的请求」跑完之后有没有发布。 */
    private class ManualDispatcher : CoroutineDispatcher() {
        val queue = ConcurrentLinkedQueue<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.add(block)
        }

        fun run(count: Int) = repeat(count) { requireNotNull(queue.poll()).run() }

        fun drain() {
            while (true) (queue.poll() ?: return).run()
        }
    }

    /** 专注统计的替身：转给真实的库，[fail] 时抛异常（含 `Error`）。 */
    private class FlakyFocus(private val real: FocusStatisticsRepository) : FocusStatisticsRepository {
        @Volatile
        var fail = false

        override fun snapshot(query: FocusStatisticsQuery): FocusStatisticsSnapshot =
            if (fail) throw NotImplementedError("示例：专注区间读取失败") else real.snapshot(query)

        override fun overview(): FocusOverviewStatistics = if (fail) throw IllegalStateException("示例：专注读取失败") else real.overview()

        override fun observeOverview(): Flow<FocusOverviewStatistics> = real.observeOverview()
    }

    /** 连着两次 refresh：第一次的主快照、年度、专注都不发布，只有第二次的结果出现（代次）。 */
    @Test
    fun supersededRefreshDropsItsFocusAndAnnualResults() {
        add("示例已完成", 3600L, complete = true)
        val dispatcher = ManualDispatcher()
        val zone = ZoneId.of("GMT+01:00")
        var now = LocalDateTime.of(2026, 12, 8, 21, 30).atZone(zone).toInstant()
        val store = OverviewStore(core.database, dispatcher, clock = { now }).closing()
        store.refresh()
        val first = dispatcher.queue.size
        assertTrue(first >= 3, "主快照、年度、专注各一个任务")
        store.refresh()
        dispatcher.run(first)
        var state = store.state.value
        assertTrue(state.isLoading, "第一次的主快照不发布")
        assertTrue(state.annualLoading)
        assertTrue(state.annual.isEmpty(), "第一次的年度不发布")
        assertNull(state.focusLast30, "第一次的近 30 天专注不发布")

        now = LocalDateTime.of(2026, 3, 10, 9, 0).atZone(zone).toInstant()
        dispatcher.drain()
        state = store.state.value
        assertFalse(state.isLoading)
        assertFalse(state.annualLoading)
        assertEquals("2026-03-10", state.annual.last().date, "第二次按它执行时的时钟")
        assertEquals(69, state.annual.size)
        assertNotNull(state.focusLast30)
    }

    /** gaps §2.1-11：专注读取失败（含 `Error`）时记日志、保留旧值，主快照和所选月份照常发布，加载标志都会落下。 */
    @Test
    fun focusReadFailureKeepsThePreviousFocus() {
        val focus = FlakyFocus(core.database.focusStatistics)
        val store = OverviewStore(core.database, focusStatistics = focus).closing()
        store.refresh()
        store.loadMonth(monthKey)
        var state = store.settled()
        val trend = state.focus
        val last30 = assertNotNull(state.focusLast30)
        assertNotNull(state.focusMonth)
        assertEquals(0, state.history.completed)

        add("示例已完成", 3600L, complete = true)
        focus.fail = true
        store.refresh()
        state = store.settled()
        assertFalse(state.isLoading)
        assertEquals(1, state.history.completed, "主快照照常发布")
        assertEquals(trend, state.focus, "专注趋势保留旧值")
        assertEquals(last30, state.focusLast30, "近 30 天保留旧值")
        assertFalse(state.monthLoading)
        assertNotNull(state.month)
        assertNull(state.focusMonth, "所选月份的专注读取失败时为空")
        assertFalse(state.annualLoading)
        assertTrue(state.annualFocus.isEmpty())
    }

    private fun workbench(clock: Instant, settings: SettingsStore): OverviewWorkbenchModel {
        val store = store { clock }
        val insight = MonthlyInsightStore(
            directory = TestDirs.newTempDir("reviews"), configuration = { null }, aiAvailable = { true }, currentMonth = { "2026-12-01" },
        ).closing()
        return OverviewWorkbenchModel(store, insight, settings, clock = { clock })
    }

    private fun newSettings() = SettingsStore(TestDirs.newTempDir("workbench").resolve(SettingsStore.FILE_NAME))

    /** Mac 的按钮禁用条件（OverviewWorkbench.swift:173-180）与 Ctrl+←/→ 的生效范围（gaps §2.1-4）。 */
    @Test
    fun monthStepFollowsTheButtonGuardsAndSections() {
        val (model, store, _) = workbench()
        val december = LocalDate.of(2026, 12, 1)
        assertFalse(model.monthStep(1), "本月不能往后翻")
        assertFalse(model.changeMonth(1))
        assertEquals(december, model.selection.value.selectedMonth)
        val untouched = store.settled()
        assertNull(untouched.month, "没有读取未来的月份")
        assertNull(untouched.monthError)
        assertFalse(untouched.monthLoading)

        model.tab = OverviewTab.TRENDS
        assertFalse(model.monthStep(-1), "趋势分析没有月份条")
        model.tab = OverviewTab.TASKS
        model.setScope(OverviewScope.LAST_30_DAYS)
        assertFalse(model.monthStep(-1), "任务统计不在「所选月」时没有月份条")
        assertEquals(december, model.selection.value.selectedMonth)
        model.setScope(OverviewScope.SELECTED_MONTH)
        assertTrue(model.monthStep(-1))
        assertEquals(LocalDate.of(2026, 11, 1), model.selection.value.selectedMonth)
        model.tab = OverviewTab.REVIEW
        assertTrue(model.monthStep(1))
        model.tab = OverviewTab.DASHBOARD
        assertTrue(model.monthStep(-1))
        assertEquals("2026-11-01", store.settled().month?.review?.monthStart)

        val early = workbench(LocalDateTime.of(1900, 2, 15, 12, 0).atZone(ZoneId.of("GMT+01:00")).toInstant(), newSettings())
        assertFalse(early.canGoToPreviousMonth())
        assertFalse(early.monthStep(-1), "1900 年不能往前翻")
        assertFalse(early.monthStep(1))
        assertEquals(LocalDate.of(1900, 2, 1), early.selection.value.selectedMonth)
    }

    /** 分区可观察：结果卡的「任务统计」按钮改了分区，界面跟着变（Mac `@AppStorage`）。 */
    @Test
    fun tabIsObservableAndPersisted() {
        val settings = newSettings()
        OverviewStorage.setTab(settings, OverviewTab.REVIEW)
        val model = workbench(fixedNow, settings)
        assertEquals(OverviewTab.REVIEW, model.tabState.value)
        model.showTasksForSelectedMonth()
        assertEquals(OverviewTab.TASKS, model.tabState.value)
        assertEquals(OverviewTab.TASKS, OverviewStorage.tab(settings))
        model.tab = OverviewTab.TRENDS
        assertEquals(OverviewTab.TRENDS, model.tabState.value)
        assertEquals(OverviewTab.TRENDS, OverviewStorage.tab(settings))
    }

    /** 刷新信号：进入页面时只记下当前值（由 appear 读取），之后变了才刷新。 */
    @Test
    fun refreshTickOnlyActsOnChangesAfterEntry() {
        val (model, store, _) = workbench()
        assertFalse(model.onRefreshTick(3), "进入页面时不刷新")
        assertFalse(model.onRefreshTick(3))
        assertTrue(store.settled().isLoading, "没有发起读取")
        assertTrue(model.onRefreshTick(4))
        assertFalse(store.settled().isLoading)
        assertFalse(model.onRefreshTick(4))
    }

    // endregion
}
