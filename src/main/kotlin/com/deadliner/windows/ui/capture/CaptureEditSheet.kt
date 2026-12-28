package com.deadliner.windows.ui.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DestructiveButton
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.TextFieldLook
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 灵感详情的测试标签。 */
object CaptureEditTags {
    const val TEXT = "capture.edit.text"
    const val SAVE = "capture.edit.save"
    const val DELETE = "capture.edit.delete"
}

/**
 * 查看与编辑一条灵感（Mac `CaptureEditSheet`，`Features/Capture/CaptureView.swift:293-329`）：
 * 宽 476（输入区最小宽 420 + 内边距 8×2 + 20×2），输入区 body、最小高 200、onSurface 5% 底、圆角 8、内边距 8。
 * 底栏：删除（红字，左）… 取消、保存（默认按钮，去空白后为空时禁用）。没改也照样写库（勘误 E25，照 Mac）。
 *
 * 按键（A16 a）：输入区是多行，Enter 换行、Ctrl+Enter 保存；Esc 取消。打开时焦点在输入区、光标在末尾。
 *
 * @param onSave 写库（suspend）；写完由调用方关闭。进行中保存按钮禁用。
 * @param onDelete 关闭并在关闭后弹删除确认（调用方负责）。
 */
@Composable
fun CaptureEditSheet(
    idea: CaptureStore.Idea,
    onSave: suspend (String) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    onExited: (() -> Unit)? = null,
) {
    val t = LocalPalette.current
    val scope = rememberCoroutineScope()
    var text by remember(idea.id) { mutableStateOf(TextFieldValue(idea.text, TextRange(idea.text.length))) }
    var saving by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val canSave = !saving && text.text.trimSwift().isNotEmpty()

    fun save() {
        if (saving || !canSave) return
        saving = true
        val value = text.text
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(NonCancellable) { onSave(value) }
            } finally {
                saving = false
            }
        }
    }

    DeadlinerSheet(
        title = tr("灵感详情"),
        onDismissRequest = { if (!saving) onCancel() },
        width = 476.dp,
        primaryEnabled = canSave,
        onPrimary = ::save,
        initialFocus = focus,
        onExited = onExited,
        footer = {
            DestructiveButton(tr("删除"), onDelete, Modifier.testTag(CaptureEditTags.DELETE), enabled = !saving)
            Spacer(Modifier.weight(1f))
            StandardButton(tr("取消"), onCancel, enabled = !saving)
            AccentButton(tr("保存"), ::save, Modifier.testTag(CaptureEditTags.SAVE), enabled = canSave)
        },
    ) {
        Box(
            Modifier
                .padding(20.dp)
                .fillMaxWidth()
                // Mac `Color.primary.opacity(0.05)`（CaptureView.swift:317）；macOS 上 Color.primary 即 labelColor（实测 #000000D8 /
                // #FFFFFFD8，= onSurface），乘上去是 0.85 × 0.05。
                .background(t.onSurface.opacity(0.05f), RoundedCornerShape(8.dp))
                .padding(8.dp),
        ) {
            // 保存期间输入框不禁用（禁用会让它失去焦点，写入失败、关掉提示后也不会回来），只丢弃这段时间的编辑；
            // Mac 的 TextEditor 保存时同样不禁用、一直有焦点（CaptureView.swift:310-325）。同灵感输入框（CaptureContent.Composer）。
            DeadlinerTextField(
                value = text,
                onValueChange = { if (!saving) text = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp).testTag(CaptureEditTags.TEXT),
                singleLine = false,
                look = TextFieldLook.PLAIN,
                focusRequester = focus,
                onSubmit = ::save,
            )
        }
    }
}
