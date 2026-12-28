package com.deadliner.windows.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.tray.UpcomingRange
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormPickerRow
import com.deadliner.windows.ui.components.FormSecureFieldRow
import com.deadliner.windows.ui.components.FormTextFieldRow
import com.deadliner.windows.ui.components.FormToggleRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.settings.FormCaptionRow
import com.deadliner.windows.ui.settings.FormColorRow
import com.deadliner.windows.ui.settings.FormDisclosureRow
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 07 的表单行：放不下时换行的标签行、下拉行、文本 / 密码行、带缩进与说明的开关、说明行、折叠行、颜色行。 */
@OptIn(ExperimentalTestApi::class)
class SettingsFormRowsTest {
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

    /** 行宽 549 + 左右各 10（真实设置窗口的分组宽）。 */
    @Composable
    private fun Themed(width: Dp = 569.dp, content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
            ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize()) { Column(Modifier.width(width)) { content() } } }
        }
    }

    /** 各段等宽（参考图 `settings-menuBar-*`），所以英文放不下。 */
    @Composable
    private fun RangeRow(extra: Modifier = Modifier) = FormLabeledRow(tr("即将到期范围"), extra.testTag("row")) {
        SegmentedControl(UpcomingRange.entries.map { Segment(it, it.title) }, UpcomingRange.ALL, {}, Modifier.testTag("control"), height = 24.dp, equalWidths = true)
    }

    /** G15：放得下时一行；放不下时标签在上、控件右对齐在下。 */
    @Test
    fun labeledRowWrapsWhenTheControlDoesNotFit() = runDesktopComposeUiTest(700, 300) {
        var width by mutableStateOf(569.dp)
        setContent { Themed(width) { RangeRow() } }
        assertEquals(FormMetrics.rowHeight, onNodeWithTag("row").getBoundsInRoot().height)
        val control = onNodeWithTag("control").getBoundsInRoot()
        assertEquals(559f, control.right.value, 0.6f)

        val label = onNodeWithText("即将到期范围").getBoundsInRoot()
        width = control.width + 20.dp + 60.dp
        waitForIdle()
        val row = onNodeWithTag("row").getBoundsInRoot()
        val wrapped = onNodeWithTag("control").getBoundsInRoot()
        assertEquals((width - 10.dp).value, wrapped.right.value, 0.6f, "右对齐")
        assertTrue(wrapped.top > onNodeWithText("即将到期范围").getBoundsInRoot().bottom - 2.dp)
        assertEquals(control.width.value, wrapped.width.value, 0.6f)
        assertEquals(label.top.value, onNodeWithText("即将到期范围").getBoundsInRoot().top.value, 1f, "标签位置不变")
        assertTrue(row.height in 50.dp..70.dp, "${row.height}")
    }

    @Test
    fun pickerRowShowsTheValueOpensAMenuAndStepsWithArrowKeys() = runDesktopComposeUiTest(700, 400) {
        var value by mutableIntStateOf(15)
        val options = listOf(0 to "仅手动", 15 to "每 15 分钟", 30 to "每 30 分钟").map { (minutes, title) -> Segment(minutes, title) }
        setContent { Themed { FormPickerRow("后台同步", options, value, { value = it }, Modifier.testTag("row")) } }
        val trigger = onNodeWithContentDescription("后台同步")
        assertEquals(24.dp, trigger.getBoundsInRoot().height)
        val width = trigger.getBoundsInRoot().width
        onNodeWithText("每 15 分钟").assertExists()

        trigger.performClick()
        waitForIdle()
        onNodeWithText("每 30 分钟").performClick()
        waitForIdle()
        assertEquals(30, value)
        assertEquals(width, trigger.getBoundsInRoot().width, "换选项不改宽度")

        trigger.requestFocus()
        trigger.performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals(30, value, "已是最后一项")
        trigger.performKeyInput { pressKey(Key.DirectionUp); }
        waitForIdle()
        trigger.performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertEquals(0, value)

        value = 7
        waitForIdle()
        onNodeWithText("仅手动").assertDoesNotExist()
        trigger.assertExists()
    }

    @Test
    fun rowHeightsMatchTheReferenceMeasurements() = runDesktopComposeUiTest(700, 600) {
        setContent {
            Themed {
                Column(Modifier.testTag("picker")) { FormPickerRow("深浅色", listOf(Segment(0, "跟随系统")), 0, {}) }
                Column(Modifier.testTag("toggle")) { FormToggleRow("开关", true, {}, indent = 16.dp) }
                Column(Modifier.testTag("detail")) { FormToggleRow("今天到期", false, {}, enabled = false, detail = "今天剩余时间内到期的任务") }
                Column(Modifier.testTag("caption")) { FormCaptionRow("说明") }
                Column(Modifier.testTag("disclosure")) { FormDisclosureRow("概况数据", false, {}) }
                Column(Modifier.testTag("color")) { FormColorRow("进行中", Color.Red, {}) }
                Column(Modifier.testTag("text")) { FormTextFieldRow("用户名", "", {}) }
            }
        }
        fun height(tag: String) = onNodeWithTag(tag).getBoundsInRoot().height.value
        // 37.5、36.5：测试的 density 是 1，取整到整像素。
        assertEquals(37.5f, height("picker"), 0.5f)
        assertEquals(36.5f, height("toggle"), 0.5f)
        assertEquals(40f, height("detail"), 0.5f)
        assertEquals(36f, height("caption"), 0.5f)
        assertEquals(44f, height("disclosure"), 0.01f)
        assertEquals(44f, height("color"), 0.01f)
        assertEquals(36f, height("text"), 0.01f)
        assertEquals(26f, onNodeWithText("开关").getBoundsInRoot().left.value, 0.6f, "缩进 16")
        onNodeWithContentDescription("今天到期").assertIsNotEnabled()
    }

    @Test
    fun disclosureTogglesWithMouseAndKeyboard() = runDesktopComposeUiTest(700, 200) {
        var expanded by mutableStateOf(false)
        setContent { Themed { FormDisclosureRow("概况数据", expanded, { expanded = !expanded }, Modifier.testTag("row")) } }
        onNodeWithTag("row").performClick()
        assertTrue(expanded)
        onNodeWithTag("row").requestFocus()
        onNodeWithTag("row").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertTrue(!expanded)
        onNodeWithTag("row").performKeyInput { pressKey(Key.Spacebar) }
        waitForIdle()
        assertTrue(expanded)
    }

    @Test
    fun colorRowPicksAndResets() = runDesktopComposeUiTest(700, 200) {
        var picks = 0
        var reset: (() -> Unit)? by mutableStateOf(null)
        var resets = 0
        setContent { Themed { FormColorRow("进行中", Color.Red, { picks += 1 }, onReset = reset) } }
        onNodeWithContentDescription("进行中").performClick()
        assertEquals(1, picks)
        onNodeWithText("恢复默认").assertDoesNotExist()
        reset = { resets += 1 }
        waitForIdle()
        onNodeWithText("恢复默认").performClick()
        assertEquals(1, resets)
    }

    @Test
    fun textFieldRowEditsAndAlignsItsPlaceholderRight() = runDesktopComposeUiTest(700, 200) {
        var value by mutableStateOf("")
        setContent { Themed { FormTextFieldRow("服务器地址", value, { value = it }, placeholder = "https://dav.example.com") } }
        val placeholder = onNodeWithText("https://dav.example.com", useUnmergedTree = true)
        assertTrue(placeholder.getBoundsInRoot().right.value > 555f, "${placeholder.getBoundsInRoot()}")
        onNodeWithContentDescription("服务器地址").performTextInput("https://a.example")
        waitForIdle()
        assertEquals("https://a.example", value)
        placeholder.assertDoesNotExist()
    }

    /** 输入的文字也右对齐（参考图 `settings-sync-*`）：像素检查行的左半边没有文字、右边有。 */
    @Test
    fun fieldTextIsRightAligned() = runDesktopComposeUiTest(700, 200) {
        setContent {
            Themed {
                Column(Modifier.testTag("text")) { FormTextFieldRow("", "abcdef", {}) }
                Column(Modifier.testTag("secure")) { FormSecureFieldRow("", "abcdef", {}) }
            }
        }
        for (tag in listOf("text", "secure")) {
            val image = onNodeWithTag(tag).captureToImage().toPixelMap()
            val inked = (0 until image.width).filter { x -> (0 until image.height).any { y -> image[x, y].let { it.alpha > 0.5f && it.red < 0.5f } } }
            assertTrue(inked.first() > 450, "$tag: ${inked.first()}")
            assertTrue(inked.last() in 550..559, "$tag: ${inked.last()}")
        }
    }

    /** 密码行：屏幕上、朗读里都没有原文；Ctrl+C / Ctrl+X 不把密码放进剪贴板，Ctrl+X 也不删。 */
    @Suppress("DEPRECATION")
    @Test
    fun secureFieldHidesItsTextAndCannotBeCopied() = runDesktopComposeUiTest(700, 200) {
        var value by mutableStateOf("")
        val clipboard = object : ClipboardManager {
            var copied: AnnotatedString? = null
            override fun getText(): AnnotatedString? = copied
            override fun setText(annotatedString: AnnotatedString) { copied = annotatedString }
        }
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                Themed { FormSecureFieldRow("应用密码", value, { value = it }, placeholder = "已保存，留空则不修改") }
            }
        }
        val field = onNodeWithContentDescription("应用密码")
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        field.performTextInput("test-app-password")
        waitForIdle()
        assertEquals("test-app-password", value)
        field.assertTextEquals("●".repeat(value.length))
        field.performKeyInput {
            for (modifier in listOf(Key.CtrlLeft, Key.MetaLeft)) {
                withKeyDown(modifier) { pressKey(Key.A); pressKey(Key.C); pressKey(Key.X); pressKey(Key.Insert) }
            }
            withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) }
        }
        waitForIdle()
        assertNull(clipboard.copied)
        assertEquals("test-app-password", value)
    }

    /** 自检图（没有参考图）：所有行放在一张表单里，英文的「Due-soon range」换行。 */
    @Test
    fun rendersRowGallery() {
        ReferenceShots.renderAll("frame-settings-rows", 609, 560) {
            GroupedForm(Modifier.fillMaxSize()) {
                FormGroup(header = tr("菜单栏")) {
                    FormToggleRow(tr("今日概况"), true, {}, indent = 16.dp)
                    FormDivider()
                    FormDisclosureRow(tr("概况数据（最多 %lld 项，已选 %lld）", 4, 4), true, {})
                    FormToggleRow(tr("今天到期"), true, {}, indent = 16.dp, detail = tr("今天剩余时间内到期的任务"))
                    FormToggleRow(tr("明天到期"), false, {}, enabled = false, indent = 16.dp, detail = tr("明天到期的任务"))
                    FormDivider()
                    RangeRow()
                    FormDivider()
                    FormPickerRow(tr("深浅色"), listOf(Segment(0, tr("跟随系统")), Segment(1, tr("浅色"))), 0, {})
                    FormDivider()
                    FormTextFieldRow(tr("用户名"), "", {}, placeholder = tr("请填写用户名"))
                    FormDivider()
                    FormSecureFieldRow(tr("应用密码"), "12345678", {})
                    FormDivider()
                    FormColorRow(tr("进行中"), Color(0xFF6BA6FF), {}, onReset = {})
                    FormDivider()
                    FormLabeledRow(tr("导出备份")) { StandardButton(tr("导出…"), {}, height = 24.dp) }
                    FormDivider()
                    FormCaptionRow(tr("整体缩放主窗口的侧栏和页面内容；设置窗口与弹窗保持系统大小。"))
                }
            }
        }
    }
}
