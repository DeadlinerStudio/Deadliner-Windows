package com.deadliner.windows.today

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.HabitDay
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListStore
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.today.TodayPlan.Group
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「今天」页的纯逻辑（Mac `Tests/CoreTests/TodayTests.swift` 13 例逐条移植，数值相同；另加相对时间、日期格式、
 * 收起分组的设置、Lifi 简报状态机、夏令时等补充用例）。不需要数据库。
 */
class TodayLogicTest {
    private val zone: ZoneId = ZoneOffset.ofHours(1)

    /** 本地时间 2026-12-03 10:00（TodayTests.swift:9）。 */
    private val now: Instant = ZonedDateTime.of(2026, 12, 3, 10, 0, 0, 0, zone).toInstant()
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun at(seconds: Long): Instant = now.plusSeconds(seconds)

    private fun task(
        id: String,
        due: Long?,
        start: Long? = null,
        state: TaskState = TaskState.ACTIVE,
        starred: Boolean = false,
        completed: Long? = null,
    ) = TaskItem(
        id = id, title = id, note = "", startAt = start?.let(::at), dueAt = due?.let(::at), state = state, isStarred = starred,
        categoryId = null, subtaskDone = 0, subtaskTotal = 0, createdAt = at(-86400), updatedAt = null, completedAt = completed?.let(::at),
    )

    private fun event(id: String, start: Long, end: Long, allDay: Boolean = false) =
        TodayPlan.CalendarEvent(id = id, title = id, start = at(start), end = at(end), isAllDay = allDay, calendarTitle = "工作")

    private fun habit(id: String, due: Boolean, completed: Boolean = false) = HabitItem(
        id = id, name = id, doneCount = if (completed) 1 else 0, targetCount = 1, isCompleted = completed,
        isDue = due, dueReason = if (due) "DUE" else "NOT_SCHEDULED",
    )

    // MARK: - TodayTests.swift

    @Test
    fun activeTasksAreGroupedByUrgency() {
        val tasks = listOf(
            task("overdue", due = -3600),
            task("tonight", due = 3600 * 10),
            task("meeting-later-today", due = 3600 * 6, start = 3600 * 5),
            task("tomorrow", due = 86400),
            task("no-due", due = null),
            task("next-week", due = 86400 * 7, start = 86400 * 2),
            task("done", due = 3600, state = TaskState.COMPLETED),
            task("given-up", due = -3600, state = TaskState.ABANDONED),
        )
        val groups = TodayPlan.groups(tasks, now, zone)
        assertEquals(listOf(Group.OVERDUE, Group.DUE_TODAY, Group.IN_PROGRESS, Group.NOT_STARTED), groups.map { it.group })
        assertEquals(listOf("overdue"), groups[0].tasks.map { it.id })
        // 今天晚些时候才开始、但今天到期的任务也算今天的事。
        assertEquals(listOf("meeting-later-today", "tonight"), groups[1].tasks.map { it.id })
        // 没有截止时间的排在最后。
        assertEquals(listOf("tomorrow", "no-due"), groups[2].tasks.map { it.id })
        assertEquals(listOf("next-week"), groups[3].tasks.map { it.id })
        // 「进行中的任务」只数已经开始的：今天晚些时候才开始的和下周才开始的都不算（Mac TodayTests，5ac6f71）。
        assertEquals(listOf("overdue", "tonight", "tomorrow", "no-due"), TodayPlan.ongoing(tasks, now).map { it.id })
    }

    @Test
    fun starredTasksComeFirstAndEmptyGroupsAreHidden() {
        val tasks = listOf(task("a", due = 86400L * 2), task("b", due = 86400L * 5, starred = true))
        val groups = TodayPlan.groups(tasks, now, zone)
        assertEquals(listOf(Group.IN_PROGRESS), groups.map { it.group })
        assertEquals(listOf("b", "a"), groups[0].tasks.map { it.id })
        assertTrue(TodayPlan.groups(listOf(task("x", due = 0, state = TaskState.COMPLETED)), now, zone).isEmpty())
    }

