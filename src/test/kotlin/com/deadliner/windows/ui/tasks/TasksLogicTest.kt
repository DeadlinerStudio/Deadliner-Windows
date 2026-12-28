package com.deadliner.windows.ui.tasks

import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.overlays.Celebration
import androidx.compose.ui.geometry.Size
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 任务页的纯逻辑：氛围光、鼓励语、菜单内容与启用规则、`.ics` 导出、彩带物理（02 §1、01 §2.5.2）。 */
class TasksLogicTest {
    private val now: Instant = Instant.ofEpochSecond(1_800_000_000)
    private val zone = ZoneOffset.ofHours(1)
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

    private fun task(
        id: String,
        dueInSeconds: Long?,
        state: TaskState = TaskState.ACTIVE,
        starred: Boolean = false,
    ) = TaskItem(
        id = id, title = "任务 $id", note = "", startAt = null, dueAt = dueInSeconds?.let(now::plusSeconds), state = state,
        isStarred = starred, categoryId = null, subtaskDone = 0, subtaskTotal = 0,
        createdAt = now.minusSeconds(86_400L * 6), updatedAt = null,
    )

    private fun actions(log: MutableList<String> = mutableListOf(), detail: Boolean = true, calendar: Boolean = true) = TaskCardActions(
        toggleComplete = { log += "toggle" },
        open = { log += "open" },
        toggleStar = { log += "star" },
        toggleGiveUp = { log += "giveUp" },
        archive = { log += "archive" },
        delete = { log += "delete" },
        postpone = { amount, hours -> log += "postpone $amount $hours" },
        select = { log += "select" },
        share = { log += "share" },
        detail = if (detail) ({ log += "detail" }) else null,
        addToCalendar = if (calendar) ({ log += "calendar" }) else null,
    )

    private fun List<MenuEntry>.labels(): List<String> = map {
        when (it) {
            is MenuEntry.Action -> it.label
            is MenuEntry.Toggle -> it.label
            is MenuEntry.Radio -> it.label
            is MenuEntry.Submenu -> it.label
            is MenuEntry.Header -> it.label
            MenuEntry.Divider -> "—"
        }
    }

    private fun List<MenuEntry>.action(label: String) = filterIsInstance<MenuEntry.Action>().single { it.label == label }

    // MARK: - 氛围光

    @Test
    fun atmosphereToneFollowsWorstActiveTask() {
        val light = DeadlinerPalette.light
        assertEquals(light.primary, atmosphereTone(emptyList(), now, light, zone))
        assertEquals(light.primary, atmosphereTone(listOf(task("a", 86_400L * 5)), now, light, zone))
        assertEquals(light.tertiary, atmosphereTone(listOf(task("a", 86_400L * 5), task("b", 3_600L)), now, light, zone))
        assertEquals(light.error, atmosphereTone(listOf(task("b", 3_600L), task("c", -60L)), now, light, zone))
        // 已完成 / 已放弃的不算，即使它们逾期了。
        assertEquals(
            light.primary,
            atmosphereTone(listOf(task("c", -60L, TaskState.COMPLETED), task("d", -60L, TaskState.ABANDONED)), now, light, zone),
        )
        // 用调色板角色色，不受自定义状态色影响。
        val custom = light.copy(statusOverrides = mapOf(com.deadliner.windows.theme.IndicatorStatus.PASSED to androidx.compose.ui.graphics.Color.Magenta))
        assertEquals(light.error, atmosphereTone(listOf(task("c", -60L)), now, custom, zone))
    }

    // MARK: - 鼓励语

    @Test
    fun quoteIndexIsMinutePlusOffsetModTwenty() {
        assertEquals(20, MotivationalQuotes.chinese.size)
        assertEquals(20, MotivationalQuotes.english.size)
        val minute = Instant.ofEpochSecond(60L * 1_000_003) // floor(ts/60) % 20 = 3
        assertEquals(MotivationalQuotes.chinese[3], MotivationalQuotes.quote(minute, MotivationalQuotes.chinese, offset = 0))
        assertEquals(MotivationalQuotes.chinese[5], MotivationalQuotes.quote(minute.plusSeconds(59), MotivationalQuotes.chinese, offset = 2))
        assertEquals(MotivationalQuotes.chinese[4], MotivationalQuotes.quote(minute.plusSeconds(60), MotivationalQuotes.chinese, offset = 0))
        assertEquals(MotivationalQuotes.english[2], MotivationalQuotes.quote(minute, MotivationalQuotes.english, offset = 19))
        // window-tasks 参考图（2026-12-14 导出）：截图时钟 = 导出时刻 + 1 s，floor(ts/60)%20 = 13；
        // 中文偏移 11 → 第 5 句（下标 4）「提醒：别躺了，起来肝！」，英文偏移 8 → 第 2 句（下标 1）「Progress: 1% → 99%」，浅色深色相同。
        val export = Clock.offset(ReferenceShots.exportClock, Duration.ofSeconds(1)).instant()
        assertEquals(13, Math.floorMod(Math.floorDiv(export.epochSecond, 60L), 20L).toInt())
        for (dark in listOf(false, true)) {
            assertEquals(MotivationalQuotes.chinese[4], MotivationalQuotes.quote(export, MotivationalQuotes.chinese, WindowSample.quoteOffset(english = false, dark = dark)))
            assertEquals(MotivationalQuotes.english[1], MotivationalQuotes.quote(export, MotivationalQuotes.english, WindowSample.quoteOffset(english = true, dark = dark)))
        }
        assertTrue(MotivationalQuotes.chinese[4].startsWith("提醒：别躺了，起来肝！"))
        assertTrue(MotivationalQuotes.english[1].startsWith("Progress: 1% → 99%"))
        Strings.language = AppLanguage.EN
        assertEquals(MotivationalQuotes.english, MotivationalQuotes.current())
    }

