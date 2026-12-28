package com.deadliner.windows.ui.today

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.tasks.CardSweepPlayed
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 「今天」页的参考图（Mac `TaskListSnapshotTests.swift` 的 `testRenderTodayPage` L296-324、`testRenderTodayStyles` L326-400、
 * `testTodayLayoutDoesNotShiftWhenScrollbarAppears` L406-437、`testRenderFullWindowPages` L206-259；tests-shots §1-§2）：
 * 与 reference/{zh-Hans,en}/ 的同名图并排比对。数据见 [TodaySample]，时钟固定①（2027-01-15 09:00 UTC+1）；
 * `window-today-*` 用导出时刻 + 1 s 与真实 AppModel（[WindowTodayFixture]）。
 *
 * 只对照一部分的图（A8=b：Windows 不放「今天的日程」/「时间轴」，gaps §1.1）：
 * - `today-standard-*`、`today-full-*`、`today-full-few-tasks`：右栏少了日程 / 时间轴，习惯、灵感、Lifi 整体上移，右栏只比
 *   各模块自身；概要行与左栏可比。
 * - `today-standard-needs-access`：主题（日历授权）不存在，只比概要行（「0分钟」灰色）与左栏（「尚未开始」展开）。
 * - `today-full-long-scrolled`：右栏变矮、放得进视口，按同一规则贴顶（Mac 贴底），只比左栏。
 * 离屏缺陷与动画中途（tests-shots §4）：Mac 的「安排今天」「允许一次」画成灰色（Windows 紫色强调按钮）；`today-standard-1300-light`
 * 「今晚到期的示例」的进度条停在 0.40（Windows 画最终值 0.111）；`window-today-*` 的进度条全满、标题栏与侧栏列表区不比。
 */
class TodayScreenshotTest {
    @BeforeTest
    fun setUp() {
        CardSweepPlayed.enabled = false
    }

    @AfterTest
    fun tearDown() {
        CardSweepPlayed.enabled = true
    }

