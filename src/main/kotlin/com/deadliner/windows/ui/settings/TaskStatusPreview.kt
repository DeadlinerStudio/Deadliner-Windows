package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.tasks.TaskCard
import java.time.Instant
import java.time.temporal.ChronoUnit

@Composable
fun TaskStatusPreview(statuses: List<IndicatorStatus> = IndicatorStatus.entries, modifier: Modifier = Modifier) {
    val now = rememberMinuteTick().toInstant()
    val label = tr("任务卡片预览")
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp).clearAndSetSemantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Mac `.font(.caption.weight(.semibold))` 一行 13（[DeadlinerType.captionLineHeight]）。
        Text(tr("预览"), style = DeadlinerType.caption.copy(fontWeight = FontWeight.SemiBold).withLineHeight(DeadlinerType.captionLineHeight),
            color = LocalPalette.current.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            statuses.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { status -> TaskCard(previewTask(status, now), null, now, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

internal fun previewTask(status: IndicatorStatus, now: Instant): TaskItem {
    val (title, due) = when (status) {
        IndicatorStatus.NOT_STARTED -> "准备演讲" to now.plus(6, ChronoUnit.DAYS)
        IndicatorStatus.UNDERGO -> "阅读论文" to now.plus(4, ChronoUnit.DAYS)
        IndicatorStatus.NEAR -> "提交作业" to now.plus(5, ChronoUnit.HOURS)
        IndicatorStatus.PASSED -> "整理笔记" to now.minus(1, ChronoUnit.DAYS)
        IndicatorStatus.COMPLETED -> "购买咖啡豆" to now.plusSeconds(60)
        IndicatorStatus.COMPLETED_AHEAD -> "预习下周课程" to now.plus(5, ChronoUnit.DAYS)
        IndicatorStatus.COMPLETED_EARLY -> "交实验报告" to now.plus(3, ChronoUnit.DAYS)
        IndicatorStatus.ABANDONED -> "旧的计划" to now.plus(1, ChronoUnit.DAYS)
    }
    val start = when (status) {
        IndicatorStatus.NOT_STARTED, IndicatorStatus.COMPLETED_AHEAD -> now.plus(2, ChronoUnit.DAYS)
        else -> null
    }
    val state = when (status) {
        IndicatorStatus.ABANDONED -> TaskState.ABANDONED
        IndicatorStatus.COMPLETED, IndicatorStatus.COMPLETED_AHEAD, IndicatorStatus.COMPLETED_EARLY -> TaskState.COMPLETED
        else -> TaskState.ACTIVE
    }
    return TaskItem(id = "preview-" + status.storageValue, title = tr(title), note = status.title,
        startAt = start, dueAt = due, state = state, isStarred = status == IndicatorStatus.UNDERGO,
        categoryId = null, subtaskDone = 0, subtaskTotal = 0, createdAt = now.minus(3, ChronoUnit.DAYS),
        updatedAt = null, completedAt = now.takeIf { state == TaskState.COMPLETED })
}

