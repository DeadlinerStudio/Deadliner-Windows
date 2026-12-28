package com.deadliner.windows.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 应用激活的判定（Mac `applicationDidBecomeActive`；01 §2.1「Windows 对应做法」）：
 * 本应用窗口之间转移焦点不算激活，从别的应用切回来才算。
 */
class AppActivationTest {
    private var activations = 0
    private var deactivations = 0
    private val tracker = AppActivationTracker({ activations += 1 }, { deactivations += 1 })

    @Test
    fun firstFocusIsAnActivation() {
        assertFalse(tracker.isActive)
        tracker.focusGained()
        assertEquals(1, activations, "启动后第一次激活也算（01 §2.1 第 5 步）")
        assertTrue(tracker.isActive)
    }

    @Test
    fun switchingBetweenOwnWindowsIsNotAnActivation() {
        tracker.focusGained()
        // 主窗口 → 设置窗口：主窗口失焦（另一方是本应用窗口），设置窗口获得焦点。
        tracker.focusLost(toOwnWindow = true)
        tracker.focusGained()
        // 设置窗口 → 主窗口。
        tracker.focusLost(toOwnWindow = true)
        tracker.focusGained()
        assertEquals(1, activations)
        assertTrue(tracker.isActive)
    }

    @Test
    fun returningFromAnotherAppIsAnActivation() {
        tracker.focusGained()
        tracker.focusLost(toOwnWindow = false)
        assertFalse(tracker.isActive, "全部失焦视为进入后台")
        tracker.focusGained()
        assertEquals(2, activations)
        // 回来时落在另一个本应用窗口上也只算一次。
        tracker.focusLost(toOwnWindow = false)
        tracker.focusGained()
        tracker.focusLost(toOwnWindow = true)
        tracker.focusGained()
        assertEquals(3, activations)
    }

    /** 07：全部失焦时回调一次（Mac `applicationDidResignActive`）；本应用窗口之间切换、已经在后台时不回调。 */
    @Test
    fun losingFocusToAnotherAppDeactivatesOnce() {
        tracker.focusLost(toOwnWindow = false)
        assertEquals(0, deactivations, "还没激活过")
        tracker.focusGained()
        tracker.focusLost(toOwnWindow = true)
        tracker.focusGained()
        assertEquals(0, deactivations)
        tracker.focusLost(toOwnWindow = false)
        tracker.focusLost(toOwnWindow = false)
        assertEquals(1, deactivations)
        tracker.focusGained()
        tracker.focusLost(toOwnWindow = false)
        assertEquals(2, deactivations)
        assertEquals(2, activations)
    }
}
