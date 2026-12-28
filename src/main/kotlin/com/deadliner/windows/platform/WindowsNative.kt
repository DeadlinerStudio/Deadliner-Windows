package com.deadliner.windows.platform

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary

/** 当前是否在 Windows 上运行。 */
val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

/**
 * 少量 Win32 调用（JNA）。只在 [isWindows] 时加载；任何失败都不影响主流程。
 */
object WindowsNative {
    private interface User32 : StdCallLibrary {
        fun AllowSetForegroundWindow(dwProcessId: Int): Boolean
        fun SystemParametersInfoW(uiAction: Int, uiParam: Int, pvParam: IntArray, fWinIni: Int): Boolean
        fun GetClipboardSequenceNumber(): Int
        fun FlashWindowEx(pfwi: FlashInfo): Boolean
        fun SetForegroundWindow(hWnd: Pointer): Boolean
    }

    /** advapi32 的注册表读取（只读；jna-platform 没有引入，手写声明）。 */
    private interface Advapi32 : StdCallLibrary {
        /** `LSTATUS RegGetValueW(HKEY, LPCWSTR, LPCWSTR, DWORD, LPDWORD, PVOID, LPDWORD)`；成功返回 0。 */
        fun RegGetValueW(hkey: Pointer, lpSubKey: WString, lpValue: WString, dwFlags: Int, pdwType: IntArray?, pvData: IntArray?, pcbData: IntArray?): Int
    }

    /**
     * Win32 `FLASHWINFO`（[FlashWindowEx] 的参数）。JNA 按字段顺序排内存，字段必须是公开的 `@JvmField`；
     * `internal` 在字节码里是 public，JNA 反射读得到。
     */
    @Structure.FieldOrder("cbSize", "hwnd", "dwFlags", "uCount", "dwTimeout")
    internal class FlashInfo : Structure() {
        @JvmField var cbSize: Int = 0
        @JvmField var hwnd: Pointer? = null
        @JvmField var dwFlags: Int = 0
        @JvmField var uCount: Int = 0
        @JvmField var dwTimeout: Int = 0
    }

    private interface Kernel32 : StdCallLibrary {
        fun GetLocaleInfoEx(lpLocaleName: WString?, LCType: Int, lpLCData: CharArray?, cchData: Int): Int
    }

    private val user32: User32? by lazy {
        if (!isWindows) null else runCatching { Native.load("user32", User32::class.java) }.getOrNull()
    }

    private val kernel32: Kernel32? by lazy {
        if (!isWindows) null else runCatching { Native.load("kernel32", Kernel32::class.java) }.getOrNull()
    }

    private val advapi32: Advapi32? by lazy {
        if (!isWindows) null else runCatching { Native.load("advapi32", Advapi32::class.java) }.getOrNull()
    }

    /**
     * 让任意进程可以把自己的窗口设为前台（`ASFW_ANY`）。由「再次启动」的那个进程在通知已有实例之前调用：
     * 它是用户刚从开始菜单 / 任务栏启动的，持有前台权限，交出去以后已有实例的 `toFront()` 才不会只闪任务栏按钮。
     */
    fun allowAnyProcessToTakeForeground(): Boolean = user32?.let { runCatching { it.AllowSetForegroundWindow(ASFW_ANY) }.getOrDefault(false) } ?: false

