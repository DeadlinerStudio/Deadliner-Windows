package com.deadliner.windows.ui.habits

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.stores.HabitDay
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.stores.HabitPage
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.ReadmeFrame
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.sidebar.Sidebar
import com.deadliner.windows.ui.tasks.SampleTasks
import com.deadliner.windows.ui.today.TodaySample
import com.deadliner.windows.ui.today.WindowTodayFixture
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 习惯页的示例数据（Mac `TaskListSnapshotTests.swift:81-115, 493-542`）。一周从**周日**开始（Mac 测试用 `Calendar.current`），
 * 2027-01-10～16，每天完成 `i % 3` / 3；「今天」是导出时刻的日期 2026-12-14，所以没有一格高亮成今天。示例文字是数据，不走 `tr()`。
 */
internal object HabitSample {
    val today: LocalDate = LocalDate.now(ReferenceShots.exportClock)
    val categories = SampleTasks.categories

    val week: List<HabitDay> = (0 until 7).map { i ->
        HabitDay(LocalDate.of(2027, 1, 10).plusDays(i.toLong()).toString(), completed = i % 3, total = 3, fraction = (i % 3) / 3.0)
    }

    fun habit(
        id: String, name: String, done: Int, target: Int, quantity: Boolean = false, window: HabitGoalWindow = HabitGoalWindow.SCHEDULED_DAY,
        due: Boolean = true, completed: Boolean = false, category: String? = null,
    ) = HabitItem(
        id = id, name = name, categoryId = category, doneCount = done, targetCount = target, isCompleted = completed, canApplyPrimaryAction = due,
        actionKind = if (quantity) HabitPrimaryActionKind.ADD_QUANTITY else HabitPrimaryActionKind.CHECK_OFF,
        actionAmount = if (quantity) 250 else 1, unit = if (quantity) "ml" else null, goalWindow = window,
        scheduleKind = HabitScheduleKind.WEEKLY_DAYS, isDue = due, dueReason = if (due) "DUE" else "WEEKDAY_NOT_SELECTED",
    )

    val daily = listOf(
        habit("1", "示例习惯 A", 1, 1, completed = true, category = "c2"),
        habit("2", "示例习惯 B", 500, 2000, quantity = true),
        habit("3", "示例习惯 C", 0, 1, category = "c3"),
    )
    val period = listOf(habit("4", "示例习惯 D", 2, 3, window = HabitGoalWindow.WEEK))
    val upcoming = listOf(habit("5", "示例习惯 E", 0, 1, due = false))

    fun state(
        selected: Int = 3,
        daily: List<HabitItem> = this.daily,
        period: List<HabitItem> = this.period,
        upcoming: List<HabitItem> = this.upcoming,
    ) = HabitListState(
        selectedDate = week[selected].date, dailyHabits = daily, periodGoals = period, upcomingReviews = upcoming, week = week, isLoading = false,
    )
}

/** 习惯页的离屏截图（与 reference/{zh-Hans,en}/ 的同名图并排比对）。`frame-` 开头的没有参考图。 */
class HabitsScreenshotTest {
    /** `habits-*`（1240×680）：Mac 测试里侧栏被撑到一半宽（620）；没有传回调，打卡按钮全部变淡。 */
    @Test
    fun rendersHabitsAtReferenceSize() {
        ReferenceShots.renderAll("habits", 1240, 680) {
            OnPage {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(620.dp).fillMaxHeight()) {
                        Sidebar(
                            page = Page.HABITS, onSelect = {}, nickname = null, onEditProfile = {}, badge = { 0 },
                            syncStatus = null, onSyncNow = null,
                        )
                    }
                    HabitsContent(HabitPage.content(HabitSample.state(), "", HabitSample.today), HabitSample.categories, Modifier.weight(1f))
                }
            }
        }.forEach { assertSize(it, 2480, 1360) }
    }

    /** `readme-habits-*`（1000×640）：标题两行是测试里写死的中文（「今天」不是页面副标题的「今日」），英文图也一样。 */
    @Test
    fun rendersReadmeHabits() {
        val state = HabitSample.state(selected = 4, period = emptyList(), upcoming = emptyList())
        ReferenceShots.renderAll("readme-habits", 1000, 640) {
            ReadmeFrame("习惯", "今天 1/3") {
                HabitsContent(HabitPage.content(state, "", HabitSample.today), HabitSample.categories)
            }
        }.forEach { assertSize(it, 2000, 1280) }
    }

    /** `window-habits-*`（1280×760）：临时库里的真实 AppModel，「今天」= 选中 = 2026-12-14，一周从周一开始。 */
    @Test
    fun rendersMainWindowWithHabits(): Unit = WindowTodayFixture.use { fixture ->
        fixture.model.page = Page.HABITS
        ReferenceShots.renderAll("window-habits", 1280, 760, clock = TodaySample.Window.clock) { MainContent(fixture.model, AppearancePrefs()) }
            .forEach { assertSize(it, 2560, 1520) }
    }

    /** 自检图：双列（不满的一行不拉宽）、三列、空状态、搜索空状态 + 出错说明。 */
    @Test
    fun rendersSelfCheckFrames() {
        for (layout in listOf(CardLayout.DOUBLE, CardLayout.TRIPLE)) {
            ReferenceShots.renderAll("frame-habits-${layout.storageValue}", 1200, 560) {
                OnPage {
                    // 星期、分组标题随语言，所以在渲染时算。
                    val content = HabitPage.content(HabitSample.state(), "", HabitSample.today)
                    HabitsContent(content, HabitSample.categories, layout = layout, onSelectDate = {}, onPrimaryAction = {}, onOpen = {}, onArchive = {}, onDelete = {})
                }
            }
        }
        val empty = HabitListState(selectedDate = HabitSample.week[1].date, week = HabitSample.week, isLoading = false)
        ReferenceShots.renderAll("frame-habits-empty", 700, 420) {
            OnPage { HabitsContent(HabitPage.content(empty, "", LocalDate.of(2027, 1, 12)), emptyMap()) }
        }
        ReferenceShots.renderAll("frame-habits-search-empty", 700, 440) {
            OnPage { HabitsContent(HabitPage.content(empty.copy(errorMessage = "SQLITE_BUSY"), "示例", LocalDate.of(2027, 1, 12)), emptyMap()) }
        }
    }

    /** 页面底色 + 模态层（右键菜单需要）。 */
    @Composable
    private fun OnPage(content: @Composable () -> Unit) {
        ModalLayer(SheetHostState()) { Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) { content() } }
    }

    private fun assertSize(file: Path, width: Int, height: Int) {
        Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
            assertEquals(width to height, image.width to image.height, file.toString())
        }
    }
}
