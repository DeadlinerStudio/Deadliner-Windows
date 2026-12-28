package com.deadliner.windows.app

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.FakeNotificationPort
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.notifications.NotificationSettings
import com.deadliner.windows.sync.SyncSettings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.tray.TraySettings
import com.deadliner.windows.ui.components.ModalLayer
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class OnboardingTest {
    private fun withModel(body: (AppModel, FakeNotificationPort) -> Unit) {
        TestCore.open().use { core ->
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            val notifications = FakeNotificationPort(authorized = false)
            TestAppModels.create(settings, core, notifications = notifications).use { body(it, notifications) }
        }
    }

    @Test
    fun returningSyncedInstallIsExemptAndExplicitReplayIsRemembered() = withModel { model, _ ->
        model.settings.putBoolean(SyncSettings.ENABLED_KEY, true)
        model.initializeOnboarding()
        assertFalse(model.onboardingOpen)
        assertTrue(model.settings.boolean(AppModel.ONBOARDING_DONE, false))
        model.replayOnboarding()
        model.initializeOnboarding()
        assertTrue(model.onboardingOpen)
        model.finishOnboarding(openSync = true)
        assertEquals(Page.SETTINGS, model.page)
        assertEquals(SettingsCategory.SYNC.storageValue, model.settings.string(SettingsCategory.OPEN_REQUEST_KEY))
        model.initializeOnboarding()
        assertFalse(model.onboardingOpen)
    }

    @Test
    fun firstLaunchWizardRequiresAnExplicitFinishAndUsesLivePreferences() = withModel { model, notifications ->
        model.initializeOnboarding()
        assertTrue(model.onboardingOpen)
        runDesktopComposeUiTest(780, 600) {
            setContent { DeadlinerTheme(AppearancePrefs()) { ModalLayer(model.sheets) { OnboardingHost(model) } } }
            onNodeWithText(tr("欢迎使用 Deadliner")).assertIsDisplayed()
            onNodeWithText(tr("上一步")).assertDoesNotExist()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(8f, 8f)) }
            onNodeWithText(tr("欢迎使用 Deadliner")).assertIsDisplayed()
            onRoot().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText(tr("现在设置同步")).assertIsDisplayed()
            onNodeWithText(tr("下一步")).performClick()
            onNodeWithContentDescription(tr("开启通知")).performClick()
            waitForIdle()
            onNodeWithText(tr("系统设置中没有允许 Deadliner 发送通知，可以在「系统设置 → 通知」中打开。")).assertIsDisplayed()
            assertFalse(NotificationSettings.enabled(model.settings))
            notifications.authorized = true
            onNodeWithContentDescription(tr("开启通知")).performClick()
            waitForIdle()
            assertTrue(NotificationSettings.enabled(model.settings))
            onNodeWithText(tr("下一步")).performClick()
            onNodeWithContentDescription(tr("在菜单栏显示 Deadliner")).performClick()
            assertFalse(TraySettings.read(model.settings).enabled)
            onNodeWithText(tr("下一步")).performClick()
            onNodeWithText(tr("跳过引导")).assertDoesNotExist()
            onNodeWithText(tr("上一步")).assertDoesNotExist()
            onNodeWithText(tr("开始使用")).performClick()
            waitForIdle()
            assertFalse(model.onboardingOpen)
            assertTrue(model.settings.boolean(AppModel.ONBOARDING_DONE, false))
        }
    }

    @Test
    fun skipAndReplayUseTheSamePersistedFlag() = withModel { model, _ ->
        model.initializeOnboarding()
        ReferenceShots.renderAll("frame-onboarding", 680, 520) { ModalLayer(model.sheets) { OnboardingHost(model) } }
        runDesktopComposeUiTest(680, 520) {
            setContent { DeadlinerTheme(AppearancePrefs()) { ModalLayer(model.sheets) { OnboardingHost(model) } } }
            onNodeWithText(tr("跳过引导")).performClick()
            waitForIdle()
            assertFalse(model.onboardingOpen)
            runOnIdle { model.replayOnboarding() }
            onNodeWithText(tr("欢迎使用 Deadliner")).assertIsDisplayed()
        }
    }

    @Test
    fun closingMainWindowUsesTrayOnlyAfterItsRegistrationSucceeded() = withModel { model, _ ->
        var exits = 0
        val exit = { exits++; Unit }
        model.requestMainWindowClose(exit)
        assertEquals(1, exits)
        model.trayAvailabilityChanged(true)
        model.requestMainWindowClose(exit)
        assertFalse(model.mainWindowVisible)
        assertEquals(1, exits)
        model.trayAvailabilityChanged(false)
        assertTrue(model.mainWindowVisible)
        model.openLifi()
        model.openLifi()
        assertEquals(2, model.lifiWindowActivation)
        model.openLifiSettings()
        assertEquals(SettingsCategory.LIFI.storageValue, model.settings.string(SettingsCategory.OPEN_REQUEST_KEY))
        model.closeLifiWindow()
        assertFalse(model.lifiWindowOpen)
    }

    @Test
    fun backgroundNotificationLaunchFinishesWithoutAnInvisibleProcess() = withModel { model, _ ->
        var exits = 0
        val exit = { exits++; Unit }
        model.beginNotificationLaunch()
        assertFalse(model.mainWindowVisible)
        model.notificationHandled(true, exit)
        model.notificationHandled(true, exit)
        assertEquals(1, exits)
        model.beginNotificationLaunch()
        model.trayAvailabilityChanged(true)
        model.notificationHandled(true, exit)
        assertEquals(1, exits)
        assertFalse(model.mainWindowVisible)
        model.trayAvailabilityChanged(false)
        model.beginNotificationLaunch()
        model.openPage(Page.OVERVIEW)
        model.notificationHandled(false, exit)
        assertTrue(model.mainWindowVisible)
        assertFalse(model.waitingForNotification)
        assertEquals(1, exits)
    }

    @Test
    fun controlWClosesOnlyTheWindowThatReceivedIt() = withModel { model, _ ->
        model.openSettingsWindow()
        model.openCliTasks()
        val close = { model.cliTasksWindowOpen = false }
        assertFalse(CommandShortcuts.handle(Key.W, true, false, true, false, model, close))
        assertTrue(model.cliTasksWindowOpen)
        assertTrue(CommandShortcuts.handle(Key.W, true, false, false, false, model, close))
        assertFalse(model.cliTasksWindowOpen)
        assertTrue(model.settingsWindowOpen)
        assertTrue(model.mainWindowVisible)
    }
}
