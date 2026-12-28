package com.deadliner.windows.ui.archive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.categories.CategoryManagerSheet
import com.deadliner.windows.ui.categories.CategorySheetsHost
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.tasks.editor.TaskEditorSheet
import com.deadliner.windows.ui.tasks.filterMenu
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** 08 §1、§3–6。只在内存里的 Compose 场景上发语义命令。每例使用独立临时 Core。 */
@OptIn(ExperimentalTestApi::class)
class CategorySheetParityTest {
    private val language = Strings.language
    @BeforeTest fun setup() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restore() { Strings.language = language }

    private fun withModel(test: ComposeUiTest.(AppModel) -> Unit) {
        TestCore.open().use { core ->
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            TestAppModels.create(settings, core).use { model ->
                runDesktopComposeUiTest(1100, 850) { test(model) }
            }
        }
    }

    private fun ComposeUiTest.show(content: @Composable () -> Unit) = setContent {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            ModalLayer(remember { SheetHostState() }) { content() }
        }
    }

    private fun ComposeUiTest.awaitText(text: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun filterOpensCategoryDialog() = withModel { model ->
        val menu = filterMenu(model.taskList, emptyMap(), {}, { model.showingCategoryBrowser = true })
        menu.filterIsInstance<MenuEntry.Action>().single { it.label == "分类详情…" }.onClick()
        show { CategorySheetsHost(model) }
        awaitText("未分类")
        onNodeWithText("分类").assertIsDisplayed()
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "分类"))
            .assertWidthIsEqualTo(520.dp).assertHeightIsEqualTo(600.dp)
    }

    @Test fun editCancelKeyboardAndCustomColorRoundTrip() = withModel { model ->
        val commands = model.categoryCommands
        val first = runBlocking {
            val item = commands.list().first()
            commands.update(item.id, "自定义色", "book", "#356789")
            commands.list().first()
        }
        show { CategoryManagerSheet(commands, {}) }
        fun edit() {
            awaitText(first.name)
            onAllNodesWithText("编辑").onFirst().performClick()
            onNodeWithText("编辑分类").assertIsDisplayed()
        }
        edit()
        val field = onNode(hasSetTextAction())
        field.assertIsFocused().assertTextContains(first.name)
        val book = onNodeWithContentDescription("book")
        book.assertIsSelected()
        assertEquals(Color(0xFF356789).toArgb(), book.captureToImage().toPixelMap()[5, 17].toArgb())
        for (hex in CategoryCommands.COLORS) onNodeWithContentDescription("颜色 " + hex).assertIsNotSelected()
        field.performTextReplacement("   ")
        onNodeWithText("保存").assertIsNotEnabled()
        field.performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("编辑分类").assertExists()
        field.performTextReplacement("不保存")
        field.performKeyInput { pressKey(Key.Escape) }
        awaitText(first.name)
        assertEquals(first, runBlocking { commands.list().first() })
        edit()
        field.performTextReplacement("放弃更改")
        onNodeWithText("取消").performClick()
        awaitText(first.name)
        assertEquals(first, runBlocking { commands.list().first() })
        edit()
        onNodeWithText("保存").performClick()
        awaitText("管理分类")
        assertEquals(first, runBlocking { commands.list().first() })
        edit()
        field.performTextReplacement("新名称")
        field.performKeyInput { pressKey(Key.Enter) }
        awaitText("新名称")
        assertEquals(first.copy(name = "新名称"), runBlocking { commands.list().first() })
    }

    @Test fun formHasOrderedChoicesAndRecolorsTheSelectedIcon() = withModel { model ->
        model.showingNewCategory = true
        show { CategorySheetsHost(model) }
        onNode(hasSetTextAction()).assertIsFocused()
        onNodeWithText("分类名称", useUnmergedTree = true).assertExists()
        val swatches = CategoryCommands.COLORS.map { "颜色 " + it }
        val icons = CategoryCommands.ICON_KEYS
        assertEquals(8, swatches.size)
        assertEquals(36, icons.size)
        val choices = onAllNodes(isSelectable()).fetchSemanticsNodes()
        assertEquals(swatches + icons, choices.map { it.config[SemanticsProperties.ContentDescription].single() })
        for ((i, choice) in choices.withIndex()) {
            val size = if (i < swatches.size) 24 else 34
            assertEquals(size, choice.size.width)
            assertEquals(size, choice.size.height)
        }
        val icon = onNodeWithContentDescription("folder")
        icon.assertIsSelected()
        val pixels = icon.captureToImage().toPixelMap()
        assertEquals(Color(0xFF3B82F6).toArgb(), pixels[5, 17].toArgb())
        assertTrue((9..24).any { x -> (9..24).any { y -> pixels[x, y] == Color.White } })
        val other = onNodeWithContentDescription("book").captureToImage().toPixelMap()
        val bg = DeadlinerPalette.light.fieldBg.compositeOver(FormColors.light.group)
        assertTrue(kotlin.math.abs(bg.red - other[5, 17].red) < 0.01f)
        onNodeWithContentDescription("颜色 #10B981").performClick().assertIsSelected()
        icon.assertIsSelected()
        assertEquals(Color(0xFF10B981).toArgb(), icon.captureToImage().toPixelMap()[5, 17].toArgb())
    }

    private fun SemanticsNodeInteraction.assertRed() {
        val pixels = captureToImage().toPixelMap()
        // 允许不同字体的边缘抗锯齿。
        assertTrue((0 until pixels.width).any { x ->
            (0 until pixels.height).any { y -> pixels[x, y].let { it.red > it.green + 0.4f && it.red > it.blue + 0.4f } }
        }, "Expected red text")
    }

    @Test fun listAndConfirmationUseDestructiveColorAndCancellationPreservesData() = withModel { model ->
        val commands = model.categoryCommands
        val first = runBlocking { commands.list().first() }
        show { CategoryManagerSheet(commands, {}) }
        awaitText(first.name)
        val delete = onAllNodesWithText("删除").onFirst()
        delete.assertRed()
        delete.performClick()
        onNodeWithText("删除分类「" + first.name + "」？").assertIsDisplayed()
        onNodeWithText("使用这个分类的任务会变成无分类。启用同步后，删除也会同步到手机。").assertIsDisplayed()
        onAllNodesWithText("删除").onLast().assertRed()
        onNodeWithText("取消").performClick()
        assertEquals(first, runBlocking { commands.list().first() })
    }

    @Test fun staleEditShowsErrorBelowList() = withModel { model ->
        val commands = model.categoryCommands
        val first = runBlocking { commands.list().first() }
        show { CategoryManagerSheet(commands, {}) }
        awaitText(first.name)
        onAllNodesWithText("编辑").onFirst().performClick()
        runBlocking { commands.delete(first.id) }
        onNodeWithText("保存").performClick()
        val message = "分类不存在，可能已在其他设备上删除"
        // 同 Mac（A71 按推荐 a）：表单里不显示错误。保存失败后表单仍开着，「保存」恢复可用即失败已处理完。
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(hasText("保存") and hasClickAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText("编辑分类").assertIsDisplayed()
        onNodeWithText("取消").performClick()
        awaitText(message)
        val error = onNodeWithText(message).performScrollTo()
        error.assertIsDisplayed().assertRed()
        assertTrue(error.getBoundsInRoot().top >= onAllNodesWithText("编辑").onLast().getBoundsInRoot().bottom)
    }

    @Test fun nestedCreationSelectsAndPersistsTheNewCategory() = withModel { model ->
        var saved: String? = null
        show {
            TaskEditorSheet(model, TaskDraft(title = "临时样本"), {}, onSavedTask = { saved = it })
            CategorySheetsHost(model)
        }
        onNodeWithText("新建").performScrollTo().performClick()
        onNodeWithContentDescription("名称").performTextReplacement("嵌套分类")
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { model.editorNewCategory == null }
        awaitText("嵌套分类")
        onNodeWithText("嵌套分类").assertIsSelected()
        val id = runBlocking { model.categoryCommands.list().single { it.name == "嵌套分类" }.id }
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 5_000) { saved != null }
        assertEquals(id, runBlocking { model.taskCommands.draft(requireNotNull(saved))?.categoryId })
    }
}
