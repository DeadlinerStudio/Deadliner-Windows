package com.deadliner.windows.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.habits.BusyRing
import com.deadliner.windows.ui.habits.HabitCardRow
import com.deadliner.windows.ui.habits.HabitTags
import com.deadliner.windows.ui.habits.ProgressRing

/**
 * 「今天」页的习惯栏（Mac `TodayContent.habitColumn`，TodayView.swift:515-574）。两栏时宽 340、在右栏；上下排列时占满。
 *
 * - [habits] 为 null（习惯还没读完、读取失败，或习惯页停在别的日期还没跟回今天）：整栏只有一个转圈，最小高 120，
 *   没有头部（Mac `ProgressView`）。读取失败的文字由页面的「读取失败：…」显示（TodayView.swift:133，S1）。
 * - 头部（:537-551）：`ProgressRing(fraction, 64)` + 「今日习惯」（headline）/ 状态（callout：「今天没有日常习惯」
 *   「今天的习惯都完成了」「还有 N 个待打卡」，[TodayPlan.Habits.status]），间距 14，下边多留 6。
 * - 一个习惯也没有：「今天没有需要打卡的习惯」（callout、次要文字色、水平居中、上下 24）。
 * - 日常习惯一列 `HabitCardRow`（行距 10）；有周期目标时小标题「周期目标」（上边多留 8）再一列。
 *   日常习惯那一列即使为空也占一个位置（Mac 的空 `VStack` 也算一项，前后照样有 8 的间距；参考图
 *   `today-full-1300-light` 里空状态文字与「灵感」之间实测 22 + 8）。
 * - 回调取 [callbacks] 的 `onHabitPrimary` / `onHabitOpen` / `onHabitArchive` / `onHabitDelete`；
 *   页面可以用 `rememberHabitRowActions(model)`（`ui/habits/HabitSheets.kt`）的四个操作填进 [TodayCallbacks]。
 */
@Composable
fun TodayHabitColumn(
    habits: TodayPlan.Habits?,
    categories: Map<String, CategoryItem>,
    modifier: Modifier = Modifier,
    callbacks: TodayCallbacks = TodayCallbacks(),
) {
    val t = LocalPalette.current
    Column(modifier.testTag(HabitTags.COLUMN), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (habits == null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) { BusyRing(Modifier.testTag(HabitTags.BUSY)) }
            return@Column
        }
        HabitHeader(habits)
        if (habits.isEmpty) {
            Text(
                tr("今天没有需要打卡的习惯"),
                style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight),
                color = t.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
            )
        }
        HabitRows(habits.daily, categories, callbacks)
        if (habits.period.isNotEmpty()) {
            Text(
                tr("周期目标"),
                // 13pt 一行 16（同 headline，SwiftUI 实测）；不固定时 Compose 排成 18，周期目标整组下移 2pt。
                style = DeadlinerType.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold).withLineHeight(DeadlinerType.headlineLineHeight),
                color = t.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(top = 8.dp, start = 4.dp),
            )
            HabitRows(habits.period, categories, callbacks)
        }
    }
}

/** 头部：圆环 + 标题与状态（TodayView.swift:537-551）。 */
@Composable
private fun HabitHeader(habits: TodayPlan.Habits) {
    val t = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProgressRing(habits.fraction, size = 64.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                tr("今日习惯"),
                style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight),
                color = t.onSurface,
            )
            Text(
                habits.status,
                style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight),
                color = t.onSurfaceVariant,
            )
        }
    }
}

/** 一列习惯卡片（Mac `habitRows`，TodayView.swift:559-567；行距 `MiuixCard.gap` = 10）。 */
@Composable
private fun HabitRows(items: List<HabitItem>, categories: Map<String, CategoryItem>, callbacks: TodayCallbacks) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Card.gap.dp)) {
        for (habit in items) {
            key(habit.id) {
                HabitCardRow(
                    habit = habit,
                    category = habit.categoryId?.let(categories::get),
                    onPrimaryAction = callbacks.onHabitPrimary,
                    onOpen = callbacks.onHabitOpen,
                    onArchive = callbacks.onHabitArchive,
                    onDelete = callbacks.onHabitDelete,
                )
            }
        }
    }
}
