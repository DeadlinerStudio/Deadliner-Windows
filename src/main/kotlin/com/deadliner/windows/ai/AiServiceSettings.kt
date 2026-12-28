package com.deadliner.windows.ai

import com.deadliner.domain.ai.AiMonthlyAnalysis
import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.unsafeServiceBase
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.platform.CredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.ProxySelector
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.Duration
import java.time.ZoneId
import java.util.Locale
import java.util.WeakHashMap
import java.util.UUID

/**
 * AI 服务的设置（05 月度洞察与 06 Lifi 共用地址、模型和同一条凭据；Mac `MonthlyInsightStore.swift:83-132`、`LifiSettings.swift:24-44`）。
 * 设置存在 `settings.json`（[SettingsStore]），密钥存在 [CredentialStore]。
 */
object AiServiceSettings {
    // Both settings screens share one store. Use a connection revision separate from unrelated settings.
    // Track it in memory without putting a credential or fingerprint in the file or in observable state.
    private class Revisions {
        val connection = MutableStateFlow(0L)
        val insight = MutableStateFlow(0L)
    }

    private val revisions = WeakHashMap<SettingsStore, Revisions>()
    private fun revision(settings: SettingsStore) = synchronized(revisions) {
        revisions.getOrPut(settings) { Revisions() }
    }

    internal fun connectionRevision(settings: SettingsStore): StateFlow<Long> = revision(settings).connection

    /** 月度洞察的独立开关只影响洞察，不打断 Lifi 对话或快速添加。 */
    internal fun insightRevision(settings: SettingsStore): StateFlow<Long> = revision(settings).insight

    /** 服务地址（含 /v1），05 与 06 共用。 */
    const val URL_KEY = "overview.ai.url"

    /** 模型，05 与 06 共用。 */
    const val MODEL_KEY = "overview.ai.model"

    /** 「启用月度洞察」（缺省 false）；只有 05 用，Lifi 的开关是 `lifi.enabled`。 */
    const val INSIGHT_ENABLED_KEY = "overview.ai.enabled"

    /** 凭据的 service（Mac `com.deadliner.macos.monthly-ai`；Windows 名见汇总 C5）。 */
    const val CREDENTIAL_SERVICE = "com.deadliner.windows.monthly-ai"

    /** 凭据的 account（Mac `"\(username)@\(url)"`，username 固定 "api"）。 */
    fun account(url: String): String = "api@$url"

    /** 保存前规范化地址：去首尾空白和换行，再去首尾的 `/`（OverviewReviewWorkspace.swift:87）。 */
    fun normalizeAddress(raw: String): String = raw.trimSwift().trim('/')

    /** 密钥按规范化后的完整服务地址保存。切换地址时已显示的内容不可用于新服务。 */
    internal fun sameAddress(previous: String, next: String): Boolean =
        normalizeAddress(previous) == normalizeAddress(next)

