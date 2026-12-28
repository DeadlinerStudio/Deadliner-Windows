package com.deadliner.windows.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.ai.ProbeTransport
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.stores.LifiMemoryStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.lifi.AiConnectionFeedback
import com.deadliner.windows.ui.lifi.ProviderChangeDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LifiSettingsSection(model: AppModel) {
    var memoryOpen by remember { mutableStateOf(false) }
    LifiSettingsSection(model.settings, model.credentials, model.aiPorts.probe, onManageMemory = { memoryOpen = true })
    if (memoryOpen) {
        val store = remember(model) { LifiMemoryStore(model.container) }
        LifiMemorySheet(store, onDismiss = { memoryOpen = false })
    }
}

@Composable
internal fun LifiSettingsSection(
    settings: SettingsStore,
    credentials: CredentialStore,
    transport: ProbeTransport,
    onManageMemory: (() -> Unit)?,
    available: Boolean = LifiAvailability.isAvailable,
) {
    val t = LocalPalette.current
    if (!available) {
        FormGroup {
            FormRow { Text(tr("当前构建未包含 Lifi AI（公开构建）。"), style = DeadlinerType.body, color = t.onSurfaceVariant) }
        }
        return
    }

    // 即时开关跟随另一扇设置窗口。连接和提示词在这一分类打开时读取，保留自己尚未提交的编辑。
    val revision by settings.revision.collectAsState()
    val enabled = remember(settings, revision) { settings.boolean(LifiSettings.ENABLED_KEY, false) }
    val preferences = remember(settings, revision) { interactionOptions.map { settings.boolean(it.key, false) } }
    val savedPrompt = remember(settings, revision) { settings.string(LifiSettings.CUSTOM_PROMPT_KEY).orEmpty().trimSwift() }
    FormGroup(footer = tr("启用后可以在 Lifi 对话窗口（⌘L）中让 AI 安排任务、建立习惯、回答关于任务的问题，并在快速添加中使用 AI 识别。只会连接下面填写的服务。")) {
        FormToggleRow(tr("启用 Lifi AI"), enabled,
            { settings.putBoolean(LifiSettings.ENABLED_KEY, it) })
    }

    LifiConnectionGroup(settings, credentials, transport)

    FormGroup(header = tr("交互偏好")) {
        for ((index, option) in interactionOptions.withIndex()) {
            if (index > 0) FormDivider()
            FormToggleRow(tr(option.label), preferences[index], { settings.putBoolean(option.key, it) })
            FormDivider()
            FormCaptionRow(tr(option.description))
        }
    }

    var prompt by remember(settings) { mutableStateOf(settings.string(LifiSettings.CUSTOM_PROMPT_KEY).orEmpty()) }
    var promptSaved by remember { mutableStateOf(false) }
    var promptError by remember { mutableStateOf(false) }
    val promptLabel = tr("自定义提示词")
    FormGroup(header = promptLabel, footer = tr("与安卓相同：从一段文字中识别任务（快速添加的「AI 识别」）时，这段话会附在原文之前，例如「默认截止时间为当天 23:59」「课程名放在标题开头」。留空则不附加。")) {
        LifiFormEditor(promptLabel, prompt, {
            prompt = SwiftText.graphemePrefix(it, 2000)
            promptSaved = false
            promptError = false
        }, height = 80.dp)
        FormDivider()
        FormRow(minHeight = 44.dp) {
            if (promptSaved || promptError) {
                Text(tr(if (promptSaved) "提示词已保存" else "操作失败"), style = DeadlinerType.caption,
                    color = if (promptSaved) t.system.green else t.system.red)
            }
            Spacer(Modifier.weight(1f))
            StandardButton(tr("保存提示词"), {
                try {
                    settings.putString(LifiSettings.CUSTOM_PROMPT_KEY, prompt.trimSwift())
                    promptSaved = true
                    promptError = false
                } catch (_: java.io.IOException) {
                    promptError = true
                }
            }, enabled = prompt.trimSwift() != savedPrompt, height = 24.dp)
        }
    }
    if (onManageMemory != null) {
        FormGroup(footer = tr("用户画像与碎片记忆，供 Lifi 了解你的偏好；随同步在设备之间保持一致。")) {
            FormRow(minHeight = 44.dp) { StandardButton(tr("记忆管理…"), onManageMemory, height = 24.dp) }
        }
    }
}

private data class LifiInteractionOption(val key: String, val label: String, val description: String)

private val interactionOptions = listOf(
    LifiInteractionOption(LifiSettings.AUTO_APPROVE_READ_KEY, "自动确认读取任务列表", "Lifi 需要读取任务或习惯时不再询问。"),
    LifiInteractionOption(LifiSettings.SILENT_ADD_KEY, "静默添加任务", "AI 提出的任务和习惯直接添加（可以在对话中撤回），不再逐条确认。"),
    LifiInteractionOption(LifiSettings.HIDE_THINKING_KEY, "隐藏思考过程", "不显示「正在思考」「等待工具结果」等过程信息。"),
)

