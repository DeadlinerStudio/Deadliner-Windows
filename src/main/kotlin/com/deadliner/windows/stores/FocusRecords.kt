package com.deadliner.windows.stores

import com.deadliner.windows.i18n.tr
import java.time.LocalDate
import java.time.ZoneId

/**
 * 专注记录页的列表与对话框规则（Mac `FocusView.swift`）。纯函数；「今天」与时区由调用方传入。
 */
object FocusRecords {
    /** 记录页读取的条数（FocusStore.swift:97）。没有分页。 */
    const val LIST_LIMIT = 300

    /** 按开始日期分好的一组（组标题在卡片外）。 */
    data class Group(val title: String, val sessions: List<FocusStore.Session>)

    /**
     * 按 [FocusTexts.dayTitle] 分组，**只合并相邻的**同名组（列表已按开始时间倒序）；没有开始时间 →「未知日期」
     * （FocusView.swift:187-201）。
     */
    fun groups(sessions: List<FocusStore.Session>, today: LocalDate, zone: ZoneId): List<Group> {
        val result = mutableListOf<Group>()
        for (session in sessions) {
            val title = session.startedAt?.let { FocusTexts.dayTitle(it, today, zone) } ?: tr("未知日期")
            val last = result.lastOrNull()
            if (last != null && last.title == title) {
                result[result.lastIndex] = last.copy(sessions = last.sessions + session)
            } else {
                result += Group(title, listOf(session))
            }
        }
        return result
    }

    /** 行右侧第二行：`时间段 · 倒计时/正计时 · 结束方式`，去掉空项（FocusView.swift:150-152）。 */
    fun detail(session: FocusStore.Session, zone: ZoneId): String =
        listOfNotNull(
            FocusTexts.timeRange(session, zone),
            if (session.isCountdown) tr("倒计时") else tr("正计时"),
            FocusTexts.completion(session.completionKind),
        ).joinToString(" · ")

    /** 调整框的步进上限与初值：`max(1, 时长 / 60)` 分钟（FocusView.swift:56-59）。 */
    fun maxAdjustMinutes(session: FocusStore.Session): Int = maxOf(1L, session.durationSeconds / 60).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /**
     * 调整框的「保存」可用：新时长比原时长短（FocusView.swift:74）。原时长是 60 的整数倍时初值就不可保存，必须先改小；
     * 有零头秒数时初值就能保存，效果是去掉零头。超过 24 小时的记录 Core 仍可能拒绝（A64，照 Mac）。
     */
    fun canSaveAdjustment(session: FocusStore.Session, minutes: Int): Boolean = minutes * 60L < session.durationSeconds

    /** 「原时长 %@；只能改短。」（FocusView.swift:67）。 */
    fun adjustFootnote(session: FocusStore.Session): String = tr("原时长 %@；只能改短。", FocusTexts.duration(session.durationSeconds))

    /** 删除确认的说明（FocusView.swift:33）。 */
    fun deleteMessage(session: FocusStore.Session): String =
        tr("「%@」%@。删除会同步到其他设备。", session.plainTitle, FocusTexts.duration(session.durationSeconds))
}
