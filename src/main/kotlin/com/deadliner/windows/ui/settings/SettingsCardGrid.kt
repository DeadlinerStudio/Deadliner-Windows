package com.deadliner.windows.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.AppIdentity
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.notifications.NotificationSettings
import com.deadliner.windows.theme.*
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.tray.TraySettings
import com.deadliner.windows.ui.components.*
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronRight
import java.time.ZoneId

@Composable
fun SettingsCardGrid(model: AppModel, onOpen: (SettingsCategory) -> Unit, modifier: Modifier = Modifier) {
    val revision by model.settings.revision.collectAsState()
    val scroll = rememberScrollState()
    val activity = rememberScrollbarActivity()
    Box(modifier.fillMaxSize().revealsScrollbar(activity)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(end = scrollbarGutter()).verticalScroll(scroll)
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 40.dp).readableWidth(960.dp),
        ) {
            val columns = ((maxWidth + 10.dp) / 290.dp).toInt().coerceIn(1, 3)
            CardGrid(model.settingsCategories, columns, key = { it.storageValue }) { item ->
                val sync = model.syncStatus
                val badge = remember(item, model, revision, sync) { badgeText(item, model, sync) }
                val t = LocalPalette.current
                val badgeColor = when {
                    item != SettingsCategory.SYNC -> null
                    sync is SyncStatus.Failed -> t.error
                    sync == SyncStatus.AwaitingConfirmation -> t.system.orange
                    else -> null
                }
                SettingsCard(item, badge, badgeColor) { onOpen(item) }
            }
        }
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            activity, alwaysVisible = PlatformScrollbars.alwaysVisible,
        )
    }
}

private fun badgeText(item: SettingsCategory, model: AppModel, sync: SyncStatus): String? {
    val settings = model.settings
    return when (item) {
        SettingsCategory.SYNC -> when (sync) {
            SyncStatus.Disabled -> tr("未启用")
            SyncStatus.Idle -> tr("等待同步")
            SyncStatus.BackingUp, SyncStatus.Syncing -> tr("正在同步…")
            SyncStatus.AwaitingConfirmation -> tr("等待确认")
            is SyncStatus.Succeeded -> tr("上次同步 %@", TimeFormats.shortTime(sync.at.atZone(ZoneId.systemDefault())))
            is SyncStatus.Failed -> tr("同步失败")
        }
        SettingsCategory.NOTIFICATIONS -> tr(if (NotificationSettings.enabled(settings)) "已开启" else "已关闭")
        SettingsCategory.LIFI -> if (model.lifi.isAvailable) tr(if (LifiSettings.isEnabled(settings)) "已启用" else "未启用") else null
        SettingsCategory.TODAY -> TodaySettings.style(settings).title
        SettingsCategory.MENU_BAR -> tr(if (settings.boolean(TraySettings.ENABLED_KEY, TraySettings.ENABLED_DEFAULT)) "显示" else "隐藏")
        SettingsCategory.APPEARANCE -> Appearance.fromStorage(settings.string(Appearance.STORAGE_KEY)).title
        SettingsCategory.ABOUT -> "v" + AppIdentity.VERSION
        SettingsCategory.BACKUP, SettingsCategory.TASK_CARD -> null
    }
}

@Composable
private fun SettingsCard(item: SettingsCategory, status: String?, statusColor: Color?, onClick: () -> Unit) {
    val t = LocalPalette.current
    // Mac `.buttonStyle(.plain)` + `cardHoverLift()`（SettingsCategory.swift:110-142）：只有悬停上浮，没有悬停、按下底色。
    // 键盘焦点照 Windows 画焦点框（圆角同卡片，画在裁切之外）。
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth().cardHoverLift().focusVisual(focused, t.onSurface, Tokens.Radius.card.dp)
            .miuixCardBackground(IndicatorStatus.UNDERGO.solid(t))
            .clickable(source, indication = null, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(item.icon, item.tint(t), size = 38.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FixedLineText(item.title, modifier = Modifier.weight(1f), style = DeadlinerType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                    lineHeight = 20.dp, color = t.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (status != null) {
                    Text(status, style = DeadlinerType.body.copy(fontSize = 12.sp, fontWeight = if (statusColor == null) FontWeight.Normal else FontWeight.SemiBold),
                        color = statusColor ?: t.onSurface.copy(alpha = t.onSurface.alpha * .85f), maxLines = 1)
                }
            }
            // 中英混排的原始行框可能略高于 15dp。先让文字按两行测量，再由 FixedLineText 排进固定的 30dp。
            FixedLineText(item.subtitle, modifier = Modifier.fillMaxWidth().height(30.dp)
                .wrapContentHeight(Alignment.Top, unbounded = true),
                style = DeadlinerType.callout.copy(fontSize = 12.sp), lineHeight = 15.dp,
                color = t.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Regular.ChevronRight, null, Modifier.size(12.dp), t.onSurfaceVariant.copy(alpha = t.onSurfaceVariant.alpha * .7f))
    }
}
