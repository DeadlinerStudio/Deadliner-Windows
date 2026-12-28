package com.deadliner.windows.ui.datepicker

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.DateRange
import com.deadliner.windows.i18n.Grouped
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.components.StandardButton
import java.time.LocalDate
import java.time.YearMonth

@Stable
class DateRangeSheetState(initial: DateRange) {
    var range: DateRange by mutableStateOf(initial)
        private set
    var month: YearMonth by mutableStateOf(YearMonth.from(initial.start))
    var pickingEnd: Boolean by mutableStateOf(false)
        private set
    val canConfirm: Boolean get() = range.dayCount in 1..MAX_DAYS

    fun pick(day: LocalDate) {
        range = if (pickingEnd) DateRange(range.start, day) else DateRange(day, day)
        pickingEnd = !pickingEnd
    }

    fun select(preset: DateRange) {
        range = preset
        month = YearMonth.from(preset.start)
        pickingEnd = false
    }

    companion object { const val MAX_DAYS = 3660 }
}

@Composable
fun DateRangeSheet(initial: DateRange, today: LocalDate, onDone: (DateRange) -> Unit, onCancel: () -> Unit) {
    val state = remember { DateRangeSheetState(initial) }
    DeadlinerSheet(title = null, onDismissRequest = onCancel, width = 620.dp, primaryEnabled = state.canConfirm,
        onPrimary = { if (state.canConfirm) onDone(state.range) }) {
        DateRangeSheetContent(state, today, onDone, onCancel)
    }
}

@Composable
fun DateRangeSheetContent(
    state: DateRangeSheetState,
    today: LocalDate,
    onDone: (DateRange) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    val zone = LocalClock.current.zone
    val range = state.range
    Column(modifier.width(620.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 每行正好是 Mac 的 16 / 15 / 13（DeadlinerType）：中文回退字体让 Compose 的行框各高约 2pt，整张表高约 4.5pt，
        // 英文日期里的「–」「·」混排也会多 1（复检 screenshots）。FixedLineText 与回退字体无关。
        FixedLineText(tr("选择时间范围"), DeadlinerType.headline, DeadlinerType.headlineLineHeight, t.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DateRange.presets(today).forEach { preset ->
                PickerChip(preset.title, selected = preset.range == range) { state.select(preset.range) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            for (offset in 0..1) {
                DeadlinerMonthGrid(state.month.plusMonths(offset.toLong()), today, zone,
                    isEndpoint = { it == range.start || it == range.end },
                    onPage = { state.month = state.month.plusMonths(it.toLong()) }, onPick = state::pick,
                    modifier = Modifier.weight(1f), isInRange = { it > range.start && it < range.end },
                    showsPrevious = offset == 0, showsNext = offset == 1)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Mac 本地化插值（DateRangePicker.swift:135）：天数带千分位，「共 1,073 天」。
                FixedLineText(tr("%@ · 共 %lld 天", range.label(today), Grouped(range.dayCount)),
                    DeadlinerType.callout, DeadlinerType.calloutLineHeight, t.onSurfaceVariant)
                FixedLineText(tr(if (state.pickingEnd) "再点一天作为结束日期" else "点一天重新选择开始日期"),
                    DeadlinerType.caption, DeadlinerType.captionLineHeight, if (state.pickingEnd) t.primary else t.onSurfaceVariant)
            }
            StandardButton(tr("取消"), onCancel, height = 24.dp)
            AccentButton(tr("确定"), { onDone(range) }, enabled = state.canConfirm, height = 24.dp)
        }
    }
}

