package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.GroupedForm

/**
 * 一个分类的整页表单（Mac `SettingsView.detail(_:)`，SettingsView.swift:186-195）：分类头 + 该分类的各个分组。设置窗口和主窗口的设置页共用。
 * 表单最宽 680、居中（窗口布局只有 609 宽，没有边距）。换分类时整个重建（Mac `.id(category)`）：滚动回到顶部，折叠行收起。
 */
@Composable
fun SettingsDetail(item: SettingsCategory, model: AppModel, state: SettingsScreenState, modifier: Modifier = Modifier) {
    key(item) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val inset = ((maxWidth - SettingsContentMaxWidth) / 2).coerceAtLeast(0.dp)
            GroupedForm(Modifier.fillMaxSize(), contentInset = inset) {
                FormGroup { SettingsCategoryHeader(item) }
                SettingsCategoryBody(item, model, state)
            }
        }
    }
}

@Composable
private fun SettingsCategoryBody(item: SettingsCategory, model: AppModel, state: SettingsScreenState) {
    when (item) {
        SettingsCategory.SYNC -> SyncSettingsSection(model.sync, state)
        SettingsCategory.NOTIFICATIONS -> NotificationSettingsSection(model, state)
        SettingsCategory.LIFI -> LifiSettingsSection(model)
        SettingsCategory.BACKUP -> BackupSettingsSection(model, state)
        SettingsCategory.TODAY -> TodaySettingsSection(model.settings, lifiAvailable = model.lifi.isAvailable)
        SettingsCategory.MENU_BAR -> TraySettingsSection(model)
        SettingsCategory.TASK_CARD -> TaskCardSettingsSection(model)
        SettingsCategory.APPEARANCE -> AppearanceSettingsSection(model)
        SettingsCategory.ABOUT -> AboutSettingsSection(model)
    }
}

private val SettingsContentMaxWidth = 680.dp
