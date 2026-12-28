package com.deadliner.windows.ui.quickadd

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.quickadd.QuickAddProposal
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.HourCycle
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.QuickAddCore
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 快速添加里不依赖界面的规则（Mac `Features/Lifi/QuickAddSheet.swift`、`LifiSettings.swift:140-166`、
 * `LifiAssistantView.swift:185-195`）。任务草稿与提示文字在 [QuickAddCore]。
 */
object QuickAddLogic {
    /**
     * 能否「添加」（QuickAddSheet.swift:79-82）：有提案、标题去空格和制表符后非空；习惯还要草稿校验通过
     * （去空白后的名称非空，其余字段由提案转换保证合法）。
     */
    fun canAdd(proposal: QuickAddProposal?): Boolean {
        val p = proposal ?: return false
        if (p.title.trimSwiftSpaces().isEmpty()) return false
        return if (QuickAddCore.isHabit(p)) habitDraft(p).validationError == null else true
    }

    /**
     * 提案 → 新建习惯草稿（Mac `QuickProposal.habitDraft`，LifiSettings.swift:142-159）：名称去首尾空白（含换行）、备注原样；
     * 星期掩码在 1…127 时采用；目标次数至少 1；周期 WEEKLY/MONTHLY/TOTAL → 每周/每月/累计，其余 → 每个执行日；
     * 提醒时间能读出时打开提醒。
     */
    fun habitDraft(proposal: QuickAddProposal): HabitDraft {
        var draft = HabitDraft(
            name = proposal.title.trimSwift(),
            note = proposal.note,
            targetCount = maxOf(1, proposal.targetCount),
            goalWindow = goalWindow(proposal.period),
        )
        if (proposal.weekdaysMask in 1..HabitDraft.ALL_WEEKDAYS) draft = draft.copy(weekdaysMask = proposal.weekdaysMask)
        proposal.reminderTime?.let(::reminderTime)?.let { draft = draft.copy(reminderEnabled = true, reminderTime = it) }
        return draft
    }

    private fun goalWindow(period: String): HabitGoalWindow = when (period.uppercase(java.util.Locale.ROOT)) {
        "WEEKLY" -> HabitGoalWindow.WEEK
        "MONTHLY" -> HabitGoalWindow.MONTH
        "TOTAL" -> HabitGoalWindow.LIFETIME
        else -> HabitGoalWindow.SCHEDULED_DAY
    }

    /**
     * 提醒时间文字 → 时刻（Mac `LifiDrafts.reminderTime`，LifiSettings.swift:162-166）：按 `:` 拆开（省略空段）、
     * 只留能读成整数的段，至少两段；取前两段为时、分，超出范围（`Calendar.date(bySettingHour:)` 返回 nil）为 null。
     */
    fun reminderTime(text: String): LocalTime? {
        val parts = SwiftText.split(text, ':').mapNotNull(SwiftText::parseInt)
        if (parts.size < 2) return null
        val (hour, minute) = parts
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    /**
     * 习惯目标摘要（Mac `LifiAssistantView.habitSummary`）：「每个执行日 1 次」，开了提醒再加「 · 提醒 09:00」
     * （英文「Every scheduled day 1 time · Reminder 9:00 AM」；时间随系统 12/24 小时制（[TimeFormats]））。
     */
    fun habitSummary(draft: HabitDraft, language: AppLanguage = Strings.language): String {
        val window = when (draft.goalWindow) {
            HabitGoalWindow.WEEK -> tr("每周")
            HabitGoalWindow.MONTH -> tr("每月")
            HabitGoalWindow.LIFETIME -> tr("累计")
            else -> tr("每个执行日")
        }
        var text = tr("%@ %lld 次", window, draft.targetCount)
        if (draft.reminderEnabled) text += tr(" · 提醒 ") + time(draft.reminderTime, language)
        return text
    }

    /**
     * 提醒时间 `.dateTime.hour().minute()`（Mac `LifiAssistantView.swift:193`），随系统 12/24 小时制：中文 07:30 / 早上7:30，
     * 英文 7:30 AM（AM/PM 前是窄不换行空格）/ 07:30（[TimeFormats.hourMinutePattern]）。
     */
    fun time(time: LocalTime, language: AppLanguage = Strings.language, cycle: HourCycle = TimeFormats.hourCycle(language)): String =
        TimeFormats.hourMinute(time, language, cycle)

    /**
     * 预览里的截止时间（`.dateTime.year().month().day().weekday(.abbreviated).hour().minute()`，`QuickAddSheet.swift:90`，Foundation 实测）：
     * 「2026年12月9日 周三 18:00」/「Wed, Dec 9, 2026 at 6:00 PM」；时分随系统 12/24 小时制，英文日期随系统地区（[TimeFormats.dateTime]）。
     */
    fun due(
        instant: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
        language: AppLanguage = Strings.language,
        cycle: HourCycle = TimeFormats.hourCycle(language),
    ): String = TimeFormats.dateTime(instant.atZone(zone), weekday = true, language, cycle)
}
