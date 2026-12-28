package com.deadliner.windows.ui.tasks

import com.deadliner.windows.TestDirs
import com.deadliner.windows.stores.TaskDraft
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「添加到日历」的 .ics（eventTimes / eventNotes 照 Mac `ParityFeaturesTests.swift:221-246`）。
 * 卡片菜单与详情共用 [TaskCalendarExport]；导出、打开与「没有关联程序」见 `TasksLogicTest`。
 */
class TaskCalendarExportTest {
    private val due = Instant.parse("2027-01-18T08:00:00Z")

    @Test
    fun eventTimesFallBackToOneHourBeforeDue() {
        assertNull(TaskCalendarExport.eventTimes(null, null))
        assertEquals(due.minusSeconds(3600) to due, TaskCalendarExport.eventTimes(null, due))
        assertEquals(due.minusSeconds(3600) to due, TaskCalendarExport.eventTimes(due, due))
        assertEquals(due.minusSeconds(3600) to due, TaskCalendarExport.eventTimes(due.plusSeconds(60), due))
        assertEquals(due.minusSeconds(86400) to due, TaskCalendarExport.eventTimes(due.minusSeconds(86400), due))
    }

    @Test
    fun eventNotesListSubtasks() {
        val subtasks = listOf(TaskDraft.Subtask("1", "第一步", true), TaskDraft.Subtask("2", "第二步", false))
        assertEquals("备注\n\n☑︎ 第一步\n☐ 第二步", TaskCalendarExport.eventNotes(TaskDraft(note = "备注", subtasks = subtasks)))
        assertEquals("☑︎ 第一步\n☐ 第二步", TaskCalendarExport.eventNotes(TaskDraft(subtasks = subtasks)))
        assertEquals("", TaskCalendarExport.eventNotes(TaskDraft()))
    }

    @Test
    fun icsUsesCrlfUtcAndEscaping() {
        val draft = TaskDraft(title = "  周报, 第一版; 草稿\\  ", note = "第一行\n第二行", dueAt = due)
        val text = ics(draft.copy(id = "abc-123"), Instant.parse("2026-12-08T20:30:00Z"))
        val lines = text.split("\r\n")
        assertEquals("", lines.last())
        assertTrue(text.split("\r\n").dropLast(1).none { it.contains('\n') || it.contains('\r') })
        assertEquals(
            listOf(
                "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Deadliner//Deadliner for Windows//EN", "CALSCALE:GREGORIAN", "METHOD:PUBLISH",
                "BEGIN:VEVENT", "UID:abc-123@deadliner", "DTSTAMP:20261208T203000Z", "DTSTART:20270118T070000Z", "DTEND:20270118T080000Z",
                "SUMMARY:周报\\, 第一版\\; 草稿\\\\", "DESCRIPTION:第一行\\n第二行", "END:VEVENT", "END:VCALENDAR",
            ),
            lines.dropLast(1),
        )
        // 没有备注和子任务：不写 DESCRIPTION。
        assertTrue("DESCRIPTION" !in ics(TaskDraft(id = "u", title = "x", dueAt = due), due))
        // 没有截止时间：不能导出（Mac `BridgeError.noDeadline`，先于其他检查）。
        assertNull(TaskCalendarExport.icsContent(TaskDraft(id = "u", title = "x"), due))
    }

    @Test
    fun longLinesFoldAt75OctetsWithoutSplittingCharacters() {
        val title = "很".repeat(40) // 每个 3 字节
        val text = ics(TaskDraft(id = "u", title = title, dueAt = due), due)
        val physical = text.split("\r\n").dropLast(1)
        assertTrue(physical.all { it.toByteArray(Charsets.UTF_8).size <= 75 })
        val summary = physical.dropWhile { !it.startsWith("SUMMARY:") }.takeWhile { it.startsWith("SUMMARY:") || it.startsWith(" ") }
        assertTrue(summary.size > 1)
        assertEquals("SUMMARY:$title", summary.first() + summary.drop(1).joinToString("") { it.removePrefix(" ") })
    }

    @Test
    fun writesIntoDataRootTmpCalendar() {
        val root = TestDirs.newTempDir("ics")
        val export = TaskCalendarExport(directory = { TaskCalendarExport.directoryUnder(root) }, opener = { true }, clock = { due })
        val file = export.write(TaskDraft(id = "task-1", title = "x", dueAt = due))
        assertEquals(root.resolve("tmp").resolve("calendar").resolve("task-1.ics"), file)
        assertTrue(Files.readString(file).startsWith("BEGIN:VCALENDAR\r\n"))
        // uid 里 Windows 文件名不允许的字符被滤掉；新任务（没有 uid）用 task.ics。
        assertEquals("ab-c_1", TaskCalendarExport.fileStem("a/b:-c_*1?"))
        assertEquals("task", TaskCalendarExport.fileStem(null))
        assertEquals("task", TaskCalendarExport.fileStem("<>:"))
    }

    private fun ics(draft: TaskDraft, now: Instant): String = TaskCalendarExport.icsContent(draft, now) ?: error("expected ics content")
}