    /** Mac `.background(tokens.pageBg)`；外面一层窗口内模态（卡片右键菜单要它，截图里不出现）。 */
    @Composable
    private fun Page(content: @Composable () -> Unit) {
        ModalLayer(SheetHostState()) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) { content() }
        }
    }

    /** 完整 / 标准样式共用的参数（Mac L352-357）：专注 4800 秒、4 条灵感、Lifi 操作、灵感回调都是空操作。 */
    @Composable
    private fun StyledContent(
        tasks: List<TaskItem>,
        style: TodayStyle,
        collapsed: Set<TodayPlan.Group>,
        lifiBrief: TodayLifiBrief?,
        focusSeconds: Long = TodaySample.FOCUS_SECONDS,
        ideas: List<CaptureStore.Idea> = TodaySample.ideas,
        scrollState: ScrollState? = null,
        columnsState: TodayColumnsState = remember { TodayColumnsState() },
    ) {
        TodayContent(
            tasks, TodaySample.categories, TodaySample.noHabits, TodaySample.now,
            collapsed = collapsed, style = style, focusSeconds = focusSeconds, ideas = ideas,
            lifiBrief = lifiBrief, lifiActions = TodaySample.lifiActions,
            callbacks = TodayCallbacks(onAddIdea = { true }, onOpenIdeas = {}),
            scrollState = scrollState ?: remember { ScrollState(0) }, zone = TodaySample.zone, columnsState = columnsState,
        )
    }

    /** `today-1300-{light,dark}`（单列）、`today-720-{light,dark}`（双列）：简洁样式，收起「尚未开始」，示例习惯（L296-324）。 */
    @Test
    fun rendersTodayPage() {
        for ((width, layout) in listOf(1300 to CardLayout.SINGLE, 720 to CardLayout.DOUBLE)) {
            val height = if (width > 1000) 760 else 1100
            ReferenceShots.renderAll("today-$width", width, height, clock = TodaySample.clock) {
                Page {
                    TodayContent(
                        TodaySample.pageTasks, TodaySample.categories, TodaySample.pageHabits, TodaySample.now,
                        collapsed = setOf(TodayPlan.Group.NOT_STARTED), layout = layout, zone = TodaySample.zone,
                    )
                }
            }.forEach { assertSize(it, width * 2, height * 2) }
        }
    }

    /**
     * 标准、完整样式（L326-363）：`today-standard-1300-light`、`today-full-1300-{light,dark}`、`today-full-720-light`、
     * `today-standard-720-light`。都是单列卡片、收起「尚未开始」；Lifi 状态按 `<样式>-<宽>-<配色>` 取（完成 / 等待确认 / 运行中）。
     */
    @Test
    fun rendersTodayStyles() {
        val combos = listOf(
            Triple(TodayStyle.STANDARD, false, 1300), Triple(TodayStyle.FULL, false, 1300), Triple(TodayStyle.FULL, true, 1300),
            Triple(TodayStyle.FULL, false, 720), Triple(TodayStyle.STANDARD, false, 720),
        )
        for ((style, dark, width) in combos) {
            val height = if (width > 1000) 1100 else 2000
            val key = "${style.rawValue}-$width-${if (dark) "dark" else "light"}"
            ReferenceShots.renderAll("today-${style.rawValue}-$width", width, height, clock = TodaySample.clock, schemes = listOf(dark)) {
                Page { StyledContent(TodaySample.styleTasks, style, setOf(TodayPlan.Group.NOT_STARTED), TodaySample.brief(key)) }
            }.forEach { assertSize(it, width * 2, height * 2) }
        }
    }

    /**
     * `today-full-long-top` / `today-full-long-scrolled`（L364-383）：完整样式、全部展开、14 行的 Lifi 回复，滚动 0 与 900
     * （Mac `scrollBy: 900`；2x 下 1800 px）。Windows 的右栏放得进视口，滚动后贴顶（Mac 贴底），只比左栏。
     */
    @Test
    fun rendersLongPage() {
        for ((name, offset) in listOf("top" to 0, "scrolled" to 900)) {
            val columns = TodayColumnsState()
            ReferenceShots.renderAll("today-full-long-$name", 1300, 900, clock = TodaySample.clock, schemes = listOf(false), suffix = false) {
                Page {
                    StyledContent(
                        TodaySample.manyTasks, TodayStyle.FULL, emptySet(), TodaySample.longBrief,
                        scrollState = remember { ScrollState(offset * 2) }, columnsState = columns,
                    )
                }
            }.forEach { assertSize(it, 2600, 1800) }
            // 左栏比右栏长得多：灵感、Lifi 都留在右栏。
            assertEquals(0, columns.moved, name)
        }
    }

    /**
     * `today-full-few-tasks`（L384-392）：只有 A、B 两个任务，Lifi 为介绍状态。右栏明显更长时末尾挪到左栏：与 Mac 一样
     * 只挪 Lifi（灵感仍在右栏，tests-shots §1.9、§8-a；A8=b 少了时间轴后右栏变矮，结果仍是 1）。
     */
    @Test
    fun rendersFewTasks() {
        val columns = TodayColumnsState()
        ReferenceShots.renderAll("today-full-few-tasks", 1300, 1100, clock = TodaySample.clock, schemes = listOf(false), suffix = false) {
            Page { StyledContent(TodaySample.fewTasks, TodayStyle.FULL, emptySet(), lifiBrief = null, columnsState = columns) }
        }.forEach { assertSize(it, 2600, 2200) }
        assertEquals(1, columns.moved)
    }

    /** `today-standard-needs-access`（L393-400）：标准样式、没有专注（「0分钟」灰色）、没有灵感，全部展开。日历授权面板不做（A8=b）。 */
    @Test
    fun rendersNeedsAccess() {
        ReferenceShots.renderAll("today-standard-needs-access", 1300, 760, clock = TodaySample.clock, schemes = listOf(false), suffix = false) {
            Page {
                TodayContent(
                    TodaySample.styleTasks, TodaySample.categories, TodaySample.noHabits, TodaySample.now,
                    style = TodayStyle.STANDARD, zone = TodaySample.zone,
                )
            }
        }.forEach { assertSize(it, 2600, 1520) }
    }

    /**
     * `today-scroll-fits` / `today-scroll-overflows`（L402-437）：习惯还没读完（转圈），「尚未开始」收起 / 展开（展开后超过一屏）。
     * 移植 Mac 的断言：两张图顶部 100pt 内、除最右侧滚动条那一条（gutter 0 + 4pt）外逐像素相同——滚动条出现时页面不变窄也不左移。
     */
    @Test
    fun layoutDoesNotShiftWhenScrollbarAppears() {
        val files = listOf("fits" to setOf(TodayPlan.Group.NOT_STARTED), "overflows" to emptySet()).map { (name, collapsed) ->
            ReferenceShots.renderAll("today-scroll-$name", 1300, 760, clock = TodaySample.clock, schemes = listOf(false), suffix = false) {
                Page {
                    TodayContent(
                        TodaySample.scrollTasks, TodaySample.categories, null, TodaySample.now,
                        collapsed = collapsed, zone = TodaySample.zone,
                    )
                }
            }
        }
        for (language in 0 until 2) {
            bitmap(files[0][language]).use { fits ->
                bitmap(files[1][language]).use { overflows ->
                    val scale = fits.width / 1300
                    val right = fits.width - SCROLLBAR_STRIP * scale
                    var differing = 0
                    for (y in 0 until 100 * scale step 2) {
                        for (x in 0 until right step 2) if (fits.getColor(x, y) != overflows.getColor(x, y)) differing++
                    }
                    assertEquals(0, differing, "滚动条出现后页面内容移动了：${files[0][language]}")
                }
            }
        }
    }

    /**
     * `window-today-{light,dark}`（L206-259）：1280×760 的主窗口内容区（Mac 图含标题栏与工具栏，Windows 只比标题栏以下），
     * 简洁样式、默认收起「尚未开始」、任务页默认的一列卡片；习惯显式选中导出日 [TodaySample.Window.DAY]（2026-12-14）。
     */
    @Test
    fun rendersMainWindowToday() = WindowTodayFixture.use { fixture ->
        ReferenceShots.renderAll("window-today", 1280, 760, clock = TodaySample.Window.clock) {
            MainContent(fixture.model, AppearancePrefs())
        }.forEach { assertSize(it, 2560, 1520) }
    }

    private fun bitmap(file: Path): Bitmap = Image.makeFromEncoded(Files.readAllBytes(file)).use { Bitmap.makeFromImage(it) }

    private fun assertSize(file: Path, width: Int, height: Int) {
        Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
            assertEquals(width to height, image.width to image.height, file.toString())
        }
    }

    private companion object {
        /** 比较时跳过的最右侧宽度（pt）：Mac `ScrollerGutter.width + 4`，Windows 的叠加滚动条不占宽度（gutter 0）。 */
        const val SCROLLBAR_STRIP = 4
    }
}
