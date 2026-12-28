package com.deadliner.windows.ui.tray

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.FocusTexts
import com.deadliner.windows.stores.HabitDates
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.tray.FocusChartOrientation
import com.deadliner.windows.tray.PanelStyle
import com.deadliner.windows.tray.TraySettings
import com.deadliner.windows.tray.TraySummary
import com.deadliner.windows.ui.components.HelpTooltip

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TrayFocusChart(summary: TraySummary, settings: TraySettings.Values) {
    val t = LocalPalette.current
    val days = summary.focus.recentDays.takeLast(7)
    var hovered by remember { mutableStateOf<String?>(null) }
    val current = days.firstOrNull { it.date == hovered }
    val total = days.sumOf { it.seconds }
    fun label(day: FocusSummary.DayPoint): String = HabitDates.date(day.date)?.dayOfWeek
        ?.let { TimeFormats.formatter("EEE").format(it).removePrefix("周") } ?: day.date
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        SectionTitle(tr("最近 7 天专注"))
        val caption = when {
            current != null -> tr("周%@ · %@", label(current), FocusTexts.duration(current.seconds))
            total > 0 -> tr("合计 %@", FocusTexts.duration(total))
            else -> null
        }
        caption?.let {
            TrayText(it, DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight).copy(fontFeatureSettings = "tnum"),
                t.onSurfaceVariant, Modifier.padding(top = 2.dp))
        }
    }
    if (days.isEmpty()) {
        EmptyLine(tr("还没有专注记录"))
        return
    }
    val peak = days.maxOf { it.seconds }.coerceAtLeast(1)
    val horizontal = settings.focusChart == FocusChartOrientation.HORIZONTAL
    val track = t.onSurface.copy(alpha = 0.06f)
    val green = Color(0xFF10B981)
    // Mac `Color(hex: 0x10B981).gradient`（MenuBarPanel.swift:288、313）：顶端浅色线性过渡到 70% 高处的原色，下面 30% 是原色。
    // 顶端 #46D3A4 量自参考图 readme-menubar-*（换算到 sRGB 后逐行取样）；统计页的 macGradientTop 公式只在蓝色上核对过，绿色不适用。
    val gradient = Brush.verticalGradient(0f to Color(0xFF46D3A4), 0.7f to green, 1f to green)
    val duration = if (LocalReduceMotion.current) 0 else 150
    val dayStyle = DeadlinerType.caption2.withLineHeight(DeadlinerType.captionLineHeight)
    @Composable fun bar(day: FocusSummary.DayPoint, modifier: Modifier) {
        val active = hovered == day.date
        val alpha by animateFloatAsState(if (hovered == null || active) 1f else if (horizontal) 0.55f else 0.45f, tween(duration))
        val title = label(day)
        val fraction = day.seconds.toFloat() / peak
        HelpTooltip(tr("周%@：%@", title, FocusTexts.duration(day.seconds)), modifier.onPointerEvent(PointerEventType.Enter) { hovered = day.date }
            .onPointerEvent(PointerEventType.Exit) { if (hovered == day.date) hovered = null }) {
            if (horizontal) Row(Modifier.fillMaxWidth().alpha(alpha), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(14.dp), contentAlignment = Alignment.Center) {
                    Text(title, style = dayStyle, color = t.onSurfaceVariant)
                }
                BoxWithConstraints(Modifier.weight(1f).height(6.dp).background(track, CircleShape)) {
                    if (day.seconds > 0) Box(Modifier.fillMaxHeight().width((maxWidth * fraction).coerceAtLeast(6.dp)).background(gradient, CircleShape))
                }
                Box(Modifier.width(36.dp), contentAlignment = Alignment.CenterEnd) {
                    TrayText(if (day.seconds == 0L) "—" else FocusTexts.compact(day.seconds), dayStyle.copy(fontFeatureSettings = "tnum"), t.onSurfaceVariant)
                }
            } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val height = if (settings.panelStyle == PanelStyle.DASHBOARD) 84.dp else 60.dp
                Box(Modifier.width(8.dp).height(height).background(track, CircleShape), contentAlignment = Alignment.BottomCenter) {
                    if (day.seconds > 0) Box(Modifier.fillMaxWidth().height((height * fraction).coerceAtLeast(8.dp)).alpha(alpha).background(gradient, CircleShape))
                }
                TrayText(title, dayStyle, if (active) t.onSurface else t.onSurfaceVariant)
            }
        }
    }
    if (horizontal) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        days.forEach { bar(it, Modifier.fillMaxWidth()) }
    } else Row(Modifier.fillMaxWidth()) { days.forEach { bar(it, Modifier.weight(1f)) } }
}
