package com.deadliner.windows.ui.habits

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.components.SwiftEaseOut
import com.deadliner.windows.ui.tasks.CardSweepPlayed
import com.deadliner.windows.ui.today.TodayHabitColumn
import com.deadliner.windows.ui.today.TodaySample
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 习惯栏与习惯卡片的自检图（参考图里没有单独的习惯栏，`frame-` 开头）：
 *
 * - `frame-today-habits-{light,dark}`：340 × 450，只有 `TodayHabitColumn(TodaySample.pageHabits)`，与参考图
 *   `today-1300-*` 右栏（x 936…1276、y 107 起）同内容、同坐标原点，可直接裁出来对照。
 * - `frame-today-habits-states-{light,dark}`：转圈（`habits = null`）与空状态并排。
 * - `frame-habit-cards-{light,dark}`：习惯页（04）会出现的变体：不需要打卡（0.7 不透明）、各种提示、计量型已完成、有备注、可以打卡。
 */
class HabitScreenshotTest {
    private var sweep = true

    @Test
    fun progressBarAndRingUseHalfSecondEaseOutUnlessMotionIsReduced() {
        val animation = habitProgressAnimation(reduceMotion = false)
        assertEquals(500, animation.durationMillis)
        assertEquals(0, animation.delay)
        assertEquals(SwiftEaseOut, animation.easing)
        assertEquals(0, habitProgressAnimation(reduceMotion = true).durationMillis)
    }

    @BeforeTest
    fun setUp() {
        sweep = CardSweepPlayed.enabled
        CardSweepPlayed.enabled = false
    }

    @AfterTest
    fun tearDown() {
        CardSweepPlayed.enabled = sweep
    }

    @Test
    fun rendersTheTodayHabitColumn() {
        val files = ReferenceShots.renderAll("frame-today-habits", 340, 450, clock = TodaySample.clock) {
            ModalLayer(SheetHostState()) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                    TodayHabitColumn(TodaySample.pageHabits, TodaySample.categories)
                }
            }
        }
        assertEquals(4, files.size)
        assertTrue(files.all { Files.size(it) > 0 })
    }

    @Test
    fun rendersLoadingAndEmptyStates() {
        ReferenceShots.renderAll("frame-today-habits-states", 720, 240, clock = TodaySample.clock) {
            Row(
                Modifier.fillMaxSize().background(LocalPalette.current.pageBg).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                TodayHabitColumn(null, TodaySample.categories, Modifier.width(340.dp))
                TodayHabitColumn(TodaySample.noHabits, TodaySample.categories, Modifier.width(340.dp))
            }
        }
    }

    @Test
    fun rendersCardVariants() {
        fun item(id: String, name: String, done: Int, target: Int) = HabitItem(id = id, name = name, doneCount = done, targetCount = target)
        val cards = listOf(
            item("v1", "早起", 0, 1).copy(isDue = false, dueReason = "WEEKDAY_NOT_SELECTED", canApplyPrimaryAction = false, weekdaysMask = 0b101),
            item("v2", "背单词", 0, 1).copy(scheduleKind = HabitScheduleKind.ALGORITHM, isDue = false, hintKind = "NEXT_REVIEW_IN", daysUntil = 2, canApplyPrimaryAction = false),
            item("v3", "喝水", 2000, 2000).copy(actionKind = HabitPrimaryActionKind.ADD_QUANTITY, actionAmount = 250, unit = "ml", categoryId = "c3"),
            item("v4", "阅读一本很长很长很长很长很长很长很长的书", 3, 8).copy(
                goalWindow = HabitGoalWindow.MONTH, note = "备注也很长很长很长很长很长很长很长很长很长", weekdaysMask = 0b001_1111, categoryId = "c2",
            ),
            item("v5", "跑步", 1, 3).copy(goalWindow = HabitGoalWindow.WEEK, weekdaysMask = 0b110_0000),
            item("v6", "跳绳", 0, 1000).copy(actionKind = HabitPrimaryActionKind.ADD_QUANTITY, actionAmount = 1000, unit = "次"),
        )
        ReferenceShots.renderAll("frame-habit-cards", 420, 560, clock = TodaySample.clock) {
            ModalLayer(SheetHostState()) {
                Column(
                    Modifier.fillMaxSize().background(LocalPalette.current.pageBg).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (habit in cards) {
                        HabitCardRow(habit, habit.categoryId?.let(TodaySample.categories::get), onPrimaryAction = {}, onOpen = {})
                    }
                }
            }
        }
    }
}
