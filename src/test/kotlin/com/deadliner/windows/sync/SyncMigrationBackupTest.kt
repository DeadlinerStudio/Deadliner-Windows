package com.deadliner.windows.sync

import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.*

class SyncMigrationBackupTest {
    @Test
    fun fullBackupRoundTripKeepsTheReplacedDatabase() = runBlocking {
        val root = TestDirs.newTempDir("backup-roundtrip")
        TestCore.open(root).use { core ->
            val commands = TaskCommands(core.database) {}
            val id = commands.save(TaskDraft(title = "original"))
            val files = LocalBackup(core.database, root.resolve("safety"))
            val export = root.resolve("export.json")
            files.export(export)
            val snapshot = LocalBackup.check(Files.readAllBytes(export))
            val rootJson = Json.parseToJsonElement(snapshot).jsonObject
            assertEquals(1, rootJson.getValue("formatVersion").jsonPrimitive.int)
            assertEquals(listOf(id), rootJson.getValue("snapshot").jsonObject.getValue("tasks").jsonArray.map { it.jsonObject.getValue("uid").jsonPrimitive.content })
            val added = commands.save(TaskDraft(title = "newer"))
            val safety = files.restore(snapshot)
            assertEquals("original", core.database.tasks.find(id)?.title)
            assertNull(core.database.tasks.find(added))
            assertTrue(Files.readString(safety).contains("newer"))
        }
    }

    @Test
    fun consecutiveImportsKeepEachRecoveryPoint() = runBlocking {
        val root = TestDirs.newTempDir("backup-consecutive")
        TestCore.open(root).use { core ->
            val backups = LocalBackup(core.database, root.resolve("safety"))
            val commands = TaskCommands(core.database) {}
            val empty = core.database.backups.export()
            val original = commands.save(TaskDraft(title = "original"))
            val first = backups.restore(empty)
            val next = commands.save(TaskDraft(title = "next"))
            val second = backups.restore(empty)
            assertNotEquals(first, second)
            assertTrue(Files.readString(first).contains(original))
            assertTrue(Files.readString(second).contains(next))
            assertFailsWith<LocalBackup.ImportError.Rejected> {
                backups.restore("""{"formatVersion":99,"snapshot":{}}""")
            }
            assertTrue(Files.readString(first).contains(original))
            assertTrue(Files.readString(second).contains(next))
            assertEquals(3L, Files.list(backups.safetyDirectory).use { it.count() })
        }
    }

    @Test
    fun invalidContentIsRejectedWithoutReplacingData() = runBlocking {
        val root = TestDirs.newTempDir("backup-rejected")
        TestCore.open(root).use { core ->
            val id = TaskCommands(core.database) {}.save(TaskDraft(title = "keep me"))
            val backup = LocalBackup(core.database, root.resolve("safety"))
            val rejected = assertFailsWith<LocalBackup.ImportError.Rejected> { backup.restore("""{"formatVersion":99,"snapshot":{}}""") }
            assertTrue(rejected.message!!.startsWith(com.deadliner.windows.i18n.tr("备份文件无法导入：%@", "")))
            assertNotNull(core.database.tasks.find(id))
            assertTrue(Files.list(backup.safetyDirectory).use { it.count() } == 1L)
            val notADirectory = Files.createFile(root.resolve("file"))
            assertFails { backup.restore(core.database.backups.export(), notADirectory) }
            assertEquals("keep me", core.database.tasks.find(id)?.title)
        }
    }

    @Test
    fun strictUtf8ChecksOnlyTheEnvelopeAndKeepsOriginalBytes() {
        val json = """{"snapshot":{"tasks":[]}}"""
        assertEquals(json, LocalBackup.check(json.toByteArray()))
        assertEquals("\uFEFF$json", LocalBackup.check(("\uFEFF$json").toByteArray()))
        listOf("[]", "{}", "{\"snapshot\":[]}", "bad").forEach {
            assertFailsWith<LocalBackup.ImportError.NotBackup> { LocalBackup.check(it.toByteArray()) }
        }
        assertFailsWith<LocalBackup.ImportError.NotBackup> { LocalBackup.check(byteArrayOf(0xc3.toByte(), 0x28)) }
        val date = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, ZoneOffset.UTC)
        assertEquals("a-b-20261208-2130.json", LocalBackup.suggestedFileName("a:b", date))
    }

    @Test
    fun remoteBackupWritesOriginalBytesAndOnly404MeansMissing() = runBlocking {
        val directory = TestDirs.newTempDir("cloud-copy")
        val settings = SyncSettings("https://dav.example.test/folder/", "u", true)
        val raw = ("\uFEFF" + """ { "formatVersion":6,"snapshot":{"note":"A🙂"},"changes":[] }""" + "\r\n").encodeToByteArray()
        fun operation(status: Int) = RemoteBackup(settings, "fixture", directory = directory, http = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                assertEquals("GET", method)
                assertEquals(settings.remoteFileURL, url)
                assertNull(body)
                assertEquals(30_000L, timeoutMillis)
                return WebDavHttp.Response(status, body = raw)
            }
        }, clock = { Instant.parse("2026-12-10T01:02:03.123Z") })
        val result = assertIs<RemoteBackup.Result.Saved>(operation(200).run())
        assertEquals("kmp-changelog-v1-2026-12-10T01-02-03Z.json", result.file.fileName.toString())
        assertContentEquals(raw, Files.readAllBytes(result.file))
        val original = raw.copyOf()
        raw[raw.indexOf(65.toByte())] = 66
        val second = assertIs<RemoteBackup.Result.Saved>(operation(200).run())
        assertEquals("kmp-changelog-v1-2026-12-10T01-02-03Z-2.json", second.file.fileName.toString())
        assertContentEquals(raw, Files.readAllBytes(second.file))
        assertContentEquals(original, Files.readAllBytes(result.file))
        assertEquals(RemoteBackup.Result.NothingToBackUp, operation(404).run())
        for (code in listOf(401, 403, 409, 410, 500)) {
            assertFailsWith<SyncSettingsException> { operation(code).run() }
        }
    }
}
