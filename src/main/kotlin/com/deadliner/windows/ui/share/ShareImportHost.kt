package com.deadliner.windows.ui.share

import androidx.compose.runtime.Composable
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.HourCycle
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import java.time.Instant
import java.time.ZoneId

/**
 * 分享链接导入确认框的宿主（Mac `DeadlinerApp.swift:408-422`，`model.pendingShare`）：
 * - 解析成功：「检测到分享链接」+ [summary]，按钮「添加」（默认，Enter）/「取消」（Esc）。添加 → `acceptShare`：切到任务页、
 *   打开预填的新任务编辑器，保存后才写库；
 * - 解析失败：「无法导入分享链接」+ 原因，按钮「好」。
 * 关闭（任一按钮或 Esc）都清掉 `pendingShare`。
 */
@Composable
fun ShareImportHost(model: AppModel) {
    val share = model.pendingShare ?: return
    val draft = share.draft
    if (draft != null) {
        ConfirmDialog(
            title = tr("检测到分享链接"),
            message = ShareImportText.summary(draft),
            buttons = listOf(
                DialogButton(tr("添加"), DialogButtonRole.DEFAULT) { model.acceptShare(draft) },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { if (model.pendingShare?.id == share.id) model.pendingShare = null },
        )
    } else {
        AlertDialog(
            title = tr("无法导入分享链接"),
            message = share.error?.message,
            onDismissRequest = { if (model.pendingShare?.id == share.id) model.pendingShare = null },
        )
    }
}

/** 确认框的文字（不依赖界面，便于测试）。 */
object ShareImportText {
    /**
     * 导入前的确认文字（Mac `shareSummary`，`DeadlinerApp.swift:435-441`）：「任务名」、有截止时「截止：…」、
     * 有子任务时「N 个子任务」、最后「添加后会打开编辑窗口，保存后才会写入。」，换行连接。
     */
    fun summary(draft: TaskDraft, zone: ZoneId = ZoneId.systemDefault(), language: AppLanguage = Strings.language): String {
        val lines = mutableListOf("「${draft.title}」")
        draft.dueAt?.let { lines += tr("截止：%@", due(it, zone, language)) }
        if (draft.subtasks.isNotEmpty()) lines += tr("%lld 个子任务", draft.subtasks.size)
        lines += tr("添加后会打开编辑窗口，保存后才会写入。")
        return lines.joinToString("\n")
    }

    /**
     * `.dateTime.year().month().day().hour().minute()`（`DeadlinerApp.swift:438`，Foundation 实测）：「2026年12月9日 18:00」/
     * 「Dec 9, 2026 at 6:00 PM」；时分随系统 12/24 小时制，英文日期随系统地区（[TimeFormats.dateTime]）。
     */
    fun due(
        instant: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
        language: AppLanguage = Strings.language,
        cycle: HourCycle = TimeFormats.hourCycle(language),
    ): String = TimeFormats.dateTime(instant.atZone(zone), weekday = false, language, cycle)
}
