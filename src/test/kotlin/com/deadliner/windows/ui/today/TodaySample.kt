package com.deadliner.windows.ui.today

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.domain.task.TaskState
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.tasks.SampleTasks
import com.deadliner.windows.ui.tasks.WindowSample
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 「今天」页参考图与各切片测试共用的示例数据（Mac `TaskListSnapshotTests.swift:296-437`；tests-shots §2.3）。
 * 示例文字是数据，不走 `tr()`；不含任何真实数据。
 *
 * - `today-*`：时钟 [clock] = `ReferenceShots.fixedClock1`（2027-01-15 09:00 UTC+1，周五），[now] 是它的时刻。
 * - `window-today-*`：导出时刻 2026-12-14 14:53 UTC+1（`ReferenceShots.exportClock`），见 [Window]。
 */
object TodaySample {
    val clock: Clock = ReferenceShots.fixedClock1
    val now: Instant = clock.instant()
    val zone: ZoneId = clock.zone

    /** 标准、完整样式里「今天专注」的秒数（Mac L356：`focusSeconds: 4800` →「1小时20分」）。 */
    const val FOCUS_SECONDS = 4_800L

    /** Mac `testRenderTodayPage` 的 `habit(...)`（L298-304）：h1 带分类 c2，计量型每次 250 ml。 */
    fun habit(
        id: String,
        name: String,
        done: Int,
        target: Int,
        quantity: Boolean = false,
        window: HabitGoalWindow = HabitGoalWindow.SCHEDULED_DAY,
    ) = HabitItem(
        id = id, name = name, note = "", colorHex = null, categoryId = if (id == "h1") "c2" else null,
        doneCount = done, targetCount = target, isCompleted = done >= target, canApplyPrimaryAction = true,
        actionKind = if (quantity) HabitPrimaryActionKind.ADD_QUANTITY else HabitPrimaryActionKind.CHECK_OFF,
        actionAmount = if (quantity) 250 else 1, unit = if (quantity) "ml" else null, goalWindow = window,
        scheduleKind = HabitScheduleKind.WEEKLY_DAYS, weekdaysMask = null, isDue = true, dueReason = "DUE",
        hintKind = null, daysUntil = null,
    )

    /** `today-1300-*` / `today-720-*` 的习惯（L305-309）：已完成 1/1、500/2000 ml、0/1，周期目标本周 1/3。 */
    val pageHabits = TodayPlan.Habits(
        daily = listOf(
            habit("h1", "示例习惯 A", 1, 1),
            habit("h2", "示例习惯 B", 500, 2000, quantity = true),
            habit("h3", "示例习惯 C", 0, 1),
        ),
        period = listOf(habit("h4", "示例周期目标", 1, 3, window = HabitGoalWindow.WEEK)),
    )

    /** 样式图、长页、任务很少等用的空习惯（Mac L341：`TodayPlan.Habits(daily: [], period: [])`）。 */
    val noHabits = TodayPlan.Habits(daily = emptyList(), period = emptyList())

    /** 分类（同任务页示例：工作 c1、学习 c2、生活 c3）。 */
    val categories = SampleTasks.categories

    private fun task(
        id: String,
        title: String,
        due: Long?,
        start: Long? = null,
        state: TaskState = TaskState.ACTIVE,
        category: String? = null,
        completed: Long? = null,
    ) = TaskItem(
        id = id, title = title, note = "", startAt = start?.let(now::plusSeconds), dueAt = due?.let(now::plusSeconds),
        state = state, isStarred = false, categoryId = category, subtaskDone = 0, subtaskTotal = 0,
        createdAt = now.minusSeconds(86_400), updatedAt = null, completedAt = completed?.let(now::plusSeconds),
    )

    /** 任务页的 8 个示例任务（A–H），`today-1300` / `today-720` 用。 */
    val pageTasks: List<TaskItem> = SampleTasks.tasks(now)

    /** `testRenderTodayStyles` 的任务（L327-333）：加「今天完成的示例」（半小时前完成）与「今晚到期的示例」。 */
    val styleTasks: List<TaskItem> = pageTasks +
        task("done-today", "今天完成的示例", due = 3_600, state = TaskState.COMPLETED, category = "c1", completed = -1_800) +
        task("tonight", "今晚到期的示例", due = 3_600L * 3)

