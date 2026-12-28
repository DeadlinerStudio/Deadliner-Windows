package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.semantics.Role
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.DailyBriefSettings
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.GroupedForm
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「设置 → 今天」分组与「每日概览」设置分组（today-layout §13、daily-brief §9）：读写 `today.style` / `brief.*`、
 * 随设置变化重组、子项的显示条件、时间换算，以及两张自检图 `frame-settings-today`、`frame-settings-brief`。
 */
@OptIn(ExperimentalTestApi::class)
class TodaySettingsTest {
    private val settings = SettingsStore(TestDirs.newTempDir("settings").resolve(SettingsStore.FILE_NAME))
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
        CompositionLocalProvider(LocalClock provides ReferenceShots.fixedClock1) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                GroupedForm(Modifier.fillMaxSize()) { content() }
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.segment(title: String): SemanticsNodeInteraction =
        onNode(hasContentDescription(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    // MARK: - 「今天」页

    /** 默认简洁；点「标准」「完整」立即写 `today.style`，说明跟着换；脚注是 Windows 覆盖（A8=b）。 */
    @Test
    fun styleSegmentsWriteSettingAndSwapDetail() = runDesktopComposeUiTest(700, 400) {
        setContent { Themed { TodaySettingsSection(settings, lifiAvailable = true) } }
        waitForIdle()
        onNodeWithText("「今天」页").assertExists()
        onNodeWithText("只影响这台电脑。").assertExists()
        segment("简洁").assertIsSelected()
        onNodeWithTag(SettingsGroupTags.TODAY_DETAIL).assertTextEquals("只显示进行中的任务和今天要打卡的习惯。")
        assertNull(settings.string(TodaySettings.STYLE_KEY))

        segment("标准").performClick()
        waitForIdle()
        assertEquals("standard", settings.string(TodaySettings.STYLE_KEY))
        segment("标准").assertIsSelected()
        segment("简洁").assertIsNotSelected()
        onNodeWithTag(SettingsGroupTags.TODAY_DETAIL).assertTextEquals("在简洁的基础上，加上今天已完成的任务和今天的专注。")

        segment("完整").performClick()
        waitForIdle()
        assertEquals("full", settings.string(TodaySettings.STYLE_KEY))
        onNodeWithTag(SettingsGroupTags.TODAY_DETAIL)
            .assertTextEquals("在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组、灵感和 Lifi 今日建议。")
    }

    /** 完整样式的说明是否提到 Lifi 取决于 Lifi 是否可用（TodayExtras.swift:20-32）。 */
    @Test
    fun fullDetailWithoutLifi() = runDesktopComposeUiTest(700, 400) {
        TodaySettings.setStyle(settings, TodayStyle.FULL)
        setContent { Themed { TodaySettingsSection(settings, lifiAvailable = false) } }
        waitForIdle()
        onNodeWithTag(SettingsGroupTags.TODAY_DETAIL).assertTextEquals("在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组和灵感。")
    }

    /** 别处改了样式（如另一个设置窗口、手改 settings.json 后重读）时跟着变；不认识的值：一段都不选，说明按简洁（SettingsView.swift:532-538）。 */
    @Test
    fun followsExternalChangesAndUnknownValues() = runDesktopComposeUiTest(700, 400) {
        setContent { Themed { TodaySettingsSection(settings, lifiAvailable = true) } }
        waitForIdle()
        settings.putString(TodaySettings.STYLE_KEY, "standard")
        waitForIdle()
        segment("标准").assertIsSelected()

        settings.putString(TodaySettings.STYLE_KEY, "timeline")
        waitForIdle()
        listOf("简洁", "标准", "完整").forEach { segment(it).assertIsNotSelected() }
        onNodeWithTag(SettingsGroupTags.TODAY_DETAIL).assertTextEquals("只显示进行中的任务和今天要打卡的习惯。")

        segment("简洁").performClick()
        waitForIdle()
        assertEquals("classic", settings.string(TodaySettings.STYLE_KEY))
        segment("简洁").assertIsSelected()
    }

    @Test
    fun englishTexts() = runDesktopComposeUiTest(700, 400) {
        Strings.language = AppLanguage.EN
        setContent { Themed { TodaySettingsSection(settings, lifiAvailable = true) } }
        waitForIdle()
        onNodeWithText("Today page").assertExists()
        onNodeWithText("Page style").assertExists()
        onNodeWithText("Applies to this PC only.").assertExists()
        segment("Simple").assertIsSelected()
        segment("Full").assertExists()
    }

    // MARK: - 每日概览

    /** 默认只有总开关（关）；打开后出现两个子开关（第一次打开 = 开、固定时间 = 关），固定时间打开后才有「弹出时间」。 */
    @Test
    fun briefRowsAppearWithTheirToggles() = runDesktopComposeUiTest(700, 500) {
        setContent { Themed { DailyBriefSettingsGroup(settings) } }
        waitForIdle()
        onNodeWithText("每日概览").assertExists()
        onNodeWithText("在所有窗口最上层显示正在进行的任务和今天的习惯（分两组）。「第一次打开电脑」指每天第一次启动、唤醒或解锁这台电脑，需要 Deadliner 正在运行或已加入 Windows 启动项。")
            .assertExists()
        onNodeWithContentDescription("每日概览弹窗").assertIsOff()
        onNodeWithText("每天第一次打开电脑时弹出").assertDoesNotExist()
        onNodeWithText("每天固定时间弹出").assertDoesNotExist()
        onNodeWithText("弹出时间").assertDoesNotExist()

        onNodeWithContentDescription("每日概览弹窗").performClick()
        waitForIdle()
        assertTrue(settings.boolean(DailyBriefSettings.ENABLED_KEY, false))
        onNodeWithContentDescription("每天第一次打开电脑时弹出").assertIsOn()
        onNodeWithContentDescription("每天固定时间弹出").assertIsOff()
        onNodeWithText("弹出时间").assertDoesNotExist()
        // 只显示默认值，不写入（Mac `@AppStorage` 读默认值时也不写）。
        assertFalse(settings.contains(DailyBriefSettings.ON_FIRST_OPEN_KEY))

        onNodeWithContentDescription("每天第一次打开电脑时弹出").performClick()
        onNodeWithContentDescription("每天固定时间弹出").performClick()
        waitForIdle()
        assertFalse(settings.boolean(DailyBriefSettings.ON_FIRST_OPEN_KEY, true))
        assertTrue(settings.boolean(DailyBriefSettings.FIXED_TIME_KEY, false))
        onNodeWithText("弹出时间").assertExists()
        onNodeWithText("09:00").assertExists()

        // 关掉总开关：子项都收起，子开关的值与已弹出的日期都不清（Mac 不清）。
        settings.putString(DailyBriefSettings.LAST_FIRST_OPEN_KEY, "2027-01-15")
        onNodeWithContentDescription("每日概览弹窗").performClick()
        waitForIdle()
        onNodeWithText("每天固定时间弹出").assertDoesNotExist()
        onNodeWithText("弹出时间").assertDoesNotExist()
        assertTrue(settings.boolean(DailyBriefSettings.FIXED_TIME_KEY, false))
        assertEquals("2027-01-15", settings.string(DailyBriefSettings.LAST_FIRST_OPEN_KEY))
    }

    /** 时间选择：显示 `brief.fixedMinutes` 对应的时刻；在面板里点「18:00」写回 1080（`hour * 60 + minute`，SettingsView.swift:611-616）。 */
    @Test
    fun briefTimePickerWritesMinutes() = runDesktopComposeUiTest(800, 700) {
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        settings.putInt(DailyBriefSettings.FIXED_MINUTES_KEY, 7 * 60 + 5)
        setContent { Themed { DailyBriefSettingsGroup(settings) } }
        waitForIdle()
        onNodeWithText("07:05").assertExists().performClick()
        waitForIdle()
        onNodeWithText("18:00").performClick()
        waitForIdle()
        assertEquals(18 * 60, settings.int(DailyBriefSettings.FIXED_MINUTES_KEY, -1))
        onNode(hasText("18:00") and hasAnyAncestor(hasTestTag(SettingsGroupTags.BRIEF_TIME))).assertExists()
        // 外部改值时字段跟着变（面板还开着，面板里的「23:59」常用时间不算）。
        settings.putInt(DailyBriefSettings.FIXED_MINUTES_KEY, 23 * 60 + 59)
        waitForIdle()
        onNode(hasText("23:59") and hasAnyAncestor(hasTestTag(SettingsGroupTags.BRIEF_TIME))).assertExists()
    }

    @Test
    fun briefEnglishTexts() = runDesktopComposeUiTest(700, 500) {
        Strings.language = AppLanguage.EN
        settings.putBoolean(DailyBriefSettings.ENABLED_KEY, true)
        settings.putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        setContent { Themed { DailyBriefSettingsGroup(settings) } }
        waitForIdle()
        listOf("Daily Brief", "Daily brief pop-up", "Pop up the first time you open the computer each day", "Pop up at a fixed time every day", "Pop-up time")
            .forEach { onNodeWithText(it).assertExists() }
        onNodeWithText(
            "Shows active tasks and today's habits (in two groups) above all windows. “First time you open the computer” means the first launch, " +
                "wake or unlock of this PC each day; Deadliner must be running or added to Windows startup apps.",
        ).assertExists()
    }

    /** 读设置的缺省值与 Mac `@AppStorage` 相同（SettingsView.swift:92-95）。 */
    @Test
    fun briefDefaults() {
        assertEquals(BriefSettingsValues(enabled = false, onFirstOpen = true, fixedTime = false, fixedMinutes = 540), BriefSettingsValues.read(settings))
    }

    /** 分钟数 ↔ 今天的时刻；超出范围（手改的值）时 Mac `bySettingHour` 得 nil、用现在，这里返回 null。 */
    @Test
    fun fixedTimeConversion() {
        val zone = ZoneOffset.ofHours(1)
        val day = LocalDate.of(2027, 1, 15)
        assertEquals(ZonedDateTime.of(2027, 1, 15, 9, 0, 0, 0, zone), BriefFixedTime.selection(540, day, zone))
        assertEquals(ZonedDateTime.of(2027, 1, 15, 0, 0, 0, 0, zone), BriefFixedTime.selection(0, day, zone))
        assertEquals(ZonedDateTime.of(2027, 1, 15, 23, 59, 0, 0, zone), BriefFixedTime.selection(1439, day, zone))
        assertNull(BriefFixedTime.selection(1440, day, zone))
        assertNull(BriefFixedTime.selection(-1, day, zone))
        assertEquals(18 * 60 + 30, BriefFixedTime.minutes(ZonedDateTime.of(2027, 1, 15, 18, 30, 45, 0, zone)))
    }

    // MARK: - 自检图

    /**
     * `frame-settings-today`：表单宽 629（Mac 设置窗口 820 − 侧栏 191），三组依次为简洁 / 标准 / 完整（有 Lifi）。
     * 第一组对应参考图 `settings-today-*` 里 x 191 起的部分（Mac 那组的分段控件、组底色是 macOS 外观，不做像素对照）。
     */
    @Test
    fun rendersTodayFrame() {
        val stores = TodayStyle.entries.map { style ->
            SettingsStore(TestDirs.newTempDir("settings-shot").resolve(SettingsStore.FILE_NAME)).also { TodaySettings.setStyle(it, style) }
        }
        val files = ReferenceShots.renderAll("frame-settings-today", 629, 560, clock = ReferenceShots.fixedClock1) {
            GroupedForm(Modifier.fillMaxSize()) {
                stores.forEach { TodaySettingsSection(it, lifiAvailable = true) }
            }
        }
        assertEquals(4, files.size)
        files.forEach { assertTrue(Files.size(it) > 0) }
    }

    /** `frame-settings-brief`：上面一组是默认（只有总开关，对应参考图 `settings-notifications-*` 的第三组），下面一组全部展开。 */
    @Test
    fun rendersBriefFrame() {
        val expanded = SettingsStore(TestDirs.newTempDir("settings-shot").resolve(SettingsStore.FILE_NAME)).apply {
            putBoolean(DailyBriefSettings.ENABLED_KEY, true)
            putBoolean(DailyBriefSettings.FIXED_TIME_KEY, true)
        }
        val files = ReferenceShots.renderAll("frame-settings-brief", 629, 420, clock = ReferenceShots.fixedClock1) {
            GroupedForm(Modifier.fillMaxSize()) {
                DailyBriefSettingsGroup(settings)
                DailyBriefSettingsGroup(expanded)
            }
        }
        assertEquals(4, files.size)
        files.forEach { assertTrue(Files.size(it) > 0) }
        // 自检图只读设置，不写入。
        assertFalse(settings.contains(DailyBriefSettings.ENABLED_KEY))
    }
}