    @Test
    fun habitsShowOnlyTodaysDueHabits() {
        val today = now.atZone(zone).toLocalDate().toString()
        val daily = listOf(habit("due", due = true), habit("done", due = true, completed = true), habit("rest-day", due = false))
        val period = listOf(habit("weekly", due = true), habit("weekly-met", due = false))
        val habits = assertNotNull(TodayPlan.habits(today, daily, period, now, zone))
        assertEquals(listOf("due", "done"), habits.daily.map { it.id })
        assertEquals(listOf("weekly"), habits.period.map { it.id })
        assertEquals(1, habits.done)
        assertEquals(2, habits.total)
        assertEquals(0.5, habits.fraction)
        // 习惯列表还停在别的日期时不显示（页面会切回今天）。
        val yesterday = now.minusSeconds(86400).atZone(zone).toLocalDate().toString()
        assertNull(TodayPlan.habits(yesterday, daily, period, now, zone))
    }

    @Test
    fun taskColumnsFollowTheLayoutSettingAndFit() {
        // 宽窗口：习惯栏占去右侧，任务栏 1300 - 48 - 28 - 340 = 884，最多放两列。
        assertEquals(1, TodayPlan.taskColumnCount(1300f, CardLayout.SINGLE))
        assertEquals(2, TodayPlan.taskColumnCount(1300f, CardLayout.DOUBLE))
        assertEquals(2, TodayPlan.taskColumnCount(1300f, CardLayout.TRIPLE))
        // 窄窗口上下排列，任务栏占满宽度。
        assertEquals(2, TodayPlan.taskColumnCount(720f, CardLayout.DOUBLE))
        assertEquals(1, TodayPlan.taskColumnCount(500f, CardLayout.TRIPLE))
    }

    @Test
    fun fullStyleSplitsTomorrowAndListsTodaysCompletedTasks() {
        val tasks = listOf(
            task("tonight", due = 3600 * 10),
            task("tomorrow", due = 86400),
            task("later", due = 86400 * 3),
            task("done-early", due = 86400, state = TaskState.COMPLETED, completed = -3600 * 3),
            task("done-just-now", due = -60, state = TaskState.COMPLETED, completed = -60),
            task("done-yesterday", due = 0, state = TaskState.COMPLETED, completed = -86400),
            task("given-up-today", due = 0, state = TaskState.ABANDONED, completed = null),
        )
        // 简洁样式不变：明天到期的仍在「其他进行中」，不列出已完成的。
        assertEquals(listOf(Group.DUE_TODAY, Group.IN_PROGRESS), TodayPlan.groups(tasks, now, zone).map { it.group })
        val groups = TodayPlan.groups(tasks, now, zone, splitTomorrow = true, includeCompleted = true)
        assertEquals(listOf(Group.DUE_TODAY, Group.DUE_TOMORROW, Group.IN_PROGRESS, Group.COMPLETED_TODAY), groups.map { it.group })
        assertEquals(listOf("tomorrow"), groups[1].tasks.map { it.id })
        // 今天完成的，最近完成的在前；昨天完成的和放弃的不算。
        assertEquals(listOf("done-just-now", "done-early"), groups[3].tasks.map { it.id })
    }

    @Test
    fun weekCountsActiveTasksDuePerDay() {
        val tasks = listOf(
            task("earlier-today", due = -3600 * 2),
            task("tonight", due = 3600 * 10),
            task("tomorrow", due = 86400),
            task("in-six-days", due = 86400L * 6),
            task("in-a-week", due = 86400L * 7),
            task("done-tomorrow", due = 86400, state = TaskState.COMPLETED),
            task("yesterday", due = -86400),
            task("no-due", due = null),
        )
        val week = TodayPlan.week(tasks, now, zone)
        assertEquals(7, week.size)
        assertEquals(now.atZone(zone).toLocalDate().atStartOfDay(zone), week.first().day)
        assertEquals(listOf(2, 1, 0, 0, 0, 0, 1), week.map { it.count })
    }

    @Test
    fun agendaPutsAllDayFirstAndTasksAtTheirDueTime() {
        val events = listOf(
            event("standup", start = -3600 * 2, end = -3600),
            event("review", start = -1800, end = 1800),
            event("holiday", start = -3600 * 10, end = 3600 * 14, allDay = true),
            event("dinner", start = 3600 * 8, end = 3600 * 9),
        )
        val tasks = listOf(
            task("report", due = 3600 * 3), task("late", due = -600), task("tomorrow", due = 86400),
            task("done", due = 3600, state = TaskState.COMPLETED),
        )
        val schedule = TodayPlan.agenda(events = events, now = now, zone = zone)
        assertEquals(listOf("holiday", "standup", "review", "dinner"), schedule.map { it.title })
        val timeline = TodayPlan.agenda(events = events, tasks = tasks, now = now, zone = zone)
        assertEquals(listOf("holiday", "standup", "review", "late", "report", "dinner"), timeline.map { it.title })
        val p = TodayPlan.AgendaEntry.Phase.entries
        assertEquals(listOf(p[1], p[0], p[1], p[0], p[2], p[2]), timeline.map { it.phase(now) })
        // 「现在」排在第一项还没开始的之前。
        assertEquals(4, TodayPlan.nowIndex(timeline, now))
        assertEquals(3, TodayPlan.nowIndex(timeline.take(3), now))
    }

