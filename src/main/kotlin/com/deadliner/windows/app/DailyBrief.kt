package com.deadliner.windows.app

import com.deadliner.windows.core.LocalReminderTime
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.today.TodayDates
import com.deadliner.windows.today.TodayPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/**
 * 每日概览弹窗的设置（Mac `DailyBriefSettings`，`App/DailyBrief.swift:4-14`）：每天第一次打开电脑（应用启动、唤醒或解锁）时，
 * 以及每天固定的时间，在所有窗口最上层显示正在进行的任务和今天的习惯。默认关闭，在设置中开启。
 */
object DailyBriefSettings {
    const val ENABLED_KEY = "brief.enabled"
    const val ON_FIRST_OPEN_KEY = "brief.onFirstOpen"
    const val FIXED_TIME_KEY = "brief.fixedTime"
    const val FIXED_MINUTES_KEY = "brief.fixedMinutes"
    const val LAST_FIRST_OPEN_KEY = "brief.lastFirstOpenDay"
    const val LAST_FIXED_KEY = "brief.lastFixedDay"

    const val ENABLED_DEFAULT = false

    /** 没设置过「第一次打开时」按开启（Mac `as? Bool ?? true`）。 */
    const val ON_FIRST_OPEN_DEFAULT = true
    const val FIXED_TIME_DEFAULT = false

    /** 固定时间默认 9:00（一天中的分钟数）。 */
    const val FIXED_MINUTES_DEFAULT = 9 * 60
}

/**
 * 系统唤醒、解锁、会话重新激活（Mac `NSWorkspace.didWake` / `sessionDidBecomeActive` / `screensDidWake` / `screenIsUnlocked`）。
 * Windows 通过不显示的顶层窗口接收 `WM_POWERBROADCAST` / `WM_WTSSESSION_CHANGE` 实现；Mac 上开发时用 [NONE]，只有定时检查。
 */
fun interface SystemWakeEvents {
    /** 开始监听，每次事件在 EDT 上调用 [onEvent]；返回值关闭监听。 */
    fun subscribe(onEvent: () -> Unit): AutoCloseable

    companion object {
        val NONE = SystemWakeEvents { AutoCloseable {} }
    }
}

/**
 * 判断什么时候弹出每日概览（Mac `DailyBriefController`，`App/DailyBrief.swift:16-85`）。只在应用运行时工作。
 *
 * [show] 打开弹窗；入口还没准备好（弹窗的宿主还没出现）时返回 false，这次不记日期，下次再试。
 * 所有方法在 EDT 上调用（[start] 传入的 scope 应在 EDT）。
 */
