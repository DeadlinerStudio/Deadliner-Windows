package com.deadliner.windows.ui.today

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.stores.CardSweep
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.BOX_FACTOR
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.SwiftEaseOut
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import com.deadliner.windows.ui.components.scrollbarGutter
import com.deadliner.windows.ui.tasks.LocalCardSweep
import com.deadliner.windows.ui.tasks.TaskCard
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.CheckmarkStarburst
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 「今天」页主体（Mac `TodayContent`，TodayView.swift:243-363）：不依赖 Core，数据进、回调出，截图测试直接渲染。
 * 没有背景（截图时外面套 `pageBg`，同 Mac `.background(tokens.pageBg)`）。
 *
 * 参数与 Mac 逐项对应（顺序略有调整，回调收进 [callbacks]）；Windows 另加 [scrollState]（截图传初始偏移，Mac 测试用 `scrollBy`）、
 * [zone]（默认取 `LocalClock`）和 [columnsState]（两栏平衡与跟随的结果，测试读）。不移植 `calendar`、`onAllowCalendar`、
 * `onOpenTask`（A8=b，gaps §1.1）。
 *
 * 版面（today-layout §5、§7-§9，gaps §1.8、C13、C14）：
 * - 可用宽度 = 容器宽度 − `scrollbarGutter()`（Mac `ScrollerGutter`，:305）：「始终显示滚动条」时预留 12，滚动条放进这段里
 *   （`alwaysVisible = PlatformScrollbars.alwaysVisible`）；否则为 0，滚动条叠在内容上、静止时不显示。
 * - 内容块宽 = 可用宽度，靠左（:354-355）；里面左右 24、上 16、下 100，内容最宽 1400、居中（`readableWidth`，:350-353）。
 *   竖排、模块间距 22（:309）：概要（[TodaySummary]）→ 专注条（`style.showsFocus` 时 `TodayFocusBar()`，没有进行中的专注时它
 *   不占位）→ 读取失败（`tr("读取失败：%@", errorMessage)`，callout、错误色，:312-316）→ 两栏 / 单栏（[TodayColumns]）。
 * - 宽度 ≥ 860：左栏任务（完整样式上方 7 天条），右栏 340 宽：`sideTop` = 习惯栏，之后是 extras（灵感、Lifi）；
 *   右栏明显更长时 extras 末尾挪到左栏（`TodayBalance.moved`）；右栏跟随滚动（`TodayStickyColumn.shift`，viewportTop = 0）。
 *   窄窗口：习惯 → 任务 → extras。
 * - `sideTop` 只有习惯栏：Mac 在习惯栏上面放日程 / 时间轴（`style.showsAgenda`，:422-429），Windows 由
 *   `TodayPlatform.showsCalendar`（= false，A8=b）关掉这一块，`TodayStyle` 的开关本身与 Mac 一致。
 * - 任务卡片列数 `TodayPlan.taskColumnCount(width, layout)`（:294-299）；分组标题点按折叠（[TodayCallbacks.onCollapsedChange]，
 *   0.2 s easeOut，:467）。
 * - Lifi 卡片只显示今天的 brief：`TodayLifiBrief.forToday(lifiBrief, now, zone)`（:452-455）；[lifiActions] 为 null 时不显示卡片。
 * - 卡片进度动画的 sweep 用 `LocalCardSweep provides sweep`（同任务页，:359）。
 */
