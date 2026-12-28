package com.deadliner.windows.app

import androidx.compose.ui.input.key.Key
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import java.awt.event.InputEvent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 主窗口以外的窗口里的快捷键（01 §2.3；A14、A15、A17）。 */
class CommandShortcutsTest {
    private val core = TestCore.open()
    private val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())

    private val digits = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight)

    @AfterTest
    fun tearDown() {
        model.close()
        core.close()
    }

    /** 按下 [key]（加 [modifiers]）交给 CommandShortcuts。 */
    private fun press(key: Key, modifiers: Int = 0) = CommandShortcuts.handle(
        key,
        ctrl = modifiers and InputEvent.CTRL_DOWN_MASK != 0,
        alt = modifiers and InputEvent.ALT_DOWN_MASK != 0,
        shift = modifiers and InputEvent.SHIFT_DOWN_MASK != 0,
        meta = modifiers and InputEvent.META_DOWN_MASK != 0,
        model = model,
    )

    @Test
    fun ctrlDigitsSelectPagesInOrder() {
        Page.entries.forEachIndexed { index, page ->
            assertTrue(press(digits[index], InputEvent.CTRL_DOWN_MASK))
            assertEquals(page, model.page)
        }
    }

    @Test
    fun ctrlNBringsMainWindowForwardAndSwitchesToTasks() {
        model.page = Page.HABITS
        val before = model.mainWindowActivation
        assertTrue(press(Key.N, InputEvent.CTRL_DOWN_MASK))
        assertEquals(Page.TASKS, model.page)
        assertEquals(before + 1, model.mainWindowActivation)
        model.page = Page.TODAY
        press(Key.N, InputEvent.CTRL_DOWN_MASK)
        assertEquals(Page.TODAY, model.page, "「今天」页新建任务不切页")
    }

    @Test
    fun ctrlCommaOpensSettingsAndCtrlFRequestsSearchFocus() {
        assertTrue(press(Key.Comma, InputEvent.CTRL_DOWN_MASK))
        assertTrue(model.settingsWindowOpen)
        val before = model.searchFocusRequest
        assertTrue(press(Key.F, InputEvent.CTRL_DOWN_MASK))
        assertEquals(before + 1, model.searchFocusRequest)
    }

    @Test
    fun ctrlShiftVGoesToFocusedTextField() {
        TextInputFocus.changed(true)
        try {
            assertFalse(press(Key.V, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK))
        } finally {
            TextInputFocus.changed(false)
        }
        assertTrue(press(Key.V, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK))
    }

    @Test
    fun plainKeysAndMetaAreIgnored() {
        assertFalse(press(Key.N))
        assertFalse(press(Key.Nine, InputEvent.CTRL_DOWN_MASK))
        assertFalse(press(Key.N, InputEvent.META_DOWN_MASK))
        assertTrue(press(Key.F5))
    }
}
