package com.deadliner.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SettingsWindowContent
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.StatsShareLayout
import com.deadliner.windows.stores.StatsShareOptions
import com.deadliner.windows.stores.StatsSharePalette
import com.deadliner.windows.stores.StatsShareSettings
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.ThemeAccent
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.categories.CategoryBrowserList
import com.deadliner.windows.ui.overview.StatsShareFixtures
import com.deadliner.windows.ui.settings.AppearanceSettingsSection
import com.deadliner.windows.ui.settings.SettingsCardGrid
import com.deadliner.windows.ui.share.stats.ShareOptions
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.*

/**
 * 集成（2026-12-13，全面检查 08-categories-archive 的「给集成的人」第 2、3 条）：Mac 用 `.buttonStyle(.plain)`、`.borderless`、
 * `List(selection:)` 或 Form 里的 NavigationLink 的这些点按区域，悬停、按下都不画 Material 涟漪的底色，点按仍然生效：
 * 设置卡片、主题色色块、分享面板的版式 / 风格 / 配色选项、设置窗口侧栏、分类列表行。
 */
@OptIn(ExperimentalTestApi::class)
class PlainButtonIndicationTest {
    private val language = Strings.language

    @BeforeTest fun setup() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restore() { Strings.language = language }

    private fun Color.near(other: Color): Boolean =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue)) * 255 < 1.1f

    /** 在 [node] 的 [sample]（节点内的像素坐标）处比较静止、悬停、按下三种状态的颜色，并确认松开后触发一次点按。 */
    private fun ComposeUiTest.assertNoTint(name: String, node: SemanticsNodeInteraction, clicks: () -> Int,
        sample: (width: Int, height: Int) -> Pair<Int, Int>) {
        fun color(): Color = node.captureToImage().toPixelMap().let { pixels ->
            val (x, y) = sample(pixels.width, pixels.height)
            pixels[x, y]
        }
        val before = clicks()
        val rest = color()
        node.performMouseInput { moveTo(center) }
        waitForIdle()
        val hovered = color()
        assertTrue(rest.near(hovered), "$name hover tint: $rest -> $hovered")
        node.performMouseInput { press() }
        waitForIdle()
        val pressed = color()
        assertTrue(rest.near(pressed), "$name press tint: $rest -> $pressed")
        node.performMouseInput { release() }
        waitForIdle()
        assertEquals(before + 1, clicks(), "$name click")
    }

    private fun themed(dark: Boolean, content: @Composable () -> Unit): @Composable () -> Unit = {
        DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) { content() }
        }
    }

    @Test fun settingsCardsAndThemeSwatchesHaveNoHoverOrPressTint() = listOf(false, true).forEach { dark ->
        TestCore.open().use { core ->
            TestAppModels.create(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core).use { model ->
                var opened = 0
                runDesktopComposeUiTest(1100, 1200) {
                    setContent(themed(dark) { SettingsCardGrid(model, onOpen = { opened++ }) })
                    // 卡片上方 14 的内边距里只有底色（悬停上浮会带着整张卡片移动，截图跟着节点走）。
                    assertNoTint("settings card (dark=$dark)", onNodeWithText(SettingsCategory.ABOUT.title), { opened }) { w, _ -> w / 2 to 6 }
                }
                runDesktopComposeUiTest(700, 1400) {
                    setContent(themed(dark) { AppearanceSettingsSection(model) })
                    val swatch = onNode(hasContentDescription(tr("主题色 %@", ThemeAccent.BLUE.displayName)) and isSelectable())
                    // 色块上方 4 的内边距；点按后选中「蓝色」（计数从 0 变 1）。
                    val chosen = { if (model.settings.string(Tokens.ThemeAccent.storageKey) == ThemeAccent.BLUE.storageValue) 1 else 0 }
                    assertNoTint("theme swatch (dark=$dark)", swatch, chosen) { w, _ -> w / 2 to 2 }
                    model.settings.putString(Tokens.ThemeAccent.storageKey, ThemeAccent.CLASSIC.storageValue)
                }
            }
        }
    }

    @Test fun shareOptionsHaveNoHoverOrPressTint() = listOf(false, true).forEach { dark ->
        val dir = Files.createTempDirectory("plain-indication")
        try {
            val settings = SettingsStore(dir.resolve(SettingsStore.FILE_NAME))
            val data = StatsShareFixtures.month()
            runDesktopComposeUiTest(900, 1600) {
                setContent(themed(dark) {
                    Box(Modifier.fillMaxWidth()) {
                        ShareOptions(data, settings, StatsShareLayout.SUMMARY, StatsShareStyle.CARDS, StatsSharePalette.FRESH,
                            StatsShareOptions.defaults(StatsShareLayout.SUMMARY, data.isAllTime))
                    }
                })
                // 版式：上方 8 的内边距里只有选项底色；点按后存下「活动」。
                assertNoTint("layout option (dark=$dark)",
                    onAllNodes(hasText(StatsShareLayout.ACTIVITY.title) and isSelectable()).onFirst(),
                    { if (StatsShareSettings.layout(settings) == StatsShareLayout.ACTIVITY) 1 else 0 }) { w, _ -> w / 2 to 4 }
                // 风格：缩略图下方标题行的左内边距里只有选项底色。
                assertNoTint("style option (dark=$dark)",
                    onAllNodes(hasContentDescription(StatsShareStyle.MINIMAL.title) and isSelectable()).onFirst(),
                    { if (StatsShareSettings.style(settings) == StatsShareStyle.MINIMAL) 1 else 0 }) { _, h -> 4 to h - 4 }
                // 配色：名称左侧的空白（名称居中，比选项窄）。
                assertNoTint("palette option (dark=$dark)",
                    onAllNodes(hasText(StatsSharePalette.NIGHT.title) and isSelectable()).onFirst(),
                    { if (StatsShareSettings.palette(settings) == StatsSharePalette.NIGHT) 1 else 0 }) { _, h -> 2 to h - 3 }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun settingsSidebarAndCategoryRowsHaveNoHoverOrPressTint() = listOf(false, true).forEach { dark ->
        var selected = 0
        runDesktopComposeUiTest(800, 640) {
            setContent(themed(dark) {
                SettingsWindowContent(SettingsCategory.BACKUP, onSelect = { selected++ }) { Box(Modifier.fillMaxSize()) }
            })
            // 行右端（文字之外）只有侧栏底色。
            assertNoTint("settings sidebar row (dark=$dark)", onNodeWithText(SettingsCategory.ABOUT.title), { selected }) { w, h -> w - 3 to h / 2 }
        }
        var opened = 0
        runDesktopComposeUiTest(700, 400) {
            setContent(themed(dark) {
                CategoryBrowserList(listOf(CategoryCommands.BrowserEntry(null, 1, 2, 3))) { opened++ }
            })
            // 行高至少 46，文字居中：上方 3 处只有分组底色。
            assertNoTint("category row (dark=$dark)", onNodeWithText(tr("未分类")), { opened }) { w, _ -> w / 2 to 3 }
        }
    }
}
