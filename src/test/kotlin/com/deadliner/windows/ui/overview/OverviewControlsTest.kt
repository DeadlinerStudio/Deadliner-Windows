package com.deadliner.windows.ui.overview

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.handleWindowKey
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.OverviewScope
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.DeadlinerCheckBox
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DropDownButton
import com.deadliner.windows.ui.components.LabeledComboBox
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SheetHostState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 05 加进公共组件的控件：复选框、下拉按钮、带标签的组合框、密码框；以及概览页的 Ctrl+←/→。 */
@OptIn(ExperimentalTestApi::class)
class OverviewControlsTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize()) { content() } }
        }
    }

    @Test
    fun checkBoxTogglesByClickAndSpace() = runDesktopComposeUiTest(400, 200) {
        var checked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        setContent { Themed { DeadlinerCheckBox(checked, { checked = it }, "显示逾期", Modifier.testTag("box"), enabled = enabled) } }
        onNodeWithTag("box").assertIsOff()
        onNodeWithText("显示逾期").performClick()
        onNodeWithTag("box").assertIsOn()
        onNodeWithTag("box").requestFocus()
        onNodeWithTag("box").performKeyInput { pressKey(Key.Spacebar) }
        assertEquals(false, checked)
        enabled = false
        waitForIdle()
        onNodeWithTag("box").assertIsNotEnabled()
        onNodeWithText("显示逾期").performClick()
        assertEquals(false, checked)
    }

    @Test
    fun dropDownButtonOpensItsEntries() = runDesktopComposeUiTest(400, 300) {
        var picked = 0
        setContent { Themed { DropDownButton("卡片排序", { listOf(MenuEntry.Action("示例菜单项", onClick = { picked++ })) }, Modifier.testTag("button")) } }
        val bounds = onNodeWithTag("button").getBoundsInRoot()
        assertEquals(24.dp, bounds.bottom - bounds.top)
        onNodeWithText("卡片排序").performClick()
        onNodeWithText("示例菜单项").performClick()
        assertEquals(1, picked)
        waitForIdle()
        onNodeWithText("示例菜单项").assertDoesNotExist()
    }

    /** 点开选一项；有焦点时 ↑ / ↓ 直接换，到头不动。 */
    @Test
    fun comboBoxSelectsByMenuAndArrowKeys() = runDesktopComposeUiTest(400, 300) {
        var selected by mutableStateOf("a")
        val options = listOf(Segment("a", "所选月"), Segment("b", "近30天"), Segment("c", "全部时间"))
        setContent { Themed { LabeledComboBox("范围", options, selected, { selected = it }, Modifier.testTag("picker")) } }
        val bounds = onNodeWithTag("picker").getBoundsInRoot()
        assertEquals(180.dp, bounds.right - bounds.left)
        onNodeWithContentDescription("范围").performClick()
        onNodeWithText("全部时间").performClick()
        assertEquals("c", selected)
        onNodeWithContentDescription("范围").requestFocus()
        onNodeWithContentDescription("范围").performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("c", selected)
        onNodeWithContentDescription("范围").performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("b", selected)
    }

    /** 参考图 en/desktop-tasks-*：「Range」加「Selected month」在 180 宽里显示完整，不省略。 */
    @Test
    fun englishRangeFitsTheComboBox() = runDesktopComposeUiTest(400, 200) {
        Strings.language = AppLanguage.EN
        val options = OverviewScope.entries.map { Segment(it, it.title) }
        setContent { Themed { LabeledComboBox(tr("范围"), options, OverviewScope.SELECTED_MONTH, {}) } }
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText("Selected month", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(false, layouts.single().isLineEllipsized(0))
    }

    @Test
    fun passwordFieldHidesItsText() = runDesktopComposeUiTest(400, 200) {
        setContent { Themed { Column { DeadlinerTextField("示例", {}, visualTransformation = PasswordVisualTransformation()) } } }
        val field = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).fetchSemanticsNode().config
        assertEquals("••", field[SemanticsProperties.EditableText].text)
        assertTrue(SemanticsProperties.Password in field)
    }

    @Test
    fun controlArrowsStepTheMonthOnlyOnTheOverviewPage() {
        val core = TestCore.open()
        val model = TestAppModels.create(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core)
        try {
            runDesktopComposeUiTest(200, 200) {
                val steps = mutableListOf<Int>()
                var unhandled = 0
                setContent {
                    Box(Modifier.size(50.dp).onKeyEvent { event -> handleWindowKey(event, model).also { if (!it) unhandled++ } }.testTag("window").focusable())
                }
                onNodeWithTag("window").requestFocus()
                fun press(key: Key) = onNodeWithTag("window").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }

                model.overviewMonthStep = { steps += it; true }
                model.page = Page.TASKS
                press(Key.DirectionLeft)
                assertEquals(emptyList(), steps, "只在概览页有效")
                model.page = Page.OVERVIEW
                press(Key.DirectionLeft)
                press(Key.DirectionRight)
                assertEquals(listOf(-1, 1), steps)
                onNodeWithTag("window").performKeyInput { pressKey(Key.DirectionLeft) }
                assertEquals(2, steps.size, "没有按 Ctrl")

                model.overviewMonthStep = { false }
                unhandled = 0
                press(Key.DirectionRight)
                assertTrue(unhandled >= 4, "页面不处理时不消费：Ctrl 与方向键的按下、松开都没有消费")
            }
        } finally {
            model.close()
            core.close()
        }
    }
}
