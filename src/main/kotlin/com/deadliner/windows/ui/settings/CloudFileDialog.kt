package com.deadliner.windows.ui.settings

import androidx.compose.runtime.Composable
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.sync.SyncController
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole

/** Two independent settings windows may show this dialog; the controller accepts the first answer only. */
@Composable
fun CloudFileDialog(controller: SyncController, state: SettingsScreenState? = null) {
    if (controller.status != SyncStatus.AwaitingConfirmation) return
    val prompt = controller.confirmation ?: return
    ConfirmDialog(
        title = tr("云端没有找到同步文件"),
        message = tr(
            "在 %@ 没有找到同步文件。\n\n如果手机已经在使用同步，通常是服务器地址不一致（例如少了一层文件夹）。请对照手机「云与同步 → WebDAV」中的地址。\n\n只有这是第一台开始同步的设备时，才选择「新建同步文件」。",
            prompt.account.remoteFileURL,
        ),
        buttons = listOf(
            DialogButton(tr("新建同步文件")) { controller.confirmCreatingRemoteFile(prompt) },
            DialogButton(tr("先检查地址"), DialogButtonRole.CANCEL) {
                if (controller.confirmation !== prompt) return@DialogButton
                controller.cancelPendingSync(prompt)
                state?.form = controller.settings
                state?.message = if (controller.status == SyncStatus.Disabled) tr("同步已关闭，请确认服务器地址与手机一致")
                    else (controller.status as? SyncStatus.Failed)?.message
            },
        ),
        onDismissRequest = {},
    )
}
