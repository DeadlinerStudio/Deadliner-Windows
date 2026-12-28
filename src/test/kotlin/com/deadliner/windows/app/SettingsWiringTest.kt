package com.deadliner.windows.app

import com.deadliner.windows.FakeNotificationPort
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.ProfileStore
import kotlinx.coroutines.runBlocking
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 07 在 [AppModel] 上的接线：通知端口的挂点（gaps G11）、同步状态、个人资料入口、打开设置的请求。 */
class SettingsWiringTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val notifications = FakeNotificationPort()
    private val model = TestAppModels.create(settings, core, notifications = notifications)

    @AfterTest
    fun tearDown() {
        model.close()
        core.close()
    }

    @Test
    fun refreshAllReschedulesTheDailySummaryAndActivationRefreshesNotifications() {
        SwingUtilities.invokeAndWait { model.refreshAll() }
        assertEquals(listOf("summary"), notifications.calls)
        notifications.calls.clear()
        SwingUtilities.invokeAndWait { model.onActivated() }
        assertEquals(listOf("summary", "refresh"), notifications.calls, "回到前台：先 refreshAll，再不带 force 的 refresh")
        SwingUtilities.invokeAndWait { model.onDeactivated() }
    }

    @Test
    fun syncStatusIsTheControllersStatus() {
        assertEquals(SyncStatus.Disabled, model.syncStatus)
        model.sync.status = SyncStatus.Failed("HTTP 500")
        assertEquals(SyncStatus.Failed("HTTP 500"), model.syncStatus)
        model.syncStatus = SyncStatus.Syncing
        assertEquals(SyncStatus.Syncing, model.sync.status)
    }

    @Test
    fun editProfileOpensTheSheet() {
        assertFalse(model.profileSheetOpen)
        model.editProfile()
        assertTrue(model.profileSheetOpen)
    }

    @Test
    fun requestOpenWritesBothKeysTogether() {
        val revision = settings.revision.value
        SettingsCategory.requestOpen(settings, SettingsCategory.APPEARANCE)
        assertEquals("appearance", settings.string(SettingsCategory.STORAGE_KEY))
        assertEquals("appearance", settings.string(SettingsCategory.OPEN_REQUEST_KEY))
        assertEquals(revision + 1, settings.revision.value)
        assertEquals(SettingsCategory.SYNC, SettingsCategory.fromStorage("bogus"))
        assertEquals(SettingsCategory.SYNC, SettingsCategory.fromStorage(null))
        assertEquals(9, SettingsCategory.available.size)
    }

    /** 个人资料写入失败时，说明交给界面（不崩溃）。 */
    @Test
    fun profileChangeReportsErrors() {
        var error: String? = null
        runBlocking { model.changeProfile(onError = { error = it }) { throw ProfileStore.ProfileException("bad image") }.join() }
        assertEquals("bad image", error)
    }
}
