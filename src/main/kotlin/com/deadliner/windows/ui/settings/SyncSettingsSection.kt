package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.core.Diagnostics
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.isWindows
import com.deadliner.windows.sync.LocalBackup
import com.deadliner.windows.sync.ProbeCheck
import com.deadliner.windows.sync.SyncController
import com.deadliner.windows.sync.SyncSettings
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormPickerRow
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.FormSecureFieldRow
import com.deadliner.windows.ui.components.FormTextFieldRow
import com.deadliner.windows.ui.components.FormToggleRow
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.icons.AppIcons
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkCircle
import io.github.composefluent.icons.filled.DismissCircle
import io.github.composefluent.icons.filled.Warning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files

@Composable
fun SyncSettingsSection(controller: SyncController, state: SettingsScreenState) {
    val scope = state.operationScope ?: rememberCoroutineScope()
    val t = LocalPalette.current
    val form = state.form
    FormGroup(
        header = tr("WebDAV 同步"),
        footer = tr("坚果云：地址填 https://dav.jianguoyun.com/dav/ 加上与手机相同的文件夹，密码使用「第三方应用管理」中生成的应用密码。同步文件与手机相同：<地址>/Deadliner/kmp-changelog-v1.json。"),
    ) {
        FormTextFieldRow(tr("服务器地址"), form.serverURL, { state.form = state.form.copy(serverURL = it) },
            placeholder = "https://dav.jianguoyun.com/dav/", enabled = !state.saving)
        FormDivider()
        FormTextFieldRow(tr("用户名"), form.username, { state.form = state.form.copy(username = it) },
            placeholder = tr("账号邮箱"), enabled = !state.saving)
        FormDivider()
        FormSecureFieldRow(tr("应用密码"), state.password, { state.password = it }, enabled = !state.saving,
            placeholder = if (controller.hasPassword) tr("已保存在钥匙串（留空则不修改）") else tr("第三方应用密码"))
        FormDivider()
        FormToggleRow(tr("启用同步"), form.enabled, { state.form = state.form.copy(enabled = it) }, enabled = !state.saving)
        FormDivider()
        FormRow(minHeight = FormButtonRowHeight) {
            state.message?.let { Text(it, Modifier.weight(1f), style = DeadlinerType.callout, color = t.onSurfaceVariant) }
                ?: Spacer(Modifier.weight(1f))
            StandardButton(if (state.probing) tr("检测中…") else tr("检测服务器"), {
                state.checkServer(scope, controller)
            }, enabled = !state.probing && form.validationError == null && (state.password.isNotEmpty() || controller.hasPassword), height = 24.dp)
            AccentButton(tr("保存"), {
                val password = state.password
                state.saving = true
                scope.launch {
                    try {
                        controller.save(form, password)
                        state.password = ""
                        state.form = controller.settings
                        state.message = if (controller.settings.enabled) tr("已保存，开始同步") else tr("已保存，同步已关闭")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        state.message = LocalBackup.describe(e)
                    } finally {
                        state.saving = false
                    }
                }
            }, enabled = !state.saving, height = 24.dp)
        }
    }
    if (state.checks.isNotEmpty()) ProbeResults(state.checks)
    SyncStatusGroup(controller, state)
}