    /** `today-full-long-*`（L366-371）：再加 10 个 3～12 天后到期的进行中任务。 */
    val manyTasks: List<TaskItem> = styleTasks + (0 until 10).map { task("more-$it", "进行中的示例 ${it + 1}", due = 86_400L * (3 + it)) }

    /** `today-full-few-tasks`（L386）：`styleTasks` 的前两个。 */
    val fewTasks: List<TaskItem> = styleTasks.take(2)

    /** `today-scroll-*`（L408-411）：再加 16 个尚未开始的任务（展开「尚未开始」时内容超过一屏）。 */
    val scrollTasks: List<TaskItem> = pageTasks + (0 until 16).map {
        task("later-$it", "尚未开始的示例 ${it + 1}", start = 86_400L * (2 + it), due = 86_400L * (20 + it))
    }

    /** 灵感（L340）：4 条，1～4 小时前。 */
    val ideas: List<CaptureStore.Idea> = (1..4).map { CaptureStore.Idea("i$it", "示例灵感 $it", now.minusSeconds(3_600L * it), null) }

    /** Lifi 完成时的回复（L343）。 */
    const val REPLY = "### 建议顺序\n1. **先处理示例任务 C**：已经逾期一天。\n2. 示例讨论之后做今晚到期的示例。\n- 下午集中处理示例任务 B"

    /** 长页的长回复（L372）：14 行，超过 8 行折叠。 */
    val longReply: String = (1..14).joinToString("\n") { "$it. 示例建议第 $it 条" }

    /**
     * 样式图的 Lifi 状态（L344-349），key 是 `<style>-<width>-<light|dark>`：完整 1300 浅色完成、深色等待确认、720 浅色运行中；
     * 其他组合为 null（介绍文字）。
     */
    fun brief(key: String): TodayLifiBrief? = when (key) {
        "full-1300-light" -> TodayLifiBrief(TodayLifiBrief.Phase.Done, REPLY, proposals = 1, date = now)
        "full-1300-dark" -> TodayLifiBrief(
            TodayLifiBrief.Phase.AwaitingApproval(
                TodayLifiBrief.Approval("a", "允许读取任务列表？", "为了回答你的问题，Lifi 需要查看相关内容。", isRead = true),
            ),
            reply = "", proposals = 0, date = now,
        )
        "full-720-light" -> TodayLifiBrief(TodayLifiBrief.Phase.Running(null), "好的，我先看看你今天的任务。", proposals = 0, date = now)
        else -> null
    }

    /** 长页的 Lifi（L377）：完成、14 行回复。 */
    val longBrief = TodayLifiBrief(TodayLifiBrief.Phase.Done, longReply, proposals = 0, date = now)

    /** 软折行的长回复（真实回复多是成段文字；Mac 没有参考图）：没有几处硬换行，340 宽时远超 8 行，884 宽时正好 8 行。 */
    val wrappedReply: String = (1..4).joinToString("\n") { i ->
        "第 $i 段示例建议：" + "先处理已经逾期的示例任务，再安排今晚到期的示例，中间留出休息时间。".repeat(2)
    }

    /** 软折行长回复的 Lifi（完成）。 */
    val wrappedBrief = TodayLifiBrief(TodayLifiBrief.Phase.Done, wrappedReply, proposals = 0, date = now)

    /**
     * 失败状态（自检图 `frame-today-lifi-failed`；Mac 没有参考图）。错误文字是界面文案，不是示例数据，按当前语言取
     * （同 `NotConfiguredLifiSource`，Mac LifiAssistantStore.swift:73 的 `String(localized:)`），所以每次读都重新生成。
     */
    val failedBrief: TodayLifiBrief
        get() = TodayLifiBrief(
            TodayLifiBrief.Phase.Failed(tr("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key")),
            reply = "", proposals = 0, date = now,
        )

    /** 截图用的 Lifi 操作（L342）：都是空操作，可以开始。 */
    val lifiActions = TodayLifiActions(canStart = true, plan = {}, stop = {}, resolve = { _, _ -> }, openLifi = {})

