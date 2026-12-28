package com.deadliner.windows.lifi

import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.ProposalCreation
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.today.LifiMessage
import com.deadliner.windows.today.TodayLifiBrief
import java.time.Instant
import java.util.UUID

data class TaskProposal(
    val draft: TaskDraft,
    val addedUid: String? = null,
    val id: String = UUID.randomUUID().toString(),
    internal val creation: ProposalCreation? = null,
)
data class HabitProposal(
    val draft: HabitDraft,
    val addedUid: String? = null,
    val id: String = UUID.randomUUID().toString(),
    internal val creation: ProposalCreation? = null,
)

data class LifiChatMessage(val kind: Kind, val id: String = UUID.randomUUID().toString()) {
    sealed interface Kind {
        data class User(val text: String) : Kind
        data class Assistant(val text: String) : Kind
        data class Notice(val text: String) : Kind
        data class Error(val text: String, val proposalId: String? = null) : Kind
        data class Approval(
            /** 本机为这一张卡生成的一次性标识，今天和聊天按钮都只能用它授权。 */
            val callId: String,
            val title: String,
            val detail: String,
            val isRead: Boolean,
            val resolved: String? = null,
            /** Core 可能跨轮复用这个标识。仅用于关联协议中的请求，不作为按钮授权凭据。 */
            val toolId: String = callId,
            val canRemember: Boolean = isRead,
        ) : Kind
        data class Tasks(val items: List<TaskProposal>) : Kind
        data class Habits(val items: List<HabitProposal>) : Kind
    }
}

fun LifiChatMessage.toLifiMessage(): LifiMessage = LifiMessage(when (val value = kind) {
    is LifiChatMessage.Kind.User -> LifiMessage.Kind.User(value.text)
    is LifiChatMessage.Kind.Assistant -> LifiMessage.Kind.Assistant(value.text)
    is LifiChatMessage.Kind.Notice -> LifiMessage.Kind.Notice(value.text)
    // Saving a proposal can be retried on its card. The Today request itself already succeeded.
    is LifiChatMessage.Kind.Error -> if (value.proposalId == null) LifiMessage.Kind.Error(value.text) else LifiMessage.Kind.Notice(value.text)
    is LifiChatMessage.Kind.Tasks -> LifiMessage.Kind.Tasks(value.items.size)
    is LifiChatMessage.Kind.Habits -> LifiMessage.Kind.Habits(value.items.size)
    is LifiChatMessage.Kind.Approval -> LifiMessage.Kind.Approval(value.callId, value.title, value.detail, value.resolved, value.isRead, value.canRemember)
}, id)

data class LifiChatState(
    val messages: List<LifiChatMessage> = emptyList(),
    val isRunning: Boolean = false,
    val status: String? = null,
    val busyProposals: Set<String> = emptySet(),
    val briefMessageId: String? = null,
    val briefDate: Instant? = null,
) {
    val canSend: Boolean get() = !isRunning
    val brief: TodayLifiBrief? get() = briefMessageId?.let {
        TodayLifiBrief.derive(messages.map(LifiChatMessage::toLifiMessage), it, isRunning, status, briefDate)
    }
}
