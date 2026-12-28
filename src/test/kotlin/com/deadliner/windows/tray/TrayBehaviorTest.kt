package com.deadliner.windows.tray

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.DateRange
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.HabitDay
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.ui.today.TodaySample
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrayBehaviorTest {
    private val now = ZonedDateTime.of(2027, 3, 28, 10, 0, 0, 0, ZoneId.of("Europe/Vienna"))
    private val date = now.toLocalDate()
    private val settings = TraySettings.read(SettingsStore(TestDirs.newTempDir("tray").resolve("settings.json")))

    @Test
    fun localDayAndWeekBoundariesAndLastWeeksHabitSelection() {
        val sample = TodaySample.pageTasks.first()
        fun task(hours: Long) = sample.copy(id = hours.toString(), dueAt = now.plusHours(hours).toInstant(), startAt = now.minusDays(2).toInstant())
        val habits = HabitListState(selectedDate = date.minusDays(7).toString(), dailyHabits = TodaySample.pageHabits.daily,
            week = listOf(HabitDay(date.toString(), 1, 2, 0.5)))
        val summary = TraySummary.make(listOf(task(14), task(13), task(-12)), habits, FocusSummary(), now)
        assertEquals(1, summary.dueToday)
        assertEquals(1, summary.overdue)
        assertEquals(1, summary.dueTomorrow)
        assertEquals(1, summary.dueThisWeek)
        assertEquals(2, summary.pendingThisWeek)
        assertEquals("13", summary.next?.id)
        assertEquals(listOf("-12", "13"), summary.upcoming(UpcomingRange.WEEK, null).map { it.id })
        val tomorrow = date.plusDays(1)
        assertEquals(listOf("14"), summary.upcoming(UpcomingRange.CUSTOM, DateRange(tomorrow, tomorrow)).map { it.id })
        assertEquals(emptyList(), summary.habits)
        assertEquals("1/2", summary.value(PanelStat.HABITS))
        assertEquals(TrayIconStyle(TrayGlyph.COUNT, count = 2, alert = true), TrayIconStyle.of(summary, settings, null))
        assertEquals(TrayGlyph.OVERDUE, TrayIconStyle.of(summary, settings.copy(style = StatusItemStyle.ICON), null).glyph)
        assertEquals(TrayGlyph.TIMER, TrayIconStyle.of(summary, settings, TodaySample.running()).glyph)
        assertEquals(TrayGlyph.PAUSED, TrayIconStyle.of(summary, settings, TodaySample.running(paused = true)).glyph)
    }

    @Test
    fun panelStaysInWorkAreaAndKeepsItsTaskbarEdgeOnResize() {
        val screen = Rectangle(-1600, 0, 1600, 1000)
        val size = Dimension(330, 400)
        val bottom = Rectangle(-1600, 0, 1600, 960)
        assertEquals(Point(-760, 554), TrayPanelPlacement.place(Point(-595, 980), screen, bottom, size))
        assertEquals(954, TrayPanelPlacement.place(null, screen, bottom, Dimension(330, 550)).y + 550)
        assertEquals(Point(-338, 46), TrayPanelPlacement.place(Point(-25, 16), screen, Rectangle(-1600, 40, 1600, 960), size))
        assertEquals(Point(-1546, 8), TrayPanelPlacement.place(Point(-1580, 20), screen, Rectangle(-1552, 0, 1552, 1000), size))
        assertEquals(Point(-384, 592), TrayPanelPlacement.place(Point(-12, 990), screen, Rectangle(-1600, 0, 1552, 1000), size))
        var clock = 0L
        val guard = TrayToggleGuard { clock }
        assertTrue(guard.canOpen())
        guard.lostFocus()
        clock += 140_000_000L
        assertFalse(guard.canOpen())
        assertTrue(guard.canOpen())
        guard.lostFocus()
        clock += 300_000_000L
        assertTrue(guard.canOpen())
    }

    @Test
    fun iconsRemainDistinctAtNativePixelSizes() {
        val states = listOf(TrayIconStyle(TrayGlyph.CALENDAR), TrayIconStyle(TrayGlyph.OVERDUE),
            TrayIconStyle(TrayGlyph.COUNT, 5), TrayIconStyle(TrayGlyph.COUNT, 99, true), TrayIconStyle(TrayGlyph.COUNT, 120, true),
            TrayIconStyle(TrayGlyph.TIMER), TrayIconStyle(TrayGlyph.PAUSED))
        for (size in listOf(16, 20, 24, 28, 32)) for (light in listOf(true, false)) {
            val renders = states.map { renderTrayIcon(it, size, light) }
            val hashes = renders.map {
                assertEquals(size, it.width)
                assertEquals(size, it.height)
                val pixels = it.getRGB(0, 0, size, size, null, 0, size)
                assertTrue(pixels.any { value -> value ushr 24 != 0 })
                pixels.contentHashCode()
            }
            assertEquals(states.size, hashes.toSet().size)
        }
    }
}
