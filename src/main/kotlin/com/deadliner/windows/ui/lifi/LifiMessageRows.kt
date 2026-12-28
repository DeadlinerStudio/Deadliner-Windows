package com.deadliner.windows.ui.lifi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.deadliner.windows.lifi.LifiChatMessage
import com.deadliner.windows.lifi.LifiChatMessage.Kind
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.LifiMarkdown
import com.deadliner.windows.ui.components.DeadlinerTextSelection
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.Warning
import io.github.composefluent.icons.regular.Info

@Composable
internal fun LifiMessageRow(message: LifiChatMessage, busy: Set<String>, actions: LifiChatActions) {
    val t = LocalPalette.current
    val style = DeadlinerType.body.withLineHeight(16.dp)
    val bubble = RoundedCornerShape(14.dp)
    when (val item = message.kind) {
        is Kind.User -> Box(Modifier.fillMaxWidth().padding(start = 60.dp), contentAlignment = Alignment.TopEnd) {
            DeadlinerTextSelection {
                SelectionContainer(Modifier.background(t.primary.copy(alpha = 0.15f), bubble).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(item.text, style = style, color = t.onSurface)
                }
            }
        }
        is Kind.Assistant -> {
            val accent = LocalControlAccent.current
            val reply = remember(item.text, accent) { lifiReplyText(LifiMarkdown.inlineRuns(item.text), accent) }
            CompositionLocalProvider(LocalUriHandler provides remember { SafeLinkHandler() }) {
                DeadlinerTextSelection {
                    SelectionContainer(Modifier.background(t.cardBase, bubble).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(reply, style = style, color = t.onSurface)
                    }
                }
            }
        }
        is Kind.Notice -> LifiLabel(Icons.Regular.Info, item.text, DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), t.onSurfaceVariant)
        is Kind.Error -> LifiLabel(Icons.Filled.Warning, item.text, DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight), t.error)
        is Kind.Approval -> ApprovalCard(item, actions.resolve)
        is Kind.Tasks -> TaskProposals(message.id, item.items, busy, actions)
        is Kind.Habits -> HabitProposals(message.id, item.items, busy, actions)
    }
}
