package com.deadliner.windows.ui.overview

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.deadliner.windows.FakeFileDialogs
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.*
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.share.stats.StatsShareSheet
import com.deadliner.windows.ui.share.stats.StatsShareSheetContent
import com.deadliner.windows.ui.share.stats.statsShareCardPng
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class StatsShareSheetTest {
    @Test
    fun changesSurviveReopenAndBothActionsExportTheSelectedLayout() {
        val dir = TestDirs.newTempDir("stats-share-sheet")
        val settings = SettingsStore(dir.resolve("settings.json"))
        val file = dir.resolve("统计.png")
        val clips = AtomicReference<ByteArray>()
        val dialogs = FakeFileDialogs(savePath = file)
        val old = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            val data = StatsShareFixtures.sheetData()
            runDesktopComposeUiTest(940, 760) {
                setContent {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        StatsShareSheetContent(data, settings, dialogs, {}, copyImage = clips::set)
                    }
                }
                onNode(hasText("活动") and hasClickAction()).performClick()
                onNode(hasText("票据") and hasClickAction()).performClick()
                onNode(hasText("森林") and hasClickAction()).performClick()
                onNode(hasText("活动") and hasClickAction()).assertIsSelected().assertTextEquals("活动", "3:4")
                onNode(hasText("票据") and hasClickAction()).assertIsSelected().assertContentDescriptionEquals("票据").assertTextEquals("票据")
                onNode(hasText("森林") and hasClickAction()).assertIsSelected().assertTextEquals("森林")
                onNodeWithText("拷贝图片").performClick()
                waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("已拷贝图片，可以直接粘贴到聊天或文档里。").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("已拷贝图片，可以直接粘贴到聊天或文档里。").assertExists()
                onNodeWithText("存储为 PNG…").performClick()
                waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("已存储到「统计.png」。").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("已存储到「统计.png」。").assertExists()
            }
            val saved = SettingsStore(dir.resolve("settings.json"))
            assertEquals(StatsShareLayout.ACTIVITY, StatsShareSettings.layout(saved))
            assertEquals(StatsShareStyle.RECEIPT, StatsShareSettings.style(saved))
            assertEquals(StatsSharePalette.FOREST, StatsShareSettings.palette(saved))
            assertEquals(StatsShareExport.fileName(data.title), dialogs.saves.single().defaultName)
            val copied = ImageIO.read(ByteArrayInputStream(clips.get()))
            val exported = ImageIO.read(file.toFile())
            assertEquals(1080, copied.width)
            assertEquals(1440, copied.height)
            assertEquals(copied.width, exported.width)
            assertEquals(copied.height, exported.height)
            assertContentEquals(copied.getRGB(0, 0, copied.width, copied.height, null, 0, copied.width),
                exported.getRGB(0, 0, exported.width, exported.height, null, 0, exported.width))
        } finally { Strings.language = old }
    }

    @Test
    fun sheetsRenderInBothLanguagesWithUpperAndLowerControls() {
        val dir = TestDirs.newTempDir("stats-share-shots")
        val settings = SettingsStore(dir.resolve("settings.json"))
        fun render(name: String, dark: Boolean, scroll: Int = 0) {
            OverviewShots.renderLanguages(name, 940, 760, dark, clock = OverviewShots.fixedClock2) {
                val data = remember { StatsShareFixtures.sheetData() }
                Box(Modifier.size(940.dp, 760.dp)) {
                    StatsShareSheetContent(data, settings, FakeFileDialogs(), {}, controlsScroll = remember { ScrollState(scroll) }, copyImage = {})
                }
            }
        }
        render("stats-share-sheet-light", false)
        render("stats-share-sheet-dark", true)
        StatsShareSettings.setLayout(settings, StatsShareLayout.REPORT)
        render("stats-share-sheet-content", false, 1280)
    }

    @Test
    fun compactWindowCanScrollControlsWhileKeepingActionsVisible() {
        val settings = SettingsStore(TestDirs.newTempDir("stats-compact").resolve("settings.json"))
        val old = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            val data = StatsShareFixtures.sheetData()
            runDesktopComposeUiTest(910, 452) {
                setContent {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        StatsShareSheet(data, settings, FakeFileDialogs(), {})
                    }
                }
                onNodeWithText("完成").assertIsDisplayed()
                onNodeWithText("图片宽 1080 像素，不包含任务标题。").assertIsDisplayed()
                onNodeWithText("恢复默认").performScrollTo().assertIsDisplayed()
                onNodeWithText("拷贝图片").assertIsDisplayed()
                onNodeWithText("存储为 PNG…").assertIsDisplayed()
            }
        } finally { Strings.language = old }
    }

    @Test
    fun regularAndNaturalLayoutsRenderAtExportResolution() {
        val data = StatsShareFixtures.month()
        for (layout in StatsShareLayout.entries) {
            val png = assertNotNull(statsShareCardPng(data, layout, StatsShareStyle.CARDS, StatsSharePalette.FRESH,
                StatsShareOptions.defaults(layout, data.isAllTime)))
            val image = ImageIO.read(ByteArrayInputStream(png))
            assertEquals(1080, image.width)
            layout.height?.let { assertEquals(it * 3, image.height) } ?: assertTrue(image.height > 1440)
        }
    }
}
