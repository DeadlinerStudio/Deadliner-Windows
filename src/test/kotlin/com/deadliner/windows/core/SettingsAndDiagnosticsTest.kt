package com.deadliner.windows.core

import com.deadliner.windows.TestDirs
import org.junit.Assume
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.attribute.PosixFileAttributeView
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsAndDiagnosticsTest {
    @Test
    fun settingsRoundTripThroughJsonFile() {
        val dir = TestDirs.newTempDir("settings")
        val file = dir.resolve(SettingsStore.FILE_NAME)
        SettingsStore(file).apply {
            putString("deadliner.name", "示例")
            putBoolean("deadliner.flag", true)
            putInt("deadliner.count", 3)
            putDouble("deadliner.scale", 1.25)
        }
        val reloaded = SettingsStore(file)
        assertEquals("示例", reloaded.string("deadliner.name"))
        assertTrue(reloaded.boolean("deadliner.flag", false))
        assertEquals(3, reloaded.int("deadliner.count", 0))
        assertEquals(1.25, reloaded.double("deadliner.scale", 0.0))
        assertEquals(7, reloaded.int("missing", 7))
        reloaded.remove("deadliner.name")
        assertNull(SettingsStore(file).string("deadliner.name"))
        assertFalse(Files.exists(dir.resolve("settings.json.tmp")))
    }

    @Test
    fun corruptSettingsAreMovedAside() {
        val dir = TestDirs.newTempDir("settings-corrupt")
        val file = dir.resolve(SettingsStore.FILE_NAME)
        Files.writeString(file, "{not json", StandardCharsets.UTF_8)
        val store = SettingsStore(file)
        assertNull(store.string("anything"))
        assertTrue(Files.exists(dir.resolve("settings.json.corrupt")))
    }

    /** 格式不对的三种情况都算损坏：不是 JSON、根不是对象、不是 UTF-8。 */
    @Test
    fun everyKindOfBadContentCountsAsCorrupt() {
        for (bytes in listOf("".toByteArray(), "[1]".toByteArray(), byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28))) {
            val dir = TestDirs.newTempDir("settings-corrupt")
            val file = dir.resolve(SettingsStore.FILE_NAME)
            Files.write(file, bytes)
            assertFalse(SettingsStore(file).contains("anything"))
            assertFalse(Files.exists(file))
            assertContentEquals(bytes, Files.readAllBytes(dir.resolve("settings.json.corrupt")))
        }
    }

    /**
     * 审查修复：内容没坏、只是读不了时（权限、被占用），文件原样留着并抛出异常，不从空设置开始——否则同步设置丢失、设备 ID 会换一个。
     * 用 POSIX 权限模拟，Windows 上没有这种权限视图，跳过。
     */
    @Test
    fun unreadableSettingsAreKeptAndReported() {
        val dir = TestDirs.newTempDir("settings-unreadable")
        val file = dir.resolve(SettingsStore.FILE_NAME)
        val deviceId = DeviceIdentity.current(SettingsStore(file))
        val view = Files.getFileAttributeView(file, PosixFileAttributeView::class.java)
        Assume.assumeTrue(view != null)
        val permissions = view.readAttributes().permissions()
        view.setPermissions(emptySet())
        try {
            Assume.assumeFalse("root 不受权限限制", Files.isReadable(file))
            assertFailsWith<IOException> { SettingsStore(file) }
            assertTrue(Files.exists(file))
            assertFalse(Files.exists(dir.resolve("settings.json.corrupt")))
        } finally {
            view.setPermissions(permissions)
        }
        assertEquals(deviceId, DeviceIdentity.current(SettingsStore(file)))
    }

    /** 短时间读不了（别的程序正占着）会再试几次；一直读不了才抛。任何系统上都能跑：位置上是个目录。 */
    @Test
    fun aBrieflyUnreadableFileIsRetried() {
        val file = TestDirs.newTempDir("settings-retry").resolve(SettingsStore.FILE_NAME)
        Files.createDirectory(file)
        assertFailsWith<IOException> { SettingsStore(file) }
        assertTrue(Files.isDirectory(file), "不移走")

        val release = thread {
            Thread.sleep(20)
            Files.delete(file)
        }
        assertFalse(SettingsStore(file).contains("anything"))
        release.join()
        assertFalse(Files.exists(file.resolveSibling("settings.json.corrupt")))
    }

    @Test
    fun deviceIdIsGeneratedOnceWithWindowsPrefix() {
        val file = TestDirs.newTempDir("device").resolve(SettingsStore.FILE_NAME)
        val first = DeviceIdentity.current(SettingsStore(file))
        assertTrue(first.matches(Regex("windows-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")), first)
        assertEquals(first, DeviceIdentity.current(SettingsStore(file)))
    }

    @Test
    fun diagnosticsLogRollsToSingleBackup() {
        val dir = TestDirs.newTempDir("diag")
        val log = dir.resolve(Diagnostics.LOG_FILE_NAME)
        RollingFileOutputStream(log, maxBytes = 100).use { out ->
            repeat(5) { out.write(ByteArray(40) { 'a'.code.toByte() }); out.flush() }
        }
        assertTrue(Files.size(log) <= 100)
        assertTrue(Files.exists(dir.resolve("${Diagnostics.LOG_FILE_NAME}.1")))
        assertFalse(Files.exists(dir.resolve("${Diagnostics.LOG_FILE_NAME}.2")))
    }

    @Test
    fun timestampsMatchMacFormats() {
        assertEquals("2027-01-15T08:00:00.000Z", CoreTimestamps.instant(java.time.Instant.ofEpochSecond(1_800_000_000)))
        assertEquals("2027-01-15T18:00:00", CoreTimestamps.local(java.time.LocalDateTime.of(2027, 1, 15, 18, 0)))
    }
}
