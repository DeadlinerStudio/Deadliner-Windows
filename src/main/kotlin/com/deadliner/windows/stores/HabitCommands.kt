package com.deadliner.windows.stores

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.habit.Habit
import com.deadliner.domain.habit.HabitActionOutcome
import com.deadliner.domain.habit.HabitAlgorithms
import com.deadliner.domain.habit.HabitGoal
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitReminder
import com.deadliner.domain.habit.HabitSchedule
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitStatusAction
import com.deadliner.domain.habit.HabitTracking
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 编辑器里的习惯草稿（Mac `Stores/HabitCommands.swift:5-39`）；新建时 [id] 为 null。默认值与 Mac 相同：
 * 每周按天、七天全选、今天开始、每个执行日 1 次、打勾、每次 +1、提醒关（09:00）。
 *
 * 02 号规格只用到它的新建（快速添加的习惯、灵感「整理成习惯」预填）；习惯编辑器、读取已有习惯等随 04 号规格补全（gaps §2.8）。
 */
data class HabitDraft(
    val id: String? = null,
    val name: String = "",
    val note: String = "",
    val colorHex: String? = null,
    val iconKey: String? = null,
    val categoryId: String? = null,
    val scheduleKind: HabitScheduleKind = HabitScheduleKind.WEEKLY_DAYS,
    /** 周一为第 0 位（与 Core `HabitWeekdays` 一致）。 */
    val weekdaysMask: Int = ALL_WEEKDAYS,
    val startOn: LocalDate = LocalDate.now(),
    val endOn: LocalDate? = null,
    val goalWindow: HabitGoalWindow = HabitGoalWindow.SCHEDULED_DAY,
    val targetCount: Int = 1,
    val trackingMode: HabitTrackingMode = HabitTrackingMode.CHECK_OFF,
    val unit: String = "",
    val defaultIncrement: Int = 1,
    val reminderEnabled: Boolean = false,
    val reminderTime: LocalTime = LocalTime.of(9, 0),
) {
    /**
     * 不满足时返回原因（当前语言）。条件与 Core 构造 HabitSchedule / HabitGoal / HabitTracking 时的检查一致，
     * Core 的检查会直接抛异常，所以交给 Core 之前先拦下（HabitCommands.swift:29-38）。
     */
    val validationError: String?
        get() = when {
            name.trimSwift().isEmpty() -> tr("名称不能为空")
            targetCount <= 0 -> tr("目标次数必须大于 0")
            defaultIncrement <= 0 -> tr("每次记录的数量必须大于 0")
            scheduleKind == HabitScheduleKind.WEEKLY_DAYS && weekdaysMask !in 1..ALL_WEEKDAYS -> tr("请至少选择一天")
            endOn != null && endOn < startOn -> tr("结束日期不能早于开始日期")
            else -> null
        }

    companion object {
        const val ALL_WEEKDAYS = 0b111_1111
    }
}

/** 习惯命令失败（Mac `HabitCommandError`）；`message` 是当前语言的描述。 */
class HabitCommandException(override val message: String) : Exception(message)

/**
 * 习惯的写入命令（Mac `Stores/HabitCommands.swift`）。目前只有 [save]（新建或保存，走 `HabitRepository.create` / `update`，
 * 与 Core `HabitEditorViewModel.save` 相同）；归档、删除、打卡与专注冲突随 04 号规格补上。
 * 03：读取草稿 [draft]、归档 [archive]、删除 [delete] 与专注冲突已补上（见 region 03）；打卡在 `HabitListStore`，编辑器界面仍属 04。
 *
 * 线程同 [TaskCommands]：Core 调用在 [db] 上，[didChange] 在返回调用方之后调用。
 */
