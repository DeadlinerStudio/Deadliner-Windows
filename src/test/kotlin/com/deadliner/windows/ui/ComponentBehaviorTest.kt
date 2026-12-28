package com.deadliner.windows.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.CategoryIcons
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.LocalSearchFocusRequest
import com.deadliner.windows.ui.components.MenuButton
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SearchField
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.contextMenu
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Filter
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 公共组件的键盘与指针行为：sheet 的 Enter / Ctrl+Enter / Esc、确认框默认与取消按钮、遮罩挡住下面的点按、
 * 菜单按钮与右键菜单、搜索框随 Ctrl+F 计数获得焦点，以及弹窗开着时的菜单命令（gaps §1.6）。
 */
@OptIn(ExperimentalTestApi::class)
class ComponentBehaviorTest {
    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true, content = content)
    }

    @Test
    fun sheetEnterRunsPrimaryAndEscapeDismisses() = runDesktopComposeUiTest(800, 600) {
        var primary = 0
        var dismissed = 0
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    DeadlinerSheet("Sheet", onDismissRequest = { dismissed++ }, onPrimary = { primary++ }) { Text("body") }
                }
            }
        }
        waitForIdle()
        onNodeWithText("body").performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, primary)
        onNodeWithText("body").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(2, primary)
        onNodeWithText("body").performKeyInput { pressKey(Key.Escape) }
        assertEquals(1, dismissed)
    }

    @Test
    fun disabledPrimaryIgnoresEnter() = runDesktopComposeUiTest(800, 600) {
        var primary = 0
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    DeadlinerSheet("Sheet", onDismissRequest = {}, primaryEnabled = false, onPrimary = { primary++ }) { Text("body") }
                }
            }
        }
        waitForIdle()
        onNodeWithText("body").performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("body").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(0, primary)
    }

    @Test
    fun textFieldsFollowEnterRules() = runDesktopComposeUiTest(800, 600) {
        var primary = 0
        var single by mutableStateOf("a")
        var multi by mutableStateOf("b")
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    DeadlinerSheet("Sheet", onDismissRequest = {}, onPrimary = { primary++ }) {
                        DeadlinerTextField(single, { single = it }, Modifier.testTag("single"))
                        DeadlinerTextField(multi, { multi = it }, Modifier.testTag("multi"), singleLine = false)
                    }
                }
            }
        }
        waitForIdle()
        // 单行：Enter = 主按钮。
        onNodeWithTag("single").requestFocus()
        onNodeWithTag("single").performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, primary)
        // 多行：Enter 换行，Ctrl+Enter = 主按钮。
        onNodeWithTag("multi").requestFocus()
        onNodeWithTag("multi").performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, primary)
        assertTrue(multi.contains("\n"), "Enter inserts a newline in multi-line fields: '$multi'")
        onNodeWithTag("multi").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(2, primary)
    }

    @Test
    fun confirmDialogKeysAndButtons() = runDesktopComposeUiTest(800, 600) {
        val log = mutableListOf<String>()
        var open by mutableStateOf(true)
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    if (open) {
                        ConfirmDialog(
                            title = "Title",
                            message = "Message",
                            buttons = listOf(
                                DialogButton("OK", DialogButtonRole.DEFAULT) { log += "ok" },
                                DialogButton("Cancel", DialogButtonRole.CANCEL) { log += "cancel" },
                            ),
                            onDismissRequest = { log += "dismiss" },
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Message").performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("dismiss", "ok"), log)
        log.clear()
        onNodeWithText("Message").performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf("dismiss", "cancel"), log)
        log.clear()
        onNodeWithText("Cancel").performClick()
        assertEquals(listOf("dismiss", "cancel"), log)
    }

    @Test
    fun scrimBlocksContentBehindModal() = runDesktopComposeUiTest(800, 600) {
        var clicks = 0
        var open by mutableStateOf(false)
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    Box(Modifier.fillMaxSize()) {
                        Text("behind", Modifier.size(200.dp).clickable { clicks++ })
                    }
                    if (open) DeadlinerSheet("Sheet", onDismissRequest = { open = false }, width = 200.dp, height = 100.dp) { Text("body") }
                }
            }
        }
        onNodeWithText("behind").performClick()
        assertEquals(1, clicks)
        open = true
        waitForIdle()
        onNodeWithText("behind").performClick()
        assertEquals(1, clicks, "the scrim swallows the click")
        open = false
        waitForIdle()
        onNodeWithText("behind").performClick()
        assertEquals(2, clicks)
    }

    @Test
    fun menuButtonOpensAndRunsItemsWithMouseAndKeyboard() = runDesktopComposeUiTest(800, 600) {
        val log = mutableListOf<String>()
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    MenuButton(Icons.Regular.Filter, "menu", entries = {
                        listOf(
                            MenuEntry.Action("Item A") { log += "a" },
                            MenuEntry.Divider,
                            MenuEntry.Action("Item B") { log += "b" },
                            MenuEntry.Action("Disabled", enabled = false) { log += "disabled" },
                            MenuEntry.Submenu("More", listOf(MenuEntry.Action("Child") { log += "child" })),
                        )
                    })
                }
            }
        }
        onNodeWithContentDescription("menu").performClick()
        waitForIdle()
        onNodeWithText("Item B").performClick()
        waitForIdle()
        assertEquals(listOf("b"), log)
        assertTrue(onAllNodesWithText("Item A").fetchSemanticsNodes().isEmpty(), "menu closes after activation")

        // 键盘：↓ 从第一项开始、跳过分隔线和禁用项，Enter 执行。
        onNodeWithContentDescription("menu").performClick()
        waitForIdle()
        onNodeWithText("Item A").performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown) }
        onNodeWithText("Item A").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("b", "b"), log)

        // 子菜单：→ 展开，Enter 执行子项；Esc 关闭。
        onNodeWithContentDescription("menu").performClick()
        waitForIdle()
        onNodeWithText("Item A").performKeyInput { pressKey(Key.DirectionUp); pressKey(Key.DirectionRight) }
        waitForIdle()
        onNodeWithText("Item A").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("b", "b", "child"), log)
        onNodeWithContentDescription("menu").performClick()
        waitForIdle()
        onNodeWithText("Item A").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(onAllNodesWithText("Item A").fetchSemanticsNodes().isEmpty(), "Esc closes the menu")
    }

    /**
     * 带悬停提示的菜单按钮：键盘打开菜单、Esc 关闭后焦点回到按钮（菜单开着时只关提示，按钮不被重建；
     * 原先在 `HelpTooltip { button() }` 与 `button()` 之间切换，关菜单后焦点丢失）。
     */
    @Test
    fun menuButtonKeyboardMenuReturnsFocus() = runDesktopComposeUiTest(800, 600) {
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    MenuButton(Icons.Regular.Filter, "menu", entries = { listOf(MenuEntry.Action("Item A") {}) })
                }
            }
        }
        val button = onNodeWithContentDescription("menu")
        button.requestFocus()
        waitForIdle()
        button.assertIsFocused()
        button.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithText("Item A").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(onAllNodesWithText("Item A").fetchSemanticsNodes().isEmpty(), "Esc closes the menu")
        onNodeWithContentDescription("menu").assertIsFocused()
    }

    /**
     * 分类标签图标的墨迹与 Mac 10pt Semibold 的 SF Symbol 等大（[CategoryIcons.glyphPointSize]；同字号的 Fluent 图标多数偏小）。
     * 放大 10 倍渲染，期望值为 SF 墨迹框宽、高的几何平均（2026-12-10 用 SwiftUI `ImageRenderer` 16 倍实测），容差 3%。
     */
    @Test
    fun categoryGlyphsMatchSfInk() = runDesktopComposeUiTest(400, 400) {
        val sfInk = mapOf(
            "home" to (12.12 to 10.62), "briefcase" to (11.75 to 9.88), "book" to (11.12 to 9.38), "edit" to (8.38 to 8.38),
            "tag" to (11.25 to 11.25), "gaming" to (14.44 to 9.12), "folder" to (11.25 to 9.25), "reading" to (8.5 to 10.62),
        )
        var key by mutableStateOf("folder")
        setContent {
            Themed {
                Box(Modifier.size(400.dp).testTag("glyph"), contentAlignment = Alignment.Center) {
                    SymbolIcon(CategoryIcons.icon(key), CategoryIcons.glyphPointSize(key) * 10, Color.Black)
                }
            }
        }
        for ((name, ink) in sfInk) {
            key = name
            waitForIdle()
            val map = onNodeWithTag("glyph").captureToImage().toPixelMap()
            fun isInk(x: Int, y: Int) = map[x, y].alpha > 0.4f && map[x, y].red < 0.6f
            val xs = (0 until map.width).filter { x -> (0 until map.height).any { y -> isInk(x, y) } }
            val ys = (0 until map.height).filter { y -> (0 until map.width).any { x -> isInk(x, y) } }
            val actual = sqrt((xs.last() - xs.first() + 1.0) * (ys.last() - ys.first() + 1.0)) / 10
            val expected = sqrt(ink.first * ink.second)
            assertEquals(expected, actual, expected * 0.03, name)
        }
        // 每个图标都有自己的系数；未知 key 同 folder。
        assertEquals(CategoryIcons.glyphPointSize(CategoryIcons.DEFAULT), CategoryIcons.glyphPointSize("no-such-icon"))
        assertTrue(CategoryIcons.keys.all { CategoryIcons.glyphPointSize(it) in 8f..14f })
    }

    @Test
    fun contextMenuOpensOnSecondaryClick() = runDesktopComposeUiTest(800, 600) {
        val log = mutableListOf<String>()
        setContent {
            Themed {
                ModalLayer(SheetHostState()) {
                    Column {
                        Text("target", Modifier.size(200.dp).testTag("target").contextMenu {
                            listOf(MenuEntry.Action("Context item") { log += "ctx" })
                        })
                    }
                }
            }
        }
        onNodeWithTag("target").performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithText("Context item").performClick()
        waitForIdle()
        assertEquals(listOf("ctx"), log)
        assertTrue(onAllNodesWithText("Context item").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun searchFieldFocusesOnRequestCounterChange() = runDesktopComposeUiTest(800, 600) {
        var request by mutableIntStateOf(3)
        var text by mutableStateOf("")
        setContent {
            Themed {
                CompositionLocalProvider(LocalSearchFocusRequest provides request) {
                    SearchField(text, { text = it }, "Search")
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription("Search").assertIsNotFocused()
        request += 1
        waitForIdle()
        onNodeWithContentDescription("Search").assertIsFocused()
    }

    @Test
    fun menuCommandsRespectOpenModal() {
        val core = TestCore.open()
        val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())
        try {
            val entry = model.sheets.add({}, {}, animate = false)
            assertTrue(model.isModalOpen)
            val search = model.searchFocusRequest
            val activation = model.mainWindowActivation
            model.focusSearch()
            model.quickAdd()
            model.newCategory()
            model.newTask()
            assertEquals(search, model.searchFocusRequest)
            assertFalse(model.showingQuickAdd)
            assertFalse(model.showingNewCategory)
            assertNull(model.taskList.editor, "Ctrl+N does not open an editor over another modal")
            assertTrue(model.mainWindowActivation > activation, "commands still bring the window to front")

            // 编辑器开着时 Ctrl+N 换成空白草稿（Mac AppModel.swift:294-297）。
            model.taskList.editor = TaskListStore.EditorRequest(TaskDraft(title = "draft"))
            model.newTask()
            assertEquals("", model.taskList.editor?.draft?.title)

            model.taskList.editor = null
            model.sheets.beginExit(entry)
            assertFalse(model.isModalOpen, "exiting layers do not count")
            model.quickAdd()
            assertTrue(model.showingQuickAdd)
            model.focusSearch()
            assertEquals(search + 1, model.searchFocusRequest)
        } finally {
            model.close()
            core.close()
        }
    }
}
