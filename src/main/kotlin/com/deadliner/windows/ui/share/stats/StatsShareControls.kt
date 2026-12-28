package com.deadliner.windows.ui.share.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.stores.*
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.components.DeadlinerCheckBox
import com.deadliner.windows.ui.components.DisplayScaled
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.PlainTextButton
import com.deadliner.windows.ui.components.focusVisual

@Composable
internal fun ShareOptions(data: StatsShareData, settings: SettingsStore, layout: StatsShareLayout,
    style: StatsShareStyle, palette: StatsSharePalette, options: StatsShareOptions) {
    val t = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("排版"), style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), color = t.onSurface)
        ChoiceGrid(StatsShareLayout.entries, 3, 8.dp) { item ->
            LayoutOption(item, item == layout) { StatsShareSettings.setLayout(settings, item) }
        }
        Text(tr("风格"), Modifier.padding(top = 8.dp), style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), color = t.onSurface)
        ChoiceGrid(StatsShareStyle.entries, 2, 10.dp) { item ->
            StyleOption(data, item, palette, item == style) { StatsShareSettings.setStyle(settings, item) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("配色"), Modifier.weight(1f), style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), color = t.onSurface)
            Text(palette.title, style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurfaceVariant)
        }
        ChoiceGrid(StatsSharePalette.entries, 4, 8.dp) { item ->
            PaletteOption(item, item == palette) { StatsShareSettings.setPalette(settings, item) }
        }
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("内容"), Modifier.weight(1f), style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), color = t.onSurface)
                PlainTextButton(tr("恢复默认"), t.primary, { StatsShareSettings.resetContent(settings, layout, data.isAllTime) })
            }
            val full = StatsShareSettings.isFull(layout, options.items, data.isAllTime)
            layout.capacity?.let {
                Text(trGrouped("这个排版最多放 %lld 个数字，已选 %lld 个。", it, options.items.count { item -> item.isAvailable(data.isAllTime) }),
                    style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant)
            }
            val columns = if (Strings.language.isEnglish) 1 else 2
            for (group in StatsShareItem.Group.entries) {
                val items = group.items.filter { it.isAvailable(data.isAllTime) }
                if (items.isEmpty()) continue
                CheckGroup(group.title) {
                    ChoiceGrid(items, columns, 8.dp, 6.dp) { item ->
                        val checked = item in options.items
                        CheckOption(item.title, checked, checked || !full) { on ->
                            StatsShareSettings.toggle(settings, layout, data.isAllTime, options.items, item, on)
                        }
                    }
                }
            }
            if (layout == StatsShareLayout.REPORT) CheckGroup(tr("图表")) {
                ChoiceGrid(StatsShareSection.entries.filter { it.isAvailable(data.isAllTime) }, columns, 8.dp, 6.dp) { item ->
                    CheckOption(item.title, item in options.sections) { on -> StatsShareSettings.setSection(settings, options.sections, item, on) }
                }
            }
            CheckGroup(tr("其他")) {
                val switches = listOf(
                    Triple("与前一时段比较", StatsShareSettings.COMPARISON_KEY, options.comparison),
                    Triple("日期范围", StatsShareSettings.SPAN_KEY, options.span),
                    Triple("生成日期", StatsShareSettings.GENERATED_KEY, options.generated),
                    Triple("应用名称", StatsShareSettings.BRAND_KEY, options.brand),
                )
                ChoiceGrid(switches, columns, 8.dp, 6.dp) { (label, key, checked) ->
                    CheckOption(tr(label), checked, key != StatsShareSettings.COMPARISON_KEY || data.comparisonLabel != null) {
                        settings.putBoolean(key, it)
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = DeadlinerType.subheadline.withLineHeight(DeadlinerType.subheadlineLineHeight).copy(fontWeight = FontWeight.SemiBold), color = LocalPalette.current.onSurfaceVariant)
        content()
    }
}

@Composable
private fun CheckOption(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    HelpTooltip(label) { DeadlinerCheckBox(checked, change, label, Modifier.fillMaxWidth(), enabled) }
}

