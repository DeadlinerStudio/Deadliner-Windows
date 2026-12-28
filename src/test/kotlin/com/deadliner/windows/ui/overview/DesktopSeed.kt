package com.deadliner.windows.ui.overview

import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.OverviewTab
import com.deadliner.windows.stores.OverviewWorkbenchModel
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.runBlocking

/**
 * `desktop-*` 的数据（`Tests/CoreTests/OverviewTests.swift:190-212`）：新库里 12 个「桌面布局示例任务 N」，截止时间为导出时刻（2026-12-14 14:53）
 * 加 (i−3) 小时，i 为偶数的已完成；没有习惯和专注。「现在」是 [OverviewShots.desktopClock]。
 *
 * 打开后总览、所选月（2026-12）、区间、年度四类数据都已读好，直接画 `OverviewWorkbenchBody(seed.model, seed.workbench)` 或
 * `OverviewPageContent(…)`；不要画 `OverviewPage`（它会重新读取，画出加载中的样子）。用完 [close]。
 */
class DesktopSeed private constructor(private val core: DesktopCoreContainer, val model: AppModel, val workbench: OverviewWorkbenchModel) : AutoCloseable {
    /** 换分区（不重新读取）。 */
    fun show(tab: OverviewTab) {
        workbench.tab = tab
    }

    override fun close() {
        model.close()
        core.close()
    }

    companion object {
        fun open(): DesktopSeed {
            val exportInstant = ReferenceShots.exportClock.instant()
            val zone = ReferenceShots.exportClock.zone
            val core = TestCore.open()
            runBlocking {
                val commands = TaskCommands(core.database, clock = { exportInstant }, zone = { zone }) {}
                repeat(12) { i ->
                    val id = commands.save(TaskDraft(title = "桌面布局示例任务 ${i + 1}", dueAt = exportInstant.plusSeconds((i - 3) * 3600L)))
                    if (i % 2 == 0) commands.toggleComplete(id)
                }
            }
            val now = OverviewShots.desktopClock
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            val model = TestAppModels.create(settings, core, currentDate = { now.instant().atZone(zone).toLocalDate() }, overviewNow = now::instant)
            model.page = Page.OVERVIEW
            val workbench = OverviewWorkbenchModel(model.overview, model.insight, settings, clock = model.overviewClock)
            workbench.appear()
            runBlocking { model.overview.settle() }
            workbench.loadInsight()
            return DesktopSeed(core, model, workbench)
        }
    }
}
