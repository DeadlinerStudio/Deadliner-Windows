package com.deadliner.windows.app

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.sidebar.SidebarLogic
import com.deadliner.windows.ui.sidebar.SidebarTags
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** 主窗口框架的交互（01 验收清单「主窗口与侧栏」）。 */
@OptIn(ExperimentalTestApi::class)
class FrameInteractionTest {
    private val core = TestCore.open()
    private val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())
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
    private fun Frame(clock: Clock = ReferenceShots.exportClock, content: @Composable () -> Unit = { MainContent(model, AppearancePrefs()) }) {
        CompositionLocalProvider(LocalClock provides clock) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, content = content)
        }
    }

    @Test
    fun dividerDragResizesSidebarWithinLimits() = runDesktopComposeUiTest(1280, 760) {
        setContent { Frame() }
        val sidebar = onNodeWithTag(SidebarTags.SIDEBAR)
        assertEquals(210.dp, sidebar.getBoundsInRoot().width)
        val px = density.density
        onNodeWithTag(SidebarTags.DIVIDER).performMouseInput {
            moveTo(center); press(); moveBy(Offset(30f * px, 0f)); moveBy(Offset(10f * px, 0f)); release()
        }
        assertEquals(250.dp, sidebar.getBoundsInRoot().width)
        onNodeWithTag(SidebarTags.DIVIDER).performMouseInput {
            moveTo(center); press(); moveBy(Offset(200f * px, 0f)); release()
        }
        assertEquals(280.dp, sidebar.getBoundsInRoot().width, "max 280")
        onNodeWithTag(SidebarTags.DIVIDER).performMouseInput {
            moveTo(center); press(); moveBy(Offset(-300f * px, 0f)); release()
        }
        assertEquals(180.dp, sidebar.getBoundsInRoot().width, "min 180")
    }

    @Test
    fun collapsingHidesSidebar() = runDesktopComposeUiTest(1280, 760) {
        setContent { Frame() }
        onNodeWithTag(SidebarTags.SIDEBAR).assertExists()
        model.sidebarCollapsed = true
        waitForIdle()
        onNodeWithTag(SidebarTags.SIDEBAR).assertDoesNotExist()
    }

    @Test
    fun clickingSidebarRowsAndSyncFooterChangesPage() = runDesktopComposeUiTest(1280, 760) {
        setContent { Frame() }
        assertEquals(Page.TODAY, model.page)
        onNodeWithText("归档").performClick()
        assertEquals(Page.ARCHIVE, model.page)
        onNodeWithText("未启用同步").performClick()
        assertEquals(Page.SETTINGS, model.page)
    }

    @Test
    fun ctrlFFocusesEachPagesSearchFieldWithoutCarryingOver() = runDesktopComposeUiTest(1280, 760) {
        setContent { Frame() }
        val searchValues = listOf(
            Page.TASKS to { model.taskList.searchText },
            Page.HABITS to { model.habitList.searchText },
            Page.CAPTURE to { model.capture.searchText },
            Page.ARCHIVE to { model.archive.searchText },
        )
        val focusedInput = hasSetTextAction() and isFocused()
        fun pressCtrlF() = CommandShortcuts.handle(Key.F, ctrl = true, alt = false, shift = false, meta = false, model = model)

        for ((page, searchValue) in searchValues) {
            runOnIdle { model.select(Page.FOCUS) }
            waitForIdle()
            runOnIdle { pressCtrlF() }
            waitForIdle()
            onAllNodes(focusedInput).assertCountEquals(0)

            runOnIdle { model.select(page) }
            waitForIdle()
            runOnIdle { pressCtrlF() }
            onNode(focusedInput).performTextInput("query")
            assertEquals("query", runOnIdle { searchValue() })
        }
    }

    @Test
    fun hoveringProfileHeaderDarkensItAndShowsPencil() = runDesktopComposeUiTest(1280, 760) {
        setContent { Frame() }
        val header = onNodeWithTag(SidebarTags.PROFILE)
        val before = header.captureToImage()
        header.performMouseInput { moveTo(center) }
        waitForIdle()
        val after = header.captureToImage()
        assertNotEquals(pixels(before), pixels(after))
    }

    /** A27：跨问候时段后，不等数据变化，一分钟内问候语自动更新。 */
    @Test
    fun greetingUpdatesWhenTheMinuteTurns() = runDesktopComposeUiTest(400, 100) {
        val clock = MutableClock(Instant.parse("2026-12-08T21:59:59.800Z"), ZoneOffset.ofHours(1))
        setContent {
            Frame(clock) { Text(SidebarLogic.greeting(rememberMinuteTick().hour)) }
        }
        onNodeWithText("晚上好").assertExists()
        clock.instant = Instant.parse("2026-12-08T22:00:00.500Z")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("夜深了，早点休息").fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * 工具栏分隔线与分栏线都是 1 个物理像素，位置和颜色照 Mac 参考图 window-tasks-*（[WindowHairlines]）：
     * 2 倍图里分隔线在第 104 行（52pt 下方），分栏线在第 420 列（侧栏右边缘 210pt 的页面一侧）；1 倍时在第 52 行、第 210 列。
     */
    @Test
    fun hairlinesArePhysicalPixelsAtMacPositions() {
        for (dark in listOf(false, true)) {
            for (density in listOf(2, 1)) {
                val image = renderFrame(density.toFloat(), dark)
                val label = "dark=$dark density=$density"
                val divider = if (dark) 0xFF0D0D0D.toInt() else 0xFFC9C9C9.toInt()
                val x = 210 * density
                for (y in listOf(30 * density, 400 * density, 700 * density)) {
                    assertEquals(divider, image.pixel(x, y), "$label divider at ($x, $y)")
                    assertNotEquals(divider, image.pixel(x - 1, y), "$label sidebar edge at (${x - 1}, $y)")
                    assertNotEquals(divider, image.pixel(x + 1, y), "$label page at (${x + 1}, $y)")
                }
                // 分隔线：这一行比上下两行都暗（浅色）或都亮（深色），上一行（头部条的最后一行）没有线。
                val y = 52 * density
                for (column in listOf(700 * density, 1000 * density)) {
                    val line = luminance(image.pixel(column, y))
                    val above = luminance(image.pixel(column, y - 1))
                    val below = luminance(image.pixel(column, y + 1))
                    if (dark) {
                        assertTrue(line > above + 8 && line > below + 8, "$label separator at ($column, $y): $above / $line / $below")
                    } else {
                        assertTrue(line < above - 15 && line < below - 15, "$label separator at ($column, $y): $above / $line / $below")
                    }
                    assertTrue(kotlin.math.abs(above - below) < 6, "$label one pixel thick at ($column, $y): $above / $below")
                }
            }
        }
    }

    private fun renderFrame(density: Float, dark: Boolean): ImageBitmap {
        val scene = ImageComposeScene((1280 * density).toInt(), (760 * density).toInt(), Density(density)) {
            CompositionLocalProvider(LocalClock provides ReferenceShots.exportClock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = dark) { MainContent(model, AppearancePrefs()) }
            }
        }
        try {
            scene.render().close()
            return scene.render().use { it.toComposeImageBitmap() }
        } finally {
            scene.close()
        }
    }

    private fun ImageBitmap.pixel(x: Int, y: Int): Int = IntArray(1).also { readPixels(it, x, y, 1, 1) }[0]

    /** 0–255 的亮度（R、G、B 平均）。 */
    private fun luminance(argb: Int): Int = ((argb shr 16 and 0xFF) + (argb shr 8 and 0xFF) + (argb and 0xFF)) / 3

    private fun pixels(image: androidx.compose.ui.graphics.ImageBitmap): List<Int> {
        val buffer = IntArray(image.width * image.height)
        image.readPixels(buffer)
        return buffer.toList()
    }

    private class MutableClock(@Volatile var instant: Instant, private val zone: ZoneId) : Clock() {
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = MutableClock(instant, zone)
        override fun instant(): Instant = instant
    }
}
