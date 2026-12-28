package com.deadliner.windows.ui.today

import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import java.time.LocalDate

/**
 * `window-today-*` 的整窗夹具（Mac `testRenderFullWindowPages`，TaskListSnapshotTests.swift:206-259；tests-shots §2.5）：
 * 临时数据目录里的真实 [AppModel]，写入任务 A–E 和两个习惯（[TodaySample.Window.seed]），「今天」注入为导出日 2026-12-14，
 * 读完任务与习惯、显式选中 2026-12-14（[TodaySample.Window.load]），同步未启用（底栏「未启用同步」），停在「今天」页。
 *
 * 不调 `model.start()`：截图和集成测试都不需要每日概览定时器、计时核对、自动归档。用完 [close]（先关模型再关 Core）。
 */
class WindowTodayFixture(currentDate: (() -> LocalDate)? = null) : AutoCloseable {
    val core: DesktopCoreContainer = TestCore.open()

    /** [currentDate] 为 null 时「今天」固定为 2026-12-14（[TodaySample.Window.model]）；集成测试传可变的今天来模拟跨天。 */
    val model: AppModel = if (currentDate == null) {
        TodaySample.Window.model(core)
    } else {
        AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore(), currentDate = currentDate)
    }

    init {
        try {
            TodaySample.Window.seed(core.database)
            TodaySample.Window.load(model)
            model.syncStatus = SyncStatus.Disabled
            model.page = Page.TODAY
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override fun close() {
        model.close()
        core.close()
    }

    companion object {
        /** 建一个夹具，执行 [block]，结束后关闭。 */
        fun <T> use(currentDate: (() -> LocalDate)? = null, block: (WindowTodayFixture) -> T): T = WindowTodayFixture(currentDate).use(block)
    }
}
