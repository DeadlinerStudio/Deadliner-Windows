package com.deadliner.windows.ui.brief

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.DailyBriefContent
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.platform.SessionEvents
import com.deadliner.windows.platform.isWindows
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.today.TodaySample
import org.junit.Rule
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 每日概览（S5）：内容（两组、空状态、排序与过滤、行内间距、按钮）、窗口按键、位置与带到前面的判定、与 AppModel 的接线，
 * 以及自检图 `frame-daily-brief-{light,dark}`、`frame-daily-brief-empty-{light,dark}`（参考图里没有这个弹窗，D9）。
 */
@OptIn(ExperimentalTestApi::class)
class DailyBriefContentTest {
    @get:Rule
    val formats = PinnedSystemFormats()

    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        DailyBriefPlacement.reset()
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        DailyBriefPlacement.reset()
    }

    @Composable
    private fun Themed(dark: Boolean = false, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides BriefSample.clock) {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true, content = content)
        }
    }

    @Composable
    private fun Brief(content: DailyBriefContent, onOpenApp: () -> Unit = {}, onDismiss: () -> Unit = {}) {
        Box(Modifier.size(DailyBriefMetrics.WIDTH.dp, DailyBriefMetrics.HEIGHT.dp)) {
            DailyBriefView(content, onOpenApp, onDismiss)
        }
    }

    private val SemanticsNodeInteraction.left: Dp get() = getBoundsInRoot().left
    private val SemanticsNodeInteraction.right: Dp get() = getBoundsInRoot().right
    private val SemanticsNodeInteraction.top: Dp get() = getBoundsInRoot().top
    private val SemanticsNodeInteraction.bottom: Dp get() = getBoundsInRoot().bottom

    // MARK: - 内容

    /** 正在进行：只要进行中且已开始的，按截止升序、无截止在后（Mac `TodayPlan.ongoing`，TodayView.swift:62-67）；状态与剩余时间。 */
    @Test
    fun ongoingTasksAreFilteredSortedAndLabelled() {
        val content = BriefSample.content()
        assertEquals(listOf("overdue", "soon", "long", "later", "noDue"), content.tasks.map { it.task.id })
        assertEquals(
            listOf(IndicatorStatus.PASSED, IndicatorStatus.NEAR, IndicatorStatus.UNDERGO, IndicatorStatus.UNDERGO, IndicatorStatus.UNDERGO),
            content.tasks.map { it.status },
        )
        // 中英文均按 detailed: false 保留最大单位。
        assertEquals(listOf("已逾期 1天", "5小时", "2天", "3天", ""), content.tasks.map { it.remaining })
        assertEquals(listOf("1/1", "500/2000ml", "2/3"), content.habits.map { it.progress })
        assertEquals("12月8日 星期二", content.date)

        Strings.language = AppLanguage.EN
        val english = BriefSample.content()
        assertEquals(listOf("Overdue by 1d", "5h", "2d", "3d", ""), english.tasks.map { it.remaining })
        assertEquals("Tuesday, Dec 8", english.date)
    }

    @Test
    fun rendersBothGroupsWithCountsAndRows() = runDesktopComposeUiTest(400, 480) {
        val content = BriefSample.content()
        setContent { Themed { Brief(content) } }
        onNodeWithText("今日概览").assertExists()
        onNodeWithText("12月8日 星期二").assertExists()
        onNodeWithText("正在进行的任务").assertExists()
        onNodeWithText("今天的习惯").assertExists()
        onNodeWithText("5").assertExists() // 任务数
        onNodeWithText("3").assertExists() // 习惯数
        assertEquals(5, onAllNodesWithTag(DailyBriefTags.TASK_ROW).fetchSemanticsNodes().size)
        assertEquals(3, onAllNodesWithTag(DailyBriefTags.HABIT_ROW).fetchSemanticsNodes().size)
        onNodeWithText("已逾期 1天").assertExists()
        onNodeWithText("500/2000ml").assertExists()
        // 尚未开始、已完成的任务不出现。
        assertTrue(onAllNodesWithText(BriefSample.title("notYet")).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText(BriefSample.title("done")).fetchSemanticsNodes().isEmpty())
        // 有内容时不显示空状态。
        assertTrue(onAllNodesWithText("没有进行中的任务").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("今天没有要打卡的习惯").fetchSemanticsNodes().isEmpty())
    }

    /** 两组都空：各自的空状态文字（习惯用「今天没有要打卡的习惯」，与「今天」页不同，A48），数量为 0，没有底块。 */
    @Test
    fun emptyGroupsShowTheirEmptyStates() = runDesktopComposeUiTest(400, 480) {
        setContent { Themed { Brief(BriefSample.empty()) } }
        onNodeWithText("没有进行中的任务").assertExists()
        onNodeWithText("今天没有要打卡的习惯").assertExists()
        assertEquals(2, onAllNodesWithText("0").fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithTag(DailyBriefTags.TASK_BLOCK).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag(DailyBriefTags.HABIT_BLOCK).fetchSemanticsNodes().isEmpty())
    }

    /**
     * 版式（DailyBrief.swift:97-145）：四周 20；组底块占满内容宽 360；标题到右侧文字正好 24（`HStack(spacing: 8)` +
     * `Spacer(minLength: 8)`），超长标题省略；按钮行贴右下（普通按钮在左、默认按钮在右）。
     */
    @Test
    fun layoutFollowsTheMacMetrics() = runDesktopComposeUiTest(400, 480) {
        setContent { Themed { Brief(BriefSample.content()) } }
        val title = onNodeWithText("今日概览")
        assertEquals(20.dp, title.left)
        assertEquals(20.dp, title.top)
        val block = onNodeWithTag(DailyBriefTags.TASK_BLOCK)
        assertEquals(20.dp, block.left)
        assertEquals(380.dp, block.right)
        val longTitle = onNodeWithText(BriefSample.title("long"))
        val trailing = onNodeWithText("2天")
        assertEquals(24f, (trailing.left - longTitle.right).value, 0.01f)
        assertEquals(380.dp - 12.dp, trailing.right)
        val dismiss = onNodeWithText("知道了")
        val open = onNodeWithText("打开 Deadliner")
        assertEquals(380.dp, dismiss.right)
        assertEquals(460.dp, dismiss.bottom)
        assertTrue(open.right < dismiss.left)
        assertEquals(8f, (dismiss.left - open.right).value, 0.01f)
    }

    /**
     * 竖直位置与字体回退无关（中文的 callout 一行曾是 15.5）：照 Mac 在 2x 下量到的位置——标题 20.5、日期 15、第一组标题 71.5、
     * 行 107.5 起每行 15、间隔 22，第二组标题 238.5、习惯行 274.5 起；圈的框 14 宽，名称从 54 起（DailyBrief.swift:97-145）。
     */
    @Test
    fun rowsKeepTheMacPitchInBothLanguages() {
        for (language in listOf(AppLanguage.ZH_HANS, AppLanguage.EN)) {
            Strings.language = language
            runDesktopComposeUiTest(800, 960) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f)) { Themed { Brief(BriefSample.content()) } }
                }
                fun rows(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.boundsInRoot.top / 2 to it.boundsInRoot.height / 2 }
                assertEquals(List(5) { 107.5f + 22 * it to 15f }, rows(DailyBriefTags.TASK_ROW), "$language tasks")
                assertEquals(List(3) { 274.5f + 22 * it to 15f }, rows(DailyBriefTags.HABIT_ROW), "$language habits")
                val name = onNodeWithText(BriefSample.title("h1")).fetchSemanticsNode().boundsInRoot
                assertEquals(54f, name.left / 2, "$language habit name")
            }
        }
    }

    /** 空状态一行也是 15 高：第二组标题的顶边在第一组空状态的顶边下方 15 + 16。 */
    @Test
    fun emptyStateLinesAreFifteenTall() = runDesktopComposeUiTest(800, 960) {
        setContent { CompositionLocalProvider(LocalDensity provides Density(2f)) { Themed { Brief(BriefSample.empty()) } } }
        val first = onNodeWithText("没有进行中的任务").fetchSemanticsNode().boundsInRoot
        val second = onNodeWithText("今天的习惯").fetchSemanticsNode().boundsInRoot
        assertEquals(15f + 16f, (second.top - first.top) / 2)
    }

    /** 「始终显示滚动条」时内容让出 12 宽的滚动条位置（C13）。 */
    @Test
    fun alwaysVisibleScrollbarsReserveTheGutter() = runDesktopComposeUiTest(400, 480) {
        val saved = PlatformScrollbars.alwaysVisible
        PlatformScrollbars.alwaysVisible = true
        try {
            setContent { Themed { Brief(BriefSample.content()) } }
            assertEquals(368.dp, onNodeWithTag(DailyBriefTags.TASK_BLOCK).right)
        } finally {
            PlatformScrollbars.alwaysVisible = saved
        }
    }

    @Test
    fun buttonsCallTheirActions() = runDesktopComposeUiTest(400, 480) {
        val log = mutableListOf<String>()
        setContent { Themed { Brief(BriefSample.content(), onOpenApp = { log += "open" }, onDismiss = { log += "dismiss" }) } }
        onNodeWithText("打开 Deadliner").performClick()
        onNodeWithText("知道了").performClick()
        assertEquals(listOf("open", "dismiss"), log)
    }

    // MARK: - 按键

    /**
     * 窗口级按键：Enter、Esc =「知道了」；焦点在「打开 Deadliner」上时 Enter 按那个按钮，不会同时「知道了」。
     * 这里用包在外面的 onKeyEvent 模拟窗口的 `onKeyEvent`（焦点控件先处理，没处理的冒泡上来）。
     */
    @Test
    fun enterAndEscapeDismissUnlessAButtonHasFocus() = runDesktopComposeUiTest(400, 480) {
        val log = mutableListOf<String>()
        setContent {
            Themed {
                Box(Modifier.testTag("window").onKeyEvent { DailyBriefKeys.handle(it) { log += "dismiss" } }.focusable()) {
                    Brief(BriefSample.content(), onOpenApp = { log += "open" }, onDismiss = { log += "dismiss" })
                }
            }
        }
        onNodeWithTag("window").requestFocus()
        onNodeWithTag("window").performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("dismiss"), log)
        onNodeWithTag("window").performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf("dismiss", "dismiss"), log)
        // 带修饰键的 Enter、其他键不算（交给应用快捷键）。
        onNodeWithTag("window").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        onNodeWithTag("window").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        onNodeWithTag("window").performKeyInput { pressKey(Key.Spacebar) }
        onNodeWithTag("window").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.N) } }
        assertEquals(2, log.size)
        onNodeWithTag("window").performKeyInput { pressKey(Key.NumPadEnter) }
        assertEquals(3, log.size)
        log.clear()
        onNodeWithText("打开 Deadliner").requestFocus()
        onNodeWithText("打开 Deadliner").performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("open"), log)
    }

    // MARK: - 窗口位置与带到前面

    @Test
    fun centresInTheWorkAreaAndNeverOffScreen() {
        val size = Dimension(416, 519)
        assertEquals(Point(752, 260), DailyBriefPlacement.centred(Rectangle(0, 0, 1920, 1040), size))
        // 第二块屏幕（在主屏右边、任务栏在顶部）。
        assertEquals(Point(1920 + 1072, 48 + 416), DailyBriefPlacement.centred(Rectangle(1920, 48, 2560, 1352), size))
        // 工作区比窗口小：贴左上。
        assertEquals(Point(10, 20), DailyBriefPlacement.centred(Rectangle(10, 20, 300, 300), size))
    }

    /** 本次运行内记住的位置：标题栏还在某块屏幕上才沿用；拔掉显示器、最小化时的 -32000、几乎拖出屏幕时重新居中。 */
    @Test
    fun restoresTheRememberedPositionOnlyWhileTheTitleBarIsOnAScreen() {
        val size = Dimension(416, 519)
        val screens = listOf(Rectangle(0, 0, 1920, 1040), Rectangle(1920, 0, 1280, 984))
        assertNull(DailyBriefPlacement.restore(null, size, screens))
        assertEquals(Point(100, 120), DailyBriefPlacement.restore(Point(100, 120), size, screens))
        assertEquals(Point(2500, 300), DailyBriefPlacement.restore(Point(2500, 300), size, screens))
        // 下半截在屏幕外没关系，标题栏可见即可。
        assertEquals(Point(100, 1000), DailyBriefPlacement.restore(Point(100, 1000), size, screens))
        assertNull(DailyBriefPlacement.restore(Point(-32000, -32000), size, screens))
        assertNull(DailyBriefPlacement.restore(Point(3190, 300), size, screens), "only 10 px of the title bar left on screen")
        assertNull(DailyBriefPlacement.restore(Point(100, 1030), size, screens), "title bar below the work area")
        assertNull(DailyBriefPlacement.restore(Point(100, 120), size, emptyList()))
    }

    @Test
    fun runScopedMemoryIsUsedForTheNextOpening() {
        DailyBriefPlacement.record(Point(-32000, -32000))
        val first = DailyBriefPlacement.initial()
        assertFalse(first.remembered, "an off-screen position is not reused")
        // 有图形环境时（Mac 开发机、Windows）：记住一个在主屏上的位置，下次就从那里打开。
        val screen = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds }.getOrNull()
        if (screen != null && !java.awt.GraphicsEnvironment.isHeadless()) {
            val point = Point(screen.x + 40, screen.y + 200)
            DailyBriefPlacement.record(point)
            assertEquals(DailyBriefPlacement.Initial(point, remembered = true), DailyBriefPlacement.initial())
        }
    }

    /** G10 / N7：应用在前台时激活；在后台时不抢焦点（保持置顶 + 闪任务栏）。 */
    @Test
    fun presentationFollowsTheAppForegroundState() {
        assertEquals(DailyBriefPresentation.ACTIVATE, DailyBriefPresentation.of(appActive = true))
        assertEquals(DailyBriefPresentation.SHOW_WITHOUT_FOCUS, DailyBriefPresentation.of(appActive = false))
        assertTrue(DailyBriefPresentation.FOCUS_CHECK_MILLIS in 150L..200L)
    }

    /** 刚启动、主窗口还没拿到焦点：等第一次激活再决定；等不到（自启动）才按后台处理。已到过前台的应用不等。 */
    @Test
    fun presentationWaitsForTheFirstActivationAfterLaunch() = kotlinx.coroutines.runBlocking {
        var waited = 0L
        val wait: suspend (Long) -> Unit = { waited += it }
        assertEquals(DailyBriefPresentation.ACTIVATE, DailyBriefPresentation.decide(justLaunched = true, { waited >= 300 }, wait))
        assertEquals(300, waited)

        waited = 0
        assertEquals(DailyBriefPresentation.SHOW_WITHOUT_FOCUS, DailyBriefPresentation.decide(justLaunched = true, { false }, wait))
        assertEquals(DailyBriefPresentation.LAUNCH_SETTLE_MILLIS, waited)

        waited = 0
        assertEquals(DailyBriefPresentation.SHOW_WITHOUT_FOCUS, DailyBriefPresentation.decide(justLaunched = false, { false }, wait))
        assertEquals(DailyBriefPresentation.ACTIVATE, DailyBriefPresentation.decide(justLaunched = true, { true }, wait))
        assertEquals(0, waited)
    }

    /** 任务栏闪烁在用户切到本应用任何窗口时停一次；没在闪时不做任何事。 */
    @Test
    fun flashingStopsWhenTheAppIsActivated() {
        val log = mutableListOf<String>()
        val flash = DailyBriefFlash(start = { log += "start" }, stop = { log += "stop" })
        flash.appActivated()
        assertEquals(emptyList(), log)
        flash.begin()
        flash.appActivated()
        flash.appActivated()
        assertEquals(listOf("start", "stop"), log)
    }

    /** 会话事件源现在是空实现（N8）：订阅不回调，关闭无副作用。 */
    @Test
    fun sessionEventsAreANoOpForNow() {
        var events = 0
        val subscription = SessionEvents.platform().subscribe { events++ }
        subscription.close()
        assertEquals(0, events)
        if (!isWindows) assertTrue(SessionEvents.platform() === SessionEvents.none)
    }

    // MARK: - 与 AppModel 的接线

    /** 数据变化立即重绘；「打开 Deadliner」= 关掉弹窗 + 把主窗口带到前面（不切换页面）；「知道了」只关弹窗。 */
    @Test
    fun hostFollowsTheStoresAndOpensTheMainWindow() = runDesktopComposeUiTest(400, 480) {
        val core = TestCore.open()
        val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())
        try {
            model.taskList.start()
            setContent {
                CompositionLocalProvider(LocalClock provides Clock.systemDefaultZone()) {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        Box(Modifier.size(400.dp, 480.dp)) { DailyBriefHost(model) }
                    }
                }
            }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("没有进行中的任务").fetchSemanticsNodes().isNotEmpty() }
            kotlinx.coroutines.runBlocking { model.taskCommands.save(TaskDraft(title = "示例：概览任务")) }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("示例：概览任务").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("1").assertExists()

            model.dailyBriefHostReady = true
            assertTrue(model.openDailyBrief())
            assertTrue(model.dailyBriefOpen)
            val page = model.page
            val activation = model.mainWindowActivation
            onNodeWithText("打开 Deadliner").performClick()
            assertFalse(model.dailyBriefOpen)
            assertEquals(activation + 1, model.mainWindowActivation)
            assertEquals(page, model.page)

            assertTrue(model.openDailyBrief())
            onNodeWithText("知道了").performClick()
            assertFalse(model.dailyBriefOpen)
            assertEquals(activation + 1, model.mainWindowActivation)
        } finally {
            model.dailyBriefHostReady = false
            model.close()
            core.close()
        }
    }

    // MARK: - 自检图

    /**
     * `frame-daily-brief-{light,dark}`（中英文）：逾期（红点红字）、5 小时后（橙点）、2 天 / 3 天后（蓝点）、无截止（蓝点无字）、
     * 超长标题（省略号、24 间距）；习惯已完成 1/1、未完成 500/2000ml、周目标 2/3。另有两组都空的 `frame-daily-brief-empty-*`。
     */
    @Test
    fun rendersSelfCheckImages() {
        val files = ReferenceShots.renderAll("frame-daily-brief", DailyBriefMetrics.WIDTH, DailyBriefMetrics.HEIGHT, clock = BriefSample.clock) {
            DailyBriefView(BriefSample.content(), onOpenApp = {}, onDismiss = {})
        } + ReferenceShots.renderAll("frame-daily-brief-empty", DailyBriefMetrics.WIDTH, DailyBriefMetrics.HEIGHT, clock = BriefSample.clock) {
            DailyBriefView(BriefSample.empty(), onOpenApp = {}, onDismiss = {})
        }
        assertEquals(8, files.size)
        files.forEach { assertTrue(Files.size(it) > 0, "$it") }
    }
}

