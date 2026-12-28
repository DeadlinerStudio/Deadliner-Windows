package com.deadliner.windows.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.window.FrameWindowScope
import com.deadliner.windows.platform.isWindows
import kotlinx.coroutines.awaitCancellation
import java.awt.AWTEvent
import java.awt.Dimension
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import javax.swing.JFrame

/**
 * 内容区最小尺寸（Mac `.frame(minWidth:minHeight:)` 限的是内容，不含标题栏）：换算成含边框、标题栏、菜单栏的窗口最小尺寸。
 * 边框尺寸要等窗口有了原生对等体才准，所以在窗口打开、显示、换屏（DPI 变化）时重算。
 */
@Composable
fun FrameWindowScope.MinimumContentSize(width: Int, height: Int) {
    DisposableEffect(window, width, height) {
        val frame = window
        fun apply() {
            if (!frame.isDisplayable) return
            val insets = frame.insets
            val menu = (frame as? JFrame)?.jMenuBar?.takeIf { it.isVisible }?.preferredSize?.height ?: 0
            frame.minimumSize = Dimension(width + insets.left + insets.right, height + insets.top + insets.bottom + menu)
        }
        val windowListener = object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent) = apply()
        }
        val componentListener = object : ComponentAdapter() {
            override fun componentShown(e: ComponentEvent) = apply()
        }
        val screenListener = PropertyChangeListener { apply() }
        frame.addWindowListener(windowListener)
        frame.addComponentListener(componentListener)
        frame.addPropertyChangeListener("graphicsConfiguration", screenListener)
        apply()
        onDispose {
            frame.removeWindowListener(windowListener)
            frame.removeComponentListener(componentListener)
            frame.removePropertyChangeListener("graphicsConfiguration", screenListener)
        }
    }
}

/**
 * [counter] 每次增加时把这个窗口带到前台。窗口刚创建时的值不算（第一次组合发生在 pack() 里，那时还没定位置和大小）。
 * [keepOnTop]：窗口当前是置顶的（专注计时窗的「置顶」）传 true，带到前台后仍置顶（见 [bringToFront]）；取带到前台那一刻的值，
 * 它自己变化不会把窗口带到前台。
 */
@Composable
fun FrameWindowScope.BringToFrontOn(counter: Int, keepOnTop: Boolean = false) {
    val initial = remember { counter }
    val pinned by rememberUpdatedState(keepOnTop)
    LaunchedEffect(counter) {
        if (counter != initial) bringToFront(window, keepOnTop = pinned)
    }
}

/**
 * 应用级的激活状态（Mac `applicationDidBecomeActive` / `ResignActive`）。01 §2.1「Windows 对应做法」：
 * 任意一个本应用窗口获得焦点即视为「应用激活」，全部失焦视为「进入后台」。所以焦点在本应用的窗口之间转移
 * （主窗口 ↔ 设置窗口、对话框）不算激活；从别的应用切回来、还原最小化的窗口才算。
 * 只在 EDT 上使用。
 */
class AppActivationTracker(private val onActivated: () -> Unit, private val onDeactivated: () -> Unit) {
    /** 当前是否有本应用的窗口拥有焦点。 */
    var isActive = false
        private set

    /** 某个本应用窗口获得了焦点：之前不在前台就算一次激活。 */
    fun focusGained() {
        if (isActive) return
        isActive = true
        onActivated()
    }

    /**
     * 某个本应用窗口失去焦点；[toOwnWindow] 为焦点转给了本应用的另一个窗口（AWT 的 `oppositeWindow` 非空）。
     * 转到别的应用时算进入后台，只回调一次（没激活过、已经在后台时不回调）。
     */
    fun focusLost(toOwnWindow: Boolean) {
        if (toOwnWindow || !isActive) return
        isActive = false
        onDeactivated()
    }
}

/**
 * 监听应用激活与进入后台（[onDeactivated]，07 的同步用），直到协程取消（在 EDT 上调用，例如 `LaunchedEffect`）。用全局 AWT 监听器，所以主窗口、设置窗口、
 * 以后的托盘面板获得焦点都算。安装时已经有本应用窗口拥有焦点，立即算一次（启动后第一次激活，01 §2.1 第 5 步）。
 * AWT 的 `oppositeWindow` 只在另一方是同一应用的窗口时非空（`WindowEvent.getOppositeWindow` 文档）。
 */
suspend fun watchAppActivation(onActivated: () -> Unit, onDeactivated: () -> Unit): Nothing {
    val tracker = AppActivationTracker(onActivated, onDeactivated)
    val listener = AWTEventListener { event ->
        if (event !is WindowEvent) return@AWTEventListener
        when (event.id) {
            WindowEvent.WINDOW_GAINED_FOCUS -> tracker.focusGained()
            WindowEvent.WINDOW_LOST_FOCUS -> tracker.focusLost(toOwnWindow = event.oppositeWindow != null)
        }
    }
    val toolkit = Toolkit.getDefaultToolkit()
    toolkit.addAWTEventListener(listener, AWTEvent.WINDOW_FOCUS_EVENT_MASK)
    try {
        if (KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow != null) tracker.focusGained()
        awaitCancellation()
    } finally {
        toolkit.removeAWTEventListener(listener)
    }
}

/**
 * 把窗口带到前台：还原最小化、显示、`toFront()`。不对窗口本身 requestFocus（那会把键盘焦点从 Compose 内容上抢走），
 * 由系统把焦点还给窗口里上次的焦点组件。Windows 的前台锁拒绝时（只闪任务栏按钮），临时置顶一下，至少让窗口出现在最上层。
 *
 * [keepOnTop]：本来就置顶的窗口（每日概览，`alwaysOnTop = true`）传 true，临时置顶之后不再取消——否则会把它的置顶清掉，
 * 而 Compose 只在 `alwaysOnTop` 参数变化时才重设（gaps §1.14、daily-brief §10.5）。
 */
internal fun bringToFront(window: java.awt.Window, keepOnTop: Boolean = false) {
    if (window is Frame && window.extendedState and Frame.ICONIFIED != 0) {
        window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
    }
    if (!window.isVisible) window.isVisible = true
    window.toFront()
    if (isWindows && !window.isFocused) {
        window.isAlwaysOnTop = true
        if (!keepOnTop) window.isAlwaysOnTop = false
        window.toFront()
    }
}
