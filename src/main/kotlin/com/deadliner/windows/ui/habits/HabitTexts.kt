package com.deadliner.windows.ui.habits

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.joinLocalized
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.HabitItem
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * 习惯卡片上的文字（Mac `HabitTexts`，Features/Habits/HabitTexts.swift，全文 55 行）：内容来自 Core 已算好的状态，这里只转成
 * 当前语言（`tr`）。习惯页（04）、「今天」页、托盘面板共用。
 */
object HabitTexts {
    /** 一周全选（bit0 = 周一 … bit6 = 周日）。 */
    private const val ALL_DAYS = 0b111_1111

    /** 周一到周五。 */
    private const val WEEKDAYS = 0b001_1111

    /**
     * 卡片右上角（HabitTexts.swift:6-21）：需要打卡时显示周期（[schedule]），不需要时先看 Core 的提示（「3 天后开始」
     * 「2 天后复习」「本轮已完成」），再看原因（「尚未开始」「已结束」「今天不需打卡」「今天不需复习」）；都不认识时为空。
     */
    fun side(habit: HabitItem): String {
        if (habit.isDue) return schedule(habit)
        when (habit.hintKind) {
            "STARTS_IN" -> return habit.daysUntil?.let { trGrouped("%lld 天后开始", it) } ?: tr("尚未开始")
            "NEXT_REVIEW_IN" -> return habit.daysUntil?.let { trGrouped("%lld 天后复习", it) } ?: tr("今天不需复习")
            "COMPLETED_CYCLE" -> return tr("本轮已完成")
        }
        return when (habit.dueReason) {
            "BEFORE_START" -> tr("尚未开始")
            "AFTER_END" -> tr("已结束")
            "WEEKDAY_NOT_SELECTED" -> tr("今天不需打卡")
            "ALGORITHM_NOT_DUE" -> tr("今天不需复习")
            else -> ""
        }
    }

    /**
     * 周期（HabitTexts.swift:23-35）：「一次」「复习计划」「每天」「工作日」，其余按选中的星期列出：中文「每周一、三」，
     * 英文「Weekly Mon, Wed」。没有掩码、掩码为 0 或全选都是「每天」。
     */
    fun schedule(habit: HabitItem): String = when (habit.scheduleKind) {
        HabitScheduleKind.ONCE -> tr("一次")
        HabitScheduleKind.ALGORITHM -> tr("复习计划")
        HabitScheduleKind.WEEKLY_DAYS -> {
            val mask = habit.weekdaysMask
            when {
                mask == null || mask == 0 || mask == ALL_DAYS -> tr("每天")
                mask == WEEKDAYS -> tr("工作日")
                else -> {
                    val days = weekdayNames().filterIndexed { index, _ -> mask and (1 shl index) != 0 }
                    tr("每周") + (if (Strings.language.isEnglish) " " else "") + days.joinLocalized()
                }
            }
        }
    }

    /**
     * 目标进度（HabitTexts.swift:38-47）：「本周 」「本月 」「累计 」前缀（按日的没有）+ `done/target` + 单位；
     * 没有单位时勾选型加「 次」，计量型什么也不加。例：「1/1 次」「500/2000 ml」「本周 1/3 次」。
     */
    fun progress(habit: HabitItem): String {
        val unit = habit.unit?.let { " $it" } ?: if (habit.actionKind == HabitPrimaryActionKind.CHECK_OFF) tr(" 次") else ""
        val prefix = when (habit.goalWindow) {
            HabitGoalWindow.SCHEDULED_DAY -> ""
            HabitGoalWindow.WEEK -> tr("本周 ")
            HabitGoalWindow.MONTH -> tr("本月 ")
            HabitGoalWindow.LIFETIME -> tr("累计 ")
        }
        return "$prefix${habit.doneCount}/${habit.targetCount}$unit"
    }

    /**
     * 打卡按钮的提示（HabitTexts.swift:50-54）：不能打卡时，需要打卡的日子是「这一天不能打卡」（例如未来日期），否则同 [side]；
     * 已完成「再次点击会清除这一周期的记录」；计量型「记录 +250ml」（数字和单位之间没有空格，同 Mac）；勾选型「打卡」。
     */
    fun actionHelp(habit: HabitItem): String = when {
        !habit.canApplyPrimaryAction -> if (habit.isDue) tr("这一天不能打卡") else side(habit)
        habit.isCompleted -> tr("再次点击会清除这一周期的记录")
        habit.actionKind == HabitPrimaryActionKind.ADD_QUANTITY -> trGrouped("记录 +%lld%@", habit.actionAmount, habit.unit ?: "")
        else -> tr("打卡")
    }

    /**
     * 从周一开始的星期名（Mac `AppLanguage.weekdays`，Core/AppLanguage.swift:14-24）：中文用单字「一…日」（`.narrow`，写死），
     * 英文用 `shortStandaloneWeekdaySymbols`「Mon…Sun」（`.short`）。
     */
    private fun weekdayNames(): List<String> =
        if (Strings.language.isEnglish) {
            DayOfWeek.entries.map { it.getDisplayName(TextStyle.SHORT_STANDALONE, Locale.US) }
        } else {
            listOf("一", "二", "三", "四", "五", "六", "日")
        }
}