@Composable
fun TodayContent(
    tasks: List<TaskItem>,
    categories: Map<String, CategoryItem>,
    habits: TodayPlan.Habits?,
    now: Instant,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    errorMessage: String? = null,
    collapsed: Set<TodayPlan.Group> = emptySet(),
    layout: CardLayout = CardLayout.SINGLE,
    sweep: CardSweep = CardSweep(),
    style: TodayStyle = TodayStyle.CLASSIC,
    focusSeconds: Long = 0,
    ideas: List<CaptureStore.Idea> = emptyList(),
    lifiBrief: TodayLifiBrief? = null,
    lifiActions: TodayLifiActions? = null,
    callbacks: TodayCallbacks = TodayCallbacks(),
    scrollState: ScrollState = rememberScrollState(),
    zone: ZoneId = LocalClock.current.zone,
    columnsState: TodayColumnsState = remember { TodayColumnsState() },
) {
    val t = LocalPalette.current
    val groups = TodayPlan.groups(tasks, now, zone, splitTomorrow = style.splitsTomorrow, includeCompleted = style.showsCompleted)
    val activity = rememberScrollbarActivity()
    val alwaysVisible = PlatformScrollbars.alwaysVisible
    BoxWithConstraints(modifier.fillMaxSize().revealsScrollbar(activity)) {
        // 先扣掉滚动条的宽度：内容超过一屏、滚动条出现时，卡片的位置和宽度不变（Mac :304-305）。
        val width = (maxWidth - scrollbarGutter()).coerceAtLeast(0.dp)
        val columns = TodayPlan.taskColumnCount(width.value, layout)
        val viewportHeight = maxHeight
        CompositionLocalProvider(LocalCardSweep provides sweep) {
            Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                Column(
                    Modifier
                        .testTag(TodayTags.CONTENT)
                        .width(width)
                        .padding(start = TodayMetrics.pagePadding, end = TodayMetrics.pagePadding, top = TodayMetrics.topPadding, bottom = TodayMetrics.bottomPadding)
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .widthIn(max = TodayPlan.MAX_WIDTH.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(TodayMetrics.moduleSpacing),
                ) {
                    TodaySummary(groups, TodayPlan.ongoing(tasks, now).size, habits, focusSeconds, style, width.value)
                    if (style.showsFocus) TodayFocusBar()
                    if (errorMessage != null) {
                        Text(
                            tr("读取失败：%@", errorMessage),
                            Modifier.testTag(TodayTags.ERROR),
                            style = DeadlinerType.callout,
                            color = t.error,
                        )
                    }
                    val extras = buildList<@Composable () -> Unit> {
                        val onAddIdea = callbacks.onAddIdea
                        if (style.showsIdeas && onAddIdea != null) {
                            add { TodayIdeasCard(ideas, now, onAddIdea, onOpen = callbacks.onOpenIdeas) }
                        }
                        if (style.showsLifi && lifiActions != null) {
                            add { TodayLifiCard(TodayLifiBrief.forToday(lifiBrief, now, zone), lifiActions) }
                        }
                    }
                    TodayColumns(
                        twoColumns = width.value >= TodayPlan.TWO_COLUMN_WIDTH,
                        scrollState = scrollState,
                        viewportHeight = viewportHeight,
                        main = {
                            TodayMainColumn(tasks, groups, categories, now, zone, isLoading, collapsed, columns, style, callbacks)
                        },
                        sideTop = {
                            // Mac 在这里先放日程 / 时间轴（style.showsAgenda）；TodayPlatform.showsCalendar = false，Windows 不放。
                            TodayHabitColumn(habits, categories, callbacks = callbacks)
                        },
                        extras = extras,
                        modifier = Modifier.testTag(TodayTags.COLUMNS),
                        contentTop = TodayMetrics.topPadding,
                        state = columnsState,
                    )
                }
            }
        }
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(scrollState),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp),
            activity,
            alwaysVisible = alwaysVisible,
        )
    }
}

/**
 * 概要（TodayView.swift:369-397）：简洁样式四格，标准、完整样式再加「今天完成」「今天专注」；一行放不下（每格 150）时
 * 分两行、第一行多放（`TodayPlan.summaryPerRow`）。行内、行间距 10，每格等宽。
 */
@Composable
private fun TodaySummary(groups: List<TodayPlan.TaskGroup>, ongoingCount: Int, habits: TodayPlan.Habits?, focusSeconds: Long, style: TodayStyle, width: Float) {
    val t = LocalPalette.current
    val tiles = TodayPlan.summaryTiles(groups, ongoingCount, habits, focusSeconds, style.showsCompleted, style.showsFocus)
    val perRow = TodayPlan.summaryPerRow(tiles.size, width)
    Column(Modifier.testTag(TodayTags.SUMMARY), verticalArrangement = Arrangement.spacedBy(TodayMetrics.cardGap)) {
        tiles.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TodayMetrics.cardGap)) {
                row.forEach { tile ->
                    TodayStat(tile.title, tile.value, tile.tone.color(t), Modifier.weight(1f).testTag(TodayTags.tile(tile.title)))
                }
            }
        }
    }
}

