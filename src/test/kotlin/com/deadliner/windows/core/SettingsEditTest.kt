package com.deadliner.windows.core

import com.deadliner.windows.TestDirs
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 07：设置的批量写（[SettingsStore.edit]）和整份替换写文件（[AtomicFiles]）。 */
class SettingsEditTest {
    private val directory = TestDirs.newTempDir("settings-edit")
    private val file = directory.resolve(SettingsStore.FILE_NAME)

    private fun names(): List<String> = Files.list(directory).use { paths -> paths.map { it.fileName.toString() }.sorted().toList() }

    @Test
    fun editWritesAllKeysOnceAndBumpsRevisionOnce() {
        val settings = SettingsStore(file)
        settings.putString("old", "x")
        val before = settings.revision.value
        settings.edit {
            putString("a", "1")
            putBoolean("b", true)
            putInt("c", 3)
            putLong("d", 4L)
            putDouble("e", 0.5)
            remove("old")
            assertNull(settings.string("a"), "结束前不生效")
        }
        assertEquals(before + 1, settings.revision.value)
        val reread = SettingsStore(file)
        assertEquals("1", reread.string("a"))
        assertTrue(reread.boolean("b", false))
        assertEquals(3, reread.int("c", 0))
        assertEquals(4L, reread.long("d", 0))
        assertEquals(0.5, reread.double("e", 0.0))
        assertFalse(reread.contains("old"))
    }

    @Test
    fun editWithoutChangesOrWithAnExceptionWritesNothing() {
        val settings = SettingsStore(file)
        settings.putString("a", "1")
        val revision = settings.revision.value
        val written = Files.getLastModifiedTime(file)
        settings.edit { putString("a", "1"); remove("missing") }
        assertFailsWith<IllegalStateException> {
            settings.edit { putString("a", "2"); error("boom") }
        }
        assertEquals("1", settings.string("a"))
        assertEquals(revision, settings.revision.value)
        assertEquals(written, Files.getLastModifiedTime(file))
        assertEquals("1", SettingsStore(file).string("a"))
    }

    /** 审查修复：写文件失败时内存、[SettingsStore.revision] 都不变，同样的值再存一次会真的写进文件。 */
    @Test
    fun failedWriteKeepsTheOldValuesAndARetryReallyWrites() {
        val settings = SettingsStore(file)
        settings.putString("a", "1")
        val revision = settings.revision.value
        // 目标位置换成非空目录：改名一定失败（不依赖文件权限，Windows 上也一样）。
        val saved = Files.readString(file)
        Files.delete(file)
        Files.createDirectory(file)
        Files.writeString(file.resolve("child"), "x")
        val change: SettingsStore.Editor.() -> Unit = { putString("a", "2"); putBoolean("b", true) }
        assertFailsWith<java.io.IOException> { settings.edit(change) }
        assertFailsWith<java.io.IOException> { settings.remove("a") }
        assertEquals("1", settings.string("a"))
        assertFalse(settings.contains("b"))
        assertEquals(revision, settings.revision.value)

        Files.delete(file.resolve("child"))
        Files.delete(file)
        Files.writeString(file, saved)
        settings.edit(change)
        assertEquals(revision + 1, settings.revision.value)
        assertEquals("2", settings.string("a"))
        val reread = SettingsStore(file)
        assertEquals("2", reread.string("a"))
        assertTrue(reread.boolean("b", false))
        assertEquals(listOf(SettingsStore.FILE_NAME), names())
    }

    @Test
    fun atomicWriteReplacesTheFileAndLeavesNoTemporaryFiles() {
        val target = directory.resolve("备份 1.json")
        AtomicFiles.writeString(target, "旧")
        AtomicFiles.writeString(target, "新内容")
        assertContentEquals("新内容".toByteArray(), Files.readAllBytes(target), "UTF-8，没有 BOM")
        AtomicFiles.write(target, byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(target))
        assertEquals(listOf("备份 1.json"), names())
    }

    /** 失败时原来的文件不动，也不留下临时文件。 */
    @Test
    fun failedAtomicWriteKeepsTheOldTarget() {
        val target = Files.createDirectory(directory.resolve("not-a-file"))
        Files.writeString(target.resolve("child"), "x")
        assertFailsWith<java.io.IOException> { AtomicFiles.writeString(target, "新") }
        assertEquals("x", Files.readString(target.resolve("child")))
        assertEquals(listOf("not-a-file"), names())
        assertFailsWith<NoSuchFileException> { AtomicFiles.writeString(directory.resolve(Path.of("missing", "a.json")), "x") }
        assertFalse(Files.exists(directory.resolve("missing")), "不建目录")
    }
}
