package com.deadliner.windows.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.MonthDetail
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsight
import com.deadliner.windows.stores.OverviewCard as SortableCard
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.stores.OverviewScope
import com.deadliner.windows.stores.OverviewState
import com.deadliner.windows.stores.OverviewStorage
import com.deadliner.windows.stores.OverviewTab
import com.deadliner.windows.stores.OverviewTaskCard
import com.deadliner.windows.stores.OverviewTrendCard
import com.deadliner.windows.stores.OverviewWorkbenchModel
import com.deadliner.windows.stores.StatsShareData
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.BusyLabel
import com.deadliner.windows.ui.components.ControlCornerRadius
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.DropDownButton
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.LabeledComboBox
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.rememberControlState
import com.deadliner.windows.ui.datepicker.DatePickerBounds
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDatePicker
import com.deadliner.windows.ui.overview.cards.ActivityCalendarCard
import com.deadliner.windows.ui.overview.cards.ActivityChartCard
import com.deadliner.windows.ui.overview.cards.CompletionTimingCard
import com.deadliner.windows.ui.overview.cards.DailyCard
import com.deadliner.windows.ui.overview.cards.FocusBarsCard
import com.deadliner.windows.ui.overview.cards.FocusInvestmentCard
import com.deadliner.windows.ui.overview.cards.HeatmapCard
import com.deadliner.windows.ui.overview.cards.HistoryCard
import com.deadliner.windows.ui.overview.cards.MetricsCard
import com.deadliner.windows.ui.overview.cards.MonthlyCard
import com.deadliner.windows.ui.overview.cards.PeriodCard
import com.deadliner.windows.ui.overview.cards.RecentTimingChart
import com.deadliner.windows.ui.overview.cards.TitlesCard
import com.deadliner.windows.ui.overview.cards.TodayCard
import com.deadliner.windows.ui.overview.cards.WeeklyCard
import com.deadliner.windows.ui.overview.review.MonthlyInsightContent
import com.deadliner.windows.ui.overview.review.MonthlyInsightSettingsSheet
import com.deadliner.windows.ui.overview.review.ReviewExportSheet
import com.deadliner.windows.ui.share.stats.StatsShareSheet
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronLeft
import io.github.composefluent.icons.regular.ChevronRight
import io.github.composefluent.icons.regular.Share
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// 概览四个分区的排布（Mac OverviewWorkbench.swift:165-319、453-489，OverviewReviewWorkspace.swift:105-146；overview-page §5–§9）。
// 各分区的内容直接放进 [OverviewWorkbenchBody] 的 Column（间距 18），所以都是 ColumnScope 的扩展。
// 换分区、换月、加载完成都是直接切换，没有动画（§10.14）。

/** 带图标按钮（「分享」「导出与分享」）的标题行高：Mac 带 SF 图标的按钮把这一行撑到 25.5（参考图实测）。 */
private val SectionTitleRowHeight = 25.5.dp

/** largeTitle（26pt）一行的高度（SwiftUI；结果卡第一行 52 = 31 + 6 + 15，参考图内嵌卡片顶在 161.5）。 */
private val LargeTitleLineHeight = 31.dp

/** 行首的大标题（title2 Bold，月份标题、各分区标题）。 */
@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    FixedLineText(text, DeadlinerType.title2.weight(FontWeight.Bold), DeadlinerType.title2LineHeight, LocalPalette.current.onSurface, modifier)
}

/** 次要色的 caption 说明，放不下时折行。 */
@Composable
private fun CaptionNote(text: String, modifier: Modifier = Modifier) {
    FixedLineText(text, DeadlinerType.caption, DeadlinerType.captionLineHeight, LocalPalette.current.onSurfaceVariant, modifier)
}

/** 「任务统计」「月度复盘」的标题行：左边标题，右边 [actions]，间距 8。 */
@Composable
private fun SectionTitleRow(title: String, actions: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = SectionTitleRowHeight),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionTitle(title, Modifier.weight(1f))
        actions()
    }
}

// MARK: - 月份切换条

