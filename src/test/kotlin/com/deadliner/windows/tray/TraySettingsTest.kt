package com.deadliner.windows.tray

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `menubar.*` 的默认值与编解码（Mac `MenuBar/MenuBarSettings.swift`；开关规则见 `SettingsView.swift:359-456`）。 */
class TraySettingsTest {
    private val settings = SettingsStore(TestDirs.newTempDir("tray").resolve(SettingsStore.FILE_NAME))
    private val previousLanguage = Strings.language

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun defaultsMatchMac() {
        assertEquals(
            TraySettings.Values(
                enabled = true,
                style = StatusItemStyle.ICON_COUNT,
                fields = listOf(StatusField.TODAY, StatusField.OVERDUE, StatusField.HABITS),
                panelStyle = PanelStyle.LIST,
                sections = PanelSection.entries.toList(),
                stats = listOf(PanelStat.DUE_TODAY, PanelStat.OVERDUE, PanelStat.ACTIVE, PanelStat.FOCUS_TODAY),
                upcomingRange = UpcomingRange.ALL,
                upcomingCustomRange = null,
                focusChart = FocusChartOrientation.VERTICAL,
            ),
            TraySettings.read(settings),
        )
        assertEquals("today,overdue,habits", StatusField.encode(StatusField.DEFAULTS))
        assertEquals("overview,tasks,habits,focusChart,quickAdd,sync", PanelSection.encode(PanelSection.DEFAULTS))
        assertEquals("dueToday,overdue,active,focusToday", PanelStat.encode(PanelStat.DEFAULTS))
    }

    @Test
    fun readsStoredValuesAndFallsBackOnUnknownOnes() {
        settings.edit {
            putBoolean(TraySettings.ENABLED_KEY, false)
            putString(TraySettings.STYLE_KEY, "capsule")
            putString(TraySettings.FIELDS_KEY, "next,,bogus,focus")
            putString(TraySettings.PANEL_STYLE_KEY, "dashboard")
            putString(TraySettings.SECTIONS_KEY, "")
            putString(TraySettings.STATS_KEY, "")
            putString(TraySettings.UPCOMING_RANGE_KEY, "custom")
            putString(TraySettings.UPCOMING_CUSTOM_RANGE_KEY, "2026-12-01|2026-12-08")
            putString(TraySettings.FOCUS_CHART_KEY, "horizontal")
        }
        val values = TraySettings.read(settings)
        assertFalse(values.enabled)
        assertEquals(StatusItemStyle.CAPSULE, values.style)
        assertEquals(listOf(StatusField.NEXT, StatusField.FOCUS), values.fields, "保留存着的顺序")
        assertEquals(PanelStyle.DASHBOARD, values.panelStyle)
        assertTrue(values.sections.isEmpty(), "空串 = 全部关掉")
        assertTrue(values.stats.isEmpty())
        assertEquals(UpcomingRange.CUSTOM, values.upcomingRange)
        assertEquals(LocalDate.of(2026, 12, 1), values.upcomingCustomRange?.start)
        assertEquals(LocalDate.of(2026, 12, 8), values.upcomingCustomRange?.end)
        assertEquals(FocusChartOrientation.HORIZONTAL, values.focusChart)

        listOf(TraySettings.STYLE_KEY, TraySettings.FIELDS_KEY, TraySettings.PANEL_STYLE_KEY, TraySettings.UPCOMING_RANGE_KEY, TraySettings.UPCOMING_CUSTOM_RANGE_KEY, TraySettings.FOCUS_CHART_KEY)
            .forEach { settings.putString(it, "bogus") }
        val fallback = TraySettings.read(settings)
        assertEquals(StatusItemStyle.DEFAULT, fallback.style)
        assertEquals(StatusField.DEFAULTS, fallback.fields)
        assertEquals(PanelStyle.DEFAULT, fallback.panelStyle)
        assertEquals(UpcomingRange.DEFAULT, fallback.upcomingRange)
        assertNull(fallback.upcomingCustomRange)
        assertEquals(FocusChartOrientation.DEFAULT, fallback.focusChart)
    }

    @Test
    fun togglesSortByDeclarationAndRespectTheirLimits() {
        assertEquals(listOf(StatusField.TODAY, StatusField.FOCUS), StatusField.toggled(listOf(StatusField.FOCUS), StatusField.TODAY, true))
        assertEquals(listOf(StatusField.FOCUS), StatusField.toggled(listOf(StatusField.FOCUS), StatusField.FOCUS, false), "最后一项关不掉")
        assertEquals(emptyList(), PanelSection.toggled(listOf(PanelSection.SYNC), PanelSection.SYNC, false))
        assertEquals(listOf(PanelSection.TASKS, PanelSection.SYNC), PanelSection.toggled(listOf(PanelSection.SYNC), PanelSection.TASKS, true))

        val four = PanelStat.DEFAULTS
        assertTrue(PanelStat.canToggle(four, PanelStat.ACTIVE))
        assertFalse(PanelStat.canToggle(four, PanelStat.HABITS), "已选满 4 项")
        val three = PanelStat.toggled(four, PanelStat.ACTIVE, false)
        assertEquals(listOf(PanelStat.DUE_TODAY, PanelStat.OVERDUE, PanelStat.FOCUS_TODAY), three)
        assertTrue(PanelStat.canToggle(three, PanelStat.HABITS))
    }

    @Test
    fun everyTitleIsTranslated() {
        Strings.language = AppLanguage.EN
        val titles = StatusItemStyle.entries.map { it.title } + StatusField.entries.flatMap { listOf(it.title, it.label) } +
            PanelStyle.entries.map { it.title } + PanelSection.entries.map { it.title } +
            PanelStat.entries.flatMap { listOf(it.title, it.detail) } + UpcomingRange.entries.map { it.title } +
            FocusChartOrientation.entries.map { it.title }
        titles.forEach { title -> assertTrue(title.none { it.code in 0x4E00..0x9FFF }, "untranslated: $title") }
    }
}