class DailyBriefController(
    private val settings: SettingsStore,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val clock: () -> Instant = Instant::now,
    private val show: () -> Boolean,
) : AutoCloseable {
    private val pendingReceipts = mutableMapOf<String, String>()
    private var timer: Job? = null
    private var subscription: AutoCloseable? = null
    // 取消 Windows 监听时，EDT 中仍可能排着上一轮的唤醒回调。
    @Volatile private var wakeToken: Any? = null

    /**
     * 立即检查一次，之后每 [PERIOD_MILLIS] 毫秒、以及每次唤醒 / 解锁时检查（DailyBrief.swift:30-47）。重复调用先停掉旧的。
     * 唤醒监听开不起来（例如 Windows 上创建事件窗口失败）时只记日志，定时检查照常（Mac 的通知订阅不会失败）。
     */
    fun start(scope: CoroutineScope, events: SystemWakeEvents = SystemWakeEvents.NONE) {
        stop()
        val token = Any()
        wakeToken = token
        subscription = try {
            events.subscribe { if (wakeToken === token && scope.isActive) check() }
        } catch (e: Exception) {
            System.err.println("[WARN][brief] wake events unavailable: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
        timer = scope.launch {
            while (isActive) {
                delay(PERIOD_MILLIS)
                check()
            }
        }
        check()
    }

    /** 停止检查。也会在关闭钩子线程上经 `AppModel.close()` 调用：只取消协程、关闭监听，不碰界面。 */
    fun stop() {
        wakeToken = null
        timer?.cancel()
        timer = null
        val old = subscription
        subscription = null
        old?.close()
    }

    override fun close() = stop()

    /**
     * 今天还没因「第一次打开」弹过，或到了固定时间还没弹过，就弹出；弹出成功才记下日期（DailyBrief.swift:59-63）。
     *
     * 出错只记日志、不抛出：弹出前要刷新数据，记日期要写 `settings.json`（Windows 上可能被杀毒、索引程序占着而失败），
     * 抛出会结束定时协程（本次运行不再检查），从宿主就绪、唤醒进来时还会波及调用方。Mac 的 `Timer` 与 `UserDefaults` 不会失败。
     * 弹出失败时没有记日期，下次检查再试；只是写文件失败时，日期已记在内存里，本次运行不会反复弹。
     */
    fun check(now: Instant = clock()) {
        try {
            val timeZone = zone()
            // Retry failed receipt writes without presenting the same reason again.
            for ((reason, day) in pendingReceipts.toMap()) saveReceipt(reason, day)
            val reason = due(settings, now, timeZone, pendingReceipts) ?: return
            if (show()) saveReceipt(reason, dayKey(now, timeZone))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[WARN][brief] check failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun saveReceipt(reason: String, day: String) {
        try {
            settings.putString(reason, day)
            pendingReceipts.remove(reason)
        } catch (_: IOException) {
            if (pendingReceipts.put(reason, day) != day) {
                System.err.println("[WARN][brief] could not save delivery date, will retry")
            }
        }
    }

    companion object {
        /** 定时检查的间隔（Mac 30 秒）。 */
        const val PERIOD_MILLIS = 30_000L

        /**
         * 应该弹出时返回要记录的键（第一次打开 / 固定时间），否则为 null（DailyBrief.swift:66-79）。
         * 一次只处理一个原因，「第一次打开」优先。
         */
        fun due(
            settings: SettingsStore, now: Instant, zone: ZoneId = ZoneId.systemDefault(),
            pendingReceipts: Map<String, String> = emptyMap(),
        ): String? {
            if (!settings.boolean(DailyBriefSettings.ENABLED_KEY, DailyBriefSettings.ENABLED_DEFAULT)) return null
            val today = dayKey(now, zone)
            fun delivered(reason: String) = settings.string(reason) == today || pendingReceipts[reason] == today
            val firstOpen = settings.boolean(DailyBriefSettings.ON_FIRST_OPEN_KEY, DailyBriefSettings.ON_FIRST_OPEN_DEFAULT)
            if (firstOpen && !delivered(DailyBriefSettings.LAST_FIRST_OPEN_KEY)) return DailyBriefSettings.LAST_FIRST_OPEN_KEY
            if (settings.boolean(DailyBriefSettings.FIXED_TIME_KEY, DailyBriefSettings.FIXED_TIME_DEFAULT) &&
                !delivered(DailyBriefSettings.LAST_FIXED_KEY)
            ) {
                val minutes = settings.int(DailyBriefSettings.FIXED_MINUTES_KEY, DailyBriefSettings.FIXED_MINUTES_DEFAULT)
                val fire = LocalReminderTime.on(now.atZone(zone).toLocalDate(), minutes, zone).toInstant()
                if (now >= fire) return DailyBriefSettings.LAST_FIXED_KEY
            }
            return null
        }

        /** 本地日期 `yyyy-MM-dd`（DailyBrief.swift:81-84，`%04d-%02d-%02d`）。 */
        fun dayKey(now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
            val date = now.atZone(zone).toLocalDate()
            return String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", date.year, date.monthValue, date.dayOfMonth)
        }
    }
}

/**
 * 每日概览弹窗的内容（Mac `DailyBriefView`，`App/DailyBrief.swift:86-168`）：任务一组，习惯一组。弹窗界面不在本模块。
 * 界面每分钟用新的 `now` 重新 [build]（Mac `TimelineView(.periodic(by: 60))`）；出现时调 `AppModel.prepareMenuBarPanel()`。
 */
data class DailyBriefContent(
    /** 标题下的日期（「12月11日 星期五」）。 */
    val date: String,
    /** 「正在进行的任务」。 */
    val tasks: List<TaskLine>,
    /** 「今天的习惯」：`dailyHabits + periodGoals` 原样，不按 isDue 过滤（DailyBrief.swift:96）。 */
    val habits: List<HabitLine>,
    /** 今天已保存的专注秒数（Mac 弹窗不显示；托盘面板等需要同一份汇总时可用）。 */
    val focusTodaySeconds: Long,
) {
    /** 一行任务：圆点颜色用 [status]，右侧文字 [remaining]；[status] 为 PASSED 时右侧文字用错误色（DailyBrief.swift:110-118）。 */
    data class TaskLine(val task: TaskItem, val status: IndicatorStatus, val remaining: String) {
        val isOverdue: Boolean get() = status == IndicatorStatus.PASSED
    }

    /** 一行习惯：已完成显示实心勾，右侧「完成数/目标数单位」（DailyBrief.swift:122-129）。 */
    data class HabitLine(val habit: HabitItem) {
        val isCompleted: Boolean get() = habit.isCompleted
        val progress: String get() = "${habit.doneCount}/${habit.targetCount}${habit.unit ?: ""}"
    }

    companion object {
        fun build(tasks: List<TaskItem>, habits: HabitListState, focus: FocusSummary, now: Instant, zone: ZoneId = ZoneId.systemDefault()): DailyBriefContent =
            DailyBriefContent(
                date = TodayDates.monthDayFullWeekday(now.atZone(zone)),
                tasks = TodayPlan.ongoing(tasks, now).map { TaskLine(it, TaskStatus.indicator(it, now, zone), TaskStatus.remainingText(it, now, detailed = false, zone = zone)) },
                habits = (habits.dailyHabits + habits.periodGoals).map(::HabitLine),
                focusTodaySeconds = focus.today.totalSeconds,
            )
    }
}
