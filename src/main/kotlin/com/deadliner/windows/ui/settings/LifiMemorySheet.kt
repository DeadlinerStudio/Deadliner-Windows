package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.domain.memory.MemoryFragment
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.LifiMemoryStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 500 × 560 sheet titled 「记忆管理」. Mac's confirmation-placement 「完成」 is the bottom-right footer button on Windows
 * (spec 08 §0), like the other sheets that port ToolbarItem(.confirmationAction). The screenshots render this same frame.
 */
@Composable
internal fun LifiMemoryFrame(onDone: () -> Unit, enabled: Boolean, content: @Composable ColumnScope.() -> Unit) {
    DeadlinerSheet(tr("记忆管理"), onDone, width = 500.dp, height = 560.dp, onPrimary = onDone,
        footer = { AccentButton(tr("完成"), onDone, enabled = enabled, minWidth = DialogButtonMinWidth) }, content = content)
}

@Composable
internal fun LifiMemorySheet(store: LifiMemoryStore, onDismiss: () -> Unit) {
    var snapshot by remember(store) { mutableStateOf<LifiMemoryStore.Snapshot?>(null) }
    var profile by remember(store) { mutableStateOf("") }
    var editing by remember { mutableStateOf<MemoryFragment?>(null) }
    var clearing by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun apply(value: LifiMemoryStore.Snapshot) {
        snapshot = value
        profile = value.profile
    }

    suspend fun perform(action: suspend () -> LifiMemoryStore.Snapshot, onSuccess: () -> Unit = {}) {
        if (busy) return
        busy = true
        error = null
        try {
            apply(action())
            onSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = tr("操作失败")
        } finally {
            busy = false
        }
    }

    LaunchedEffect(store) { perform(store::load) }
    val ready = snapshot != null && !busy
    // 快速按 Esc 时，焦点可能仍在上一层（新卡片在下一帧请求焦点）。
    val dismiss = {
        if (!busy) when {
            editing != null -> { editing = null; error = null }
            clearing != null -> clearing = null
            else -> onDismiss()
        }
    }
    LifiMemoryFrame(dismiss, enabled = !busy) {
        GroupedForm(Modifier.fillMaxSize()) {
            if (editing == null) error?.let { message ->
                FormGroup {
                    FormRow {
                        Text(message, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = DeadlinerType.caption, color = LocalPalette.current.error)
                        StandardButton(tr("重试"), { scope.launch { perform(store::load) } }, height = 24.dp)
                    }
                }
            }
            LifiMemoryGroups(snapshot, profile, { profile = it }, ready,
                onSaveProfile = {
                    val text = profile
                    // Mac 保留正在编辑的原文，写入时才去掉首尾空白。
                    scope.launch { perform({ store.saveProfile(text) }) { profile = text } }
                },
                onEdit = { editing = it },
                onDelete = { uid -> scope.launch { perform({ store.delete(uid) }) } },
                onClear = { clearing = snapshot?.fragments?.map { it.uid } })
        }
    }

    editing?.let { fragment ->
        LifiFragmentEditor(fragment, busy, error, onDismiss = {
            if (!busy) { editing = null; error = null }
        }, onSave = { text ->
            scope.launch { perform({ store.edit(fragment.uid, text) }) { editing = null } }
        })
    }
    clearing?.let { visibleIds ->
        LifiClearDialog(onDismiss = { clearing = null }, onClear = { scope.launch { perform({ store.clear(visibleIds) }) } })
    }
}

@Composable
internal fun LifiMemoryGroups(
    snapshot: LifiMemoryStore.Snapshot?,
    profile: String,
    onProfile: (String) -> Unit,
    ready: Boolean,
    onSaveProfile: () -> Unit,
    onEdit: (MemoryFragment) -> Unit,
    onDelete: (String) -> Unit,
    onClear: () -> Unit,
) {
    val t = LocalPalette.current
    val fragments = snapshot?.fragments.orEmpty()
    val label = tr("用户画像")
    FormGroup(header = label, footer = tr("画像用于给 Lifi 提供稳定的偏好与背景，建议控制在几百字以内。")) {
        LifiFormEditor(label, profile, onProfile, height = 90.dp, enabled = ready)
        FormDivider()
        FormRow(minHeight = 44.dp) {
            Spacer(Modifier.weight(1f))
            StandardButton(tr("保存画像"), onSaveProfile, enabled = ready && profile != snapshot?.profile, height = 24.dp)
        }
    }
    FormGroup(header = tr("碎片记忆（%lld）", fragments.size),
        footer = tr("建议把碎片记忆写成可复用的事实、偏好或约束，避免情绪化的长文本。")) {
        if (fragments.isEmpty()) FormRow {
            Text(tr("暂无碎片记忆"), style = DeadlinerType.body, color = t.onSurfaceVariant)
        }
        fragments.forEachIndexed { index, fragment ->
            if (index > 0) FormDivider()
            FormRow {
                SelectionContainer(Modifier.weight(1f).alignByBaseline().padding(vertical = 8.dp)) {
                    Text(fragment.content, style = DeadlinerType.body, color = t.onSurface)
                }
                PlainTextButton(tr("编辑"), LocalControlAccent.current, { onEdit(fragment) }, Modifier.alignByBaseline(), enabled = ready)
                PlainTextButton(tr("删除"), t.error, { onDelete(fragment.uid) }, Modifier.alignByBaseline(), enabled = ready)
            }
        }
    }
    FormGroup {
        FormRow(minHeight = 44.dp) {
            DestructiveButton(tr("清空所有记忆"), onClear, Modifier.height(24.dp), enabled = ready && (fragments.isNotEmpty() || profile.isNotEmpty()))
        }
    }
}

@Composable
internal fun LifiFragmentEditor(fragment: MemoryFragment, busy: Boolean, error: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember(fragment.uid) { mutableStateOf(fragment.content) }
    val save = { if (!busy) onSave(text) }
    val title = tr("编辑碎片记忆")
    DeadlinerSheet(title, onDismiss, width = 420.dp, height = 260.dp, primaryEnabled = !busy, onPrimary = save, footer = {
        StandardButton(tr("取消"), onDismiss, enabled = !busy)
        Spacer(Modifier.weight(1f))
        AccentButton(tr("保存"), save, enabled = !busy)
    }) {
        GroupedForm(Modifier.fillMaxSize()) {
            FormGroup { LifiFormEditor(title, text, { text = it }, 120.dp, enabled = !busy) }
            if (error != null) FormCaptionRow(error, color = LocalPalette.current.error)
        }
    }
}

@Composable
internal fun LifiClearDialog(onDismiss: () -> Unit, onClear: () -> Unit) {
    ConfirmDialog(tr("确认清空所有记忆？"), tr("这会清空用户画像和所有碎片记忆，且不可恢复。启用同步后也会同步到其他设备。"),
        buttons = listOf(DialogButton(tr("清空"), DialogButtonRole.DESTRUCTIVE, onClick = onClear), DialogButton(tr("取消"), DialogButtonRole.CANCEL)),
        onDismissRequest = onDismiss)
}

