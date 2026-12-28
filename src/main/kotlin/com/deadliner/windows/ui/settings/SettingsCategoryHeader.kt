package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.IconTile

/**
 * 分类头（Mac `SettingsView.categoryHeader`，SettingsView.swift:242-256）：表单里单独一个没有标题的分组，40 的图标 + 名称（title3 Bold）+ 说明
 * （callout、次要色，可换行）。整块高 68（图标 40，上下 4 + 行内边距 10；参考图 `settings-about-*`）。无障碍合成一个元素。
 */
@Composable
fun SettingsCategoryHeader(item: SettingsCategory, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = FormMetrics.rowPadding, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(item.icon, item.tint(t), size = 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // 固定行高：中文回退字体不把两行撑开（SwiftUI title3 一行 18）。
            Text(item.title, style = DeadlinerType.title3.weight(FontWeight.Bold).withLineHeight(18.dp), color = t.onSurface, maxLines = 1)
            Text(item.subtitle, style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurfaceVariant)
        }
    }
}
