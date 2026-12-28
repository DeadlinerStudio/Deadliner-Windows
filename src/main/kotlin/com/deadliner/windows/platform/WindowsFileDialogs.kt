package com.deadliner.windows.platform

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.Window
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.FutureTask

/** Uses the Explorer common item dialog on its own COM STA. While modal, AWT continues dispatching repaint and input events. */
class WindowsFileDialogs(private val defaultOwner: () -> Window?) : FileDialogs {
    private val fallback = AwtFileDialogs(defaultOwner)

    override fun save(defaultName: String, filter: FileFilter, defaultExtension: String, owner: Window?): Path? =
        show(owner, { hwnd -> CommonDialog.choose(hwnd, filter, defaultName, defaultExtension) }) {
            fallback.save(defaultName, filter, defaultExtension, owner)
        }

    override fun open(filter: FileFilter, owner: Window?): Path? =
        show(owner, { hwnd -> CommonDialog.choose(hwnd, filter, null, null) }) { fallback.open(filter, owner) }

    private fun show(owner: Window?, choose: (Pointer?) -> Path?, useFallback: () -> Path?): Path? {
        return showWindowsDialog(owner ?: defaultOwner(), "files", choose, useFallback)
    }
}

/** 原生模态窗口单独占一条线程；AWT 窗口通过 SecondaryLoop 保持可重绘。原生取消返回 null，只有失败才打开替代对话框。 */
internal fun <T> showWindowsDialog(owner: Window?, tag: String, choose: (Pointer?) -> T?, fallback: () -> T?): T? {
    try {
        val handle = owner?.takeIf { it.isDisplayable }?.let(Native::getComponentPointer)
        val operation = FutureTask { choose(handle) }
        val loop = if (EventQueue.isDispatchThread()) Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop() else null
        Thread({
            try { operation.run() } finally { if (loop != null) EventQueue.invokeLater { loop.exit() } }
        }, "Deadliner-NativeDialog-" + tag).apply { isDaemon = true }.start()
        loop?.enter()
        return operation.get()
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        return null
    } catch (e: Exception) {
        System.err.println("[WARN][" + tag + "] native dialog unavailable: " + (e.cause ?: e).javaClass.simpleName)
    } catch (e: LinkageError) {
        System.err.println("[WARN][" + tag + "] native dialog unavailable: " + e.javaClass.simpleName)
    }
    return fallback()
}

private object CommonDialog {
    private interface Ole32 : StdCallLibrary {
        fun CoInitializeEx(reserved: Pointer?, coinit: Int): Int
        fun CoUninitialize()
        fun CoCreateInstance(clsid: Pointer, outer: Pointer?, clsctx: Int, iid: Pointer, result: PointerByReference): Int
        fun CoTaskMemFree(pointer: Pointer)
    }

    private interface Shell32 : StdCallLibrary {
        fun SHGetKnownFolderItem(folderId: Pointer, flags: Int, token: Pointer?, iid: Pointer, result: PointerByReference): Int
    }

    private val ole by lazy { Native.load("ole32", Ole32::class.java) }
    private val shell by lazy { Native.load("shell32", Shell32::class.java) }

    private val openClass = guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")
    private val openInterface = guid("D57C7288-D4AD-4768-BE02-9D969532D960")
    private val saveClass = guid("C0B4E2F3-BA21-4773-8DBA-335EC946EB8B")
    private val saveInterface = guid("84BCCD23-5FDE-4CDB-AEA4-AF64B83D78AB")
    private val pictures = guid("33E28130-4E1E-4676-835A-98395C3BC3BB")
    private val shellItem = guid("43826D1E-E718-42EE-BC55-A1E261C37BFE")

    private const val CANCELLED = -2147023673 // HRESULT_FROM_WIN32(ERROR_CANCELLED)
    private const val FILESYSTEM_PATH = 0x80058000.toInt()
    private const val FORCE_FILESYSTEM = 0x40
    private const val PATH_MUST_EXIST = 0x800
    private const val FILE_MUST_EXIST = 0x1000
    private const val OVERWRITE_PROMPT = 0x2
    private const val STRICT_FILE_TYPES = 0x4

