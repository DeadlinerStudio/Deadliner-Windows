package com.deadliner.windows.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.IconTile
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.settings.CloudFileDialog
import com.deadliner.windows.ui.settings.LocalSettingsOwnerWindow
import com.deadliner.windows.ui.settings.SettingsDetail
import com.deadliner.windows.ui.settings.rememberSettingsScreenState
import com.deadliner.windows.ui.sidebar.SidebarMetrics
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.AlertBadge
import io.github.composefluent.icons.filled.Color as ColorIcon
import io.github.composefluent.icons.filled.Storage
import io.github.composefluent.icons.filled.Info
import io.github.composefluent.icons.filled.Sparkle
import io.github.composefluent.icons.filled.Stack
import io.github.composefluent.icons.filled.WeatherSunny
import io.github.composefluent.icons.filled.Window
import io.github.composefluent.icons.regular.ArrowSync

/** 设置分类（Mac `SettingsCategory`）。顺序即左侧列表、设置页卡片的顺序；内容见 `ui/settings/SettingsDetail.kt`。 */
enum class SettingsCategory(val storageValue: String, private val titleKey: String, private val subtitleKey: String) {
    SYNC("sync", "同步", "通过 WebDAV 与手机同步任务、习惯和专注记录。"),
    NOTIFICATIONS("notifications", "通知", "任务到期与习惯打卡的系统通知。"),
    LIFI("lifi", "Lifi AI", "AI 助手、快速添加的 AI 识别与记忆。"),
    BACKUP("backup", "备份", "导出或导入与手机端格式一致的完整备份。"),
    TODAY("today", "今天", "「今天」页显示哪些内容。"),
    MENU_BAR("menuBar", "菜单栏", "菜单栏图标与下拉面板的内容。"),
    TASK_CARD("taskCard", "任务卡片", "任务卡片的进度条、剩余时间与状态颜色。"),
    APPEARANCE("appearance", "外观", "深浅色、顶部浮光、字体与主题色。"),
    ABOUT("about", "关于", "版本信息与新手引导。");

    val title: String get() = tr(titleKey)
    val subtitle: String get() = tr(subtitleKey)

    /** SF Symbol → Fluent（07 号规格实现时再逐个核对外观）。 */
    val icon: ImageVector
        get() = when (this) {
            SYNC -> Icons.Regular.ArrowSync          // arrow.triangle.2.circlepath
            NOTIFICATIONS -> Icons.Filled.AlertBadge      // bell.badge.fill
            LIFI -> Icons.Filled.Sparkle             // sparkles
            BACKUP -> Icons.Filled.Storage           // externaldrive.fill
            TODAY -> Icons.Filled.WeatherSunny       // sun.max.fill
            MENU_BAR -> Icons.Filled.Window          // menubar.rectangle（Windows 指托盘；带标题栏的矩形，与 Mac 图形最接近）
            TASK_CARD -> Icons.Filled.Stack          // rectangle.stack.fill
            APPEARANCE -> Icons.Filled.ColorIcon     // paintpalette.fill
            ABOUT -> Icons.Filled.Info               // info
        }

    fun tint(t: DeadlinerPalette): Color = t.system.named(Tokens.IconTileTints.settingsCategories.getValue(storageValue))

    companion object {
        /** 当前分类（07 §1.3：窗口布局实时绑定这个 key，选中时写回）。 */
        const val STORAGE_KEY = "settings.category"

        /** 请主窗口的设置页打开某个分类（07 §1.3）；设置页打开后清空成 `""`。 */
        const val OPEN_REQUEST_KEY = "settings.openRequest"

        /** 现在显示的分类（Mac `SettingsView.categories`：没有通知控制器、没有备份对象时不显示那两类；Windows 两者总在，全部显示）。 */
        val available: List<SettingsCategory> get() = entries

        /** 认不出、或不在 [available] 里时是 [SYNC]。 */
        fun fromStorage(raw: String?): SettingsCategory = available.firstOrNull { it.storageValue == raw } ?: SYNC

        /**
         * 打开设置里的某个分类（Mac `SettingsCategory.requestOpen`，SettingsCategory.swift:4-74）：两个 key 一次写入，设置窗口切到该分类，
         * 设置页在显示时（或已经显示着）打开它。调用方自己切到设置页（`model.page = Page.SETTINGS`）。
         */
        fun requestOpen(settings: SettingsStore, item: SettingsCategory) = settings.edit {
            putString(STORAGE_KEY, item.storageValue)
            putString(OPEN_REQUEST_KEY, item.storageValue)
        }
    }
}

