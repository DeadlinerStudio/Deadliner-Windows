package com.deadliner.windows.today

import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Lifi 对话中的一条消息（Mac `LifiAssistantStore.Message`，`Features/Lifi/LifiAssistantStore.swift:11-24`）。
 * 这里只保留「今天」页需要的信息：任务 / 习惯草案只记条数。06 号模块的对话界面可以用自己的消息模型，
 * 只要能换算成它交给 [TodayLifiBrief.derive]。
 */
data class LifiMessage(val kind: Kind, val id: String = UUID.randomUUID().toString()) {
    sealed interface Kind {
        data class User(val text: String) : Kind
        data class Assistant(val text: String) : Kind
        data class Notice(val text: String) : Kind
        data class Error(val text: String) : Kind

        /** 工具调用的确认；[resolved] 为 null 表示还在等用户回答。 */
        data class Approval(val id: String, val title: String, val detail: String, val resolved: String? = null,
                            val isRead: Boolean? = null, val canRemember: Boolean? = isRead) : Kind

        /** Lifi 提出的任务草案（条数）。 */
        data class Tasks(val count: Int) : Kind

        /** Lifi 提出的习惯草案（条数）。 */
        data class Habits(val count: Int) : Kind
    }
}

/**
 * 对工具调用确认的回答（Mac `LifiAssistantStore.Approval`，LifiAssistantStore.swift:247）。
 * gaps §1.5 写的是嵌套的 `LifiAssistantStore.Approval`；`LifiAssistantStore` 属 06 号模块，03 不先建这个类，所以放在顶层。
 * 06 若要嵌套名，可在自己的类里 `typealias Approval = LifiApproval`。
 */
enum class LifiApproval { ONCE, SESSION, ALWAYS, DENY }

/**
 * 「安排今天」这一轮的状态（Mac `TodayLifiBrief`，`Features/Today/TodayExtras.swift:569-592`；来自 `LifiAssistantStore.brief`）。
 */
data class TodayLifiBrief(
    val phase: Phase,
    /** Lifi 的回复（逐字出现）。 */
    val reply: String,
    /** Lifi 提出的任务、习惯条数（在对话窗口里添加）。 */
    val proposals: Int,
    /** 发出「安排今天」的时间；卡片标题右侧显示 `TodayPlan.clock(date)`。 */
    val date: Instant?,
) {
    data class Approval(
        val id: String,
        val title: String,
        val detail: String,
        val isRead: Boolean,
        /** 显式要求逐次确认的读取不能复用授权。 */
        val canRemember: Boolean = isRead,
    )

    /** 四个分支（Mac `TodayLifiBrief.Phase`：running / approval / done / failed；命名照 gaps §1.5）。 */
    sealed interface Phase {
        data class Running(val status: String?) : Phase
        data class AwaitingApproval(val approval: Approval) : Phase
        data object Done : Phase
        data class Failed(val message: String) : Phase
    }

    companion object {
        /**
         * 由对话算出这一轮的状态（Mac `LifiAssistantStore.brief`，LifiAssistantStore.swift:131-157）：
         * 找到「安排今天」发出的那条消息，之后到下一条用户消息为止：回复拼起来，记下最后一条错误、最后一个没回答的确认，
         * 累计草案条数。还在这一轮且有待确认 → 等待确认；还在这一轮且正在运行 → 运行中（带阶段文字）；
         * 有错误且没有回复 → 失败；否则完成。找不到那条消息（还没安排过、对话已清空）为 null。
         */
        fun derive(messages: List<LifiMessage>, briefMessageId: String?, isRunning: Boolean, status: String?, briefDate: Instant?): TodayLifiBrief? {
            val start = briefMessageId ?: return null
            val index = messages.indexOfFirst { it.id == start }
            if (index < 0) return null
            var reply = ""
            var proposals = 0
            var error: String? = null
            var approval: Approval? = null
            var isCurrent = true
            for (message in messages.subList(index + 1, messages.size)) {
                when (val kind = message.kind) {
                    is LifiMessage.Kind.User -> isCurrent = false
                    is LifiMessage.Kind.Assistant -> reply += kind.text
                    is LifiMessage.Kind.Error -> error = kind.text
                    is LifiMessage.Kind.Approval -> if (kind.resolved == null) {
                        val read = kind.isRead ?: kind.title.startsWith(tr("允许读取"))
                        approval = Approval(kind.id, kind.title, kind.detail, read, kind.canRemember ?: read)
                    }
                    is LifiMessage.Kind.Tasks -> proposals += kind.count
                    is LifiMessage.Kind.Habits -> proposals += kind.count
                    is LifiMessage.Kind.Notice -> Unit
                }
                if (!isCurrent) break
            }
            val pending = approval
            val failure = error
            val phase = when {
                isCurrent && pending != null -> Phase.AwaitingApproval(pending)
                isCurrent && isRunning -> Phase.Running(status)
                failure != null && reply.isEmpty() -> Phase.Failed(failure)
                else -> Phase.Done
            }
            return TodayLifiBrief(phase, reply, proposals, briefDate)
        }

        /** 卡片只显示今天发出的那一轮（TodayView.swift:453-455）；昨天的或没有时间的为 null。 */
        fun forToday(brief: TodayLifiBrief?, now: Instant, zone: ZoneId = ZoneId.systemDefault()): TodayLifiBrief? {
            val date = brief?.date ?: return null
            return if (date.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()) brief else null
        }
    }
}

