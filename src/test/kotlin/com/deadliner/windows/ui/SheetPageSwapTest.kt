package com.deadliner.windows.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHeaderButton
import com.deadliner.windows.ui.components.SheetHostState
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronLeft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 同一个弹窗里换页：`pageKey` 重新放焦点、`onPreviewKey`、标题左边的返回按钮（08 分类详情与管理分类要用）。 */
@OptIn(ExperimentalTestApi::class)
class SheetPageSwapTest {
    private fun ComposeUiTest.show(content: @Composable () -> Unit) = setContent {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            val host = remember { SheetHostState() }
            ModalLayer(host) { content() }
        }
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    /** 复盘导出和统计分享可单独显示。没有 ModalLayer 时，首次排版后无需先点击卡片即可用键盘。 */
    @Test
    fun standaloneSheetReceivesEnterAndEscapeWithoutAClick() = runDesktopComposeUiTest(800, 600) {
        var closed = 0
        var primary = 0
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                DeadlinerSheet("S", onDismissRequest = { closed++ }, onPrimary = { primary++ }) { Text("contents") }
            }
        }
        waitForIdle()
        press(Key.Enter)
        press(Key.Escape)
        assertEquals(1, primary)
        assertEquals(1, closed)
    }

    /** 有焦点的行随换页离开组合，Esc、Enter 仍然送到弹窗；快捷键从 `onPreviewKey` 收到。 */
    @Test
    fun keysStillReachTheSheetAfterThePageChanges() = runDesktopComposeUiTest(800, 600) {
        var pushed by mutableStateOf(false)
        var closed = 0
        var primary = 0
        var left = 0
        show {
            DeadlinerSheet(
                "S",
                onDismissRequest = { if (pushed) pushed = false else closed++ },
                onPrimary = { primary++ },
                pageKey = pushed,
                onPreviewKey = { e ->
                    val mine = e.key == Key.DirectionLeft
                    if (mine && e.type == KeyEventType.KeyDown) left++
                    mine
                },
            ) {
                if (pushed) Text("contents") else Text("row", Modifier.testTag("row").clickable { pushed = true })
            }
        }
        waitForIdle()
        onNodeWithTag("row").requestFocus()
        press(Key.Enter)
        assertTrue(pushed)
        assertEquals(0, primary)
        press(Key.DirectionLeft)
        press(Key.Enter)
        assertEquals(1 to 1, left to primary)
        press(Key.Escape)
        assertTrue(!pushed)
        press(Key.Escape)
        assertEquals(1, closed)
    }

    /** 换到表单时焦点给 `initialFocus`，换回列表给卡片本身。 */
    @Test
    fun initialFocusFollowsThePage() = runDesktopComposeUiTest(800, 600) {
        var form by mutableStateOf(false)
        var closed = 0
        val name = FocusRequester()
        show {
            DeadlinerSheet(
                "S",
                onDismissRequest = { if (form) form = false else closed++ },
                initialFocus = if (form) name else null,
                pageKey = form,
            ) {
                if (form) DeadlinerTextField("", {}, Modifier.testTag("name"), focusRequester = name) else Text("list")
            }
        }
        waitForIdle()
        form = true
        waitForIdle()
        onNodeWithTag("name", useUnmergedTree = true).assertIsFocused()
        press(Key.Escape)
        assertTrue(!form)
        press(Key.Escape)
        assertEquals(1, closed)
    }

    /** 返回按钮：左 20、28 见方、隔 8 是标题；没有时标题左 20，不变。 */
    @Test
    fun navigationIconSitsLeftOfTheTitle() = runDesktopComposeUiTest(800, 600) {
        var back by mutableStateOf(true)
        show {
            DeadlinerSheet(
                "工作",
                onDismissRequest = {},
                navigationIcon = if (back) ({ SheetHeaderButton(Icons.Regular.ChevronLeft, "返回", {}, Modifier.testTag("back")) }) else null,
            ) { Text("contents") }
        }
        waitForIdle()
        val button = onNodeWithTag("back").getBoundsInRoot()
        assertEquals(28.dp, button.right - button.left)
        val title = onNodeWithText("工作").getBoundsInRoot()
        assertEquals(8f, (title.left - button.right).value, 0.6f)
        back = false
        waitForIdle()
        assertEquals(button.left.value, onNodeWithText("工作").getBoundsInRoot().left.value, 0.6f)
    }
}
