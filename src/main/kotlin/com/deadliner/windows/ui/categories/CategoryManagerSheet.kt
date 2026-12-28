package com.deadliner.windows.ui.categories

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.*
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Add
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@Composable
fun CategoryManagerSheet(commands: CategoryCommands, onClose: () -> Unit, onExited: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val nameFocus = remember { FocusRequester() }
    var categories by remember { mutableStateOf(emptyList<CategoryItem>()) }
    var form by remember { mutableStateOf<CategoryForm?>(null) }
    var pendingDelete by remember { mutableStateOf<CategoryItem?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                action()
                categories = commands.list()
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: tr("操作失败") }
            finally { busy = false }
        }
    }
    LaunchedEffect(commands) { perform {} }
    fun back() {
        if (form == null) onClose() else form = null
    }
    fun save() {
        val value = form ?: return
        if (!value.isValid) return
        perform {
            if (value.id == null) commands.create(value.name, value.iconKey, value.colorHex)
            else commands.update(value.id, value.name, value.iconKey, value.colorHex)
            form = null
        }
    }
    val editing = form
    val enabled = editing?.let { it.isValid && !busy } ?: true
    DeadlinerSheet(title = tr(if (editing == null) "管理分类" else if (editing.id == null) "新建分类" else "编辑分类"),
        onDismissRequest = ::back, width = 480.dp, height = 560.dp, onExited = onExited,
        pageKey = editing != null, initialFocus = if (editing != null) nameFocus else null,
        primaryEnabled = enabled, onPrimary = if (editing == null) onClose else ::save,
        headerActions = {
            if (editing == null) CommandBarButton(Icons.Regular.Add, tr("新建分类"), { form = CategoryForm() }, enabled = !busy)
        },
        footer = {
            if (editing != null) CategorySaveButtons(::back, ::save, enabled)
            else AccentButton(tr("完成"), onClose, minWidth = DialogButtonMinWidth)
        }) {
        if (editing != null) {
            // 同 Mac（CategoryManagerSheet.swift:25，A71 按推荐 a）：表单里不显示错误，保存失败的原因只写进列表脚注。
            CategoryFormView(editing, { if (!busy) form = it }, nameFocus = nameFocus)
        } else {
            GroupedForm(Modifier.fillMaxSize()) {
                CategoryManagerList(categories, error, { form = CategoryForm.from(it) }, { pendingDelete = it },
                    { perform { commands.restorePresets() } }, !busy)
            }
        }
    }
    pendingDelete?.let { item ->
        ConfirmDialog(tr("删除分类「%@」？", item.name), tr("使用这个分类的任务会变成无分类。启用同步后，删除也会同步到手机。"),
            listOf(DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { perform { commands.delete(item.id) } },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL)), { pendingDelete = null })
    }
}

@Composable
fun CategoryManagerList(
    categories: List<CategoryItem>,
    errorMessage: String?,
    onEdit: (CategoryItem) -> Unit,
    onDelete: (CategoryItem) -> Unit,
    onRestorePresets: () -> Unit,
    enabled: Boolean = true,
) {
    val t = LocalPalette.current
    FormGroup(footer = errorMessage, footerColor = t.error) {
        categories.forEachIndexed { index, item ->
            if (index > 0) FormDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = FormMetrics.rowPadding),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CategoryCircle(item)
                Text(item.name, Modifier.weight(1f), color = t.onSurface, style = DeadlinerType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PlainTextButton(tr("编辑"), t.onSurfaceVariant, { onEdit(item) }, enabled = enabled)
                PlainTextButton(tr("删除"), t.error, { onDelete(item) }, enabled = enabled)
            }
        }
    }
    FormGroup { FormRow(minHeight = 44.dp) { FormPushButton(tr("恢复预设分类"), onRestorePresets, enabled = enabled) } }
}
