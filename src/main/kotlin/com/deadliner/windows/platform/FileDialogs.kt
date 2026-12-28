package com.deadliner.windows.platform

import com.deadliner.windows.core.AtomicFiles
import com.deadliner.windows.i18n.tr
import java.awt.Dialog
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Window
import java.io.File
import java.nio.file.Path
import java.util.Locale

/**
 * 系统的「打开 / 另存为」对话框（gaps §1.10；05 的复盘导出、分享窗口，07 的备份、01 的头像共用）。Mac 是 `NSSavePanel` / `NSOpenPanel`。
 *
 * 在 EDT 上调用，对话框关掉后才返回（对主窗口是模态的）；等待期间 EDT 继续处理事件（AWT 的对话框自己会转事件循环，
 * 别的实现要用 `SecondaryLoop` 做到同样的效果，不能直接堵住 EDT）。出错按取消处理，不抛异常。
 */
interface FileDialogs {
    /**
     * 选保存位置；取消为 null。没有写扩展名时补上 [defaultExtension]（不带点，如 `png`）；已有同名文件时由系统对话框询问是否覆盖。
     * [owner]：对话框属于哪个窗口（设置窗口里打开时传设置窗口，对它是模态的）；null 用主窗口。
     */
    fun save(defaultName: String, filter: FileFilter, defaultExtension: String, owner: Window? = null): Path?

    /** 选一个已有的文件；取消为 null。[owner] 同 [save]。 */
    fun open(filter: FileFilter, owner: Window? = null): Path?

    companion object {
        /** Windows 用资源管理器对话框（COM），其他系统（Mac 开发）用 AWT。[defaultOwner] 在每次打开时求值，取主窗口。 */
        fun platformDefault(defaultOwner: () -> Window?): FileDialogs =
            if (isWindows) WindowsFileDialogs(defaultOwner) else AwtFileDialogs(defaultOwner)
    }
}

/** 文件类型：[label] 是显示的名字（不带扩展名，系统自己会加），[patterns] 如 `["*.png"]`。 */
data class FileFilter(val label: String, val patterns: List<String>) {
    /** 文件名是否符合（不分大小写；只认 `*.扩展名` 和 `*.*`、`*`）。 */
    fun accepts(name: String): Boolean = patterns.any { pattern ->
        pattern == "*" || pattern == "*.*" || name.lowercase(Locale.ROOT).endsWith(pattern.removePrefix("*").lowercase(Locale.ROOT))
    }

    companion object {
        /** 「PNG 图片」：保存分享卡片、复盘海报。 */
        fun png() = FileFilter(tr("file.filter.png"), listOf("*.png"))

        /** 「JSON 文件」：导出、导入备份（07）。 */
        fun json() = FileFilter(tr("file.filter.json"), listOf("*.json"))

        /** 「图片」：选海报的背景图（Mac `UTType.image`；Windows 列 Skia 能解码的格式）。 */
        fun images() = FileFilter(tr("file.filter.images"), listOf("*.png", "*.jpg", "*.jpeg", "*.bmp", "*.gif", "*.webp"))
    }
}

/** AWT 的系统对话框：Mac 开发时是原生的 NSSavePanel / NSOpenPanel；Windows 上是旧式对话框，只在 COM 失败时用。 */
class AwtFileDialogs(private val defaultOwner: () -> Window?) : FileDialogs {
    override fun save(defaultName: String, filter: FileFilter, defaultExtension: String, owner: Window?): Path? =
        show(FileDialog.SAVE, owner) { it.file = defaultName }?.let { withExtension(it, defaultExtension) }

    override fun open(filter: FileFilter, owner: Window?): Path? = show(FileDialog.LOAD, owner) { dialog ->
        dialog.setFilenameFilter { _, name -> filter.accepts(name) }
        // Windows 的 AWT 不看 FilenameFilter，文件名里的通配符可以起到筛选的作用。
        if (isWindows) dialog.file = filter.patterns.joinToString(";")
    }

    private fun show(mode: Int, owner: Window?, configure: (FileDialog) -> Unit): Path? = try {
        val dialog = when (val window = owner ?: defaultOwner()) {
            is Dialog -> FileDialog(window, "", mode)
            else -> FileDialog(window as? Frame, "", mode)
        }
        try {
            configure(dialog)
            dialog.isVisible = true
            dialog.file?.let { File(dialog.directory, it).toPath() }
        } finally {
            dialog.dispose()
        }
    } catch (e: Exception) {
        System.err.println("[WARN][files] file dialog failed: ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    companion object {
        /** 文件名没有这个扩展名时补上（不分大小写）。 */
        internal fun withExtension(path: Path, extension: String): Path {
            val name = path.fileName.toString()
            return if (name.lowercase(Locale.ROOT).endsWith("." + extension.lowercase(Locale.ROOT))) path else path.resolveSibling("$name.$extension")
        }
    }
}

/** 整个写好再换上去（Mac `Data.write(to:options: .atomic)`），见 [AtomicFiles.write]。 */
fun writeFileAtomically(target: Path, bytes: ByteArray) = AtomicFiles.write(target, bytes)