/**
 * 独立设置窗口（01 §2.8.4、07 §1.3）：Ctrl+, 打开，内容区固定 800×620、不可调整大小、不随「显示大小」缩放；
 * 左侧 190 宽的分类列表 + 1 宽分隔线 + 右侧表单（[SettingsDetail]）。主窗口侧栏的「设置」页保留。
 *
 * 有自己的模态层（gaps G1）：确认框、日期范围弹窗画在这个窗口里，开着时不处理快捷键。
 */
@Composable
fun SettingsWindow(model: AppModel, prefs: AppearancePrefs) {
    val windowState = rememberWindowState(size = DpSize.Unspecified, position = WindowPosition(Alignment.Center))
    val sheets = remember { SheetHostState() }
    val close = { model.settingsWindowOpen = false }
    Window(
        onCloseRequest = close,
        state = windowState,
        title = tr("设置"),
        resizable = false,
        onKeyEvent = { !sheets.isModalOpen && CommandShortcuts.handle(it, model, close) },
    ) {
        BringToFrontOn(model.settingsWindowActivation)
        DeadlinerTheme(prefs) {
            CompositionLocalProvider(LocalSettingsOwnerWindow provides window) {
                Box(Modifier.size(800.dp, 620.dp)) { SettingsWindowBody(model, sheets) }
            }
        }
    }
}

/** 设置窗口的全部内容（含模态层），不含窗口本身；测试直接渲染它。 */
@Composable
internal fun SettingsWindowBody(model: AppModel, sheets: SheetHostState = remember { SheetHostState() }) {
    val revision by model.settings.revision.collectAsState()
    val selected = remember(model, revision) {
        model.settingsCategories.firstOrNull { it.storageValue == model.settings.string(SettingsCategory.STORAGE_KEY) } ?: SettingsCategory.SYNC
    }
    val state = rememberSettingsScreenState(model)
    ModalLayer(sheets) {
        SettingsWindowContent(
            selected,
            onSelect = { model.settings.putString(SettingsCategory.STORAGE_KEY, it.storageValue) },
            syncFailed = model.syncStatus is SyncStatus.Failed,
            categories = model.settingsCategories,
        ) { SettingsDetail(it, model, state) }
        CloudFileDialog(model.sync, state)
    }
}

/**
 * 设置窗口的布局（Mac `SettingsView.windowLayout`，SettingsView.swift:150-159）：左侧分类列表（行高 32、行间无空隙），右侧 [detail]。
 * [syncFailed]：「同步」行右端显示「!」（Mac `.badge`，:221-234）。
 */
@Composable
fun SettingsWindowContent(
    selected: SettingsCategory,
    onSelect: (SettingsCategory) -> Unit,
    syncFailed: Boolean = false,
    categories: List<SettingsCategory> = SettingsCategory.available,
    detail: @Composable (SettingsCategory) -> Unit,
) {
    val t = LocalPalette.current
    Row(Modifier.fillMaxSize().background(t.pageBg)) {
        Column(Modifier.width(190.dp).fillMaxHeight().background(SidebarMetrics.background(t.isDark)).padding(vertical = 10.dp)) {
            categories.forEach { category ->
                val isSelected = category == selected
                // Mac `List(selection:)` + `.listStyle(.sidebar)`（SettingsView.swift:222-234）：只有选中底色，没有悬停、按下涟漪；
                // 键盘焦点照 Windows 画焦点框。
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsFocusedAsState()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .height(32.dp)
                        .focusVisual(focused, t.onSurface, 5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (isSelected) SidebarMetrics.selectedFill(t) else Color.Transparent)
                        .clickable(source, indication = null) { onSelect(category) }
                        .padding(start = 9.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(category.icon, category.tint(t))
                    Spacer(Modifier.width(SidebarMetrics.iconTextSpacing))
                    Text(category.title, style = DeadlinerType.body, color = t.onSurface, maxLines = 1, modifier = Modifier.weight(1f))
                    if (category == SettingsCategory.SYNC && syncFailed) Text("!", style = DeadlinerType.body, color = t.onSurfaceVariant)
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(t.semantic.separatorColor))
        Box(Modifier.weight(1f).fillMaxHeight()) { detail(selected) }
    }
}