class HabitCommands(
    private val database: DeadlinerDatabase,
    private val db: CoroutineDispatcher = CoreDispatchers.db,
    private val clock: () -> Instant = Instant::now,
    /** 应用传入拥有当前 Core driver 的容器，避免在读回与保存之间被同步线程插入写入。 */
    private val writeScope: DesktopCoreContainer? = null,
    private val didChange: () -> Unit,
) {
    init {
        require(writeScope == null || writeScope.database === database)
    }

    /** 新建或保存习惯，返回 uid（HabitCommands.swift:79-122）。校验不过抛 [HabitCommandException]。 */
    suspend fun save(draft: HabitDraft, baseline: HabitDraft? = null): String {
        require(baseline == null || baseline.id == draft.id)
        draft.validationError?.let { throw HabitCommandException(it) }
        val uid = withContext(db) {
            if (writeScope == null || draft.id == null) saveNow(draft, baseline) else writeScope.transaction { saveNow(draft, baseline) }
        }
        didChange()
        return uid
    }

    /** Lifi 的新建卡必须在同一次事务内取得最终落库记录，防止把后来的外部修改误当成原始版本。 */
    internal suspend fun createProposal(draft: HabitDraft, core: DesktopCoreContainer): ProposalCreation {
        require(draft.id == null && database === core.database)
        draft.validationError?.let { throw HabitCommandException(it) }
        val creation = withContext(db) {
            core.transaction {
                val uid = saveNow(draft)
                ProposalCreation(core, checkNotNull(database.habits.find(uid)))
            }
        }
        didChange()
        return creation
    }

    /** 检查任务卡之后的修改和打卡。正在专注时，确认之前不删除任何记录。 */
    internal suspend fun undoProposal(creation: ProposalCreation): Boolean {
        require(creation.isHabit)
        val uid = creation.uid
        val running = isTiming(uid)
        val title = withContext(db) {
            creation.withdraw {
                val name = checkNotNull(database.habits.find(uid)).name
                if (!running) focusGuard { database.habits.delete(uid, CoreTimestamps.instant(clock())) }
                name
            }
        } ?: return true
        if (running) {
            onTimerConflict?.invoke(TimerConflict(uid, title, isHabit = true, action = null, delete = true, creation = creation))
            return false
        }
        didChange()
        return true
    }

    private fun saveNow(draft: HabitDraft, baseline: HabitDraft? = null): String {
        val now = CoreTimestamps.instant(clock())
        val existing = draft.id?.let { database.habits.find(it) }
        if (draft.id != null && (existing == null || existing.isDeleted)) throw HabitCommandException(tr("习惯不存在，可能已在其他设备上删除"))
        // 与 Mac 的编辑器一致。只写改过的字段，相关的周期、目标、计量方式、提醒各自整体合并。
        val base = baseline?.takeIf { existing != null }
        val keepSchedule = base != null && base.scheduleKind == draft.scheduleKind && base.startOn == draft.startOn &&
            base.endOn == draft.endOn && base.weekdaysMask == draft.weekdaysMask
        val keepGoal = base != null && base.goalWindow == draft.goalWindow && base.targetCount == draft.targetCount
        val keepTracking = base != null && base.trackingMode == draft.trackingMode && base.unit == draft.unit &&
            base.defaultIncrement == draft.defaultIncrement
        val keepReminder = base != null && base.reminderEnabled == draft.reminderEnabled && base.reminderTime == draft.reminderTime
        val schedule = if (keepSchedule) checkNotNull(existing).schedule else HabitSchedule(
            draft.scheduleKind,
            draft.startOn.toString(),
            draft.endOn?.toString(),
            if (draft.scheduleKind == HabitScheduleKind.WEEKLY_DAYS) draft.weekdaysMask else null,
            if (draft.scheduleKind == HabitScheduleKind.ALGORITHM) HabitAlgorithms.EBBINGHAUS_CLASSIC_V1 else null,
        )
        val unit = draft.unit.trimSwift()
        val quantity = draft.trackingMode == HabitTrackingMode.QUANTITY
        val tracking = if (keepTracking) checkNotNull(existing).tracking else HabitTracking(draft.trackingMode, if (quantity && unit.isNotEmpty()) unit else null, if (quantity) draft.defaultIncrement else 1)
        val reminder = when {
            keepReminder -> existing?.reminder
            draft.reminderEnabled -> HabitReminder(localTime(draft.reminderTime), true)
            else -> null
        }
        val note = draft.note.trimSwift()
        val habit = Habit(
            existing?.uid ?: PlatformIdentity.newId(),
            if (base != null && base.name == draft.name) checkNotNull(existing).name else draft.name.trimSwift(),
            if (base != null && base.note == draft.note) existing?.description else note.ifEmpty { null },
            if (base != null && base.colorHex == draft.colorHex) existing?.color else draft.colorHex?.let(::argb),
            if (base != null && base.iconKey == draft.iconKey) existing?.iconKey else draft.iconKey,
            if (base != null && base.categoryId == draft.categoryId) existing?.categoryUid else draft.categoryId,
            schedule,
            if (keepGoal) checkNotNull(existing).goal else HabitGoal(draft.goalWindow, draft.targetCount),
            tracking,
            existing?.status ?: HabitStatus.ACTIVE,
            existing?.sortOrder ?: 0,
            reminder,
            existing?.createdAt ?: now,
            now,
            false,
        )
        if (existing == null) database.habits.create(habit) else database.habits.update(habit)
        return habit.uid
    }

    // region 03：读取草稿、归档、删除与专注冲突（Mac HabitCommands.swift:53-77, 124-146）

    /**
     * 正在专注计时的习惯不能直接归档或删除（Core 会抛异常），先交给界面确认结束计时（HabitCommands.swift:124-126）。
     * AppModel 接到 `FocusTimerStore.isTiming` 与 `timerConflict` 上。
     */
    var isTiming: (String) -> Boolean = { false }
    var onTimerConflict: ((TimerConflict) -> Unit)? = null

    /**
     * Core 因为一个本机还不知道的专注（例如 CLI 刚开始的）拒绝归档或删除时调用（见 [focusGuard]）。AppModel 接到
     * `FocusTimerStore.reconcile`：读出这次计时，「今天」页的计时条随之出现，用户能在那里结束它，再试一次就走 [onTimerConflict]。
     * 窗口已在前台时没有别的时机会核对。Mac 在这里崩溃（gaps G8 / N14），没有对应行为。在 [db] 线程上调用，实现须任何线程可调。
     */
    var onFocusUnresolved: (() -> Unit)? = null

    /** 读取已有习惯的草稿（编辑器用）；不存在或已删除为 null（HabitCommands.swift:53-77）。 */
    suspend fun draft(uid: String): HabitDraft? = withContext(db) { draftNow(uid) }

    private fun draftNow(uid: String): HabitDraft? {
        val habit = database.habits.find(uid) ?: return null
        if (habit.isDeleted) return null
        val defaults = HabitDraft()
        val reminder = habit.reminder
        return defaults.copy(
            id = habit.uid,
            name = habit.name,
            note = habit.description ?: "",
            colorHex = habit.color?.let(HabitItem::hex),
            iconKey = habit.iconKey,
            categoryId = habit.categoryUid,
            scheduleKind = habit.schedule.kind,
            weekdaysMask = habit.schedule.weekdaysMask ?: HabitDraft.ALL_WEEKDAYS,
            startOn = HabitDates.date(habit.schedule.startOn) ?: defaults.startOn,
            endOn = habit.schedule.endOn?.let(HabitDates::date),
            goalWindow = habit.goal.window,
            targetCount = habit.goal.targetCount,
            trackingMode = habit.tracking.mode,
            unit = habit.tracking.unit ?: "",
            defaultIncrement = habit.tracking.defaultIncrement,
            reminderEnabled = reminder?.isEnabled ?: defaults.reminderEnabled,
            reminderTime = reminder?.let { time(it.localTime) } ?: defaults.reminderTime,
        )
    }

    /**
     * 归档（HabitCommands.swift:127-132）：正在计时 → 交给 [onTimerConflict]，不写入；Core 结果为已应用或无变化（已归档）算成功，
     * 其他（不存在等）抛「习惯不存在…」。
     */
    suspend fun archive(uid: String) {
        if (handledTimerConflict(uid, delete = false)) return
        val outcome = withContext(db) {
            focusGuard { database.habits.applyStatusAction(uid, HabitStatusAction.ARCHIVE, CoreTimestamps.instant(clock())).outcome }
        }
        if (outcome != HabitActionOutcome.APPLIED && outcome != HabitActionOutcome.NO_OP) throw HabitCommandException(tr("习惯不存在，可能已在其他设备上删除"))
        didChange()
    }

    /** 软删除习惯及其打卡记录（HabitCommands.swift:134-138）；与 Mac 相同不检查是否存在。正在计时 → 交给 [onTimerConflict]。 */
    suspend fun delete(uid: String) {
        if (handledTimerConflict(uid, delete = true)) return
        withContext(db) { focusGuard { database.habits.delete(uid, CoreTimestamps.instant(clock())) } }
        didChange()
    }

    private suspend fun handledTimerConflict(uid: String, delete: Boolean): Boolean {
        if (!isTiming(uid)) return false
        val title = draft(uid)?.name ?: ""
        onTimerConflict?.invoke(TimerConflict(targetId = uid, title = title, isHabit = true, action = null, delete = delete))
        return true
    }

    /** [habitFocusGuard]，遇到本机还不知道的计时时触发 [onFocusUnresolved]。`internal` 只为测试。 */
    internal inline fun <T> focusGuard(body: () -> T): T = habitFocusGuard({ onFocusUnresolved?.invoke() }, body)

    // endregion 03

    companion object {
        /** 提醒时间 `HH:mm`（Core 的提醒时间格式，HabitCommands.swift:157-160）；写进数据库，固定 ASCII 数字（03 审查修复）。 */
        fun localTime(time: LocalTime): String = String.format(java.util.Locale.ROOT, "%02d:%02d", time.hour, time.minute)

        // region 03

        /**
         * `HH:mm` → 时间；不是两段整数时为 null（HabitCommands.swift:163-167：`split(separator: ":")` 省略空段，
         * `Int()` 只认 ASCII 数字）。超出范围的同样为 null。
         */
        fun time(localTime: String): LocalTime? {
            val parts = com.deadliner.windows.core.SwiftText.split(localTime, ':').mapNotNull(com.deadliner.windows.core.SwiftText::parseInt)
            if (parts.size != 2) return null
            return runCatching { LocalTime.of(parts[0], parts[1]) }.getOrNull()
        }

        /** Core `requireFocusResolved` 的异常文字开头（HabitRepository.kt:173-175）。 */
        internal const val CORE_FOCUS_UNRESOLVED = "End the active Habit focus"

        // endregion 03

        /** `#RRGGBB` → 不透明的 ARGB 整数（Core 里习惯颜色的存法，HabitCommands.swift:150-154）。 */
        fun argb(hex: String): Int? {
            val trimmed = hex.removePrefix("#")
            // Swift `UInt32(_, radix: 16)`：只认 ASCII 十六进制数字（可带一个 `+`），不认全角数字。
            val digits = trimmed.removePrefix("+")
            if (trimmed.length != 6 || digits.isEmpty() || digits.any { it !in '0'..'9' && it.lowercaseChar() !in 'a'..'f' }) return null
            return (0xFF000000L or digits.toLong(16)).toInt()
        }
    }
}

/**
 * 归档、删除习惯时 Core 的专注检查（习惯命令与归档页的 [ArchiveStore.deleteHabit] 共用）：本机还不知道的计时（例如 CLI 刚开始的习惯专注）
 * Core 仍会拒绝，`requireFocusResolved` 抛英文的 `IllegalStateException`（HabitRepository.kt:171-176）。只有这一种换成当前语言的
 * 「请先结束正在进行的专注」，并调用 [onUnresolved]；其他 `IllegalStateException`（数据库、事务）照原文报告，不冒充专注冲突。
 * 都抛 [HabitCommandException]。
 */
internal inline fun <T> habitFocusGuard(onUnresolved: () -> Unit = {}, body: () -> T): T = try {
    body()
} catch (e: IllegalStateException) {
    if (e.message?.startsWith(HabitCommands.CORE_FOCUS_UNRESOLVED) == true) {
        onUnresolved()
        throw HabitCommandException(tr("请先结束正在进行的专注"))
    }
    throw HabitCommandException(e.message ?: tr("操作失败"))
}
