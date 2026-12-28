package com.deadliner.windows.platform

import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import java.lang.ref.Reference
import java.util.UUID

/** An unshown top-level HWND receives broadcast power messages, including while every Compose window is closed. */
internal class WindowsSessionWindow private constructor(private val onWake: () -> Unit) : AutoCloseable {
    private val lock = Any()
    @Volatile private var closed = false
    private var wakeLoop: (() -> Unit)? = null

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            wakeLoop?.invoke()
        }
    }

    private fun listen() {
        if (closed) return
        try {
            check(Native.POINTER_SIZE == 8) { "Windows x64 required" }
            val user = Native.load("user32", SessionUser32::class.java)
            val kernel = Native.load("kernel32", SessionKernel32::class.java)
            val instance = checkNotNull(kernel.GetModuleHandleW(null))
            val className = "Deadliner.Session.${UUID.randomUUID()}"
            val filter = DailyBriefSessionFilter()
            val displayBytes = toastGuid(CONSOLE_DISPLAY_STATE).use { it.getByteArray(0, 16) }
            val procedure = object : WindowProc {
                override fun invoke(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Long {
                    try {
                        if (message == WM_CLOSE) {
                            user.PostQuitMessage(0)
                            return 0
                        }
                        val display = if (message == DailyBriefSessionFilter.POWER_BROADCAST &&
                            wParam == DailyBriefSessionFilter.POWER_SETTING_CHANGE && lParam != 0L
                        ) displayState(Pointer(lParam), displayBytes) else null
                        if (!closed && filter.accepts(message, wParam, display)) {
                            onWake()
                            return if (message == DailyBriefSessionFilter.POWER_BROADCAST) 1L else 0L
                        }
                    } catch (error: Throwable) {
                        // Win32 must get its default result even if the notification or decoding failed.
                        // In particular, returning 0 from WM_QUERYENDSESSION would veto shutdown.
                        warn("window callback", error)
                    }
                    return user.DefWindowProcW(hwnd, message, wParam, lParam)
                }
            }

            // WNDCLASSEXW on Windows x64: cbSize, lpfnWndProc, hInstance, lpszClassName.
            Memory(80).use { windowClass ->
                Memory((className.length + 1L) * Native.WCHAR_SIZE).use { name ->
                    name.setWideString(0, className)
                    windowClass.clear()
                    windowClass.setInt(0, 80)
                    windowClass.setPointer(8, CallbackReference.getFunctionPointer(procedure))
                    windowClass.setPointer(24, instance)
                    windowClass.setPointer(64, name)
                    check(user.RegisterClassExW(windowClass).toInt() != 0) { "RegisterClassExW" }
                    try {
                        val hwnd = checkNotNull(user.CreateWindowExW(
                            WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE, WString(className), null, WS_POPUP,
                            0, 0, 0, 0, null, null, instance, null,
                        )) { "CreateWindowExW" }
                        try { pump(user, kernel, hwnd) } finally { user.DestroyWindow(hwnd) }
                    } finally {
                        user.UnregisterClassW(WString(className), instance)
                        Reference.reachabilityFence(procedure)
                    }
                }
            }
        } catch (error: LinkageError) {
            warn("system events unavailable", error)
        } catch (error: Exception) {
            warn("system events unavailable", error)
        }
    }

    private fun pump(user: SessionUser32, kernel: SessionKernel32, hwnd: Pointer) {
        val owner = kernel.GetCurrentThreadId()
        val registrations = mutableListOf<AutoCloseable>()
        try {
            synchronized(lock) {
                if (closed) return
                wakeLoop = {
                    if (user.PostMessageW(hwnd, WM_CLOSE, 0, 0) == 0) {
                        user.PostThreadMessageW(owner, WM_QUIT, 0, 0)
                    }
                }
            }
            fun register(name: String, action: () -> AutoCloseable?) {
                try {
                    val registration = action()
                    if (registration == null) warn(name) else registrations += registration
                } catch (error: LinkageError) { warn(name, error) }
                catch (error: Exception) { warn(name, error) }
            }
            register("session notification") {
                val wts = Native.load("wtsapi32", SessionWts::class.java)
                // NOTIFY_FOR_THIS_SESSION, including reconnects over Remote Desktop.
                if (wts.WTSRegisterSessionNotification(hwnd, 0) == 0) null
                else AutoCloseable { wts.WTSUnRegisterSessionNotification(hwnd) }
            }
            register("display notification") {
                toastGuid(CONSOLE_DISPLAY_STATE).use { guid ->
                    user.RegisterPowerSettingNotification(hwnd, guid, 0)?.let { handle ->
                        AutoCloseable { user.UnregisterPowerSettingNotification(handle) }
                    }
                }
            }
            register("resume notification") {
                user.RegisterSuspendResumeNotification(hwnd, 0)?.let { handle ->
                    AutoCloseable { user.UnregisterSuspendResumeNotification(handle) }
                }
            }
            // MSG, Windows x64. GetMessageW blocks only this daemon; -1 is an error, 0 is WM_QUIT.
            Memory(48).use { message ->
                while (!closed) {
                    val result = user.GetMessageW(message, null, 0, 0)
                    if (result <= 0) {
                        if (result < 0) warn("GetMessageW")
                        break
                    }
                    user.TranslateMessage(message)
                    user.DispatchMessageW(message)
                }
            }
        } finally {
            synchronized(lock) { wakeLoop = null }
            for (registration in registrations.asReversed()) runCatching { registration.close() }
        }
    }

    companion object {
        internal const val CONSOLE_DISPLAY_STATE = "6FE69556-704A-47A0-8F24-C28D936FDA47"
        private const val WS_EX_TOOLWINDOW = 0x80
        private const val WS_EX_NOACTIVATE = 0x08000000
        private const val WS_POPUP = Int.MIN_VALUE
        private const val WM_CLOSE = 0x0010
        private const val WM_QUIT = 0x0012

        fun start(onWake: () -> Unit): AutoCloseable = WindowsSessionWindow(onWake).also {
            Thread(it::listen, "deadliner-session-events").apply { isDaemon = true }.start()
        }

        /** POWERBROADCAST_SETTING: GUID, DWORD data length, DWORD monitor state (0 off, 1 on, 2 dim). */
        internal fun displayState(setting: Pointer, consoleGuid: ByteArray): Int? {
            if (!setting.getByteArray(0, 16).contentEquals(consoleGuid) || setting.getInt(16) != 4) return null
            return setting.getInt(20)
        }

        private fun warn(operation: String, error: Throwable? = null) {
            val cause = error?.let { " (${it.javaClass.simpleName})" }.orEmpty()
            System.err.println("[WARN][brief] $operation unavailable$cause")
        }
    }
}

