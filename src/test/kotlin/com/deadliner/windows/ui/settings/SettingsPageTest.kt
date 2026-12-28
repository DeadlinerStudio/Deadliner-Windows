package com.deadliner.windows.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.*
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.today.TodaySample
import com.deadliner.windows.ui.today.WindowTodayFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsPageTest {
    private fun withModel(body: (AppModel) -> Unit) {
        TestCore.open().use { core ->
            TestAppModels.create(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core).use { model ->
                model.page = Page.SETTINGS
                body(model)
            }
        }
    }

    @Test
    fun cardNavigationAndExternalRequestsAreIndependentFromWindowSelection() = withModel { model ->
        model.settings.putString(SettingsCategory.STORAGE_KEY, SettingsCategory.ABOUT.storageValue)
        runDesktopComposeUiTest(1100, 640) {
            setContent { DeadlinerTheme(AppearancePrefs()) { SettingsPage(model) } }
            onNodeWithText(SettingsCategory.TODAY.subtitle).performClick()
            onNodeWithContentDescription(tr("nav.back")).assertExists()
            assertEquals(SettingsCategory.ABOUT.storageValue, model.settings.string(SettingsCategory.STORAGE_KEY))
            runOnIdle { SettingsCategory.requestOpen(model.settings, SettingsCategory.SYNC) }
            waitForIdle()
            onNodeWithText(SettingsCategory.SYNC.subtitle, useUnmergedTree = true).assertExists()
            assertEquals("", model.settings.string(SettingsCategory.OPEN_REQUEST_KEY))
            onNodeWithContentDescription(tr("nav.back")).performClick()
            onNodeWithText(SettingsCategory.APPEARANCE.subtitle).assertExists()
            assertNull(model.settingsBack)
        }
    }

    @Test
    fun rendersMainWindowAndSettingsPages() = withModel { model ->
        WindowTodayFixture().use { fixture ->
            fixture.model.page = Page.SETTINGS
            assertEquals(8, fixture.model.settingsCategories.size)
            ReferenceShots.renderAll("window-settings", 1280, 760, clock = TodaySample.Window.clock) {
                MainContent(fixture.model, AppearancePrefs())
            }
        }
        assertEquals(9, model.settingsCategories.size)
        for ((name, category) in listOf("settings-page-cards" to null, "settings-page-today" to SettingsCategory.TODAY)) {
            ReferenceShots.renderAll(name, 1100, 640) {
                Row(Modifier.fillMaxSize()) {
                    Spacer(Modifier.width(144.dp).fillMaxHeight().background(if (LocalPalette.current.isDark) Color(0xFF1C1C1C) else Color(0xFFFBFBFB)))
                    CompositionLocalProvider(LocalAtmosphereLeadingInset provides 144.dp) {
                        Box(Modifier.weight(1f)) {
                            SettingsPageContent(model, rememberSettingsScreenState(model), category, onSelect = {})
                        }
                    }
                }
            }
        }
    }

    @Test
    fun syncSubtitleUsesBothLinesAndFitsMixedChineseText() = withModel { model ->
        val previous = Strings.language
        try {
            for (language in AppLanguage.entries) {
                Strings.language = language
                for (scale in listOf(1f, 1.25f, 1.5f, 2f)) {
                    runDesktopComposeUiTest((1024 * scale).toInt(), (460 * scale).toInt()) {
                        setContent {
                            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                                DeadlinerTheme(AppearancePrefs()) { SettingsCardGrid(model, onOpen = {}) }
                            }
                        }
                        val layouts = mutableListOf<TextLayoutResult>()
                        onNodeWithText(SettingsCategory.SYNC.subtitle, useUnmergedTree = true)
                            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                        val result = layouts.single()
                        assertEquals(2, result.lineCount, "$language at $scale")
                        assertTrue(!result.isLineEllipsized(0), "$language at $scale")
                        // Mac 英文参考图的 WebDAV 也在第二行末尾省略，中文应完整显示。
                        if (language == AppLanguage.ZH_HANS) assertTrue(!result.isLineEllipsized(1), "$language at $scale")
                    }
                }
            }
        } finally {
            Strings.language = previous
        }
    }

    @Test
    fun cardColumnsFollowAvailableWidthAndBadgesFollowLiveState() = withModel { model ->
        val width = mutableStateOf(1000.dp)
        runDesktopComposeUiTest(1050, 800) {
            setContent {
                DeadlinerTheme(AppearancePrefs()) {
                    Box(Modifier.width(width.value)) { SettingsCardGrid(model, onOpen = {}) }
                }
            }
            fun top(category: SettingsCategory) =
                onNodeWithText(category.subtitle, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            for (style in TodayStyle.entries) {
                runOnIdle { TodaySettings.setStyle(model.settings, style) }
                onNodeWithText(style.title, useUnmergedTree = true).assertExists()
            }
            assertEquals(top(SettingsCategory.SYNC), top(SettingsCategory.LIFI), 1f)
            runOnIdle { width.value = 720.dp; model.syncStatus = SyncStatus.AwaitingConfirmation }
            waitForIdle()
            assertEquals(top(SettingsCategory.SYNC), top(SettingsCategory.NOTIFICATIONS), 1f)
            assertTrue(top(SettingsCategory.LIFI) > top(SettingsCategory.SYNC))
            onNodeWithText(tr("等待确认"), useUnmergedTree = true).assertExists()
            runOnIdle { width.value = 535.dp; model.syncStatus = SyncStatus.Failed("test") }
            waitForIdle()
            assertTrue(top(SettingsCategory.NOTIFICATIONS) > top(SettingsCategory.SYNC))
            onNodeWithText(tr("同步失败"), useUnmergedTree = true).assertExists()
        }
    }
}