/** 概要格的色调 → 调色板颜色（Mac 直接写在 `summary` 里）。 */
internal fun TodayPlan.Tone.color(t: DeadlinerPalette): Color = when (this) {
    TodayPlan.Tone.ERROR -> t.error
    TodayPlan.Tone.TERTIARY -> t.tertiary
    TodayPlan.Tone.PRIMARY -> t.primary
    TodayPlan.Tone.COMPLETED -> t.completedCheck
    TodayPlan.Tone.MUTED -> t.onSurfaceVariant
}

/**
 * 任务一栏（TodayView.swift:406-419）：完整样式上方是接下来 7 天，之后（间距 22）是分组区（间距 16）：
 * 没有进行中的任务且不在读取中时先放空状态（「今天已完成」不算进行中），再放各分组。
 */
@Composable
private fun TodayMainColumn(
    tasks: List<TaskItem>,
    groups: List<TodayPlan.TaskGroup>,
    categories: Map<String, CategoryItem>,
    now: Instant,
    zone: ZoneId,
    isLoading: Boolean,
    collapsed: Set<TodayPlan.Group>,
    columns: Int,
    style: TodayStyle,
    callbacks: TodayCallbacks,
) {
    Column(verticalArrangement = Arrangement.spacedBy(TodayMetrics.moduleSpacing)) {
        if (style.showsWeek) TodayWeekStrip(TodayPlan.week(tasks, now, zone))
        Column(Modifier.testTag(TodayTags.GROUPS), verticalArrangement = Arrangement.spacedBy(TodayMetrics.groupSpacing)) {
            if (groups.none { it.group != TodayPlan.Group.COMPLETED_TODAY } && !isLoading) {
                TodayEmptyTasks(callbacks.onNewTask)
            }
            groups.forEach { entry ->
                key(entry.group) {
                    TodayTaskSection(entry, entry.group in collapsed, categories, now, columns, callbacks) { isCollapsed ->
                        // Mac `collapsed` Binding 的 set（:217-222）：按 Group.allCases 的顺序写回；全部展开时存空串（TodaySettings）。
                        callbacks.onCollapsedChange?.invoke(if (isCollapsed) collapsed + entry.group else collapsed - entry.group)
                    }
                }
            }
        }
    }
}

/**
 * 一个任务分组（TodayView.swift:463-496）：标题行（标题、数量、箭头，13 SemiBold、次要文字色、左 4）是按钮，点按折叠 / 展开
 * （箭头收起时 0°、展开时 90°；提示「展开」/「收起」）；展开时下面（间距 8）是 [columns] 列的卡片网格（[TodayCardGrid]）。
 *
 * 标题行可用 Tab 取得焦点，Enter / 空格切换；键盘焦点时画 Win11 焦点框（Mac 是 `.buttonStyle(.plain)` 的 `Button`，
 * 键盘导航时有系统焦点环）。
 *
 * 折叠动画照 Mac：`withAnimation(.easeOut(duration: 0.2))` 包着 `if !isCollapsed { LazyVGrid }`，网格用 SwiftUI 默认的
 * `.opacity` 转场——网格保持完整大小原地淡入 / 淡出，下面的分组同时以同一条曲线移到新位置（与淡出中的网格重叠，不裁剪）。
 * 这里用同一个进度 [fraction]（0 = 收起、1 = 展开）同时驱动网格的透明度和它报给父布局的高度（含上面 8 的间距），
 * 网格本身按完整大小画、不裁剪；收起动画播完才移出组合。
 */
