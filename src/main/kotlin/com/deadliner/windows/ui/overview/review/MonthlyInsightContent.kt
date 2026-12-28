package com.deadliner.windows.ui.overview.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ai.ProbeTransport
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsight
import com.deadliner.windows.stores.MonthlyInsightStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.BusyLabel
import com.deadliner.windows.ui.components.DeadlinerTextSelection
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.overview.OverviewMetrics

/**
 * 月度洞察的内容（Mac `MonthlyInsightContent`，OverviewReviewWorkspace.swift:5-39；overview-cards §5）：生成中、摘要与关键词、
 * 月份还没结束、等待生成、出错，按顺序判断。总览的「月度复盘」卡和复盘分区的「AI 月度洞察」卡共用。
 * 「AI 配置」打开 [MonthlyInsightSettingsSheet]，保存后 `insight.resolve(review, retry = true)`；[probe]（`model.aiPorts.probe`）交给它测试连接。
 * 按钮的顺序在「等待生成」和「出错」两种状态里相反，照 Mac。
 */
@Composable
fun MonthlyInsightContent(
    insight: MonthlyInsightStore,
    review: MonthReview,
    settings: SettingsStore,
    credentials: CredentialStore,
    probe: ProbeTransport,
    modifier: Modifier = Modifier,
) {
    val state by insight.state.collectAsState()
    var configuring by remember { mutableStateOf(false) }
    val hasMonth = review.monthStart != null
    fun generate() = insight.resolve(review, retry = true)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val result = state.result?.takeIf { it.month == review.monthStart }
        when {
            state.loading -> BusyLabel(tr("正在生成月度洞察…"))
            result != null -> InsightResult(result)
            state.monthInProgress -> InsightNote(tr("这个月还没结束，月底之后可以生成洞察"))
            state.awaitingRequest -> {
                InsightNote(tr("这个月还没有生成洞察"))
                InsightButtons {
                    StandardButton(tr("生成洞察"), ::generate, enabled = hasMonth, height = OverviewMetrics.buttonHeight)
                    StandardButton(tr("AI 配置"), { configuring = true }, height = OverviewMetrics.buttonHeight)
                }
            }
            else -> {
                InsightNote(state.error ?: tr("月度洞察尚未生成"))
                InsightButtons {
                    StandardButton(tr("AI 配置"), { configuring = true }, height = OverviewMetrics.buttonHeight)
                    StandardButton(tr("重试"), ::generate, enabled = hasMonth, height = OverviewMetrics.buttonHeight)
                }
            }
        }
    }

    if (configuring) {
        MonthlyInsightSettingsSheet(
            settings = settings,
            credentials = credentials,
            onSaved = ::generate,
            onDismiss = { configuring = false },
            transport = probe,
        )
    }
}

/** 摘要（可以选中复制）和关键词。没有关键词时 [FlowRow] 高 0，但照样占一个间距（同 Mac）。 */
@Composable
private fun ColumnScope.InsightResult(result: MonthlyInsight) {
    val t = LocalPalette.current
    DeadlinerTextSelection {
        SelectionContainer {
            Text(result.summary, style = DeadlinerType.body.withLineHeight(ReviewPosterMetrics.bodyLineHeight), color = t.onSurface)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (keyword in result.keywords) {
            Text(
                keyword,
                style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
                color = t.onSurface,
                modifier = Modifier.background(t.system.purple.opacity(0.1f), CircleShape).padding(7.dp),
            )
        }
    }
}

@Composable
private fun InsightNote(text: String) {
    Text(text, style = DeadlinerType.body.withLineHeight(ReviewPosterMetrics.bodyLineHeight), color = LocalPalette.current.onSurfaceVariant)
}

@Composable
private fun InsightButtons(content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