internal fun interface WindowProc : StdCallLibrary.StdCallCallback {
    fun invoke(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Long
}

@Suppress("FunctionName")
private interface SessionUser32 : StdCallLibrary {
    fun RegisterClassExW(windowClass: Pointer): Short
    fun UnregisterClassW(name: WString, instance: Pointer): Int
    fun CreateWindowExW(exStyle: Int, name: WString, title: WString?, style: Int, x: Int, y: Int, width: Int, height: Int,
                        parent: Pointer?, menu: Pointer?, instance: Pointer, param: Pointer?): Pointer?
    fun DefWindowProcW(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Long
    fun GetMessageW(message: Pointer, hwnd: Pointer?, minimum: Int, maximum: Int): Int
    fun TranslateMessage(message: Pointer): Int
    fun DispatchMessageW(message: Pointer): Long
    fun PostMessageW(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Int
    fun PostThreadMessageW(thread: Int, message: Int, wParam: Long, lParam: Long): Int
    fun PostQuitMessage(code: Int)
    fun DestroyWindow(hwnd: Pointer): Int
    fun RegisterPowerSettingNotification(hwnd: Pointer, guid: Pointer, flags: Int): Pointer?
    fun UnregisterPowerSettingNotification(handle: Pointer): Int
    fun RegisterSuspendResumeNotification(hwnd: Pointer, flags: Int): Pointer?
    fun UnregisterSuspendResumeNotification(handle: Pointer): Int
}

@Suppress("FunctionName")
private interface SessionWts : StdCallLibrary {
    fun WTSRegisterSessionNotification(hwnd: Pointer, flags: Int): Int
    fun WTSUnRegisterSessionNotification(hwnd: Pointer): Int
}

@Suppress("FunctionName")
private interface SessionKernel32 : StdCallLibrary {
    fun GetModuleHandleW(module: WString?): Pointer?
    fun GetCurrentThreadId(): Int
}
