package com.deadliner.windows.ui.lifi

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.ControlCornerRadius
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.WinControlColors
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.ArrowCircleUp
import io.github.composefluent.icons.filled.Stop

@Composable
internal fun LifiComposer(
    draft: String,
    onDraftChange: (String) -> Unit,
    running: Boolean,
    focusRequester: FocusRequester,
    actions: LifiChatActions,
) {
    val t = LocalPalette.current
    var editing by remember { mutableStateOf(TextFieldValue(draft, TextRange(draft.length))) }
    // IME 组字、光标与选区只属于这个输入框；store 只保留关窗后要恢复的原文。
    val field = if (editing.text == draft) editing else TextFieldValue(draft, TextRange(draft.length))
    fun submit() {
        // A56 b：回复进行中按 Enter 什么都不做，保留输入（Enter 仍被消费，不插入换行）。
        if (running) return
        val text = field.text.trimSwift()
        editing = TextFieldValue()
        onDraftChange("")
        if (text.isNotEmpty()) actions.send(text)
    }
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        DeadlinerTextField(
            field, { updated ->
                editing = updated
                if (updated.text != draft) onDraftChange(updated.text)
            },
            Modifier.weight(1f).background(t.fieldBg, RoundedCornerShape(10.dp)).padding(10.dp).testTag(LifiChatTags.INPUT),
            placeholder = tr("和 Deadliner 聊聊你接下来想做什么"), singleLine = false, maxLines = 5,
            look = TextFieldLook.PLAIN, textStyle = DeadlinerType.body.withLineHeight(16.dp),
            focusRequester = focusRequester,
            onPreviewKey = { event ->
                if (isLifiSubmit(event, field)) { submit(); true } else false
            },
        )
        if (running) {
            val shape = RoundedCornerShape(ControlCornerRadius)
            CommandBarButton(
                Icons.Filled.Stop, tr("停止这次回答"), actions.stop,
                Modifier.testTag(LifiChatTags.STOP).background(t.fieldBg, shape).border(1.dp, WinControlColors.stroke(t.isDark), shape),
                height = 24.dp, minWidth = 38.dp, contentDescription = tr("停止"),
            )
        } else {
            val canSend = field.text.trimSwiftSpaces().isNotEmpty()
            CommandBarButton(
                Icons.Filled.ArrowCircleUp, tr("发送（⌘↩）"), ::submit, Modifier.testTag(LifiChatTags.SEND),
                enabled = canSend, height = 28.dp, minWidth = 28.dp,
                iconTint = if (canSend) t.primary else t.onSurfaceVariant, contentDescription = tr("发送"),
            )
        }
    }
}

internal fun isLifiSubmit(event: KeyEvent, field: TextFieldValue): Boolean =
    event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
        !event.isShiftPressed && !event.isAltPressed && !event.isMetaPressed && field.composition == null
