package com.deadliner.windows.ui.lifi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.HabitProposal
import com.deadliner.windows.lifi.LifiChatMessage.Kind
import com.deadliner.windows.lifi.TaskProposal
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.quickadd.QuickAddLogic

@Composable
private fun ChatCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.background(LocalPalette.current.cardBase, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ApprovalCard(item: Kind.Approval, resolve: (String, LifiApproval) -> Unit) {
    val t = LocalPalette.current
    ChatCard {
        Text(item.title, style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), color = t.onSurface)
        if (item.detail.isNotEmpty()) Text(item.detail, style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurfaceVariant)
        val resolved = item.resolved
        if (resolved != null) {
            Text(resolved, style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentButton(tr("允许一次"), { resolve(item.callId, LifiApproval.ONCE) }, Modifier.testTag(LifiChatTags.approval(item.callId, LifiApproval.ONCE)), height = 24.dp)
                if (item.isRead && item.canRemember) {
                    StandardButton(tr("记住本会话"), { resolve(item.callId, LifiApproval.SESSION) }, Modifier.testTag(LifiChatTags.approval(item.callId, LifiApproval.SESSION)), height = 24.dp)
                    StandardButton(tr("永久开启"), { resolve(item.callId, LifiApproval.ALWAYS) }, Modifier.testTag(LifiChatTags.approval(item.callId, LifiApproval.ALWAYS)), height = 24.dp)
                }
                StandardButton(tr("拒绝"), { resolve(item.callId, LifiApproval.DENY) }, Modifier.testTag(LifiChatTags.approval(item.callId, LifiApproval.DENY)), height = 24.dp)
            }
        }
    }
}

@Composable
internal fun TaskProposals(id: String, items: List<TaskProposal>, busy: Set<String>, actions: LifiChatActions) {
    val zone = LocalClock.current.zone
    ChatCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val title = if (items.size > 1) tr("批量任务：共 %lld 条", items.size) else tr("任务")
            Text(title, Modifier.weight(1f), style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight))
            if (items.size > 1 && items.any { it.addedUid == null }) {
                StandardButton(
                    tr("全部添加"), { actions.addAllTasks(id) }, Modifier.testTag(LifiChatTags.addAll(id)),
                    enabled = items.none { it.id in busy }, height = 24.dp,
                )
            }
        }
        for (item in items) {
            val due = item.draft.dueAt
            val detail = if (due == null) tr("未设置截止时间") else tr("截止：") + TimeFormats.dateTime(due.atZone(zone), weekday = true, year = false)
            ProposalRow(item.draft.title, detail, if (item.addedUid == null) tr("添加") else tr("撤回"), item.id, busy) {
                actions.toggleTask(id, item.id)
            }
        }
    }
}

@Composable
internal fun HabitProposals(id: String, items: List<HabitProposal>, busy: Set<String>, actions: LifiChatActions) {
    ChatCard {
        val title = if (items.size > 1) tr("批量习惯：共 %lld 条", items.size) else tr("习惯")
        Text(title, style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight))
        for (item in items) {
            ProposalRow(item.draft.name, QuickAddLogic.habitSummary(item.draft), if (item.addedUid == null) tr("建立") else tr("撤回"), item.id, busy) {
                actions.toggleHabit(id, item.id)
            }
        }
    }
}

@Composable
private fun ProposalRow(title: String, detail: String, button: String, id: String, busy: Set<String>, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = DeadlinerType.body.withLineHeight(16.dp))
            Text(detail, style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = LocalPalette.current.onSurfaceVariant)
        }
        StandardButton(button, toggle, Modifier.testTag(LifiChatTags.proposal(id)), enabled = id !in busy, height = 24.dp)
    }
}
