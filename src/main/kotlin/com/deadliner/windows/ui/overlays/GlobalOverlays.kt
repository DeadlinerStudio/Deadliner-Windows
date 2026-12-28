package com.deadliner.windows.ui.overlays

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole

/**
 * 整窗浮层（不缩放，叠在侧栏与页面之上）：完成彩带（`CelebrationOverlay`）、撤销完成条（Mac `DeadlinerApp.swift:389-407`），
 * 以及专注冲突确认与「无法完成操作」提示（377-387、423-427）。
 * 弹窗经 ModalLayer 画在最上层。
 */
@Composable
fun GlobalOverlays(model: AppModel) {
    val revision by model.settings.revision.collectAsState()
    val celebrationEnabled = remember(revision) { model.settings.boolean(Tokens.Celebration.storageKey, Tokens.Celebration.default) }
    Box(Modifier.fillMaxSize()) {
        CelebrationOverlay(model.celebration, celebrationEnabled)
        UndoCompletionBar(model.undoCompletion, onUndo = { model.undoLastCompletion() })
    }

    // 专注冲突：任务正在专注计时、又要改变它的状态时，确认后先结束并保存这次专注，再执行原操作。
    var timerConflictError by remember { mutableStateOf<String?>(null) }
    val conflict = model.timerConflict
    if (conflict != null) {
        ConfirmDialog(
            title = tr("「%@」正在专注计时", conflict.title),
            message = tr("会先结束并保存这次专注，再执行刚才的操作。"),
            buttons = listOf(
                DialogButton(tr("结束专注并继续"), DialogButtonRole.DEFAULT) {
                    model.resolveTimerConflict(conflict) { message -> timerConflictError = message }
                },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { model.timerConflict = null },
        )
    }
    val error = timerConflictError
    if (error != null) {
        AlertDialog(tr("无法完成操作"), error, onDismissRequest = { timerConflictError = null })
    }
}
