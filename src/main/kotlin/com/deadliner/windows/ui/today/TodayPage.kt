package com.deadliner.windows.ui.today

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.today.TodayDates
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.CommandBarSplitButton
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.habits.rememberHabitRowActions
import com.deadliner.windows.ui.tasks.LocalTaskCardDisplay
import com.deadliner.windows.ui.tasks.NoticeCapsule
import com.deadliner.windows.ui.tasks.TaskCardDisplay
import com.deadliner.windows.ui.tasks.atmosphereTone
import com.deadliner.windows.ui.tasks.cardActions
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Add
import io.github.composefluent.icons.regular.Flash
import io.github.composefluent.icons.regular.LeafOne
import io.github.composefluent.icons.regular.Sparkle
import io.github.composefluent.icons.regular.TaskListLtr

/**
 * 「今天」页（Mac `TodayView`，Features/Today/TodayView.swift:94-241）：头部条（标题、日期、命令）+ 顶部氛围光 + [TodayContent]，
 * 底部浮层是提示胶囊。`MainWindow.PageHost` 把 `Page.TODAY` 路由到这里。
 *
 * - 头部条（today-layout §2.2）：标题「今天」，副标题 `TodayDates.monthDayFullWeekday`（写死的模式，「12月8日 星期二」/
 *   "Tuesday, Dec 8"）。Win11 命令栏、不随「显示大小」缩放，主体缩放（`PageScaffold`）。命令从左到右：Lifi AI（Lifi 可用时）、
 *   快速添加、「新建」分割按钮（主按钮新建任务；箭头菜单「新建任务」「新建习惯」）。新建任务就地打开编辑器、不切页面
 *   （Mac `newTask`，:224）；新建习惯 = `model.openHabitEditor(HabitDraft())`（编辑器属 04）。
 * - 「现在」每到整分钟更新（`rememberMinuteTick`，A27；Mac `TimelineView(.periodic(by: 60))`，:125），分组、剩余时间、
 *   氛围光与副标题都随它；跨天时（分钟时钟的日期变化）与习惯所选日期变化时跟回今天（Mac `followToday`，:156-159、:192、:237-240）。
 * - 氛围光：[atmosphereTone] 传**全部**任务（Mac `tasks.tasks`，:154；任务页传可见任务）。
 * - 数据：任务、分类、读取中、错误（任务的错误优先，其次习惯的，:133）；习惯只收集 `habitList.state`（拆开的流晚一跳）；
 *   今天的专注秒数；灵感只在完整样式下传（:146），添加灵感在模型的协程里执行（`AppModel.addIdea`，切页面不会打断）；Lifi 的 brief 与 canSend。样式、折叠的分组、卡片排列、点按打开详情、
 *   卡片显示设置都从 `settings.json` 读，`settings.revision` 变化时重读。
 * - 卡片操作同任务页（`cardActions`），不传 `select`：「选择」菜单项与 Ctrl 点按没有效果（A55=a，同 Mac）。
 * - 离开页面时卡片进度动画进入新一轮（Mac `.onDisappear`，:194）；`NoticeCapsule(taskList.notice)` 叠在底部（:188-190）。
 * - 任务弹窗由 `TaskSheetsHost` 承载（含 TODAY），习惯弹窗由 `HabitSheetsHost` 在整窗层承载，这里都不挂。
 * - 日历（`reloadCalendar`、`allowCalendar`）不移植（A8=b）。
 */
