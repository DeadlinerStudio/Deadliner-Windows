package com.deadliner.windows.ai

import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsightStore
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.time.Duration
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AI 服务设置（Mac `OverviewTests.testReasoningModelsUseDefaultTemperature`、`MonthlyInsightSettings.configuration`，
 * 配置弹窗的保存与「测试连接」；05 笔记 §10.4）。测试连接用替身，不连网络；凭据用内存替身。
 */
class AiServiceSettingsTest {
    private var previousLanguage = Strings.language
    private lateinit var settings: SettingsStore
    private val credentials: CredentialStore = InMemoryCredentialStore()
    private val zone = ZoneId.of("GMT+01:00")

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        settings = SettingsStore(TestDirs.newTempDir("ai-settings").resolve(SettingsStore.FILE_NAME))
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun reasoningModelsUseDefaultTemperature() {
        for (model in listOf("gpt-6.1-sol", "GPT-5", "gpt-5-mini", "o3", "o4-mini", "o1-preview", "gpt-10", " o3 ")) {
            assertEquals(1.0, AiServiceSettings.temperature(model), model)
        }
        for (model in listOf("gpt-4o", "gpt-4.1-mini", "deepseek-chat", "qwen-plus", "gpt-3.5-turbo", "", "\no3")) {
            assertNull(AiServiceSettings.temperature(model), model)
        }
    }