    // MARK: - 卡片菜单

    @Test
    fun activeTaskMenuMatchesMacOrder() {
        val log = mutableListOf<String>()
        val entries = taskCardMenu(task("a", 86_400L, starred = true), actions(log), withToggle = true)
        assertEquals(
            listOf("标记完成", "查看详情", "编辑", "取消标星", "延期", "放弃", "归档（需先完成或放弃）", "复制分享链接", "复制 Android v6 链接…", "添加到日历", "—", "选择", "删除"),
            entries.labels(),
        )
        assertFalse(entries.action("归档（需先完成或放弃）").enabled)
        assertTrue(entries.action("复制 Android v6 链接…").enabled)
        assertTrue(entries.action("删除").destructive)
        val postpone = entries.filterIsInstance<MenuEntry.Submenu>().single()
        (postpone.entries.first() as MenuEntry.Action).onClick()
        entries.action("标记完成").onClick()
        entries.action("删除").onClick()
        assertEquals("toggle", log[1])
        assertEquals("delete", log[2])
        assertTrue(log[0].startsWith("postpone "))
    }

    @Test
    fun finishedAndUndatedTaskMenusHideInapplicableItems() {
        // 「…」菜单不含完成开关；没有截止时不能延期、不能加日历；没有详情回调时不显示「查看详情」。
        val menu = taskCardMenu(task("a", null), actions(detail = false), withToggle = false)
        assertFalse(menu.action("复制 Android v6 链接…").enabled)
        val undated = menu.labels()
        assertEquals(listOf("编辑", "标星", "放弃", "归档（需先完成或放弃）", "复制分享链接", "复制 Android v6 链接…", "—", "选择", "删除"), undated)

        val completed = taskCardMenu(task("b", 86_400L, TaskState.COMPLETED), actions(), withToggle = true)
        assertEquals(
            listOf("取消完成", "查看详情", "编辑", "标星", "归档", "复制分享链接", "复制 Android v6 链接…", "添加到日历", "—", "选择", "删除"),
            completed.labels(),
        )
        assertTrue(completed.action("归档").enabled)

        // 已放弃：完成开关禁用，「取消放弃」，可以归档。
        val abandoned = taskCardMenu(task("c", 86_400L, TaskState.ABANDONED), actions(calendar = false), withToggle = true)
        assertFalse(abandoned.action("标记完成").enabled)
        assertTrue("取消放弃" in abandoned.labels())
        assertTrue(abandoned.action("归档").enabled)
        assertFalse("添加到日历" in abandoned.labels())
    }

    @Test
    fun filterMenuListsCategoriesBySortOrderAndTimings() {
        val root = TestDirs.newTempDir("tasks-filter")
        val core = TestCore.open(root)
        val store = TaskListStore(core.database, SettingsStore(root.resolve("filter-settings.json")))
        try {
            val categories = SampleTasks.categories.values.reversed().associateBy { it.id }
            var created = 0
            var browsed = 0
            val entries = filterMenu(store, categories, { created++ }, { browsed++ })
            assertEquals(
                listOf("只看星标", "—", "全部分类", "—", "工作", "学习", "生活", "未分类", "新建分类…", "分类详情…", "全部任务", "—") +
                    CompletionTiming.entries.map { it.title },
                entries.labels(),
            )
            entries.filterIsInstance<MenuEntry.Radio>().single { it.label == "学习" }.onClick()
            assertEquals("c2", store.categoryFilter)
            entries.filterIsInstance<MenuEntry.Toggle>().single().onClick()
            assertTrue(store.starredOnly)
            entries.filterIsInstance<MenuEntry.Radio>().single { it.label == "未分类" }.onClick()
            assertEquals(TaskListStore.UNCATEGORIZED, store.categoryFilter)
            entries.filterIsInstance<MenuEntry.Radio>().single { it.label == CompletionTiming.entries.last().title }.onClick()
            assertEquals(CompletionTiming.entries.last(), store.timingFilter)
            entries.action("新建分类…").onClick()
            entries.action("分类详情…").onClick()
            assertEquals(1, created)
            assertEquals(1, browsed)
        } finally {
            store.close()
            core.close()
        }
    }

