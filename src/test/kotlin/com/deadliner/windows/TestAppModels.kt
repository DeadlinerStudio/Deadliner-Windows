package com.deadliner.windows

import com.deadliner.platform.FocusAlarmPort
import com.deadliner.windows.ai.AiPorts
import com.deadliner.windows.lifi.LifiSessionFactory
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.ui.share.ShareClipboardWatch
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.notifications.NoopNotificationPort
import com.deadliner.windows.notifications.NotificationPort
import com.deadliner.windows.platform.ColorDialogs
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.platform.FileDialogs
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.sync.SyncPorts
import java.time.Instant
import java.time.LocalDate

/**
 * 04：测试与截图夹具用的 [AppModel]。倒计时提醒用 `FocusAlarmPort.NONE`，同 Mac 测试（App/AppModel.swift:97
 * `AppDelegate.isRunningTests ? FocusAlarmPortCompanion.shared.NONE : FocusAlarmScheduler()`）。
 *
 * 不用它、直接 `AppModel(settings, core, InMemoryCredentialStore())` 时会建默认的 `FocusAlarmScheduler`：通知总开关默认关着，开始倒计时后
 * `focusTimer.state.warning` 是「无法安排倒计时结束提醒，请在设置中开启通知」（约 1 秒），截图第 0 帧会带上这行橙字，
 * Mac 参考图没有。04 的界面截图（`focus-running-*`、`focus-running-window-*`、`focus-panel-row-*` 等）和集成测试都用这里；
 * 只有 `AppModelFocusTest` 故意用默认的提醒来测它。
 *
 * 文件、选色对话框也是替身（[FakeFileDialogs]、[FakeColorDialogs]，默认当作取消），测试不会弹出系统对话框。
 * 同步的端口默认一联网就抛异常（07，[SyncPorts.refusing]），AI 服务的也不连网络（05，[AiPorts.refusing]；要看请求时传替身）；系统通知默认是空实现，要看调用时传 [FakeNotificationPort]。
 * 凭据总是内存替身（[AppModel] 的这个参数没有默认值）：测试在 Windows 上跑也不碰凭据管理器。
 */
object TestAppModels {
    fun create(
        settings: SettingsStore,
        core: DesktopCoreContainer,
        currentDate: () -> LocalDate = LocalDate::now,
        shareClipboardWatch: ShareClipboardWatch = ShareClipboardWatch(),
        credentials: CredentialStore = InMemoryCredentialStore(),
        overviewNow: (() -> Instant)? = null,
        fileDialogs: FileDialogs = FakeFileDialogs(),
        syncPorts: SyncPorts = SyncPorts.refusing(),
        notifications: NotificationPort = NoopNotificationPort,
        colorDialogs: ColorDialogs = FakeColorDialogs(),
        aiPorts: AiPorts = AiPorts.refusing(),
        lifiSessions: LifiSessionFactory = LifiSessionFactory.Refusing,
    ): AppModel = AppModel(
        settings,
        core,
        credentials = credentials,
        shareClipboardWatch = shareClipboardWatch,
        currentDate = currentDate,
        focusAlarm = FocusAlarmPort.NONE,
        overviewNow = overviewNow,
        fileDialogs = fileDialogs,
        syncPorts = syncPorts,
        notifications = notifications,
        colorDialogs = colorDialogs,
        aiPorts = aiPorts,
        lifiSessions = lifiSessions,
    )
}
