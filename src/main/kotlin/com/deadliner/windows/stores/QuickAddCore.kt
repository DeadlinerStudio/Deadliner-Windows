package com.deadliner.windows.stores

import com.deadliner.domain.quickadd.QuickAddParser
import com.deadliner.domain.quickadd.QuickAddProposal
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.share.TaskShareLink
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * 快速添加里的 Core 调用与提案 → 草稿（Mac `Features/Lifi/QuickAddSheet.swift:95-101`、`LifiSettings.swift:62-79, 100-140`）。
 * 直接用 Core 的 [QuickAddProposal] 当界面模型：它的前 12 个字段与 Mac `LifiDrafts.QuickProposal` 的默认值完全相同，
 * 多出的 `recognitionState` Mac 不用（core-api §1.8）。
 * 本地识别是纯正则（不碰库、不联网），可以在 EDT 上同步调用。AI 识别属 06 号规格。
 */
object QuickAddCore {
    const val TASK = "TASK"
    const val HABIT = "HABIT"

    /** Mac 用 `decodeIfPresent ?? 默认值`：字段缺失或为 null 都取默认值；其他字段忽略。 */
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /**
     * 本地规则识别：输入去首尾空白（含换行）后为空 → null。走 `parseJson` 而不是 `parse`，以保留 Core 的异常兜底
     * （「识别暂不可用…」，core-api §5 第 3 条），再按 Mac 的规则解码；解码失败为 null（Mac `try?`）。
     * [now] 只给测试固定时刻用：走 Core 的 `parse(…, now, tz)`，出错时仍回到 `parseJson` 的兜底。
     */
    fun parse(text: String, kind: String, zone: ZoneId = ZoneId.systemDefault(), now: Instant? = null): QuickAddProposal? {
        val input = text.trimSwift()
        if (input.isEmpty()) return null
        val parser = QuickAddParser()
        val encoded = if (now == null) {
            parser.parseJson(input, kind, zone.id)
        } else {
            try {
                @Suppress("DEPRECATION")
                parser.parse(input, kind, kotlinx.datetime.Instant.fromEpochMilliseconds(now.toEpochMilli()), TimeZone.of(zone.id)).toJson()
            } catch (e: Exception) {
                parser.parseJson(input, kind, zone.id)
            }
        }
        return decode(encoded)
    }

    /** 解码 Core 的提案 JSON（本地识别与 AI 识别的结果都是它）。 */
    fun decode(text: String): QuickAddProposal? = try {
        json.decodeFromString(QuickAddProposal.serializer(), text)
    } catch (e: Exception) {
        null
    }

    /** 「展开完整表单」时没有提案用的空提案（Mac 解码 `{"kind":"<kind>","title":""}`）。 */
    fun empty(kind: String): QuickAddProposal = QuickAddProposal(kind = kind)

    fun isHabit(proposal: QuickAddProposal): Boolean = proposal.kind.uppercase(Locale.ROOT) == HABIT

    /**
     * 提案下方的提示（QuickAddSheet.swift:100）：Core 的 message 非空时原样显示（Core 写死的中文，不查表，英文界面也是中文）；
     * 否则需要 AI 时显示本地化的「这句话比较复杂…」；都不是为 null。
     */
    fun message(proposal: QuickAddProposal?): String? {
        val p = proposal ?: return null
        return when {
            p.message.isNotEmpty() -> p.message
            p.needsAI -> tr("这句话比较复杂，可以用 AI 识别或展开补充")
            else -> null
        }
    }

    /** 任务草稿（新建）：标题去首尾空白，备注原样，截止按 [parseDue]，其余默认（快速添加的任务没有开始时间）。 */
    fun taskDraft(proposal: QuickAddProposal, zone: ZoneId = ZoneId.systemDefault()): TaskDraft =
        TaskDraft(title = proposal.title.trimSwift(), note = proposal.note, dueAt = parseDue(proposal.dueAt, zone))

    /**
     * AI 与规则识别的时间格式（LifiSettings.swift:62-71）：`yyyy-MM-dd HH:mm`、`yyyy-MM-ddTHH:mm[:ss]`，或只有日期（当天 23:59）。
     * 去首尾空白 → 空格换 `T` → 前 19 个字按分享链接的 [TaskShareLink.parseLocal] 读；读不出时按 `-` 拆出恰好 3 个整数 →
     * 那天 23:59:00；否则 null。
     */
    fun parseDue(text: String?, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val trimmed = text?.trimSwift()
        if (trimmed.isNullOrEmpty()) return null
        val normalized = trimmed.replace(" ", "T")
        TaskShareLink.parseLocal(SwiftText.graphemePrefix(normalized, 19), zone)?.let { return it }
        val parts = SwiftText.split(normalized, '-').mapNotNull(SwiftText::parseInt)
        if (parts.size == 3) return TaskShareLink.lenientLocal(parts[0], parts[1], parts[2], 23, 59, 0, zone)
        return null
    }
}