    private fun configure(url: String = "https://ai.example.test/v1", model: String = "gpt-5", enabled: Boolean = true, key: String? = "sk-test") {
        settings.putString(AiServiceSettings.URL_KEY, url)
        settings.putString(AiServiceSettings.MODEL_KEY, model)
        settings.putBoolean(AiServiceSettings.INSIGHT_ENABLED_KEY, enabled)
        if (key != null) credentials.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url), key)
    }

    @Test
    fun configurationNeedsEveryPart() {
        configure()
        val config = assertNotNull(MonthlyInsightSettings.configuration(settings, credentials, zone))
        assertEquals("macos", config.platform)
        assertEquals("zh-CN", config.preferredLanguage)
        assertEquals(1.0, config.temperature)
        assertEquals("GMT+01:00", config.timezone)
        assertEquals("sk-test", config.apiKey)
        assertFalse(config.nativeToolCalling)

        configure(enabled = false)
        assertNull(MonthlyInsightSettings.configuration(settings, credentials, zone))
        for (url in listOf("http://ai.example.test/v1", "HTTPS://ai.example.test/v1", "https:///v1", "not a url")) {
            configure(url = url)
            assertNull(MonthlyInsightSettings.configuration(settings, credentials, zone), url)
        }
        configure(model = " \t")
        assertNull(MonthlyInsightSettings.configuration(settings, credentials, zone))
        configure(url = "https://other.example.test/v1", key = null)
        assertNull(MonthlyInsightSettings.configuration(settings, credentials, zone), "没有凭据")
        configure(model = "deepseek-chat")
        assertNull(assertNotNull(MonthlyInsightSettings.configuration(settings, credentials, zone)).temperature)
    }

    @Test
    fun disablingInsightsDoesNotChangeTheChatConnectionOrInvalidateAnActiveConversation() {
        configure()
        val previous = MonthlyInsightSettings.load(settings, credentials)
        val version = AiServiceSettings.connectionRevision(settings).value
        val insightVersion = AiServiceSettings.insightRevision(settings).value
        val stale = MonthlyInsightSettings.Form(false, "https://other.example.test/v1", "other", "different-key")
        assertNull(MonthlyInsightSettings.save(stale, settings, credentials))
        assertEquals(previous.copy(enabled = false), MonthlyInsightSettings.load(settings, credentials))
        assertNull(credentials.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(stale.url)))
        assertEquals(version, AiServiceSettings.connectionRevision(settings).value)
        assertEquals(insightVersion + 1, AiServiceSettings.insightRevision(settings).value)
        assertNull(MonthlyInsightSettings.configuration(settings, credentials))
        assertNull(MonthlyInsightSettings.save(stale.copy(url = "", model = "", key = ""), settings, credentials))
        assertEquals(previous.copy(enabled = false), MonthlyInsightSettings.load(settings, credentials))
        assertEquals(insightVersion + 1, AiServiceSettings.insightRevision(settings).value)
    }

    @Test
    fun staleConfirmationCannotSaveOrAcknowledgeASecondProvider() {
        configure()
        val revision = AiServiceSettings.connectionRevision(settings).value
        val second = "https://second.example.test/v1"
        val third = "https://third.example.test/v1"
        assertNull(AiServiceSettings.saveConnection(second, "model", "key2", settings, credentials, expectedRevision = revision))
        val firstToken = assertNotNull(AiServiceSettings.pendingRotation(settings))
        assertNotNull(AiServiceSettings.saveConnection(third, "model", "key3", settings, credentials, expectedRevision = revision))
        assertEquals(second, settings.string(AiServiceSettings.URL_KEY))
        assertNull(credentials.read(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(third)))
        assertNull(AiServiceSettings.saveConnection(third, "model", "key3", settings, credentials))
        val secondToken = assertNotNull(AiServiceSettings.pendingRotation(settings))
        assertNotEquals(firstToken, secondToken)
        AiServiceSettings.rotationCompleted(settings, firstToken)
        assertEquals(secondToken, AiServiceSettings.pendingRotation(settings))
        AiServiceSettings.rotationCompleted(settings, secondToken)
        assertNull(AiServiceSettings.pendingRotation(settings))
    }

    @Test
    fun savingValidatesAndNormalizes() {
        val bad = MonthlyInsightSettings.Form(enabled = true, url = "https://user:pw@ai.example.test/v1", model = "gpt-5", key = "k")
        assertEquals("请填写 HTTPS 服务地址、模型和 API Key", MonthlyInsightSettings.save(bad, settings, credentials))
        assertEquals("请填写 HTTPS 服务地址、模型和 API Key", MonthlyInsightSettings.save(bad.copy(url = "https://ai.example.test", key = ""), settings, credentials))
        assertNull(settings.string(AiServiceSettings.URL_KEY))

        val good = MonthlyInsightSettings.Form(enabled = true, url = " https://ai.example.test/v1/ \n", model = " gpt-5 ", key = "sk-1")
        val revision = settings.revision.value
        assertNull(MonthlyInsightSettings.save(good, settings, credentials))
        assertEquals(revision + 1, settings.revision.value, "三项一起写")
        assertEquals("https://ai.example.test/v1", settings.string(AiServiceSettings.URL_KEY))
        assertEquals("gpt-5", settings.string(AiServiceSettings.MODEL_KEY))
        assertEquals("sk-1", credentials.read(AiServiceSettings.CREDENTIAL_SERVICE, "api@https://ai.example.test/v1"))
        assertEquals(MonthlyInsightSettings.Form(true, "https://ai.example.test/v1", "gpt-5", "sk-1"), MonthlyInsightSettings.load(settings, credentials))
        assertNotNull(MonthlyInsightSettings.configuration(settings, credentials, zone))

        // 关掉开关时不校验。
        assertNull(MonthlyInsightSettings.save(MonthlyInsightSettings.Form(false, "", "", ""), settings, credentials))
        assertFalse(settings.boolean(AiServiceSettings.INSIGHT_ENABLED_KEY, true))

        val failing = object : CredentialStore by InMemoryCredentialStore() {
            override fun write(service: String, account: String, secret: String) = false
        }
        assertEquals("钥匙串保存失败".let { Strings.template(it) }, MonthlyInsightSettings.save(good, settings, failing))

        assertTrue(MonthlyInsightSettings.canProbe(good, probing = false))
        assertFalse(MonthlyInsightSettings.canProbe(good, probing = true))
        assertFalse(MonthlyInsightSettings.canProbe(good.copy(key = ""), probing = false))
        assertTrue(MonthlyInsightSettings.canProbe(good.copy(model = " "), probing = false), "原值非空即可")
    }

    @Test
    fun probeReportsTheServiceResponse() = runBlocking {
        var seen: Triple<URI, Map<String, String>, String>? = null
        fun transport(status: Int, body: ByteArray) = ProbeTransport { uri, headers, payload, _ ->
            seen = Triple(uri, headers, payload)
            ProbeResponse(status, body)
        }
        val ok = MonthlyInsightSettings.probe(" https://ai.example.test/v1/ ", " gpt-5 ", "sk-1", transport(200, ByteArray(0)))
        assertEquals("连接正常（HTTP 200）", ok)
        assertTrue(MonthlyInsightSettings.isProbeSuccess(ok))
        val (uri, headers, payload) = assertNotNull(seen)
        assertEquals("https://ai.example.test/v1/chat/completions", uri.toString())
        assertEquals("Bearer sk-1", headers["Authorization"])
        assertEquals("""{"model":"gpt-5","messages":[{"role":"user","content":"请只回复 OK"}],"temperature":1.0}""", payload)

        MonthlyInsightSettings.probe("https://ai.example.test/v1/chat/completions", "qwen", FAKE_KEY, transport(204, ByteArray(0)))
        assertEquals("https://ai.example.test/v1/chat/completions", seen!!.first.toString())
        assertTrue(seen!!.third.endsWith(""""temperature":0.1}"""))

        assertEquals("HTTP 401：Invalid key", MonthlyInsightSettings.probe("https://a.test", "m", FAKE_KEY, transport(401, """{"error":{"message":"Invalid key"}}""".toByteArray())))
        assertEquals("HTTP 500：plain", MonthlyInsightSettings.probe("https://a.test", "m", FAKE_KEY, transport(500, "plain".toByteArray())))
        val long = "x".repeat(400).toByteArray()
        assertEquals("HTTP 502：" + "x".repeat(300), MonthlyInsightSettings.probe("https://a.test", "m", FAKE_KEY, transport(502, long)))
        val cut = ("x".repeat(299) + "中").toByteArray() // 第 300 字节落在「中」的中间
        assertEquals("HTTP 503：", MonthlyInsightSettings.probe("https://a.test", "m", FAKE_KEY, transport(503, cut)))
        assertEquals("服务地址无效（需要 https）", MonthlyInsightSettings.probe("http://a.test", "m", FAKE_KEY, transport(200, ByteArray(0))))
        val refused = ProbeTransport { _, _, _, _ -> throw IOException("Connection refused") }
        assertEquals("请求失败：Connection refused", MonthlyInsightSettings.probe("https://a.test", "m", FAKE_KEY, refused))
        val blank = ProbeTransport { _, _, _, _ -> throw IOException() }
        assertEquals("请求失败：IOException", MonthlyInsightSettings.probe("https://a.test", "m", FAKE_KEY, blank))
    }

    // MARK: - 密钥不出现在文字里（m06 gaps G1）

    /** 明显是假的密钥。JDK 拒绝的两类字符：换行、Latin-1 以外的字符。 */
    private val rejectedKeys = listOf("$FAKE_KEY\n", "FAKE-KEYMARK\n-0000", "FAKE-KEYMARK\r\n-0000", "$FAKE_KEY-你好", "你好-$FAKE_KEY")

    private fun assertNoKey(text: String, key: String) {
        assertFalse(key in text, "文字里有完整的密钥")
        assertFalse("KEYMARK" in text, "文字里有密钥的一部分")
    }

    /** 执行 [block]，返回期间写到标准错误和标准输出的文字。 */
    private fun captureLogs(block: () -> Unit): String {
        val buffer = ByteArrayOutputStream()
        val (out, err) = System.out to System.err
        val stream = PrintStream(buffer, true, Charsets.UTF_8)
        System.setOut(stream)
        System.setErr(stream)
        try {
            block()
        } finally {
            System.setOut(out)
            System.setErr(err)
        }
        return buffer.toString(Charsets.UTF_8)
    }

    /** 前提：JDK 的异常文字里确实有完整的密钥；将来不再这样时这里会提醒。 */
    @Test
    fun theJdkPutsRejectedKeysIntoItsMessage() {
        for (key in rejectedKeys) {
            val error = assertFailsWith<IllegalArgumentException> { HttpRequest.newBuilder(URI("https://127.0.0.1")).header("Authorization", "Bearer $key") }
            assertTrue(key in error.message.orEmpty())
        }
    }

    /** 真实的传输：在发送之前就被拒绝，不连网络。 */
    @Test
    fun rejectedKeysAreNotShown() {
        for (language in AppLanguage.entries) {
            Strings.language = language
            for (key in rejectedKeys) {
                var message = ""
                val logs = captureLogs { message = runBlocking { MonthlyInsightSettings.probe("https://127.0.0.1:1/v1", "m", key, JdkProbeTransport) } }
                assertEquals(Strings.template("请填写 HTTPS 服务地址、模型和 API Key"), message)
                assertFalse(MonthlyInsightSettings.isProbeSuccess(message))
                assertNoKey(message + logs, key)
            }
        }
        Strings.language = AppLanguage.ZH_HANS
        val error = assertFailsWith<ProbeRequestRejected> {
            JdkProbeTransport.request(URI("https://127.0.0.1/v1"), mapOf("Authorization" to "Bearer ${rejectedKeys[0]}"), "{}", Duration.ofSeconds(1))
        }
        assertNull(error.cause)
        assertNoKey(error.stackTraceToString(), rejectedKeys[0])
        // 地址通过了解析、JDK 却不接受：说的是地址，不是密钥。
        assertEquals("服务地址无效（需要 https）", runBlocking { MonthlyInsightSettings.probe("https://my_host.example/v1", "m", FAKE_KEY, JdkProbeTransport) })
    }

    /** 别的传输把密钥写进异常（原样、JSON 或 URL 转义、只剩 ASCII 的一段）：只给类名。 */
    @Test
    fun exceptionsThatMentionTheKeyShowOnlyTheirClass() = runBlocking {
        for (key in rejectedKeys + FAKE_KEY + "FAKE KEYMARK/0000") {
            for (text in listOf("bad value: Bearer $key", "bad value: ${JsonPrimitive(key)}", "cannot send ${URLEncoder.encode(key, Charsets.UTF_8)}")) {
                val failing = ProbeTransport { _, _, _, _ -> throw IOException(text, IllegalStateException(text)) }
                val message = MonthlyInsightSettings.probe("https://a.test", "m", key, failing)
                assertEquals("请求失败：IOException", message)
            }
        }
        val piece = ProbeTransport { _, _, _, _ -> throw IOException("bad value: $FAKE_KEY-??") }
        assertEquals("请求失败：IOException", MonthlyInsightSettings.probe("https://a.test", "m", "$FAKE_KEY-你好", piece))
    }

    /** 服务把收到的密钥写回来：换成 ***，其余照旧；跨过 300 字节界线的也不留半个。 */
    @Test
    fun echoedKeysAreMasked() = runBlocking {
        suspend fun reply(body: String, key: String = FAKE_KEY) =
            MonthlyInsightSettings.probe("https://a.test", "m", key) { _, _, _, _ -> ProbeResponse(401, body.toByteArray()) }
        assertEquals("HTTP 401：Incorrect API key provided: ***.", reply("""{"error":{"message":"Incorrect API key provided: $FAKE_KEY."}}"""))
        assertEquals("HTTP 401：密钥 *** 无效", reply("密钥 $FAKE_KEY 无效"))
        assertEquals("HTTP 401：" + "x".repeat(295) + "*** i", reply("x".repeat(295) + FAKE_KEY + " invalid"))
        // JDK 接受 é，服务可能按别的编码写回来。
        assertNoKey(reply("""{"error":{"message":"bad ${"$FAKE_KEY-\u00c3\u00a9"}"}}""", "$FAKE_KEY-é"), "$FAKE_KEY-é")
        assertNoKey(reply("bad $FAKE_KEY-é", "$FAKE_KEY-é"), "$FAKE_KEY-é")
        // 没有密钥的文字一个字也不改。
        assertEquals("HTTP 401：密钥无效：sk-…", reply("密钥无效：sk-…", "sk-你好"))
    }

    @Test
    fun formTextLeavesTheKeyOut() {
        val form = MonthlyInsightSettings.Form(enabled = true, url = "https://$FAKE_KEY.example.test/v1", model = "m", key = FAKE_KEY)
        assertEquals("Form(enabled=true, key=set)", form.toString())
        assertEquals("Form(enabled=true, key=empty)", "${form.copy(key = "")}")
        configure(key = FAKE_KEY)
        assertNoKey("${MonthlyInsightSettings.load(settings, credentials)}", FAKE_KEY)
    }

    @Test
    fun productionGeneratorAndNestedFailuresProtectCredentials() = runBlocking {
        assertTrue(AiPorts.production().generator is KeySafeMonthlyAnalysisGenerator)
        val inner = MonthlyAnalysisGenerator { config, _, _, _ ->
            val nested = IOException(config.apiKey)
            throw IOException("header: " + config.apiKey, nested).apply { addSuppressed(nested) }
        }
        val generator = KeySafeMonthlyAnalysisGenerator(inner)
        for (key in rejectedKeys + FAKE_KEY) {
            val config = AIConfig(key, "https://example.test/v1", "m", "macos", zone.id, null, false, "zh-CN")
            val error = assertFailsWith<IOException> { generator.generate(config, "2026-10", "", emptyList()) }
            assertNoKey(error.stackTraceToString(), key)
        }
    }

    /** 月度洞察：Core 的请求遇到不合法的密钥、服务写回密钥时，界面、日志和抛出的异常里都没有密钥。服务是本机的替身。 */
    @Test
    fun monthlyAnalysisFailuresLeaveTheKeyOut() {
        withRejectingService { port ->
            for (key in rejectedKeys + FAKE_KEY) {
                val config = AIConfig(key, "http://127.0.0.1:$port/v1", "m", "macos", zone.id, null, false, "zh-CN")
                var trace = ""
                val generator = KeySafeMonthlyAnalysisGenerator(MonthlyAnalysisGenerator.Lifi)
                val logs = captureLogs {
                    trace = runBlocking { assertFailsWith<IOException> { generator.generate(config, "2026-10", "", listOf("示例任务")) } }.stackTraceToString()
                }
                assertNoKey(trace + logs, key)

                // 没有包一层时，MonthlyInsightStore 也只显示固定文字、不写日志。
                val store = MonthlyInsightStore(
                    directory = TestDirs.newTempDir("ai-insight"), configuration = { config }, generator = MonthlyAnalysisGenerator.Lifi,
                    aiAvailable = { true }, currentMonth = { "2026-12-01" },
                )
                store.use {
                    val storeLogs = captureLogs {
                        it.resolve(MonthReview(monthStart = "2026-10-01"), retry = true)
                        runBlocking { withTimeout(30_000) { it.state.first { state -> !state.loading } } }
                    }
                    assertEquals("月度分析失败，请检查配置或稍后重试", it.state.value.error)
                    assertNoKey(storeLogs + it.state.value, key)
                }
            }
        }
    }

    private companion object {
        const val FAKE_KEY = "FAKE-KEYMARK-0000"
    }
}

// 预览运行时没有 jdk.httpserver。把 HttpExchange 回调留在文件级，JUnit 仍能反射发现本类其余用例。
private fun withRejectingService(block: (Int) -> Unit) {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
        exchange.requestBody.use { it.readBytes() }
        val body = """{"error":{"message":"rejected ${exchange.requestHeaders.getFirst("Authorization")}"}}""".toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(401, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    server.start()
    try {
        block(server.address.port)
    } finally {
        server.stop(0)
    }
}
