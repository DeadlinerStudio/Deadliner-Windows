package com.deadliner.windows.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.icons.AppIcons

/** 主窗口的页面（01 §2.2，Mac `AppModel.Page`）。顺序即侧栏顺序与 Ctrl+1…8。 */
enum class Page(val storageValue: String, private val titleKey: String) {
    TODAY("today", "今天"),
    TASKS("tasks", "任务"),
    HABITS("habits", "习惯"),
    CAPTURE("capture", "灵感"),
    OVERVIEW("overview", "概览"),
    FOCUS("focus", "专注"),
    ARCHIVE("archive", "归档"),
    SETTINGS("settings", "设置");

    val title: String get() = tr(titleKey)

    val icon: ImageVector
        get() = when (this) {
            TODAY -> AppIcons.today
            TASKS -> AppIcons.tasks
            HABITS -> AppIcons.habits
            CAPTURE -> AppIcons.capture
            OVERVIEW -> AppIcons.overview
            FOCUS -> AppIcons.focus
            ARCHIVE -> AppIcons.archive
            SETTINGS -> AppIcons.settings
        }

    /** 侧栏图标方块的颜色（design-tokens iconTileTints.pages）。 */
    fun tint(t: DeadlinerPalette): Color = t.system.named(Tokens.IconTileTints.pages.getValue(storageValue))

    companion object {
        /** 打开应用时先看「今天」。 */
        val DEFAULT = TODAY
    }
}

/** 侧栏分组：今天 / 任务 / 习惯 / 灵感｜「记录」概览 / 专注 / 归档｜设置。 */
class SidebarGroup(val titleKey: String?, val pages: List<Page>) {
    val title: String? get() = titleKey?.let { tr(it) }

    companion object {
        val all = listOf(
            SidebarGroup(null, listOf(Page.TODAY, Page.TASKS, Page.HABITS, Page.CAPTURE)),
            SidebarGroup("记录", listOf(Page.OVERVIEW, Page.FOCUS, Page.ARCHIVE)),
            SidebarGroup(null, listOf(Page.SETTINGS)),
        )
    }
}
