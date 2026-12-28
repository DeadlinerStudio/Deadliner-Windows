package com.deadliner.windows.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette

// 设置里的文本行（Mac 分组表单的 `TextField(label, text:, prompt:)` / `SecureField`：标签在左，输入框无边框、右对齐）。
// 「同步」的地址、用户名、应用密码，以及 06 的 Lifi 服务设置共用。Enter 不提交（设置里没有默认按钮）。

/** 一行文本输入。标签也是输入框的无障碍名称；[placeholder] 同样右对齐。 */
@Composable
fun FormTextFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
) = FormFieldRow(label, value, onValueChange, modifier, placeholder, enabled)

/** 一行密码输入：显示为圆点，不能复制、剪切（菜单和快捷键都不行；粘贴可以），朗读时按密码处理。已保存的密码从不回填。 */
@Composable
fun FormSecureFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
) = FormFieldRow(
    label, value, onValueChange, modifier, placeholder, enabled,
    visualTransformation = PasswordVisualTransformation('●'),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
    onPreviewKey = ::isCopyOrCut,
)

@Composable
private fun FormFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    placeholder: String?,
    enabled: Boolean,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onPreviewKey: ((KeyEvent) -> Boolean)? = null,
) {
    val t = LocalPalette.current
    FormRow {
        // 标签已是输入框的无障碍名称，不重复朗读。
        Text(label, style = DeadlinerType.body, color = t.onSurface, maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics { })
        DeadlinerTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier.weight(1f).semantics { contentDescription = label },
            placeholder = placeholder,
            enabled = enabled,
            look = TextFieldLook.PLAIN,
            textStyle = DeadlinerType.body.copy(textAlign = TextAlign.End),
            onPreviewKey = onPreviewKey,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
        )
    }
}

/** Ctrl+C、Ctrl+X、Ctrl+Insert、Shift+Delete（Mac 开发时 Cmd 也算）：密码框里吞掉。 */
internal fun isCopyOrCut(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val command = event.isCtrlPressed || event.isMetaPressed
    return when (event.key) {
        Key.C, Key.X, Key.Insert -> command
        Key.Delete -> event.isShiftPressed
        else -> false
    }
}