/** 月份切换条：标题、「本月进行中」/「历史月份 · …」，右侧「‹」「本月」「›」（OverviewWorkbench.swift:165-181）。 */
@Composable
internal fun OverviewMonthControls(workbench: OverviewWorkbenchModel, modifier: Modifier = Modifier) {
    val selection by workbench.selection.collectAsState()
    Row(
        modifier.fillMaxWidth().testTag(OverviewTags.MONTH_CONTROLS),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(OverviewDates.labelKey(OverviewPeriod.key(selection.selectedMonth), "yyyy 年 M 月"))
            CaptionNote(if (workbench.isCurrentMonth()) tr("本月进行中") else tr("历史月份 · 按当前任务状态统计"))
        }
        MonthStepButton(Icons.Regular.ChevronLeft, tr("上个月（⌘←）"), workbench.canGoToPreviousMonth()) { workbench.changeMonth(-1) }
        StandardButton(tr("本月"), workbench::goToCurrentMonth, height = OverviewMetrics.buttonHeight)
        MonthStepButton(Icons.Regular.ChevronRight, tr("下个月（⌘→）"), workbench.canGoToNextMonth()) { workbench.changeMonth(1) }
    }
}

/** 只有箭头的翻月按钮：外观同 [StandardButton]，宽 34（Mac 实测）、高与旁边的「本月」一致，图标 12。 */
@Composable
private fun MonthStepButton(icon: ImageVector, tooltip: String, enabled: Boolean, onClick: () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val control = rememberControlState(source)
    val shape = RoundedCornerShape(ControlCornerRadius)
    val overlay = when {
        enabled && control.pressed -> WinControlColors.subtlePressed(t.isDark)
        enabled && control.hovered -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    HelpTooltip(tooltip) {
        Box(
            Modifier
                .alpha(if (enabled) 1f else DisabledAlpha)
                .focusVisual(control.focused, t.onSurface)
                .size(34.dp, OverviewMetrics.buttonHeight)
                .clip(shape)
                .background(overlay.compositeOver(t.fieldBg), shape)
                .border(1.dp, t.semantic.separatorColor, shape)
                .hoverable(source, enabled)
                .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = tooltip },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(12.dp), if (enabled && control.pressed) t.onSurface.copy(alpha = t.onSurface.alpha * 0.8f) else t.onSurface)
        }
    }
}

// MARK: - 总览

/** 总览（OverviewWorkbench.swift:183-256）。 */
@Composable
internal fun ColumnScope.OverviewDashboardSection(model: AppModel, workbench: OverviewWorkbenchModel, state: OverviewState, columns: Int) {
    val selection by workbench.selection.collectAsState()
    OverviewMonthControls(workbench)
    val error = state.monthError
    val detail = state.month
    if (error != null) {
        OverviewError(error, { model.overview.loadMonth(OverviewPeriod.key(selection.selectedMonth)) })
    } else if (detail != null && !state.monthLoading) {
        val today = workbench.today()
        val calendar: @Composable (Modifier) -> Unit = { m ->
            ActivityCalendarCard(detail.review, today, m, focus = workbench.monthFocus(state))
        }
        val result: @Composable (Modifier) -> Unit = { m -> ResultCard(workbench, state, detail, stretches = columns > 1, m) }
        val preview: @Composable (Modifier) -> Unit = { m -> RecentTrendCard(workbench, state, m) }
        val reviewPreview: @Composable (Modifier) -> Unit = { m -> ReviewPreviewCard(model, workbench, detail.review, m) }
        // 同一行的卡片等高：较矮的卡片向下拉伸到最高的那张，边界对齐（:190-207）。
        if (columns == 3) {
            OverviewRow(
                3,
                calendar,
                { m -> StretchingStack(m, first = { result(Modifier.fillMaxWidth()) }, second = { preview(Modifier.fillMaxWidth()) }) },
                reviewPreview,
            )
        } else {
            OverviewRow(columns, calendar, result)
            OverviewRow(columns, preview, reviewPreview)
        }
        state.focusMonth?.let { FocusInvestmentCard(it, today) }
        CompletionTimingCard(
            state.monthTiming,
            subtitle = tr("%@内完成的任务", OverviewWorkbenchModel.monthPhrase(selection.selectedMonth, today)),
        )
    } else {
        OverviewLoading(tr("加载月份…"), minHeight = 240.dp)
    }
}

