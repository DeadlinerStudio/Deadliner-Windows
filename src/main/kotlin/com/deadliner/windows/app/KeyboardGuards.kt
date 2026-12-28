package com.deadliner.windows.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import java.awt.KeyboardFocusManager
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

/**
 * 文本框是否有焦点（汇总 A14、A15）：所有文本框都挂 [trackTextInputFocus]，
 * 菜单快捷键据此决定是否把按键让给文本框。只算所在窗口处于激活状态的文本框，
 * 所以别的窗口里留着焦点的文本框不会影响当前窗口的快捷键。
 */
object TextInputFocus {
    private var focusedCount by mutableIntStateOf(0)

    val isActive: Boolean get() = focusedCount > 0

    internal fun changed(focused: Boolean) {
        focusedCount = (focusedCount + if (focused) 1 else -1).coerceAtLeast(0)
    }
}

@Composable
fun Modifier.trackTextInputFocus(): Modifier {
    val holder = remember { FocusHolder() }
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(holder, windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }.collect { holder.update(windowFocused = it) }
    }
    DisposableEffect(holder) {
        onDispose { holder.update(fieldFocused = false, windowFocused = false) }
    }
    return onFocusChanged { state -> holder.update(fieldFocused = state.isFocused, windowFocused = windowInfo.isWindowFocused) }
}

private class FocusHolder {
    private var fieldFocused = false
    private var windowFocused = false
    private var counted = false

    fun update(fieldFocused: Boolean = this.fieldFocused, windowFocused: Boolean = this.windowFocused) {
        this.fieldFocused = fieldFocused
        this.windowFocused = windowFocused
        val active = fieldFocused && windowFocused
        if (active != counted) {
            counted = active
            TextInputFocus.changed(active)
        }
    }
}

/**
 * 记下最近一次按下的键，供菜单命令区分「键盘快捷键触发」和「鼠标点菜单触发」。
 * 菜单快捷键由 Swing 在同一个 KEY_PRESSED 事件里处理，所以命令执行时这里已经是触发它的那次按键。
 */
object KeyPressTracker {
    private class Press(val keyCode: Int, val modifiersEx: Int, val keyChar: Char, val time: Long)

    @Volatile
    private var last: Press? = null
    private var installed = false

    fun install() {
        if (installed) return
        installed = true
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher { e ->
            if (e.id == KeyEvent.KEY_PRESSED) last = Press(e.keyCode, e.modifiersEx, e.keyChar, System.currentTimeMillis())
            false
        }
    }

    /** 刚才（[withinMillis] 内）按下的就是 [keyCode]：说明命令来自快捷键。 */
    fun justPressed(keyCode: Int, withinMillis: Long = 300): Boolean {
        val press = last ?: return false
        return press.keyCode == keyCode && System.currentTimeMillis() - press.time <= withinMillis
    }

    /**
     * 刚才的按键会输入字符（AltGr 布局下 Ctrl+Alt+字母 会产生字符，如德语 Ctrl+Alt+Q = @）。
     * Ctrl+Alt 本身产生的控制字符不算。
     */
    fun justTypedPrintable(keyCode: Int, withinMillis: Long = 300): Boolean {
        val press = last ?: return false
        if (press.keyCode != keyCode || System.currentTimeMillis() - press.time > withinMillis) return false
        val c = press.keyChar
        return c != KeyEvent.CHAR_UNDEFINED && !Character.isISOControl(c) &&
            (press.modifiersEx and (InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK)) != 0
    }
}
