package com.deadliner.windows.ui.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.HabitEditorModel
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListStore
import com.deadliner.windows.stores.HabitPage
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.CardGrid
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.SearchField
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.readableWidth
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Add
import io.github.composefluent.icons.regular.ChevronLeft
import io.github.composefluent.icons.regular.ChevronRight
import io.github.composefluent.icons.regular.Target
import kotlin.math.roundToInt

/** 习惯页的测试标签（卡片、打卡按钮、圆环见 [HabitTags]）。 */
object HabitsPageTags {
    const val PREVIOUS_WEEK = "habits.header.previousWeek"
    const val TODAY = "habits.header.today"
    const val NEXT_WEEK = "habits.header.nextWeek"
    const val NEW_HABIT = "habits.header.newHabit"
    const val SEARCH = "habits.header.search"
    const val EMPTY = "habits.empty"

    /** 一周日期条的一格；[date] 是 `yyyy-MM-dd`。 */
    fun day(date: String) = "habits.day.$date"
}

/**
 * 习惯页（Mac `HabitsView`，Features/Habits/HabitsView.swift:5-57）：头部条（上一周、今天、下一周、新建习惯、搜索）+ 主色氛围光 +
 * [HabitsContent]。编辑器、删除确认与出错提示在 [HabitSheetsHost]（整窗层），不在这里。
 *
 * - 出现时跟到新的一天（Mac `.onAppear` 的 `rollOverIfNeeded`）；停留期间跨天由 `AppModel` 处理。
 * - 「今天」取 [AppModel.today]，每到整分钟重新看一次（汇总 A27）。
 * - 所选日期、搜索词都在 `HabitListStore` 里（切页保留，重启不保留）；单列 / 双列 / 三列与任务页共用一个设置。
 */
@Composable
fun HabitsPage(model: AppModel) {
    val store = model.habitList
    val settings = model.settings
    val t = LocalPalette.current
    val revision by settings.revision.collectAsState()
    val state by store.state.collectAsState()
    val categories by model.taskList.categories.collectAsState()
    val tick = rememberMinuteTick()
    val today = remember(tick) { model.today() }
    val layout = remember(revision) { CardLayout.fromStorage(settings.string(Tokens.CardLayout.storageKey)) }
    val actions = rememberHabitRowActions(model)
    val content = HabitPage.content(state, store.searchText, today)

    LaunchedEffect(store) { store.rollOverIfNeeded() }

    PageScaffold(
        header = {
            PageHeader(tr("习惯"), content.subtitle.ifEmpty { null }) {
                HabitsHeaderCommands(
                    store = store,
                    isTodaySelected = content.isTodaySelected,
                    onNewHabit = { model.openHabitEditor(HabitEditorModel.newDraft(model.today())) },
                )
            }
        },
        atmosphereTone = t.primary,
    ) {
        HabitsContent(
            content = content,
            categories = categories,
            layout = layout,
            onSelectDate = store::select,
            onPrimaryAction = actions.primary,
            onOpen = actions.open,
            onArchive = actions.archive,
            onDelete = actions.delete,
        )
    }
}

/**
 * 头部条右侧的命令（HabitsView.swift:37, 41-55）：上一周、今天（选中的就是今天时禁用）、下一周、新建习惯、搜索框。
 * 都没有快捷键：Ctrl+N 是全局的「新建任务」，搜索框随全局的 Ctrl+F 聚焦。
 */
@Composable
private fun RowScope.HabitsHeaderCommands(store: HabitListStore, isTodaySelected: Boolean, onNewHabit: () -> Unit) {
    CommandBarButton(Icons.Regular.ChevronLeft, tr("上一周"), { store.shiftWeek(-1) }, Modifier.testTag(HabitsPageTags.PREVIOUS_WEEK))
    CommandBarButton(
        tr("今天"), tooltip = tr("回到今天"), onClick = { store.goToToday() },
        modifier = Modifier.testTag(HabitsPageTags.TODAY), enabled = !isTodaySelected,
    )
    CommandBarButton(Icons.Regular.ChevronRight, tr("下一周"), { store.shiftWeek(1) }, Modifier.testTag(HabitsPageTags.NEXT_WEEK))
    CommandBarButton(Icons.Regular.Add, tr("新建习惯"), onNewHabit, Modifier.testTag(HabitsPageTags.NEW_HABIT))
    // 宽度同任务页的搜索框：287，窄窗口可以缩到 160。
    SearchField(
        value = store.searchText,
        onValueChange = { store.searchText = it },
        placeholder = tr("搜索习惯"),
        modifier = Modifier.testTag(HabitsPageTags.SEARCH).weight(1f, fill = false).widthIn(min = 160.dp, max = 287.dp),
    )
}