/**
 * 三列总览的中间一列（Mac `VStack(spacing: MiuixCard.gap) { result; preview }`）。行里别的卡片更高时，多出的高度照 SwiftUI 的
 * `VStack` 分：两张卡都能拉高，先给第一张一半（不小于自然高度），剩下的都给第二张。`Column` 加 `weight` 会把高的一张压到自然高度以下。
 */
@Composable
internal fun StretchingStack(modifier: Modifier, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    Layout(content = { first(); second() }, modifier = modifier, measurePolicy = StretchingStackPolicy)
}

private object StretchingStackPolicy : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = OverviewMetrics.rowGap.roundToPx()
        val width = constraints.maxWidth
        val natural = measurables.map { it.maxIntrinsicHeight(width) }
        val available = maxOf(natural.sum() + gap, constraints.minHeight) - gap
        // 第二张不压到自然高度以下（第一张已经更矮时不会发生，Mac 这时会溢出）。
        val first = maxOf(available / 2, natural[0]).coerceAtMost(available - natural[1])
        val heights = listOf(first, available - first)
        val placeables = measurables.mapIndexed { i, child -> child.measure(Constraints.fixed(width, heights[i])) }
        return layout(width, available + gap) {
            placeables[0].place(0, 0)
            placeables[1].place(0, heights[0] + gap)
        }
    }

    private fun IntrinsicMeasureScope.height(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        measurables.sumOf { it.maxIntrinsicHeight(width) } + OverviewMetrics.rowGap.roundToPx()

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = height(measurables, width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = height(measurables, width)
}

/**
 * 结果卡（:210-232）：本月完成数、与上月同期的比较、「任务统计」，下面嵌一张环图卡（卡中套卡）。没有卡片标题行，间距 12。
 * [stretches]：在等高行里（多列）。Mac 的环图卡 `maxHeight: .infinity`，结果卡被拉高时跟着拉高。
 */
@Composable
private fun ResultCard(workbench: OverviewWorkbenchModel, state: OverviewState, detail: MonthDetail, stretches: Boolean, modifier: Modifier) {
    val t = LocalPalette.current
    Column(
        modifier.fillMaxWidth().testTag(OverviewTags.RESULT).overviewCardBackground().padding(OverviewMetrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FixedLineText(
                    OverviewFormats.items(detail.review.daily.sumOf { it.completed }),
                    DeadlinerType.largeTitle.weight(FontWeight.Bold).copy(fontFeatureSettings = "tnum"),
                    LargeTitleLineHeight,
                    t.onSurface,
                )
                val previous = state.previousMonth
                val error = state.comparisonError
                if (previous != null) {
                    val comparison = workbench.comparison(detail, previous)
                    FixedLineText(
                        comparison.text,
                        DeadlinerType.callout,
                        DeadlinerType.calloutLineHeight,
                        color = if (comparison.delta > 0) t.system.green else if (comparison.delta < 0) t.system.red else t.onSurfaceVariant,
                    )
                } else if (error != null) {
                    OverviewError(tr("同期比较：") + error, workbench::selectMonth)
                } else {
                    BusyLabel(tr("加载同期数据…"))
                }
            }
            StandardButton(tr("任务统计"), workbench::showTasksForSelectedMonth, height = OverviewMetrics.buttonHeight)
        }
        HistoryCard(
            detail.distribution,
            if (stretches) Modifier.weight(1f) else Modifier,
            title = tr("所选月成果"),
            subtitle = tr("完成活动与当前状态"),
            completedTiming = state.monthTiming,
        )
    }
}

/** 近期趋势（:240-248）。 */
@Composable
private fun RecentTrendCard(workbench: OverviewWorkbenchModel, state: OverviewState, modifier: Modifier) {
    OverviewCard(tr("近期趋势"), modifier.testTag(OverviewTags.PREVIEW), subtitle = tr("最近 7 天")) {
        val error = state.errorMessage
        if (error != null) {
            OverviewError(error, workbench::refresh)
        } else {
            RecentTimingChart(state.daily, state.dayTimings)
            StandardButton(tr("展开趋势分析"), { workbench.tab = OverviewTab.TRENDS }, height = OverviewMetrics.buttonHeight)
        }
    }
}

