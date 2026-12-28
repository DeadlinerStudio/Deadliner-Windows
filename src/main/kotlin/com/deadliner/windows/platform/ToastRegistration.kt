package com.deadliner.windows.platform

import com.deadliner.windows.core.AppIdentity
import com.deadliner.windows.core.AppPaths
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Toast 的身份登记（AUMID `com.deadliner.windows`，汇总 A2、A3）。全面检查 01-frame/2、windows-native-packaging/1、/2：
 * - 便携 ZIP、默认数据目录：和 `register-shortcut.ps1` 一样，在当前用户的「开始」菜单建带 AUMID 与 ToastActivatorCLSID 的
 *   `Deadliner for Windows.lnk`，进程设显式 AUMID（否则 javaw 与其他 Java 程序归为一组）。
 * - MSI（jpackage 启动器）：安装包已经建了 `开始菜单\Deadliner\Deadliner for Windows.lnk`，Compose 不能给它加 AUMID。应用不再另建一个，
 *   只在 HKCU\Software\Classes\AppUserModelId 登记显示名、图标和激活器（无快捷方式的未打包应用的登记方式），进程不设显式 AUMID，
 *   窗口与安装包的快捷方式、固定到任务栏的按钮归为一组。以前版本在「开始」菜单根目录另建的同名快捷方式会删掉。卸载时安装包删掉它自己的快捷方式。
 * - 指定数据目录（DEADLINER_DATA_DIR、`--deadliner-data-dir`）：只登记注册表，不建快捷方式，以前版本留下的会删掉。
 *   数据目录或启动程序已被删除的这类登记在任何一份应用下次启动时清掉（所在卷不存在时保留，可能只是没接上）。
 * - [unregisterAll]（`--unregister`、`register-shortcut.ps1 -Remove`）删掉本应用为当前用户登记的全部内容和尚未弹出的计划 Toast。
 */
internal object ToastRegistration {
    internal data class Launch(
        val profile: WindowsProfile,
        val executable: Path,
        val args: String,
        val workingDir: Path,
        val icon: Path,
        /** Started from the jpackage launcher (MSI install) rather than the portable runtime's javaw.exe. */
        val packaged: Boolean = false,
        /** An .ico file for the registry's IconUri, when there is one. */
        val iconFile: Path? = null,
    ) {
        val command: String get() = ("\"$executable\" " + args).trimEnd()
        val shortcutName: String get() = "${profile.displayName}.lnk"

        /** Only the portable runtime with the default data folder owns a Start-menu shortcut. */
        val createsShortcut: Boolean get() = !packaged && profile.isDefault

        /** javaw.exe needs an explicit identity; the MSI's exe keeps its own unless a separate data folder is used. */
        val setsProcessId: Boolean get() = !packaged || !profile.isDefault
    }

    /** Do not register a development Gradle worker or a path belonging to an unrelated Java runtime. */
    fun launchCommand(
        profile: WindowsProfile = WindowsProfile.current,
        packaged: Path? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let(Path::of),
        javaHome: Path = Path.of(System.getProperty("java.home")).toAbsolutePath().normalize(),
    ): Launch? {
        if (packaged != null && Files.isRegularFile(packaged)) {
            val ico = packaged.resolveSibling(packaged.fileName.toString().substringBeforeLast('.') + ".ico")
            return Launch(profile, packaged, profile.launchArgument.orEmpty(), packaged.parent, packaged,
                packaged = true, iconFile = ico.takeIf(Files::isRegularFile))
        }
        val root = javaHome.parent ?: return null
        val java = javaHome.resolve("bin/javaw.exe")
        if (!Files.isRegularFile(java) || !Files.isRegularFile(root.resolve("launch.args")) ||
            !Files.isRegularFile(root.resolve("Deadliner.cmd")) || !Files.isDirectory(root.resolve("app"))) return null
        val args = listOfNotNull("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8",
            "-Dcompose.application.configure.swing.globals=true", "\"-Dskiko.library.path=${root.resolve("app/native")}\"",
            "-cp", "\"${root.resolve("app")}${File.separator}*\"", "com.deadliner.windows.MainKt", profile.launchArgument).joinToString(" ")
        val ico = root.resolve("deadliner.ico")
        return Launch(profile, java, args, root, ico, iconFile = ico.takeIf(Files::isRegularFile))
    }

