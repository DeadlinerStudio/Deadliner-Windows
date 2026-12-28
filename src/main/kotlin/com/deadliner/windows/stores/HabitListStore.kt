package com.deadliner.windows.stores

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.db.DeadlinerDatabase
import com.deadliner.viewmodel.habit.HabitListUiState
import com.deadliner.viewmodel.habit.HabitListViewModel
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.TextQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

/**
 * 习惯列表某一时刻的界面快照（Mac `HabitListStore` 的只读属性，HabitListStore.swift:11-17）。
 * 由 Core `HabitListUiState` 换算而来，`selectedDate` 为 `yyyy-MM-dd`，第一次读取完成前为空字符串。
 */
data class HabitListState(
    val selectedDate: String = "",
    val dailyHabits: List<HabitItem> = emptyList(),
    val periodGoals: List<HabitItem> = emptyList(),
    val upcomingReviews: List<HabitItem> = emptyList(),
    val week: List<HabitDay> = emptyList(),
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
) {
    /** 所选日期的完成度（HabitListStore.swift:95）。 */
    val selectedDay: HabitDay? get() = week.firstOrNull { it.date == selectedDate }

    companion object {
        /** HabitListStore.swift:104-112。 */
        fun from(state: HabitListUiState): HabitListState = HabitListState(
            selectedDate = state.selectedDate,
            dailyHabits = state.dailyHabits.map(HabitItem::from),
            periodGoals = state.periodGoals.map(HabitItem::from),
            upcomingReviews = state.upcomingReviews.map(HabitItem::from),
            week = state.weekOverview.map(HabitDay::from),
            isLoading = state.isLoading,
            errorMessage = state.error,
        )
    }
}

/**
 * 习惯页的订阅层（Mac `Stores/HabitListStore.swift`；Core appleMain 的 `IosHabitListStateBridge`）。
 *
 * 分组、当日状态、一周概览都由 Core `HabitListViewModel` 计算；打卡调用 Core 的主操作（勾选型打卡 / 计量型累加，
 * 完成后再点清零），Windows 端不自行判断。
 *
 * - 线程：VM 跑在 [CoreDispatchers.db] 上；所有会读写 VM 状态的调用（读取、切换日期、打卡）都排进这条串行线程，
 *   不在 EDT 上直接调同步方法（Mac 的 bridge 在主线程上调 `selectDate`，这里改为排队，避免与后台读取交错）。
 * - 数据用 [state]（及拆开的 [dailyHabits] 等）这些 `StateFlow` 暴露，Compose 里 `collectAsState()`。
 *   拆开的几个各自比 [state] 晚一跳更新：同一帧要用到其中两个以上（例如 `selectedDate` 与 `dailyHabits`）时读 [state]，
 *   避免短暂地拼出旧日期配新列表；命令后要马上读到一致状态的用 [settle]。
 * - 界面可写状态（搜索词、编辑器、删除确认、出错提示）用 Compose `mutableStateOf`，只在 EDT 上改。
 *
 * 「今天」：Core 的 `initialize()` / 打卡可否 / 不许记未来日期都用系统时钟，不能注入。[today] 只决定本 Store 认定的今天
 * （启动后对齐到哪一天、跨天跟随、[goToToday]），默认 `LocalDate.now()`；测试里注入的日期与系统日期不同时，
 * 启动后会切到注入的那天，但打卡可否仍以系统今天为准。
 */