/** 所选月份的复盘预览，随上方的月份切换（:250-256）。 */
@Composable
private fun ReviewPreviewCard(model: AppModel, workbench: OverviewWorkbenchModel, review: MonthReview, modifier: Modifier) {
    OverviewCard(
        tr("月度复盘"),
        modifier.testTag(OverviewTags.REVIEW_PREVIEW),
        subtitle = review.monthStart?.let { OverviewDates.labelKey(it, "yyyy 年 M 月") },
    ) {
        MonthlyInsightContent(model.insight, review, model.settings, model.credentials, model.aiPorts.probe)
        StandardButton(tr("查看完整复盘与分享"), { workbench.tab = OverviewTab.REVIEW }, height = OverviewMetrics.buttonHeight)
    }
}

// MARK: - 任务统计

/** 任务统计，含范围选择、自定义范围、分享（OverviewWorkbench.swift:258-319）。 */
@Composable
internal fun ColumnScope.OverviewTasksSection(model: AppModel, workbench: OverviewWorkbenchModel, state: OverviewState, columns: Int) {
    val selection by workbench.selection.collectAsState()
    // 点「分享」那一刻的数据，打开期间不随刷新变（Mac `.sheet(item: $sharing)`）。
    var sharing by remember { mutableStateOf<StatsShareData?>(null) }
    SectionTitleRow(tr("任务统计")) {
        HelpTooltip(tr("把当前范围的统计做成图片分享")) {
            StandardButton(
                tr("分享"),
                { sharing = workbench.shareData() },
                enabled = workbench.shareData(state) != null,
                icon = Icons.Regular.Share,
                height = OverviewMetrics.buttonHeight,
            )
        }
        LabeledComboBox(
            tr("范围"),
            OverviewScope.entries.map { Segment(it, label = it.title) },
            selected = selection.scope,
            onSelect = workbench::setScope,
        )
    }
    sharing?.let { StatsShareSheet(it, model.settings, model.fileDialogs, onDismiss = { sharing = null }) }

    if (selection.scope == OverviewScope.SELECTED_MONTH) OverviewMonthControls(workbench)
    if (selection.scope == OverviewScope.CUSTOM) CustomRangeRow(workbench, selection.draftStart, selection.draftEnd)
    val rangeError = selection.rangeError
    if (rangeError != null) OverviewError(rangeError, workbench::loadRange)

    val today = workbench.today()
    if (selection.scope == OverviewScope.ALL_TIME) {
        AllTimeContent(model, workbench, state)
    } else if (rangeError != null) {
        // 范围无效：只有上面的错误，不显示上一次的结果（:293）。
    } else if (state.intervalLoading) {
        OverviewLoading(tr("计算所选区间…"), minHeight = 200.dp)
    } else if (state.intervalError != null) {
        OverviewError(state.intervalError, workbench::loadRange)
    } else if (state.interval != null) {
        val review = state.interval
        val phrase = workbench.rangePhrase()
        FixedLineText(
            workbench.intervalCaption(),
            DeadlinerType.callout,
            DeadlinerType.calloutLineHeight,
            LocalPalette.current.onSurfaceVariant,
        )
        MetricsCard(review, comparison = tr("较上一等长周期"))
        OverviewGrid(
            minOf(columns, 2),
            listOf(
                { m ->
                    HistoryCard(
                        state.intervalDistribution, m,
                        title = tr("状态分布"),
                        subtitle = tr("四种状态互斥"),
                        completedTiming = state.intervalTiming,
                    )
                },
                { m -> PeriodCard(state.intervalPeriods, m) },
            ),
        )
        ActivityChartCard(review.daily, title = tr("%@完成活动", phrase))
        state.focusInterval?.let { FocusInvestmentCard(it, today) }
        CompletionTimingCard(state.intervalTiming, subtitle = tr("%@内完成的任务", phrase))
        CaptionNote(tr("完成活动按实际完成日期；待办、逾期、放弃及指标按截止日期。指标中的逾期沿用 Core 未完成口径，含放弃。"))
        if (review.completedTitles.isNotEmpty()) TitlesCard(review, title = tr("%@内完成的任务", phrase))
    }
}

/**
 * 「自定义」的起止日期和「应用范围」（:269-278）：只选日期，上限今天；点了「应用范围」才重新计算。
 * 放得下时是一行、间距 8；窗口很窄时整组折到下一行（标签不与它的日期分开）。
 */