/**
 * Lifi 对话与「安排今天」的状态机（Mac `LifiAssistantStore` 中与「今天」页有关的部分，不含 Core 会话与事件处理）。
 * 不可变：每个操作返回新的状态，06 号模块的 Store 可以直接用它管理消息列表，[brief] 交给「今天」页。
 */
data class LifiConversation(
    val messages: List<LifiMessage> = emptyList(),
    val isRunning: Boolean = false,
    /** 正在进行的阶段（「正在思考」等）。 */
    val status: String? = null,
    val briefMessageId: String? = null,
    val briefDate: Instant? = null,
) {
    val canSend: Boolean get() = !isRunning

    val brief: TodayLifiBrief? get() = TodayLifiBrief.derive(messages, briefMessageId, isRunning, status, briefDate)

    /**
     * 发送（LifiAssistantStore.swift:96-115）：去首尾空白，为空或正在运行时不处理；先加上用户消息，
     * [problem]（会话不可用的原因，例如没有配置）不为 null 时再加一条错误并结束，否则进入运行中（「Lifi 正在思考…」）。
     */
    fun send(raw: String, problem: String?): LifiConversation {
        val text = raw.trimSwift()
        if (text.isEmpty() || isRunning) return this
        val withUser = copy(messages = messages + LifiMessage(LifiMessage.Kind.User(text)))
        if (problem != null) return withUser.copy(messages = withUser.messages + LifiMessage(LifiMessage.Kind.Error(problem)))
        return withUser.copy(isRunning = true, status = tr("Lifi 正在思考…"))
    }

    /** 「安排今天」（LifiAssistantStore.swift:118-125）：与发送相同，发出的是用户消息时记下它和时间。 */
    fun sendBrief(prompt: String, problem: String?, now: Instant): LifiConversation {
        if (!canSend) return this
        val index = messages.size
        val next = send(prompt, problem)
        val sent = next.messages.getOrNull(index) ?: return next
        if (sent.kind !is LifiMessage.Kind.User) return next
        return next.copy(briefMessageId = sent.id, briefDate = now)
    }

    /** 追加一条消息（Core 事件：回复、确认、草案等）。 */
    fun append(kind: LifiMessage.Kind): LifiConversation = copy(messages = messages + LifiMessage(kind))

    /** 更新阶段文字。 */
    fun withStatus(status: String?): LifiConversation = copy(status = status)

    /** 这一轮结束（LifiAssistantStore.swift:183-187）：有错误时加一条错误消息。 */
    fun finish(error: String?): LifiConversation {
        val ended = copy(isRunning = false, status = null)
        return if (error != null) ended.append(LifiMessage.Kind.Error(error)) else ended
    }

    /** 停止（LifiAssistantStore.swift:159-164）：只在运行中有效；结束后加一条「已停止」。 */
    fun cancel(): LifiConversation {
        if (!isRunning) return this
        return finish(null).append(LifiMessage.Kind.Notice(tr("已停止")))
    }

    /** 把某个确认标记为已回答。 */
    fun resolveApproval(id: String, resolved: String): LifiConversation = copy(
        messages = messages.map { message ->
            val kind = message.kind
            if (kind is LifiMessage.Kind.Approval && kind.id == id && kind.resolved == null) message.copy(kind = kind.copy(resolved = resolved)) else message
        },
    )

    /** 清空对话（LifiAssistantStore.swift:167-175）。 */
    fun reset(): LifiConversation = LifiConversation()
}

