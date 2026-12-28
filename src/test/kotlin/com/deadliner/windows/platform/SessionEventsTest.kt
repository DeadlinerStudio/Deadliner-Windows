package com.deadliner.windows.platform

import com.sun.jna.Memory
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionEventsTest {
    @Test
    fun onlyDailyBriefWakeSignalsAreDelivered() {
        var clock = 0L
        val filter = DailyBriefSessionFilter { clock }
        for (code in listOf(1L, 3L, 8L)) assertTrue(filter.accepts(0x02B1, code))
        for (code in listOf(2L, 4L, 7L, 99L)) assertFalse(filter.accepts(0x02B1, code))
        assertFalse(filter.accepts(0x001E, 0))
        assertFalse(filter.accepts(0x0218, 4)) // suspend
        assertTrue(filter.accepts(0x0218, 0x12))
        clock += 1_000_000_000
        assertFalse(filter.accepts(0x0218, 0x12))
        assertFalse(filter.accepts(0x0218, 7)) // RESUMESUSPEND follows RESUMEAUTOMATIC
        clock += 1_000_000_000
        assertTrue(filter.accepts(0x0218, 0x12))

        assertFalse(filter.accepts(0x0218, 0x8013, null)) // a different setting never primes the display
        assertFalse(filter.accepts(0x0218, 0x8013, 1)) // initial state sent by Windows
        assertFalse(filter.accepts(0x0218, 0x8013, 2)) // dim
        assertFalse(filter.accepts(0x0218, 0x8013, 0)) // off
        assertTrue(filter.accepts(0x0218, 0x8013, 1))
    }

    @Test
    fun consoleDisplaySettingChecksGuidAndDwordLength() {
        // Win32 lays out GUID.Data1/2/3 little-endian and Data4 in its written order.
        val expected = listOf(0x56,0x95,0xe6,0x6f,0x4a,0x70,0xa0,0x47,0x8f,0x24,0xc2,0x8d,0x93,0x6f,0xda,0x47).map { it.toByte() }.toByteArray()
        val guid = toastGuid(WindowsSessionWindow.CONSOLE_DISPLAY_STATE).use { it.getByteArray(0, 16) }
        assertContentEquals(expected, guid)
        Memory(24).use { payload ->
            payload.write(0, expected, 0, expected.size)
            payload.setInt(16, 4)
            payload.setInt(20, 1)
            assertEquals(1, WindowsSessionWindow.displayState(payload, guid))
            payload.setInt(16, 2)
            assertNull(WindowsSessionWindow.displayState(payload, guid))
            payload.setInt(16, 4)
            payload.setByte(0, 0)
            assertNull(WindowsSessionWindow.displayState(payload, guid))
        }
    }

    @Test
    fun closesLastNativeListenerAndDropsEventsFromOldWindowsAndQueuedCallbacks() {
        val native = mutableListOf<() -> Unit>()
        val pending = ArrayDeque<() -> Unit>()
        var closes = 0
        val hub = WindowsSessionEvents(
            startWindow = { event -> native += event; AutoCloseable { closes++ } },
            dispatch = { pending.addLast(it) },
        )
        var firstCount = 0
        var secondCount = 0
        var replacementCount = 0
        val first = hub.subscribe { firstCount++ }
        val second = hub.subscribe { secondCount++ }
        assertEquals(1, native.size)
        native[0]()
        first.close()
        first.close()
        pending.removeFirst()()
        assertEquals(0, firstCount)
        assertEquals(1, secondCount)
        assertEquals(0, closes)

        native[0]()
        second.close()
        assertEquals(1, closes)
        val replacement = hub.subscribe { replacementCount++ }
        assertEquals(2, native.size)
        native[0]()
        native[1]()
        while (pending.isNotEmpty()) pending.removeFirst()()
        assertEquals(1, secondCount)
        assertEquals(1, replacementCount)
        replacement.close()
        assertEquals(2, closes)
    }

    @Test
    fun callbacksArriveOnTheSwingEventThread() {
        lateinit var emit: () -> Unit
        var receivedOnEdt = false
        val subscription = WindowsSessionEvents(startWindow = { event ->
            emit = event
            AutoCloseable {}
        }).subscribe { receivedOnEdt = SwingUtilities.isEventDispatchThread() }
        try {
            Thread(emit).apply { start(); join() }
            SwingUtilities.invokeAndWait {}
            assertTrue(receivedOnEdt)
        } finally { subscription.close() }
    }
}