@Composable
private fun TodayTaskSection(
    entry: TodayPlan.TaskGroup,
    isCollapsed: Boolean,
    categories: Map<String, CategoryItem>,
    now: Instant,
    columns: Int,
    callbacks: TodayCallbacks,
    onToggle: (Boolean) -> Unit,
) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val duration = if (reduce) 0 else TOGGLE_MILLIS
    val rotation by animateFloatAsState(if (isCollapsed) 0f else 90f, tween(duration, easing = SwiftEaseOut), label = "chevron")
    val fraction by animateFloatAsState(if (isCollapsed) 0f else 1f, tween(duration, easing = SwiftEaseOut), label = "groupReveal")
    val enabled = callbacks.onCollapsedChange != null
    val title = DeadlinerType.body.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.headlineLineHeight)
    val headerSource = remember { MutableInteractionSource() }
    val headerFocused by headerSource.collectIsFocusedAsState()
    Column(Modifier.testTag(TodayTags.group(entry.group))) {
        HelpTooltip(if (isCollapsed) tr("展开") else tr("收起")) {
            Row(
                Modifier
                    .testTag(TodayTags.groupHeader(entry.group))
                    .focusVisual(headerFocused, t.onSurfaceVariant)
                    .clickable(headerSource, indication = null, enabled = enabled, role = Role.Button) { onToggle(!isCollapsed) }
                    .padding(start = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(entry.group.title, style = title, color = t.onSurfaceVariant, maxLines = 1)
                Text(
                    tr("%lld", entry.tasks.size),
                    style = title.copy(fontFeatureSettings = "tnum"),
                    color = if (entry.group == TodayPlan.Group.OVERDUE) t.error else t.onSurfaceVariant.opacity(0.8f),
                    maxLines = 1,
                )
                // 方框两侧有留白：往左挪 3，箭头与数量的间距同 Mac（2026-12-09 量 `today-1300-light`：Mac 87–96 / 102.5–108）。
                GroupChevron(t.onSurfaceVariant, Modifier.offset(x = CHEVRON_INSET).graphicsLayer { rotationZ = rotation })
            }
        }
        if (!isCollapsed || fraction > 0f) {
            TodayCardGrid(
                columns = columns,
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, (placeable.height * fraction).roundToInt()) { placeable.place(0, 0) }
                    }
                    .graphicsLayer { alpha = fraction }
                    .padding(top = TodayMetrics.groupTitleSpacing),
            ) {
                entry.tasks.forEach { task ->
                    key(task.id) {
                        TaskCard(
                            task = task,
                            category = task.categoryId?.let(categories::get),
                            now = now,
                            actions = callbacks.taskActions?.invoke(task),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 分组的卡片网格（Mac `LazyVGrid(columns:spacing: MiuixCard.gap) { ForEach(entry.tasks) { TaskCard } }`）：[columns] 列等宽
 * （`GridItem(.flexible())`），行列间距 10，每行高取该行最高的卡片（卡片高固定 76）。
 *
 * 所有卡片是**同一个**父布局的子项（调用方按任务 id 加 `key`）：删掉或完成前面的一张时，后面的卡片只是换位置，不会因为
 * 换到另一行而被重建（悬停、焦点、进度扫过动画等状态都保留；Mac 的 `ForEach` 按 id 保持身份）。
 * 列宽的分法与 `Row` + `Modifier.weight(1f)` + `spacedBy` 相同（整数像素，余数从左往右各加 1），像素位置与原先的逐行 Row 一致。
 */
@Composable
private fun TodayCardGrid(columns: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val count = columns.coerceAtLeast(1)
        val gap = TodayMetrics.cardGap.roundToPx()
        val widths = splitEvenly((constraints.maxWidth - gap * (count - 1)).coerceAtLeast(0), count)
        val placeables = measurables.mapIndexed { index, measurable ->
            val width = widths[index % count]
            measurable.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = constraints.maxHeight))
        }
        val rows = placeables.chunked(count)
        val rowHeights = rows.map { row -> row.maxOf { it.height } }
        val height = rowHeights.sum() + gap * (rows.size - 1).coerceAtLeast(0)
        layout(constraints.maxWidth, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            rows.forEachIndexed { rowIndex, row ->
                var x = 0
                row.forEachIndexed { column, placeable ->
                    placeable.place(x, y)
                    x += widths[column] + gap
                }
                y += rowHeights[rowIndex] + gap
            }
        }
    }
}

/** 把 [total] 像素分成 [count] 份：与 `Row` 的权重分配相同（每份四舍五入，余数按符号从前往后各补 1）。 */
internal fun splitEvenly(total: Int, count: Int): IntArray {
    val unit = total.toFloat() / count
    val rounded = unit.roundToInt()
    var remainder = total - rounded * count
    return IntArray(count) {
        val step = remainder.sign
        remainder -= step
        (rounded + step).coerceAtLeast(0)
    }
}

/**
 * 分组标题的箭头（Mac `Image(systemName: "chevron.right").font(.system(size: 10, weight: .bold))`）：朝右，展开时由调用方转 90°。
 * Fluent 的 ChevronRight（regular / filled）笔画只有 0.5～0.9，比 SF Symbols 的粗体细得多，这里直接画：方框同 [SymbolIcon]
 * 10 号（12.5），两臂中心线横 3.8、竖 7.2，笔画 1.4、圆头圆角（2026-12-09 量 `today-1300-light`：展开的「已逾期」
 * Mac 外框 9 × 5.5、收起的「尚未开始」5.5 × 9，笔画约 1.3～1.5）。
 */
@Composable
private fun GroupChevron(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size((CHEVRON_POINT_SIZE * BOX_FACTOR).dp)) {
        val halfWidth = CHEVRON_HALF_WIDTH.dp.toPx()
        val halfHeight = CHEVRON_HALF_HEIGHT.dp.toPx()
        // SF 的箭头在方框里偏向尖端：中心往尖端挪（展开转 90° 后即往下挪）。
        val c = center + Offset(CHEVRON_TIP_SHIFT.dp.toPx(), 0f)
        val path = Path().apply {
            moveTo(c.x - halfWidth, c.y - halfHeight)
            lineTo(c.x + halfWidth, c.y)
            lineTo(c.x - halfWidth, c.y + halfHeight)
        }
        drawPath(path, color, style = Stroke(width = CHEVRON_STROKE.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * 没有进行中的任务（TodayView.swift:498-511）：`checkmark.seal` 32、「没有进行中的任务」（callout）、「新建任务」主按钮
 * （上 4；[onNewTask] 为 null 时不显示），间距 10、次要文字色、居中，上下各 40。
 */
@Composable
private fun TodayEmptyTasks(onNewTask: (() -> Unit)?) {
    val t = LocalPalette.current
    Column(
        Modifier.testTag(TodayTags.EMPTY).fillMaxWidth().padding(vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SymbolIcon(Icons.Regular.CheckmarkStarburst, 32f, t.onSurfaceVariant)
        Text(tr("没有进行中的任务"), style = DeadlinerType.callout, color = t.onSurfaceVariant)
        if (onNewTask != null) {
            // Mac `.borderedProminent` 常规尺寸（高 24，同灵感输入块的按钮）。
            AccentButton(tr("新建任务"), onNewTask, Modifier.padding(top = 4.dp), height = 24.dp)
        }
    }
}

/** 「今天」页的版面数值（TodayView.swift:288-291、306-353）。 */
object TodayMetrics {
    /** 内容左右边距（`Tokens.Spacing.page`）。 */
    val pagePadding = 24.dp
    val topPadding = 16.dp

    /** 底部留白（:353）。 */
    val bottomPadding = 100.dp

    /** 模块之间（:309、:408、:423）。 */
    val moduleSpacing = 22.dp

    /** 分组之间（:410）。 */
    val groupSpacing = 16.dp

    /** 分组标题与卡片之间（:465）。 */
    val groupTitleSpacing = 8.dp

    /** 卡片行列间距、概要格间距（`MiuixCard.gap`）。 */
    val cardGap = 10.dp
}

/** 测试定位用的标记。 */
object TodayTags {
    const val CONTENT = "today.content"
    const val SUMMARY = "today.summary"
    const val ERROR = "today.error"
    const val COLUMNS = "today.columns"
    const val GROUPS = "today.groups"
    const val EMPTY = "today.empty"
    fun tile(title: String) = "today.tile.$title"
    fun group(group: TodayPlan.Group) = "today.group.${group.rawValue}"
    fun groupHeader(group: TodayPlan.Group) = "today.group.${group.rawValue}.header"
}

/** 折叠动画时长（Mac `.easeOut(duration: 0.2)`）。 */
private const val TOGGLE_MILLIS = 200

/** 箭头的字号（Mac `.font(.system(size: 10, weight: .bold))`）。 */
private const val CHEVRON_POINT_SIZE = 10f

/** 箭头两臂中心线的半宽、半高与笔画（dp，朝右时；见 [GroupChevron]）。 */
private const val CHEVRON_HALF_WIDTH = 1.9f
private const val CHEVRON_HALF_HEIGHT = 3.6f
private const val CHEVRON_STROKE = 1.4f

/** 箭头中心相对方框中心往尖端的偏移（dp；收起时 Mac 中心 x 105、展开时 y 115.6，各比方框中心多约 0.7）。 */
private const val CHEVRON_TIP_SHIFT = 0.7f

/** 箭头图标方框左侧留白的抵消量。 */
private val CHEVRON_INSET = (-3).dp