    fun ensure(launch: Launch, host: RegistrationHost = NativeRegistrationHost) {
        val id = launch.profile.appId
        if (launch.setsProcessId) host.setProcessAppId(id)
        val appKey = "$CLASSES\\AppUserModelId\\$id"
        host.writeString(appKey, "DisplayName", launch.profile.displayName)
        launch.iconFile?.let { host.writeString(appKey, "IconUri", it.toString()) }
        host.writeString(appKey, "CustomActivator", "{${launch.profile.clsid}}")
        host.writeString("$CLASSES\\CLSID\\{${launch.profile.clsid}}\\LocalServer32", null, launch.command)
        val programs = host.programsDirectory()
        // Otherwise remove the one earlier builds created: beside the MSI's own entry, or for a throwaway data folder.
        if (launch.createsShortcut) host.writeShortcut(launch, programs.resolve(launch.shortcutName))
        else runCatching { Files.deleteIfExists(programs.resolve(launch.shortcutName)) }
        // Housekeeping must never cost the current registration.
        runCatching { removeStale(host, except = id) }.onFailure { System.err.println("[WARN][notifications] stale registrations kept: ${it.javaClass.simpleName}") }
    }

    /**
     * Removes isolated-directory registrations whose data folder or launcher no longer exists, together with their reminders
     * still queued in Windows (as [unregisterAll] does): nothing would activate them any more. Returns the removed AUMIDs.
     */
    fun removeStale(host: RegistrationHost = NativeRegistrationHost, except: String? = null): List<String> =
        host.subkeys("$CLASSES\\AppUserModelId").filter { it.startsWith(PREVIEW_PREFIX, ignoreCase = true) && !it.equals(except, true) }
            .filter { id ->
                runCatching {
                    val command = activator(host, id)?.let { host.readString("$CLASSES\\CLSID\\$it\\LocalServer32", null) }
                    command != null && (gone(executableOf(command)) || gone(dataDirectoryOf(command)))
                }.getOrDefault(false)
            }
            .filter { id ->
                runCatching { host.removeScheduledToasts(id) }.onFailure { System.err.println("[WARN][notifications] scheduled toasts kept: ${it.javaClass.simpleName}") }
                runCatching { remove(host, id) }.isSuccess
            }

    /** Everything this app registered for the current user (default and isolated identities); returns the removed AUMIDs. */
    fun unregisterAll(host: RegistrationHost = NativeRegistrationHost): List<String> {
        val ids = host.subkeys("$CLASSES\\AppUserModelId").filter {
            it.equals(AppIdentity.APP_USER_MODEL_ID, true) || it.startsWith(PREVIEW_PREFIX, ignoreCase = true)
        }
        ids.forEach { id ->
            runCatching { host.removeScheduledToasts(id) }.onFailure { System.err.println("[WARN][notifications] scheduled toasts kept: ${it.javaClass.simpleName}") }
            remove(host, id)
        }
        host.deleteTree("$CLASSES\\CLSID\\{${WindowsToastActivation.CLSID}}")
        Files.deleteIfExists(host.programsDirectory().resolve("${AppIdentity.DISPLAY_NAME}.lnk"))
        return ids
    }

    private fun remove(host: RegistrationHost, id: String) {
        activator(host, id)?.let { host.deleteTree("$CLASSES\\CLSID\\$it") }
        host.deleteTree("$CLASSES\\AppUserModelId\\$id")
        val suffix = id.substring(PREVIEW_PREFIX.length.coerceAtMost(id.length))
        if (id.startsWith(PREVIEW_PREFIX, ignoreCase = true) && suffix.matches(Regex("[0-9a-f]{32}")))
            Files.deleteIfExists(host.programsDirectory().resolve("${AppIdentity.DISPLAY_NAME} ($suffix).lnk"))
    }

    private val braced = Regex("""\{[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}}""")
    private fun activator(host: RegistrationHost, id: String) =
        host.readString("$CLASSES\\AppUserModelId\\$id", "CustomActivator")?.takeIf(braced::matches)

    private fun executableOf(command: String): Path? =
        Regex("^\"([^\"]+)\"").find(command)?.groupValues?.get(1)?.let { runCatching { Path.of(it) }.getOrNull() }

    private fun dataDirectoryOf(command: String): Path? =
        Regex("--deadliner-data-dir=[A-Za-z0-9_-]+").find(command)?.value
            ?.let { runCatching { AppPaths.resolveOverride(arrayOf(it), emptyMap()) }.getOrNull() }

