package com.deadliner.windows

import com.deadliner.windows.platform.FileDialogs
import com.deadliner.windows.platform.FileFilter
import java.awt.Window
import java.nio.file.Path

/** 文件对话框的替身：返回事先给的路径（null 当作取消），并记下每次的参数（[owners] 按调用顺序，保存和打开都算）。 */
class FakeFileDialogs(var savePath: Path? = null, var openPath: Path? = null) : FileDialogs {
    data class Save(val defaultName: String, val filter: FileFilter, val defaultExtension: String)

    val saves = mutableListOf<Save>()
    val opens = mutableListOf<FileFilter>()
    val owners = mutableListOf<Window?>()

    override fun save(defaultName: String, filter: FileFilter, defaultExtension: String, owner: Window?): Path? {
        owners += owner
        saves += Save(defaultName, filter, defaultExtension)
        return savePath
    }

    override fun open(filter: FileFilter, owner: Window?): Path? {
        owners += owner
        opens += filter
        return openPath
    }
}