    /**
     * 系统「动画效果」是否打开（设置 → 辅助功能 → 视觉效果；`SPI_GETCLIENTAREAANIMATION`）。关闭时视为「减少动态效果」
     * （08 §8.7、editor-detail §1.2）。不在 Windows 上或读取失败时返回 true。
     */
    fun clientAreaAnimationEnabled(): Boolean {
        val lib = user32 ?: return true
        return runCatching {
            val value = IntArray(1)
            if (lib.SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, value, 0)) value[0] != 0 else true
        }.getOrDefault(true)
    }

    /**
     * 剪贴板的变更序号（`GetClipboardSequenceNumber`；剪贴板内容每变一次加 1，不读内容、不打开剪贴板），
     * 相当于 Mac `NSPasteboard.changeCount`。不在 Windows 上、调用失败或没有剪贴板访问权（返回 0）时为 null。
     */
    fun clipboardSequenceNumber(): Long? {
        val lib = user32 ?: return null
        val value = runCatching { lib.GetClipboardSequenceNumber() }.getOrNull() ?: return null
        return value.toUInt().toLong().takeIf { it != 0L }
    }

    /**
     * 用户是否用 24 小时制（设置 → 时间和语言 → 语言和区域 → 区域格式 →「短时间」；Mac 对应「24 小时制」开关）。
     * 读当前用户的 `LOCALE_SSHORTTIME`（如 `HH:mm`、`h:mm tt`），看不出时退回 `LOCALE_ITIME`（"1" 为 24 小时制）。
     * 每次调用都重读（一次调用约几微秒），用户改了设置后下一次格式化即生效。不在 Windows 上或读取失败时为 null。
     */
    fun userUses24HourClock(): Boolean? {
        val lib = kernel32 ?: return null
        return runCatching {
            localeInfo(lib, LOCALE_SSHORTTIME)?.let(::uses24HourClock)
                ?: when (localeInfo(lib, LOCALE_ITIME)?.trim()) {
                    "1" -> true
                    "0" -> false
                    else -> null
                }
        }.getOrNull()
    }

    /**
     * 「始终显示滚动条」是否打开（设置 → 辅助功能 → 视觉效果；注册表 `HKCU\Control Panel\Accessibility` 的 REG_DWORD
     * `DynamicScrollbars`，0 = 始终显示，1 或没有这个值 = 自动隐藏）。汇总 C13、gaps G4。
     * 每次调用都重读（几微秒）。不在 Windows 上或读取失败时为 null（按自动隐藏处理）。
     */
    fun dynamicScrollbarsDisabled(): Boolean? {
        val lib = advapi32 ?: return null
        return runCatching {
            val value = IntArray(1)
            val size = intArrayOf(4)
            val status = lib.RegGetValueW(Pointer(HKEY_CURRENT_USER), WString(ACCESSIBILITY_KEY), WString("DynamicScrollbars"), RRF_RT_REG_DWORD, null, value, size)
            interpretDynamicScrollbars(status, value[0])
        }.getOrNull()
    }

    /** 任务栏跟随系统主题，独立于程序或 Windows 应用的深浅设置。 */
    fun lightTaskbar(): Boolean? {
        val lib = advapi32 ?: return null
        val key = WString("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize")
        val value = IntArray(1)
        return runCatching {
            val status = lib.RegGetValueW(Pointer(HKEY_CURRENT_USER), key, WString("SystemUsesLightTheme"), RRF_RT_REG_DWORD, null, value, intArrayOf(4))
            if (status == ERROR_SUCCESS) value[0] != 0 else null
        }.getOrNull()
    }

    /** [dynamicScrollbarsDisabled] 的判断（可单测）：读到值时 0 为 true；没有这个值或键（`ERROR_FILE_NOT_FOUND`）为 false；其他错误为 null。 */
    internal fun interpretDynamicScrollbars(status: Int, value: Int): Boolean? = when (status) {
        ERROR_SUCCESS -> value == 0
        ERROR_FILE_NOT_FOUND -> false
        else -> null
    }

    /**
     * 让任务栏按钮闪烁，直到窗口来到前台（`FlashWindowEx`，`FLASHW_TRAY | FLASHW_TIMERNOFG`）：后台弹出的窗口被前台锁拒绝时
     * 提示用户（每日概览，daily-brief §10.5、B4）。窗口要已显示（有 HWND）。不在 Windows 上或失败时返回 false。
     */
    fun flashUntilForeground(window: java.awt.Window): Boolean = flash(window, FLASHW_TRAY or FLASHW_TIMERNOFG)

    /** 停止 [flashUntilForeground] 的闪烁（`FLASHW_STOP`）。 */
    fun stopFlashing(window: java.awt.Window): Boolean = flash(window, FLASHW_STOP)

    /**
     * 试着把窗口设为前台（`SetForegroundWindow`）。前台锁可能拒绝（返回 false，系统改为闪任务栏）；先调
     * [com.deadliner.windows.app.bringToFront]（AWT `toFront()`），拿不到焦点时再试这一次。不在 Windows 上或失败时返回 false。
     */
    fun setForeground(window: java.awt.Window): Boolean {
        val lib = user32 ?: return false
        return runCatching { lib.SetForegroundWindow(Native.getWindowPointer(window)) }.getOrDefault(false)
    }

    private fun flash(window: java.awt.Window, flags: Int): Boolean {
        val lib = user32 ?: return false
        return runCatching {
            val info = FlashInfo()
            info.hwnd = Native.getWindowPointer(window)
            info.dwFlags = flags
            info.uCount = 0
            info.dwTimeout = 0
            info.cbSize = info.size()
            lib.FlashWindowEx(info)
        }.getOrDefault(false)
    }

    /** Windows 时间格式串里的小时是 `H`（24 小时制）还是 `h`（12 小时制）；单引号里的文字不算。都没有时为 null。 */
    internal fun uses24HourClock(format: String): Boolean? {
        val unquoted = format.split('\'').filterIndexed { index, _ -> index % 2 == 0 }.joinToString("")
        return when {
            'H' in unquoted -> true
            'h' in unquoted -> false
            else -> null
        }
    }

    private fun localeInfo(lib: Kernel32, type: Int): String? {
        val buffer = CharArray(LOCALE_BUFFER)
        // LOCALE_NAME_USER_DEFAULT 是 NULL；返回值含结尾的 0，失败为 0。
        val length = lib.GetLocaleInfoEx(null, type, buffer, buffer.size)
        return if (length > 0) String(buffer, 0, length - 1) else null
    }

    private const val ASFW_ANY = -1

    /** `HKEY_CURRENT_USER` = `(HKEY)(ULONG_PTR)(LONG)0x80000001`：64 位上是符号扩展后的 0xFFFFFFFF80000001。 */
    private const val HKEY_CURRENT_USER = -0x7FFFFFFFL
    private const val ACCESSIBILITY_KEY = "Control Panel\\Accessibility"
    private const val RRF_RT_REG_DWORD = 0x10
    private const val ERROR_SUCCESS = 0
    private const val ERROR_FILE_NOT_FOUND = 2
    private const val FLASHW_STOP = 0
    private const val FLASHW_TRAY = 0x2
    private const val FLASHW_TIMERNOFG = 0xC
    private const val LOCALE_ITIME = 0x23
    private const val LOCALE_SSHORTTIME = 0x79
    private const val LOCALE_BUFFER = 85
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
}
