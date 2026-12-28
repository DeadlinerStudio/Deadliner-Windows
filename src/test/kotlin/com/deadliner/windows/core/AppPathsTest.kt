package com.deadliner.windows.core

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AppPathsTest {
    @Test
    fun environmentOverrideWins() {
        val root = AppPaths.resolveRoot(mapOf("DEADLINER_DATA_DIR" to "/tmp/x", "LOCALAPPDATA" to "C:\\Users\\a\\AppData\\Local"), "Windows 11", "/home/a")
        assertEquals(Path.of("/tmp/x"), root)
    }

    @Test
    fun windowsUsesLocalAppData() {
        val root = AppPaths.resolveRoot(mapOf("LOCALAPPDATA" to "/LocalAppData"), "Windows 11", "/Users/a")
        assertEquals(Path.of("/LocalAppData", "Deadliner"), root)
    }

    @Test
    fun windowsFallsBackToUserProfileWhenLocalAppDataMissing() {
        val root = AppPaths.resolveRoot(emptyMap(), "Windows 10", "/Users/a")
        assertEquals(Path.of("/Users/a", "AppData", "Local", "Deadliner"), root)
    }

    @Test
    fun macDevelopmentNeverUsesTheMacAppDirectory() {
        val root = AppPaths.resolveRoot(emptyMap(), "Mac OS X", "/Users/a")
        assertEquals(Path.of("/Users/a", "Library", "Application Support", "Deadliner-Windows-Dev"), root)
        assertFalse(root.toString().contains("com.deadliner.macos"))
    }

    @Test
    fun testsRunAgainstATemporaryDataDirectory() {
        val env = System.getenv("DEADLINER_DATA_DIR")
        kotlin.test.assertNotNull(env)
        assertEquals(Path.of(env), AppPaths.root())
    }
}
