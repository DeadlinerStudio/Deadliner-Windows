package com.deadliner.windows.ui.lifi

import com.deadliner.windows.TestDirs
import com.deadliner.windows.app.LifiWindowBounds
import com.deadliner.windows.core.SettingsStore
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LifiWindowBoundsTest {
    @Test
    fun restoresDecoratedBoundsOnlyWhileTheTitleBarIsVisible() {
        val file = TestDirs.newTempDir("lifi-window").resolve(SettingsStore.FILE_NAME)
        val primary = Rectangle(0, 0, 1400, 1000)
        val secondary = Rectangle(-1280, -100, 1280, 800)
        val screens = listOf(primary, secondary)
        val saved = Rectangle(-800, -50, 720, 600)
        assertNull(LifiWindowBounds.read(SettingsStore(file), screens))
        LifiWindowBounds.write(SettingsStore(file), saved)
        assertEquals(saved, LifiWindowBounds.read(SettingsStore(file), screens))
        assertNull(LifiWindowBounds.read(SettingsStore(file), listOf(primary)))
        LifiWindowBounds.write(SettingsStore(file), Rectangle(20, 20, 2, 1))
        assertNull(LifiWindowBounds.read(SettingsStore(file), screens))
    }
}
