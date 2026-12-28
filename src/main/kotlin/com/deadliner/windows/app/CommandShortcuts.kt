package com.deadliner.windows.app

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * 主窗口以外的窗口（设置、CLI 任务、以后的专注计时、Lifi）没有菜单栏。Mac 的菜单命令在任一窗口都可用，
 * 这里在这些窗口的按键里处理同一组快捷键；Ctrl+N 会把主窗口带到前台（A17）。
 * 文本框里的冲突键（Ctrl+Shift+V）让给文本框（A15）；Ctrl+Alt+N 输入字符时不拦截（A14）。
 */
object CommandShortcuts {
    fun handle(event: KeyEvent, model: AppModel, closeWindow: (() -> Unit)? = null): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        return handle(event.key, event.isCtrlPressed, event.isAltPressed, event.isShiftPressed, event.isMetaPressed, model, closeWindow)
    }

    /** 按下一个键时执行对应命令；返回 true 表示已处理（不再传给其他控件）。 */
    fun handle(key: Key, ctrl: Boolean, alt: Boolean, shift: Boolean, meta: Boolean, model: AppModel, closeWindow: (() -> Unit)? = null): Boolean {
        if (meta) return false
        if (!ctrl && !alt && !shift && key == Key.F5) {
            model.refreshAndSync(); return true
        }
        if (!ctrl) return false
        when {
            key == Key.W && !shift && !alt && closeWindow != null -> closeWindow()
            key == Key.N && alt && !shift -> {
                if (TextInputFocus.isActive && KeyPressTracker.justTypedPrintable(java.awt.event.KeyEvent.VK_N)) return false
                model.quickAdd()
            }
            key == Key.N && shift && !alt -> model.newCategory()
            key == Key.N && !shift && !alt -> model.newTask()
            key == Key.L && !shift && !alt -> model.openLifi()
            key == Key.Comma && !shift && !alt -> model.openSettingsWindow()
            key == Key.F && !shift && !alt -> model.focusSearch()
            key == Key.R && !shift && !alt -> model.refreshAndSync()
            key == Key.V && shift && !alt -> {
                if (TextInputFocus.isActive) return false
                model.importShareLinkFromClipboard()
            }
            !shift && !alt && key in digitKeys -> model.select(Page.entries[digitKeys.indexOf(key)])
            else -> return false
        }
        return true
    }

    private val digitKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight)
}
