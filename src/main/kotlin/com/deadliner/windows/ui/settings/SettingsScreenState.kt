package com.deadliner.windows.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.sync.ProbeCheck
import com.deadliner.windows.sync.SyncSettings
import com.deadliner.windows.sync.SyncController
import com.deadliner.windows.i18n.tr
import java.awt.Window

/** 选好、等确认的备份文件（Mac `PendingImport`，SettingsView.swift:81-85）。 */
data class PendingImport(val fileName: String, val raw: String)

/**
 * 整个设置界面的状态（Mac `SettingsView` 的 `@State`，SettingsView.swift:68-86；gaps G5）：切换分类时保留，离开设置页、关掉设置窗口后清空。
 * 在设置的根（`SettingsWindow`、`SettingsPage`）各 [rememberSettingsScreenState] 一份，互不相干。只在 EDT 上访问。
 */
@Stable
class SettingsScreenState(syncSettings: SyncSettings, internal val operationScope: CoroutineScope? = null) {
    // 同步（U1）

    /** 表单里正在改的设置；还没按「保存」的不生效（「后台同步」除外）。 */
    private var currentForm by mutableStateOf(syncSettings)
    var form: SyncSettings
        get() = currentForm
        set(value) {
            if (value.serverURL != currentForm.serverURL || value.username != currentForm.username) {
                invalidateProbe()
                if (value.normalizedURL != currentForm.normalizedURL || value.username != currentForm.username) {
                    enteredPassword = ""
                }
            }
            currentForm = value
        }

    /** 刚输入的应用密码；已保存的从不回填，空表示沿用。 */
    private var enteredPassword by mutableStateOf("")
    var password: String
        get() = enteredPassword
        set(value) {
            if (value != enteredPassword) invalidateProbe()
            enteredPassword = value
        }

    /** 「保存」的结果说明。 */
    var message by mutableStateOf<String?>(null)

    /** 「检测服务器」的结果。 */
    var checks by mutableStateOf<List<ProbeCheck>>(emptyList())
        private set
    private var probe by mutableStateOf<Job?>(null)
    val probing get() = probe != null
    var saving by mutableStateOf(false)

    private fun invalidateProbe() {
        checks = emptyList()
        val previous = probe
        probe = null
        previous?.cancel()
    }

    /** Results belong to one set of connection fields. Never retain a copy of the secret for comparison. */
    internal fun checkServer(scope: CoroutineScope, controller: SyncController) {
        if (probing) return
        val account = form
        val secret = password
        checks = emptyList()
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = controller.probe(account, secret)
                if (probe === coroutineContext[Job]) checks = result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (probe === coroutineContext[Job]) message = tr("无法连接服务器")
            } finally {
                if (probe === coroutineContext[Job]) probe = null
            }
        }
        probe = request
        request.start()
    }

    // 备份（U2）

    /** 最近一次导出 / 导入的结果说明。 */
    var backupMessage by mutableStateOf<String?>(null)
    var pendingImport by mutableStateOf<PendingImport?>(null)

    /** 正在导出或导入：两个按钮都不能点。 */
    var backupBusy by mutableStateOf(false)

    // 通知（U3）

    /** 系统没有允许通知（`NotificationPort.isDenied`）：显示「打开 Windows 设置」那一行。 */
    var notificationsDenied by mutableStateOf(false)
}

@Composable
fun rememberSettingsScreenState(model: AppModel): SettingsScreenState {
    val scope = rememberCoroutineScope()
    return remember(model, scope) { SettingsScreenState(model.sync.settings, scope) }
}

/**
 * 设置所在的窗口：系统对话框（文件、选色）以它为 owner（`FileDialogs.save/open`、`ColorDialogs.pick` 的 `owner`）。
 * 独立设置窗口提供自己；主窗口的设置页不提供，null 即用默认的主窗口。
 */
val LocalSettingsOwnerWindow = staticCompositionLocalOf<Window?> { null }
