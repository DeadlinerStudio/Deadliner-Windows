package com.deadliner.windows.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormPickerRow
import com.deadliner.windows.ui.components.FormPushButton
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.LocalPendingEdits
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.NumberStepperRow
import com.deadliner.windows.ui.components.PendingEdits
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.components.SpinButtons
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.tasks.editor.OptionalDateRow
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 04 加进公共组件的表单控件：步进钮、数字步进行的提交时机、下拉选择、推按钮、等宽分段、文字命令栏按钮、透明底表单、必填日期行。 */
@OptIn(ExperimentalTestApi::class)
class FormControlsTest {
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
    private fun Themed(dark: Boolean = false, content: @Composable () -> Unit) {
        DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
            ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize()) { content() } }
        }
    }

    // MARK: 步进钮

    @Test
    fun spinButtonsStepByClickAndArrowKeysAndStopAtLimits() = runDesktopComposeUiTest(400, 200) {
        var value by mutableIntStateOf(2)
        setContent {
            Themed {
                SpinButtons({ value += 1 }, { value -= 1 }, Modifier.testTag("spin"), upEnabled = value < 3, downEnabled = value > 1)
            }
        }
        onNodeWithContentDescription("增加").performClick()
        assertEquals(3, value)
        onNodeWithContentDescription("增加").assertIsNotEnabled()
        onNodeWithTag("spin").requestFocus()
        onNodeWithTag("spin").performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals(3, value, "up is disabled at the limit")
        onNodeWithTag("spin").performKeyInput {
            pressKey(Key.DirectionDown)
            withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionDown) }
        }
        assertEquals(2, value)
        onNodeWithTag("spin").performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals(1, value)
        onNodeWithContentDescription("减少").assertIsNotEnabled()
        onNodeWithContentDescription("增加").assertIsEnabled()
    }

    /** 按住连续步进（Mac `Stepper` 也是），松开时不再多走一步；之后单击仍走一步。 */
    @Test
    fun holdingASpinButtonRepeats() = runDesktopComposeUiTest(400, 200) {
        var value by mutableIntStateOf(0)
        setContent { Themed { SpinButtons({ value += 1 }, {}) } }
        mainClock.autoAdvance = false
        val up = onNodeWithContentDescription("增加")
        up.performMouseInput { moveTo(center); press() }
        mainClock.advanceTimeBy(300)
        assertEquals(0, value, "nothing before the repeat delay")
        mainClock.advanceTimeBy(1_000)
        assertTrue(value in 10..18, "repeats while held: $value")
        up.performMouseInput { release() }
        val released = value
        mainClock.advanceTimeBy(1_000)
        assertEquals(released, value, "releasing does not add a step")
        mainClock.autoAdvance = true
        up.performClick()
        assertEquals(released + 1, value)
    }

    // MARK: 数字步进行

    private class Number(initial: Int) {
        var value by mutableIntStateOf(initial)
        val commits = mutableListOf<Int>()
    }

    @Composable
    private fun NumberRow(number: Number, range: IntRange = 1..100_000) {
        NumberStepperRow("目标次数", number.value, { number.commits += it; number.value = it }, range)
    }

    private fun ComposeUiTest.field() = onNodeWithContentDescription("目标次数")

    @Test
    fun numberFieldCommitsOnBlurNotWhileTyping() = runDesktopComposeUiTest(500, 300) {
        val number = Number(2000)
        setContent { Themed { Column { NumberRow(number); StandardButton("别处", {}) } } }
        field().assertTextEquals("2000")
        field().requestFocus()
        field().performTextReplacement("250")
        waitForIdle()
        assertEquals(emptyList(), number.commits)
        onNodeWithText("别处").requestFocus()
        waitForIdle()
        assertEquals(listOf(250), number.commits)

        // 没改、规范写法相同：不回调；解析不了：恢复原值。
        field().requestFocus()
        field().performTextReplacement("0250")
        onNodeWithText("别处").requestFocus()
        waitForIdle()
        field().assertTextEquals("250")
        field().requestFocus()
        field().performTextReplacement("1,000")
        onNodeWithText("别处").requestFocus()
        waitForIdle()
        field().assertTextEquals("250")
        assertEquals(listOf(250), number.commits)

        // 超出步进范围的值照样提交，由调用方校验。
        for ((typed, value) in listOf("0" to 0, "-3" to -3, "200000" to 200_000)) {
            field().requestFocus()
            field().performTextReplacement(typed)
            onNodeWithText("别处").requestFocus()
            waitForIdle()
            assertEquals(value, number.value)
            field().assertTextEquals(value.toString())
        }
        onNodeWithContentDescription("增加").assertIsNotEnabled()
    }

    /** 每点一下步进就提交，以框里正在改的数为基数，结果限制在范围内；数字框里上下键同样。 */
    @Test
    fun steppingCommitsFromTheTypedNumberAndClamps() = runDesktopComposeUiTest(500, 300) {
        val number = Number(5)
        setContent { Themed { NumberRow(number, 1..10) } }
        onNodeWithContentDescription("增加").performClick()
        field().assertTextEquals("6")
        field().requestFocus()
        field().performTextReplacement("8")
        onNodeWithContentDescription("减少").performClick()
        waitForIdle()
        assertEquals(listOf(6, 7), number.commits)
        // 步进后正好等于原值：框里也要回到它。
        field().performTextReplacement("8")
        onNodeWithContentDescription("减少").performClick()
        waitForIdle()
        field().assertTextEquals("7")
        field().performKeyInput { pressKey(Key.DirectionUp) }
        field().performTextReplacement("-20")
        waitForIdle()
        onNodeWithContentDescription("减少").assertIsNotEnabled()
        onNodeWithContentDescription("增加").performClick()
        waitForIdle()
        assertEquals(listOf(6, 7, 8, 1), number.commits)
        field().assertTextEquals("1")
    }

    /** 回车先提交再触发弹窗的主按钮；Ctrl+Enter 与点按钮由弹窗先 [PendingEdits.flush]。 */
    @Test
    fun savingSeesTheNumberStillBeingTyped() = runDesktopComposeUiTest(800, 600) {
        val number = Number(1)
        val edits = PendingEdits()
        val saved = mutableListOf<Int>()
        val save = { edits.flush(); saved += number.value }
        setContent {
            Themed {
                DeadlinerSheet("习惯", onDismissRequest = {}, onPrimary = save, footer = { StandardButton("保存", save) }) {
                    CompositionLocalProvider(LocalPendingEdits provides edits) { NumberRow(number) }
                }
            }
        }
        waitForIdle()
        field().requestFocus()
        field().performTextReplacement("5")
        field().performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf(5), saved)
        field().performTextReplacement("6")
        field().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        assertEquals(listOf(5, 6), saved)
        field().performTextReplacement("7")
        onNodeWithText("保存").performClick()
        assertEquals(listOf(5, 6, 7), saved)
        assertEquals(listOf(5, 6, 7), number.commits)
    }

    /** 没有 [PendingEdits] 时回车也先提交：弹窗的保存读到的是新值。 */
    @Test
    fun enterCommitsBeforeTheDefaultAction() = runDesktopComposeUiTest(800, 600) {
        val number = Number(1)
        val saved = mutableListOf<Int>()
        setContent { Themed { DeadlinerSheet("习惯", onDismissRequest = {}, onPrimary = { saved += number.value }) { NumberRow(number) } } }
        waitForIdle()
        field().requestFocus()
        field().performTextReplacement("9")
        field().performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf(9), saved)
    }

    // MARK: 下拉选择

    @Test
    fun formPickerSelectsFromTheMenuAndWithArrows() = runDesktopComposeUiTest(500, 400) {
        var selected by mutableStateOf("week")
        setContent {
            Themed {
                FormPickerRow("统计范围", listOf(Segment("day", "每个打卡日"), Segment("week", "每周"), Segment("month", "每月")), selected, { selected = it })
            }
        }
        val picker = onNodeWithContentDescription("统计范围")
        picker.assertTextEquals("每周").performClick()
        waitForIdle()
        onNodeWithText("每个打卡日").performClick()
        waitForIdle()
        assertEquals("day", selected)
        onNodeWithText("每月").assertDoesNotExist()
        picker.requestFocus()
        picker.performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("day", selected, "stays at the first option")
        picker.performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        picker.assertTextEquals("每周")
        picker.performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        assertEquals("month", selected)
        // Enter 打开菜单，Esc 关闭、不改选择。
        picker.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithText("每个打卡日").assertExists()
        onNodeWithText("每个打卡日").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("每个打卡日").assertDoesNotExist()
        assertEquals("month", selected)
    }

    // MARK: 按钮与分段

    @Test
    fun textCommandBarButtonIsNamedByItsTextAndCanBeDisabled() = runDesktopComposeUiTest(300, 200) {
        var enabled by mutableStateOf(true)
        var clicks = 0
        setContent { Themed { CommandBarButton("今天", tooltip = "回到今天", onClick = { clicks++ }, enabled = enabled, modifier = Modifier.testTag("today")) } }
        onNodeWithText("今天").assertIsEnabled().performClick()
        assertEquals(1, clicks)
        assertEquals(32f, onNodeWithTag("today").getBoundsInRoot().let { it.bottom - it.top }.value, 0.01f)
        enabled = false
        waitForIdle()
        onNodeWithText("今天").assertIsNotEnabled().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun formPushButtonRunsAndDisables() = runDesktopComposeUiTest(300, 200) {
        var enabled by mutableStateOf(true)
        var clicks = 0
        setContent { Themed { FormPushButton("归档习惯", { clicks++ }, enabled = enabled) } }
        onNodeWithText("归档习惯").performClick()
        enabled = false
        waitForIdle()
        onNodeWithText("归档习惯").assertIsNotEnabled().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun equalWidthSegmentsTakeTheWidestWidth() = runDesktopComposeUiTest(700, 300) {
        val segments = listOf(Segment(0, "按星期"), Segment(1, "一次"), Segment(2, "复习计划", tooltip = "提示"))
        setContent {
            Themed {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentedControl(segments, 0, {}, Modifier.testTag("natural"), height = 24.dp)
                    SegmentedControl(segments, 0, {}, Modifier.testTag("equal"), height = 24.dp, equalWidths = true)
                    SegmentedControl(segments, 0, {}, Modifier.width(480.dp).testTag("fixed"), height = 24.dp, equalWidths = true)
                }
            }
        }
        fun widths(row: Int) = segments.map { segment ->
            val name = segment.contentDescription!!
            val bounds = onAllNodesWithName(name)[row].getBoundsInRoot()
            (bounds.right - bounds.left).value
        }
        val natural = widths(0)
        assertTrue(natural[1] < natural[0] && natural[0] < natural[2], "$natural")
        for (width in widths(1)) assertEquals(natural[2], width, 1f)
        for (width in widths(2)) assertEquals((480f - 4 - 4) / 3, width, 1f)
    }

    private fun ComposeUiTest.onAllNodesWithName(name: String) =
        onAllNodes(hasContentDescription(name))

    // MARK: 透明底表单

    /** 半透明的组底、分隔线叠在页面底上与不透明版同色（参考图 focus-*：#F7F7F7 / #EBEBEB，深色 #252525 / #303030），表单底不画。 */
    @Test
    fun transparentFormShowsThePageThroughItsGroups() = runDesktopComposeUiTest(300, 200) {
        var dark by mutableStateOf(false)
        var page by mutableStateOf(Color.White)
        setContent {
            Themed(dark) {
                Box(Modifier.fillMaxSize()) {
                    Canvas(Modifier.fillMaxSize()) { drawRect(page) }
                    GroupedForm(transparentBackground = true) {
                        FormGroup {
                            FormRow {}
                            FormDivider()
                            FormRow {}
                        }
                    }
                }
            }
        }
        // 第一组从 y 20 起、x 20–280；分隔线在行高 36 之后。
        fun pixels(): List<Int> {
            waitForIdle()
            val map = onRoot().captureToImage().toPixelMap()
            return listOf(map[5, 5], map[150, 30], map[150, 20 + 36]).map { it.toArgb() }
        }
        assertColors(listOf(0xFFFFFF, 0xF7F7F7, 0xEBEBEB), pixels())
        page = Color(0xFF10B981)
        val green = pixels()
        assertColors(listOf(0x10B981), green.take(1))
        assertTrue(green[1] and 0xFF00 != 0xF700, "the page shows through the group")
        dark = true
        page = Color(0xFF1E1E1E)
        assertColors(listOf(0x1E1E1E, 0x252525, 0x303030), pixels())
    }

    private fun assertColors(expected: List<Int>, actual: List<Int>) {
        expected.zip(actual).forEach { (e, a) ->
            for (shift in listOf(16, 8, 0)) {
                assertTrue(abs((e shr shift and 0xFF) - (a shr shift and 0xFF)) <= 1, "expected %06X, got %06X".format(e, a and 0xFFFFFF))
            }
        }
    }

    // MARK: 必填日期行

    /** `allowsNone = false` 时面板里没有「不设时间」；默认有（任务编辑器）。 */
    @Test
    fun onlyOptionalDateRowsOfferClearing() {
        for (allowsNone in listOf(false, true)) runDesktopComposeUiTest(900, 800) {
            val now = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, ZoneOffset.ofHours(1))
            setContent { Themed { OptionalDateRow("开始日期", now.toInstant(), {}, { now }, Modifier.testTag("row"), zone = now.zone, allowsNone = allowsNone) } }
            onNodeWithTag("row").performMouseInput { moveTo(Offset(width - 30f, 19f)); press(); release() }
            waitForIdle()
            onNodeWithText("本周末").assertExists()
            onNodeWithText("不设时间").let { if (allowsNone) it.assertExists() else it.assertDoesNotExist() }
        }
    }

    /** 自检图（Mac 没有单独的参考图）：新控件放在一个表单里，供界面切片核对外观。 */
    @Test
    fun rendersFormControls() {
        val files = ReferenceShots.renderAll("frame-form-controls", 540, 480) {
            val t = LocalPalette.current
            GroupedForm(Modifier.fillMaxSize()) {
                FormGroup(header = tr("打卡周期")) {
                    FormLabeledRow(tr("周期"), minHeight = FormMetrics.titleRowHeight) {
                        val kinds = listOf("按星期", "一次", "复习计划").map { Segment(it, tr(it)) }
                        SegmentedControl(kinds, "按星期", {}, height = 24.dp, equalWidths = true)
                    }
                }
                FormGroup(header = tr("目标与记录方式")) {
                    FormPickerRow(tr("统计范围"), listOf(Segment(0, tr("每个打卡日")), Segment(1, tr("每周"))), 0, {})
                    FormDivider()
                    NumberStepperRow(tr("目标数量"), 2000, {}, 1..100_000)
                    FormDivider()
                    NumberStepperRow(tr("每次记录"), 1, {}, 1..100_000)
                }
                FormGroup {
                    FormRow(minHeight = 44.dp) { FormPushButton(tr("归档习惯"), {}) }
                    FormDivider()
                    FormRow(minHeight = 44.dp) { FormPushButton(tr("删除习惯"), {}, color = t.error) }
                }
                FormGroup {
                    FormRow(minHeight = 44.dp) {
                        CommandBarButton(tr("今天"), tooltip = null, onClick = {})
                        CommandBarButton(tr("今天"), tooltip = null, onClick = {}, enabled = false)
                        StandardButton(tr("查看"), {}, height = 24.dp)
                        Text(tr("%lld 分钟", 25), Modifier.padding(start = 8.dp), color = t.onSurface)
                        SpinButtons({}, {}, downEnabled = false)
                    }
                }
            }
        }
        assertEquals(4, files.size)
    }
}
