package com.deadliner.windows.ui.settings

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.core.DateRange
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.tray.*
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.datepicker.DateRangeSheet

@Composable
fun TraySettingsSection(model: AppModel) {
    val settings = model.settings
    val revision by settings.revision.collectAsState()
    val values = remember(settings, revision) { TraySettings.read(settings) }
    val today = rememberMinuteTick().toLocalDate()
    var expanded by remember { mutableStateOf(false) }
    var editingRange by remember { mutableStateOf(false) }

    FormGroup(header = tr("菜单栏"), footer = tr("面板使用 Liquid Glass（macOS 26 及以上）；更早的系统使用毛玻璃。")) {
        FormToggleRow(tr("在菜单栏显示 Deadliner"), values.enabled, { settings.putBoolean(TraySettings.ENABLED_KEY, it) })
        if (values.enabled) {
            FormDivider()
            FormPickerRow(tr("菜单栏显示"), StatusItemStyle.entries.map { Segment(it, label = it.title) }, values.style,
                { settings.putString(TraySettings.STYLE_KEY, it.rawValue) })
            if (values.style == StatusItemStyle.STATS) {
                for (field in StatusField.entries) {
                    FormDivider()
                    FormToggleRow(field.title, field in values.fields, { on ->
                        val selected = StatusField.decode(settings.string(TraySettings.FIELDS_KEY))
                        settings.putString(TraySettings.FIELDS_KEY, StatusField.encode(StatusField.toggled(selected, field, on)))
                    }, indent = 16.dp)
                }
            }
            FormDivider()
            SettingsSegmentRow(tr("面板风格"), PanelStyle.entries.map { Segment(it, label = it.title) }, values.panelStyle) {
                settings.putString(TraySettings.PANEL_STYLE_KEY, it.rawValue)
            }
            for (section in PanelSection.entries) {
                FormDivider()
                FormToggleRow(section.title, section in values.sections, { on ->
                    val selected = PanelSection.decode(settings.string(TraySettings.SECTIONS_KEY))
                    settings.putString(TraySettings.SECTIONS_KEY, PanelSection.encode(PanelSection.toggled(selected, section, on)))
                }, indent = 16.dp)
            }
            if (PanelSection.OVERVIEW in values.sections) {
                FormDivider()
                FormDisclosureRow(tr("概况数据（最多 %lld 项，已选 %lld）", PanelStat.MAX_COUNT, values.stats.size),
                    expanded, { expanded = !expanded })
                if (expanded) {
                    for (stat in PanelStat.entries) {
                        FormDivider()
                        FormToggleRow(stat.title, stat in values.stats, { on ->
                            val current = PanelStat.decode(settings.string(TraySettings.STATS_KEY))
                            if (PanelStat.canToggle(current, stat)) {
                                settings.putString(TraySettings.STATS_KEY, PanelStat.encode(PanelStat.toggled(current, stat, on)))
                            }
                        }, indent = 16.dp, detail = stat.detail, enabled = PanelStat.canToggle(values.stats, stat))
                    }
                }
            }
            if (PanelSection.TASKS in values.sections) {
                FormDivider()
                HelpTooltip(tr("预设范围总是显示已逾期的任务；自定义范围只显示截止日期在范围内的任务")) {
                    SettingsSegmentRow(tr("即将到期范围"), UpcomingRange.entries.map { Segment(it, label = it.title) }, values.upcomingRange) {
                        settings.putString(TraySettings.UPCOMING_RANGE_KEY, it.rawValue)
                        if (it == UpcomingRange.CUSTOM && values.upcomingCustomRange == null) editingRange = true
                    }
                }
                if (values.upcomingRange == UpcomingRange.CUSTOM) {
                    FormDivider()
                    FormLabeledButtonRow(tr("自定义范围")) {
                        FormPushButton((values.upcomingCustomRange ?: DateRange.fallback(today)).label(today), { editingRange = true })
                    }
                }
            }
            if (PanelSection.FOCUS_CHART in values.sections) {
                FormDivider()
                HelpTooltip(tr("「最近 7 天专注」的柱子方向；悬停在某一天上可以看到具体时长")) {
                    SettingsSegmentRow(tr("专注图表"), FocusChartOrientation.entries.map { Segment(it, label = it.title) }, values.focusChart) {
                        settings.putString(TraySettings.FOCUS_CHART_KEY, it.rawValue)
                    }
                }
            }
        }
    }
    if (editingRange) {
        DateRangeSheet(values.upcomingCustomRange ?: DateRange.fallback(today), today,
            onDone = { range ->
                settings.putString(TraySettings.UPCOMING_CUSTOM_RANGE_KEY, range.encoded)
                editingRange = false
            }, onCancel = {
                if (DateRange.decode(settings.string(TraySettings.UPCOMING_CUSTOM_RANGE_KEY)) == null) {
                    settings.putString(TraySettings.UPCOMING_RANGE_KEY, UpcomingRange.ALL.rawValue)
                }
                editingRange = false
            })
    }
}

