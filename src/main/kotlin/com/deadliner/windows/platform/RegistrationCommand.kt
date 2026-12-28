package com.deadliner.windows.platform

/**
 * `Deadliner for Windows.exe --unregister`（MSI）或 `Deadliner.cmd --unregister`（便携包）：删掉本应用为当前 Windows 用户登记的
 * 开始菜单快捷方式、通知身份（AUMID）、COM 激活器和尚未弹出的计划 Toast，然后退出，不打开窗口、不碰数据和凭据
 * （全面检查 windows-native-packaging/1、/2）。与便携包的 `register-shortcut.ps1 -Remove` 相同，只是不清通知中心里已显示的通知。卸载 MSI 前运行；
 * Compose 的 MSI 打包不能加卸载时的自定义动作。下次启动应用会重新登记。
 *
 * `main()` 在 [SystemTrust.install] 之后、`AppPaths.startupRoot` 之前调用 [handle]，返回 true 时直接 return。
 */
object RegistrationCommand {
    const val ARGUMENT = "--unregister"

    fun handle(args: Array<String>): Boolean = handle(args, isWindows) { ToastRegistration.unregisterAll() }

    internal fun handle(args: Array<String>, onWindows: Boolean, unregister: () -> List<String>): Boolean {
        if (args.none { it.equals(ARGUMENT, ignoreCase = true) }) return false
        if (onWindows) {
            runCatching(unregister)
                .onSuccess { ids -> System.err.println("[INFO][notifications] unregistered ${ids.size} identities") }
                .onFailure { System.err.println("[WARN][notifications] unregister failed: ${it.javaClass.simpleName}") }
        }
        return true
    }
}
