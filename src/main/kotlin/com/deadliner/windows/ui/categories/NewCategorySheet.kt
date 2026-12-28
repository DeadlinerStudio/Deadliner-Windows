package com.deadliner.windows.ui.categories

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.ui.components.DeadlinerSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun NewCategorySheet(commands: CategoryCommands, onCreated: (id: String) -> Unit, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val nameFocus = remember { FocusRequester() }
    var form by remember { mutableStateOf(CategoryForm()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    fun close() { closed = true; onCancel() }
    fun save() {
        if (closed || busy || !form.isValid) return
        busy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val id = commands.create(form.name, form.iconKey, form.colorHex)
                if (isActive && !closed) { closed = true; onCreated(id) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: tr("操作失败") }
            finally { busy = false }
        }
    }
    DeadlinerSheet(tr("新建分类"), ::close, width = 480.dp, height = 560.dp, initialFocus = nameFocus,
        primaryEnabled = !busy && form.isValid, onPrimary = ::save,
        footer = { CategorySaveButtons(::close, ::save, !busy && form.isValid) }) {
        CategoryFormView(form, { if (!busy) form = it }, errorMessage = error, nameFocus = nameFocus)
    }
}