    /**
     * HTTPS 基地址不能带凭据、查询参数或片段。保存、读回和测试连接使用同一规则。
     * `java.net.URI` 对 `my_host.com` 这类主机名给 null host，退回 authority。
     */
    fun isHttpsUrl(address: String): Boolean {
        if (address.unsafeServiceBase()) return false
        val uri = try {
            URI(address)
        } catch (e: Exception) {
            return false
        }
        if (uri.scheme != "https") return false
        val host = uri.host ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':')?.takeIf { it.isNotEmpty() }
        if (host == null) return false
        return true
    }

    // A provider change and this marker must survive a quit between Save and the first chat.
    // The marker contains no provider information or credential. Clear only the generation we rotated.
    private const val PENDING_CHAT_KEY = "lifi.pendingNewConversation"
    internal fun pendingRotation(settings: SettingsStore): String? = settings.string(PENDING_CHAT_KEY)

    @Synchronized
    internal fun rotationCompleted(settings: SettingsStore, generation: String) {
        if (pendingRotation(settings) == generation) settings.remove(PENDING_CHAT_KEY)
    }

    private fun changesProvider(settings: SettingsStore, address: String, model: String): Boolean {
        val old = settings.string(URL_KEY).orEmpty()
        return !sameAddress(old, address) || settings.string(MODEL_KEY).orEmpty().trimSwiftSpaces() != model
    }

    private fun usableKey(key: String) = key.isNotBlank() && key.none { it.isISOControl() }

    internal fun needsConfirmation(settings: SettingsStore, url: String, model: String, key: String, keyEdited: Boolean): Boolean {
        val address = normalizeAddress(url)
        val modelId = model.trimSwiftSpaces()
        return isHttpsUrl(address) && modelId.isNotEmpty() && usableKey(key) && (keyEdited || changesProvider(settings, address, modelId))
    }

    /**
     * 两个设置入口共用连接和凭据。Lifi 总是校验，只保存连接；只有月度洞察表单会传 [monthlyEnabled]，
     * 关闭洞察只写开关，不改共享连接。其他情况下凭据写成功后才一起提交地址、模型和可选的洞察开关。
     */
    @Synchronized
    fun saveConnection(
        url: String, model: String, key: String, settings: SettingsStore, secrets: CredentialStore,
        monthlyEnabled: Boolean? = null, expectedRevision: Long? = null,
    ): String? {
        // The monthly sheet can be stale. Disabling it must not overwrite the shared chat endpoint or key.
        if (monthlyEnabled == false) {
            val wasEnabled = settings.boolean(INSIGHT_ENABLED_KEY, false)
            settings.putBoolean(INSIGHT_ENABLED_KEY, false)
            if (wasEnabled) revision(settings).insight.update { it + 1 }
            return null
        }
        if (expectedRevision != null && expectedRevision != connectionRevision(settings).value) return tr("lifi.providerChanged")
        val address = normalizeAddress(url)
        val modelId = model.trimSwiftSpaces()
        val previousAddress = settings.string(URL_KEY)
        val toggled = monthlyEnabled != null && settings.boolean(INSIGHT_ENABLED_KEY, false) != monthlyEnabled
        val changed = previousAddress != address || settings.string(MODEL_KEY).orEmpty().trimSwiftSpaces() != modelId
        if (!isHttpsUrl(address) || modelId.isEmpty() || !usableKey(key)) {
            return tr("请填写 HTTPS 服务地址、模型和 API Key")
        }
        val previous = if (previousAddress != address) null else try {
            secrets.read(CREDENTIAL_SERVICE, account(address))
        } catch (_: Exception) { null }
        val replacedActiveKey = previousAddress == address && previous != key
        val switching = changesProvider(settings, address, modelId) || replacedActiveKey
        if (!secrets.write(CREDENTIAL_SERVICE, account(address), key)) return tr("钥匙串保存失败")
        var saved = false
        try {
            settings.edit {
                putString(URL_KEY, address)
                putString(MODEL_KEY, modelId)
                if (monthlyEnabled != null || (switching && settings.contains(INSIGHT_ENABLED_KEY))) {
                    putBoolean(INSIGHT_ENABLED_KEY, monthlyEnabled == true)
                }
                if (switching) {
                    putBoolean(LifiSettings.AUTO_APPROVE_READ_KEY, false)
                    putBoolean(LifiSettings.SILENT_ADD_KEY, false)
                }
                // Rotate on first setup as well. A recovered settings file may be paired with an older database.
                if (switching) putString(PENDING_CHAT_KEY, UUID.randomUUID().toString())
            }
            saved = true
        } catch (failure: Exception) {
            // A failed settings commit must not leave the old conversation using a replaced account.
            if (replacedActiveKey && previous != null) {
                try { secrets.write(CREDENTIAL_SERVICE, account(address), previous) }
                catch (_: Exception) { /* Keep the original persistence error. */ }
            }
            throw failure
        } finally {
            // The credential store may already have changed even if the subsequent file write failed.
            val connectionChanged = replacedActiveKey || (saved && changed)
            if (connectionChanged) revision(settings).connection.update { it + 1 }
            if (connectionChanged || (saved && toggled)) revision(settings).insight.update { it + 1 }
        }
        return null
    }

    private val reasoningModel = Regex("^(o[1-9]|gpt-([5-9]|[1-9][0-9]))")

    /**
     * OpenAI 的推理模型（o1 / o3 / o4、gpt-5 及之后）只接受默认温度 1，发 1；其他模型为 null（Lifi 的默认 0.1）
     * （MonthlyInsightStore.swift:99-104）。模型名先去首尾空格（不去换行）再小写。
     */
    fun temperature(model: String): Double? =
        if (reasoningModel.containsMatchIn(model.trimSwiftSpaces().lowercase(Locale.ROOT))) 1.0 else null
}