class HabitListStore(
    private val database: DeadlinerDatabase,
    private val dispatcher: CoroutineDispatcher = CoreDispatchers.db,
    private val today: () -> LocalDate = LocalDate::now,
    private val didChange: () -> Unit = {},
) : AutoCloseable {
    /** 正在打开的习惯编辑器（新建或编辑；Mac `EditorRequest`）。[onSaved] 供灵感「整理成习惯」保存后标记已整理。 */
    data class EditorRequest(
        val draft: HabitDraft,
        val id: UUID = UUID.randomUUID(),
        val onSaved: (suspend (uid: String) -> Unit)? = null,
    )

    private val worker = CoroutineScope(dispatcher + SupervisorJob())

    /** Mac 传的也是 nil（HabitListStore.swift:43）：习惯提醒的排程由通知模块自己处理。 */
    private val viewModel = HabitListViewModel(database.habits, worker, null)

    /** Core 的原始状态。 */
    val uiState: StateFlow<HabitListUiState> = viewModel.uiState

    /** 界面快照；其余几个 `StateFlow` 都从它拆出。 */
    val state: StateFlow<HabitListState> =
        uiState.map(HabitListState::from).stateIn(worker, SharingStarted.Eagerly, HabitListState.from(uiState.value))

    /** 所选日期按日打卡、且当天要打卡的习惯（Core `dailyHabits`）。 */
    val dailyHabits: StateFlow<List<HabitItem>> = derive { it.dailyHabits }

    /** 按周 / 月 / 累计计数的目标（含当天不需要打卡的；Core `periodGoals`）。 */
    val periodGoals: StateFlow<List<HabitItem>> = derive { it.periodGoals }

    /** 记忆曲线中还没到复习日的（Core `upcomingReviews`）。 */
    val upcomingReviews: StateFlow<List<HabitItem>> = derive { it.upcomingReviews }

    /** 所选日期那一周（周一开始）的 7 天概览。 */
    val week: StateFlow<List<HabitDay>> = derive { it.week }

    /** 正在查看的日期（`yyyy-MM-dd`）；第一次读取前为空字符串。 */
    val selectedDate: StateFlow<String> = derive { it.selectedDate }

    /** 读取中（第一次读取前为 true；之后 Core 的 `loadNow` 不会再置 true）。 */
    val isLoading: StateFlow<Boolean> = derive { it.isLoading }

    /** Core 读取 / 打卡失败的描述；界面显示「读取习惯失败」。 */
    val errorMessage: StateFlow<String?> = derive { it.errorMessage }

    var searchText by mutableStateOf("")
    var editor by mutableStateOf<EditorRequest?>(null)

    /** 等待确认删除的习惯与操作失败的提示（习惯页与「今天」页共用，Mac `HabitSheets`）。 */
    var pendingDelete by mutableStateOf<HabitItem?>(null)
    var actionError by mutableStateOf<String?>(null)

    @Volatile
    private var started = false

    /** 上一次认定的「今天」：跨天后如果还停在旧的今天，就跟到新的今天（HabitListStore.swift:37-38）。只在 EDT 上改。 */
    private var followedToday: String = HabitDates.string(today())

    private fun <T> derive(pick: (HabitListState) -> T): StateFlow<T> =
        state.map(pick).stateIn(worker, SharingStarted.Eagerly, pick(state.value))

    /**
     * 开始订阅并第一次读取（HabitListStore.swift:45-52）；已开始时等同 [refresh]。
     * Core 的 `initialize()` 选中系统今天；[today] 与之不同（测试注入、恰逢午夜）时随后对齐到 [today]。
     */
    fun start() {
        if (started) return refresh()
        started = true
        viewModel.initialize()
        val target = HabitDates.string(today())
        worker.launch {
            val current = viewModel.uiState.value
            if (current.error == null && current.selectedDate.isNotEmpty() && current.selectedDate != target) viewModel.selectDate(target)
        }
    }

    /** 别处写入（命令、同步、CLI）之后重新读取，保留所选日期（`IosHabitListStateBridge.refresh` → `loadNow`）。开始前不处理。 */
    fun refresh() {
        if (!started) return
        worker.launch { viewModel.loadNow() }
    }

    /** 切换查看的日期（`yyyy-MM-dd`；HabitListStore.swift:61）。格式不对时 Core 设置 `error = "Invalid habit date: …"`。 */
    fun select(date: String) {
        if (!started) return
        worker.launch { viewModel.selectDate(date) }
    }

    /**
     * 跨天处理（HabitListStore.swift:63-71）：Core 记住的是上次选中的日期，应用一直开着时不会自己换到新的一天。
     * 所以停在旧的「今天」时跟到新的今天；用户特意查看的其他日期不动。
     */
    fun rollOverIfNeeded(now: LocalDate = today()) {
        val todayRaw = HabitDates.string(now)
        if (!started || todayRaw == followedToday) return
        val previous = followedToday
        followedToday = todayRaw
        val selected = viewModel.uiState.value.selectedDate
        if (selected.isEmpty() || selected == previous) select(todayRaw)
    }

    /** 回到今天（HabitListStore.swift:73-76）。 */
    fun goToToday(now: LocalDate = today()) {
        followedToday = HabitDates.string(now)
        select(followedToday)
    }

    /**
     * 今天页出现、跨天、或习惯页改了日期之后：跟回今天（Mac `TodayView.followToday`，`Features/Today/TodayView.swift:237-240`）。
     * 先按跨天规则处理，所选日期仍不是今天时 [goToToday]。
     */
    fun followToday(now: LocalDate = today()) {
        rollOverIfNeeded(now)
        if (viewModel.uiState.value.selectedDate != HabitDates.string(now)) goToToday(now)
    }

    /** 前后翻周，星期几不变（HabitListStore.swift:79-83）。所选日期无法解析时不处理。 */
    fun shiftWeek(weeks: Int) {
        val date = HabitDates.date(viewModel.uiState.value.selectedDate) ?: return
        select(HabitDates.string(date.plusDays(7L * weeks)))
    }

    /**
     * 对所选日期执行 Core 的主操作（HabitListStore.swift:86-90）：不能操作的（未来日期、当天不需要打卡）直接忽略。
     * Core 在 db 线程上打卡并重读；[didChange]（通常是 `refreshAll`）排在它之后。
     */
    fun applyPrimaryAction(habit: HabitItem) {
        if (!habit.canApplyPrimaryAction || !started) return
        viewModel.toggleHabitOnSelectedDate(habit.id)
        didChange()
    }

    /** 搜索词去首尾空白后，保留名称或备注包含它的（不区分大小写；HabitListStore.swift:97-101）。 */
    fun filtered(items: List<HabitItem>): List<HabitItem> = filter(items, searchText)

    /**
     * 打开习惯的编辑器（Mac `HabitsView.swift:211-213`）；习惯已不存在时不打开。
     * 读取出错（数据库异常）时放进 [actionError]，不让异常落到界面协程里（Mac 的 `draft(for:)` 不会抛）。
     */
    suspend fun open(habit: HabitItem, commands: HabitCommands) = report {
        val draft = commands.draft(habit.id) ?: return@report
        editor = EditorRequest(draft)
    }

    /** 归档；失败时把描述放进 [actionError]（Mac `HabitsView.swift:215-217`）。 */
    suspend fun archive(habit: HabitItem, commands: HabitCommands) = report { commands.archive(habit.id) }

    /**
     * 删除确认框的「删除」（Mac `HabitSheets` 里的 `commands.delete(habit.id)`，HabitsView.swift:191）。
     * Mac 的删除不会报错；这里 Core 若抛异常（例如数据库错误）同样放进 [actionError]。
     */
    suspend fun delete(habit: HabitItem, commands: HabitCommands) {
        pendingDelete = null
        report { commands.delete(habit.id) }
    }

    /**
     * 等待此前排进 db 线程的读取、切换、打卡都执行完，且 [state] 与拆开的几个 `StateFlow` 都已更新（测试与需要读到最新状态的调用方用）。
     * db 线程是单线程、先进先出，链条是：本 Store 排的任务（Core 打卡等会再 `launch` 一次）→ [state] 的收集 → 拆开的收集，
     * 每一环都排在队尾，所以排 [SETTLE_HOPS] 次空任务。
     */
    suspend fun settle() {
        repeat(SETTLE_HOPS) { withContext(dispatcher) {} }
    }

    private suspend fun report(body: suspend () -> Unit) {
        try {
            body()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            actionError = e.message ?: e.toString()
        }
    }

    override fun close() {
        worker.cancel()
    }

    companion object {
        /** [settle] 在 db 线程上排空任务的次数：Core 内部 launch、[state]、拆开的 `StateFlow` 各一跳，再加一跳余量。 */
        private const val SETTLE_HOPS = 4

        /** [filtered] 的纯函数版本。 */
        fun filter(items: List<HabitItem>, searchText: String): List<HabitItem> {
            val query = searchText.trimSwift()
            if (query.isEmpty()) return items
            val search = TextQuery(query)
            return items.filter { search.matches(it.name) || search.matches(it.note) }
        }

        /**
         * 侧栏「习惯」角标：今天应打卡、还没完成的习惯数（Mac `Sidebar.pendingHabitCount`，`App/Sidebar.swift:72-79`）。
         * 习惯页选中的是今天时按习惯逐个计算，否则用本周概览里今天的数字；今天不在概览里为 0。
         */
        fun pendingCount(selectedDate: String, daily: List<HabitItem>, week: List<HabitDay>, today: LocalDate): Int {
            val todayRaw = HabitDates.string(today)
            if (selectedDate == todayRaw) return daily.count { it.isDue && !it.isCompleted }
            val day = week.firstOrNull { it.date == todayRaw } ?: return 0
            return maxOf(0, day.total - day.completed)
        }

        fun pendingCount(state: HabitListState, today: LocalDate): Int =
            pendingCount(state.selectedDate, state.dailyHabits, state.week, today)
    }
}
