package com.deadliner.windows.app

import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.HabitCommandException
import com.deadliner.windows.stores.habitFocusGuard
import com.deadliner.windows.ui.components.SystemMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 08 的接线（F0）：任务编辑器的分类请求、归档页第一次读完的标志、系统动画设置的重读、
 * 归档页共用的专注检查。弹窗自己的行为见 08 的界面测试。
 */
class AppModelCategoriesTest {
    private val core = TestCore.open()
    private val model = TestAppModels.create(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core)

    @AfterTest
    fun tearDown() {
        model.close()
        core.close()
    }

    /** 编辑器开着（自己就是弹窗）时也能请求新建、管理分类。 */
    @Test
    fun editorRequestsAreKeptUntilTheSheetAnswers() {
        val entry = model.sheets.add({}, {}, animate = false)
        assertTrue(model.isModalOpen)
        var created: String? = null
        var closed = 0
        model.createCategoryForEditor { created = it }
        model.manageCategoriesForEditor { closed++ }
        model.editorNewCategory?.invoke("c1")
        model.editorManageCategories?.invoke()
        assertEquals("c1" to 1, created to closed)
        model.sheets.beginExit(entry)
    }

    /** 归档页第一次读完之前 `loaded` 为 false，不显示空状态。 */
    @Test
    fun archiveReportsTheFirstLoad() = runBlocking {
        assertFalse(model.archive.loaded.value)
        model.archive.refresh()
        withTimeout(5_000) { while (!model.archive.loaded.value) delay(10) }
        assertTrue(model.archive.tasks.value.isEmpty())
    }

    /** 系统「动画效果」在应用回到前台时重读，主题随之更新。 */
    @Test
    fun reduceMotionIsReadAgainOnActivation() {
        val previousRead = SystemMotion.read
        try {
            SystemMotion.read = { true }
            model.onActivated()
            assertTrue(SystemMotion.reduceMotion)
            SystemMotion.read = { false }
            assertTrue(SystemMotion.reduceMotion, "only refreshed on activation")
            model.onActivated()
            assertFalse(SystemMotion.reduceMotion)
        } finally {
            SystemMotion.read = previousRead
            SystemMotion.refresh()
        }
    }

    /** 归档页删除习惯也用的专注检查：只有未处理的专注触发回调，其他错误原样报告。 */
    @Test
    fun focusGuardIsShared() {
        var unresolved = 0
        assertFailsWith<HabitCommandException> {
            habitFocusGuard({ unresolved++ }) { error("End the active Habit focus before archiving or deleting it") }
        }
        assertEquals(1, unresolved)
        val other = assertFailsWith<HabitCommandException> { habitFocusGuard({ unresolved++ }) { error("database is locked") } }
        assertEquals("database is locked", other.message)
        assertEquals(1, unresolved)
        assertEquals(7, habitFocusGuard { 7 })
        assertTrue(model.archive.onFocusUnresolved != null, "wired to focusTimer.reconcile")
    }
}