    /** Missing although its volume is present (a missing drive or share may only be disconnected). */
    private fun gone(path: Path?): Boolean {
        val root = path?.root ?: return false
        return Files.isDirectory(root) && Files.notExists(path)
    }

    const val CLASSES = "Software\\Classes"
    const val PREVIEW_PREFIX = "${AppIdentity.APP_USER_MODEL_ID}.preview."
}

/** The per-user registry, Start-menu folder and process identity that [ToastRegistration] writes to (HKCU only). */
internal interface RegistrationHost {
    fun setProcessAppId(id: String)
    fun writeString(key: String, name: String?, value: String)
    fun readString(key: String, name: String?): String?
    fun subkeys(key: String): List<String>
    /** Deletes the key with all values and subkeys; a missing key is not an error. */
    fun deleteTree(key: String)
    fun programsDirectory(): Path
    fun writeShortcut(launch: ToastRegistration.Launch, destination: Path)
    fun removeScheduledToasts(appId: String)
}

internal object NativeRegistrationHost : RegistrationHost {
    private interface Registry : StdCallLibrary {
        fun RegCreateKeyExW(root: Pointer, subkey: WString, reserved: Int, type: Pointer?, options: Int, access: Int,
                           security: Pointer?, key: PointerByReference, disposition: Pointer?): Int
        fun RegSetValueExW(key: Pointer, name: WString?, reserved: Int, type: Int, data: WString, bytes: Int): Int
        fun RegOpenKeyExW(root: Pointer, subkey: WString, options: Int, access: Int, key: PointerByReference): Int
        fun RegEnumKeyExW(key: Pointer, index: Int, name: CharArray, length: IntByReference, reserved: Pointer?,
                          type: Pointer?, typeLength: Pointer?, written: Pointer?): Int
        fun RegGetValueW(root: Pointer, subkey: WString, value: WString?, flags: Int, type: Pointer?, data: CharArray?, bytes: IntByReference): Int
        fun RegDeleteTreeW(root: Pointer, subkey: WString): Int
        fun RegDeleteKeyW(root: Pointer, subkey: WString): Int
        fun RegCloseKey(key: Pointer): Int
    }
    private interface Shell : StdCallLibrary {
        fun SetCurrentProcessExplicitAppUserModelID(id: WString): Int
        fun SHGetKnownFolderPath(folder: Pointer, flags: Int, token: Pointer?, path: PointerByReference): Int
    }
    private interface Ole32 : StdCallLibrary { fun CoTaskMemFree(address: Pointer) }
    private val registry by lazy { Native.load("advapi32", Registry::class.java) }
    private val shell by lazy { Native.load("shell32", Shell::class.java) }
    private val ole by lazy { Native.load("ole32", Ole32::class.java) }

    /** `HKEY_CURRENT_USER`, sign-extended on x64. */
    private val HKCU = Pointer(0x80000001.toInt().toLong())
    private const val ERROR_FILE_NOT_FOUND = 2
    private const val ERROR_MORE_DATA = 234
    private const val ERROR_NO_MORE_ITEMS = 259
    private const val KEY_READ = 0x20019
    private const val KEY_WRITE = 0x20006
    private const val RRF_RT_REG_SZ = 0x2

    override fun setProcessAppId(id: String) = checked("process identity", shell.SetCurrentProcessExplicitAppUserModelID(WString(id)))

    override fun writeString(key: String, name: String?, value: String) {
        val handle = PointerByReference()
        val create = registry.RegCreateKeyExW(HKCU, WString(key), 0, null, 0, KEY_WRITE, null, handle, null)
        if (create != 0) throw ToastNativeException("open registration key", create)
        try {
            val status = registry.RegSetValueExW(handle.value, name?.let(::WString), 0, 1, WString(value), (value.length + 1) * 2)
            if (status != 0) throw ToastNativeException("write registration", status)
        } finally { registry.RegCloseKey(handle.value) }
    }

    override fun readString(key: String, name: String?): String? {
        val bytes = IntByReference(0)
        var status = registry.RegGetValueW(HKCU, WString(key), name?.let(::WString), RRF_RT_REG_SZ, null, null, bytes)
        repeat(3) {
            if (status == ERROR_FILE_NOT_FOUND) return null
            if (status != 0 && status != ERROR_MORE_DATA) throw ToastNativeException("read registration", status)
            val buffer = CharArray(bytes.value / 2 + 1)
            bytes.value = buffer.size * 2
            status = registry.RegGetValueW(HKCU, WString(key), name?.let(::WString), RRF_RT_REG_SZ, null, buffer, bytes)
            if (status == 0) return String(buffer, 0, maxOf(0, bytes.value / 2 - 1))
        }
        throw ToastNativeException("read registration", status)
    }

