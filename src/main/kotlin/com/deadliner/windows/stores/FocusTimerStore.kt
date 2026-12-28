package com.deadliner.windows.stores

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.focus.FocusTargetKind
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.focus.FocusTimerSnapshot
import com.deadliner.domain.focus.FocusTimerState
import com.deadliner.domain.focus.FocusTimerWarning
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.FocusAlarmPort
import com.deadliner.viewmodel.focus.FocusTimerUiState
import com.deadliner.viewmodel.focus.FocusTimerViewModel
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 专注计时的界面快照（Mac `FocusTimerStore` 的只读属性，`Stores/FocusTimerStore.swift:62-73`）。
 */
data class FocusTimerSnapshotState(
    /** 正在进行的计时；没有为 null。 */
    val running: FocusTimerStore.Running? = null,
    /** 刚结束的一次专注（计时窗显示结果，直到关闭或开始下一次）。 */
    val result: FocusTimerStore.Result? = null,
    val warning: String? = null,
    val errorMessage: String? = null,
    val isBusy: Boolean = false,
    /** Core 已经读完初始状态（之前的计时已核对）。 */
    val isLoaded: Boolean = false,
    /** 今天已保存的专注秒数（Core `todayDurationSeconds`）。 */
    val todaySeconds: Long = 0,
    // region 04：编辑器中正在查看的任务的专注统计（Mac FocusTimerStore.swift:71-74）
    /** [FocusTimerStore.selectTask] 设的任务。 */
    val selectedTaskId: String? = null,
    /** 这个任务今天的专注秒数（Core `selectedTaskTodayDurationSeconds`；只在 Core 的选中任务与 [selectedTaskId] 相同时更新）。 */
    val selectedTaskTodaySeconds: Long = 0,
    /** 这个任务累计的专注秒数（Core `selectedTaskTotalDurationSeconds`；条件同上）。 */
    val selectedTaskTotalSeconds: Long = 0,
    // endregion 04
)

/**
 * 专注计时（Mac `Stores/FocusTimerStore.swift`；Core appleMain 的 `IosFocusTimerStateBridge`）。
 * 开始、暂停、结束、结束并完成任务、习惯计时与打卡等规则都在 Core `FocusTimerViewModel`，Windows 端不自行判断。
 *
 * 本模块（03）只做「今天」页与菜单栏需要的部分：观察正在进行的计时（[state].running，包括 CLI 开始的——计时存在数据库里，
 * [start] / [reconcile] 时 Core 用 `Reconcile` 读出），每秒刷新显示，暂停 / 继续 / 结束，以及归档、删除习惯时的冲突判断 [isTiming]。
 * 计时窗、开始计时的入口、习惯打卡、专注冲突确认后的处理界面由 04 号模块接入（命令已在这里）。
 *
 * 线程：VM 跑在 [CoreDispatchers.db] 上，所有 VM 调用都排进这条线程（包括每秒的 `tick()`；Mac 在主线程调）。
 * [state] 在 db 线程上更新，界面 `collectAsState()`；[didRecord]（结束一次专注后刷新列表与统计）切到 [uiDispatcher] 调用。
 */