    /** A8=b：Windows 不读日历，传入的事件总是空的，时间轴只有今天到期的进行中任务。 */
    @Test
    fun agendaWithoutCalendarHasOnlyTodaysTasks() {
        val tasks = listOf(
            task("report", due = 3600 * 3), task("late", due = -600), task("tomorrow", due = 86400),
            task("done", due = 3600, state = TaskState.COMPLETED),
        )
        assertTrue(TodayPlan.agenda(now = now, zone = zone).isEmpty())
        val timeline = TodayPlan.agenda(tasks = tasks, now = now, zone = zone)
        assertEquals(listOf("late", "report"), timeline.map { it.title })
        assertEquals(listOf("task-late", "task-report"), timeline.map { it.id })
        assertEquals(null, timeline[0].end)
        assertIs<TodayPlan.AgendaEntry.Kind.Task>(timeline[0].kind)
        assertEquals(1, TodayPlan.nowIndex(timeline, now))
        assertEquals("09:50", TodayPlan.clock(timeline[0].start, zone))
    }

    @Test
    fun lifiPromptListsTodaysCalendar() {
        val prompt = TodayPlan.lifiPrompt(now, listOf(event("周会", start = 3600, end = 7200), event("假期", start = 0, end = 3600, allDay = true)), zone)
        assertTrue(prompt.contains("- 11:00–12:00 周会"), prompt)
        assertTrue(prompt.contains("假期"), prompt)
        assertFalse(TodayPlan.lifiPrompt(now, emptyList(), zone).contains("- "))
        // Windows 不读日历：只有第一段，日期同页头（TodayExtras.swift:157-169）。
        assertEquals(
            "请帮我安排今天（12月3日 星期四）：先查看我进行中的任务和今天要打卡的习惯，再按轻重缓急给出一个做事顺序，并简单说明理由。已经逾期和今天到期的任务请优先考虑。",
            TodayPlan.lifiPrompt(now, zone = zone),
        )
        assertTrue(prompt.endsWith("\n\n今天日历上的安排：\n- 全天 假期\n- 11:00–12:00 周会"), prompt)
    }

    @Test
    fun stylesAddSectionsStepByStep() {
        assertEquals(listOf(TodayStyle.CLASSIC, TodayStyle.STANDARD, TodayStyle.FULL), TodayStyle.entries.toList())
        val classic = TodayStyle.CLASSIC
        val standard = TodayStyle.STANDARD
        val full = TodayStyle.FULL
        assertFalse(classic.showsCompleted || classic.showsAgenda || classic.showsFocus || classic.showsWeek)
        assertTrue(standard.showsCompleted && standard.showsAgenda && standard.showsFocus)
        assertFalse(standard.showsWeek || standard.splitsTomorrow || standard.showsTimeline || standard.showsIdeas || standard.showsLifi)
        assertTrue(
            full.showsCompleted && full.showsAgenda && full.showsFocus && full.showsWeek && full.splitsTomorrow &&
                full.showsTimeline && full.showsIdeas && full.showsLifi,
        )
        assertEquals("0分钟", TodayPlan.focusText(0))
        assertEquals("1小时20分", TodayPlan.focusText(4800))
    }

    @Test
    fun todayIsTheFirstPage() {
        assertEquals(Page.TODAY, Page.entries.first())
    }

    @Test
    fun lifiMarkdownKeepsLinesAndSimplifiesBlocks() {
        assertEquals("建议顺序\n1. 先做 A\n• 再做 B\n  • 子项", LifiMarkdown.plain("### 建议顺序\n1. **先做 A**\n- 再做 B\n  * 子项"))
        assertEquals("建议顺序\n1. 先做 A\n• 再做 B\n  • 子项", LifiMarkdown.attributed("### 建议顺序\n1. **先做 A**\n- 再做 B\n  * 子项").text)
    }

