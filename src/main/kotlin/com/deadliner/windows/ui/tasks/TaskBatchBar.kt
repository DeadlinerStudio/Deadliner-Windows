package com.deadliner.windows.ui.tasks

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.BatchBarCapsule
import com.deadliner.windows.ui.components.BatchBarDivider
import com.deadliner.windows.ui.components.BorderlessButton
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Archive
import io.github.composefluent.icons.regular.Checkmark
import io.github.composefluent.icons.regular.Delete

/**
 * 多选时底部的批量操作栏（Mac `batchBar`，`Features/Tasks/TaskListView.swift:206-235`）：
 * 全选 / 全不选 ｜ 完成 N、归档 N、删除 ｜ 取消。玻璃胶囊、高 44、距底 24；无边框按钮（强调色，删除为红色）。
 * 「完成」「归档」的数字只数状态允许的任务（可完成 = 进行中；可归档 = Core 状态机允许 MARK_ARCHIVE），为 0 时禁用且不带数字。
 *
 * 按钮文案照抄 Mac 的 key：「完成%@」「归档%@」，参数为空串或「 N」（英文译文是 "Completed %@"，Mac 的问题，见交接报告）。
 * 外壳与间距见 [BatchBarCapsule]（与灵感页共用）；无进出动画（Mac 没有给它 transition，勘误 10）。
 *
 * [busy]：上一批还在执行（Windows 逐项挂起到 db 线程；Mac 是同步循环，期间界面不响应），「完成」「归档」「删除」暂不可用。
 */
@Composable
fun BoxScope.TaskBatchBar(
    allSelected: Boolean,
    completable: Int,
    archivable: Int,
    selectedCount: Int,
    onToggleAll: () -> Unit,
    onComplete: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    busy: Boolean = false,
) {
    val t = LocalPalette.current
    BatchBarCapsule(
        Modifier
            .testTag(TaskTags.BATCH_BAR)
            .align(Alignment.BottomCenter)
            .padding(bottom = 24.dp),
    ) {
        BorderlessButton(if (allSelected) tr("全不选") else tr("全选"), onToggleAll)
        BatchBarDivider()
        BorderlessButton(
            tr("完成%@", if (completable == 0) "" else " $completable"),
            onComplete,
            enabled = completable > 0 && !busy,
            icon = Icons.Regular.Checkmark,
        )
        BorderlessButton(
            tr("归档%@", if (archivable == 0) "" else " $archivable"),
            onArchive,
            enabled = archivable > 0 && !busy,
            icon = Icons.Regular.Archive,
        )
        BorderlessButton(tr("删除"), onDelete, enabled = selectedCount > 0 && !busy, icon = Icons.Regular.Delete, color = t.error)
        BatchBarDivider()
        BorderlessButton(tr("取消"), onCancel)
    }
}
