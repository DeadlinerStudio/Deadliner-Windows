package com.deadliner.windows.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.deadliner.windows.cli.*
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.*

@Composable
fun CliTasksWindow(model: AppModel, prefs: AppearancePrefs) {
    val state = rememberWindowState(size = DpSize(620.dp, 440.dp), position = WindowPosition(Alignment.Center))
    val close = { model.cliTasksWindowOpen = false }
    Window(onCloseRequest = close, state = state, title = tr("CLI 任务（只读）"),
        onKeyEvent = { CommandShortcuts.handle(it, model, close) }) {
        MinimumContentSize(460, 260)
        BringToFrontOn(model.cliTasksWindowActivation)
        DeadlinerTheme(prefs, applyFontPreference = false) { CliTasksContent(remember { CliTasksState() }, LocalCliTransport) }
    }
}

@Composable
internal fun CliTasksContent(state: CliTasksState, transport: CliTransport) {
    val t = LocalPalette.current
    val selected = state.connection
    LaunchedEffect(selected, transport) { if (selected != null) state.observe(selected, transport) }
    Column(Modifier.fillMaxSize().background(t.pageBg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (selected == null) {
            Text(tr("在终端运行 deadliner serve，粘贴连接码以查看 CLI 任务。"), style = DeadlinerType.body, color = t.onSurface)
            val label = tr("连接码")
            DeadlinerTextField(state.code, { state.code = it }, Modifier.fillMaxWidth().semantics { contentDescription = label },
                placeholder = label, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                onPreviewKey = ::isCopyOrCut, onSubmit = state::connect)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentButton(tr("连接"), state::connect)
                StandardButton(tr("尝试自动启动"), state::autoConnect)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeadlinerTextField(state.search, { state.search = it }, Modifier.weight(1f), placeholder = tr("搜索标题或备注"))
                StandardButton(tr("断开"), state::disconnect)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).background(t.cardBase)) {
                items(state.filtered) { row ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(row.title, Modifier.weight(1f), style = DeadlinerType.headline, color = t.onSurface)
                            Text(row.statusText, style = DeadlinerType.body, color = t.onSurfaceVariant)
                        }
                        if (row.note.isNotEmpty()) SelectionContainer { Text(row.note, style = DeadlinerType.body, color = t.onSurface) }
                        row.dueAt?.let { Text("${tr("截止")}  $it", style = DeadlinerType.caption, color = t.onSurfaceVariant) }
                    }
                    HorizontalDivider(color = t.semantic.separatorColor)
                }
            }
        }
        if (state.status.isNotEmpty()) Text(state.status, style = DeadlinerType.caption, color = t.onSurfaceVariant)
    }
}
