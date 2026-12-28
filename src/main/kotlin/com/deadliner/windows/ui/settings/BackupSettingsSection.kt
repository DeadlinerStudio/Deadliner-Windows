package com.deadliner.windows.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.FileFilter
import com.deadliner.windows.sync.LocalBackup
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.StandardButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files

@Composable
fun BackupSettingsSection(model: AppModel, state: SettingsScreenState) {
    val scope = state.operationScope ?: rememberCoroutineScope()
    val owner = LocalSettingsOwnerWindow.current
    fun perform(exporting: Boolean = false, action: suspend () -> Unit) {
        if (state.backupBusy) return
        state.backupBusy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = LocalBackup.describe(e)
                state.backupMessage = if (exporting) tr("导出失败：%@", detail) else detail
            } finally {
                state.backupBusy = false
            }
        }
    }

    FormGroup(
        header = tr("备份"),
        footer = tr("导出全部任务、习惯、分类与专注记录，格式与手机端一致。导入会替换这台 Mac 上的全部数据，导入前自动保存一份当前数据。"),
    ) {
        FormLabeledButtonRow(tr("导出备份")) {
            StandardButton(tr("导出…"), {
                val path = model.fileDialogs.save(LocalBackup.suggestedFileName(), FileFilter.json(), "json", owner)
                if (path != null) perform(exporting = true) {
                    withContext(CoreDispatchers.db) { model.localBackup.export(path) }
                    state.backupMessage = tr("已导出到 %@", path.toAbsolutePath().toString())
                }
            }, enabled = !state.backupBusy, height = 24.dp)
        }
        FormDivider()
        FormLabeledButtonRow(tr("导入备份")) {
            StandardButton(tr("导入…"), {
                val path = model.fileDialogs.open(FileFilter.json(), owner)
                if (path != null) perform {
                    val raw = withContext(Dispatchers.IO) { LocalBackup.check(Files.readAllBytes(path)) }
                    state.pendingImport = PendingImport(path.fileName.toString(), raw)
                }
            }, enabled = !state.backupBusy, height = 24.dp)
        }
        state.backupMessage?.let {
            FormDivider()
            FormCaptionRow(it)
        }
    }
    state.pendingImport?.let { pending ->
        ConfirmDialog(
            title = tr("用「%@」替换这台 Mac 上的全部数据？", pending.fileName),
            message = tr("导入前会把当前数据自动保存到本机。\n\n启用同步时，导入不会删除手机或云端的数据：下次同步会按修改时间合并，云端较新的内容会保留。"),
            buttons = listOf(
                DialogButton(tr("导入并替换"), DialogButtonRole.DESTRUCTIVE) {
                    perform {
                        val safety = model.importBackup(pending.raw).await()
                        state.backupMessage = tr("已导入。原来的数据保存在 %@", safety.toAbsolutePath().toString())
                    }
                },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { state.pendingImport = null },
        )
    }
}