    // Inherited method order in shobjidl.h, IModalWindow / IFileDialog / IShellItem.
    private const val RELEASE = 2
    private const val SHOW = 3
    private const val SET_FILE_TYPES = 4
    private const val SET_OPTIONS = 9
    private const val GET_OPTIONS = 10
    private const val SET_DEFAULT_FOLDER = 11
    private const val SET_FILE_NAME = 15
    private const val GET_RESULT = 20
    private const val SET_DEFAULT_EXTENSION = 22
    private const val GET_DISPLAY_NAME = 5

    fun choose(hwnd: Pointer?, filter: FileFilter, name: String?, extension: String?): Path? {
        val save = name != null
        checkResult(ole.CoInitializeEx(null, 2)) // COINIT_APARTMENTTHREADED
        try {
            val result = PointerByReference()
            checkResult(ole.CoCreateInstance(if (save) saveClass else openClass, null, 1, if (save) saveInterface else openInterface, result))
            val dialog = result.value
            try {
                val options = IntByReference()
                checkResult(dialog.call(GET_OPTIONS, options))
                val flags = if (save) OVERWRITE_PROMPT or STRICT_FILE_TYPES else FILE_MUST_EXIST
                checkResult(dialog.call(SET_OPTIONS, options.value or FORCE_FILESYSTEM or PATH_MUST_EXIST or flags))
                return withFileTypes(dialog, filter) {
                    if (save) {
                        checkResult(dialog.call(SET_FILE_NAME, WString(name!!)))
                        checkResult(dialog.call(SET_DEFAULT_EXTENSION, WString(requireNotNull(extension))))
                    }
                    if (filter.patterns.any { it == "*.png" }) defaultPictures(dialog)
                    val response = dialog.call(SHOW, hwnd)
                    if (response == CANCELLED) null else {
                        checkResult(response)
                        resultPath(dialog)
                    }
                }
            } finally { dialog.call(RELEASE) }
        } finally { ole.CoUninitialize() }
    }

    private fun defaultPictures(dialog: Pointer) {
        val folder = PointerByReference()
        if (shell.SHGetKnownFolderItem(pictures, 0, null, shellItem, folder) >= 0) {
            try { dialog.call(SET_DEFAULT_FOLDER, folder.value) } finally { folder.value.call(RELEASE) }
        }
    }

    private fun resultPath(dialog: Pointer): Path {
        val result = PointerByReference()
        checkResult(dialog.call(GET_RESULT, result))
        try {
            val displayName = PointerByReference()
            checkResult(result.value.call(GET_DISPLAY_NAME, FILESYSTEM_PATH, displayName))
            try { return Path.of(displayName.value.getWideString(0)) } finally { ole.CoTaskMemFree(displayName.value) }
        } finally { result.value.call(RELEASE) }
    }

    /** COMDLG_FILTERSPEC is two pointers. Keep both UTF-16 strings alive through Show. */
    private inline fun <T> withFileTypes(dialog: Pointer, filter: FileFilter, body: () -> T): T =
        wide(filter.label).use { label ->
            wide(filter.patterns.joinToString(";")).use { mask ->
                Memory(Native.POINTER_SIZE * 2L).use { spec ->
                    spec.setPointer(0, label)
                    spec.setPointer(Native.POINTER_SIZE.toLong(), mask)
                    checkResult(dialog.call(SET_FILE_TYPES, 1, spec))
                    body()
                }
            }
        }

    private fun wide(value: String) = Memory((value.length + 1L) * Native.WCHAR_SIZE).also { it.setWideString(0, value) }

    private fun Pointer.call(index: Int, vararg args: Any?): Int {
        val proc = getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE)
        return Function.getFunction(proc, Function.ALT_CONVENTION).invokeInt(arrayOf(this, *args))
    }

    private fun checkResult(hresult: Int) {
        check(hresult >= 0) { "Common item dialog HRESULT 0x" + hresult.toUInt().toString(16) }
    }

    /** Win32 GUID uses little endian for Data1..3 and byte order as written for Data4. */
    private fun guid(value: String): Memory {
        val id = UUID.fromString(value)
        val b = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt((id.mostSignificantBits ushr 32).toInt())
        b.putShort((id.mostSignificantBits ushr 16).toShort())
        b.putShort(id.mostSignificantBits.toShort())
        b.order(ByteOrder.BIG_ENDIAN).putLong(id.leastSignificantBits)
        return Memory(16).also { it.write(0, b.array(), 0, 16) }
    }
}