    @Test
    fun ideasAndLifiMoveLeftOnlyWhenTheRightColumnIsMuchLonger() {
        // 左栏本来就长：不挪。
        assertEquals(0, TodayBalance.moved(current = 0, main = 1200f, side = 600f, extras = listOf(300f, 200f)))
        // 右栏明显更长：只挪 Lifi 就最平衡。
        assertEquals(1, TodayBalance.moved(current = 0, main = 400f, side = 600f, extras = listOf(300f, 200f)))
        // 右栏长很多：灵感也挪过去。
        assertEquals(2, TodayBalance.moved(current = 0, main = 200f, side = 900f, extras = listOf(300f, 200f)))
        // 内容小幅变化时留在原处（防抖）。
        assertEquals(1, TodayBalance.moved(current = 1, main = 460f, side = 600f, extras = listOf(300f, 200f)))
        // 左栏变得很长（例如展开了分组）：挪回右栏。
        assertEquals(0, TodayBalance.moved(current = 2, main = 1500f, side = 700f, extras = listOf(300f, 200f)))
        // 没有灵感与 Lifi（简洁、标准样式）。
        assertEquals(0, TodayBalance.moved(current = 1, main = 300f, side = 700f, extras = emptyList()))
    }

    @Test
    fun sideColumnFollowsScrollingWithinTheTaskColumn() {
        fun shift(top: Float, height: Float = 400f, container: Float = 1200f): Float =
            TodayStickyColumn.shift(top = top, height = height, containerHeight = container, viewportTop = 50f, viewportHeight = 800f)
        assertEquals(0f, shift(100f)) // 还没滚到
        assertEquals(366f, shift(-300f)) // 贴在工具栏下方
        assertEquals(800f, shift(-2000f)) // 不超出左栏底部
        assertEquals(0f, shift(-100f, height = 1000f, container = 2000f)) // 比可见区域高：底部还没露出来
        assertEquals(284f, shift(-500f, height = 1000f, container = 2000f)) // 底部露出来后贴在底部
        assertEquals(0f, shift(-300f, container = 380f)) // 右栏更长时不动
    }

    // MARK: - 补充

    @Test
    fun focusTextInEnglish() {
        Strings.language = AppLanguage.EN
        assertEquals("0 min", TodayPlan.focusText(0))
        assertEquals("0 min", TodayPlan.focusText(59))
        assertEquals("1h 20m", TodayPlan.focusText(4800))
        assertEquals("2h", TodayPlan.focusText(7200))
        assertEquals("1 min", TodayPlan.focusText(60))
        assertEquals("45s", TodayPlan.focusDuration(45))
    }

    /** 相对时间向下取整、晚于现在的夹到现在（TodayExtras.swift:522-526；规格 §10 的实测表）。 */
    @Test
    fun ideaRelativeTimeTruncatesAndClampsFuture() {
        fun zh(seconds: Long) = TodayRelativeTime.format(now.minusSeconds(seconds), now, zone, AppLanguage.ZH_HANS)
        fun en(seconds: Long) = TodayRelativeTime.format(now.minusSeconds(seconds), now, zone, AppLanguage.EN)
        assertEquals("现在", zh(0))
        assertEquals("now", en(0))
        assertEquals("59秒钟前", zh(59))
        assertEquals("59 seconds ago", en(59))
        assertEquals("1分钟前", zh(60))
        assertEquals("1 minute ago", en(119))
        assertEquals("1小时前", zh(89 * 60))
        assertEquals("1小时前", zh(119 * 60))
        assertEquals("1 hour ago", en(89 * 60))
        assertEquals("2小时前", zh(170 * 60))
        assertEquals("23小时前", zh((23.9 * 3600).toLong()))
        assertEquals("昨天", zh(24 * 3600))
        assertEquals("昨天", zh(47 * 3600))
        assertEquals("yesterday", en(47 * 3600))
        assertEquals("前天", zh(48 * 3600))
        assertEquals("2 days ago", en(48 * 3600))
        assertEquals("6天前", zh((6.9 * 86400).toLong()))
        assertEquals("上周", zh(7 * 86400))
        assertEquals("last week", en(13 * 86400))
        assertEquals("2周前", zh(14 * 86400))
        // 将来的时间夹到现在。
        assertEquals("现在", TodayRelativeTime.format(now.plusSeconds(3600), now, zone, AppLanguage.ZH_HANS))
        assertEquals("now", TodayRelativeTime.format(now.plusSeconds(3600), now, zone, AppLanguage.EN))
    }

