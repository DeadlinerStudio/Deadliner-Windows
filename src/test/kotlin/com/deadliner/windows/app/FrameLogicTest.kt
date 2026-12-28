package com.deadliner.windows.app

import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.ProfileStore
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.ui.sidebar.SidebarLogic
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrameLogicTest {
    /** 「已同步 9:00」按默认时制断言，不随这台电脑的「短时间」格式变。 */
    @get:Rule
    val formats = PinnedSystemFormats()

    private val zone = ZoneOffset.ofHours(1)

    private fun task(uid: String, dueAt: String?, state: TaskState = TaskState.ACTIVE) = Task(
        uid, uid, "", null, dueAt, state, null, null, false, null,
        "2026-12-01T08:00:00.000Z", "2026-12-01T08:00:00.000Z", false, emptyList(),
    )

    @Test
    fun greetingFollowsHourRanges() {
        withLanguage(AppLanguage.ZH_HANS) {
            val expected = mapOf(
                4 to "夜深了，早点休息", 5 to "早上好", 8 to "早上好", 9 to "上午好", 11 to "上午好", 12 to "中午好",
                13 to "中午好", 14 to "下午好", 17 to "下午好", 18 to "晚上好", 22 to "晚上好", 23 to "夜深了，早点休息", 0 to "夜深了，早点休息",
            )
            expected.forEach { (hour, text) -> assertEquals(text, SidebarLogic.greeting(hour), "hour $hour") }
        }
    }

    @Test
    fun headerDateAndSyncTimeFormats() {
        val date = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, zone)
        assertEquals("12月8日 周二", SidebarLogic.monthDayWeekday(date, AppLanguage.ZH_HANS))
        assertEquals("Tue, Dec 8", SidebarLogic.monthDayWeekday(date, AppLanguage.EN))
        val synced = Instant.ofEpochSecond(1_800_000_000)
        assertEquals("9:00", SidebarLogic.shortTime(synced, zone, AppLanguage.ZH_HANS))
        assertEquals("9:00\u202FAM", SidebarLogic.shortTime(synced, zone, AppLanguage.EN))
        assertEquals("21:30", SidebarLogic.shortTime(date.toInstant(), zone, AppLanguage.ZH_HANS))
    }

    @Test
    fun footerTextForEveryStatus() {
        val t = DeadlinerPalette.light
        withLanguage(AppLanguage.ZH_HANS) {
            assertEquals("未启用同步", SidebarLogic.footer(SyncStatus.Disabled, t, zone).text)
            assertEquals("正在备份云端…", SidebarLogic.footer(SyncStatus.BackingUp, t, zone).text)
            assertEquals("等待确认", SidebarLogic.footer(SyncStatus.AwaitingConfirmation, t, zone).text)
            assertEquals("等待同步", SidebarLogic.footer(SyncStatus.Idle, t, zone).text)
            assertEquals("正在同步…", SidebarLogic.footer(SyncStatus.Syncing, t, zone).text)
            assertEquals("已同步 9:00", SidebarLogic.footer(SyncStatus.Succeeded(Instant.ofEpochSecond(1_800_000_000)), t, zone).text)
            assertEquals("同步失败", SidebarLogic.footer(SyncStatus.Failed("HTTP 500"), t, zone).text)
        }
        withLanguage(AppLanguage.EN) {
            assertEquals("Synced 9:00\u202FAM", SidebarLogic.footer(SyncStatus.Succeeded(Instant.ofEpochSecond(1_800_000_000)), t, zone).text)
        }
    }

    @Test
    fun taskBadgeCountsActiveTasksDueByEndOfToday() {
        val now = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, zone)
        val tasks = listOf(
            task("overdue", "2026-12-07T18:00:00"),
            task("today-later", "2026-12-08T23:59:00"),
            task("tomorrow-midnight", "2026-12-09T00:00:00"),
            task("no-due", null),
            task("done-today", "2026-12-08T10:00:00", TaskState.COMPLETED),
        )
        assertEquals(2, SidebarLogic.dueTaskCount(tasks, now))
        // 主窗口用主列表的 TaskItem（Mac Sidebar.swift:56,63-69），结果与原始列表相同。
        val items = tasks.map { TaskItem.from(it, zone) }
        assertEquals(2, SidebarLogic.dueTaskCount(items, now))
    }

    @Test
    fun coreDatesParseBothLocalFormatsAndInstants() {
        assertEquals(ZonedDateTime.of(2027, 1, 16, 18, 0, 0, 0, zone), CoreDates.parseLocal("2027-01-16T18:00:00", zone))
        assertEquals(ZonedDateTime.of(2027, 1, 16, 18, 0, 0, 0, zone), CoreDates.parseLocal("2027-01-16T18:00", zone))
        assertEquals(Instant.parse("2027-01-15T08:00:00Z"), CoreDates.parseLocal("2027-01-15T08:00:00.000Z", zone)?.toInstant())
        assertNull(CoreDates.parseLocal("", zone))
        assertNull(CoreDates.parseLocal("not a date", zone))
    }

    @Test
    fun profileNameAndInitial() {
        assertEquals("Deadliner", ProfileStore.displayName(""))
        assertEquals("D", ProfileStore.initial(""))
        assertEquals("小", ProfileStore.initial("小明"))
        assertEquals("A", ProfileStore.initial("alice"))
        assertEquals("👩‍💻", ProfileStore.initial("👩‍💻dev"))
    }

    @Test
    fun pagesAndGroupsMatchMacOrder() {
        assertEquals(listOf("today", "tasks", "habits", "capture", "overview", "focus", "archive", "settings"), Page.entries.map { it.storageValue })
        assertEquals(Page.entries, SidebarGroup.all.flatMap { it.pages })
        assertEquals(listOf(null, "记录", null), SidebarGroup.all.map { it.titleKey })
        assertEquals(Page.TODAY, Page.DEFAULT)
    }

    private fun withLanguage(language: AppLanguage, block: () -> Unit) {
        val previous = Strings.language
        try {
            Strings.language = language
            block()
        } finally {
            Strings.language = previous
        }
    }
}