    /**
     * 专注条的示例（Mac 没有参考图，S4 自检图用）：任务倒计时剩 12:34，或暂停中的习惯正计时 25:00。
     * 数字是固定的，截图稳定。
     */
    fun running(habit: Boolean = false, paused: Boolean = false): FocusTimerStore.Running = if (habit) {
        FocusTimerStore.Running(
            sessionId = "s-habit", targetId = "h2", isHabit = true, title = "示例习惯 B", isCountdown = false, isRunning = !paused,
            elapsedSeconds = 1_500, remainingSeconds = null, plannedSeconds = null,
            canPause = !paused, canResume = paused, canFinish = true, canFinishAndComplete = false, canFinishAndRecord = true,
            habit = FocusTimerStore.HabitContext("示例习惯 B", isQuantity = true, unit = "ml", completed = 500, target = 2000, canRecord = true, updatedAt = ""),
        )
    } else {
        FocusTimerStore.Running(
            sessionId = "s-task", targetId = "2", isHabit = false, title = "示例任务 B", isCountdown = true, isRunning = !paused,
            elapsedSeconds = 1_500L - 754, remainingSeconds = 754, plannedSeconds = 1_500,
            canPause = !paused, canResume = paused, canFinish = true, canFinishAndComplete = true,
        )
    }

    /**
     * `window-today-*` 的数据（Mac `testRenderFullWindowPages`，TaskListSnapshotTests.swift:206-235；tests-shots §2.5）：
     * 任务 A–E（[WindowSample.seed]）、两个习惯（示例习惯 A：打卡；示例习惯 B：计量 250 ml、目标 2000，都从导出日前 7 天开始，即 2026-12-07）。
     *
     * 「今天」固定为导出日 [DAY]（2026-12-14）：Core 的习惯 VM 默认按系统日期选今天，所以用 [model] 建出的 AppModel 注入
     * `currentDate`，`HabitListStore.start()` 会对齐到这一天；[load] 里再显式 `select(DAY)`，与 Mac 截图同一天。
     */
    object Window {
        val today: LocalDate = LocalDate.now(ReferenceShots.exportClock)
        val DAY: String = today.toString()

        /** 截图时钟：导出时刻 + 1 s（同 `window-tasks`，`rememberMinuteTick` 不落在整分上）。 */
        val clock: Clock = Clock.offset(ReferenceShots.exportClock, Duration.ofSeconds(1))

        /** 写入任务 A–E 和两个习惯（用导出时刻作记录时间）。 */
        fun seed(database: DeadlinerDatabase) {
            WindowSample.seed(database)
            val export = ReferenceShots.exportClock.instant()
            val habits = HabitCommands(database, clock = { export }) {}
            val start = today.minusDays(7)
            runBlocking {
                habits.save(HabitDraft(name = "示例习惯 A", startOn = start))
                habits.save(
                    HabitDraft(
                        name = "示例习惯 B", startOn = start, trackingMode = HabitTrackingMode.QUANTITY,
                        unit = "ml", defaultIncrement = 250, targetCount = 2000,
                    ),
                )
            }
        }

        /** 「今天」是 [today] 的 AppModel（设置在临时数据目录里，不写 `today.style`，取默认的简洁样式）。 */
        fun model(core: DesktopCoreContainer): AppModel {
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            return AppModel(settings, core, InMemoryCredentialStore(), currentDate = { today }, notifications = null)
        }

        /** 开始读取任务和习惯，选中 [DAY]，等到任务 ≥ 5、习惯 2 个、都读完。不调 `model.start()`（截图不需要每日概览、计时等）。 */
        fun load(model: AppModel) = runBlocking {
            model.taskList.start()
            model.habitList.start()
            model.habitList.select(DAY)
            withTimeout(10_000) {
                while (true) {
                    val habits = model.habitList.state.value
                    val tasksReady = model.taskList.tasks.value.size >= 5 && model.taskList.categories.value.isNotEmpty() && !model.taskList.isLoading.value
                    val habitsReady = !habits.isLoading && habits.selectedDate == DAY && habits.dailyHabits.size + habits.periodGoals.size == 2
                    if (tasksReady && habitsReady) break
                    delay(20)
                }
            }
        }
    }
}
