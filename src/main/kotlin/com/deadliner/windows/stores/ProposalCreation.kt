package com.deadliner.windows.stores

import com.deadliner.domain.focus.FocusTargetKind
import com.deadliner.domain.focus.FocusTargetRef
import com.deadliner.domain.habit.Habit
import com.deadliner.domain.task.Task
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiException

/**
 * Lifi 新建项在创建事务里的原始快照，仅随本次对话保留。不把记录写入会话、日志或同步数据。
 * 用户编辑、同步、子任务变化、打卡和已存专注均优先于旧的撤回卡片。已经删除时只刷新卡片。
 */
class ProposalCreation private constructor(
    private val core: DesktopCoreContainer,
    private val task: Task?,
    private val habit: Habit?,
) {
    internal constructor(core: DesktopCoreContainer, task: Task) : this(core, task, null)
    internal constructor(core: DesktopCoreContainer, habit: Habit) : this(core, null, habit)

    internal val uid = task?.uid ?: checkNotNull(habit).uid
    internal val isHabit get() = habit != null

    internal fun stale(): Nothing = throw LifiException(tr(if (isHabit) "lifi.undoHabitChanged" else "lifi.undoTaskChanged"))

    private fun current(): Boolean {
        val db = core.database
        val kind = if (habit != null) {
            val current = db.habits.find(uid)?.takeUnless { it.isDeleted } ?: return false
            if (current != habit || db.habits.records(uid).any { !it.isDeleted }) stale()
            FocusTargetKind.HABIT
        } else {
            val current = db.tasks.find(uid)?.takeUnless { it.isDeleted } ?: return false
            if (current != task) stale()
            FocusTargetKind.TASK
        }
        if (db.focusSessions.forTarget(FocusTargetRef(kind, uid)).any { !it.isDeleted }) stale()
        return true
    }

    internal fun <T> withdraw(action: () -> T): T? = core.transaction {
        if (current()) action() else null
    }

    /** 用户同意结束本次专注后，仍然必须检查在确认框打开期间写入的内容。 */
    internal suspend fun <T> confirm(action: suspend () -> T): T = core.timerTransaction {
        if (!current()) stale()
        action()
    }
}