@Composable
private fun CustomRangeRow(workbench: OverviewWorkbenchModel, start: LocalDate, end: LocalDate) {
    val zone = ZoneId.systemDefault()
    val bounds = DatePickerBounds.through(workbench.today().atTime(LocalTime.of(23, 59)).atZone(zone))
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun field(label: String, date: LocalDate, set: (LocalDate) -> Unit) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = DeadlinerType.body, color = LocalPalette.current.onSurfaceVariant, maxLines = 1, softWrap = false)
                DeadlinerDatePicker(
                    selection = date.atStartOfDay(zone),
                    onSelectionChange = { picked -> picked?.let { set(it.withZoneSameInstant(zone).toLocalDate()) } },
                    mode = DatePickerMode.DATE,
                    bounds = bounds,
                    allowsNone = false,
                    zone = zone,
                )
            }
        }
        field(tr("开始"), start, workbench::setDraftStart)
        field(tr("结束（含）"), end, workbench::setDraftEnd)
        AccentButton(tr("应用范围"), workbench::applyCustomRange, height = OverviewMetrics.buttonHeight)
    }
}

/** 「全部时间」：可排序的三张卡，始终一列（:280-292）。 */
@Composable
private fun AllTimeContent(model: AppModel, workbench: OverviewWorkbenchModel, state: OverviewState) {
    val error = state.errorMessage
    if (error != null) {
        OverviewError(error, workbench::refresh)
        return
    }
    val order = remember(model) { CardOrder(model.settings, OverviewStorage.TASK_ORDER_KEY, OverviewTaskCard.entries) }
    CardOrderButton(order) { it.title }
    for (card in order.cards) {
        key(card) {
            when (card) {
                OverviewTaskCard.TODAY -> TodayCard(state.today)
                OverviewTaskCard.TIME_OF_DAY -> PeriodCard(state.periods)
                OverviewTaskCard.HISTORY -> HistoryCard(state.history, title = tr("历史统计"), subtitle = tr("全部时间"))
            }
        }
    }
}

/** 保存在设置里的卡片顺序（Mac `@AppStorage`）：置顶时同时保存并重画。 */
private class CardOrder<C : SortableCard>(private val settings: SettingsStore, private val key: String, private val all: List<C>) {
    private var raw by mutableStateOf(settings.string(key).orEmpty())

    val cards: List<C> get() = OverviewStorage.order(raw, all)

    fun pin(card: C) {
        raw = OverviewStorage.raw(OverviewStorage.pinned(cards, card))
        settings.putString(key, raw)
    }
}

/** 「卡片排序」：每张卡一项「将『…』置顶」，按当前顺序列出（:283-287、:467-471）。 */
@Composable
private fun <C : SortableCard> CardOrderButton(order: CardOrder<C>, title: (C) -> String) {
    DropDownButton(tr("卡片排序"), { order.cards.map { card -> MenuEntry.Action(tr("将「%@」置顶", title(card))) { order.pin(card) } } })
}

// MARK: - 趋势分析

/** 趋势分析（OverviewWorkbench.swift:453-489）。[contentWidth] 是内容区的宽度，用来先算出热力图卡片的内容宽。 */
@Composable
internal fun ColumnScope.OverviewTrendsSection(
    model: AppModel,
    workbench: OverviewWorkbenchModel,
    state: OverviewState,
    columns: Int,
    contentWidth: Dp,
) {
    val order = remember(model) { CardOrder(model.settings, OverviewStorage.TREND_ORDER_KEY, OverviewTrendCard.entries) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // 两行之间是 SwiftUI `VStack` 对文字的默认间距，实测约 1.5。
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
            SectionTitle(tr("趋势分析"))
            CaptionNote(tr("以今天为锚点 · 不随总览选月改变"))
        }
        CardOrderButton(order) { it.title }
    }
    // 重试只刷新 store，不重算范围和洞察（:473）。
    state.errorMessage?.let { OverviewError(it, model.overview::refresh) }

    val gridColumns = minOf(columns, 2)
    val cardWidth = (contentWidth - OverviewMetrics.gridColumnGap * (gridColumns - 1)) / gridColumns
    val today = workbench.today()
    OverviewGrid(
        gridColumns,
        order.cards.map { card ->
            { m ->
                when (card) {
                    OverviewTrendCard.ANNUAL -> if (state.annualLoading) {
                        // 加载和出错也占一格，贴着格子顶边居中（Mac `GridItem(alignment: .top)`）。
                        Box(m, contentAlignment = Alignment.TopCenter) { OverviewLoading(tr("加载年度贡献…")) }
                    } else if (state.annualError != null) {
                        Box(m, contentAlignment = Alignment.TopCenter) { OverviewError(state.annualError, model.overview::refresh) }
                    } else {
                        HeatmapCard(state.annual, state.annualFocus, m, contentWidth = cardWidth - OverviewMetrics.cardPadding * 2)
                    }
                    OverviewTrendCard.DAILY -> DailyCard(state.daily, model.settings, m)
                    OverviewTrendCard.MONTHLY -> MonthlyCard(state.monthly, state.monthTimings, m)
                    OverviewTrendCard.WEEKLY -> WeeklyCard(state.weekly, m)
                    OverviewTrendCard.FOCUS -> FocusBarsCard(state.focusLast30?.daily.orEmpty(), tr("近 30 天"), today, m)
                }
            }
        },
    )
}

