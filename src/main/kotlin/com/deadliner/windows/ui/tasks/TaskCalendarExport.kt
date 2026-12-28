package com.deadliner.windows.ui.tasks

import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.core.trimSwift
import java.awt.Desktop
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 「添加到日历」的 Windows 做法（quickadd-capture §5）：把任务写成一个 `.ics` 文件，交给默认日历程序打开，
 * 由用户在那边确认保存。没有查重，提示里也没有日历名（拿不到）。
 *
 * 事件时间与备注照 Mac `Features/Calendar/CalendarBridge.swift:33-48`（[eventTimes]、[eventNotes]）；
 * 文件放在 `<数据目录>/tmp/calendar/<任务 uid>.ics`（[directoryUnder]），同名覆盖，每次导出时顺手删掉一天以前的旧文件。
 * 任务卡片菜单与详情的「分享 → 添加到日历」都经 `TaskListStore.addToCalendar`（`TaskInteractions.kt`）用这一份。
 *
 * @param directory 放 `.ics` 的目录（测试换成临时目录）。
 * @param opener 用默认程序打开文件；没有关联程序或打不开时返回 false。
 */
class TaskCalendarExport(
    private val directory: () -> Path = { directoryUnder(AppPaths.root()) },
    private val opener: (Path) -> Boolean = ::openWithDefaultApp,
    private val clock: () -> Instant = Instant::now,
) {
    /** 没有截止时间（Mac `BridgeError.noDeadline`，先于其他检查，勘误 E32）。 */
    class NoDeadlineException : Exception(tr("这个任务没有截止时间，无法放进日历"))

    /** 默认程序打不开 `.ics`（Windows 专用文案，措辞按推荐采用，2026-12-09）。 */
    class NoHandlerException : Exception(tr("calendar.icsNoHandler"))

    /**
     * 写出并打开。成功返回事件标题（提示「已在默认日历程序中打开「…」」用）；失败抛 [NoDeadlineException] / [NoHandlerException]
     * 或文件读写的 [IOException]。阻塞调用，放在 IO 线程上。
     */
    fun export(draft: TaskDraft): String {
        val file = write(draft)
        if (!opener(file)) throw NoHandlerException()
        return draft.title.trimSwift()
    }

    /** 只写文件（不打开），返回路径。 */
    fun write(draft: TaskDraft): Path {
        val now = clock()
        val content = icsContent(draft, now) ?: throw NoDeadlineException()
        val dir = directory()
        Files.createDirectories(dir)
        removeStale(dir, now)
        val file = dir.resolve("${fileStem(draft.id)}.ics")
        Files.write(file, content.toByteArray(Charsets.UTF_8))
        return file
    }

    private fun removeStale(dir: Path, now: Instant) {
        val cutoff = now.minus(Duration.ofDays(1))
        runCatching {
            Files.list(dir).use { files ->
                files.filter { it.fileName.toString().endsWith(".ics") }
                    .filter { Files.getLastModifiedTime(it).toInstant() < cutoff }
                    .forEach { runCatching { Files.deleteIfExists(it) } }
            }
        }
    }

    companion object {
        /** 应用里用的那一份。 */
        val default: TaskCalendarExport by lazy { TaskCalendarExport() }

        /** 数据目录下放 `.ics` 的目录：`<数据目录>/tmp/calendar`。 */
        fun directoryUnder(dataRoot: Path): Path = dataRoot.resolve("tmp").resolve("calendar")

        /** 文件名：任务 uid 只留字母、数字、`-`、`_`（避开 Windows 文件名里的非法字符）；新任务或滤空时用 `task`。 */
        internal fun fileStem(id: String?): String =
            id.orEmpty().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "task" }

        /** 事件时间（Mac `eventTimes`）：没有截止为 null；没有开始或开始不早于截止时取截止前 1 小时到截止。 */
        fun eventTimes(start: Instant?, due: Instant?): Pair<Instant, Instant>? {
            if (due == null) return null
            if (start == null || start >= due) return due.minusSeconds(3600) to due
            return start to due
        }

        /** 事件备注（Mac `eventNotes`）：先备注，有子任务时空一行再逐行列出「☑︎ 内容」/「☐ 内容」。 */
        fun eventNotes(draft: TaskDraft): String {
            val lines = mutableListOf<String>()
            if (draft.note.isNotEmpty()) lines += draft.note
            if (draft.subtasks.isNotEmpty()) {
                if (lines.isNotEmpty()) lines += ""
                lines += draft.subtasks.map { "${if (it.isCompleted) "☑︎" else "☐"} ${it.content}" }
            }
            return lines.joinToString("\n")
        }

        private val utcStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

        /**
         * `.ics` 全文（RFC 5545）：CRLF 换行、超过 75 字节折行；时间一律 UTC（省去 VTIMEZONE）；没有截止为 null。
         * 备注为空时不写 DESCRIPTION。
         */
        fun icsContent(draft: TaskDraft, now: Instant): String? {
            val (start, end) = eventTimes(draft.startAt, draft.dueAt) ?: return null
            val lines = buildList {
                add("BEGIN:VCALENDAR")
                add("VERSION:2.0")
                add("PRODID:-//Deadliner//Deadliner for Windows//EN")
                add("CALSCALE:GREGORIAN")
                add("METHOD:PUBLISH")
                add("BEGIN:VEVENT")
                add("UID:${escapeText(draft.id ?: "task")}@deadliner")
                add("DTSTAMP:${utcStamp.format(now)}")
                add("DTSTART:${utcStamp.format(start)}")
                add("DTEND:${utcStamp.format(end)}")
                add("SUMMARY:${escapeText(draft.title.trimSwift())}")
                val notes = eventNotes(draft)
                if (notes.isNotEmpty()) add("DESCRIPTION:${escapeText(notes)}")
                add("END:VEVENT")
                add("END:VCALENDAR")
            }
            return lines.joinToString("") { fold(it) + "\r\n" }
        }

        /** TEXT 值的转义：`\` `;` `,` 前加反斜杠，换行写成 `\n`。 */
        fun escapeText(text: String): String = buildString {
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            for (c in normalized) {
                when (c) {
                    '\\' -> append("\\\\")
                    ';' -> append("\\;")
                    ',' -> append("\\,")
                    '\n' -> append("\\n")
                    else -> append(c)
                }
            }
        }

        /** 折行：每行不超过 75 字节（续行以一个空格开头，空格也算在内），按码点切，不切断 UTF-8 字符。 */
        fun fold(line: String): String {
            if (line.toByteArray(Charsets.UTF_8).size <= 75) return line
            val out = StringBuilder()
            var used = 0
            var index = 0
            while (index < line.length) {
                val codePoint = line.codePointAt(index)
                val chars = Character.charCount(codePoint)
                val bytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
                if (used + bytes > 75) {
                    out.append("\r\n ")
                    used = 1
                }
                out.appendCodePoint(codePoint)
                used += bytes
                index += chars
            }
            return out.toString()
        }

        /** 用默认程序打开（`java.awt.Desktop`）；不支持或没有关联程序时返回 false。 */
        fun openWithDefaultApp(file: Path): Boolean {
            if (!Desktop.isDesktopSupported()) return false
            val desktop = Desktop.getDesktop()
            if (!desktop.isSupported(Desktop.Action.OPEN)) return false
            return try {
                desktop.open(file.toFile())
                true
            } catch (e: Exception) {
                // 没有关联程序（IOException）、平台不支持（UnsupportedOperationException）、无权限（SecurityException）等一律算打不开。
                System.err.println("[WARN][calendar] open failed: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
        }
    }
}
