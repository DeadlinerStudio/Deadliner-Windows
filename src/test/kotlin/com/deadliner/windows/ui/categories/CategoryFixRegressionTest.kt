package com.deadliner.windows.ui.categories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.*

/**
 * 全面检查 08-categories-archive/0、/3、/4 的回归测试（2026-12-13「全部修复」）。
 *
 * - /0（A71 按推荐 a，照搬 Mac）：管理分类里的表单不显示保存错误，错误只在列表脚注（Mac CategoryManagerSheet.swift:25、77）；
 *   之后打开的新表单也不会带着旧错误。
 * - /3：分类详情的习惯行与任务行一样是 HStack(spacing: 10)（CategoryBrowserSheet.swift:95、124），名字与任务标题左对齐。
 * - /4：任务行和图标格是 `.buttonStyle(.plain)`（CategoryBrowserSheet.swift:137、CategoryManagerSheet.swift:185），悬停、按下都不画底色。
 */
@OptIn(ExperimentalTestApi::class)
class CategoryFixRegressionTest {
    private val language = Strings.language
    private val now = ReferenceShots.fixedClock1.instant()
    private val zone = ReferenceShots.fixedClock1.zone

    @BeforeTest fun setup() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restore() { Strings.language = language }

    private fun ComposeUiTest.themed(content: @Composable () -> Unit) = setContent {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { content() }
    }

    private fun task(name: String, state: TaskState = TaskState.ACTIVE) =
        TaskItem(name, name, "", null, now.plusSeconds(3600 * 51), state, false, null, 0, 0, null, now)

