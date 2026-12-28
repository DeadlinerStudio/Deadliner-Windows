package com.deadliner.windows.ui.overview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.DayCount
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.FocusPoint
import com.deadliner.windows.stores.MonthCount
import com.deadliner.windows.stores.OverviewChartData
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.overview.cards.ActivityChartCard
import com.deadliner.windows.ui.overview.cards.DailyCard
import com.deadliner.windows.ui.overview.cards.FocusBarsCard
import com.deadliner.windows.ui.overview.cards.HeatmapCard
import com.deadliner.windows.ui.overview.cards.MonthlyCard
import com.deadliner.windows.ui.overview.cards.SHOW_OVERDUE_KEY
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class OverviewChartInteractionTest {
    @get:Rule
    val formats = PinnedSystemFormats()

    @Test
    fun activityDateFollowsMouseKeyboardAndDataChanges() = runDesktopComposeUiTest(600, 400) {
        val first = DayCount("2026-12-01", 3)
        val second = DayCount("2026-12-02", 1)
        var days by mutableStateOf(listOf(first, second))
        val title = tr("每日完成")
        val hint = tr("点击图表查看每日数量")
        fun caption(day: DayCount) = trGrouped("%@：完成 %lld 项", day.date, day.completed)
        setContent { DeadlinerTheme(AppearancePrefs(), systemDark = false) { ActivityChartCard(days, title = title) } }
        val chart = onNodeWithContentDescription(title, substring = true)
        onNodeWithText(hint).assertIsDisplayed()
        chart.performMouseInput { click(Offset(width * 0.75f, centerY)) }
        onNodeWithText(caption(second)).assertIsDisplayed()
        chart.requestFocus()
        chart.performKeyInput { pressKey(Key.DirectionLeft) }
        onNodeWithText(caption(first)).assertIsDisplayed()
        runOnIdle { days = listOf(second) }
        onNodeWithText(hint).assertIsDisplayed()
    }

    @Test
    fun monthlyHoverDescribesFiveSeriesAndMovesToTheNextMonth() = runDesktopComposeUiTest(600, 400) {
        val first = MonthCount("2026-11-01", 41, 28, 4)
        val next = MonthCount("2026-12-01", 17, 15, 2)
        val timing = mapOf(CompletionTiming.AHEAD to 6, CompletionTiming.EARLY to 3)
        val months = listOf(first, next)
        setContent { DeadlinerTheme(AppearancePrefs(), systemDark = false) { MonthlyCard(months, mapOf(first.monthStart to timing)) } }
        val firstTitle = OverviewDates.labelKey(first.monthStart, "yyyy年M月")
        val chart = onNodeWithContentDescription(firstTitle, substring = true)
        chart.performMouseInput { enter(Offset(width * 0.25f, centerY)) }
        onNodeWithText(firstTitle).assertIsDisplayed()
        for (line in OverviewChartData.monthlyHover(first, timing)) onNodeWithText(line).assertIsDisplayed()
        chart.performMouseInput { moveTo(Offset(width * 0.75f, centerY)) }
        onNodeWithText(OverviewDates.labelKey(next.monthStart, "yyyy年M月")).assertIsDisplayed()
        onNodeWithText(firstTitle).assertDoesNotExist()
    }

    @Test
    fun focusHoverShowsTheDayAndSwitchesToTheEmptyChart() = runDesktopComposeUiTest(600, 400) {
        val day = FocusPoint("2026-12-01", 4_800)
        var points by mutableStateOf(listOf(day, day.copy(start = "2026-12-02", seconds = 2_700)))
        setContent { DeadlinerTheme(AppearancePrefs(), systemDark = false) { FocusBarsCard(points, tr("近 30 天"), java.time.LocalDate.of(2026, 12, 8)) } }
        val dayTitle = OverviewDates.labelKey(day.start, "M月d日")
        val chart = onNodeWithContentDescription(dayTitle, substring = true)
        chart.performMouseInput { enter(Offset(width * 0.25f, centerY)) }
        onNodeWithText(dayTitle).assertIsDisplayed()
        onNodeWithText(OverviewFormats.focusDuration(day.seconds)).assertIsDisplayed()
        runOnIdle { points = emptyList() }
        onNodeWithText(tr("这段时间没有专注")).assertIsDisplayed()
        onNodeWithText(dayTitle).assertDoesNotExist()
    }

    @Test
    fun overdueToggleUpdatesTheDailyChartAndPersists() = runDesktopComposeUiTest(600, 400) {
        val file = TestDirs.newTempDir("daily-chart").resolve(SettingsStore.FILE_NAME)
        val settings = SettingsStore(file)
        val day = DayCount("2026-12-01", completed = 2, overdue = 5)
        val overdue = trGrouped("逾期 %lld 项", day.overdue)
        setContent { DeadlinerTheme(AppearancePrefs(), systemDark = false) { DailyCard(listOf(day), settings) } }
        onNodeWithContentDescription(overdue, substring = true).performMouseInput { enter(center) }
        onNodeWithText(overdue).assertIsDisplayed()
        onNodeWithText(tr("显示逾期")).performClick()
        onNodeWithContentDescription(overdue, substring = true).assertDoesNotExist()
        onNodeWithText(overdue).assertDoesNotExist()
        assertFalse(SettingsStore(file).boolean(SHOW_OVERDUE_KEY, true))
    }

    @Test
    fun heatmapPlacesTheTooltipAfterRefreshingTheSameWeek() = runDesktopComposeUiTest(600, 350) {
        val first = DayCount("2026-12-01", 1)
        val updated = first.copy(completed = 7)
        var days by mutableStateOf(listOf(first))
        setContent { DeadlinerTheme(AppearancePrefs(), systemDark = false) { HeatmapCard(days, emptyMap()) } }
        runOnIdle { days = listOf(updated) }
        val cell = onNodeWithContentDescription(OverviewDates.dayTooltip(updated, 0))
        cell.performMouseInput { enter(center) }
        val count = trGrouped("完成 %lld 项", updated.completed)
        onNodeWithText(count).assertIsDisplayed()
        cell.performMouseInput { exit() }
        onNodeWithText(count).assertDoesNotExist()
    }
}