@Composable
private fun LifiConnectionGroup(settings: SettingsStore, credentials: CredentialStore, transport: ProbeTransport) {
    val scope = rememberCoroutineScope()
    var openedRevision by remember(settings) { mutableStateOf(AiServiceSettings.connectionRevision(settings).value) }
    val initialAddress = remember(settings) { settings.string(AiServiceSettings.URL_KEY).orEmpty() }
    var address by remember { mutableStateOf(initialAddress) }
    var modelId by remember { mutableStateOf(settings.string(AiServiceSettings.MODEL_KEY).orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var secretEdited by remember { mutableStateOf(false) }
    val feedback = remember(settings) { AiConnectionFeedback() }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(credentials, initialAddress) {
        if (initialAddress.isNotEmpty()) {
            val value = withContext(Dispatchers.IO) { credentials.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(initialAddress)) }
            if (!secretEdited && AiServiceSettings.sameAddress(address, initialAddress)) {
                feedback.invalidate()
                secret = value.orEmpty()
            }
        }
    }
    var confirming by remember { mutableStateOf<Long?>(null) }
    fun commit(expected: Long) {
        if (saving) return
        val url = address
        val model = modelId
        val key = secret
        // 表单不变时，保存后仍允许展示同一配置稍后返回的测试结果。
        val version = feedback.revision
        saving = true
        scope.launch {
            try {
                val error = withContext(Dispatchers.IO) { AiServiceSettings.saveConnection(url, model, key, settings, credentials, expectedRevision = expected) }
                if (error == null) openedRevision = AiServiceSettings.connectionRevision(settings).value
                val validation = error == tr("请填写 HTTPS 服务地址、模型和 API Key")
                if (feedback.publish(version, error ?: tr("已保存"), validation) && error == null) {
                    address = AiServiceSettings.normalizeAddress(url)
                    secretEdited = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                feedback.publish(version, tr("操作失败"))
            } finally {
                saving = false
            }
        }
    }
    fun save() {
        if (AiServiceSettings.needsConfirmation(settings, address, modelId, secret, secretEdited)) confirming = openedRevision
        else commit(openedRevision)
    }
    confirming?.let { expected ->
        ProviderChangeDialog(address, monthly = false, onDismiss = { confirming = null }) { commit(expected) }
    }
    fun probe() {
        feedback.test(scope, address, modelId, secret, transport)
    }
    FormGroup(header = tr("API 配置（BYOK）"), footer = tr("使用兼容 Chat Completions 的服务；与「概览 → 月度洞察」共用这份配置。密钥保存在钥匙串。")) {
        FormTextFieldRow(tr("服务地址（含 /v1）"), address, { next ->
            feedback.invalidate()
            if (!AiServiceSettings.sameAddress(address, next)) {
                secretEdited = true
                secret = ""
            }
            address = next
        }, placeholder = "https://api.deepseek.com/v1")
        FormDivider()
        FormTextFieldRow(tr("模型 ID"), modelId, { feedback.invalidate(); modelId = it }, placeholder = "deepseek-chat")
        FormDivider()
        FormSecureFieldRow(tr("API Key"), secret, { feedback.invalidate(); secretEdited = true; secret = it })
        FormDivider()
        LifiConnectionActions(feedback.message, feedback.probing, !feedback.probing && address.isNotEmpty() && modelId.isNotEmpty() && secret.isNotEmpty(),
            onProbe = ::probe, onSave = ::save, saving = saving)
    }
}

@Composable
internal fun LifiConnectionActions(message: String?, probing: Boolean, canProbe: Boolean, onProbe: () -> Unit, onSave: () -> Unit, saving: Boolean = false) {
    val t = LocalPalette.current
    FormRow(minHeight = 44.dp) {
        if (message == null) Spacer(Modifier.weight(1f))
        else SelectionContainer(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(message, style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
                color = if (MonthlyInsightSettings.isProbeSuccess(message) || message == tr("已保存")) t.system.green else t.system.red,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        StandardButton(tr(if (probing) "测试中…" else "测试连接"), onProbe, enabled = canProbe, height = 24.dp)
        StandardButton(tr("保存"), onSave, enabled = !saving, height = 24.dp)
    }
}

/** 提示词、用户画像和碎片编辑器沿用 Mac 分组内的无边框多行输入。 */
@Composable
internal fun LifiFormEditor(label: String, value: String, onChange: (String) -> Unit, height: Dp, enabled: Boolean = true) {
    FormRow(Modifier.padding(vertical = 10.dp)) {
        DeadlinerTextField(value, onChange,
            modifier = Modifier.fillMaxWidth().height(height).background(FormColors.of(LocalPalette.current.isDark).background)
                .padding(5.dp).semantics { contentDescription = label },
            singleLine = false, enabled = enabled, look = TextFieldLook.PLAIN)
    }
}

