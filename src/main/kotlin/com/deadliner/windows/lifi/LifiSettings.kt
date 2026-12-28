package com.deadliner.windows.lifi

import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.platform.CredentialStore
import java.time.ZoneId

object LifiSettings {
    const val ENABLED_KEY = "lifi.enabled"
    const val AUTO_APPROVE_READ_KEY = "lifi.autoApproveRead"
    const val SILENT_ADD_KEY = "lifi.silentAdd"
    const val HIDE_THINKING_KEY = "lifi.hideThinking"
    const val CUSTOM_PROMPT_KEY = "lifi.customPrompt"

    fun isEnabled(settings: SettingsStore): Boolean = LifiAvailability.isAvailable && settings.boolean(ENABLED_KEY, false)

    fun configuration(settings: SettingsStore, credentials: CredentialStore, zone: ZoneId = ZoneId.systemDefault()): AIConfig? {
        if (!isEnabled(settings)) return null
        val url = settings.string(AiServiceSettings.URL_KEY).orEmpty()
        if (!AiServiceSettings.isHttpsUrl(url)) return null
        val model = settings.string(AiServiceSettings.MODEL_KEY).orEmpty().trimSwiftSpaces()
        if (model.isEmpty()) return null
        val key = credentials.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url))
        if (key.isNullOrEmpty()) return null
        // Core only exposes these five tools on mobile platforms.
        return AIConfig(key, url, model, "ios", zone.id, AiServiceSettings.temperature(model), false, "zh-CN")
    }

    fun extractionInput(settings: SettingsStore, text: String): String {
        val prompt = settings.string(CUSTOM_PROMPT_KEY).orEmpty().trimSwift()
        return if (prompt.isEmpty()) text else "$prompt\n\n$text"
    }
}
