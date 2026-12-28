package com.deadliner.windows.platform

import com.deadliner.windows.app.SystemWakeEvents
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/** 每日概览的系统唤醒、会话解锁 / 切回和亮屏事件。定时检查始终由 DailyBriefController 独立运行。 */
object SessionEvents {
    val none = SystemWakeEvents.NONE
    private val windows by lazy { WindowsSessionEvents() }
    fun platform(): SystemWakeEvents = if (isWindows) windows else none
}

/** 所有订阅者共用一个不显示的顶层窗口；在通知已排入 EDT 后关闭订阅，也会撤销该次递送。 */
internal class WindowsSessionEvents(
    private val startWindow: (() -> Unit) -> AutoCloseable = WindowsSessionWindow::start,
    private val dispatch: (() -> Unit) -> Unit = { SwingUtilities.invokeLater(it) },
) : SystemWakeEvents {
    private class Listener(val notify: () -> Unit) {
        val active = AtomicBoolean(true)
    }

    private val lock = Any()
    private val listeners = mutableSetOf<Listener>()
    private var generation: Any? = null
    private var window: AutoCloseable? = null

    override fun subscribe(onEvent: () -> Unit): AutoCloseable {
        val listener = Listener(onEvent)
        synchronized(lock) {
            listeners.add(listener)
            if (generation == null) {
                val current = Any()
                generation = current
                try {
                    window = startWindow { deliver(current) }
                } catch (error: Throwable) {
                    listeners.remove(listener)
                    generation = null
                    throw error
                }
            }
        }
        return AutoCloseable {
            if (listener.active.compareAndSet(true, false)) {
                val closing = synchronized(lock) {
                    listeners.remove(listener)
                    if (listeners.isEmpty()) {
                        generation = null
                        window.also { window = null }
                    } else null
                }
                closing?.close()
            }
        }
    }

    private fun deliver(current: Any) {
        val targets = synchronized(lock) {
            if (generation !== current) return
            listeners.toList()
        }
        dispatch {
            for (listener in targets) if (listener.active.get()) listener.notify()
        }
    }
}

/** 只保留每日概览使用的通知；同步仍单独订阅系统睡眠/唤醒。每个原生窗口各有一份过滤状态。 */
internal class DailyBriefSessionFilter(private val nowNanos: () -> Long = System::nanoTime) {
    private var lastResume: Long? = null
    private var initialDisplaySeen = false

    fun accepts(message: Int, code: Long, consoleDisplay: Int? = null): Boolean = when (message) {
        WTS_SESSION_CHANGE -> code == WTS_UNLOCK || code == WTS_CONSOLE_CONNECT || code == WTS_REMOTE_CONNECT
        POWER_BROADCAST -> when (code) {
            RESUME_AUTOMATIC -> {
                val now = nowNanos()
                val duplicate = lastResume?.let { now - it in 0 until 2_000_000_000L } == true
                if (!duplicate) lastResume = now
                !duplicate
            }
            POWER_SETTING_CHANGE -> {
                // RegisterPowerSettingNotification delivers the current state once on registration.
                val hadInitialState = initialDisplaySeen
                if (consoleDisplay != null) initialDisplaySeen = true
                hadInitialState && consoleDisplay == DISPLAY_ON
            }
            else -> false
        }
        else -> false
    }

    companion object {
        const val POWER_BROADCAST = 0x0218
        const val POWER_SETTING_CHANGE = 0x8013L
        const val WTS_SESSION_CHANGE = 0x02B1
        private const val RESUME_AUTOMATIC = 0x0012L
        private const val WTS_UNLOCK = 8L
        private const val WTS_CONSOLE_CONNECT = 1L
        private const val WTS_REMOTE_CONNECT = 3L
        private const val DISPLAY_ON = 1
    }
}
