package com.deadliner.windows.ui.habits

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.today.TodayCallbacks
import com.deadliner.windows.ui.today.TodayHabitColumn
import com.deadliner.windows.ui.today.TodaySample
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 习惯卡片、右键菜单与「今天」页习惯栏的交互（规格 04 §2、规格 03 §7；gaps §5.3 S2）。 */
@OptIn(ExperimentalTestApi::class)
class HabitCardTest {
    private var previous = Strings.language

    @BeforeTest
    fun setUp() {
        previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previous
    }

    /** 调用记录：`"primary:h1"`、`"open:h1"` …… */
    private val calls = mutableListOf<String>()

    private fun record(kind: String): (HabitItem) -> Unit = { calls += "$kind:${it.id}" }

    private fun ComposeUiTest.show(content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalClock provides TodaySample.clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false) {
                    ModalLayer(SheetHostState()) {
                        Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg).padding(16.dp)) {
                            Box(Modifier.width(340.dp)) { content() }
                        }
                    }
                }
            }
        }
    }

    private val water = TodaySample.habit("h2", "示例习惯 B", 500, 2000, quantity = true)
    private val pending = TodaySample.habit("h3", "示例习惯 C", 0, 1)

    @Test
    fun primaryButtonDoesNotOpenTheCard() = runDesktopComposeUiTest(600, 300) {
        show {
            HabitCardRow(water, null, onPrimaryAction = record("primary"), onOpen = record("open"), onArchive = record("archive"), onDelete = record("delete"))
        }
        onNodeWithTag(HabitTags.action("h2")).assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(listOf("primary:h2"), calls)
        onNodeWithText("示例习惯 B").performClick()
        waitForIdle()
        assertEquals(listOf("primary:h2", "open:h2"), calls)
        // 进度胶囊、右上角、「+250」。
        onNodeWithText("500/2000 ml").assertExists()
        onNodeWithText("每天").assertExists()
        onNodeWithText("+250").assertExists()
    }

    @Test
    fun primaryButtonIsDisabledWithoutCallbackOrWhenCoreSaysNo() = runDesktopComposeUiTest(600, 400) {
        var habit by mutableStateOf(pending)
        var withCallback by mutableStateOf(false)
        show {
            HabitCardRow(habit, null, onPrimaryAction = if (withCallback) record("primary") else null, onOpen = record("open"))
        }
        onNodeWithTag(HabitTags.action("h3")).assertIsNotEnabled()
        withCallback = true
        waitForIdle()
        onNodeWithTag(HabitTags.action("h3")).assertIsEnabled()
        habit = pending.copy(canApplyPrimaryAction = false)
        waitForIdle()
        onNodeWithTag(HabitTags.action("h3")).assertIsNotEnabled()
        assertEquals(emptyList(), calls)
    }

    /**
     * 打卡圆圈的墨迹直径是 21（Mac `circle` / `checkmark.circle.fill` 21 号在参考图 `today-1300-light` 里 954–975），
     * 不是 Fluent 图标的 22.5；已完成时对勾镂空（圆心附近的拐点处不是圆的颜色）。2 倍渲染，容差 1 px。
     */
    @Test
    fun checkCircleInkIs21PointsWide() = runDesktopComposeUiTest(1200, 400) {
        var habit by mutableStateOf(pending)
        show {
            CompositionLocalProvider(LocalDensity provides Density(2f)) { HabitCardRow(habit, null, onPrimaryAction = record("primary")) }
        }
        fun inkWidth(): Int {
            val map = onNodeWithTag(HabitTags.action("h3")).captureToImage().toPixelMap()
            val background = map[0, 0]
            fun isInk(x: Int, y: Int) = map[x, y].let { c ->
                maxOf(kotlin.math.abs(c.red - background.red), kotlin.math.abs(c.green - background.green), kotlin.math.abs(c.blue - background.blue)) > 0.1f
            }
            val columns = (0 until map.width).filter { x -> (0 until map.height).any { y -> isInk(x, y) } }
            return columns.last() - columns.first() + 1
        }
        waitForIdle()
        assertTrue(inkWidth() in 41..43, "empty circle ink ${inkWidth()} px")
        habit = pending.copy(isCompleted = true)
        waitForIdle()
        assertTrue(inkWidth() in 41..43, "filled circle ink ${inkWidth()} px")
        val map = onNodeWithTag(HabitTags.action("h3")).captureToImage().toPixelMap()
        // 圆的左侧是实心，拐点 (0.43, 0.667) 处镂空透出卡片底色。
        fun at(x: Float, y: Float) = map[(map.width / 2f + (x - 0.5f) * 42).toInt(), (map.height / 2f + (y - 0.5f) * 42).toInt()]
        assertTrue(at(0.15f, 0.5f) != at(0.43f, 0.66f), "check is knocked out")
    }

    @Test
    fun contextMenuOffersEditArchiveAndDelete() = runDesktopComposeUiTest(600, 400) {
        show {
            HabitCardRow(pending, null, onPrimaryAction = record("primary"), onOpen = record("open"), onArchive = record("archive"), onDelete = record("delete"))
        }
        fun choose(label: String) {
            onNodeWithTag(HabitTags.card("h3")).performMouseInput { rightClick(center) }
            waitForIdle()
            onNodeWithText("编辑").assertExists()
            onNodeWithText("归档").assertExists()
            onNodeWithText("删除").assertExists()
            onNodeWithText(label).performClick()
            waitForIdle()
        }
        choose("归档")
        choose("删除")
        choose("编辑")
        assertEquals(listOf("archive:h3", "delete:h3", "open:h3"), calls)
    }

    @Test
    fun withoutOpenThereIsNoMenuAndNoTap() = runDesktopComposeUiTest(600, 300) {
        show { HabitCardRow(pending, null, onArchive = record("archive"), onDelete = record("delete")) }
        onNodeWithTag(HabitTags.card("h3")).performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithText("归档").assertDoesNotExist()
        onNodeWithText("示例习惯 C").performClick()
        waitForIdle()
        assertEquals(emptyList(), calls)
    }

    @Test
    fun habitColumnShowsItsThreeHeaderStatesEmptyTextAndPeriodGoals() = runDesktopComposeUiTest(600, 900) {
        var habits by mutableStateOf<TodayPlan.Habits?>(null)
        show { TodayHabitColumn(habits, TodaySample.categories) }

        // 习惯还没跟到今天：只有转圈。
        onNodeWithTag(HabitTags.BUSY).assertExists()
        onNodeWithText("今日习惯").assertDoesNotExist()
        onNodeWithTag(HabitTags.PROGRESS_RING).assertDoesNotExist()

        habits = TodaySample.noHabits
        waitForIdle()
        onNodeWithTag(HabitTags.BUSY).assertDoesNotExist()
        onNodeWithText("今日习惯").assertExists()
        onNodeWithText("0%").assertExists()
        onNodeWithText("今天没有日常习惯").assertExists()
        onNodeWithText("今天没有需要打卡的习惯").assertExists()
        onNodeWithText("周期目标").assertDoesNotExist()

        habits = TodaySample.pageHabits
        waitForIdle()
        onNodeWithText("33%").assertExists()
        onNodeWithText("还有 2 个待打卡").assertExists()
        onNodeWithText("今天没有需要打卡的习惯").assertDoesNotExist()
        onNodeWithText("周期目标").assertExists()
        onNodeWithText("本周 1/3 次").assertExists()
        onNodeWithText("学习").assertExists() // h1 的分类
        for (id in listOf("h1", "h2", "h3", "h4")) onNodeWithTag(HabitTags.card(id)).assertExists()

        // 只有周期目标：没有日常习惯（0/0 → 0%），不显示空状态文字。
        habits = TodayPlan.Habits(emptyList(), TodaySample.pageHabits.period)
        waitForIdle()
        onNodeWithText("今天没有日常习惯").assertExists()
        onNodeWithText("今天没有需要打卡的习惯").assertDoesNotExist()
        onNodeWithText("周期目标").assertExists()

        habits = TodayPlan.Habits(listOf(TodaySample.habit("h1", "示例习惯 A", 1, 1)), emptyList())
        waitForIdle()
        onNodeWithText("今天的习惯都完成了").assertExists()
        onNodeWithText("100%").assertExists()
        onNodeWithText("周期目标").assertDoesNotExist()
    }

    @Test
    fun habitColumnPassesTheCallbacksToEveryCard() = runDesktopComposeUiTest(600, 900) {
        val callbacks = TodayCallbacks(
            onHabitPrimary = record("primary"),
            onHabitOpen = record("open"),
            onHabitArchive = record("archive"),
            onHabitDelete = record("delete"),
        )
        show { TodayHabitColumn(TodaySample.pageHabits, TodaySample.categories, callbacks = callbacks) }
        onNodeWithTag(HabitTags.action("h3")).performClick()
        onNodeWithTag(HabitTags.action("h4")).performClick()
        onNodeWithText("示例习惯 A").performClick()
        onNodeWithTag(HabitTags.card("h4")).performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithText("删除").performClick()
        waitForIdle()
        assertEquals(listOf("primary:h3", "primary:h4", "open:h1", "delete:h4"), calls)
    }

    /** 没有传回调（参考图 `today-1300-*` 的做法）：打卡按钮都禁用，也没有右键菜单。 */
    @Test
    fun readOnlyColumnDisablesEveryPrimaryButton() = runDesktopComposeUiTest(600, 900) {
        show { TodayHabitColumn(TodaySample.pageHabits, TodaySample.categories) }
        onAllNodesWithTag(HabitTags.action("h1")).assertCountEquals(1)
        for (id in listOf("h1", "h2", "h3", "h4")) onNodeWithTag(HabitTags.action(id)).assertIsNotEnabled()
        onNodeWithTag(HabitTags.card("h1")).performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithText("归档").assertDoesNotExist()
    }
}
