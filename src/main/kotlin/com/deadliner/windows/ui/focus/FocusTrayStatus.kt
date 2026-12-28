package com.deadliner.windows.ui.focus

import androidx.compose.ui.graphics.vector.ImageVector
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.FocusTimerTexts
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.PauseCircle
import io.github.composefluent.icons.regular.Timer

/**
 * 计时进行中时托盘图标的样子（Mac `FocusStatusLabel`，Features/Focus/FocusTimerViews.swift:292-308），给托盘（01）用：
 * 收集 `model.focusTimer.state`，`running` 非空时换成这里的图标与提示文字。
 */
object FocusTrayStatus {
    /** 走着 `timer`、暂停 `pause.circle`；托盘自己渲染成位图。 */
    fun icon(running: FocusTimerStore.Running): ImageVector = if (running.isRunning) Icons.Regular.Timer else Icons.Regular.PauseCircle

    /** 「正在专注 标题，时钟」，不超过托盘提示的长度上限。 */
    fun tooltip(running: FocusTimerStore.Running): String = FocusTimerTexts.trayTooltip(running)
}
