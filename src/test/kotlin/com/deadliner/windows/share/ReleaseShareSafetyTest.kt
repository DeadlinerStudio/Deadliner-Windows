package com.deadliner.windows.share

import com.deadliner.windows.TestCore
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskListStore
import kotlinx.coroutines.*
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.*

// Produced by Android's DeadlinerURLScheme.encodeWithPassphrase using a synthetic GeneratedDDL.
internal const val ANDROID_V6_LINK = "https://www.aritxonly.top/deadliner/share?v=6&k=1&m=pass&s=kEcgC8aDV1avZIHulOsFYw&i=200000&d=BhmuBuGdZQP6jxHBK5qTUh4PMQYzY1wWizNEpng5LKEULfO7Up3pXSl_VFZl-Na5dmKgMOvxbVzP3CFGBV1gePfbQgSQ8nlj8A2YjEEVj4bnLa0fI-lFLvBOZf8y2uOA1CM"

// Produced by the Mac app's explicit v6 share action with a synthetic title and multiline note.
private const val MAC_V6_LINK = "https://www.aritxonly.top/deadliner/share?v=6&k=1&m=pass&s=Xk6zxnp7FxWx3bCjw2tx9g&i=200000&d=BglamS5bqj4fqlyKsA9irjAFyLCcvOmYROdmdSd5D5mbsPj6_Cww0AbNPWn5r-2YuKRbpDWNwAFOuQd9ZbSRyM94NZw07GC-GZbH7M5y-QD9rsSOAqGgsc1ObRpJjM4pbAzAUNK3h_ZNxuMJ95ArAnL8u2couSeWi5097w"

class ReleaseShareSafetyTest {
    @Test fun importsMacGeneratedV6WithMixedScriptsAndAnEmoji() {
        for (zone in listOf(ZoneId.of("Europe/Berlin"), ZoneId.of("Asia/Shanghai"))) {
            assertEquals(
                TaskDraft(
                    title = "Mac → Android 完成 QA", note = "Line 1\n第二行 🧪",
                    dueAt = LocalDateTime.of(2027, 1, 16, 14, 35).atZone(zone).toInstant(),
                ),
                TaskShareLink.decode(MAC_V6_LINK, zone),
            )
        }
    }

    @Test fun emitsExplicitAndroidV6WithOnlyThreeFieldsAndPreservesTheDefaultV1Format() {
        val zone = ZoneId.of("Europe/Berlin")
        val local = LocalDateTime.of(2027, 1, 2, 3, 4, 59)
        val due = local.atZone(zone).toInstant()
        val draft = TaskDraft(
            title = "Windows task", note = "Windows QA 中文", dueAt = due, startAt = due.minusSeconds(7200),
            categoryId = "category", isStarred = true,
            subtasks = listOf(TaskDraft.Subtask("private-id", "child", true)),
        )
        fun android(data: TaskDraft) = TaskShareLink.encode(data, zone = zone, format = TaskShareLink.Format.ANDROID_V6)
        val link = android(draft)
        assertTrue(link.startsWith("${TaskShareLink.PREFIX}?v=6&k=1&m=pass&s="))
        assertTrue("&i=200000&d=" in link)
        for (receiver in listOf(zone, ZoneId.of("Asia/Shanghai"))) {
            assertEquals(
                TaskDraft(title = draft.title, note = draft.note, dueAt = local.withSecond(0).atZone(receiver).toInstant()),
                TaskShareLink.decode(link, receiver),
            )
        }
        val original = TaskShareLink.encode(draft, zone = zone)
        assertTrue(original.startsWith("${TaskShareLink.PREFIX}?v=1&"))
        val restored = TaskShareLink.decode(original, zone)
        assertEquals(due, restored.dueAt)
        assertEquals(draft.startAt, restored.startAt)
        assertTrue(restored.isStarred)
        assertEquals("child", restored.subtasks.single().content)
        val out = Path.of(System.getProperty("deadliner.screenshotDir") ?: "build/screenshots").resolveSibling("share-link-windows-v6.txt")
        Files.createDirectories(out.parent)
        Files.writeString(out, link)
    }

    @Test fun androidEmissionRefusesMissingFieldsAndOversizedLinks() {
        fun rejected(draft: TaskDraft) = assertFailsWith<TaskShareLink.LinkException> {
            TaskShareLink.encode(draft, format = TaskShareLink.Format.ANDROID_V6)
        }.error
        val draft = TaskDraft(title = "example", dueAt = java.time.Instant.parse("2027-01-02T03:04:00Z"))
        assertEquals(TaskShareLink.LinkError.NO_DEADLINE, rejected(draft.copy(dueAt = null)))
        assertEquals(TaskShareLink.LinkError.EMPTY_TITLE, rejected(draft.copy(title = "  ")))
        assertEquals(TaskShareLink.LinkError.TOO_LARGE, rejected(draft.copy(note = "a".repeat(TaskShareLink.MAX_PAYLOAD_BYTES))))
        val note = TaskShareLink.base64url(Random(20261219).nextBytes(17_000))
        assertEquals(TaskShareLink.LinkError.TOO_LARGE, rejected(draft.copy(note = note)))
    }