    @Test
    fun subtitleDateFollowsLanguage() {
        val date = now.atZone(zone)
        assertEquals("12月3日 星期四", TodayDates.monthDayFullWeekday(date, AppLanguage.ZH_HANS))
        assertEquals("Thursday, Dec 3", TodayDates.monthDayFullWeekday(date, AppLanguage.EN))
    }

    @Test
    fun weekLabelsAreTodayTomorrowThenWeekday() {
        val week = TodayPlan.week(emptyList(), now, zone)
        assertEquals(listOf("今天", "明天", "周六", "周日", "周一", "周二", "周三"), week.mapIndexed { i, d -> TodayPlan.weekLabel(d.day, i) })
        Strings.language = AppLanguage.EN
        assertEquals(listOf("Today", "Tomorrow", "Sat"), week.take(3).mapIndexed { i, d -> TodayPlan.weekLabel(d.day, i) })
    }

    /** 收起的分组：没有键时默认收起「尚未开始」，空字符串表示全部展开（TodayView.swift:115-120, 217-221）。 */
    @Test
    fun collapsedGroupsDistinguishMissingFromEmpty() {
        val settings = SettingsStore(TestDirs.newTempDir("today").resolve(SettingsStore.FILE_NAME))
        assertEquals(setOf(Group.NOT_STARTED), TodaySettings.collapsedGroups(settings))
        TodaySettings.setCollapsedGroups(settings, emptySet())
        assertEquals("", settings.string(TodaySettings.COLLAPSED_KEY))
        assertEquals(emptySet(), TodaySettings.collapsedGroups(settings))
        TodaySettings.setCollapsedGroups(settings, setOf(Group.COMPLETED_TODAY, Group.OVERDUE))
        assertEquals("overdue,completedToday", settings.string(TodaySettings.COLLAPSED_KEY))
        TodaySettings.toggleCollapsed(settings, Group.OVERDUE)
        assertEquals("completedToday", settings.string(TodaySettings.COLLAPSED_KEY))
        assertEquals(setOf(Group.DUE_TODAY), TodaySettings.decodeCollapsed("dueToday,unknown,,"))
        settings.remove(TodaySettings.COLLAPSED_KEY)
        assertEquals(setOf(Group.NOT_STARTED), TodaySettings.collapsedGroups(settings))
    }

    @Test
    fun styleSettingFallsBackToClassic() {
        val settings = SettingsStore(TestDirs.newTempDir("today").resolve(SettingsStore.FILE_NAME))
        assertEquals(TodayStyle.CLASSIC, TodaySettings.style(settings))
        TodaySettings.setStyle(settings, TodayStyle.FULL)
        assertEquals("full", settings.string(TodaySettings.STYLE_KEY))
        assertEquals(TodayStyle.FULL, TodaySettings.style(settings))
        settings.putString(TodaySettings.STYLE_KEY, "fancy")
        assertEquals(TodayStyle.CLASSIC, TodaySettings.style(settings))
        assertEquals(listOf("简洁", "标准", "完整"), TodayStyle.entries.map { it.title })
        assertTrue(TodayStyle.FULL.detail(lifiAvailable = true).contains("Lifi"))
        assertFalse(TodayStyle.FULL.detail(lifiAvailable = false).contains("Lifi"))
    }

    /** 夏令时那天只有 23 小时：「明天结束」按日历日算，不是固定 48 小时（Swift `Calendar.date(byAdding: .day)`）。 */
    @Test
    fun groupsAndWeekUseCalendarDaysAcrossDaylightSaving() {
        val berlin = ZoneId.of("Europe/Berlin")
        val saturday = ZonedDateTime.of(2026, 3, 28, 10, 0, 0, 0, berlin).toInstant()
        fun local(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, berlin).toInstant()
        fun item(id: String, due: Instant) = TaskItem(id, id, "", null, due, TaskState.ACTIVE, false, null, 0, 0, null, null)
        val tasks = listOf(item("sunday-late", local(29, 23, 30)), item("monday-early", local(30, 0, 30)))
        val groups = TodayPlan.groups(tasks, saturday, berlin, splitTomorrow = true)
        assertEquals(listOf(Group.DUE_TOMORROW, Group.IN_PROGRESS), groups.map { it.group })
        assertEquals(listOf("sunday-late"), groups[0].tasks.map { it.id })
        val week = TodayPlan.week(tasks, saturday, berlin)
        assertEquals(listOf(0, 1, 1, 0, 0, 0, 0), week.map { it.count })
        assertEquals(Duration.ofHours(23), Duration.between(week[1].day, week[2].day))
    }

