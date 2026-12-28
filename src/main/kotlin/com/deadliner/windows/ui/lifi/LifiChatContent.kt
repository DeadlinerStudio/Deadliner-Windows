package com.deadliner.windows.ui.lifi

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiChatState
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.SwiftEaseInOut
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import com.deadliner.windows.ui.habits.BusyRing
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.Sparkle
import io.github.composefluent.icons.regular.Compose
import kotlinx.coroutines.flow.first

internal class LifiChatActions(
    val send: (String) -> Unit,
    val stop: () -> Unit,
    val newChat: () -> Unit,
    val resolve: (String, LifiApproval) -> Unit,
    val toggleTask: (String, String) -> Unit,
    val toggleHabit: (String, String) -> Unit,
    val addAllTasks: (String) -> Unit,
    val openSettings: () -> Unit,
)

@Composable
internal fun LifiChatContent(
    state: LifiChatState,
    draft: String,
    onDraftChange: (String) -> Unit,
    isEnabled: Boolean,
    isAvailable: Boolean,
    actions: LifiChatActions,
    modifier: Modifier = Modifier,
) {
    val t = LocalPalette.current
    val inputFocus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val activity = rememberScrollbarActivity()
    val reduceMotion = LocalReduceMotion.current
    var previousCount by remember { mutableIntStateOf(state.messages.size) }
    LaunchedEffect(Unit) { inputFocus.requestFocus() }
    LaunchedEffect(state.messages.size) {
        val changed = previousCount != state.messages.size
        previousCount = state.messages.size
        if (changed && state.messages.isNotEmpty()) {
            list.scrollToMessageBottom(state.messages.lastIndex, reduceMotion)
        }
    }

    Column(modifier.fillMaxSize().background(t.pageBg)) {
        Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
            CommandBarButton(
                Icons.Regular.Compose, tr("清空对话，开始新的会话（记忆保留）"),
                { actions.newChat(); inputFocus.requestFocus() },
                Modifier.testTag(LifiChatTags.NEW_CHAT), contentDescription = tr("新对话"),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().revealsScrollbar(activity)) {
            LazyColumn(
                Modifier.fillMaxSize().testTag(LifiChatTags.LIST), state = list,
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.messages.isEmpty()) {
                    item("welcome") { Welcome(isEnabled, isAvailable, state.canSend, actions) }
                }
                items(state.messages, key = { it.id }, contentType = { it.kind::class }) { message ->
                    LifiMessageRow(message, state.busyProposals, actions)
                }
                val status = state.status
                if (state.isRunning && status != null) {
                    item("status") {
                        Row(
                            Modifier.testTag(LifiChatTags.STATUS).semantics { liveRegion = LiveRegionMode.Polite },
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BusyRing(size = 16.dp)
                            Text(status, style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurfaceVariant)
                        }
                    }
                }
            }
            OverlayVerticalScrollbar(
                rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), activity,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(t.semantic.separatorColor))
        LifiComposer(draft, onDraftChange, state.isRunning, inputFocus, actions)
    }
}

/** 与 Mac 的 scrollTo(last.id, anchor: .bottom) 一致。状态行、续写的文字都不会触发滚动。 */
private suspend fun LazyListState.scrollToMessageBottom(index: Int, reduceMotion: Boolean) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > index }
    fun remaining(): Int? {
        val info = layoutInfo
        val message = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        return message.offset + message.size - info.viewportEndOffset
    }
    if (remaining() == null) {
        // A far-away item has not been measured. Bring it into view, then align its measured bottom.
        val offset = -(layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset) / 2
        if (reduceMotion) scrollToItem(index, offset) else animateScrollToItem(index, offset)
    }
    val delta = remaining()?.toFloat() ?: return
    if (reduceMotion) scrollBy(delta) else animateScrollBy(delta, tween(350, easing = SwiftEaseInOut))
}

private val examples = listOf(
    "明天下午 3 点和产品开评审会",
    "每周 3 次力量训练，每次 40 分钟",
    "这周有什么快到期的任务？",
    "把这周要交付的任务排一下优先级",
)

@Composable
private fun Welcome(enabled: Boolean, available: Boolean, canSend: Boolean, actions: LifiChatActions) {
    val t = LocalPalette.current
    Column(
        Modifier.testTag(LifiChatTags.WELCOME).padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LifiLabel(Icons.Filled.Sparkle, tr("我是 Lifi，你可以这样问我"), DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), t.onSurface)
        examples.forEachIndexed { index, key ->
            val prompt = tr(key)
            StandardButton(prompt, { actions.send(prompt) }, Modifier.testTag(LifiChatTags.example(index)), enabled = canSend, height = 24.dp)
        }
        if (!enabled || !available) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val key = if (available) "还没有启用 Lifi AI。" else "当前构建未包含 Lifi AI。"
                Text(tr(key), style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), color = t.onSurfaceVariant)
                if (available) StandardButton(tr("打开设置"), actions.openSettings, Modifier.testTag(LifiChatTags.SETTINGS), height = 24.dp)
            }
        }
    }
}

internal object LifiChatTags {
    const val LIST = "lifi.list"
    const val WELCOME = "lifi.welcome"
    const val NEW_CHAT = "lifi.newChat"
    const val INPUT = "lifi.input"
    const val SEND = "lifi.send"
    const val STOP = "lifi.stop"
    const val STATUS = "lifi.status"
    const val SETTINGS = "lifi.openSettings"
    fun example(index: Int) = "lifi.example.$index"
    fun approval(call: String, answer: LifiApproval) = "lifi.approval.$call.${answer.name}"
    fun proposal(id: String) = "lifi.proposal.$id"
    fun addAll(id: String) = "lifi.tasks.addAll.$id"
}
