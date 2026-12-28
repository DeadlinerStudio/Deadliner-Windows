package com.deadliner.windows.app

import com.deadliner.domain.ai.AiMonthlyAnalysis
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.ai.AiPorts
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsight
import com.deadliner.windows.stores.OverviewBridgeTexts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AppModel 里 05 号模块的接线（审查修复的回归测试）：刷新信号、只在概览显示时刷新概览（Mac AppModel.swift:257）、
 * 概览与月度洞察共用一个时钟、洞察目录跟数据库走、关闭后不再读取、openPage。
 */
class AppModelOverviewTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))

    /** 注入的「今天」：比系统日期早得多，上个月、本月都与真实时钟不同。 */
    private val fakeToday: LocalDate = LocalDate.now().minusMonths(9).withDayOfMonth(10)
    private val models = mutableListOf<AppModel>()
    private var previousLanguage = Strings.language

    private fun model(overviewNow: (() -> Instant)? = null) =
        AppModel(settings, core, InMemoryCredentialStore(), currentDate = { fakeToday }, overviewNow = overviewNow).also { models += it }

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        models.forEach { it.close() }
        core.close()
    }

    private fun key(date: LocalDate) = date.toString()

    @Test
    fun refreshTickAndOverviewOnlyRefreshesWhenShown() = runBlocking {
        val model = model()
        assertEquals(0, model.overviewRefreshTick)
        model.onActivated()
        assertEquals(1, model.overviewRefreshTick, "回到前台时加一")

        model.page = Page.TASKS
        model.refreshAll()
        model.overview.settle()
        assertTrue(model.overview.state.value.isLoading, "不在概览时不读取概览")

        model.page = Page.OVERVIEW
        model.refreshAll()
        model.overview.settle()
        val state = model.overview.state.value
        assertFalse(state.isLoading)
        assertEquals(key(fakeToday.withDayOfMonth(1).minusMonths(1)), state.lastMonth.monthStart, "Core 的上个月跟注入的日期走")

        model.close()
        models -= model
        model.overview.refresh()
        assertFalse(model.overview.state.value.isLoading, "关闭之后不再读取")
    }

    @Test
    fun overviewAndInsightShareOneClock() {
        val model = model()
        val now = ZonedDateTime.ofInstant(model.overviewClock(), ZoneId.systemDefault())
        assertEquals(fakeToday, now.toLocalDate())
        val thisMonth = fakeToday.withDayOfMonth(1)
        model.insight.resolve(MonthReview(monthStart = key(thisMonth)), generate = false)
        assertTrue(model.insight.state.value.monthInProgress, "注入日期所在的月份仍在进行中")
        model.insight.resolve(MonthReview(monthStart = key(thisMonth.minusMonths(1))), generate = false)
        assertFalse(model.insight.state.value.monthInProgress)
        assertTrue(model.insight.state.value.awaitingRequest)

        val pinned = LocalDateTime.of(2026, 12, 8, 21, 30).atZone(ZoneId.of("GMT+01:00")).toInstant()
        val fixed = model { pinned }
        assertEquals(pinned, fixed.overviewClock())
        fixed.overview.refresh()
        runBlocking { fixed.overview.settle() }
        assertEquals("2026-11-01", fixed.overview.state.value.lastMonth.monthStart)
        fixed.insight.resolve(MonthReview(monthStart = "2026-12-01"), generate = false)
        assertTrue(fixed.insight.state.value.monthInProgress)
    }

    /**
     * 审查修复：没有传 [AiPorts.production] 时，配置好 AI 服务也不连网络——生成洞察按失败处理，「测试连接」给出错误。
     * 地址指向本机的一个监听端口：有连接进来就说明漏了。
     */
    @Test
    fun defaultPortsNeverContactTheAiService() = runBlocking<Unit> {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 500
            val form = MonthlyInsightSettings.Form(enabled = true, url = "https://127.0.0.1:${server.localPort}/v1", model = "示例模型", key = "test-key")
            val month = key(fakeToday.withDayOfMonth(1).minusMonths(2))
            val created = listOf(
                AppModel(settings, core, InMemoryCredentialStore(), currentDate = { fakeToday }),
                TestAppModels.create(settings, core, currentDate = { fakeToday }),
            )
            models += created
            for (model in created) {
                assertNull(MonthlyInsightSettings.save(form, settings, model.credentials))
                model.insight.resolve(MonthReview(monthStart = month), retry = true)
                val state = withTimeout(5_000) { model.insight.state.first { !it.loading } }
                assertEquals(OverviewBridgeTexts.ANALYSIS_FAILED, state.error, "走到了生成这一步")
                val message = MonthlyInsightSettings.probe(form.url, form.model, form.key, model.aiPorts.probe)
                assertFalse(MonthlyInsightSettings.isProbeSuccess(message), message)
            }
            assertFailsWith<SocketTimeoutException>("没有连接进来") { server.accept() }
        }
    }

    /** 传进来的端口真的用上：洞察由 [AiPorts.generator] 生成。 */
    @Test
    fun insightUsesTheInjectedGenerator() = runBlocking<Unit> {
        val ports = AiPorts(generator = { _, month, _, _ -> AiMonthlyAnalysis("$month 总结", listOf("示例")) }, probe = AiPorts.refusing().probe)
        val model = TestAppModels.create(settings, core, currentDate = { fakeToday }, aiPorts = ports).also { models += it }
        val form = MonthlyInsightSettings.Form(enabled = true, url = "https://ai.example.test/v1", model = "示例模型", key = "test-key")
        assertNull(MonthlyInsightSettings.save(form, settings, model.credentials))
        val month = fakeToday.withDayOfMonth(1).minusMonths(3)
        model.insight.resolve(MonthReview(monthStart = key(month)), retry = true)
        val state = withTimeout(5_000) { model.insight.state.first { !it.loading } }
        assertEquals("${key(month).take(7)} 总结", state.result?.summary)
    }

    /** 洞察文件在数据库所在的数据目录下（Mac MonthlyInsightStore.swift:29），测试之间互不影响。 */
    @Test
    fun insightFilesLiveNextToTheDatabase() {
        val model = model()
        val dir = core.databasePath.parent.resolve("MonthlyReviews")
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("2025-01-01.json"), """{"attempted":true,"result":{"month":"2025-01-01","summary":"示例总结","keywords":[]}}""")
        model.insight.resolve(MonthReview(monthStart = "2025-01-01"), generate = false)
        assertEquals(MonthlyInsight("2025-01-01", "示例总结", emptyList()), model.insight.state.value.result)
    }

    @Test
    fun openPageSelectsAndRaisesTheMainWindow() {
        val model = model()
        val before = model.mainWindowActivation
        model.openPage(Page.OVERVIEW)
        assertEquals(Page.OVERVIEW, model.page)
        assertEquals(before + 1, model.mainWindowActivation)
    }

    /** 从可注入的日期推出时钟：正式运行时就是现在；刚跨过午夜时重读一次；注入的日期取「那一天的现在时刻」。 */
    @Test
    fun derivedClockFollowsTheInjectedDate() {
        val zone = ZoneId.of("GMT+01:00")
        val wall = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, zone)
        assertEquals(wall.toInstant(), OverviewClock.derived({ LocalDate.of(2026, 12, 8) }, { wall })())
        assertEquals(
            LocalDate.of(2026, 3, 1).atTime(LocalTime.of(21, 30)).atZone(zone).toInstant(),
            OverviewClock.derived({ LocalDate.of(2026, 3, 1) }, { wall })(),
        )
        val beforeMidnight = ZonedDateTime.of(2026, 12, 8, 23, 59, 59, 999_000_000, zone)
        val afterMidnight = ZonedDateTime.of(2026, 12, 9, 0, 0, 0, 1_000_000, zone)
        val reads = ArrayDeque(listOf(beforeMidnight, afterMidnight))
        assertEquals(afterMidnight.toInstant(), OverviewClock.derived({ LocalDate.of(2026, 12, 9) }, { reads.removeFirst() })())
    }
}