@Composable
fun TodayPage(model: AppModel) {
    val store = model.taskList
    val habitList = model.habitList
    val settings = model.settings
    val t = LocalPalette.current
    val clock = LocalClock.current
    val zone = clock.zone

    val revision by settings.revision.collectAsState()
    val all by store.tasks.collectAsState()
    val categories by store.categories.collectAsState()
    val isLoading by store.isLoading.collectAsState()
    val taskError by store.errorMessage.collectAsState()
    val habitState by habitList.state.collectAsState()
    val focusSummary by model.focus.summary.collectAsState()
    val ideas by model.capture.items.collectAsState()
    val lifiBrief by model.lifi.brief.collectAsState()
    val lifiCanSend by model.lifi.canSend.collectAsState()
    val tick = rememberMinuteTick()
    val now = tick.toInstant()

    val style = remember(revision) { TodaySettings.style(settings) }
    val collapsed = remember(revision) { TodaySettings.collapsedGroups(settings) }
    val layout = remember(revision) { CardLayout.fromStorage(settings.string(Tokens.CardLayout.storageKey)) }
    val tapOpensDetail = remember(revision) { settings.boolean(TaskDisplaySettings.TAP_OPENS_DETAIL_KEY, TaskDisplaySettings.TAP_OPENS_DETAIL_DEFAULT) }
    val display = remember(revision) { TaskCardDisplay.read(settings) }

    // 习惯列表与习惯页共用：这里总是显示今天（Mac :156-159、:192）。首次组合即执行，等于 `initial: true`；
    // 分钟时钟跨天或习惯页改了日期都会重新执行。
    val today = tick.toLocalDate()
    LaunchedEffect(today, habitState.selectedDate) { habitList.followToday() }
    // 离开时进入新的一轮，切回来时卡片播放一次进度动画（Mac :194）。
    DisposableEffect(store) { onDispose { store.sweep = store.sweep.nextGeneration() } }

    val newTask = { store.editor = TaskListStore.EditorRequest(TaskDraft()) }
    val onLifi: (() -> Unit)? = if (LifiAvailability.isAvailable) model::openLifi else null
    // 习惯卡片的四个操作与习惯页共用（`ui/habits/HabitSheets.kt`）：打卡、读草稿后打开编辑器、归档、记下待删除。
    val habitActions = rememberHabitRowActions(model)
    val callbacks = TodayCallbacks(
        taskActions = { task -> store.cardActions(task, model.taskCommands, tapOpensDetail) },
        onHabitPrimary = habitActions.primary,
        onHabitOpen = habitActions.open,
        onHabitArchive = habitActions.archive,
        onHabitDelete = habitActions.delete,
        onNewTask = newTask,
        onCollapsedChange = { groups -> TodaySettings.setCollapsedGroups(settings, groups) },
        onAddIdea = { text -> model.addIdea(text).await() },
        onOpenIdeas = { model.page = Page.CAPTURE },
    )
    // Lifi 卡片（Mac `lifiActions`，:226-235）：「安排今天」在点按时取当前时刻（Mac `Date()`）。
    val lifiActions = TodayLifiActions.from(model.lifi, lifiCanSend, onLifi, now = clock::instant, zone = { zone })

    PageScaffold(
        header = {
            PageHeader(tr("今天"), TodayDates.monthDayFullWeekday(tick)) {
                TodayHeaderCommands(
                    onLifi = onLifi,
                    onQuickAdd = { model.showingQuickAdd = true },
                    onNewTask = newTask,
                    onNewHabit = { model.openHabitEditor(HabitDraft()) },
                )
            }
        },
        atmosphereTone = atmosphereTone(all, now, t, zone),
        modifier = Modifier.testTag(TodayPageTags.PAGE),
    ) {
        CompositionLocalProvider(LocalTaskCardDisplay provides display) {
            TodayContent(
                tasks = all,
                categories = categories,
                habits = TodayPlan.habits(habitState.selectedDate, habitState.dailyHabits, habitState.periodGoals, now, zone),
                now = now,
                isLoading = isLoading,
                errorMessage = taskError ?: habitState.errorMessage,
                collapsed = collapsed,
                layout = layout,
                sweep = store.sweep,
                style = style,
                focusSeconds = focusSummary.today.totalSeconds,
                ideas = if (style.showsIdeas) ideas else emptyList(),
                lifiBrief = lifiBrief,
                lifiActions = lifiActions,
                callbacks = callbacks,
                zone = zone,
            )
        }
        NoticeCapsule(store.notice)
    }
}

/**
 * 头部条右侧的命令（TodayView.swift:163-186）：Lifi AI（[onLifi] 非 null 时）、快速添加、「新建」分割按钮。
 * 悬停提示的快捷键写法走平台覆盖（⌘ → Ctrl，A7）。
 */
@Composable
internal fun TodayHeaderCommands(
    onLifi: (() -> Unit)?,
    onQuickAdd: () -> Unit,
    onNewTask: () -> Unit,
    onNewHabit: () -> Unit,
) {
    if (onLifi != null) {
        CommandBarButton(
            Icons.Regular.Sparkle,
            tr("和 Lifi AI 对话（⌘L）"),
            onLifi,
            Modifier.testTag(TodayPageTags.LIFI),
            contentDescription = tr("Lifi AI"),
        )
    }
    CommandBarButton(
        Icons.Regular.Flash,
        tr("一句话快速添加任务或习惯（⌥⌘N）"),
        onQuickAdd,
        Modifier.testTag(TodayPageTags.QUICK_ADD),
        contentDescription = tr("快速添加"),
    )
    CommandBarSplitButton(
        icon = Icons.Regular.Add,
        label = tr("新建"),
        onClick = onNewTask,
        menu = {
            listOf(
                MenuEntry.Action(tr("新建任务"), Icons.Regular.TaskListLtr, onClick = onNewTask),
                MenuEntry.Action(tr("新建习惯"), Icons.Regular.LeafOne, onClick = onNewHabit),
            )
        },
        modifier = Modifier.testTag(TodayPageTags.NEW),
        help = tr("新建任务（⌘N）；点箭头新建习惯"),
    )
}

/** 测试定位用的标记。 */
object TodayPageTags {
    const val PAGE = "today.page"
    const val LIFI = "today.header.lifi"
    const val QUICK_ADD = "today.header.quickAdd"
    const val NEW = "today.header.new"
}
