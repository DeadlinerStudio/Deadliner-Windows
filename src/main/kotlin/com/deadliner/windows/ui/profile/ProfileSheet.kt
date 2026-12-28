package com.deadliner.windows.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.FileFilter
import com.deadliner.windows.stores.ProfileStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.*
import kotlinx.coroutines.launch

@Composable
fun ProfileSheetHost(model: AppModel) {
    if (model.profileSheetOpen) ProfileSheet(model, onDismiss = { model.profileSheetOpen = false })
}

@Composable
fun ProfileSheet(model: AppModel, onDismiss: () -> Unit) {
    val nickname by model.profile.nickname.collectAsState()
    val avatar by model.profile.avatar.collectAsState()
    var draft by remember { mutableStateOf(nickname) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val t = LocalPalette.current

    fun update(closeAfter: Boolean, change: ProfileStore.() -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            var succeeded = true
            val job = model.changeProfile(onError = { message ->
                succeeded = false
                error = message
            }, change = change)
            job.join()
            busy = false
            if (succeeded && !job.isCancelled && closeAfter) onDismiss()
        }
    }

    val save = { val value = draft; update(true) { setNickname(value) } }
    val dismiss = { if (!busy) onDismiss() }
    DeadlinerSheet(title = null, onDismissRequest = dismiss, width = 380.dp, primaryEnabled = !busy, onPrimary = save) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(tr("个人资料"), style = DeadlinerType.headline, color = t.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatar(nickname, 64.dp, image = avatar)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StandardButton(tr("选择头像…"), onClick = {
                        model.fileDialogs.open(FileFilter.images())?.let { path -> update(false) { setAvatar(path) } }
                    }, enabled = !busy, height = 24.dp)
                    if (avatar != null) BorderlessButton(tr("移除头像"), { update(false) { removeAvatar() } },
                        enabled = !busy, color = t.error, height = 24.dp)
                }
            }
            val label = tr("昵称")
            DeadlinerTextField(draft, { draft = it }, Modifier.width(280.dp).semantics { contentDescription = label },
                placeholder = label, enabled = !busy, onSubmit = save)
            Text(tr("昵称会同步到其他设备；头像只保存在这台 Mac 上。"), style = DeadlinerType.caption, color = t.onSurfaceVariant)
            error?.let { Text(it, style = DeadlinerType.caption, color = t.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                StandardButton(tr("取消"), dismiss, enabled = !busy)
                AccentButton(tr("保存"), save, enabled = !busy)
            }
        }
    }
}

