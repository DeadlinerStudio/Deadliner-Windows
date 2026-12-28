package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.ai.*
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SettingsWindowBody
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.lifi.ProviderChangeDialog
import com.deadliner.windows.ui.overview.review.MonthlyInsightSettingsSheet
import kotlinx.coroutines.CompletableDeferred
import java.net.URI
import java.nio.file.Files
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class LifiSettingsSectionTest {
    private val core = TestCore.open()
    private val file = core.databasePath.resolveSibling(SettingsStore.FILE_NAME)
    private val settings = SettingsStore(file)
    private val secrets = InMemoryCredentialStore()
    private val previous = Strings.language

    @BeforeTest fun prepare() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun finish() { core.close(); Strings.language = previous }

    @Test
    fun serviceCredentialsAreSharedWhileActivationIsIndependent() {
        val secret = "local-test-key"
        val refused = object : CredentialStore by secrets {
            override fun write(service: String, account: String, secret: String) = false
        }
        fun save(url: String, model: String = "chat", key: String = secret, store: CredentialStore = secrets) =
            AiServiceSettings.saveConnection(url, model, key, settings, store)

        listOf("http://server.test", "HTTPS://server.test", "https://u:p@h.test", "https://u:p@my_host.test").forEach { assertNotNull(save(it)) }
        assertNotNull(save("https://server.test", "   "))
        assertNotNull(save("https://server.test", key = ""))
        assertNotNull(save("https://server.test", store = refused))
        assertNull(settings.string(AiServiceSettings.URL_KEY))
        assertNull(save(" https://old.test/v1/ ", " model "))
        assertFalse(settings.contains(AiServiceSettings.INSIGHT_ENABLED_KEY))
        assertFalse(settings.contains(LifiSettings.ENABLED_KEY))
        settings.putBoolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true)
        assertNull(save(" https://new.test/v1/ ", " next ", "second-test-key"))
        val monthly = MonthlyInsightSettings.load(settings, secrets)
        // An enabled insight subscription must not silently follow a changed chat provider.
        assertFalse(monthly.enabled)
        assertFalse(settings.contains(LifiSettings.ENABLED_KEY))
        assertEquals("https://new.test/v1", monthly.url)
        assertEquals("next", monthly.model)
        assertTrue(monthly.key == "second-test-key")
        assertTrue(secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account("https://old.test/v1")) == secret)
        assertFalse(Files.readString(file).contains(secret))
        assertFalse(Files.readString(file).contains("second-test-key"))
    }

    @Test fun chatProviderSwitchRequiresConfirmation() = checkConfirmation(monthly = false)

    @Test fun monthlyProviderSwitchRequiresConfirmation() = checkConfirmation(monthly = true)

    @Test fun changingApiAccountAtTheSameAddressRequiresConfirmation() = checkConfirmation(monthly = false, changeKey = true)

    private fun checkConfirmation(monthly: Boolean, changeKey: Boolean = false) = runDesktopComposeUiTest(700, 1080) {
        val original = "https://old.example.test/v1"
        val changed = if (changeKey) original else "https://new.example.test/v1"
        assertNull(AiServiceSettings.saveConnection(original, "model", "test-key-old", settings, secrets, monthlyEnabled = true))
        settings.putBoolean(LifiSettings.SILENT_ADD_KEY, true)
        val host = SheetHostState()
        val transport = AiPorts.refusing().probe
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(host) {
                    if (monthly) MonthlyInsightSettingsSheet(settings, secrets, {}, {}, transport)
                    else GroupedForm { LifiSettingsSection(settings, secrets, transport, onManageMemory = null) }
                }
            }
        }
        waitUntil(timeoutMillis = 4_000) { runCatching { onNodeWithText("测试连接").assertIsEnabled() }.isSuccess }
        if (!changeKey) onNodeWithContentDescription("服务地址（含 /v1）").performTextReplacement(changed)
        onNodeWithContentDescription("API Key").performTextReplacement("test-key-new")
        onNodeWithText("保存").performClick()
        onNodeWithText("保存新的 AI 配置？").assertExists()
        onNodeWithText("用户画像和碎片记忆", substring = true).assertExists()
        onNodeWithText(if (monthly) "月度洞察将使用新服务。" else "月度洞察将关闭，可在概览中重新启用。", substring = true).assertExists()
        onNode(hasText("取消") and hasAnySibling(hasText("保存并开始新对话"))).performClick()
        onNodeWithText("保存新的 AI 配置？").assertDoesNotExist()
        assertTrue(settings.boolean(LifiSettings.SILENT_ADD_KEY, false))
        assertEquals(original, settings.string(AiServiceSettings.URL_KEY))
        assertEquals(if (changeKey) "test-key-old" else null, secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(changed)))
        onNodeWithText("保存").performClick()
        onNodeWithText("保存并开始新对话").performClick()
        waitUntil(timeoutMillis = 4_000) { !settings.boolean(LifiSettings.SILENT_ADD_KEY, true) }
        assertEquals(changed, settings.string(AiServiceSettings.URL_KEY))
        assertFalse(settings.boolean(LifiSettings.SILENT_ADD_KEY, true))
        assertEquals(monthly, settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, !monthly))
        assertTrue(secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(changed)) == "test-key-new")
    }

    @Test fun changingLifiAddressClearsPreviouslyLoadedAndEditedKeys() = checkChangedAddress(monthly = false)

    @Test fun changingMonthlyInsightsAddressClearsPreviouslyLoadedAndEditedKeys() = checkChangedAddress(monthly = true)

    private fun checkChangedAddress(monthly: Boolean) = runDesktopComposeUiTest(700, 1080) {
        val original = "https://old.example.test/v1"
        val changed = "https://new.example.test/v1"
        val key = "test-key-old"
        assertNull(AiServiceSettings.saveConnection(original, "model", key, settings, secrets, monthlyEnabled = true))
        val requests = mutableListOf<URI>()
        val transport = ProbeTransport { uri, _, _, _ -> requests.add(uri); ProbeResponse(200, byteArrayOf()) }
        val host = SheetHostState()
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                if (monthly) ModalLayer(host) {
                    MonthlyInsightSettingsSheet(settings, secrets, {}, {}, transport)
                } else GroupedForm {
                    LifiSettingsSection(settings, secrets, transport, onManageMemory = null)
                }
            }
        }
        val test = onNodeWithText("测试连接")
        waitUntil(timeoutMillis = 4_000) { runCatching { test.assertIsEnabled() }.isSuccess }
        val url = onNodeWithContentDescription("服务地址（含 /v1）")
        url.performTextReplacement(" $original/ ")
        test.assertIsEnabled()
        url.performTextReplacement(changed)
        test.assertIsNotEnabled()
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("请填写 HTTPS 服务地址、模型和 API Key").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(original, settings.string(AiServiceSettings.URL_KEY))
        assertNull(secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(changed)))
        assertTrue(secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(original)) == key)
        onNodeWithContentDescription("API Key").performTextReplacement("test-key-new")
        test.assertIsEnabled()
        url.performTextReplacement("https://third.example.test/v1")
        test.assertIsNotEnabled()
        assertTrue(requests.isEmpty())
    }

    @Test
    fun probesUnsavedFieldsAndLaterResultReplacesSaveMessage() = runDesktopComposeUiTest(660, 1080) {
        val endpoint = CompletableDeferred<URI>()
        val response = CompletableDeferred<ProbeResponse>()
        val transport = ProbeTransport { uri, _, _, _ -> endpoint.complete(uri); response.await() }
        setContent { DeadlinerTheme(AppearancePrefs()) { ModalLayer(remember { SheetHostState() }) {
            GroupedForm { LifiSettingsSection(settings, secrets, transport, onManageMemory = null) }
        } } }
        onNodeWithText("测试连接").assertIsNotEnabled()
        onNodeWithText("记忆管理…").assertDoesNotExist()
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText("请填写 HTTPS 服务地址、模型和 API Key").fetchSemanticsNodes().isNotEmpty() }

        onNodeWithContentDescription("服务地址（含 /v1）").performTextReplacement(" https://ai.example.test/v1/ ")
        onNodeWithContentDescription("模型 ID").performTextReplacement(" example-model ")
        onNodeWithContentDescription("API Key").performTextReplacement("local-test-key")
        onNodeWithText("请填写 HTTPS 服务地址、模型和 API Key").assertExists()
        onNodeWithText("测试连接").performClick()
        onNodeWithText("测试中…").assertIsNotEnabled()
        assertTrue(endpoint.isCompleted)
        onNodeWithText("保存").performClick()
        onNodeWithText("保存并开始新对话").performClick()
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("服务地址（含 /v1）").assertTextEquals("https://ai.example.test/v1")
        onNodeWithContentDescription("模型 ID").assertTextEquals(" example-model ")
        response.complete(ProbeResponse(200, byteArrayOf()))
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("连接正常（HTTP %lld）", 200)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("https://ai.example.test/v1/chat/completions", endpoint.await().toString())

        settings.edit {
            putString(AiServiceSettings.URL_KEY, "https://other.example.test")
            putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true)
        }
        waitForIdle()
        onNodeWithContentDescription("服务地址（含 /v1）").assertTextEquals("https://ai.example.test/v1")
        onNodeWithContentDescription("自动确认读取任务列表").assertIsOn()
        onNodeWithContentDescription("静默添加任务").performClick()
        assertTrue(settings.boolean(LifiSettings.SILENT_ADD_KEY, false))
    }

    @Test
    fun promptLimitCountsGraphemesAndPublicBuildHasNoControls() = runDesktopComposeUiTest(660, 1080) {
        var available by mutableStateOf(true)
        setContent {
            DeadlinerTheme(AppearancePrefs()) { GroupedForm {
                LifiSettingsSection(settings, secrets, AiPorts.refusing().probe, onManageMemory = {}, available = available)
            } }
        }
        onNodeWithText("保存提示词").assertIsNotEnabled()
        onNodeWithContentDescription("自定义提示词").performTextReplacement("  ")
        onNodeWithText("保存提示词").assertIsNotEnabled()
        val limit = "a".repeat(1999) + "👨‍👩‍👧‍👦"
        onNodeWithContentDescription("自定义提示词").performTextReplacement(limit + "z")
        onNodeWithText("保存提示词").performClick()
        assertEquals(limit, settings.string(LifiSettings.CUSTOM_PROMPT_KEY))
        onNodeWithText("提示词已保存").assertExists()
        onNodeWithContentDescription("自定义提示词").performTextReplacement("新提示")
        onNodeWithText("提示词已保存").assertDoesNotExist()
        onNodeWithText("记忆管理…").assertExists()
        runOnIdle { available = false }
        onNodeWithText("当前构建未包含 Lifi AI（公开构建）。").assertExists()
        onNodeWithText("启用 Lifi AI").assertDoesNotExist()
        onNodeWithText("记忆管理…").assertDoesNotExist()
    }

    @Test
    fun rendersLifiSettingsInBothLanguagesAndColorSchemes() {
        val model = TestAppModels.create(settings, core, credentials = secrets)
        try {
            settings.putString(SettingsCategory.STORAGE_KEY, SettingsCategory.LIFI.storageValue)
            ReferenceShots.renderAll("settings-lifi", 820, 720) { SettingsWindowBody(model) }
            ReferenceShots.renderAll("frame-settings-lifi-provider", 640, 480) {
                ModalLayer(remember { SheetHostState() }) {
                    ProviderChangeDialog("https://new.example.test/v1", false, {}, {})
                }
            }
            settings.edit {
                putString(AiServiceSettings.URL_KEY, "https://ai.example.test/v1")
                putString(AiServiceSettings.MODEL_KEY, "example-model")
                putBoolean(LifiSettings.ENABLED_KEY, true)
                putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, true)
                putBoolean(LifiSettings.SILENT_ADD_KEY, true)
                putBoolean(LifiSettings.HIDE_THINKING_KEY, true)
                putString(LifiSettings.CUSTOM_PROMPT_KEY, "Default deadlines to 23:59.")
            }
            secrets.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account("https://ai.example.test/v1"), "local-test-key")
            ReferenceShots.renderAll("frame-settings-lifi-full", 629, 1060) {
                GroupedForm(Modifier.fillMaxSize()) {
                    FormGroup { SettingsCategoryHeader(SettingsCategory.LIFI) }
                    LifiSettingsSection(settings, secrets, AiPorts.refusing().probe, onManageMemory = {})
                }
            }
            ReferenceShots.renderAll("frame-settings-lifi-states", 629, 310) {
                GroupedForm(Modifier.fillMaxSize()) {
                    listOf(tr("连接正常（HTTP %lld）", 200), tr("已保存"), "HTTP 401：The example service rejected this request because the supplied credential is invalid.").forEach {
                        FormGroup { LifiConnectionActions(it, false, true, {}, {}) }
                    }
                    FormGroup { LifiConnectionActions(null, true, false, {}, {}) }
                }
            }
            ReferenceShots.renderAll("frame-settings-lifi-unavailable", 629, 200) {
                GroupedForm(Modifier.fillMaxSize()) {
                    FormGroup { SettingsCategoryHeader(SettingsCategory.LIFI) }
                    LifiSettingsSection(settings, secrets, AiPorts.refusing().probe, onManageMemory = null, available = false)
                }
            }
        } finally { model.close() }
    }
}