class FocusTimerStore(
    database: DeadlinerDatabase,
    alarm: FocusAlarmPort = FocusAlarmPort.NONE,
    private val dispatcher: CoroutineDispatcher = CoreDispatchers.db,
    private val uiDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val didRecord: () -> Unit = {},
) : AutoCloseable {
    /** 正在进行的计时（FocusTimerStore.swift:14-39）。 */
    data class Running(
        val sessionId: String,
        /** 习惯计时为习惯 uid，否则为任务 uid。 */
        val targetId: String,
        val isHabit: Boolean,
        val title: String,
        val isCountdown: Boolean,
        /** 正在走（不是暂停）。 */
        val isRunning: Boolean,
        val elapsedSeconds: Long,
        val remainingSeconds: Long?,
        val plannedSeconds: Long?,
        val canPause: Boolean,
        val canResume: Boolean,
        val canFinish: Boolean,
        val canFinishAndComplete: Boolean,
        val canFinishAndRecord: Boolean = false,
        val habit: HabitContext? = null,
    ) {
        /** 倒计时显示剩余时间，正计时显示已用时间。 */
        val displaySeconds: Long get() = remainingSeconds ?: elapsedSeconds

        /** 倒计时已过去的比例；正计时为 null。 */
        val progress: Double?
            get() {
                val planned = plannedSeconds ?: return null
                if (planned <= 0) return null
                return minOf(1.0, elapsedSeconds.toDouble() / planned)
            }
    }

    /** 习惯计时结束时打卡用的信息（FocusTimerStore.swift:42-50）。 */
    data class HabitContext(
        val name: String,
        val isQuantity: Boolean,
        val unit: String?,
        val completed: Int,
        val target: Int,
        val canRecord: Boolean,
        val updatedAt: String,
    )

    /** 刚结束的一次专注（FocusTimerStore.swift:53-61）。 */
    data class Result(
        val sessionId: String,
        val title: String,
        val seconds: Long,
        val isHabit: Boolean,
        val recordedHabit: Boolean,
        val canCompleteTask: Boolean,
        val taskCompleted: Boolean,
    )

    private val worker = CoroutineScope(dispatcher + SupervisorJob())
    private val ui = CoroutineScope(uiDispatcher + SupervisorJob())
    private val closed = AtomicBoolean()
    private val viewModel = FocusTimerViewModel(database.createFocusTimerService(alarm), database.focusSessions, database.tasks, worker)

    private val _state = MutableStateFlow(FocusTimerSnapshotState())

    /** 界面快照。 */
    val state: StateFlow<FocusTimerSnapshotState> = _state.asStateFlow()

    /** Core 的原始状态（04 号模块的计时窗、编辑器里的任务专注统计用）。 */
    val uiState: StateFlow<FocusTimerUiState> = viewModel.uiState

    // 以下只在 db 线程上读写。
    private var started = false
    private var ticker: Job? = null

    /** 上一次看到的「刚结束的专注」；启动时已有的那条不再显示结果。外层 null = 还没收到第一次读完的状态。 */
    private var seenCompletedSession: Seen? = null

    /** 发出命令后，下一次不忙的状态里的 outcome 才是这次命令的结果。 */
    private var awaitingOutcome = false

    private data class Seen(val sessionUid: String?, val taskState: TaskState?)

    /** 开始订阅并核对之前的计时（FocusTimerStore.swift:92-99）。重复调用不处理。 */
    fun start() {
        if (closed.get()) return
        worker.launch {
            if (started) return@launch
            started = true
            worker.launch { viewModel.uiState.collect(::apply) }
            viewModel.initialize()
        }
    }

    /** 应用回到前台或数据同步后：重新核对计时（倒计时可能已经结束、CLI 可能开始或结束了计时；FocusTimerStore.swift:101-102）。 */
    fun reconcile() {
        if (closed.get()) return
        worker.launch { if (started) viewModel.initialize() }
    }

    // MARK: - 命令（忙碌时的重复命令由 Core 忽略，这里不拦截；FocusTimerStore.swift:183-190）

    /** 开始专注任务；[minutes] 为 null 时正计时（FocusTimerStore.swift:117-122）。 */
    fun startTask(taskId: String, minutes: Int?) = command {
        if (minutes != null) it.start(taskId, FocusTimerMode.COUNTDOWN, minutes * 60L) else it.start(taskId, FocusTimerMode.STOPWATCH, null)
    }

    /** 开始专注习惯（FocusTimerStore.swift:124-129）。 */
    fun startHabit(habitId: String, minutes: Int?) = command {
        if (minutes != null) it.startHabit(habitId, FocusTimerMode.COUNTDOWN, minutes * 60L) else it.startHabit(habitId, FocusTimerMode.STOPWATCH, null)
    }

    fun pause() = command { it.pause() }
    fun resume() = command { it.resume() }
    fun finish() = command { it.finish() }
    fun finishAndCompleteTask() = command { it.finishAndCompleteTask() }
    fun discard() = command { it.discard() }

    // region 04：结束并打卡、完成已保存的任务、按设置开始、任务统计（Mac FocusTimerStore.swift:138-162）

    /**
     * 「开始专注」（Mac `FocusStartSection` 的按钮，FocusTimerViews.swift:46-47）：习惯走 [startHabit]，任务走 [startTask]；
     * [minutes] 为 null 时正计时（一般传 `FocusSettings.plannedMinutes(settings)`）。打开计时窗由调用方做（`AppModel.startFocus`）。
     */
    fun startFocus(targetId: String, isHabit: Boolean, minutes: Int?) {
        if (isHabit) startHabit(targetId, minutes) else startTask(targetId, minutes)
    }

    /**
     * 结束习惯计时并打卡（FocusTimerStore.swift:138-145）：计量习惯传数量，打卡型传 null。带上开始时读到的 `updatedAt`，
     * 计时期间习惯被改过时 Core 拒绝（「当前状态下不能执行这个操作」；计时中 `tick()` 不刷新打卡信息，Core 行为）。
     * 不是习惯计时时不处理。调用方线程不限（读快照，命令排进 db 线程）。
     */
    fun finishAndRecordHabit(amount: Int?) {
        val running = _state.value.running ?: return
        val habit = running.habit ?: return
        command { it.finishAndRecordHabit(running.sessionId, amount, habit.updatedAt) }
    }

    /**
     * 结果页的「完成任务」：把刚保存的专注对应的任务标记为完成（FocusTimerStore.swift:147-151）。没有结果时不处理。
     * 与 Mac 相同，命令先清掉结果：成功后 Core 发布任务状态 COMPLETED，[apply] 重建结果（「任务已完成」）；
     * 失败（例如任务已在别处删除）时结果不会重建。
     */
    fun completeSavedTask() {
        val result = _state.value.result ?: return
        command { it.completeSavedTask(result.sessionId) }
    }

    /**
     * 编辑器打开某个任务时读取它的专注统计（FocusTimerStore.swift:158-162；Core `selectTask` 同步读库，所以排进 db 线程）。
     * 照搬 Mac（gaps §1 #10）：Core 忙时忽略这次选择（FocusTimerViewModel `selectTask` 开头的忙碌判断），统计仍是上一个任务的；
     * 下一次 Core 发布状态时，只有它选中的正是 [FocusTimerSnapshotState.selectedTaskId] 才更新数字。[taskId] 为 null 时清除选择。
     */
    fun selectTask(taskId: String?) {
        if (closed.get()) return
        _state.update { it.copy(selectedTaskId = taskId) }
        worker.launch {
            if (!started) return@launch
            viewModel.selectTask(taskId)
            // Core 的选中本来就是它时（例如启动时 Core 自己选了刚结束的那条专注的任务）状态不变、不会再发布，这里直接对一次。
            syncSelectedTask(viewModel.uiState.value)
        }
    }

    /** 选中任务的统计只在 Core 选中的就是 [FocusTimerSnapshotState.selectedTaskId] 时更新；比较放在 update 里（selectedTaskId 由 EDT 写）。db 线程。 */
    private fun syncSelectedTask(state: FocusTimerUiState) {
        _state.update {
            if (state.selectedTaskUid != it.selectedTaskId) it
            else it.copy(selectedTaskTodaySeconds = state.selectedTaskTodayDurationSeconds, selectedTaskTotalSeconds = state.selectedTaskTotalDurationSeconds)
        }
    }

    // endregion 04

    /** 关闭结果（FocusTimerStore.swift:154-157）。 */
    fun dismissResult() {
        _state.update { it.copy(result = null, errorMessage = null) }
    }

    /**
     * 任务正在计时、又要完成 / 放弃 / 归档 / 删除时：先结束并保存这次专注，再执行操作（Core 在同一事务里完成；
     * FocusTimerStore.swift:166-175）。返回失败说明，成功或不在计时为 null。
     */
    suspend fun resolveTaskChange(
        taskId: String, action: TaskAction?, delete: Boolean, prompt: TimerConflict? = null, onDeleted: () -> Unit = {},
    ): String? {
        val outcome = withContext(dispatcher) {
            // 确认弹窗属于调用方的协程，取消 worker 不会取消已排队的冲突处理。
            if (closed.get()) return@withContext null
            val running = _state.value.running
            if (running == null || running.targetId != taskId || running.isHabit) return@withContext null
            val creation = prompt?.creation
            val state = when {
                delete && creation != null -> creation.confirm {
                    if (closed.get() || creation.isHabit || creation.uid != taskId || prompt.sessionId != running.sessionId) creation.stale()
                    viewModel.resolveTaskDeletionNow(taskId, running.sessionId)
                }
                delete -> viewModel.resolveTaskDeletionNow(taskId, running.sessionId)
                action != null -> viewModel.resolveTaskActionNow(taskId, action, running.sessionId)
                else -> null
            }
            state?.lastOutcome ?: FocusTimerOutcome.INVALID_STATE
        } ?: return null
        withContext(uiDispatcher) {
            if (closed.get()) return@withContext
            if (delete && outcome == FocusTimerOutcome.APPLIED) onDeleted()
            didRecord()
        }
        return message(outcome)
    }

    /** 习惯正在计时、又要归档或删除时：先结束这次专注，再执行操作（FocusTimerStore.swift:178-187）。 */
    suspend fun resolveHabitChange(
        habitId: String, delete: Boolean, prompt: TimerConflict? = null, onDeleted: () -> Unit = {},
    ): String? {
        val outcome = withContext(dispatcher) {
            if (closed.get()) return@withContext null
            val running = _state.value.running
            if (running == null || running.targetId != habitId || !running.isHabit) return@withContext null
            val creation = prompt?.creation
            val result = if (delete && creation != null) creation.confirm {
                if (closed.get() || !creation.isHabit || creation.uid != habitId || prompt.sessionId != running.sessionId) creation.stale()
                viewModel.resolveHabitChangeNow(habitId, true, running.sessionId)
            } else viewModel.resolveHabitChangeNow(habitId, delete, running.sessionId)
            result.lastOutcome ?: FocusTimerOutcome.INVALID_STATE
        } ?: return null
        withContext(uiDispatcher) {
            if (closed.get()) return@withContext
            if (delete && outcome == FocusTimerOutcome.APPLIED) onDeleted()
            didRecord()
        }
        return message(outcome)
    }

    /** 这个习惯是否正在计时（Core 不允许直接归档或删除正在计时的习惯；FocusTimerStore.swift:190）。任何线程可调。 */
    fun isTiming(habitId: String): Boolean = _state.value.running?.let { it.isHabit && it.targetId == habitId } ?: false

    /**
     * 等待此前排进 db 线程的命令与刷新执行完，且 [state] 已更新（测试用）。链条：本 Store 排的命令 → Core VM 再 `launch` 一次 →
     * `uiState` 的收集（[apply]），每一环都排在单线程队尾，所以排 [SETTLE_HOPS] 次空任务。
     */
    suspend fun settle() {
        repeat(SETTLE_HOPS) { withContext(dispatcher) {} }
    }

    private fun command(body: (FocusTimerViewModel) -> Unit) {
        if (closed.get()) return
        worker.launch {
            if (!started) return@launch
            _state.update { it.copy(errorMessage = null, result = null) }
            awaitingOutcome = true
            body(viewModel)
        }
    }

    // MARK: - 状态（db 线程）

    /** FocusTimerStore.swift:202-219。 */
    private fun apply(state: FocusTimerUiState) {
        val running = state.timer?.let(::running)
        // 只有新的错误才覆盖；没有新错误时在 update 里保留当时的值（EDT 上的 [dismissResult] 可能刚清掉，不能写回旧值）。
        var newError: String? = state.error?.takeIf { it.isNotEmpty() }
        if (awaitingOutcome && !state.isBusy && !state.isLoading) {
            awaitingOutcome = false
            state.lastOutcome?.let(::message)?.let { newError = it }
        }
        val result = applyCompleted(state)
        _state.update {
            it.copy(
                running = running,
                result = result ?: it.result,
                warning = (state.timer?.warning ?: state.warning)?.let(::warningText),
                errorMessage = newError ?: it.errorMessage,
                isBusy = state.isBusy,
                isLoaded = it.isLoaded || !state.isLoading,
                todaySeconds = state.todayDurationSeconds,
            )
        }
        // region 04：编辑器里所选任务的统计（FocusTimerStore.swift:206-209）
        syncSelectedTask(state)
        // endregion 04
        updateTicker(running)
    }

    /** 新结束的专注：返回要显示的结果，并让列表、专注记录和统计刷新（FocusTimerStore.swift:222-245）。 */
    private fun applyCompleted(state: FocusTimerUiState): Result? {
        val session = state.lastCompletedSession
        val current = Seen(session?.uid, state.lastCompletedTaskState)
        val seen = seenCompletedSession
        if (seen == null) {
            // 第一次收到读完的状态：记下已有的，不当作新结果。
            if (!state.isLoading) seenCompletedSession = current
            return null
        }
        if (current == seen) return null
        seenCompletedSession = current
        ui.launch { didRecord() }
        if (session == null) return null
        return Result(
            sessionId = session.uid,
            title = session.targetTitleSnapshot,
            seconds = session.durationSeconds,
            isHabit = session.boundTarget.kind == FocusTargetKind.HABIT,
            recordedHabit = session.habitRecordedAmount != null || session.habitOccurredOn != null,
            canCompleteTask = state.canCompleteLastTask,
            taskCompleted = state.lastCompletedTaskState == TaskState.COMPLETED,
        )
    }

    /**
     * 计时进行中每秒让 Core 重新计算显示时间（不写数据库）；倒计时到点由 Core 自动结束（FocusTimerStore.swift:248-260）。
     * 节拍见 [tickEvery]。
     */
    private fun updateTicker(running: Running?) {
        if (running?.isRunning == true) {
            if (ticker != null) return
            ticker = worker.launch { tickEvery(TICK_MILLIS) { viewModel.tick() } }
        } else {
            ticker?.cancel()
            ticker = null
        }
    }

    /**
     * 退出前调用（FocusTimerStore.swift:105-113）：最多等半秒让已经排队的和正在执行的命令完成，再停止。
     * 在 EDT 上阻塞最多半秒，与 Mac 在主线程上转 RunLoop 等待相同。
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runBlocking {
            withTimeoutOrNull(CLOSE_WAIT_MILLIS) {
                // 还排在 db 线程上的命令先交给 Core，它才会置 isBusy（Mac 在主线程上同步置）。用 join 而不是 withContext：
                // 后者要等 db 线程真的轮到它才返回，超时不起作用。
                worker.launch {}.join()
                while (_state.value.isBusy || viewModel.uiState.value.isBusy) delay(20)
            }
        }
        ui.cancel()
        worker.cancel()
    }

    companion object {
        const val TICK_MILLIS = 1_000L

        /**
         * 每 [periodMillis] 执行一次 [tick]，直到协程取消。节拍固定在起点的整数倍上，同 Mac 的重复 `Timer`：
         * 一次执行得晚（[tick] 本身、排在 db 线程上的其他读写）不会推迟后面的，误差不累积，显示的秒数不会因此跳过一秒；
         * 错过的节拍合并成一次，不补。[nanoTime] 与 [wait] 只为测试替换。
         */
        internal suspend fun tickEvery(
            periodMillis: Long,
            nanoTime: () -> Long = System::nanoTime,
            wait: suspend (millis: Long) -> Unit = { delay(it) },
            tick: () -> Unit,
        ) {
            val period = periodMillis * NANOS_PER_MILLI
            val start = nanoTime()
            while (currentCoroutineContext().isActive) {
                val untilNext = period - (nanoTime() - start) % period
                // 进位到整毫秒：不早于节拍醒来，否则同一拍会执行两次。
                wait((untilNext + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI)
                tick()
            }
        }

        private const val NANOS_PER_MILLI = 1_000_000L

        /** [settle] 在 db 线程上排空任务的次数：命令、Core 内部 launch、`uiState` 收集各一跳，再加一跳余量。 */
        private const val SETTLE_HOPS = 4
        const val CLOSE_WAIT_MILLIS = 500L

        /** FocusTimerStore.swift:262-285。 */
        fun running(s: FocusTimerSnapshot): Running {
            val habit = s.habitRecordContext?.let {
                HabitContext(
                    name = it.name,
                    isQuantity = it.trackingMode == HabitTrackingMode.QUANTITY,
                    unit = it.unit,
                    completed = it.completedCount,
                    target = it.targetCount,
                    canRecord = it.canRecord,
                    updatedAt = it.habitUpdatedAt,
                )
            }
            return Running(
                sessionId = s.sessionUid,
                targetId = s.target?.uid ?: s.taskUid,
                isHabit = s.target?.kind == FocusTargetKind.HABIT,
                title = s.taskTitle,
                isCountdown = s.mode == FocusTimerMode.COUNTDOWN,
                isRunning = s.state == FocusTimerState.RUNNING,
                elapsedSeconds = s.elapsedSeconds,
                remainingSeconds = s.remainingSeconds,
                plannedSeconds = s.plannedDurationSeconds,
                canPause = s.canPause,
                canResume = s.canResume,
                canFinish = s.canFinish,
                canFinishAndComplete = s.canFinishAndComplete,
                canFinishAndRecord = s.canFinishAndRecord,
                habit = habit,
            )
        }

        /** 命令结果的提示；成功或无变化为 null（FocusTimerStore.swift:289-306）。 */
        fun message(outcome: FocusTimerOutcome): String? = when (outcome) {
            FocusTimerOutcome.APPLIED, FocusTimerOutcome.NO_OP -> null
            FocusTimerOutcome.TASK_REQUIRED -> tr("请选择要专注的任务")
            FocusTimerOutcome.TASK_NOT_FOUND -> tr("任务不存在，可能已在其他设备上删除")
            FocusTimerOutcome.TASK_NOT_ACTIVE -> tr("只有进行中的任务可以开始专注")
            FocusTimerOutcome.TIMER_ALREADY_ACTIVE -> tr("已经有一个正在进行的专注，请先结束它")
            FocusTimerOutcome.TIMER_NOT_FOUND -> tr("这次专注已经结束")
            FocusTimerOutcome.TIMER_REQUIRES_RESOLUTION -> tr("请先结束正在进行的专注")
            FocusTimerOutcome.INVALID_DURATION -> tr("专注时长无效")
            FocusTimerOutcome.CLOCK_ANOMALY -> tr("系统时间发生了变化，请检查时间设置后重试")
            FocusTimerOutcome.HABIT_NOT_FOUND -> tr("习惯不存在，可能已在其他设备上删除")
            FocusTimerOutcome.HABIT_NOT_ACTIVE -> tr("只有进行中的习惯可以开始专注")
            FocusTimerOutcome.HABIT_NOT_DUE -> tr("这个习惯今天不需要打卡")
            FocusTimerOutcome.HABIT_INVALID_AMOUNT -> tr("打卡数量无效")
            else -> tr("当前状态下不能执行这个操作")
        }

        /** 计时警告的文字（FocusTimerStore.swift:308-316）。 */
        fun warningText(warning: FocusTimerWarning): String = when (warning) {
            FocusTimerWarning.CLOCK_ANOMALY -> tr("系统时间发生了变化，计时可能不准确")
            FocusTimerWarning.LONG_RUNNING -> tr("已经专注很久了，记得结束计时")
            FocusTimerWarning.EXCESSIVE_DURATION -> tr("这次计时过长，是否忘记结束了？")
            FocusTimerWarning.ALARM_UNAVAILABLE -> tr("无法安排倒计时结束提醒，请在设置中开启通知")
            // Mac 的 default 分支「计时状态异常」：Kotlin 枚举已穷尽，Core 新增警告时这里会编译失败，再补文案。
        }

        /** `1:05:09` / `25:00`；负数按 0，固定 ASCII 数字（FocusTimerStore.swift:319-323，Swift `String(format:)` 不按地区换数字）。 */
        fun clock(seconds: Long): String {
            val s = maxOf(0L, seconds)
            val h = s / 3600
            val m = s % 3600 / 60
            val sec = s % 60
            return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%02d:%02d", m, sec)
        }
    }
}