    // MARK: - 添加到日历（.ics）

    @Test
    fun icsContentUsesUtcCrlfAndMacEventRules() {
        val due = Instant.parse("2027-01-15T10:00:00Z")
        val draft = TaskDraft(
            id = "t-1", title = "  周报, 第 3 版; 草稿  ", note = "第一行\n第二行", dueAt = due,
            subtasks = listOf(TaskDraft.Subtask("s1", "整理", true), TaskDraft.Subtask("s2", "发出", false)),
        )
        val ics = assertNotNullIcs(TaskCalendarExport.icsContent(draft, now))
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
        assertFalse(ics.replace("\r\n", "").contains('\n'), "only CRLF line breaks")
        val lines = ics.split("\r\n")
        assertTrue("UID:t-1@deadliner" in lines)
        assertTrue("DTSTAMP:20270115T080000Z" in lines)
        // 没有开始时间：截止前 1 小时到截止。
        assertTrue("DTSTART:20270115T090000Z" in lines)
        assertTrue("DTEND:20270115T100000Z" in lines)
        assertTrue("SUMMARY:周报\\, 第 3 版\\; 草稿" in lines)
        assertTrue("DESCRIPTION:第一行\\n第二行\\n\\n☑︎ 整理\\n☐ 发出" in lines)

        // 开始早于截止时用开始时间；没有备注与子任务时不写 DESCRIPTION；没有截止时不能导出。
        val ranged = TaskCalendarExport.icsContent(TaskDraft(id = "t-2", title = "会", startAt = due.minusSeconds(7200), dueAt = due), now)!!
        assertTrue("DTSTART:20270115T080000Z" in ranged.split("\r\n"))
        assertFalse(ranged.contains("DESCRIPTION"))
        assertNull(TaskCalendarExport.icsContent(TaskDraft(title = "无截止"), now))
        assertEquals(due.minusSeconds(3600) to due, TaskCalendarExport.eventTimes(due.plusSeconds(1), due))
    }

    private fun assertNotNullIcs(value: String?): String = value ?: error("expected ics content")

    @Test
    fun icsFoldsAt75OctetsWithoutSplittingCharacters() {
        val line = "SUMMARY:" + "截止".repeat(40)
        val folded = TaskCalendarExport.fold(line)
        val parts = folded.split("\r\n")
        assertTrue(parts.size > 1)
        parts.forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 75, it) }
        parts.drop(1).forEach { assertTrue(it.startsWith(" ")) }
        assertEquals(line, parts.first() + parts.drop(1).joinToString("") { it.substring(1) })
        assertEquals("SHORT:1", TaskCalendarExport.fold("SHORT:1"))
        assertEquals("a\\\\b\\nc", TaskCalendarExport.escapeText("a\\b\r\nc"))
    }

    @Test
    fun exportWritesFileOpensItAndReportsMissingHandler() {
        val dir = TestDirs.newTempDir("ics")
        val opened = mutableListOf<java.nio.file.Path>()
        val export = TaskCalendarExport(directory = { dir }, opener = { opened.add(it); true }, clock = { now })
        val draft = TaskDraft(id = "t-9", title = " 交报告 ", dueAt = now.plusSeconds(3600))
        assertEquals("交报告", export.export(draft))
        assertEquals(listOf(dir.resolve("t-9.ics")), opened)
        assertTrue(Files.readString(dir.resolve("t-9.ics")).startsWith("BEGIN:VCALENDAR\r\n"))

        assertFailsWith<TaskCalendarExport.NoDeadlineException> { export.export(TaskDraft(id = "t-0", title = "无截止")) }
        val failing = TaskCalendarExport(directory = { dir }, opener = { false }, clock = { now })
        val error = assertFailsWith<TaskCalendarExport.NoHandlerException> { failing.export(draft) }
        assertEquals("没有可以打开日历文件（.ics）的程序", error.message)
    }

    // MARK: - 彩带

    @Test
    fun celebrationParticlesFollowMacPhysics() {
        val particles = Celebration.makeParticles(Random(7))
        assertEquals(90, particles.size)
        assertTrue(particles.withIndex().all { (i, p) -> if (i % 2 == 0) p.x == 0.05f && p.vx > 0 else p.x == 0.95f && p.vx < 0 })
        assertTrue(particles.all { it.y == 0.02f && it.size in 5f..10f && it.vy in -0.15f..0.35f })
        val p = particles.first()
        val size = Size(1000f, 500f)
        val at1 = Celebration.position(p, 1f, size)
        assertEquals((p.x + p.vx) * 1000f, at1.x, 0.01f)
        assertEquals((p.y + p.vy + 0.45f) * 500f, at1.y, 0.01f)
        assertEquals(1f, Celebration.opacity(0f))
        assertEquals(0.5f, Celebration.opacity(1.5f), 0.0001f)
        assertEquals(0f, Celebration.opacity(1.8f))
    }
}