    @Test
    fun habitStatusAndSummaryTiles() {
        val none = TodayPlan.Habits(emptyList(), emptyList())
        assertEquals("今天没有日常习惯", none.status)
        assertEquals(0.0, none.fraction)
        assertTrue(none.isEmpty)
        val half = TodayPlan.Habits(listOf(habit("a", true), habit("b", true, completed = true)), emptyList())
        assertEquals("还有 1 个待打卡", half.status)
        val all = TodayPlan.Habits(listOf(habit("b", true, completed = true)), emptyList())
        assertEquals("今天的习惯都完成了", all.status)

        val tasks = listOf(task("overdue", due = -60), task("tonight", due = 3600), task("other", due = null),
            task("later-today", due = 3600 * 3, start = 3600), task("next-week", due = 86400 * 7, start = 86400 * 2),
            task("done", due = null, state = TaskState.COMPLETED, completed = -60))
        val groups = TodayPlan.groups(tasks, now, zone, includeCompleted = true)
        // 「今天到期」有 2 个（含 1 小时后才开始的），「尚未开始」1 个；「进行中的任务」只数已经开始的 3 个，不是各分组之和 5。
        val ongoing = TodayPlan.ongoing(tasks, now).size
        val classic = TodayPlan.summaryTiles(groups, ongoing, null, 0, showsCompleted = false, showsFocus = false)
        assertEquals(listOf("已逾期" to "1", "今天到期" to "2", "进行中的任务" to "3", "今日习惯" to "—"), classic.map { it.title to it.value })
        assertEquals(
            listOf(TodayPlan.Tone.ERROR, TodayPlan.Tone.TERTIARY, TodayPlan.Tone.PRIMARY, TodayPlan.Tone.PRIMARY),
            classic.map { it.tone },
        )
        val standard = TodayPlan.summaryTiles(groups, ongoing, all, 4800, showsCompleted = true, showsFocus = true)
        assertEquals(
            listOf("已逾期", "今天到期", "进行中的任务", "今天完成", "今日习惯", "今天专注"),
            standard.map { it.title },
        )
        assertEquals(listOf("1", "1/1", "1小时20分"), standard.drop(3).map { it.value })
        assertEquals(TodayPlan.Tone.COMPLETED, standard[4].tone)
        // 6 格：内容宽度够 900 时一行，否则分两行（每行 3 格）。
        assertEquals(4, TodayPlan.summaryPerRow(4, 300f))
        assertEquals(6, TodayPlan.summaryPerRow(6, 948f))
        assertEquals(3, TodayPlan.summaryPerRow(6, 947f))
        assertEquals(3, TodayPlan.summaryPerRow(5, 700f))
    }

    @Test
    fun lifiMarkdownInlineStyles() {
        val runs = LifiMarkdown.runs("**粗**体 *斜* `a*b` [链接](https://example.com) ~~删~~")
        assertEquals(
            listOf(
                LifiMarkdown.Run("粗", bold = true),
                LifiMarkdown.Run("体 "),
                LifiMarkdown.Run("斜", italic = true),
                LifiMarkdown.Run(" "),
                LifiMarkdown.Run("a*b", code = true),
                LifiMarkdown.Run(" "),
                LifiMarkdown.Run("链接", url = "https://example.com"),
                LifiMarkdown.Run(" "),
                LifiMarkdown.Run("删", strikethrough = true),
            ),
            runs,
        )
        assertEquals(listOf(LifiMarkdown.Run("全部", bold = true, italic = true)), LifiMarkdown.runs("***全部***"))
        assertEquals(listOf(LifiMarkdown.Run("a "), LifiMarkdown.Run("b", bold = true), LifiMarkdown.Run(" c")), LifiMarkdown.runs("a __b__ c"))
        // 认不出的写法原样保留。
        assertEquals("snake_case_name 2 * 3 * 4 **没有结尾 [不是链接] `未闭合", LifiMarkdown.plain("snake_case_name 2 * 3 * 4 **没有结尾 [不是链接] `未闭合"))
        assertEquals("a*b", LifiMarkdown.plain("a\\*b"))
        // 标题：缩进保留；只有井号为空行；没有空白的不是标题；标题里的粗体标记去掉。
        assertEquals("  小标题\n\n###无空格\n重点", LifiMarkdown.plain("  ## 小标题\n#### \n###无空格\n# **重点**"))
        assertEquals("  **小标题**", LifiMarkdown.simplify("  ## 小标题"))
        assertEquals("• 项\n-不是列表", LifiMarkdown.plain("+ 项\n-不是列表"))
        val link = LifiMarkdown.attributed("看[这里](https://example.com/x)")
        assertEquals("看这里", link.text)
        assertEquals(1, link.getLinkAnnotations(0, link.length).size)
    }

