package com.deadliner.windows.ui.today

import com.deadliner.windows.today.LifiMarkdown
import com.deadliner.windows.ui.lifi.SafeLinkHandler
import com.deadliner.windows.ui.lifi.lifiReplyText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.NotConfiguredLifiSource
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.components.LocalReduceMotion
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 「今天」页附加模块（S3）：接下来 7 天、灵感卡片、Lifi 今日建议的行为测试与自检图（Mac TodayExtras.swift:409-761）。
 * 示例数据取 [TodaySample]（Mac TaskListSnapshotTests.swift:296-437），时间固定在 2027-01-15 09:00 UTC+1。
 */
@OptIn(ExperimentalTestApi::class)
class TodayExtrasTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun ComposeUiTest.show(dark: Boolean = false, content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalClock provides TodaySample.clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                    Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg).padding(16.dp)) { content() }
                }
            }
        }
    }

    // MARK: - 接下来 7 天

    @Test
    fun weekBarHeightScalesToThePeak() {
        assertEquals(6.dp, weekBarHeight(0, 2))
        assertEquals(26.dp, weekBarHeight(1, 2))
        assertEquals(46.dp, weekBarHeight(2, 2))
        // 峰值至少为 1（全为 0 时都是 6 高）。
        assertEquals(6.dp, weekBarHeight(0, 0))
    }

    @Test
    fun weekStripDrawsBarsAndLabelsLikeMac() = runDesktopComposeUiTest(940, 300) {
        val days = TodayPlan.week(TodaySample.styleTasks, TodaySample.now, TodaySample.zone)
        assertEquals(listOf(2, 1, 0, 1, 0, 0, 0), days.map { it.count })
        show { TodayWeekStrip(days, Modifier.width(884.dp)) }
        val heights = (0 until 7).map { onNodeWithTag(TodayExtrasTags.WEEK_BAR + it, useUnmergedTree = true).getBoundsInRoot().let { b -> b.bottom - b.top } }
        assertEquals(listOf(46.dp, 26.dp, 6.dp, 26.dp, 6.dp, 6.dp, 6.dp), heights)
        // 各列底对齐、等宽，间距 8（底板内边距 14）。
        val bars = (0 until 7).map { onNodeWithTag(TodayExtrasTags.WEEK_BAR + it, useUnmergedTree = true).getBoundsInRoot() }
        assertEquals(1, bars.map { it.bottom }.distinct().size)
        val width = bars[0].right - bars[0].left
        // 测试窗口密度 1：列宽按像素取整，差 1 以内。
        assertTrue(bars.all { kotlin.math.abs(((it.right - it.left) - width).value) <= 1f })
        assertEquals(8f, (bars[1].left - bars[0].right).value, 1f)
        assertEquals((884f - 28f - 6 * 8f) / 7f, width.value, 1f)
        // 读屏：每列一句「今天 2 个任务到期」；标题今天 / 明天 / 周日（2027-01-17 是周日）。
        val description = onNodeWithTag(TodayExtrasTags.WEEK_COLUMN + 0).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
        assertEquals(listOf("今天 2 个任务到期"), description)
        val sunday = onNodeWithTag(TodayExtrasTags.WEEK_COLUMN + 2).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
        assertEquals(listOf("周日 0 个任务到期"), sunday)
    }

    @Test
    fun weekStripPanelIsAsTallAsMac() = runDesktopComposeUiTest(940, 300) {
        val days = TodayPlan.week(TodaySample.styleTasks, TodaySample.now, TodaySample.zone)
        show { TodayWeekStrip(days, Modifier.width(884.dp)) }
        // today-full-1300-light：小标题行 16 + 8 + 底板 110（14 + 13 + 5 + 46 + 5 + 13 + 14）。
        val strip = onNodeWithTag(TodayExtrasTags.WEEK).getBoundsInRoot()
        assertEquals(134f, (strip.bottom - strip.top).value, 0.5f)
    }

    // MARK: - 灵感

    @Test
    fun ideasCardShowsThreeRowsAndTheRest() = runDesktopComposeUiTest(400, 600) {
        var opened = 0
        show { TodayIdeasCard(TodaySample.ideas, TodaySample.now, onAdd = { true }, modifier = Modifier.width(340.dp), onOpen = { opened++ }) }
        onNodeWithText("灵感").assertExists()
        onNodeWithText("4").assertExists()
        for (i in 1..3) onNodeWithTag(TodayExtrasTags.IDEA_ROW + "i$i").assertExists()
        onNodeWithTag(TodayExtrasTags.IDEA_ROW + "i4").assertDoesNotExist()
        onNodeWithText("1小时前").assertExists()
        onNodeWithText("3小时前").assertExists()
        onNodeWithTag(TodayExtrasTags.IDEAS_MORE).assertExists()
        onNodeWithText("还有 1 条").performClick()
        onNodeWithTag(TodayExtrasTags.IDEA_ROW + "i2").performClick()
        onNodeWithTag(TodayExtrasTags.IDEAS_ALL).performClick()
        assertEquals(3, opened)
        // 行高与 Mac 相同：48 高的输入行，灵感卡片 62（12 + 18 + 4 + 15.32 + 12，按像素取整）、间距 10。
        val composer = onNodeWithTag(TodayExtrasTags.IDEAS_FIELD).getBoundsInRoot()
        val first = onNodeWithTag(TodayExtrasTags.IDEA_ROW + "i1").getBoundsInRoot()
        val second = onNodeWithTag(TodayExtrasTags.IDEA_ROW + "i2").getBoundsInRoot()
        assertEquals(62f, (first.bottom - first.top).value, 0.5f)
        assertEquals(10f, (second.top - first.bottom).value, 0.5f)
        assertTrue(composer.bottom < first.top)
    }

    @Test
    fun ideasCardWithoutOpenAndFewIdeas() = runDesktopComposeUiTest(400, 400) {
        show { TodayIdeasCard(TodaySample.ideas.take(3), TodaySample.now, onAdd = { true }, modifier = Modifier.width(340.dp)) }
        onNodeWithTag(TodayExtrasTags.IDEAS_ALL).assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.IDEAS_MORE).assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.IDEA_ROW + "i1").performClick() // 没有 onOpen 时点按不出错
    }

    @Test
    fun emptyIdeasHideTheCount() = runDesktopComposeUiTest(400, 300) {
        show { TodayIdeasCard(emptyList(), TodaySample.now, onAdd = { true }, modifier = Modifier.width(340.dp), onOpen = {}) }
        onNodeWithText("灵感").assertExists()
        onNodeWithText("0").assertDoesNotExist()
    }

    @Test
    fun composerAddsTrimmedTextOnEnterAndClears() = runDesktopComposeUiTest(400, 400) {
        val added = mutableListOf<String>()
        show { TodayIdeasCard(emptyList(), TodaySample.now, onAdd = { added += it; true }, modifier = Modifier.width(340.dp)) }
        val field = onNodeWithTag(TodayExtrasTags.IDEAS_FIELD)
        onNodeWithTag(TodayExtrasTags.IDEAS_SAVE).assertDoesNotExist()
        field.performClick()
        field.performTextInput("   ")
        waitForIdle()
        // 只有空白：没有保存按钮，回车不添加。
        onNodeWithTag(TodayExtrasTags.IDEAS_SAVE).assertDoesNotExist()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(emptyList(), added)
        field.performTextInput(" 想法一 ")
        waitForIdle()
        onNodeWithTag(TodayExtrasTags.IDEAS_SAVE).assertExists()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("想法一"), added)
        onNodeWithTag(TodayExtrasTags.IDEAS_SAVE).assertDoesNotExist()
        onNodeWithText("记下一个想法，按回车保存").assertExists()
        field.performTextInput("想法二")
        waitForIdle()
        onNodeWithTag(TodayExtrasTags.IDEAS_SAVE).performClick()
        waitForIdle()
        assertEquals(listOf("想法一", "想法二"), added)
    }

    /** 写入失败（数据库忙、磁盘错误）：不波及窗口，输入的文字留着，能再试；写入中再按回车不会重复添加。 */
    @Test
    fun composerKeepsTheTextUntilTheWriteSucceeds() = runDesktopComposeUiTest(400, 400) {
        val attempts = mutableListOf<String>()
        var outcome = kotlinx.coroutines.CompletableDeferred<Boolean>()
        show { TodayIdeasCard(emptyList(), TodaySample.now, onAdd = { attempts += it; outcome.await() }, modifier = Modifier.width(340.dp)) }
        val field = onNodeWithTag(TodayExtrasTags.IDEAS_FIELD)
        field.performClick()
        field.performTextInput("想法")
        field.performKeyInput { pressKey(Key.Enter) }
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("想法"), attempts)
        outcome.completeExceptionally(IllegalStateException("database is locked"))
        waitForIdle()
        field.assertTextContains("想法")

        outcome = kotlinx.coroutines.CompletableDeferred(true)
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("想法", "想法"), attempts)
        onNodeWithText("记下一个想法，按回车保存").assertExists()
        onNodeWithTag(TodayExtrasTags.IDEAS_SAVE).assertDoesNotExist()
    }

    @Test
    fun ideaTimesUseTheTruncatingRelativeTime() = runDesktopComposeUiTest(400, 400) {
        val now = TodaySample.now
        val ideas = listOf(
            CaptureStore.Idea("a", "将来的", now.plusSeconds(600), null),
            CaptureStore.Idea("b", "89 分钟前", now.minusSeconds(89 * 60), null),
            CaptureStore.Idea("c", "没有时间", null, null),
        )
        show { TodayIdeasCard(ideas, now, onAdd = { true }, modifier = Modifier.width(340.dp)) }
        onNodeWithText("现在").assertExists()
        onNodeWithText("1小时前").assertExists()
        // 没有创建时间的只有正文一行。
        val row = onNodeWithTag(TodayExtrasTags.IDEA_ROW + "c").getBoundsInRoot()
        assertEquals(42f, (row.bottom - row.top).value, 0.5f)
    }

    // MARK: - Lifi

    private class Recorder {
        var plans = 0
        var stops = 0
        var opens = 0
        val answers = mutableListOf<Pair<String, LifiApproval>>()

        fun actions(canStart: Boolean = true, open: Boolean = true) = TodayLifiActions(
            canStart = canStart,
            plan = { plans++ },
            stop = { stops++ },
            resolve = { id, answer -> answers += id to answer },
            openLifi = if (open) ({ opens++ }) else null,
        )
    }

    @Test
    fun introPlansTodayAndDisablesWhileBusy() = runDesktopComposeUiTest(400, 300) {
        val recorder = Recorder()
        show { TodayLifiCard(null, recorder.actions(), Modifier.width(340.dp)) }
        onNodeWithText("Lifi 今日建议").assertExists()
        // Windows 平台覆盖：不提日程（A8=b）。
        onNodeWithText("让 Lifi 根据进行中的任务和今天的习惯，排一个今天的做事顺序。").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_OPEN).assertDoesNotExist()
        onNodeWithText("Lifi 正在回答其他问题").assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.LIFI_PLAN).performClick()
        assertEquals(1, recorder.plans)
    }

    @Test
    fun introPlanIsDisabledWhenLifiIsBusy() = runDesktopComposeUiTest(400, 300) {
        val recorder = Recorder()
        show { TodayLifiCard(null, recorder.actions(canStart = false), Modifier.width(340.dp)) }
        onNodeWithTag(TodayExtrasTags.LIFI_PLAN).assertIsNotEnabled()
        onNodeWithText("Lifi 正在回答其他问题").assertExists()
    }

    @Test
    fun doneShowsReplyProposalsAndReplan() = runDesktopComposeUiTest(400, 500) {
        val recorder = Recorder()
        show { TodayLifiCard(TodaySample.brief("full-1300-light"), recorder.actions(), Modifier.width(340.dp)) }
        onNodeWithText("09:00").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_OPEN).performClick()
        assertEquals(1, recorder.opens)
        val reply = onNodeWithTag(TodayExtrasTags.LIFI_REPLY, useUnmergedTree = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
        assertEquals("建议顺序\n1. 先处理示例任务 C：已经逾期一天。\n2. 示例讨论之后做今晚到期的示例。\n• 下午集中处理示例任务 B", reply)
        onNodeWithText("Lifi 提出了 1 条任务或习惯，可以在 Lifi 中添加").assertExists()
        onNodeWithText("Lifi 这次没有给出建议。").assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.LIFI_EXPAND).assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.LIFI_REPLAN).performClick()
        assertEquals(1, recorder.plans)
    }

    @Test
    fun doneWithoutAnythingSaysSoAndReplanFollowsCanStart() = runDesktopComposeUiTest(400, 300) {
        val brief = TodayLifiBrief(TodayLifiBrief.Phase.Done, "", 0, TodaySample.now)
        show { TodayLifiCard(brief, Recorder().actions(canStart = false, open = false), Modifier.width(340.dp)) }
        onNodeWithText("Lifi 这次没有给出建议。").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_REPLAN).assertIsNotEnabled()
        // 没有 openLifi 时不显示「在 Lifi 中继续」，时间照常。
        onNodeWithTag(TodayExtrasTags.LIFI_OPEN).assertDoesNotExist()
        onNodeWithText("09:00").assertExists()
    }

    @Test
    fun approvalOffersReadChoicesOnlyForReadRequests() = runDesktopComposeUiTest(400, 400) {
        val recorder = Recorder()
        show { TodayLifiCard(TodaySample.brief("full-1300-dark"), recorder.actions(), Modifier.width(340.dp)) }
        onNodeWithText("允许读取任务列表？").assertExists()
        onNodeWithText("为了回答你的问题，Lifi 需要查看相关内容。").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_ONCE).performClick()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_SESSION).performClick()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_ALWAYS).performClick()
        onNodeWithTag(TodayExtrasTags.LIFI_DENY).performClick()
        assertEquals(
            listOf("a" to LifiApproval.ONCE, "a" to LifiApproval.SESSION, "a" to LifiApproval.ALWAYS, "a" to LifiApproval.DENY),
            recorder.answers,
        )
    }

    @Test
    fun forcedReadOffersNoPersistentOptions() = runDesktopComposeUiTest(400, 300) {
        val brief = TodayLifiBrief(
            TodayLifiBrief.Phase.AwaitingApproval(TodayLifiBrief.Approval("r", "允许读取任务列表？", "", isRead = true, canRemember = false)),
            reply = "", proposals = 0, date = TodaySample.now,
        )
        val recorder = Recorder()
        show { TodayLifiCard(brief, recorder.actions(), Modifier.width(340.dp)) }
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_SESSION).assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_ALWAYS).assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_ONCE).performClick()
        onNodeWithTag(TodayExtrasTags.LIFI_DENY).performClick()
        assertEquals(listOf("r" to LifiApproval.ONCE, "r" to LifiApproval.DENY), recorder.answers)
    }

    @Test
    fun writeApprovalOnlyAllowsOnceOrDeny() = runDesktopComposeUiTest(400, 300) {
        val brief = TodayLifiBrief(
            TodayLifiBrief.Phase.AwaitingApproval(TodayLifiBrief.Approval("w", "添加任务？", "", isRead = false)),
            reply = "", proposals = 0, date = TodaySample.now,
        )
        show { TodayLifiCard(brief, Recorder().actions(), Modifier.width(340.dp)) }
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_ONCE).assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_DENY).assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_SESSION).assertDoesNotExist()
        onNodeWithTag(TodayExtrasTags.LIFI_ALLOW_ALWAYS).assertDoesNotExist()
    }

    @Test
    fun runningShowsStatusAndStops() = runDesktopComposeUiTest(400, 300) {
        // 不定进度环一直在动：手动推进时钟，避免等待空闲。
        mainClock.autoAdvance = false
        val recorder = Recorder()
        show { TodayLifiCard(TodaySample.brief("full-720-light"), recorder.actions(), Modifier.width(340.dp)) }
        mainClock.advanceTimeByFrame()
        onNodeWithText("好的，我先看看你今天的任务。").assertExists()
        onNodeWithText("Lifi 正在思考…").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_PROGRESS).assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_STOP).performClick()
        mainClock.advanceTimeByFrame()
        assertEquals(1, recorder.stops)
    }

    @Test
    fun failedShowsErrorAndRetry() = runDesktopComposeUiTest(400, 300) {
        val recorder = Recorder()
        show { TodayLifiCard(TodaySample.failedBrief, recorder.actions(), Modifier.width(340.dp)) }
        onNodeWithText("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_RETRY).assertIsEnabled().performClick()
        assertEquals(1, recorder.plans)
    }

    /** 第 8 行以硬换行结束、后面还有内容时要补画「…」（Skia 这时不画）；软折行、正好 8 行时不补。 */
    @Test
    fun hardBreakAfterTheEighthLineNeedsItsOwnEllipsis() = runDesktopComposeUiTest(100, 100) {
        lateinit var measurer: androidx.compose.ui.text.TextMeasurer
        setContent { measurer = androidx.compose.ui.text.rememberTextMeasurer() }
        fun ends(text: String, width: Int) =
            endsWithHardBreak(measurer.measure(text, constraints = androidx.compose.ui.unit.Constraints(maxWidth = width)), 7)
        val eight = (1..8).joinToString("\n") { "第 $it 行" }
        assertTrue(ends(TodaySample.longReply, 1_000))
        assertTrue(ends("$eight\n第 9 行", 1_000))
        assertFalse(ends(eight, 1_000))
        assertFalse(ends("很长的一段话".repeat(60), 300))
        // 前面有软折行时按排出来的行数算，不按硬换行数：6 行 + 空行 + 1 行 = 第 8 行末尾是硬换行。
        val paragraph = "字".repeat(6)
        val oneLine = measurer.measure(paragraph).size.width
        assertTrue(ends(paragraph.repeat(6) + "\n\n末行\n再一行", oneLine))
    }

    /** 各帧的卡片高度（px，密度 1）：[times] 是毫秒，[beforeFrame] 在画那一帧之前执行；动效开着。 */
    private fun cardHeights(
        times: List<Long>,
        brief: () -> TodayLifiBrief,
        width: () -> Int = { 340 },
        modifier: Modifier = Modifier,
        beforeFrame: (Int) -> Unit = {},
    ): List<Int> {
        var height = 0
        val scene = ImageComposeScene(940, 700) {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = false) {
                TodayLifiCard(brief(), Recorder().actions(), modifier.width(width().dp).onPlaced { height = it.size.height })
            }
        }
        try {
            return times.mapIndexed { index, time ->
                beforeFrame(index)
                Snapshot.sendApplyNotifications()
                scene.render(time * 1_000_000L).close()
                height
            }
        } finally {
            scene.close()
        }
    }

    /** 折叠时的卡片高：小标题 16 + 8，内边距 16 × 2，正文 8 × 19 − 3 = 149（密度 1 时首尾收回 1.5 各取整），6 +「展开」，12 +「重新安排」20。 */
    private val collapsedCard = 16 + 8 + 32 + (149 - 1) + 6 + 13 + 12 + 20

    /**
     * 第一帧就有「展开」（离屏截图只渲染两帧；Mac `today-full-long-scrolled`），之后高度不再变——硬换行和软折行的回复都一样，
     * 动效开着时也没有 200 ms 的补长。
     */
    @Test
    fun longReplyShowsExpandOnTheFirstFrame() {
        for (brief in listOf(TodaySample.longBrief, TodaySample.wrappedBrief)) {
            val heights = cardHeights(listOf(0, 16, 50, 100, 600), { brief })
            assertEquals(1, heights.distinct().size, "$heights")
            assertEquals(collapsedCard.toFloat(), heights.first().toFloat(), 2f)
        }
    }

    /** 卡片换到另一栏（340 → 884 → 340）：当帧就是新宽度下的高度，「展开」随之去掉 / 出现，不播放动画。 */
    @Test
    fun changingColumnsUpdatesTheReplyInTheSameFrame() {
        var width by mutableStateOf(340)
        val heights = cardHeights(
            listOf(0, 16, 600, 616, 632, 700, 1_200, 1_216, 1_232, 1_300, 1_800),
            { TodaySample.wrappedBrief }, { width },
            beforeFrame = { if (it == 3) width = 884 else if (it == 7) width = 340 },
        )
        val narrow = heights.first()
        val wide = cardHeights(listOf(0, 600), { TodaySample.wrappedBrief }, { 884 }).last()
        // 884 宽时正好 8 行（4 段 × 2 行），只少「展开」一行（6 + 13）。
        assertEquals(narrow - 19, wide)
        assertEquals(List(3) { narrow } + List(4) { wide } + List(4) { narrow }, heights)
    }

    /** 固有高度（`TodayColumns` 用它预估卡片放哪一栏）与实际高度相同，包括「展开」那一行。 */
    @Test
    fun replyIntrinsicHeightMatchesTheMeasuredHeight() {
        for (brief in listOf(TodaySample.longBrief, TodaySample.wrappedBrief)) for (width in listOf(340, 884)) {
            var intrinsic = 0
            val measured = cardHeights(listOf(0), { brief }, { width }, modifier = Modifier.layout { measurable, constraints ->
                intrinsic = measurable.minIntrinsicHeight(width)
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }).single()
            assertEquals(measured, intrinsic, "$width")
        }
    }

    /** 换成另一段回复（重新安排后逐字到达）：高度直接生效，不播放动画。 */
    @Test
    fun changingTheReplyDoesNotAnimate() {
        var brief by mutableStateOf(TodaySample.brief("full-1300-light")!!.copy(proposals = 0))
        val heights = cardHeights(listOf(0, 600, 616, 632, 1_200), { brief }, beforeFrame = { if (it == 2) brief = TodaySample.wrappedBrief })
        assertEquals(heights[0], heights[1])
        assertEquals(List(3) { heights.last() }, heights.drop(2))
        assertTrue(heights.last() > heights.first())
    }

    /** 只靠软折行超出 8 行的一段长回复逐字到达：每来一块，「展开」都留着，折叠的卡片高度一帧也不变。 */
    @Test
    fun streamingALongParagraphKeepsTheCollapsedHeight() {
        var reply by mutableStateOf("示例".repeat(200))
        val heights = cardHeights(
            (0..9).map { it * 16L },
            { TodayLifiBrief(TodayLifiBrief.Phase.Done, reply, proposals = 0, date = TodaySample.now) },
            beforeFrame = { if (it in listOf(2, 4, 6)) reply += "，再来一块" },
        )
        assertEquals(List(10) { heights.first() }, heights)
        assertEquals(collapsedCard.toFloat(), heights.first().toFloat(), 2f)
    }

    /** 只有点「展开」「收起」有 0.2 s 的动画（TodayExtras.swift:663）；结束后高度与直接排出来的相同。 */
    @Test
    fun togglingTheReplyAnimatesTheHeight() = runDesktopComposeUiTest(400, 900) {
        mainClock.autoAdvance = false
        var height = 0
        setContent {
            CompositionLocalProvider(LocalClock provides TodaySample.clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = false) {
                    TodayLifiCard(TodaySample.wrappedBrief, Recorder().actions(), Modifier.width(340.dp).onPlaced { height = it.size.height })
                }
            }
        }
        fun settle() = mainClock.advanceTimeBy(600)
        fun record(frames: Int) = (0 until frames).map { mainClock.advanceTimeByFrame(); waitForIdle(); height }
        settle()
        val collapsed = height
        onNodeWithTag(TodayExtrasTags.LIFI_EXPAND).performClick()
        val opening = record(8)
        settle()
        val expanded = height
        assertTrue(expanded > collapsed + 19)
        assertEquals(opening.sorted(), opening)
        assertTrue(opening.any { it in (collapsed + 1) until expanded }, "$opening")
        onNodeWithText("收起").performClick()
        val closing = record(30)
        assertEquals(closing.sortedDescending(), closing)
        assertTrue(closing.any { it in (collapsed + 1) until expanded }, "$closing")
        assertEquals(collapsed, closing.last())
    }

    /**
     * 展开状态属于整张卡片（Mac `TodayLifiCard` 的 `@State`）：「重新安排」后回复先变空、再逐字到达，仍是展开的；
     * 展开着时短回复也显示「收起」（TodayExtras.swift:662）。
     */
    @Test
    fun replanningKeepsTheReplyExpanded() = runDesktopComposeUiTest(400, 900) {
        var brief by mutableStateOf(TodaySample.longBrief)
        show { TodayLifiCard(brief, Recorder().actions(), Modifier.width(340.dp)) }
        onNodeWithText("展开").performClick()
        waitForIdle()
        onNodeWithText("收起").assertExists()

        brief = TodayLifiBrief(TodayLifiBrief.Phase.Running(null), "", 0, TodaySample.now)
        waitForIdle()
        onNodeWithTag(TodayExtrasTags.LIFI_EXPAND).assertDoesNotExist()
        brief = brief.copy(reply = "1. 先处理示例任务 C")
        waitForIdle()
        onNodeWithText("收起").assertExists()
        brief = TodaySample.longBrief
        waitForIdle()
        onNodeWithText("收起").performClick()
        waitForIdle()
        onNodeWithText("展开").assertExists()
    }

    /** 软折行的回复也能展开、收起；放得下（884 宽）时没有「展开」。 */
    @Test
    fun wrappedReplyOffersExpandOnlyWhereItOverflows() = runDesktopComposeUiTest(940, 900) {
        var width by mutableStateOf(340)
        show { TodayLifiCard(TodaySample.wrappedBrief, Recorder().actions(), Modifier.width(width.dp)) }
        onNodeWithText("展开").assertExists()
        width = 884
        waitForIdle()
        onNodeWithTag(TodayExtrasTags.LIFI_EXPAND).assertDoesNotExist()
        width = 340
        waitForIdle()
        onNodeWithText("展开").performClick()
        waitForIdle()
        onNodeWithText("收起").assertExists()
        val reply = onNodeWithTag(TodayExtrasTags.LIFI_REPLY).getBoundsInRoot()
        assertTrue((reply.bottom - reply.top).value > 149f + 19f)
    }

    @Test
    fun longReplyCollapsesToEightLines() = runDesktopComposeUiTest(400, 700) {
        show { TodayLifiCard(TodaySample.longBrief, Recorder().actions(), Modifier.width(340.dp)) }
        val collapsed = onNodeWithTag(TodayExtrasTags.LIFI_REPLY).getBoundsInRoot()
        // 8 行 × 19 − 3（首行上、末行下不加行距）。
        assertEquals(149f, (collapsed.bottom - collapsed.top).value, 1f)
        onNodeWithText("展开").performClick()
        waitForIdle()
        onNodeWithText("收起").assertExists()
        val expanded = onNodeWithTag(TodayExtrasTags.LIFI_REPLY).getBoundsInRoot()
        assertEquals(14 * 19f - 3f, (expanded.bottom - expanded.top).value, 1f)
        onNodeWithText("收起").performClick()
        waitForIdle()
        onNodeWithText("展开").assertExists()
    }

    /** 未配置时的真实路径（gaps §1.4）：「安排今天」→ 失败 +「重试」，头部出现发起时间。 */
    @Test
    fun notConfiguredSourceFailsLikeMac() = runDesktopComposeUiTest(400, 300) {
        val source = NotConfiguredLifiSource(clock = { TodaySample.now })
        show {
            val brief by source.brief.collectAsState()
            val canSend by source.canSend.collectAsState()
            val actions = TodayLifiActions.from(source, canSend, openLifi = {}, now = { TodaySample.now }, zone = { TodaySample.zone })!!
            TodayLifiCard(TodayLifiBrief.forToday(brief, TodaySample.now, TodaySample.zone), actions, Modifier.width(340.dp))
        }
        onNodeWithTag(TodayExtrasTags.LIFI_PLAN).performClick()
        waitForIdle()
        onNodeWithTag(TodayExtrasTags.LIFI_ERROR).assertExists()
        onNodeWithText("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key").assertExists()
        onNodeWithText("09:00").assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_OPEN).assertExists()
        onNodeWithTag(TodayExtrasTags.LIFI_RETRY).performClick()
        waitForIdle()
        // 重试又开一轮（仍失败）。
        assertIs<TodayLifiBrief.Phase.Failed>(source.brief.value?.phase)
        assertEquals(4, source.state.value.messages.size)
    }

    @Test
    fun englishLabelsComeFromTheStringTable() = runDesktopComposeUiTest(400, 500) {
        Strings.language = AppLanguage.EN
        show { TodayLifiCard(TodaySample.brief("full-1300-light"), Recorder().actions(), Modifier.width(340.dp)) }
        onNodeWithText("Lifi's plan for today").assertExists()
        onNodeWithText("Continue in Lifi").assertExists()
        onNodeWithText("Lifi suggested 1 tasks or habits. Add them in Lifi").assertExists()
        onNodeWithText("Plan again").assertExists()
    }

    /** 失败文字也按语言显示（自检图 `en/frame-today-lifi-failed-*`）。 */
    @Test
    fun failedMessageFollowsTheLanguage() = runDesktopComposeUiTest(400, 300) {
        Strings.language = AppLanguage.EN
        show { TodayLifiCard(TodaySample.failedBrief, Recorder().actions(), Modifier.width(340.dp)) }
        onNodeWithText("First enable Lifi in “Settings → Lifi AI” and fill in the service address, model and API key").assertExists()
    }

    // MARK: - 回复的链接

    @Test
    fun replyLinksAreOnlyOpenableUrls() {
        val text = lifiReplyText(LifiMarkdown.runs("见 [官网](https://example.com/路径) 和 [脚本](javascript:alert(1)) 以及 **粗**"), Color.Red)
        assertEquals("见 官网 和 脚本 以及 粗", text.text)
        val links = text.getLinkAnnotations(0, text.length).map { it.item }
        assertEquals(1, links.size)
        val url = assertIs<LinkAnnotation.Url>(links.single())
        assertEquals("https://example.com/%E8%B7%AF%E5%BE%84", url.url)
        assertEquals(Color.Red, url.styles?.style?.color)
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("粗", text.text.substring(bold.start, bold.end))
    }

    @Test
    fun safeLinkHandlerRefusesOtherSchemes() {
        val opened = mutableListOf<String>()
        val handler = SafeLinkHandler { opened += it }
        handler.openUri("file:///C:/Windows/System32/calc.exe")
        handler.openUri("javascript:alert(1)")
        handler.openUri("ms-settings:privacy")
        handler.openUri("https://example.com/路径")
        handler.openUri("mailto:someone@example.com")
        assertEquals(listOf("https://example.com/%E8%B7%AF%E5%BE%84", "mailto:someone@example.com"), opened)
    }

    // MARK: - 自检图

    /**
     * Lifi 几种状态的自检图（Mac 没有单独的参考图；running 在 `today-full-720-light` 里被画布截掉，failed 和软折行的长回复没有截图）。
     * 宽 340 = 右栏宽（TodayView.swift:338）。
     */
    @Test
    fun rendersLifiStates() {
        val cases = listOf(
            Triple("frame-today-lifi-running", 230) { TodaySample.brief("full-720-light") },
            Triple("frame-today-lifi-approval", 230) { TodaySample.brief("full-1300-dark") },
            Triple("frame-today-lifi-failed", 230) { TodaySample.failedBrief },
            Triple("frame-today-lifi-wrapped", 300) { TodaySample.wrappedBrief },
        )
        for ((name, height, brief) in cases) {
            val files = ReferenceShots.renderAll(name, 372, height, clock = TodaySample.clock) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg).padding(16.dp)) {
                    // 在渲染里取：失败文字按当时的语言生成。
                    TodayLifiCard(brief(), TodaySample.lifiActions, Modifier.width(340.dp))
                }
            }
            assertEquals(4, files.size)
            files.forEach { assertTrue(Files.size(it) > 0) }
        }
    }

    /**
     * 与 `today-full-1300-{light,dark}` 对照用的自检图：7 天条、灵感、Lifi 放在参考图里的同一位置（左栏 x 24 宽 884、
     * 小标题行 y 107；右栏 x 936 宽 340，灵感 y 605、Lifi y 938），浅色 Lifi 完成、深色等待确认，其余部分空白。
     */
    @Test
    fun rendersExtrasAtReferencePositions() {
        val days = TodayPlan.week(TodaySample.styleTasks, TodaySample.now, TodaySample.zone)
        for (dark in listOf(false, true)) {
            val files = ReferenceShots.renderAll("frame-today-extras", 1300, 1100, clock = TodaySample.clock, schemes = listOf(dark)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                        TodayWeekStrip(days, Modifier.offset(24.dp, 107.dp).width(884.dp))
                        Column(Modifier.offset(936.dp, 605.dp).width(340.dp)) {
                            TodayIdeasCard(TodaySample.ideas, TodaySample.now, onAdd = { true }, onOpen = {})
                        }
                        TodayLifiCard(
                            TodaySample.brief(if (dark) "full-1300-dark" else "full-1300-light"),
                            TodaySample.lifiActions,
                            Modifier.offset(936.dp, 938.dp).width(340.dp),
                        )
                    }
                }
            }
            assertEquals(2, files.size)
        }
    }
}