@Composable
private fun ProbeResults(checks: List<ProbeCheck>) {
    val t = LocalPalette.current
    val system = Tokens.SystemColors.of(t.isDark)
    FormGroup(header = tr("检测结果")) {
        checks.forEachIndexed { index, check ->
            if (index != 0) FormDivider()
            val (icon, color) = when (check.state) {
                ProbeCheck.State.OK -> Icons.Filled.CheckmarkCircle to system.green
                ProbeCheck.State.WARNING -> Icons.Filled.Warning to system.orange
                ProbeCheck.State.FAILED -> Icons.Filled.DismissCircle to system.red
            }
            FormRow(Modifier.padding(vertical = 3.dp)) {
                Icon(icon, null, Modifier.size(16.dp), color)
                Text(check.title, style = DeadlinerType.body, color = color)
                Text(check.detail, Modifier.weight(1f), style = DeadlinerType.body, color = t.onSurfaceVariant, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun SyncStatusGroup(controller: SyncController, state: SettingsScreenState) {
    val scope = state.operationScope ?: rememberCoroutineScope()
    val t = LocalPalette.current
    val zone = LocalClock.current.zone
    val system = Tokens.SystemColors.of(t.isDark)
    val status = controller.status
    FormGroup(header = tr("同步状态")) {
        HelpTooltip(tr("应用在后台或只开着菜单栏时的同步间隔；在前台时会在修改后和每分钟自动同步")) {
            FormPickerRow(tr("后台同步"), SyncSettings.INTERVAL_OPTIONS.map { Segment(it.first, it.second) },
                controller.settings.backgroundInterval, { value ->
                    try {
                        controller.setBackgroundInterval(value)
                    } catch (e: Exception) {
                        state.message = LocalBackup.describe(e)
                    }
                })
        }
        FormDivider()
        val (text, icon) = when (status) {
            SyncStatus.Disabled -> tr("同步未启用") to AppIcons.syncDisabled
            SyncStatus.BackingUp -> tr("正在备份云端数据…") to AppIcons.syncing
            SyncStatus.AwaitingConfirmation -> tr("等待确认：云端没有找到同步文件") to AppIcons.syncAwaiting
            SyncStatus.Idle -> tr("等待同步") to AppIcons.syncing
            SyncStatus.Syncing -> tr("正在同步…") to AppIcons.syncing
            is SyncStatus.Succeeded -> tr("上次同步：%@", TimeFormats.shortTime(status.at.atZone(zone))) to AppIcons.syncSucceeded
            is SyncStatus.Failed -> tr("同步失败：%@", status.message) to AppIcons.syncFailed
        }
        val color = when (status) {
            SyncStatus.AwaitingConfirmation -> system.orange
            is SyncStatus.Failed -> system.red
            is SyncStatus.Succeeded -> system.green
            else -> t.onSurfaceVariant
        }
        FormRow(minHeight = FormButtonRowHeight) {
            Icon(icon, null, Modifier.size(16.dp), color)
            Text(text, Modifier.weight(1f), style = DeadlinerType.body, color = color)
            StandardButton(tr("立即同步"), controller::syncNow, enabled = status != SyncStatus.Disabled && !status.isBusy, height = 24.dp)
        }
        controller.log.take(8).forEach { entry ->
            FormDivider()
            val detail = when {
                !entry.succeeded -> entry.message ?: tr("失败")
                entry.applied > 0 -> tr("成功，合并了 %lld 项云端修改", entry.applied)
                else -> tr("成功")
            }
            FormRow {
                Text(TimeFormats.dateTimeWithSeconds(entry.date.atZone(zone)), style = DeadlinerType.callout, color = t.onSurface)
                Text(detail, Modifier.weight(1f), style = DeadlinerType.callout, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                    color = if (entry.succeeded || entry.message == SyncController.transientMessage) t.onSurfaceVariant else system.red)
            }
        }
        controller.lastBackup?.let { file ->
            FormDivider()
            FormLabeledRow(tr("启用前的云端备份")) {
                SelectionContainer { Text(file.fileName.toString(), style = DeadlinerType.callout, color = t.onSurfaceVariant) }
            }
        }
        FormDivider()
        HelpTooltip(tr("同步与数据层的运行记录，排查问题时可以发给开发者；不含任务内容和密码")) {
            FormRow(minHeight = FormButtonRowHeight) {
                Text(tr("诊断日志"), Modifier.weight(1f), style = DeadlinerType.callout, color = t.onSurfaceVariant)
                StandardButton(tr("在访达中显示"), {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val directory = Files.createDirectories(Diagnostics.directory(AppPaths.root()))
                                if (isWindows) ProcessBuilder("explorer.exe", "/select,", directory.toString()).start()
                                else ProcessBuilder("open", "-R", directory.toString()).start()
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            state.message = LocalBackup.describe(e)
                        }
                    }
                }, height = 24.dp)
            }
        }
    }
}
