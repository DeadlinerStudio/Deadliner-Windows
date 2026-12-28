package com.deadliner.windows.core

import com.deadliner.windows.TestDirs
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ReleaseStorageSafetyTest {
    @Test fun consecutiveMalformedSettingsKeepAllRecoveryCopies() {
        val dir = TestDirs.newTempDir("bad-settings")
        val file = dir.resolve(SettingsStore.FILE_NAME)
        val samples = listOf("bad settings 1", "{bad settings 2", "[3]")
        for (sample in samples) {
            Files.writeString(file, sample)
            assertFalse(SettingsStore(file).contains(DeviceIdentity.KEY))
        }
        assertEquals(samples.toSet(), Files.list(dir).use { paths -> paths.map { Files.readString(it) }.toList().toSet() })
        assertEquals(samples.first(), Files.readString(dir.resolve("settings.json.corrupt")))
    }

    @Test fun anOutOfRangeSettingDoesNotWrapIntoARealChoice() {
        val file = TestDirs.newTempDir("setting-range").resolve(SettingsStore.FILE_NAME)
        val settings = SettingsStore(file)
        settings.putLong("number", 4294967296L)
        settings.putLong("underflow", -4294967297L)
        settings.putLong("min", Int.MIN_VALUE.toLong())
        settings.putLong("max", Int.MAX_VALUE.toLong())
        assertEquals(15, settings.int("number", 15))
        assertEquals(15, settings.int("underflow", 15))
        assertEquals(Int.MIN_VALUE, settings.int("min", 15))
        assertEquals(Int.MAX_VALUE, settings.int("max", 15))
        settings.putString("badDouble", "NaN")
        assertEquals(1.0, settings.double("badDouble", 1.0))
        assertFailsWith<IllegalArgumentException> { settings.putDouble("infinite", Double.POSITIVE_INFINITY) }
        assertFalse(SettingsStore(file).contains("infinite"))
        assertTrue(Files.exists(file))
    }

    @Test fun aLongDiagnosticLineCannotOverflowPrimaryOrRotatedFiles() {
        val file = TestDirs.newTempDir("diagnostics-roll").resolve("synthetic.log")
        val input = ByteArray(3 * 100 + 47) { (it % 100).toByte() }
        RollingFileOutputStream(file, 100).use {
            it.write(input)
            it.write(99)
        }
        val rotated = file.resolveSibling("synthetic.log.1")
        assertTrue(Files.size(file) in 1..100)
        assertTrue(Files.size(rotated) in 1..100)
        val retained = Files.readAllBytes(rotated) + Files.readAllBytes(file)
        assertContentEquals((input + 99.toByte()).takeLast(retained.size).toByteArray(), retained)
    }

    @Test fun simultaneousAutoBackupsWithEqualNamesKeepEveryPayload() {
        val dir = TestDirs.newTempDir("auto-backups")
        val target = dir.resolve("recovery.json")
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val writes = (0 until 40).map { number ->
                executor.submit<String> {
                    start.await()
                    val file = AtomicFiles.writeUnique(target, number.toString().encodeToByteArray())
                    file.fileName.toString()
                }
            }
            start.countDown()
            assertEquals(40, writes.map { it.get(10, TimeUnit.SECONDS) }.distinct().size)
            assertEquals((0 until 40).toSet(), Files.list(dir).use { paths -> paths.map { Files.readString(it).toInt() }.toList().toSet() })
        } finally { executor.shutdownNow() }
    }

    @Test fun existingWindowsUtf8SettingsWithBomSurviveASave() {
        val dir = TestDirs.newTempDir("bom-settings")
        val file = dir.resolve(SettingsStore.FILE_NAME)
        Files.writeString(file, "\uFEFF" + """{"language":"zh","existing":23}""")
        val settings = SettingsStore(file)
        assertEquals(23, settings.int("existing", 0))
        settings.putString("new", "value")
        assertEquals("zh", SettingsStore(file).string("language"))
        assertEquals(listOf(file), Files.list(dir).use { it.toList() })
    }

    @Test fun writesAfterCloseCannotReopenAndReplaceALog() {
        val directory = TestDirs.newTempDir("closed-log")
        val file = directory.resolve("synthetic.log")
        val out = RollingFileOutputStream(file, 8)
        out.use { it.write("Test log".encodeToByteArray()) }
        out.close()
        assertFailsWith<java.io.IOException> { out.write(32) }
        assertEquals("Test log", Files.readString(file))
        assertEquals(listOf(file), Files.list(directory).use { it.toList() })
    }
}
