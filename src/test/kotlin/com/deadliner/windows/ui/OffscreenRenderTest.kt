package com.deadliner.windows.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.DatabaseErrorContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.SettingsWindowBody
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DisplayScale
import com.deadliner.windows.ui.sidebar.Sidebar
import com.deadliner.windows.ui.sidebar.SidebarLogic
import com.deadliner.windows.ui.today.WindowTodayFixture
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.time.Instant
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 框架的离屏截图（01 §2.2、§2.4）：与 reference/{zh-Hans,en}/ 的同名图并排比对。
 * sidebar-*：240×560，选中「习惯」，「已同步 9:00」（固定①在 UTC+1）。角标与 Mac 一样取整窗示例数据（任务 A–E、两个习惯）在导出时刻的值：
 * 任务角标数进行中、今天结束前截止的任务（2026-12-14 14:53 时是逾期的 C 和当天截止的 B，共 2），习惯角标 2（深色图选中行里看得到）。
 * window-*（1280×760 的窗口内容区）由各页面自己的截图测试渲染：tasks、today、habits 的 `*ScreenshotTest`，设置页的 `ui/settings/SettingsPageTest`。
 */
class OffscreenRenderTest {
    @Test
    fun rendersSidebarAtReferenceSize() {
        val badges = windowBadges()
        assertEquals(mapOf(Page.TASKS to 2, Page.HABITS to 2), badges)
        val files = ReferenceShots.renderAll("sidebar", 240, 560) { SampleSidebar(badges) }
        assertEquals(4, files.size)
        files.forEach { assertSize(it, 480, 1120) }
    }

    @Test
    fun rendersDisplayScaleVariants() {
        val badges = windowBadges()
        for (scale in listOf(DisplayScale.COMPACT, DisplayScale.LARGE)) {
            ReferenceShots.renderAll("frame-sidebar-scale-${scale.name.lowercase()}", 240, 560, prefs = AppearancePrefs(displayScale = scale)) {
                com.deadliner.windows.ui.components.DisplayScaled(scale.factor) { SampleSidebar(badges) }
            }
        }
    }

    @Test
    fun rendersSettingsWindowShellAndDatabaseError() {
        val core = TestCore.open()
        val model = TestAppModels.create(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core)
        try {
            ReferenceShots.renderAll("frame-settings-window", 800, 620) { SettingsWindowBody(model) }
        } finally {
            model.close()
            core.close()
        }
        ReferenceShots.renderAll("frame-database-error", 820, 520) { DatabaseErrorContent("SQLITE_CANTOPEN") }
    }

    /** Mac `testRenderFullWindowPages` 的侧栏角标来自同一个 AppModel（TaskListSnapshotTests.swift:242-244）：这里用同样的示例数据和导出时刻计算。 */
    private fun windowBadges(): Map<Page, Int> = WindowTodayFixture.use { fixture ->
        mapOf(
            Page.TASKS to SidebarLogic.dueTaskCount(fixture.model.taskList.tasks.value, ZonedDateTime.now(ReferenceShots.exportClock)),
            Page.HABITS to fixture.model.pendingHabitCount(),
        )
    }

    @Composable
    private fun SampleSidebar(badges: Map<Page, Int>) {
        Sidebar(
            page = Page.HABITS,
            onSelect = {},
            nickname = "",
            onEditProfile = {},
            badge = { badges[it] ?: 0 },
            syncStatus = SyncStatus.Succeeded(Instant.ofEpochSecond(1_800_000_000)),
            onSyncNow = {},
            modifier = Modifier.fillMaxSize(),
        )
    }

    private fun assertSize(file: java.nio.file.Path, width: Int, height: Int) {
        Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
            assertEquals(width, image.width, file.toString())
            assertEquals(height, image.height, file.toString())
        }
    }
}