/**
 * 让要显示、要写日志的文字里不出现 API Key（m06 gaps G1）。两个来源：密钥含换行、中文时，JDK 和 OkHttp 把整个
 * `Bearer <密钥>` 写进异常文字；有的服务在错误响应里把收到的密钥原样写回来。
 */
object AiKeyRedaction {
    const val MASK = "***"

    /** 把 [text] 里的 [key] 换成 [MASK]：原样、转义后（JSON、URL）的写法，以及密钥里每段连续的可见 ASCII（服务可能把其余字符写成别的）。 */
    fun redact(text: String, key: String): String {
        if (key.isBlank()) return text
        return forms(key).fold(text) { result, form -> result.replace(form, MASK) }
    }

    /** 异常给用户看的说明：`message`；没有，或者里面有密钥（哪怕一部分）时只给类名。 */
    fun describe(error: Throwable, key: String): String {
        val name = error.javaClass.simpleName.ifEmpty { "Exception" }
        return error.message?.takeIf { it.isNotBlank() && redact(it, key) == it } ?: name
    }

    /** 从长到短：先换整个密钥，再换它的片段。 */
    private fun forms(key: String): List<String> {
        val trimmed = key.trim()
        val whole = listOf(key, trimmed).flatMap { form ->
            listOf(form, JsonPrimitive(form).toString().removeSurrounding("\""), form.replace("/", "\\/"), URLEncoder.encode(form, Charsets.UTF_8))
        }
        val pieces = trimmed.split(notVisibleAscii).filter { it.length >= MIN_PIECE }
        return (whole + pieces).distinct().sortedByDescending { it.length }
    }

    private val notVisibleAscii = Regex("[^\\x21-\\x7E]+")

    /** 更短的片段（如 `sk-`）说明不了什么，换掉反而让错误文字读不通。 */
    private const val MIN_PIECE = 4
}

/**
 * 包在月度洞察的生成器外面：失败时抛出的异常（文字、cause、suppressed）都不含密钥。HTTP 库的报错或服务返回的
 * 原文可能带有密钥。现在 `MonthlyInsightStore` 丢掉异常、只显示固定文字，这里保证以后谁把它写进日志也不会泄漏。
 * `AIConfig` 是 Core 的数据类，自动生成的 `toString` 带密钥：不要把它写进日志或文字。
 */
class KeySafeMonthlyAnalysisGenerator(private val inner: MonthlyAnalysisGenerator) : MonthlyAnalysisGenerator {
    override suspend fun generate(config: AIConfig, month: String, metrics: String, titles: List<String>): AiMonthlyAnalysis = try {
        inner.generate(config, month, metrics, titles)
    } catch (e: Throwable) {
        currentCoroutineContext().ensureActive() // 真的被取消时照常取消
        throw IOException("monthly analysis failed: ${AiKeyRedaction.describe(e, config.apiKey)}")
    }
}

/** 连接测试的 HTTP 执行。真实的是 [JdkProbeTransport]，由 [AiPorts] 传进来；测试注入替身，不连网络。 */
fun interface ProbeTransport {
    /** 发 POST，返回状态码与响应体；网络错误抛异常。 */
    suspend fun post(uri: URI, headers: Map<String, String>, body: String, timeout: Duration): ProbeResponse
}

class ProbeResponse(val status: Int, val body: ByteArray)

/**
 * 请求没能建成：地址不能用（[address] 为 true），或者请求头不合法（密钥含换行、中文等）。还没有发送。
 * 故意不带原来的异常：JDK 的异常文字里有完整的密钥。
 */
class ProbeRequestRejected(val address: Boolean) : IOException(if (address) "unsupported address" else "invalid request header")

/**
 * `java.net.http` 的实现。限制响应体大小，超时覆盖读取响应体，关闭或切换设置时可取消请求。
 * 代理显式取 `ProxySelector.getDefault()`：配合 `main()` 开头的 [com.deadliner.windows.platform.SystemProxy.enable]，
 * 跟随 Windows 的系统代理（Mac 的 `URLSession.shared` 跟随 macOS 系统代理）。证书用 `SSLContext.getDefault()`，
 * 启动时 [com.deadliner.windows.platform.SystemTrust.install] 让它同时信任 Windows 证书库。
 */