/**
 * 每日概览的示例数据（编造，不含真实数据；daily-brief §10.10）：时钟固定在 2026-12-08 21:30 UTC+1（周二）。
 * 每日概览没有 Mac 参考图，所以不跟随参考图导出时刻（`ReferenceShots.exportClock`）变动，断言里的日期与晚间分组保持不变。
 * 标题随界面语言取中文 / 英文（看英文的省略与间距）；在组合里或设好语言后调用。
 */
object BriefSample {
    val clock: Clock = Clock.fixed(Instant.parse("2026-12-08T20:30:00Z"), ZoneOffset.ofHours(1))
    val now: Instant = clock.instant()
    val zone: ZoneId = clock.zone

    private const val HOUR = 3_600L
    private const val DAY = 86_400L

    private val zh = mapOf(
        "overdue" to "示例：提交周报",
        "soon" to "示例：今晚交作业",
        "long" to "示例：一个非常非常长的任务标题，用来检查单行省略号和右侧剩余时间之间的距离",
        "later" to "示例：整理读书笔记",
        "noDue" to "示例：没有截止时间的任务",
        "notYet" to "示例：明天才开始",
        "done" to "示例：已经完成",
        "h1" to "示例习惯 A",
        "h2" to "示例习惯 B",
        "h4" to "示例周期目标",
    )
    private val en = mapOf(
        "overdue" to "Sample: weekly report",
        "soon" to "Sample: homework due tonight",
        "long" to "Sample: a very very long task title to check the ellipsis and the gap before the remaining time",
        "later" to "Sample: tidy reading notes",
        "noDue" to "Sample: task without a due date",
        "notYet" to "Sample: starts tomorrow",
        "done" to "Sample: already done",
        "h1" to "Sample habit A",
        "h2" to "Sample habit B",
        "h4" to "Sample period goal",
    )