/**
 * 习惯页主体（Mac `HabitsContent`，HabitsView.swift:60-148），不依赖 AppModel，截图测试直接用；不画底色。整块一起滚动：
 * 概览（圆环 112、一周日期条，上下各 8）、出错说明、空状态、最多三组卡片，之间都隔 18；左右 24、上 16、下 100，
 * 内容最宽按 [layout]（760 / 1320 / 1800）居中。
 *
 * [content] 由 [HabitPage.content] 从 `HabitListState`、搜索词和「今天」算出；回调为 null 时对应的操作不可用（同 Mac 的可选闭包）。
 */
@Composable
fun HabitsContent(
    content: HabitPage.Content,
    categories: Map<String, CategoryItem>,
    modifier: Modifier = Modifier,
    layout: CardLayout = CardLayout.SINGLE,
    onSelectDate: ((date: String) -> Unit)? = null,
    onPrimaryAction: ((HabitItem) -> Unit)? = null,
    onOpen: ((HabitItem) -> Unit)? = null,
    onArchive: ((HabitItem) -> Unit)? = null,
    onDelete: ((HabitItem) -> Unit)? = null,
) {
    val t = LocalPalette.current
    val scroll = rememberScrollState()
    val scrollbarActivity = rememberScrollbarActivity()
    Box(modifier.fillMaxSize().revealsScrollbar(scrollbarActivity)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 100.dp)
                .readableWidth(layout.maxContentWidth.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Overview(content, onSelectDate)
            content.errorText?.let { Text(it, style = DeadlinerType.callout, color = t.error) }
            content.emptyMessage?.let { EmptyState(it) }
            for (section in content.sections) {
                key(section.kind) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            section.title,
                            style = DeadlinerType.body.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.headlineLineHeight),
                            color = t.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        CardGrid(section.items, layout.columnCount, key = { it.id }) { habit ->
                            HabitCardRow(
                                habit = habit,
                                category = habit.categoryId?.let(categories::get),
                                onPrimaryAction = onPrimaryAction,
                                onOpen = onOpen,
                                onArchive = onArchive,
                                onDelete = onDelete,
                            )
                        }
                    }
                }
            }
        }
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(scroll),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp),
            scrollbarActivity,
        )
    }
}

/** 完成度圆环 + 一周日期条（每格等宽，整条最宽 640），不加外框（HabitsView.swift:105-119）。 */
@Composable
private fun Overview(content: HabitPage.Content, onSelectDate: ((String) -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProgressRing(content.fraction, size = 112.dp)
        WeekStrip(content.week, onSelectDate, Modifier.readableWidth(640.dp))
    }
}

/**
 * 一周日期条：每天占同样宽的一段，格子放在段的正中。不用 `Row` + `weight`：宽度除不尽 7 时，它把多出的像素依次加给前几段，
 * 中间的格子会偏 1 像素，选中的圆与上面的圆环对不齐（参考图 `habits-*` 两者同一条中线）。
 */
@Composable
private fun WeekStrip(week: List<HabitPage.WeekCell>, onSelectDate: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    Layout(
        content = {
            for (cell in week) {
                // 按日期为键：翻周后不沿用上一周那一格的悬停、焦点状态。
                key(cell.date) { WeekDayCell(cell, onSelectDate?.let { select -> { select(cell.date) } }) }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val cells = measurables.map { it.measure(Constraints()) }
        val width = constraints.maxWidth
        layout(width, cells.maxOfOrNull { it.height } ?: 0) {
            cells.forEachIndexed { index, cell ->
                cell.placeRelative((width * (index + 0.5f) / cells.size - cell.width / 2f).roundToInt(), 0)
            }
        }
    }
}

/** 空状态（HabitsView.swift:139-147）：`target` 图标 36 + 文字（callout），上下各 40。 */
@Composable
private fun EmptyState(message: String) {
    val t = LocalPalette.current
    Column(
        Modifier.testTag(HabitsPageTags.EMPTY).fillMaxWidth().padding(vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SymbolIcon(Icons.Regular.Target, 36f, t.onSurfaceVariant)
        Text(message, style = DeadlinerType.callout, color = t.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}
