package com.deadliner.windows.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.OverviewTab
import com.deadliner.windows.stores.OverviewWorkbenchModel
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import com.deadliner.windows.ui.components.scrollbarGutter
import com.deadliner.windows.ui.habits.BusyRing
import com.deadliner.windows.ui.icons.AppIcons

/** 概览页外框的尺寸（OverviewWorkbench.swift:118-134）。 */
internal object OverviewPageMetrics {
    /** 内容最宽 1800（不含四周 24），再宽时居中。 */
    val maxContentWidth = 1800.dp
    val padding = 24.dp
    val blockSpacing = 18.dp

    /** 按主体的可用宽度（含四周 24）定列数：≥ 1200 三列、≥ 850 两列、否则一列（:118）。 */
    fun columns(width: Dp): Int = if (width >= 1200.dp) 3 else if (width >= 850.dp) 2 else 1
}

internal object OverviewTags {
    /** 当前分区的内容列（分区标题到最后一块，四周 24 之内）。 */
    const val CONTENT = "overview.content"

    /** 滚动的容器。 */
    const val SCROLL = "overview.scroll"
    const val TABS = "overview.tabs"
    const val LOADING = "overview.loading"
    const val MONTH_CONTROLS = "overview.month"
    const val RESULT = "overview.result"
    const val PREVIEW = "overview.preview"
    const val REVIEW_PREVIEW = "overview.reviewPreview"
}

/**
 * 概览页（Mac `OverviewView` / `OverviewWorkbench`，OverviewWorkbench.swift:101-163；overview-page §3）。工作台随页面 `remember`，
 * 每次进入重新计起（所选月份、范围都不保存）。
 */
@Composable
fun OverviewPage(model: AppModel) {
    OverviewPageContent(model, rememberOverviewWorkbench(model))
}

/**
 * 头部条（标题、居中的分区切换、加载转圈、刷新，:139-152）+ [OverviewWorkbenchBody]。不碰工作台的生命周期：自检图
 * `frame-overview-*` 传已经读好数据的 [workbench]，不会因为再次 `appear()` 画出加载中的样子。
 */
@Composable
internal fun OverviewPageContent(model: AppModel, workbench: OverviewWorkbenchModel) {
    val t = LocalPalette.current
    val state by model.overview.state.collectAsState()
    val tab by workbench.tabState.collectAsState()
    PageScaffold(
        header = {
            PageHeader(
                Page.OVERVIEW.title,
                center = {
                    val name = tr("概览分区")
                    SegmentedControl(
                        OverviewTab.entries.map { Segment(it, label = it.title) },
                        selected = tab,
                        onSelect = { workbench.tab = it },
                        modifier = Modifier.testTag(OverviewTags.TABS).semantics { contentDescription = name },
                    )
                },
            ) {
                if (state.isLoading) BusyRing(Modifier.testTag(OverviewTags.LOADING), size = 16.dp)
                CommandBarButton(
                    AppIcons.syncNow,
                    tooltip = tr("刷新所有概览数据"),
                    onClick = workbench::refresh,
                    contentDescription = tr("刷新"),
                )
            }
        },
        atmosphereTone = t.primary,
    ) {
        OverviewWorkbenchBody(model, workbench)
    }
}

/**
 * 建工作台并接上生命周期（OverviewWorkbench.swift:154-162）：出现时读取；回到前台、跨天、时区变化（`overviewRefreshTick`）时刷新；
 * `store.month` / `store.lastMonth` 变化时读洞察；显示期间注册 Ctrl+←/→（`overviewMonthStep`）。
 */
@Composable
internal fun rememberOverviewWorkbench(model: AppModel): OverviewWorkbenchModel {
    val workbench = remember(model) { OverviewWorkbenchModel(model.overview, model.insight, model.settings, clock = model.overviewClock) }
    LaunchedEffect(workbench) {
        workbench.appear()
        workbench.bind(this)
    }
    val tick = model.overviewRefreshTick
    LaunchedEffect(workbench, tick) { workbench.onRefreshTick(tick) }
    DisposableEffect(model, workbench) {
        val step = workbench::monthStep
        model.overviewMonthStep = step
        onDispose { if (model.overviewMonthStep === step) model.overviewMonthStep = null }
    }
    return workbench
}

/**
 * 概览页的主体（没有头部条，:116-135）：按可用宽度定列数（[OverviewPageMetrics.columns]，含滚动条占位和四周 24，同 Mac 的
 * `GeometryReader`），当前分区滚动显示。内容最宽 1800、四周 24、居中，块间距 18。换分区时整块重建（Mac `.id(tab)`）：
 * 滚动回到顶部，卡片里的悬停、选中也重新开始。
 *
 * 参考图 `desktop-*` 是没有工具栏的窗口，截图写
 * `PageScaffold(header = null, atmosphereTone = t.primary) { OverviewWorkbenchBody(model, workbench) }`，氛围光从 y = 0 开始。
 */
@Composable
internal fun OverviewWorkbenchBody(model: AppModel, workbench: OverviewWorkbenchModel, modifier: Modifier = Modifier) {
    val state by model.overview.state.collectAsState()
    val tab by workbench.tabState.collectAsState()
    val activity = rememberScrollbarActivity()
    BoxWithConstraints(modifier.fillMaxSize().revealsScrollbar(activity)) {
        val columns = OverviewPageMetrics.columns(maxWidth)
        // 「始终显示滚动条」时先扣掉滚动条的宽度，内容不压在它下面（Mac 的传统滚动条同样从 ScrollView 里占宽）。
        val width = (maxWidth - scrollbarGutter()).coerceAtLeast(0.dp)
        val contentWidth = (width - OverviewPageMetrics.padding * 2).coerceIn(0.dp, OverviewPageMetrics.maxContentWidth)
        key(tab) {
            val scroll = rememberScrollState()
            Column(Modifier.testTag(OverviewTags.SCROLL).fillMaxSize().verticalScroll(scroll)) {
                Column(
                    Modifier
                        .width(width)
                        .padding(OverviewPageMetrics.padding)
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .widthIn(max = OverviewPageMetrics.maxContentWidth)
                        .fillMaxWidth()
                        .testTag(OverviewTags.CONTENT),
                    verticalArrangement = Arrangement.spacedBy(OverviewPageMetrics.blockSpacing),
                ) {
                    when (tab) {
                        OverviewTab.DASHBOARD -> OverviewDashboardSection(model, workbench, state, columns)
                        OverviewTab.TASKS -> OverviewTasksSection(model, workbench, state, columns)
                        OverviewTab.TRENDS -> OverviewTrendsSection(model, workbench, state, columns, contentWidth)
                        OverviewTab.REVIEW -> OverviewReviewSection(model, workbench, state, columns)
                    }
                }
            }
            OverlayVerticalScrollbar(
                rememberScrollbarAdapter(scroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp),
                activity,
                alwaysVisible = PlatformScrollbars.alwaysVisible,
            )
        }
    }
}
