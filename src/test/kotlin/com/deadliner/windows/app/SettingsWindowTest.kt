package com.deadliner.windows.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.LocalSheetHost
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 设置窗口的外框（07 §1.3、gaps G1、C17、C18）：分类列表、「!」角标、分类头、自己的模态层。 */
@OptIn(ExperimentalTestApi::class)
class SettingsWindowTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val model = TestAppModels.create(settings, core)
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        model.close()
        core.close()
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides ReferenceShots.exportClock) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { Box(Modifier.size(800.dp, 620.dp)) { content() } }
        }
    }

    /** 列表行：分类名在列表和分类头里各一处，列表的在前。 */
    private fun ComposeUiTest.listRow(title: String) = onAllNodesWithText(title, useUnmergedTree = true).onFirst()

    /** 行距 32、没有空隙（参考图 `settings-*`）；点一行写 `settings.category`，右边换成那个分类的表单。 */
    @Test
    fun listRowsAre32ApartAndSelectTheCategory() = runDesktopComposeUiTest(800, 620) {
        setContent { Frame { SettingsWindowBody(model) } }
        val tops = SettingsCategory.entries.drop(1).map { onNodeWithText(it.title).getBoundsInRoot().top }
        tops.zipWithNext().forEach { (a, b) -> assertEquals(32f, (b - a).value, 0.6f) }
        onNodeWithText(SettingsCategory.SYNC.subtitle).assertExists()

        onNodeWithText("今天").performClick()
        waitForIdle()
        assertEquals("today", settings.string(SettingsCategory.STORAGE_KEY))
        onNodeWithText(SettingsCategory.TODAY.subtitle).assertExists()
        onNodeWithText("页面样式").assertExists()

        // 别处请求打开（Mac requestOpen）：设置窗口跟着切。
        SettingsCategory.requestOpen(settings, SettingsCategory.NOTIFICATIONS)
        waitForIdle()
        onNodeWithText("每日概览弹窗").assertExists()
        settings.putString(SettingsCategory.STORAGE_KEY, "bogus")
        waitForIdle()
        onNodeWithText(SettingsCategory.SYNC.subtitle).assertExists()
    }

    /** 每个分类都能打开（07 各片接入前是空壳）。 */
    @Test
    fun everyCategoryOpens() = runDesktopComposeUiTest(800, 620) {
        setContent { Frame { SettingsWindowBody(model) } }
        SettingsCategory.entries.forEach { category ->
            settings.putString(SettingsCategory.STORAGE_KEY, category.storageValue)
            waitForIdle()
            onNodeWithText(category.subtitle).assertExists()
        }
    }

    @Test
    fun failedSyncShowsABadgeOnTheSyncRow() = runDesktopComposeUiTest(800, 620) {
        setContent { Frame { SettingsWindowBody(model) } }
        onNodeWithText("!").assertDoesNotExist()
        model.syncStatus = SyncStatus.Failed("HTTP 500")
        waitForIdle()
        val badge = onNodeWithText("!", useUnmergedTree = true).getBoundsInRoot()
        val row = listRow("同步").getBoundsInRoot()
        assertEquals(170f, badge.right.value, 0.6f, "右边距 10")
        assertEquals((row.top + row.bottom).value, (badge.top + badge.bottom).value, 2f)
        model.syncStatus = SyncStatus.Syncing
        waitForIdle()
        onNodeWithText("!").assertDoesNotExist()
    }

    /** G1：设置窗口里的确认框画在它自己的模态层上，遮罩盖满 800×620（不是挤在表单里），也不出现在主窗口的层上。 */
    @Test
    fun dialogsCoverTheWholeSettingsWindow() = runDesktopComposeUiTest(800, 620) {
        val sheets = SheetHostState()
        var open by mutableStateOf(false)
        setContent {
            Frame {
                ModalLayer(sheets) {
                    SettingsWindowContent(SettingsCategory.BACKUP, onSelect = {}) {
                        assertSame(sheets, assertNotNull(LocalSheetHost.current))
                        Box(Modifier.size(100.dp, 40.dp)) {
                            if (open) ConfirmDialog("导入备份？", "说明", listOf(DialogButton("取消", DialogButtonRole.CANCEL)), onDismissRequest = { open = false })
                        }
                    }
                }
            }
        }
        val corners = listOf(2 to 2, 797 to 2, 2 to 617, 797 to 617)
        fun pixels() = onRoot().captureToImage().toPixelMap().let { map -> corners.map { (x, y) -> map[(x * density.density).toInt(), (y * density.density).toInt()] } }
        val before = pixels()
        open = true
        waitForIdle()
        assertTrue(sheets.isModalOpen)
        assertTrue(!model.sheets.isModalOpen)
        pixels().zip(before).forEach { (after, plain) ->
            assertNotEquals(plain, after)
            assertEquals(plain.red * 0.7f, after.red, 0.02f, "遮罩黑 30%")
        }
        val title = onNodeWithText("导入备份？").getBoundsInRoot()
        assertTrue(title.left > 150.dp && title.right < 650.dp, "整窗居中：$title")
        onNodeWithText("取消").performClick()
        waitForIdle()
        assertTrue(!sheets.isModalOpen)
    }

    /** 分类头整块高 68（图标 40，上下各 14），距表单顶 20。 */
    @Test
    fun categoryHeaderGeometry() = runDesktopComposeUiTest(800, 620) {
        setContent { Frame { SettingsWindowBody(model) } }
        settings.putString(SettingsCategory.STORAGE_KEY, "today")
        waitForIdle()
        val section = onNodeWithText("「今天」页").getBoundsInRoot()
        // 20 + 68 = 88 是分类头的底，到下一组的顶 56（参考图 settings-about-*），标题文字的底在组顶上方约 9。
        assertEquals(88f + 56f, section.bottom.value + 9f, 1.5f)
        // 分类头合成一个无障碍元素，边界就是整块。
        val header = onNodeWithText(SettingsCategory.TODAY.subtitle).getBoundsInRoot()
        assertEquals(20.dp to 88.dp, header.top to header.bottom)
        assertEquals(211.dp to 780.dp, header.left to header.right)
    }
}