object JdkProbeTransport : ProbeTransport {
    private val client: HttpClient by lazy { build() }

    /** 连接测试用的客户端（测试检查它的代理设置）。 */
    internal fun build(): HttpClient {
        val builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(60))
        ProxySelector.getDefault()?.let(builder::proxy)
        return builder.build()
    }

    // A one-message connection test only needs a small reply, including error details.
    internal const val MAX_REPLY_BYTES = 1024 * 1024

    override suspend fun post(uri: URI, headers: Map<String, String>, body: String, timeout: Duration): ProbeResponse =
        withTimeoutOrNull(timeout.toMillis()) {
            try {
                runInterruptible(Dispatchers.IO) {
                    val response = client.send(request(uri, headers, body, timeout), HttpResponse.BodyHandlers.ofInputStream())
                    response.body().use { stream ->
                        val bytes = stream.readNBytes(MAX_REPLY_BYTES + 1)
                        if (bytes.size > MAX_REPLY_BYTES) throw IOException("Response too large")
                        ProbeResponse(response.statusCode(), bytes)
                    }
                }
            } catch (e: IOException) {
                // HttpResponseInputStream wraps an InterruptedException in IOException.
                currentCoroutineContext().ensureActive()
                throw e
            }
        } ?: throw HttpTimeoutException("Connection test timed out")

    /** 建请求，不发送。JDK 拒绝时换成 [ProbeRequestRejected]，不保留原来的异常（文字里有密钥）。 */
    internal fun request(uri: URI, headers: Map<String, String>, body: String, timeout: Duration): HttpRequest {
        val builder = try {
            HttpRequest.newBuilder(uri)
        } catch (_: IllegalArgumentException) {
            throw ProbeRequestRejected(address = true)
        }
        try {
            headers.forEach { (name, value) -> builder.header(name, value) }
        } catch (_: IllegalArgumentException) {
            throw ProbeRequestRejected(address = false)
        }
        return builder.timeout(timeout).POST(HttpRequest.BodyPublishers.ofString(body, Charsets.UTF_8)).build()
    }
}

/**
 * 月度洞察的 AI 配置（Mac `MonthlyInsightSettings`，`MonthlyInsightStore.swift:83-132`）与配置弹窗的数据规则
 * （`OverviewReviewWorkspace.swift:41-103`，界面由 05 UI 实现）。
 */
