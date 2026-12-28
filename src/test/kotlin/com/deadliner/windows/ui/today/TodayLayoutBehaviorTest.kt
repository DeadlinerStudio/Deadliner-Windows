package com.deadliner.windows.ui.today

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.today.TodayStickyColumn
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.CommandBarSplitTags
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.tasks.CardSweepPlayed
import com.deadliner.windows.ui.tasks.TaskTags
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * S1「今天」页框架与布局的行为（规格 03 验收清单「布局」「右栏跟随与两栏平衡」「氛围光与提示」，gaps §1.8、§1.9、§2 G1-G3）：
 * - [TodayColumns]：一帧内完成两栏平衡（含随栏宽变高的 extra）、防抖、窄布局顺序、extras 换栏不丢状态、右栏跟随只重新放置；
 * - [TodayContent]：两栏阈值与列数、概要每行格数、「始终显示滚动条」的预留宽度、分组折叠、空状态、读取失败；
 * - [TodayPage]：副标题日期、「新建」分割按钮、折叠写回 `today.collapsedGroups`（空串 ≠ 缺省）、习惯跟回今天、A55。
 */
@OptIn(ExperimentalTestApi::class)
class TodayLayoutBehaviorTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        CardSweepPlayed.enabled = false
    }

    @AfterTest
    fun tearDown() {
        CardSweepPlayed.enabled = true
        Strings.language = previousLanguage
    }

    // MARK: - TodayColumns

    /** 记下各块（按名字）在根坐标里的位置与尺寸（px，density 1 时 = dp）。 */
    private class Probe {
        val placed = mutableMapOf<String, Pair<Offset, IntSize>>()
        fun y(name: String) = placed.getValue(name).first.y
        fun x(name: String) = placed.getValue(name).first.x
        fun height(name: String) = placed.getValue(name).second.height
    }

    @Composable
    private fun Block(probe: Probe, name: String, height: Int, modifier: Modifier = Modifier) {
        Box(modifier.fillMaxWidth().height(height.dp).onPlaced { probe.placed[name] = it.positionInRoot() to it.size })
    }

    /** 高度随宽度变化的 extra（340 宽时 [narrow]，更宽时 [wide]），支持固有尺寸。 */
    @Composable
    private fun WidthDependent(probe: Probe, name: String, narrow: Int, wide: Int) {
        fun h(width: Int) = if (width <= 340) narrow else wide
        Layout(
            content = {},
            modifier = Modifier.onPlaced { probe.placed[name] = it.positionInRoot() to it.size },
            measurePolicy = object : MeasurePolicy {
                override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult =
                    layout(constraints.maxWidth, h(constraints.maxWidth)) {}

                override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = h(width)
                override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = h(width)
            },
        )
    }

    /** 只渲染一帧（离屏截图的预热帧之前就要对）：返回结果状态。 */
    private fun oneFrame(width: Int, height: Int, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width, height, Density(1f), content = content)
        try {
            scene.render().close()
        } finally {
            scene.close()
        }
    }

    /** TodayBalance 的测试向量（main 400、side 600、extras 300 / 200 → 挪 1 个）落到版面上：Lifi 在左栏 main 之下，灵感留在右栏。 */
    @Test
    fun balanceMovesTheLastExtraInTheFirstFrame() {
        val probe = Probe()
        val state = TodayColumnsState()
        oneFrame(1000, 2000) {
            TodayColumns(
                twoColumns = true, scrollState = remember { ScrollState(0) }, viewportHeight = 2000.dp,
                main = { Block(probe, "main", 400) }, sideTop = { Block(probe, "side", 600) },
                extras = listOf({ Block(probe, "ideas", 300) }, { Block(probe, "lifi", 200) }),
                state = state,
            )
        }
        assertEquals(1, state.moved)
        val left = 1000 - 28 - 340
        assertEquals(0f, probe.x("lifi"))
        assertEquals(422f, probe.y("lifi"))
        assertEquals((left + 28).toFloat(), probe.x("ideas"))
        assertEquals(622f, probe.y("ideas"))
        assertEquals((left + 28).toFloat(), probe.x("side"))
        assertEquals(left, probe.placed.getValue("main").second.width)
        assertEquals(340, probe.placed.getValue("side").second.width)
    }

    /** extra 换栏后按所在栏的宽度测量（这里 340 宽时 200、更宽时 50），一帧内就是挪过去之后的高度。 */
    @Test
    fun movedExtraIsMeasuredAtItsNewColumnWidth() {
        val probe = Probe()
        val state = TodayColumnsState()
        oneFrame(1000, 2000) {
            TodayColumns(
                twoColumns = true, scrollState = remember { ScrollState(0) }, viewportHeight = 2000.dp,
                main = { Block(probe, "main", 200) }, sideTop = { Block(probe, "side", 600) },
                extras = listOf({ Block(probe, "ideas", 100) }, { WidthDependent(probe, "lifi", narrow = 200, wide = 50) }),
                state = state,
            )
        }
        assertEquals(2, state.moved)
        assertEquals(50, probe.height("lifi"))
        assertEquals(0f, probe.x("ideas"))
        assertEquals(222f, probe.y("ideas"))
        assertEquals(344f, probe.y("lifi"))
    }

    /** 防抖（TodayBalance 向量 main 460、side 600、current 1 → 1）：上一帧的结果作为 current。 */
    @Test
    fun balanceKeepsCurrentPlacementWithinMargin() {
        val state = TodayColumnsState().apply { moved = 1 }
        val probe = Probe()
        oneFrame(1000, 2000) {
            TodayColumns(
                twoColumns = true, scrollState = remember { ScrollState(0) }, viewportHeight = 2000.dp,
                main = { Block(probe, "main", 460) }, sideTop = { Block(probe, "side", 600) },
                extras = listOf({ Block(probe, "ideas", 300) }, { Block(probe, "lifi", 200) }),
                state = state,
            )
        }
        assertEquals(1, state.moved)
        val fresh = TodayColumnsState()
        oneFrame(1000, 2000) {
            TodayColumns(
                twoColumns = true, scrollState = remember { ScrollState(0) }, viewportHeight = 2000.dp,
                main = { Block(probe, "main", 1200) }, sideTop = { Block(probe, "side", 600) },
                extras = listOf({ Block(probe, "ideas", 300) }, { Block(probe, "lifi", 200) }),
                state = fresh,
            )
        }
        assertEquals(0, fresh.moved) // 向量 main 1200、side 600、current 0 → 0：左栏本来就更长
    }

    /** 窄布局（TodayView.swift:344-348）：习惯 → 任务 → 灵感 → Lifi，间距 22，都占满宽度，不平衡。 */
    @Test
    fun narrowLayoutStacksSideMainExtras() {
        val probe = Probe()
        val state = TodayColumnsState()
        oneFrame(600, 3000) {
            TodayColumns(
                twoColumns = false, scrollState = remember { ScrollState(0) }, viewportHeight = 3000.dp,
                main = { Block(probe, "main", 200) }, sideTop = { Block(probe, "side", 900) },
                extras = listOf({ Block(probe, "ideas", 300) }, { Block(probe, "lifi", 100) }),
                state = state,
            )
        }
        assertEquals(listOf(0f, 922f, 1144f, 1466f), listOf("side", "main", "ideas", "lifi").map(probe::y))
        assertTrue(listOf("side", "main", "ideas", "lifi").all { probe.x(it) == 0f && probe.placed.getValue(it).second.width == 600 })
        assertEquals(0, state.moved)
    }

    /** extras 换栏时不重建（灵感草稿、Lifi 展开状态都留着，today-layout §16-5）。 */
    @Test
    fun extrasKeepStateWhenMovingBetweenColumns() = runDesktopComposeUiTest(1000, 2000) {
        val probe = Probe()
        val state = TodayColumnsState()
        val tokens = mutableSetOf<Any>()
        var mainHeight by mutableStateOf(1200)
        setContent {
            TodayColumns(
                twoColumns = true, scrollState = remember { ScrollState(0) }, viewportHeight = 2000.dp,
                main = { Block(probe, "main", mainHeight) }, sideTop = { Block(probe, "side", 600) },
                extras = listOf(
                    { Block(probe, "ideas", 300) },
                    {
                        val token = remember { Any() }
                        SideEffect { tokens += token }
                        Block(probe, "lifi", 200)
                    },
                ),
                state = state,
            )
        }
        waitForIdle()
        assertEquals(0, state.moved)
        assertTrue(probe.x("lifi") > 0f)
        mainHeight = 400
        waitForIdle()
        assertEquals(1, state.moved)
        assertEquals(0f, probe.x("lifi"))
        assertEquals(1, tokens.size)
    }

    /**
     * 右栏跟随（TodayStickyColumn 向量，viewportTop 0、viewport 800）：右栏未偏移时顶边在滚动内容里的 100 处
     * （父布局上内边距 16 + 前面的 84）。滚动只重新放置：右栏内容不重组。
     */
    @Test
    fun stickyColumnFollowsScrollWithoutRecomposition() = runDesktopComposeUiTest(1000, 800) {
        val probe = Probe()
        val state = TodayColumnsState()
        val scroll = ScrollState(0)
        var compositions = 0
        var sideHeight by mutableStateOf(400)
        setContent {
            Column(Modifier.size(1000.dp, 800.dp).verticalScroll(scroll).padding(top = 16.dp)) {
                Spacer(Modifier.height(84.dp))
                TodayColumns(
                    twoColumns = true, scrollState = scroll, viewportHeight = 800.dp,
                    main = { Block(probe, "main", 2000) },
                    sideTop = {
                        SideEffect { compositions++ }
                        Block(probe, "side", sideHeight)
                    },
                    extras = emptyList(), contentTop = 16.dp, state = state,
                )
            }
        }
        waitForIdle()
        fun expected(offset: Int) = TodayStickyColumn.shift(100f - offset, sideHeight.toFloat(), 2000f, 0f, 800f).toInt()
        assertEquals(0, state.shift)
        assertEquals(100f, probe.y("side"))
        val before = compositions
        // 内容高 16 + 84 + 2000，视口 800：最多滚 1300。
        for (offset in listOf(400, 1300, 50)) {
            runBlocking { scroll.scrollTo(offset) }
            waitForIdle()
            assertEquals(offset, scroll.value)
            assertEquals(expected(offset), state.shift, "scroll $offset")
            assertEquals(100f - offset + expected(offset), probe.y("side"), "scroll $offset")
        }
        assertEquals(316, expected(400))
        assertEquals(1216, expected(1300))
        assertEquals(before, compositions)
        // 比视口高的右栏：先跟着滚，底部露出来后贴底（向量 height 1000、top −500 → 284）。
        sideHeight = 1000
        runBlocking { scroll.scrollTo(600) }
        waitForIdle()
        assertEquals(284, state.shift)
    }

    // MARK: - TodayContent

    private fun ComposeUiTest.content(
        tasks: List<TaskItem> = TodaySample.pageTasks,
        style: TodayStyle = TodayStyle.CLASSIC,
        layout: CardLayout = CardLayout.SINGLE,
        collapsed: Set<TodayPlan.Group> = setOf(TodayPlan.Group.NOT_STARTED),
        isLoading: Boolean = false,
        errorMessage: String? = null,
        callbacks: TodayCallbacks = TodayCallbacks(),
    ) {
        setContent {
            CompositionLocalProvider(LocalClock provides TodaySample.clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    ModalLayer(SheetHostState()) {
                        TodayContent(
                            tasks, TodaySample.categories, TodaySample.pageHabits, TodaySample.now, style = style, layout = layout,
                            collapsed = collapsed, isLoading = isLoading, errorMessage = errorMessage, callbacks = callbacks,
                            focusSeconds = TodaySample.FOCUS_SECONDS, zone = TodaySample.zone,
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.bounds(tag: String) = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    /** 1300 宽两栏：左栏 884（1300 − 48 − 28 − 340），单列卡片占满左栏（today-1300 参考图实测 x 24–908）。 */
    @Test
    fun wideWindowUsesTwoColumns() = runDesktopComposeUiTest(1300, 760) {
        content()
        val card = bounds(TaskTags.card("1"))
        assertEquals(24.dp, card.left)
        assertEquals(884.dp, card.right - card.left)
        val tile = bounds(TodayTags.tile("已逾期"))
        assertEquals(16.dp, tile.top)
        assertEquals(69.dp, tile.bottom - tile.top)
    }

    /** 720 宽单栏、双列（taskColumnCount(720, double) = 2）：同一行两张卡片 x 24 / 365、宽 331（参考图 today-720）。 */
    @Test
    fun narrowWindowUsesStackedLayoutAndColumns() = runDesktopComposeUiTest(720, 1100) {
        content(layout = CardLayout.DOUBLE)
        val a = bounds(TaskTags.card("1"))
        val e = bounds(TaskTags.card("5"))
        assertEquals(24.dp, a.left)
        assertEquals(331.dp, a.right - a.left)
        assertEquals(365.dp, e.left)
        assertEquals(a.top, e.top)
        // 三列设置在 720 宽也只放得下两列。
        assertEquals(2, TodayPlan.taskColumnCount(720f, CardLayout.TRIPLE))
    }

    /** 概要：6 格在内容宽 ≥ 900（窗口 948）时一行，否则 3 + 3（TodayView.swift:389-390）。 */
    @Test
    fun summaryWrapsSixTilesIntoTwoRowsWhenNarrow() {
        runDesktopComposeUiTest(1300, 760) {
            content(style = TodayStyle.STANDARD)
            assertEquals(bounds(TodayTags.tile("已逾期")).top, bounds(TodayTags.tile("今天专注")).top)
        }
        runDesktopComposeUiTest(900, 760) {
            content(style = TodayStyle.STANDARD)
            val first = bounds(TodayTags.tile("已逾期"))
            val fourth = bounds(TodayTags.tile("今天完成"))
            assertEquals(bounds(TodayTags.tile("进行中的任务")).top, first.top)
            assertEquals(first.top + 69.dp + 10.dp, fourth.top)
            assertEquals(24.dp, fourth.left)
        }
    }

    /**
     * 「进行中的任务」只数已经开始的（Mac 2026-12-14 `5ac6f71`）：参考图 today-full-1300 的样例里已逾期 1、今天到期 2、明天到期 1、
     * 其他进行中 2、尚未开始 1，格子显示 6，不是各分组之和 7。
     */
    @Test
    fun inProgressTileCountsOnlyStartedTasks() = runDesktopComposeUiTest(1300, 760) {
        val style = TodayStyle.FULL
        content(tasks = TodaySample.styleTasks, style = style)
        val groups = TodayPlan.groups(TodaySample.styleTasks, TodaySample.now, TodaySample.zone, splitTomorrow = style.splitsTomorrow, includeCompleted = style.showsCompleted)
        assertEquals(7, groups.filter { it.group != TodayPlan.Group.COMPLETED_TODAY }.sumOf { it.tasks.size })
        onNode(hasText("6") and hasAnyAncestor(hasTestTag(TodayTags.tile("进行中的任务"))), useUnmergedTree = true).assertExists()
    }

    /** 「始终显示滚动条」：先扣掉 12 的滚动条宽度（Mac `ScrollerGutter`），左栏随之变窄，内容不在滚动条下面。 */
    @Test
    fun alwaysVisibleScrollbarReservesGutter() = runDesktopComposeUiTest(1300, 760) {
        val previous = PlatformScrollbars.alwaysVisible
        try {
            PlatformScrollbars.alwaysVisible = true
            content()
            assertEquals(872.dp, bounds(TaskTags.card("1")).let { it.right - it.left })
            assertEquals(1276.dp - 12.dp, bounds(TodayTags.tile("今日习惯")).right)
        } finally {
            PlatformScrollbars.alwaysVisible = previous
        }
    }

    /** 分组标题点按：传回新的折叠集合；收起的组不显示卡片（D 在「尚未开始」里）。 */
    @Test
    fun groupHeaderTogglesCollapse() = runDesktopComposeUiTest(1300, 760) {
        val changes = mutableListOf<Set<TodayPlan.Group>>()
        content(callbacks = TodayCallbacks(onCollapsedChange = { changes += it }))
        onNodeWithTag(TaskTags.card("4")).assertDoesNotExist()
        onNodeWithTag(TaskTags.card("3")).assertExists()
        onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.NOT_STARTED)).performClick()
        onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.OVERDUE)).performClick()
        assertEquals(listOf(emptySet(), setOf(TodayPlan.Group.NOT_STARTED, TodayPlan.Group.OVERDUE)), changes)
    }

    /** 没有进行中的任务：空状态 +「新建任务」；读取中不显示；「今天已完成」不算进行中（标准样式下仍显示这一组）。 */
    @Test
    fun emptyStateFollowsMacRules() {
        val completedOnly = TodaySample.styleTasks.filter { it.id == "done-today" }
        runDesktopComposeUiTest(1300, 760) {
            var created = 0
            content(tasks = completedOnly, style = TodayStyle.STANDARD, callbacks = TodayCallbacks(onNewTask = { created++ }))
            onNodeWithTag(TodayTags.EMPTY).assertExists()
            onNodeWithText("没有进行中的任务").assertExists()
            onNodeWithTag(TodayTags.group(TodayPlan.Group.COMPLETED_TODAY)).assertExists()
            onNode(hasText("新建任务") and hasClickAction()).performClick()
            assertEquals(1, created)
        }
        runDesktopComposeUiTest(1300, 760) {
            content(tasks = emptyList(), isLoading = true)
            onNodeWithTag(TodayTags.EMPTY).assertDoesNotExist()
        }
        runDesktopComposeUiTest(1300, 760) {
            content(tasks = emptyList())
            onNodeWithTag(TodayTags.EMPTY).assertExists()
            onNode(hasText("新建任务") and hasClickAction()).assertDoesNotExist()
        }
    }

    /** 读取失败（TodayView.swift:312-316）：「读取失败：…」在概要下方，与任务页的「读取任务失败」不是同一个 key。 */
    @Test
    fun errorMessageShowsBelowSummary() = runDesktopComposeUiTest(1300, 760) {
        content(errorMessage = "示例错误")
        onNodeWithText("读取失败：示例错误").assertExists()
        assertEquals(85.dp + 22.dp, bounds(TodayTags.ERROR).top)
    }

    /**
     * 概要格高 69（2x 下 138px），数值含中文（「1小时20分」，回退字体）时也一样：不然格子 69.5、下面的分组整体低 0.5
     * （`today-standard-1300` 实测；[TodayStat] 的行框限制）。窄到数值缩小时同样。
     */
    @Test
    fun statTileHeightIgnoresFallbackFontMetrics() {
        for (density in listOf(1f, 2f)) for (value in listOf("3", "1小时20分", "1h 20m")) for (width in listOf(130, 279)) {
            var height = 0
            val scene = ImageComposeScene(400, 200, Density(density)) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    Column { TodayStat("专注", value, Color.Red, Modifier.width(width.dp).onPlaced { height = it.size.height }) }
                }
            }
            try {
                scene.render().close()
            } finally {
                scene.close()
            }
            assertEquals((69 * density).toInt(), height, "density $density, value $value, width $width")
        }
    }

    // MARK: - TodayPage

    private class PageFixture {
        val core = TestCore.open()
        val model = TodaySample.Window.model(core)

        init {
            model.page = Page.TODAY
            model.taskList.start()
            model.habitList.start()
        }

        fun close() {
            model.close()
            core.close()
        }
    }

    private fun withPage(block: ComposeUiTest.(AppModel) -> Unit) {
        val fixture = PageFixture()
        try {
            runDesktopComposeUiTest(1280, 760) {
                setContent {
                    CompositionLocalProvider(LocalClock provides TodaySample.Window.clock) {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { MainContent(fixture.model, AppearancePrefs()) }
                    }
                }
                waitForIdle()
                block(fixture.model)
            }
        } finally {
            fixture.close()
        }
    }

    /** 进行中（导出时刻 + 3 天到期）与尚未开始（+2 天开始）各一条。 */
    private fun seed(model: AppModel): Pair<String, String> = runBlocking {
        val base = ReferenceShots.exportClock.instant()
        val active = model.taskCommands.save(TaskDraft(title = "进行中的任务", dueAt = base.plusSeconds(3 * 86_400L)))
        val later = model.taskCommands.save(TaskDraft(title = "以后的任务", startAt = base.plusSeconds(2 * 86_400L), dueAt = base.plusSeconds(5 * 86_400L)))
        model.refreshAll()
        active to later
    }

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag(tag).assertExists() }.isSuccess }

    /** 头部条：副标题是写死模式的日期（「12月14日 星期一」）；「新建」主按钮就地打开空白任务编辑器，不切页面。 */
    @Test
    fun headerSubtitleAndPrimaryNewOpensEditorInPlace() = withPage { model ->
        onNodeWithText("12月14日 星期一").assertExists()
        onNodeWithTag(CommandBarSplitTags.PRIMARY).performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
        assertEquals(TaskDraft(), model.taskList.editor?.draft)
        assertEquals(Page.TODAY, model.page)
    }

    /** 箭头菜单列出两项；选「新建任务」同主按钮。 */
    @Test
    fun splitArrowOpensNewMenu() = withPage { model ->
        onNodeWithTag(CommandBarSplitTags.ARROW).performClick()
        waitForIdle()
        onNodeWithText("新建习惯").assertExists()
        // 页面上还有空状态的「新建任务」按钮；菜单在最上层（最后组合）。
        val items = onAllNodes(hasText("新建任务"))
        items[items.fetchSemanticsNodes().size - 1].performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
        assertEquals(Page.TODAY, model.page)
    }

    @Test
    fun splitMenuOpensNewHabitInPlace() = withPage { model ->
        onNodeWithTag(CommandBarSplitTags.ARROW).performClick()
        onNodeWithText("新建习惯").performClick()
        waitUntil(timeoutMillis = 5_000) { model.habitList.editor != null }
        assertEquals("", model.habitList.editor?.draft?.name)
        onNodeWithText("新建习惯").assertExists()
        assertEquals(Page.TODAY, model.page)
    }

    /**
     * 折叠写回 `today.collapsedGroups`（TodayView.swift:217-222）：默认收起「尚未开始」；全部展开后存空串（不删键，
     * 否则下次又回到默认）；再收起「其他进行中」存 `inProgress`。
     */
    @Test
    fun collapsePersistsWithEmptyStringForAllExpanded() = withPage { model ->
        val (active, later) = seed(model)
        waitForTag(TaskTags.card(active))
        onNodeWithTag(TaskTags.card(later)).assertDoesNotExist()
        onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.NOT_STARTED)).performClick()
        waitForTag(TaskTags.card(later))
        assertEquals("", model.settings.string(TodaySettings.COLLAPSED_KEY))
        assertEquals(emptySet(), TodaySettings.collapsedGroups(model.settings))
        onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.IN_PROGRESS)).performClick()
        waitForIdle()
        assertEquals("inProgress", model.settings.string(TodaySettings.COLLAPSED_KEY))
        onNodeWithTag(TaskTags.card(active)).assertDoesNotExist()
    }

    /** 习惯页翻到别的日期后切到「今天」页，习惯跟回今天（Mac `followToday`）。 */
    @Test
    fun habitsFollowToday() {
        val fixture = PageFixture()
        try {
            runBlocking {
                fixture.model.habitList.select("2026-12-01")
                fixture.model.habitList.settle()
            }
            assertEquals("2026-12-01", fixture.model.habitList.state.value.selectedDate)
            runDesktopComposeUiTest(1280, 760) {
                setContent {
                    CompositionLocalProvider(LocalClock provides TodaySample.Window.clock) {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { MainContent(fixture.model, AppearancePrefs()) }
                    }
                }
                waitUntil(timeoutMillis = 5_000) { fixture.model.habitList.state.value.selectedDate == TodaySample.Window.DAY }
            }
        } finally {
            fixture.close()
        }
    }

    /** A55=a：今天页不传多选，Ctrl 点按卡片什么也不做（不打开详情、不进多选）。普通点按照常打开详情。 */
    @Test
    fun ctrlClickOnCardDoesNothing() = withPage { model ->
        val (active, _) = seed(model)
        waitForTag(TaskTags.card(active))
        onNodeWithTag(TaskTags.card(active)).performKeyInput { keyDown(Key.CtrlLeft) }
        onNodeWithTag(TaskTags.card(active)).performMouseInput { click(center) }
        onNodeWithTag(TaskTags.card(active)).performKeyInput { keyUp(Key.CtrlLeft) }
        waitForIdle()
        assertNull(model.taskList.detail)
        assertNull(model.taskList.editor)
        onNodeWithTag(TaskTags.card(active)).performClick()
        waitUntil(timeoutMillis = 5_000) { model.taskList.detail != null }
    }

    // MARK: - 2026-12-09 复审修正（module 03 page）

    /**
     * 卡片身份按任务 id 保持（Mac `LazyVGrid { ForEach(entry.tasks) }`）：删掉分组里前面的一张，后面的卡片换行换列，
     * 但不被重建（语义节点 id 不变；原先按行切分的 Row 会把换了行的卡片全部重建）。
     */
    @Test
    fun cardIdentitySurvivesRemovalOfEarlierCard() = runDesktopComposeUiTest(1300, 760) {
        var tasks by mutableStateOf(TodaySample.manyTasks)
        setContent {
            CompositionLocalProvider(LocalClock provides TodaySample.clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    ModalLayer(SheetHostState()) {
                        TodayContent(
                            tasks, TodaySample.categories, TodaySample.pageHabits, TodaySample.now, style = TodayStyle.FULL,
                            layout = CardLayout.DOUBLE, collapsed = emptySet(), isLoading = false, errorMessage = null,
                            callbacks = TodayCallbacks(), focusSeconds = TodaySample.FOCUS_SECONDS, zone = TodaySample.zone,
                        )
                    }
                }
            }
        }
        waitForIdle()
        val later = (1 until 10).map { "more-$it" }
        fun ids() = later.associateWith { onNodeWithTag(TaskTags.card(it)).fetchSemanticsNode().id }
        val before = ids()
        val firstLeft = bounds(TaskTags.card("more-1")).left
        tasks = tasks.filterNot { it.id == "more-0" }
        waitForIdle()
        onNodeWithTag(TaskTags.card("more-0")).assertDoesNotExist()
        assertEquals(before, ids())
        // 确实换了位置（more-1 从一列移到另一列）。
        assertTrue(bounds(TaskTags.card("more-1")).left != firstLeft)
    }

    /** 网格列宽与 `Row` + weight + spacedBy 的分法一致：884 − 10 分两列 = 437 / 437；奇数余数从左边补。 */
    @Test
    fun cardGridSplitsWidthLikeWeightedRow() {
        assertEquals(listOf(437, 437), splitEvenly(874, 2).toList())
        assertEquals(listOf(292, 291, 291), splitEvenly(874, 3).toList())
        assertEquals(listOf(331, 331), splitEvenly(662, 2).toList())
    }

    /**
     * 分组标题行可用键盘操作：取得焦点后 Enter、空格各切换一次（Mac `Button(.plain)`），键盘焦点时画焦点框（画面有变化）。
     */
    @Test
    fun groupHeaderKeyboardTogglesAndShowsFocus() = runDesktopComposeUiTest(1300, 760) {
        val changes = mutableListOf<Set<TodayPlan.Group>>()
        content(callbacks = TodayCallbacks(onCollapsedChange = { changes += it }))
        val header = onNodeWithTag(TodayTags.groupHeader(TodayPlan.Group.OVERDUE))
        val unfocused = onRoot().captureToImage().toPixelMap()
        header.requestFocus()
        waitForIdle()
        header.assertIsFocused()
        val focused = onRoot().captureToImage().toPixelMap()
        val box = header.getUnclippedBoundsInRoot()
        val changed = (0 until focused.width).any { x ->
            (0 until (with(density) { (box.bottom + 4.dp).roundToPx() }).coerceAtMost(focused.height)).any { y -> focused[x, y] != unfocused[x, y] }
        }
        assertTrue(changed, "focused header draws a focus rectangle")
        header.performKeyInput { pressKey(Key.Enter) }
        header.performKeyInput { pressKey(Key.Spacebar) }
        waitForIdle()
        assertEquals(listOf(setOf(TodayPlan.Group.NOT_STARTED, TodayPlan.Group.OVERDUE), setOf(TodayPlan.Group.NOT_STARTED, TodayPlan.Group.OVERDUE)), changes)
    }

    /**
     * 折叠动画照 Mac 的 `.opacity` 转场：收起时网格保持完整大小原地淡出（不裁剪、不缩小），报给父布局的高度同步收拢，
     * 动画结束后才移出组合。
     */
    @Test
    fun collapseFadesGridInPlaceWhileLayoutShrinks() = runDesktopComposeUiTest(1300, 900) {
        var collapsed by mutableStateOf(emptySet<TodayPlan.Group>())
        setContent {
            CompositionLocalProvider(LocalClock provides TodaySample.clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = false) {
                    ModalLayer(SheetHostState()) {
                        TodayContent(
                            TodaySample.pageTasks, TodaySample.categories, TodaySample.pageHabits, TodaySample.now, style = TodayStyle.CLASSIC,
                            layout = CardLayout.SINGLE, collapsed = collapsed, isLoading = false, errorMessage = null,
                            callbacks = TodayCallbacks(), focusSeconds = TodaySample.FOCUS_SECONDS, zone = TodaySample.zone,
                        )
                    }
                }
            }
        }
        waitForIdle()
        // 卡片 1 所在的分组。
        val target = TodayPlan.Group.entries.first { g ->
            onAllNodes(hasTestTag(TaskTags.card("1")) and hasAnyAncestor(hasTestTag(TodayTags.group(g)))).fetchSemanticsNodes().isNotEmpty()
        }
        val group = TodayTags.group(target)
        val card = bounds(TaskTags.card("1"))
        val fullHeight = bounds(group).let { it.bottom - it.top }
        mainClock.autoAdvance = false
        collapsed = setOf(target)
        mainClock.advanceTimeBy(100)
        val mid = bounds(group).let { it.bottom - it.top }
        // 卡片原地、完整大小。
        assertEquals(card, bounds(TaskTags.card("1")))
        assertTrue(mid < fullHeight, "group height shrinks during the animation ($mid vs $fullHeight)")
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithTag(TaskTags.card("1")).assertDoesNotExist()
    }

    /**
     * 「新建」分割按钮照 Win11 SplitButton：整个按钮一个焦点停靠点（两半不单独取焦点）；Alt+↓、F4 打开菜单，Esc 关闭后
     * 焦点回到按钮（今天页带悬停提示，菜单开关时按钮不能被重建）；Enter 执行主命令。
     */
    @Test
    fun splitButtonSingleTabStopKeyboard() = withPage { model ->
        // 两半不取焦点。
        for (half in listOf(CommandBarSplitTags.PRIMARY, CommandBarSplitTags.ARROW)) {
            runCatching { onNodeWithTag(half).requestFocus() }
            waitForIdle()
            onNodeWithTag(half).assertIsNotFocused()
        }
        val root = onNodeWithTag(CommandBarSplitTags.ROOT)
        root.requestFocus()
        waitForIdle()
        root.assertIsFocused()
        root.assertContentDescriptionEquals("新建")
        root.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
        waitForIdle()
        onNodeWithText("新建习惯").assertExists()
        onNodeWithText("新建习惯").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("新建习惯").assertDoesNotExist()
        root.assertIsFocused()
        root.performKeyInput { pressKey(Key.F4) }
        waitForIdle()
        onNodeWithText("新建习惯").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        root.assertIsFocused()
        assertNull(model.taskList.editor)
        root.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
    }
}