// MARK: - 月度复盘

/** 打开导出弹窗那一刻的复盘和洞察。 */
private class ReviewExport(val review: MonthReview, val insight: MonthlyInsight?)

/** 月度复盘（OverviewReviewWorkspace.swift:105-146）。与总览共用所选月份。 */
@Composable
internal fun ColumnScope.OverviewReviewSection(model: AppModel, workbench: OverviewWorkbenchModel, state: OverviewState, columns: Int) {
    val selection by workbench.selection.collectAsState()
    val review = state.month?.review
    // 导出弹窗用打开时的数据：选完背景图回到前台会刷新，月份数据先清空再读，弹窗不能跟着关掉、丢掉选好的背景图。
    var exporting by remember { mutableStateOf<ReviewExport?>(null) }
    var configuring by remember { mutableStateOf(false) }

    SectionTitleRow(tr("月度复盘")) {
        StandardButton(tr("AI 配置"), { configuring = true }, height = OverviewMetrics.buttonHeight)
        StandardButton(
            tr("导出与分享"),
            {
                if (review != null) {
                    exporting = ReviewExport(review, model.insight.state.value.result?.takeIf { it.month == review.monthStart })
                }
            },
            enabled = review?.monthStart != null && !state.monthLoading,
            icon = Icons.Regular.Share,
            height = OverviewMetrics.buttonHeight,
        )
    }
    OverviewMonthControls(workbench)
    CaptionNote(
        if (selection.selectedMonth >= OverviewPeriod.month(workbench.today())) {
            tr("本月进行中，数据统计到今天 · 指标按截止日期，活动按完成日期；逾期指标含放弃任务。")
        } else {
            tr("指标按截止日期，活动按完成日期；逾期指标含放弃任务。")
        },
    )
    val error = state.monthError
    if (error != null) {
        OverviewError(error, { model.overview.loadMonth(OverviewPeriod.key(selection.selectedMonth)) })
    } else if (review != null && !state.monthLoading) {
        val today = workbench.today()
        OverviewCard(tr("AI 月度洞察")) {
            MonthlyInsightContent(model.insight, review, model.settings, model.credentials, model.aiPorts.probe)
        }
        MetricsCard(review)
        // 复盘里的日历不传专注时长（A44 = a 照搬）。
        OverviewRow(
            minOf(columns, 2),
            { m -> ActivityCalendarCard(review, today, m) },
            { m -> TitlesCard(review, m) },
        )
    } else {
        OverviewLoading(tr("加载复盘…"), minHeight = 200.dp)
    }
    // Mac 在末尾用 `Color.clear.frame(height: 0)` 挂两个弹窗，多出一个块间距（:139）。
    Spacer(Modifier.height(0.dp))

    exporting?.let { ReviewExportSheet(it.review, it.insight, model.fileDialogs, onDismiss = { exporting = null }) }
    if (configuring) {
        MonthlyInsightSettingsSheet(
            model.settings,
            model.credentials,
            // 保存后按新配置重新生成当前月份的洞察（:143-146）。
            onSaved = { model.overview.state.value.month?.review?.let { model.insight.resolve(it, retry = true) } },
            onDismiss = { configuring = false },
            transport = model.aiPorts.probe,
        )
    }
}