    override fun subkeys(key: String): List<String> {
        val handle = PointerByReference()
        val open = registry.RegOpenKeyExW(HKCU, WString(key), 0, KEY_READ, handle)
        if (open == ERROR_FILE_NOT_FOUND) return emptyList()
        if (open != 0) throw ToastNativeException("open registration key", open)
        try {
            return buildList {
                var index = 0
                while (true) {
                    val name = CharArray(256)
                    val length = IntByReference(name.size)
                    val status = registry.RegEnumKeyExW(handle.value, index++, name, length, null, null, null, null)
                    if (status == ERROR_NO_MORE_ITEMS) break
                    if (status != 0) throw ToastNativeException("list registration keys", status)
                    add(String(name, 0, length.value))
                }
            }
        } finally { registry.RegCloseKey(handle.value) }
    }

    override fun deleteTree(key: String) {
        val status = registry.RegDeleteTreeW(HKCU, WString(key))
        if (status != 0 && status != ERROR_FILE_NOT_FOUND) throw ToastNativeException("delete registration", status)
        val removed = registry.RegDeleteKeyW(HKCU, WString(key))
        if (removed != 0 && removed != ERROR_FILE_NOT_FOUND) throw ToastNativeException("delete registration key", removed)
    }

    override fun programsDirectory(): Path = toastGuid("A77F5D77-2E2B-44C3-A6A2-ABA601054A51").use {
        val out = PointerByReference()
        checked("Start menu directory", shell.SHGetKnownFolderPath(it, 0, null, out))
        try { Path.of(out.value.getWideString(0)) } finally { ole.CoTaskMemFree(out.value) }
    }

    override fun removeScheduledToasts(appId: String) = WindowsToastCenter.removeAllScheduled(appId)

    override fun writeShortcut(launch: ToastRegistration.Launch, destination: Path) {
        val dir = destination.parent
        Files.createDirectories(dir)
        val temporary = Files.createTempFile(dir, "Deadliner-", ".lnk")
        try {
            ToastComScope().use { scope ->
                val link = toastGuid("00021401-0000-0000-C000-000000000046").use { clsid ->
                    toastGuid("000214F9-0000-0000-C000-000000000046").use { iid ->
                        scope.reference("shell link") { ToastOle.api.CoCreateInstance(clsid, null, 1, iid, it) }
                    }
                }
                checked("link target", link.slot(20, WString(launch.executable.toString())))
                checked("link arguments", link.slot(11, WString(launch.args)))
                checked("link directory", link.slot(9, WString(launch.workingDir.toString())))
                checked("link description", link.slot(7, WString(launch.profile.displayName)))
                if (Files.isRegularFile(launch.icon)) checked("link icon", link.slot(17, WString(launch.icon.toString()), 0))
                val store = scope.query(link, "886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99")
                val id = launch.profile.appId
                Memory((id.length + 1L) * 2).use { value ->
                    value.setWideString(0, id)
                    property(store, 5, 31, value) // PKEY_AppUserModel_ID, VT_LPWSTR
                }
                toastGuid(launch.profile.clsid).use { property(store, 26, 72, it) }
                checked("commit link properties", store.slot(7))
                val persist = scope.query(link, "0000010B-0000-0000-C000-000000000046")
                checked("save shortcut", persist.slot(6, WString(temporary.toString()), 1))
            }
            if (!Files.exists(destination) || Files.mismatch(temporary, destination) != -1L) {
                try { Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
                catch (_: AtomicMoveNotSupportedException) { Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING) }
            }
        } finally { Files.deleteIfExists(temporary) }
    }

    private fun property(store: Pointer, id: Int, type: Int, data: Pointer) {
        Memory(20).use { key ->
            toastGuid("9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3").use { guid -> key.write(0, guid.getByteArray(0, 16), 0, 16) }
            key.setInt(16, id)
            Memory(24).use { value ->
                value.clear()
                value.setShort(0, type.toShort())
                value.setPointer(8, data)
                checked("set shortcut property", store.slot(6, key, value))
            }
        }
    }
}