    private fun Color.near(other: Color, tolerance: Int = 1): Boolean =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue)) * 255 < tolerance + 0.1f

    @Test fun managerFormsNeverShowTheListErrorLikeMac() {
        TestCore.open().use { core ->
            // 数据库调用就地执行：点「保存」时失败已经写进状态，不用猜等多久。
            val commands = CategoryCommands(core.database, Dispatchers.Unconfined) {}
            val first = runBlocking { commands.list().first() }
            val message = "分类不存在，可能已在其他设备上删除"
            runDesktopComposeUiTest(1100, 850) {
                themed { ModalLayer(remember { SheetHostState() }) { CategoryManagerSheet(commands, {}) } }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(first.name).fetchSemanticsNodes().isNotEmpty() }
                onAllNodesWithText("编辑").onFirst().performClick()
                onNodeWithText("编辑分类").assertIsDisplayed()
                runBlocking { commands.delete(first.id) }
                onNodeWithText("保存").performClick()
                waitForIdle()
                // 与 Mac 相同：保存失败后表单还开着，但表单里看不到错误。
                onNodeWithText("编辑分类").assertIsDisplayed()
                assertTrue(onAllNodesWithText(message).fetchSemanticsNodes().isEmpty(), "edit form shows the list error")
                onNodeWithText("取消").performClick()
                waitForIdle()
                // 回到列表后错误在列表脚注里。
                onNodeWithText(message).performScrollTo().assertIsDisplayed()
                // 之后点「新建分类」：新表单不带旧错误。
                onNode(hasContentDescription("新建分类") and hasClickAction()).performClick()
                waitForIdle()
                onNode(hasSetTextAction()).assertIsDisplayed()
                assertTrue(onAllNodesWithText(message).fetchSemanticsNodes().isEmpty(), "fresh new-category form shows an old error")
                onNodeWithText("取消").performClick()
                waitForIdle()
                onNodeWithText(message).performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test fun habitNamesLineUpWithTaskTitles() = runDesktopComposeUiTest(520, 600) {
        val contents = CategoryCommands.Contents(
            tasks = listOf(task("任务甲")),
            habits = listOf(CategoryCommands.Contents.HabitEntry("h1", "习惯乙", "#10B981", false)),
        )
        themed { GroupedForm { CategoryContentsView(contents, now, zone, {}) } }
        val task = onNodeWithText("任务甲", useUnmergedTree = true).getBoundsInRoot()
        val habit = onNodeWithText("习惯乙", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(task.left.value, habit.left.value, 0.01f, "habit name left=${habit.left} task title left=${task.left}")
    }

    @Test fun taskRowsHaveNoHoverOrPressTint() {
        var opened = 0
        runDesktopComposeUiTest(520, 600) {
            val contents = CategoryCommands.Contents(tasks = listOf(task("任务甲")))
            themed { GroupedForm { CategoryContentsView(contents, now, zone, { opened++ }) } }
            val row = onNodeWithText("任务甲")
            // 右上角：行的内边距里，悬停提示在指针下方，碰不到这里。
            fun sample(): Color = row.captureToImage().toPixelMap().let { it[it.width - 4, 4] }
            val rest = sample()
            row.performMouseInput { moveTo(center) }
            waitForIdle()
            val hovered = sample()
            assertTrue(rest.near(hovered), "hover tint: $rest -> $hovered")
            row.performMouseInput { press() }
            waitForIdle()
            val pressed = sample()
            assertTrue(rest.near(pressed), "press tint: $rest -> $pressed")
            row.performMouseInput { release() }
            waitForIdle()
            assertEquals(1, opened)
        }
    }

    @Test fun iconChoicesHaveNoHoverOrPressTint() = runDesktopComposeUiTest(520, 700) {
        themed { CategoryFormView(CategoryForm(), {}) }
        val book = onNodeWithContentDescription("book")
        book.assertIsNotSelected()
        // 圆内、离图标字形较远的一点（CategorySheetParityTest 用同一点取底色）。
        fun sample(): Color = book.captureToImage().toPixelMap()[5, 17]
        val rest = sample()
        book.performMouseInput { moveTo(center) }
        waitForIdle()
        val hovered = sample()
        assertTrue(rest.near(hovered), "hover tint: $rest -> $hovered")
        book.performMouseInput { press() }
        waitForIdle()
        val pressed = sample()
        assertTrue(rest.near(pressed), "press tint: $rest -> $pressed")
    }

    /**
     * 复检 g6：分组里整行宽的可点行获得键盘焦点时，四条边都看得到焦点框。以前框画在行外，被分组（圆角 10 的裁切）裁掉：
     * 分组里只有一行时一个像素都不变，中间行只剩上下两条线，第一行只剩底下一条。浅色、深色都查；托盘设置的折叠行同样。
     */
    @Test fun keyboardFocusRingIsVisibleOnGroupedRows() = listOf(false, true).forEach { dark ->
        fun ComposeUiTest.assertRingOnAllSides(label: String, node: SemanticsNodeInteraction, focus: () -> Unit = { node.requestFocus() }) {
            val bounds = node.getBoundsInRoot()
            val rest = onRoot().captureToImage().toPixelMap()
            focus()
            waitForIdle()
            node.assertIsFocused()
            val focused = onRoot().captureToImage().toPixelMap()
            val px = density.density
            val left = (bounds.left.value * px).toInt(); val right = (bounds.right.value * px).toInt() - 1
            val top = (bounds.top.value * px).toInt(); val bottom = (bounds.bottom.value * px).toInt() - 1
            val band = (5 * px).toInt()
            fun changed(xs: IntRange, ys: IntRange) = xs.sumOf { x -> ys.count { y -> !rest[x, y].near(focused[x, y], 24) } }
            val sides = mapOf(
                "left" to changed(left..left + band, top + band..bottom - band),
                "right" to changed(right - band..right, top + band..bottom - band),
                "top" to changed(left + band..right - band, top..top + band),
                "bottom" to changed(left + band..right - band, bottom - band..bottom),
            )
            val lengths = mapOf("left" to bottom - top - 2 * band, "right" to bottom - top - 2 * band, "top" to right - left - 2 * band, "bottom" to right - left - 2 * band)
            for ((side, count) in sides) {
                assertTrue(count >= lengths.getValue(side), "$label dark=$dark: focus ring missing on the $side side ($count changed pixels, $sides)")
            }
        }
        fun ComposeUiTest.show(content: @Composable () -> Unit) = setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) { GroupedForm { content() } }
        }
        // 只有一行的分组（一个进行中的任务很常见）。
        runDesktopComposeUiTest(520, 400) {
            show { CategoryContentsView(CategoryCommands.Contents(tasks = listOf(task("任务甲"))), now, zone, {}) }
            assertRingOnAllSides("single task row", onNodeWithText("任务甲"))
        }
        // 三行里的中间一行：先用鼠标点第一行（鼠标点过不留框，Windows 只给键盘焦点画框），再按 Tab 到第二行。
        runDesktopComposeUiTest(520, 500) {
            show { CategoryContentsView(CategoryCommands.Contents(tasks = listOf(task("任务甲"), task("任务乙"), task("任务丙"))), now, zone, {}) }
            val first = onNodeWithText("任务甲")
            val rest = onRoot().captureToImage().toPixelMap()
            first.performMouseInput { click(Offset(width - 6f, height / 2f)) }
            waitForIdle()
            first.assertIsFocused()
            val clicked = onRoot().captureToImage().toPixelMap()
            val b = first.getBoundsInRoot()
            val changed = (b.left.value.toInt() until b.right.value.toInt()).sumOf { x ->
                (b.top.value.toInt() until b.bottom.value.toInt()).count { y -> !rest[x, y].near(clicked[x, y], 24) }
            }
            assertEquals(0, changed, "dark=$dark: a mouse click leaves no focus ring on the row")
            assertRingOnAllSides("middle task row via Tab", onNodeWithText("任务乙")) { first.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Tab) } }
        }
        // 分类列表的第一行。
        runDesktopComposeUiTest(520, 500) {
            val entries = listOf(CategoryCommands.BrowserEntry(null, 1, 2, 3), CategoryCommands.BrowserEntry(null, 4, 5, 6))
            show { CategoryBrowserList(entries) {} }
            assertRingOnAllSides("first category row", onAllNodes(hasClickAction()).onFirst())
        }
        // 托盘设置「概况数据」折叠行（FormDisclosureRow，同样的写法）。
        runDesktopComposeUiTest(520, 300) {
            show { com.deadliner.windows.ui.components.FormGroup { com.deadliner.windows.ui.settings.FormDisclosureRow("概况数据", expanded = false, onToggle = {}) } }
            assertRingOnAllSides("disclosure row", onNodeWithText("概况数据"))
        }
    }

    /** 去掉涟漪后键盘焦点仍看得见：圆外 2 处出现 `t.onSurface` 的焦点框（同 ColorSwatch）。 */
    @Test fun focusedIconChoiceStillShowsAFocusRing() = runDesktopComposeUiTest(520, 700) {
        themed { CategoryFormView(CategoryForm(), {}) }
        val book = onNodeWithContentDescription("book")
        val bounds = book.getBoundsInRoot()
        fun ring(): Color = onRoot().captureToImage().toPixelMap()
            .let { it[(bounds.left.value - 2).toInt(), ((bounds.top + bounds.bottom).value / 2).toInt()] }
        val rest = ring()
        book.requestFocus()
        waitForIdle()
        val focused = ring()
        assertTrue(!rest.near(focused, 40) && focused.red < 0.3f, "no focus ring: $rest -> $focused")
    }
}