object MonthlyInsightSettings {
    /**
     * 可以生成洞察的配置（:86-97）：启用、地址是 https 且有 host、模型非空白、有密钥，全部满足才返回。
     * 地址与模型都按保存的原值传给 Core（不 trim，同 Mac）；`platform` 固定 "macos"，语言固定 "zh-CN"（A29 = a）。
     */
    fun configuration(settings: SettingsStore, secrets: CredentialStore, zone: ZoneId = ZoneId.systemDefault()): AIConfig? {
        val url = settings.string(AiServiceSettings.URL_KEY) ?: ""
        val model = settings.string(AiServiceSettings.MODEL_KEY) ?: ""
        if (!settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, false)) return null
        if (!AiServiceSettings.isHttpsUrl(url)) return null
        if (model.trimSwiftSpaces().isEmpty()) return null
        val key = secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url))
        if (key.isNullOrEmpty()) return null
        return AIConfig(key, url, model, "macos", zone.id, AiServiceSettings.temperature(model), false, "zh-CN")
    }

    /** 配置弹窗的表单（打开时的值，:44-47、:84）。 */
    data class Form(val enabled: Boolean, val url: String, val model: String, val key: String) {
        /** 不写出内容：自动生成的会带上密钥（日志、断言失败的信息、调试器）。 */
        override fun toString(): String = "Form(enabled=$enabled, key=${if (key.isEmpty()) "empty" else "set"})"
    }

    /** 打开弹窗：地址、模型取设置原值；密钥按设置里的地址读（:84）。 */
    fun load(settings: SettingsStore, secrets: CredentialStore): Form {
        val url = settings.string(AiServiceSettings.URL_KEY) ?: ""
        return Form(
            enabled = settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, false),
            url = url,
            model = settings.string(AiServiceSettings.MODEL_KEY) ?: "",
            key = secrets.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url)) ?: "",
        )
    }

    /** 「测试连接」可用：不在测试中，且地址、模型、密钥的**原值**都非空（不去空白，:80）。 */
    fun canProbe(form: Form, probing: Boolean): Boolean =
        !probing && form.url.isNotEmpty() && form.model.isNotEmpty() && form.key.isNotEmpty()

    /** 测试结果是否显示成绿色（以「连接正常」开头）。 */
    fun isProbeSuccess(message: String): Boolean = message.startsWith(tr("连接正常"))

    /**
     * 「保存」（:86-102）：启用时校验 https 地址（不许带用户名密码）、模型、密钥，再写凭据；然后写三项设置。
     * 返回要显示的错误，成功为 null（之后调用方 `resolve(review, retry = true)` 并关闭弹窗）。关闭只写开关，既不校验也不写入共享连接或凭据。
     */
    fun save(form: Form, settings: SettingsStore, secrets: CredentialStore, expectedRevision: Long? = null): String? =
        AiServiceSettings.saveConnection(form.url, form.model, form.key, settings, secrets, monthlyEnabled = form.enabled, expectedRevision = expectedRevision)

    /**
     * 用表单里（未保存）的地址、模型和密钥发一条最短的请求，返回服务的实际回应（:108-131）。只发给用户填写的地址。
     * [transport] 用 `model.aiPorts.probe`。
     * - 地址去空白和首尾 `/`，不以 `/chat/completions` 结尾就补上；不能解析或 scheme 不是 "https" →「服务地址无效（需要 https）」；
     * - 2xx →「连接正常（HTTP 200）」；其他 →「HTTP 401：<error.message 或响应体前 300 字节>」（不本地化，全角冒号）；
     * - 网络错误 →「请求失败：<描述>」（Java 的异常描述与 Mac `URLError.localizedDescription` 不同，取 message，没有时取类名）；
     * - 请求建不成（密钥含换行、中文等，Java 不接受）→「请填写 HTTPS 服务地址、模型和 API Key」。
     * 任何情况下返回的文字都不含密钥：异常文字含密钥时只给类名，服务写回来的密钥换成 `***`（[AiKeyRedaction]）。
     */
    suspend fun probe(url: String, model: String, key: String, transport: ProbeTransport): String {
        var address = url.trimSwift().trim('/')
        if (!address.endsWith("/chat/completions")) address += "/chat/completions"
        val endpoint = try {
            URI(address)
        } catch (e: Exception) {
            null
        }
        if (endpoint == null || !AiServiceSettings.isHttpsUrl(address)) return tr("服务地址无效（需要 https）")
        val body = buildJsonObject {
            put("model", model.trimSwiftSpaces())
            put("messages", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", "请只回复 OK") }) })
            put("temperature", AiServiceSettings.temperature(model) ?: 0.1)
        }
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $key")
        return try {
            val response = transport.post(endpoint, headers, body.toString(), Duration.ofSeconds(60))
            val status = response.status
            if (status in 200..299) tr("连接正常（HTTP %lld）", status) else "HTTP $status：${errorMessage(response.body, key)}"
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProbeRequestRejected) {
            if (e.address) tr("服务地址无效（需要 https）") else tr("请填写 HTTPS 服务地址、模型和 API Key")
        } catch (e: Exception) {
            tr("请求失败：%@", AiKeyRedaction.describe(e, key))
        }
    }

    /**
     * JSON 的 `error.message`（error 必须是对象、message 必须是字符串）；否则响应体前 300 字节按 UTF-8 严格解码，失败为 ""。
     * 先把 [key] 换掉再截 300 字节，免得密钥正好被截断、剩下半个认不出来。
     */
    internal fun errorMessage(body: ByteArray, key: String): String {
        val fromJson = try {
            val root = Json.parseToJsonElement(body.toString(Charsets.UTF_8)) as? JsonObject
            ((root?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.takeIf { it.isString }?.content
        } catch (e: Exception) {
            null
        }
        if (fromJson != null) return AiKeyRedaction.redact(fromJson, key)
        // 按 Latin-1 一个字节对一个字符地替换，其余字节不变。
        val utf8Key = String(key.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        val safe = AiKeyRedaction.redact(String(body, Charsets.ISO_8859_1), utf8Key).toByteArray(Charsets.ISO_8859_1)
        val prefix = safe.copyOf(minOf(safe.size, 300))
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(prefix))
                .toString()
        } catch (e: CharacterCodingException) {
            ""
        }
    }
}
