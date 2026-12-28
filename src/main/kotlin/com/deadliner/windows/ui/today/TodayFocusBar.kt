package com.deadliner.windows.ui.today

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.deadliner.windows.ui.focus.FocusPanelTimerRow
import com.deadliner.windows.ui.focus.LocalFocusTimer
import com.deadliner.windows.ui.focus.LocalOpenFocusTimerWindow

/**
 * 正在专注时显示的计时条（Mac `TodayFocusBar`，Features/Today/TodayExtras.swift:212-224）：与托盘面板相同，可以暂停 / 继续 / 结束，
 * 点左边打开计时窗（`LocalOpenFocusTimerWindow`；接到 `AppModel.openFocusTimerWindow`）。
 *
 * 读 `LocalFocusTimer`（主窗口根部提供；截图里为 null，不显示），收集它的 `state`，有 `running`（包括 CLI 或另一个实例开始、
 * Store 核对时读出的计时）时画占满宽度的 [FocusPanelTimerRow]，否则什么也不画——不产生布局节点，`TodayContent` 的
 * `spacedBy(22)` 也不留间距（同 Mac `if` 不产生视图）。是否显示这一条（`style.showsFocus`）由 `TodayContent` 决定。
 *
 * 单独成一个可重启的组合函数：计时每秒更新 `state` 时只重组这一条（不要把 `state` 提到 `TodayContent` 里收集）。
 */
@Composable
fun TodayFocusBar(modifier: Modifier = Modifier) {
    val timer = LocalFocusTimer.current ?: return
    val open = LocalOpenFocusTimerWindow.current
    val state by timer.state.collectAsState()
    val running = state.running ?: return
    FocusPanelTimerRow(timer, running, onOpen = open, modifier = modifier.fillMaxWidth(), isBusy = state.isBusy)
}
