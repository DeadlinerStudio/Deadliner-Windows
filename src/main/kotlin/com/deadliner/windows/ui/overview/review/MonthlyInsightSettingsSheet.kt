package com.deadliner.windows.ui.overview.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.ai.ProbeTransport
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.DeadlinerCheckBox
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DeadlinerTextSelection
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.lifi.AiConnectionFeedback
import com.deadliner.windows.ui.lifi.ProviderChangeDialog

/**
 * 月度洞察配置（Mac `MonthlyInsightSettingsView`，OverviewReviewWorkspace.swift:41-103；overview-cards §6）：宽 480 的 `DeadlinerSheet`，
 * 表单照 Mac 未分组的两栏（标签右对齐、复选框在控件列，gaps §1.11），密码框用 `PasswordVisualTransformation`、没有「显示密码」（§3.4 N8）。
 * 读写与连接测试在 [MonthlyInsightSettings]。保存成功后先调 [onSaved] 再调 [onDismiss]；[transport] 传 `model.aiPorts.probe`（测试里默认不连网络）。
 * 调用处离开组合即关闭；关闭后才回来的测试结果直接丢弃。
 *
 * 键盘（A16 a）：打开时焦点在「服务地址」；Enter、Ctrl+Enter 保存，Esc 取消。
 */
@Composable
fun MonthlyInsightSettingsSheet(
    settings: SettingsStore,
    credentials: CredentialStore,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
    transport: ProbeTransport,
) {
    val t = LocalPalette.current
    // 整个表单放在一个状态里：Form.toString 不含密钥，界面状态被打印出来也不会泄漏。
    val openedRevision = remember(settings) { AiServiceSettings.connectionRevision(settings).value }
    var keyEdited by remember { mutableStateOf(false) }
    var form by remember { mutableStateOf(MonthlyInsightSettings.load(settings, credentials)) }
    var error by remember { mutableStateOf<String?>(null) }
    val feedback = remember(settings) { AiConnectionFeedback() }
    val scope = rememberCoroutineScope()
    val addressFocus = remember { FocusRequester() }

    fun edit(next: MonthlyInsightSettings.Form) {
        feedback.invalidate()
        error = null
        if (form.key != next.key) keyEdited = true
        form = if (AiServiceSettings.sameAddress(form.url, next.url)) next else next.copy(key = "")
    }

    var confirming by remember { mutableStateOf<Long?>(null) }
    fun commit(expected: Long) {
        feedback.invalidate()
        error = try { MonthlyInsightSettings.save(form, settings, credentials, expectedRevision = expected) }
        catch (_: Exception) { tr("操作失败") }
        if (error != null) return
        onSaved()
        onDismiss()
    }

    fun save() {
        if (form.enabled && AiServiceSettings.needsConfirmation(settings, form.url, form.model, form.key, keyEdited)) confirming = openedRevision
        else commit(openedRevision)
    }

    fun probe() {
        error = null
        feedback.test(scope, form.url, form.model, form.key, transport)
    }

    DeadlinerSheet(
        title = tr("月度洞察配置"),
        onDismissRequest = onDismiss,
        width = 480.dp,
        onPrimary = ::save,
        initialFocus = addressFocus,
        footer = {
            StandardButton(tr("取消"), onDismiss, minWidth = DialogButtonMinWidth)
            Spacer(Modifier.weight(1f))
            StandardButton(
                if (feedback.probing) tr("测试中…") else tr("测试连接"),
                ::probe,
                enabled = MonthlyInsightSettings.canProbe(form, feedback.probing),
                minWidth = DialogButtonMinWidth,
            )
            AccentButton(tr("保存"), ::save, minWidth = DialogButtonMinWidth)
        },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            LabelColumns {
                Spacer(Modifier)
                DeadlinerCheckBox(form.enabled, { edit(form.copy(enabled = it)) }, tr("启用月度洞察"))

                FieldLabel(tr("服务地址（含 /v1）"))
                Field(tr("服务地址（含 /v1）"), form.url, { edit(form.copy(url = it)) }, focusRequester = addressFocus)

                FieldLabel(tr("模型"))
                Field(tr("模型"), form.model, { edit(form.copy(model = it)) })

                FieldLabel(tr("API Key"))
                Field(tr("API Key"), form.key, { edit(form.copy(key = it)) }, secure = true)
            }
            Text(
                tr("使用兼容 Chat Completions 的服务。启用后会向该服务发送月度指标和最多 50 个已完成任务标题，生成结果按月保存在本机；密钥保存在钥匙串。"),
                style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
                color = t.onSurfaceVariant,
            )
            error?.let { message ->
                Text(message, style = DeadlinerType.body, color = t.system.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            feedback.message?.let { message ->
                DeadlinerTextSelection {
                    SelectionContainer {
                        Text(
                            message,
                            style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
                            color = if (MonthlyInsightSettings.isProbeSuccess(message)) t.system.green else t.system.red,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
        }
    }
    confirming?.let { expected ->
        ProviderChangeDialog(form.url, monthly = true, onDismiss = { confirming = null }) { commit(expected) }
    }
}

/** 标签列里的文字。它已经是输入框的无障碍名称，不重复朗读。 */
@Composable
private fun FieldLabel(text: String) {
    Text(text, style = DeadlinerType.body, color = LocalPalette.current.onSurface, maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics { })
}

/** [secure]：显示为圆点，不能复制、剪切（可以粘贴），朗读时按密码处理；与设置里的 `FormSecureFieldRow` 相同。 */
@Composable
private fun Field(label: String, value: String, onValueChange: (String) -> Unit, focusRequester: FocusRequester? = null, secure: Boolean = false) {
    val modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
    if (secure) {
        DeadlinerTextField(
            value, onValueChange, modifier,
            onPreviewKey = ::isCopyOrCut,
            visualTransformation = PasswordVisualTransformation('●'),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        )
    } else {
        DeadlinerTextField(value, onValueChange, modifier, focusRequester = focusRequester)
    }
}

/** Ctrl+C、Ctrl+X、Ctrl+Insert、Shift+Delete（Mac 开发时 Cmd 也算）。 */
private fun isCopyOrCut(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    return when (event.key) {
        Key.C, Key.X, Key.Insert -> event.isCtrlPressed || event.isMetaPressed
        Key.Delete -> event.isShiftPressed
        else -> false
    }
}

/**
 * 两栏表单（Mac 未分组的 `Form`，columns 样式）：子项按「标签、控件」成对给。标签列宽取最宽的标签、右对齐，控件占剩下的宽度；
 * 列间距 8，行间距 10，同一行垂直居中。
 */
@Composable
private fun LabelColumns(content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val columnGap = 8.dp.roundToPx()
        val rowGap = 10.dp.roundToPx()
        val rows = measurables.chunked(2)
        val labels = rows.map { it[0].measure(Constraints(maxWidth = constraints.maxWidth / 2)) }
        val labelWidth = labels.maxOf { it.width }
        val controls = rows.map { it[1].measure(Constraints(maxWidth = (constraints.maxWidth - labelWidth - columnGap).coerceAtLeast(0))) }
        val heights = rows.indices.map { maxOf(labels[it].height, controls[it].height) }
        layout(constraints.maxWidth, heights.sum() + rowGap * (rows.size - 1)) {
            var y = 0
            for (i in rows.indices) {
                labels[i].placeRelative(labelWidth - labels[i].width, y + (heights[i] - labels[i].height) / 2)
                controls[i].placeRelative(labelWidth + columnGap, y + (heights[i] - controls[i].height) / 2)
                y += heights[i] + rowGap
            }
        }
    }
}
