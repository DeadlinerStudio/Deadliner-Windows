package com.deadliner.windows.stores

import com.deadliner.domain.ai.AiMonthlyAnalysis
import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.windows.TestDirs
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.ai.MonthlyAnalysisGenerator
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 月度洞察（Mac `OverviewTests.testMonthlyInsightCacheIsImmutableAndFailureDoesNotAutoRetry`、`testAIErrorReturnsToSwiftWithoutNetworkOrCrash`，
 * `OverviewMonthTests` 的三条，以及 05 笔记 §10.4）。生成器一律是替身，不连网络；目录是临时目录。
 */
class MonthlyInsightStoreTest {
    private lateinit var dir: Path
    private val stores = mutableListOf<MonthlyInsightStore>()
    private var previousLanguage = Strings.language
    private val config = AIConfig("test-key", "https://ai.example.test/v1", "test-model", "macos", "GMT+01:00", null, false, "zh-CN")

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        dir = TestDirs.newTempDir("monthly-reviews")
    }

    @AfterTest
    fun tearDown() {
        stores.forEach { it.close() }
        Strings.language = previousLanguage
    }

    private fun store(
        directory: Path? = dir,
        configured: Boolean = true,
        available: Boolean = true,
        generator: MonthlyAnalysisGenerator = MonthlyAnalysisGenerator.Unavailable,
    ) = MonthlyInsightStore(
        directory = directory,
        configuration = { if (configured) config else null },
        generator = generator,
        aiAvailable = { available },
        currentMonth = { "2026-12-01" },
    ).also { stores += it }

    private fun review(month: String?) = MonthReview(monthStart = month, totalTasks = 4, completedTasks = 3, completionRate = 75.0, completedTitles = listOf("示例"))

    private fun file(month: String) = dir.resolve("$month.json")

    private fun immediateStore(
        settings: SettingsStore,
        credentials: InMemoryCredentialStore,
        generator: MonthlyAnalysisGenerator,
    ) = MonthlyInsightStore(
        directory = dir,
        configuration = { MonthlyInsightSettings.configuration(settings, credentials) },
        generator = generator,
        aiAvailable = { true },
        currentMonth = { "2026-12-01" },
        ioDispatcher = Dispatchers.Unconfined,
        connectionRevision = AiServiceSettings.insightRevision(settings),
    ).also { stores += it }

    @Test
    fun immediateResponseFinishesAfterRequestRegistration() {
        val settings = SettingsStore(dir.resolve(SettingsStore.FILE_NAME))
        val credentials = InMemoryCredentialStore()
        val form = MonthlyInsightSettings.Form(true, config.baseUrl, config.model, config.apiKey)
        assertNull(MonthlyInsightSettings.save(form, settings, credentials))
        val store = immediateStore(settings, credentials) { _, _, _, _ -> AiMonthlyAnalysis("完成", emptyList()) }
        store.resolve(review("2026-11-01"))
        assertFalse(store.state.value.loading)
        assertEquals("完成", store.state.value.result?.summary)
    }

    @Test
    fun newKeySupersedesAnInFlightMonthEvenIfOldProviderIgnoresCancellation() {
        val settings = SettingsStore(dir.resolve(SettingsStore.FILE_NAME))
        val credentials = InMemoryCredentialStore()
        val form = MonthlyInsightSettings.Form(true, config.baseUrl, config.model, config.apiKey)
        assertNull(MonthlyInsightSettings.save(form, settings, credentials))
        val old = CompletableDeferred<Unit>()
        val fresh = CompletableDeferred<Unit>()
        val store = immediateStore(settings, credentials) { cfg, _, _, _ ->
            val previous = cfg.apiKey == config.apiKey
            withContext(NonCancellable) { (if (previous) old else fresh).await() }
            AiMonthlyAnalysis(if (previous) "过期" else "新结果", emptyList())
        }
        val november = review("2026-11-01")
        store.resolve(november)
        assertNull(MonthlyInsightSettings.save(form, settings, credentials))
        assertTrue(store.state.value.loading, "原样保存不打断生成")
        // Explicitly re-enable insights for the new account. A chat-only change now disables automatic monthly requests.
        assertNull(AiServiceSettings.saveConnection(form.url, form.model, "different", settings, credentials, monthlyEnabled = true))
        assertFalse(store.state.value.loading)
        assertEquals("上次分析未完成，请点击重试", store.state.value.error)
        store.resolve(november, retry = true)
        old.complete(Unit)
        assertTrue(store.state.value.loading, "旧结果不能将新请求从在途表移除")
        assertEquals("""{"attempted":true}""", Files.readString(file("2026-11-01")))
        fresh.complete(Unit)
        assertEquals("新结果", store.state.value.result?.summary)
        assertTrue(Files.readString(file("2026-11-01")).contains("新结果"))
    }

    @Test
    fun disablingOrClosingDoesNotAllowLateWritesOrInvalidateChat() {
        for (close in listOf(false, true)) {
            val month = if (close) "2026-10-01" else "2026-11-01"
            val settings = SettingsStore(dir.resolve(SettingsStore.FILE_NAME))
            val credentials = InMemoryCredentialStore()
            val form = MonthlyInsightSettings.Form(true, config.baseUrl, config.model, config.apiKey)
            assertNull(MonthlyInsightSettings.save(form, settings, credentials))
            val savedChatVersion = AiServiceSettings.connectionRevision(settings).value
            val gate = CompletableDeferred<Unit>()
            val store = immediateStore(settings, credentials) { _, _, _, _ ->
                withContext(NonCancellable) { gate.await() }
                AiMonthlyAnalysis("过期", emptyList())
            }
            store.resolve(review(month))
            if (close) store.close() else assertNull(MonthlyInsightSettings.save(form.copy(enabled = false), settings, credentials))
            gate.complete(Unit)
            assertEquals(savedChatVersion, AiServiceSettings.connectionRevision(settings).value)
            assertFalse(store.state.value.loading)
            assertNull(store.state.value.result)
            assertEquals("""{"attempted":true}""", Files.readString(file(month)))
        }
    }

    private fun MonthlyInsightStore.awaitIdle(): MonthlyInsightState = runBlocking {
        withTimeout(5_000) { state.first { !it.loading } }
    }

    @Test
    fun cacheIsImmutableAndFailureDoesNotAutoRetry() {
        val calls = AtomicInteger()
        val store = store(generator = { _, _, _, _ -> calls.incrementAndGet(); AiMonthlyAnalysis("新的", emptyList()) })
        Files.writeString(file("2026-11-01"), """{"attempted":true,"result":{"month":"2026-11-01","summary":"已保存洞察","keywords":["复盘"]}}""")
        store.resolve(review("2026-11-01"), retry = true)
        assertEquals("已保存洞察", store.state.value.result?.summary)
        assertFalse(store.state.value.loading)

        Files.writeString(file("2026-11-01"), """{"attempted":true}""")
        store.resolve(review("2026-11-01"))
        assertNull(store.state.value.result)
        assertEquals("上次分析未完成，请点击重试", store.state.value.error)
        assertFalse(store.state.value.loading)
        assertEquals(0, calls.get())
    }

    @Test
    fun browsingAMonthWithoutAnInsightDoesNotStartARequest() {
        val store = store()
        store.resolve(review("2026-03-01"), generate = false)
        val state = store.state.value
        assertTrue(state.awaitingRequest)
        assertFalse(state.loading)
        assertNull(state.error)
        assertNull(state.result)
        assertFalse(Files.exists(file("2026-03-01")))
    }

    @Test
    fun savedInsightIsShownForAnyMonth() {
        val store = store()
        Files.writeString(file("2026-02-01"), """{"attempted":true,"result":{"month":"2026-02-01","summary":"示例总结","keywords":["示例"]}}""")
        store.resolve(review("2026-02-01"), generate = false)
        assertEquals(MonthlyInsight("2026-02-01", "示例总结", listOf("示例")), store.state.value.result)
        assertFalse(store.state.value.awaitingRequest)

        // Swift JSONEncoder 的写法：键序不同、`/` 转义成 `\/`、多余的键。
        Files.writeString(file("2026-01-01"), """{"result":{"keywords":["A\/B"],"summary":"写法\/兼容","month":"2026-01-01"},"attempted":true,"extra":1}""")
        store.resolve(review("2026-01-01"), generate = false)
        assertEquals(MonthlyInsight("2026-01-01", "写法/兼容", listOf("A/B")), store.state.value.result)
    }

    @Test
    fun monthInProgressIsNotAnalysed() {
        val store = store()
        store.resolve(review("2026-12-01"), retry = true)
        val state = store.state.value
        assertTrue(state.monthInProgress)
        assertFalse(state.loading)
        assertFalse(state.awaitingRequest)
        assertFalse(Files.exists(file("2026-12-01")))
    }

    @Test
    fun generationWritesTheFileAndShowsTheResult() {
        val gate = CompletableDeferred<Unit>()
        val seen = mutableListOf<String>()
        val store = store(generator = { cfg, month, metrics, titles ->
            gate.await()
            seen += listOf(cfg.model, month, metrics.lines().first(), titles.joinToString())
            AiMonthlyAnalysis("本月完成了大部分任务", listOf("专注", "复盘"))
        })
        store.resolve(review("2026-11-01"))
        assertTrue(store.state.value.loading)
        assertEquals("""{"attempted":true}""", Files.readString(file("2026-11-01")))
        gate.complete(Unit)
        val done = store.awaitIdle()
        assertEquals(MonthlyInsight("2026-11-01", "本月完成了大部分任务", listOf("专注", "复盘")), done.result)
        assertNull(done.error)
        assertEquals(listOf("test-model", "2026-11", "任务总数：4", "示例"), seen)
        assertEquals(
            """{"attempted":true,"result":{"month":"2026-11-01","summary":"本月完成了大部分任务","keywords":["专注","复盘"]}}""",
            Files.readString(file("2026-11-01")),
        )
    }

    @Test
    fun failuresUseTheBridgeTextAndEmptySummaryIsNotSaved() {
        val failing = store(generator = { _, _, _, _ -> error("boom") })
        failing.resolve(review("2026-10-01"))
        val failed = failing.awaitIdle()
        assertEquals("月度分析失败，请检查配置或稍后重试", failed.error)
        assertEquals("""{"attempted":true}""", Files.readString(file("2026-10-01")))

        val empty = store(generator = { _, _, _, _ -> AiMonthlyAnalysis("  \n", emptyList()) })
        empty.resolve(review("2026-09-01"))
        assertEquals("无法保存月度洞察，请重试", empty.awaitIdle().error)
        assertEquals("""{"attempted":true}""", Files.readString(file("2026-09-01")))
        // 失败后不自动重试，用户点「重试」才再发起。
        empty.resolve(review("2026-09-01"))
        assertEquals("上次分析未完成，请点击重试", empty.state.value.error)
    }

    @Test
    fun switchingMonthsWhileGeneratingKeepsTheRequest() {
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val store = store(generator = { _, _, _, _ ->
            calls.incrementAndGet()
            gate.await()
            AiMonthlyAnalysis("十一月", listOf("a"))
        })
        store.resolve(review("2026-11-01"))
        Files.writeString(file("2026-10-01"), """{"attempted":true,"result":{"month":"2026-10-01","summary":"十月","keywords":[]}}""")
        store.resolve(review("2026-10-01"))
        assertEquals("十月", store.state.value.result?.summary)
        assertFalse(store.state.value.loading)

        store.resolve(review("2026-11-01"))
        assertTrue(store.state.value.loading, "回到在途的月份仍显示生成中")
        store.resolve(review("2026-11-01"), retry = true)

        store.resolve(review("2026-10-01"))
        gate.complete(Unit)
        runBlocking { withTimeout(5_000) { while (!Files.readString(file("2026-11-01")).contains("十一月")) kotlinx.coroutines.delay(10) } }
        assertEquals(1, calls.get(), "同一月份不重复发起")
        assertEquals("十月", store.state.value.result?.summary, "结果写进原月份，不影响当前月")
        store.resolve(review("2026-11-01"), generate = false)
        assertEquals("十一月", store.state.value.result?.summary)
    }

    @Test
    fun errorStatesFollowMac() {
        store(directory = null).let {
            it.resolve(review("2026-11-01"))
            assertEquals("无法打开复盘存储目录", it.state.value.error)
        }
        store().let {
            Files.writeString(file("2026-08-01"), "{not json")
            it.resolve(review("2026-08-01"))
            assertEquals("复盘存储读写失败，请重试", it.state.value.error)
        }
        store(available = false).let {
            it.resolve(review("2026-07-01"))
            assertEquals("当前构建未包含 AI 服务", it.state.value.error)
            assertFalse(Files.exists(file("2026-07-01")))
        }
        store(configured = false).let {
            it.resolve(review("2026-06-01"))
            assertEquals("配置 AI 服务后可生成月度洞察", it.state.value.error)
            assertFalse(Files.exists(file("2026-06-01")))
        }
        store().let {
            it.resolve(review(null))
            assertEquals(MonthlyInsightState(), it.state.value, "没有月份时什么都不做")
        }
    }

    // region 审查修复

    /** 文件里只有空白摘要、`attempted:false`：不算已保存，也不算中断；浏览时等用户点「生成洞察」（MonthlyInsightStore.swift:46-52）。 */
    @Test
    fun blankSavedSummaryWithoutAttemptAwaitsARequest() {
        val calls = AtomicInteger()
        val store = store(generator = { _, _, _, _ -> calls.incrementAndGet(); AiMonthlyAnalysis("不应生成", emptyList()) })
        Files.writeString(file("2026-09-01"), """{"attempted":false,"result":{"month":"2026-09-01","summary":" \n ","keywords":[]}}""")
        store.resolve(review("2026-09-01"), generate = false)
        val state = store.state.value
        assertTrue(state.awaitingRequest)
        assertNull(state.result)
        assertNull(state.error)
        assertFalse(state.loading)
        assertEquals(0, calls.get())
    }

    /** `"result":null` 加 `attempted:true`（Swift 写出的中断文件）：提示重试，不自动发起（MonthlyInsightStore.swift:46-50）。 */
    @Test
    fun nullResultAfterAnAttemptAsksForRetry() {
        val calls = AtomicInteger()
        val store = store(generator = { _, _, _, _ -> calls.incrementAndGet(); AiMonthlyAnalysis("不应生成", emptyList()) })
        Files.writeString(file("2026-08-01"), """{"attempted":true,"result":null}""")
        store.resolve(review("2026-08-01"))
        assertEquals("上次分析未完成，请点击重试", store.state.value.error)
        assertNull(store.state.value.result)
        assertFalse(store.state.value.loading)
        assertEquals(0, calls.get())
    }

    /** 选中「生成」但没有配置 AI 服务：提示配置，不写文件。 */
    @Test
    fun generatingWithoutConfigurationAsksToConfigure() {
        val store = store(configured = false)
        store.resolve(review("2026-07-01"), generate = true)
        assertEquals("配置 AI 服务后可生成月度洞察", store.state.value.error)
        assertFalse(Files.exists(file("2026-07-01")))
    }

    // endregion
}