@Composable
private fun <T> ChoiceGrid(items: List<T>, columns: Int, gap: Dp, rowGap: Dp = gap, content: @Composable (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
        for (row in items.chunked(columns)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (item in row) Box(Modifier.weight(1f)) { content(item) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun LayoutOption(layout: StatsShareLayout, selected: Boolean, choose: () -> Unit) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    val ratioShape = RoundedCornerShape(4.dp)
    val (width, height) = when (layout) {
        StatsShareLayout.SUMMARY -> 26.dp to 26.dp
        StatsShareLayout.ACTIVITY -> 24.dp to 32.dp
        StatsShareLayout.REPORT -> 20.dp to 38.dp
    }
    // Mac `.buttonStyle(.plain)`（StatsShareSheet.swift:289-310）：没有悬停、按下底色；键盘焦点照 Windows 画焦点框。
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(Modifier.fillMaxWidth().focusVisual(focused, t.onSurface, 12.dp).clip(shape).background(if (selected) t.primary.opacity(.10f) else t.onSurface.opacity(.04f))
        .border(1.5.dp, if (selected) t.primary else Color.Transparent, shape)
        .selectable(selected, source, indication = null, role = Role.RadioButton, onClick = choose)
        .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
            Spacer(Modifier.size(width, height).background(if (selected) t.primary.opacity(.15f) else Color.Transparent, ratioShape)
                .border(1.5.dp, if (selected) t.primary else t.onSurfaceVariant.opacity(.6f), ratioShape))
        }
        Text(layout.title, style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurface, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        Text(layout.ratio, style = DeadlinerType.caption2.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun StyleOption(data: StatsShareData, style: StatsShareStyle, palette: StatsSharePalette, selected: Boolean, choose: () -> Unit) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(10.dp)
    // Mac `.buttonStyle(.plain)`（StatsShareSheet.swift:327-345）：没有悬停、按下底色；键盘焦点照 Windows 画焦点框。
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(Modifier.fillMaxWidth().focusVisual(focused, t.onSurface, 10.dp).clip(shape).background(t.onSurface.opacity(.04f))
        .border(if (selected) 2.dp else 1.dp, if (selected) t.primary else t.onSurface.opacity(.12f), shape)
        .semantics { contentDescription = style.title }.selectable(selected, source, indication = null, role = Role.RadioButton, onClick = choose)) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape = androidx.compose.ui.graphics.RectangleShape).clearAndSetSemantics {}) {
            DisplayScaled(maxWidth / StatsShareCardMetrics.WIDTH.dp) {
                StatsShareCard(data, StatsShareLayout.SUMMARY, style, palette, StatsShareOptions.defaults(StatsShareLayout.SUMMARY, data.isAllTime))
            }
        }
        Text(style.title, Modifier.padding(horizontal = 9.dp, vertical = 6.dp), style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = t.onSurface)
    }
}

@Composable
private fun PaletteOption(palette: StatsSharePalette, selected: Boolean, choose: () -> Unit) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    // Mac `.buttonStyle(.plain)`（StatsShareSheet.swift:359-379）：没有悬停、按下底色；键盘焦点照 Windows 画焦点框。
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(Modifier.fillMaxWidth().focusVisual(focused, t.onSurface)
        .selectable(selected, source, indication = null, role = Role.RadioButton, onClick = choose),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(38.dp).clip(shape).border(if (selected) 2.dp else 1.dp, if (selected) t.primary else t.onSurface.opacity(.15f), shape)) {
            StatsShareBackground(palette, Modifier.matchParentSize())
            Row(Modifier.align(Alignment.BottomEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (color in palette.theme.chart.take(3)) Spacer(Modifier.size(8.dp).background(color, CircleShape)
                    .border(.5.dp, palette.theme.text.opacity(.15f), CircleShape))
            }
        }
        Text(palette.title, style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = t.onSurface, maxLines = 1)
    }
}
