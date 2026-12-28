package com.deadliner.windows.ui.tasks.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 正在进行的专注计时（只取编辑器、详情判断「锁定」要用的两项；Mac `FocusTimerStore.running`）。
 * 04 号模块接入专注后在主窗口根部（`ModalLayer` 之外）提供 [LocalRunningFocus]。
 */
data class RunningFocus(val targetId: String, val isHabit: Boolean)

/** 当前的专注计时；没有专注模块或没有在计时时为 null（编辑器、详情据此判断锁定，Mac `TaskEditorSheet.swift:36-39`）。 */
val LocalRunningFocus = compositionLocalOf<RunningFocus?> { null }

/** 这个任务正在专注计时：结束专注之前不能编辑（Mac `TaskEditorSheet.swift:36-39`、`TaskDetailSheet.swift:25-28`）。 */
fun RunningFocus?.locks(taskId: String?): Boolean = this != null && taskId != null && !isHabit && targetId == taskId

/**
 * 专注分组的实现（04 号模块提供）：`(targetId, isHabit, onStarted, onDismiss)`。开始专注后照 Mac `FocusTimerViews.swift:50`：
 * 有 `onStarted` 就调用它；否则设置 `focus.closeEditorOnStart`（[CLOSE_EDITOR_ON_START_KEY]）为真时调 `onDismiss` 关闭所在弹窗
 * （Mac 的 `@Environment(\.dismiss)`）。
 */
typealias FocusStartSectionContent = @Composable (targetId: String, isHabit: Boolean, onStarted: (() -> Unit)?, onDismiss: (() -> Unit)?) -> Unit

/** 「开始专注后关闭编辑窗口」（Mac `FocusTimerWindow.closeEditorKey`，FocusTimerViews.swift:102；默认 false）。 */
const val CLOSE_EDITOR_ON_START_KEY = "focus.closeEditorOnStart"

/** 04 号模块接入后提供专注分组的实现；为 null 时不显示（参考图里没有专注分组）。 */
val LocalFocusStartSection = staticCompositionLocalOf<FocusStartSectionContent?> { null }

/**
 * 任务编辑器、详情及习惯编辑器共用的专注入口。主窗口提供 `FocusStartGroup`；
 * 单独渲染表单截图时可以省略。详情开始专注后通过 [onStarted] 关闭，编辑器通过 [onDismiss] 响应关闭偏好。
 */
@Composable
fun FocusStartSection(targetId: String, isHabit: Boolean, onStarted: (() -> Unit)? = null, onDismiss: (() -> Unit)? = null) {
    LocalFocusStartSection.current?.invoke(targetId, isHabit, onStarted, onDismiss)
}
