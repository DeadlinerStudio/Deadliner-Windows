package com.deadliner.windows.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.CommandBarButton
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronLeft

/** 主窗口设置导航。离开页面后返回卡片总览，独立设置窗口自行保留选中的分类。 */
@Composable
fun SettingsPage(model: AppModel) {
    var selected by remember(model) { mutableStateOf<SettingsCategory?>(null) }
    val screen = rememberSettingsScreenState(model)
    val revision by model.settings.revision.collectAsState()
    val request = remember(model, revision) { model.settings.string(SettingsCategory.OPEN_REQUEST_KEY) }
    LaunchedEffect(model, request) {
        model.settingsCategories.firstOrNull { it.storageValue == request }?.let {
            model.settings.putString(SettingsCategory.OPEN_REQUEST_KEY, "")
            selected = it
        }
    }

    val category = selected
    DisposableEffect(model, category) {
        val back: (() -> Unit)? = if (category == null) null else ({ selected = null })
        model.settingsBack = back
        onDispose { if (model.settingsBack === back) model.settingsBack = null }
    }

    SettingsPageContent(model, screen, category, onSelect = { selected = it })
    CloudFileDialog(model.sync, screen)
}

/** 卡片和详情共用与独立设置窗口相同的表单。 */
@Composable
internal fun SettingsPageContent(
    model: AppModel,
    screen: SettingsScreenState,
    category: SettingsCategory?,
    onSelect: (SettingsCategory?) -> Unit,
) {
    if (category == null) {
        PageScaffold(header = { PageHeader(Page.SETTINGS.title) }, atmosphereTone = LocalPalette.current.primary) {
            SettingsCardGrid(model, onOpen = onSelect)
        }
    } else {
        PageScaffold(header = {
            PageHeader(category.title, leading = {
                CommandBarButton(Icons.Regular.ChevronLeft, tr("nav.back"), { onSelect(null) }, height = 28.dp, minWidth = 28.dp)
            })
        }) { SettingsDetail(category, model, screen) }
    }
}
