package com.deadliner.windows.ui.focus

import androidx.compose.runtime.staticCompositionLocalOf
import com.deadliner.windows.stores.FocusTimerStore

// 专注计时在界面树里的入口（Mac `@Environment(\.focusTimer)` 与 `@Environment(\.openWindow)` 打开计时窗）。
// 主窗口根部（`MainContent`，`ModalLayer` 之外，弹窗里也读得到）提供；截图测试不提供，计时条不出现（同 Mac 截图）。
// 「正在计时的任务」锁定编辑器的 `LocalRunningFocus` 在 `ui/tasks/editor/FocusStartSection.kt`，也由根部提供。共享文件：切片只用、不改。

/** 专注计时 Store（Mac `EnvironmentValues.focusTimer`）。为 null 时「今天」页的计时条、菜单栏面板的计时行都不显示。 */
val LocalFocusTimer = staticCompositionLocalOf<FocusTimerStore?> { null }

/** 打开计时窗（Mac `openWindow(id: FocusTimerWindow.id)`；接到 `AppModel.openFocusTimerWindow`）。 */
val LocalOpenFocusTimerWindow = staticCompositionLocalOf<() -> Unit> { {} }