/**
 * 「今天」页需要的 Lifi 能力（Mac `TodayView` 里 `lifi: LifiAssistantStore?` 用到的部分：`brief`、`canSend`、
 * `sendBrief`、`cancel`、`resolve`）。06 号模块的 `LifiAssistantStore` 实现它；在那之前用 [NotConfiguredLifiSource]。
 * 「在 Lifi 中继续」打开对话窗口走 `AppModel.openLifi()`。
 *
 * gaps §1.5 原定不设接口、由 `TodayPage` 组装 `TodayLifiActions(canStart, plan, stop, resolve, openLifi?)`；本轮的任务决定
 * 「06 号模块拥有 Lifi，03 定义接口并打桩」，以此为准。对应关系：`canStart` = [canSend]，`plan` = [sendBrief]，`stop` = [cancel]，
 * `resolve` = [resolve]，`openLifi` = `AppModel.openLifi`；[isAvailable] 为 false 相当于 `lifiActions == null`。
 */
interface TodayLifiSource {
    /** 当前构建含 Lifi（Mac `LifiSettings.isAvailable`）；为 false 时今天页不显示 Lifi 卡片，完整样式的说明也不提 Lifi。 */
    val isAvailable: Boolean

    /** 「安排今天」这一轮；还没安排过为 null。卡片再经 [TodayLifiBrief.forToday] 只显示今天的。 */
    val brief: StateFlow<TodayLifiBrief?>

    /** 没有正在进行的对话（Lifi 正在回答其他问题时不能开始）。 */
    val canSend: StateFlow<Boolean>

    /** 发出「安排今天」（[prompt] 一般是 `TodayPlan.lifiPrompt(now)`）。 */
    fun sendBrief(prompt: String)

    fun cancel()

    /** 回答工具调用的确认。 */
    fun resolve(id: String, answer: LifiApproval)
}

/**
 * 06 号模块接入前的替身：行为同 Mac「已包含 Lifi、但还没在设置里配置」——发出「安排今天」后对话里是用户消息加一条错误
 * 「请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key」，卡片显示失败。没有网络、不读任何密钥。
 * [isAvailable] 默认 true（卡片照常出现）；传 false 时行为同 Mac「当前构建未包含 Lifi AI」，今天页应隐藏卡片。
 * 方法在 EDT 上调用。
 */
class NotConfiguredLifiSource(
    override val isAvailable: Boolean = true,
    private val clock: () -> Instant = Instant::now,
) : TodayLifiSource {
    private val conversation = MutableStateFlow(LifiConversation())

    /** 整个对话（测试与 06 号模块替换前的对话窗口占位用）。 */
    val state: StateFlow<LifiConversation> = conversation.asStateFlow()

    private val _brief = MutableStateFlow<TodayLifiBrief?>(null)
    private val _canSend = MutableStateFlow(true)
    override val brief: StateFlow<TodayLifiBrief?> = _brief.asStateFlow()
    override val canSend: StateFlow<Boolean> = _canSend.asStateFlow()

    private val problem: String
        get() = if (isAvailable) tr("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key") else tr("当前构建未包含 Lifi AI")

    override fun sendBrief(prompt: String) = update { it.sendBrief(prompt, problem, clock()) }

    override fun cancel() = update { it.cancel() }

    private fun update(change: (LifiConversation) -> LifiConversation) {
        val next = change(conversation.value)
        conversation.value = next
        _brief.value = next.brief
        _canSend.value = next.canSend
    }

    override fun resolve(id: String, answer: LifiApproval) = Unit
}