    // MARK: - Lifi 今日建议

    private fun message(kind: LifiMessage.Kind, id: String = java.util.UUID.randomUUID().toString()) = LifiMessage(kind, id)

    @Test
    fun briefPhasesFollowTheConversation() {
        val start = message(LifiMessage.Kind.User("安排今天"), "brief")
        val earlier = message(LifiMessage.Kind.Assistant("之前的回复"))
        val date = now
        // 找不到那条消息：null。
        assertNull(TodayLifiBrief.derive(listOf(earlier), "brief", isRunning = false, status = null, briefDate = date))
        assertNull(TodayLifiBrief.derive(listOf(start), null, isRunning = false, status = null, briefDate = date))

        // 正在运行：带阶段文字。
        val running = TodayLifiBrief.derive(listOf(earlier, start), "brief", isRunning = true, status = "Lifi 正在思考…", briefDate = date)
        assertEquals(TodayLifiBrief(TodayLifiBrief.Phase.Running("Lifi 正在思考…"), "", 0, date), running)

        // 待确认优先于运行中；读取类的确认标为 isRead。
        val approval = message(LifiMessage.Kind.Approval("call-1", "允许读取任务列表？", "list_tasks"))
        val waiting = assertNotNull(TodayLifiBrief.derive(listOf(start, approval), "brief", isRunning = true, status = "x", briefDate = date))
        assertEquals(TodayLifiBrief.Phase.AwaitingApproval(TodayLifiBrief.Approval("call-1", "允许读取任务列表？", "list_tasks", isRead = true)), waiting.phase)
        // 已回答的确认不算。
        val resolved = message(LifiMessage.Kind.Approval("call-1", "允许读取任务列表？", "list_tasks", resolved = "已允许一次"))
        assertEquals(TodayLifiBrief.Phase.Running("x"), TodayLifiBrief.derive(listOf(start, resolved), "brief", true, "x", date)?.phase)
        val write = message(LifiMessage.Kind.Approval("call-2", "添加任务？", "add"))
        assertEquals(false, (TodayLifiBrief.derive(listOf(start, write), "brief", false, null, date)?.phase as TodayLifiBrief.Phase.AwaitingApproval).approval.isRead)

        // 回复拼接、草案计数；有回复时即使有错误也算完成。
        val done = TodayLifiBrief.derive(
            listOf(
                start, message(LifiMessage.Kind.Assistant("先做 A")), message(LifiMessage.Kind.Assistant("，再做 B")),
                message(LifiMessage.Kind.Tasks(2)), message(LifiMessage.Kind.Habits(1)), message(LifiMessage.Kind.Error("中途出错")),
                message(LifiMessage.Kind.Notice("已停止")),
            ),
            "brief", isRunning = false, status = null, briefDate = date,
        )
        assertEquals(TodayLifiBrief(TodayLifiBrief.Phase.Done, "先做 A，再做 B", 3, date), done)

        // 没有回复只有错误：失败（取最后一条错误）。
        val failed = TodayLifiBrief.derive(listOf(start, message(LifiMessage.Kind.Error("一")), message(LifiMessage.Kind.Error("二"))), "brief", false, null, date)
        assertEquals(TodayLifiBrief.Phase.Failed("二"), failed?.phase)

        // 之后又发了一条消息：这一轮结束，后面的不算；仍在运行也是「完成」。
        val later = TodayLifiBrief.derive(
            listOf(start, message(LifiMessage.Kind.Assistant("回复")), message(LifiMessage.Kind.User("再问一句")),
                message(LifiMessage.Kind.Assistant("别的回复")), message(LifiMessage.Kind.Approval("c", "允许读取习惯列表？", ""))),
            "brief", isRunning = true, status = "x", briefDate = date,
        )
        assertEquals(TodayLifiBrief(TodayLifiBrief.Phase.Done, "回复", 0, date), later)

        // 只显示今天发出的那一轮。
        assertEquals(done, TodayLifiBrief.forToday(done, now.plusSeconds(3600), zone))
        assertNull(TodayLifiBrief.forToday(done, now.plusSeconds(86400), zone))
        assertNull(TodayLifiBrief.forToday(done?.copy(date = null), now, zone))
    }

