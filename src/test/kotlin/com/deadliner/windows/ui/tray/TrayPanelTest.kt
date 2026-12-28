package com.deadliner.windows.ui.tray

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.HabitDay
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.tray.*
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.focus.FocusPanelTimerRow
import com.deadliner.windows.ui.today.TodaySample
import java.nio.file.Path
import java.time.ZonedDateTime
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class TrayPanelTest {
    private val savedLanguage = Strings.language
    private val now = ZonedDateTime.now(ReferenceShots.fixedClock1)
    private val settings = TraySettings.read(SettingsStore(TestDirs.newTempDir("tray-panel").resolve("settings.json")))
    private val summary = TraySummary.make(
        TodaySample.pageTasks,
        HabitListState(selectedDate = now.toLocalDate().toString(), dailyHabits = TodaySample.pageHabits.daily.take(2),
            week = listOf(HabitDay(now.toLocalDate().toString(), 1, 2, 0.5))),
        FocusSummary(today = FocusSummary.Totals(4_800, 2),
            recentDays = listOf(1_800L, 5_400, 0, 7_200, 3_600, 9_000, 2_400).mapIndexed { index, seconds ->
                FocusSummary.DayPoint(now.toLocalDate().plusDays(index - 6L).toString(), seconds)
            }),
        now,
    )
    private val sync = SyncStatus.Succeeded(now.toInstant())

    @BeforeTest fun useChinese() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restoreLanguage() { Strings.language = savedLanguage }

    private fun ComposeUiTest.textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test
    fun allEnglishStatsFitAtTheFourTileLimit() = runDesktopComposeUiTest(500, 860) {
        Strings.language = AppLanguage.EN
        val panel = mutableStateOf(settings.copy(sections = listOf(PanelSection.OVERVIEW)))
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                TrayPanelContent(summary, panel.value, sync)
            }
        }
        val groups = (PanelStat.entries + PanelStat.entries.take(PanelStat.MAX_COUNT - 1))
            .windowed(PanelStat.MAX_COUNT, PanelStat.MAX_COUNT)
        for (style in PanelStyle.entries) for (stats in groups) {
            runOnIdle { panel.value = panel.value.copy(panelStyle = style, stats = stats) }
            for (stat in stats) {
                val layout = textLayout(stat.title)
                assertFalse(layout.hasVisualOverflow, "$style $stat")
                for (line in 0 until layout.lineCount) assertFalse(layout.isLineEllipsized(line), "$style $stat")
            }
        }
    }

    /** 四格并排时，正常换行不会触发 hasVisualOverflow，必须检查时长的实际行数。 */
    @Test
    fun fourTileListKeepsFocusMinutesTogetherAtDesktopScales() {
        Strings.language = AppLanguage.EN
        val panel = settings.copy(
            panelStyle = PanelStyle.LIST,
            sections = listOf(PanelSection.OVERVIEW),
            stats = listOf(PanelStat.DUE_TODAY, PanelStat.FOCUS_THIS_WEEK, PanelStat.FOCUS_TODAY, PanelStat.HABITS),
        )
        val longValues = summary.copy(
            dueToday = 7,
            focus = FocusSummary(today = FocusSummary.Totals(39_000, 10), thisWeek = FocusSummary.Totals(143_400, 36)),
            habitsDone = 1234, habitsTotal = 5678,
        )
        for (scale in listOf(1f, 1.25f, 1.5f, 2f)) {
            runDesktopComposeUiTest((330 * scale).toInt(), (452 * scale).toInt()) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(scale)) {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                            TrayPanelContent(longValues, panel, sync)
                        }
                    }
                }
                assertEquals(15.sp, textLayout("7").layoutInput.style.fontSize, "short value at $scale")
                for (value in listOf("10h50", "39h50", "1234/5678")) {
                    val layout = textLayout(value)
                    if (value.contains('h')) assertEquals(1, layout.lineCount, "$value at $scale")
                    assertFalse(layout.hasVisualOverflow, "$value at $scale")
                    assertEquals(value.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true), "$value at $scale")
                    for (line in 0 until layout.lineCount) assertFalse(layout.isLineEllipsized(line), "$value at $scale")
                }
            }
        }
    }

    @Test
    fun taskCompletionShowsHelpAndCompletesTheHoveredTask() = runDesktopComposeUiTest(500, 860) {
        val completed = mutableListOf<String>()
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                TrayPanelContent(summary, settings.copy(sections = listOf(PanelSection.TASKS)), sync,
                    TrayPanelActions(complete = { completed += it }))
            }
        }
        val action = onAllNodesWithContentDescription("标记完成")[0]
        onNodeWithText("标记完成").assertDoesNotExist()
        action.performMouseInput { enter(Offset(width - 4f, center.y)); moveBy(Offset(-1f, 0f)) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        onNodeWithText("标记完成").assertExists()
        action.performClick()
        assertEquals(listOf(summary.upcoming(settings.upcomingRange, settings.upcomingCustomRange).first().id), completed)
    }

    @Test
    fun panelRoutesActionsAndShowsTheReasonForFailedSync() = runDesktopComposeUiTest(500, 1400) {
        val actions = mutableListOf<String>()
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(remember { SheetHostState() }) {
                    TrayPanelContent(summary, settings, SyncStatus.Failed("离线"),
                        TrayPanelActions({ actions += it.name }, { actions += "new" }, { actions += it }, { actions += it.id }))
                }
            }
        }
        onNodeWithText("同步失败：离线").assertExists()
        onNodeWithText("新建任务…").performClick()
        onNodeWithText("立即同步").performClick()
        onNodeWithText("设置…").performClick()
        onNodeWithContentDescription("记录 +250ml").performClick()
        onNodeWithText("退出 Deadliner").performClick()
        assertEquals(listOf("new", "SYNC", "SETTINGS", summary.habits.last().id, "QUIT"), actions)
    }

    @Test
    fun rendersListDashboardAndCustomPanel() {
        for (style in PanelStyle.entries) {
            val files = ReferenceShots.renderAll("menubar-${style.rawValue}", 440, 860) {
                PanelBackdrop(30) { TrayPanelContent(summary, settings.copy(panelStyle = style), sync) }
            }
            assertFitted(files)
        }
        val custom = settings.copy(panelStyle = PanelStyle.DASHBOARD, focusChart = FocusChartOrientation.HORIZONTAL,
            stats = listOf(PanelStat.DUE_TOMORROW, PanelStat.PENDING_THIS_WEEK, PanelStat.ACTIVE_THIS_WEEK, PanelStat.FOCUS_THIS_WEEK), upcomingRange = UpcomingRange.WEEK)
        assertFitted(ReferenceShots.renderAll("menubar-custom", 440, 900) {
            PanelBackdrop(30) { TrayPanelContent(summary, custom, sync) }
        })
        assertFitted(ReferenceShots.renderAll("readme-menubar", 450, 860) {
            PanelBackdrop(36, readme = true) {
                TrayPanelContent(summary.copy(focus = summary.focus.copy(thisWeek = FocusSummary.Totals(21_600, 0))), settings.copy(panelStyle = PanelStyle.DASHBOARD), sync)
            }
        })
    }

    /** `focus-panel-*`：Mac 用真实时间（`now: Date()`，FocusTimerTests.swift:161-165），这里用参考图导出时刻，标题日期与参考图一致。 */
    @Test
    fun rendersTheRunningTimerInsideThePanel() {
        val empty = TraySummary.make(emptyList(), HabitListState(), FocusSummary(), ZonedDateTime.now(ReferenceShots.exportClock))
        val running = TodaySample.running().copy(title = "示例：写周报", remainingSeconds = 1_499, elapsedSeconds = 1)
        val noop = {}
        assertFitted(ReferenceShots.renderAll("focus-panel", 420, 420) {
            PanelBackdrop(30) {
                TrayPanelContent(empty, settings.copy(sections = listOf(PanelSection.TASKS)), SyncStatus.Idle, timerRow = {
                    FocusPanelTimerRow(running, noop, noop, noop, noop, noop, Modifier.fillMaxWidth())
                })
            }
        })
    }

    /** Mac 的无边框 NSHostingView 按内容和渐变背景裁图。外面的透明画布只给 Compose 离屏测量使用。 */
    private fun assertFitted(files: List<Path>) {
        assertEquals(4, files.size)
        for (file in files) {
            val image = ImageIO.read(file.toFile())
            val middleX = image.width / 2
            val middleY = image.height / 2
            val left = (0 until image.width).first { image.getRGB(it, middleY) ushr 24 != 0 }
            val right = (image.width - 1 downTo left).first { image.getRGB(it, middleY) ushr 24 != 0 }
            val top = (0 until image.height).first { image.getRGB(middleX, it) ushr 24 != 0 }
            val bottom = (image.height - 1 downTo top).first { image.getRGB(middleX, it) ushr 24 != 0 }
            ImageIO.write(image.getSubimage(left, top, right - left + 1, bottom - top + 1), "png", file.toFile())
        }
    }

    @Composable
    private fun PanelBackdrop(padding: Int, readme: Boolean = false, content: @Composable () -> Unit) {
        val t = LocalPalette.current
        val colors = if (readme) listOf(Color(0xFF6D83F2), Color(0xFFC084FC)) else listOf(t.system.purple, t.system.orange)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.background(Brush.linearGradient(colors)).padding(padding.dp)) { content() }
        }
    }
}