    @Test fun invalidAndroidV6MetadataIsRejected() {
        for (invalid in listOf(
            ANDROID_V6_LINK + "#anything",
            ANDROID_V6_LINK + "&v=6",
            ANDROID_V6_LINK + "&d=other",
            ANDROID_V6_LINK.replace("i=200000", "i=abc"),
            ANDROID_V6_LINK.replace("k=1", "k=invalid"),
        )) {
            assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.decode(invalid) }
        }
    }

    @Test fun importsAndroidGeneratedV6InTheReceivingTimeZoneWithoutCreatingAnId() {
        for (zone in listOf(ZoneId.of("Europe/Berlin"), ZoneId.of("Asia/Shanghai"))) {
            val result = TaskShareLink.decode(ANDROID_V6_LINK, zone)
            assertEquals("KMP task", result.title)
            assertEquals("shared from Lifi", result.note)
            assertNull(result.id)
            assertNull(result.startAt)
            assertEquals(LocalDateTime.of(2026, 8, 13, 21, 30).atZone(zone).toInstant(), result.dueAt)
            assertFalse(result.isStarred)
            assertTrue(result.subtasks.isEmpty())
        }
        val legacy = ANDROID_V6_LINK.replace(TaskShareLink.PREFIX, TaskShareLink.LEGACY_PREFIX)
        assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.decode(legacy) }
        assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.decode(ANDROID_V6_LINK.replace("v=6", "v=1")) }
    }

    @Test fun androidV6RequiresANonblankTitleAndAnExactCalendarDate() {
        fun json(name: String, due: String) = """{"name":"$name","dueTime":"$due"}"""
        for (invalid in listOf("", "2026-03-1 00:00", "2026-01-01T04:30", "2026-01-01 04:30:59",
            "2026-02-29 12:00", "2027-01-01 24:00", "2026-01-01 12:60", "0000-01-01 00:00")) {
            assertFails { TaskShareLink.androidItem(json("sample", invalid)) }
        }
        assertFails { TaskShareLink.androidItem(json("   ", "2028-02-29 23:59")) }
        val leap = TaskShareLink.androidItem(json("  leap  ", "2028-02-29 23:59"))
        assertEquals("leap", leap.name)
        assertEquals("2028-02-29T23:59", leap.endTime)
        assertEquals("", leap.note)
    }

    @Test fun encodeRejectsExcessiveUncompressedBytesEvenIfTheyWouldCompressWell() {
        val draft = TaskDraft(title = "example", note = "长".repeat(TaskShareLink.MAX_PAYLOAD_BYTES / 3))
        assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.encode(draft) }
        assertEquals("ok", TaskShareLink.decode(TaskShareLink.encode(TaskDraft(title = "ok"))).title)
    }

    @Test fun encodeRejectsLinksLargerThanTheReaderAccepts() {
        val note = TaskShareLink.base64url(Random(20261219).nextBytes(17_000))
        assertTrue(note.length < TaskShareLink.MAX_PAYLOAD_BYTES)
        val draft = TaskDraft(title = "example", note = note)
        val error = assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.encode(draft) }
        assertFalse(error.message.orEmpty().contains(note))
    }

    @Test fun copyingOversizedTaskShowsAnErrorAndLeavesClipboardUntouched() = runBlocking(Dispatchers.Main) {
        TestCore.open().use { core ->
            var clipboard = "unchanged"
            val commands = TaskCommands(core.database, copyToClipboard = { clipboard = it }) {}
            val id = commands.save(TaskDraft(title = "example", note = "a".repeat(TaskShareLink.MAX_PAYLOAD_BYTES)))
            TaskListStore(core.database).use { store ->
                store.perform { commands.copyShareLink(id) }
                withTimeout(5_000) {
                    while (store.actionError == null && clipboard == "unchanged") delay(10)
                }
                assertEquals("unchanged", clipboard)
                assertNull(commands.lastCopiedShareLink)
                assertTrue(!store.actionError.isNullOrBlank())
            }
        }
    }

    @Test fun unrelatedClipboardPrefixesAreNotShareLinks() {
        for (prefix in listOf(TaskShareLink.PREFIX, TaskShareLink.LEGACY_PREFIX)) {
            assertFalse(TaskShareLink.isLink(prefix + "-other?v=1"))
            assertFalse(TaskShareLink.isLink(prefix + ".example.test?v=1"))
            assertFalse(TaskShareLink.isLink(prefix + "/other?v=1"))
            assertTrue(TaskShareLink.isLink(prefix + "?v=1"))
        }
    }
}