    @Test
    fun conversationTransitionsMatchTheMacStore() {
        var c = LifiConversation()
        assertTrue(c.canSend)
        assertNull(c.brief)
        assertEquals(c, c.send("   ", problem = null)) // 空白不发送

        c = c.sendBrief("安排今天", problem = null, now = now)
        assertTrue(c.isRunning)
        assertFalse(c.canSend)
        assertEquals(TodayLifiBrief.Phase.Running("Lifi 正在思考…"), c.brief?.phase)
        assertEquals(now, c.brief?.date)
        assertEquals(c, c.send("再问", problem = null)) // 运行中不能再发
        assertEquals(c, c.sendBrief("再安排", problem = null, now = now.plusSeconds(5)))

        c = c.append(LifiMessage.Kind.Assistant("先做 A"))
        c = c.cancel()
        assertFalse(c.isRunning)
        assertNull(c.status)
        assertEquals(LifiMessage.Kind.Notice("已停止"), c.messages.last().kind)
        assertEquals(TodayLifiBrief.Phase.Done, c.brief?.phase)
        assertEquals(c, c.cancel()) // 不在运行时停止无效

        c = c.append(LifiMessage.Kind.Approval("a", "添加任务？", "")).resolveApproval("a", "已允许一次")
        assertEquals("已允许一次", (c.messages.last().kind as LifiMessage.Kind.Approval).resolved)

        c = c.finish("请求失败：超时")
        assertEquals(LifiMessage.Kind.Error("请求失败：超时"), c.messages.last().kind)
        assertEquals(LifiConversation(), c.reset())
    }

    @Test
    fun notConfiguredStubFailsLikeMacWithoutSettings() {
        val source = NotConfiguredLifiSource(clock = { now })
        assertTrue(source.isAvailable)
        assertNull(source.brief.value)
        assertTrue(source.canSend.value)
        source.sendBrief(TodayPlan.lifiPrompt(now, zone = zone))
        val brief = assertNotNull(source.brief.value)
        assertEquals(TodayLifiBrief.Phase.Failed("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key"), brief.phase)
        assertEquals("", brief.reply)
        assertEquals(now, brief.date)
        assertTrue(source.canSend.value)
        assertEquals(2, source.state.value.messages.size)
        source.cancel() // 没有在运行：无效
        assertEquals(2, source.state.value.messages.size)

        val unavailable = NotConfiguredLifiSource(isAvailable = false, clock = { now })
        unavailable.sendBrief("安排今天")
        assertEquals(TodayLifiBrief.Phase.Failed("当前构建未包含 Lifi AI"), unavailable.brief.value?.phase)
    }

    // MARK: - 侧栏习惯角标（Sidebar.swift:72-79）

    @Test
    fun pendingHabitBadgeUsesTodayOrTheWeekOverview() {
        val today = LocalDate.of(2026, 12, 3)
        val daily = listOf(habit("a", due = true), habit("b", due = true, completed = true), habit("c", due = false))
        assertEquals(1, HabitListStore.pendingCount("2026-12-03", daily, emptyList(), today))
        val week = listOf(HabitDay("2026-12-02", 1, 3, 1 / 3.0), HabitDay("2026-12-03", 1, 4, 0.25))
        assertEquals(3, HabitListStore.pendingCount("2026-12-02", daily, week, today))
        assertEquals(0, HabitListStore.pendingCount("2026-11-20", daily, listOf(HabitDay("2026-11-20", 0, 2, 0.0)), today))
        assertEquals(0, HabitListStore.pendingCount("2026-12-02", daily, listOf(HabitDay("2026-12-03", 5, 4, 1.0)), today))
    }
}