    fun title(id: String): String = (if (Strings.language.isEnglish) en else zh).getValue(id)

    private fun task(id: String, due: Long?, start: Long? = null, state: TaskState = TaskState.ACTIVE) = TaskItem(
        id = id, title = title(id), note = "", startAt = start?.let(now::plusSeconds), dueAt = due?.let(now::plusSeconds),
        state = state, isStarred = false, categoryId = null, subtaskDone = 0, subtaskTotal = 0,
        createdAt = now.minusSeconds(DAY), updatedAt = null,
    )

    /** 顺序故意打乱：概览按截止排序。 */
    fun tasks(): List<TaskItem> = listOf(
        task("noDue", due = null),
        task("later", due = 3 * DAY + 4 * HOUR),
        task("notYet", due = 3 * DAY, start = DAY),
        task("soon", due = 5 * HOUR),
        task("done", due = 2 * HOUR, state = TaskState.COMPLETED),
        task("overdue", due = -(DAY + 2 * HOUR)),
        task("long", due = 2 * DAY + HOUR),
    )

    fun habits(): HabitListState = HabitListState(
        dailyHabits = listOf(
            TodaySample.habit("h1", title("h1"), 1, 1),
            TodaySample.habit("h2", title("h2"), 500, 2000, quantity = true),
        ),
        periodGoals = listOf(TodaySample.habit("h4", title("h4"), 2, 3, window = HabitGoalWindow.WEEK)),
        isLoading = false,
    )

    fun content(): DailyBriefContent = DailyBriefContent.build(tasks(), habits(), FocusSummary(), now, zone)

    fun empty(): DailyBriefContent = DailyBriefContent.build(emptyList(), HabitListState(isLoading = false), FocusSummary(), now, zone)
}
