package com.deadliner.windows.platform

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.deadliner.windows.i18n.tr
import java.awt.Window
import javax.swing.JColorChooser

/**
 * 系统的选色对话框，没有透明度（Mac `ColorPicker(supportsOpacity: false)`；设置「状态颜色」，gaps N13）。
 * 在 EDT 上调用，关掉后才返回；等待期间 EDT 继续处理事件（同 [FileDialogs]）。出错按取消处理，不抛异常。
 */
interface ColorDialogs {
    /** 以 [initial] 为当前色打开；取消为 null。返回的颜色不透明。[owner]：属于哪个窗口，null 用主窗口。 */
    fun pick(initial: Color, owner: Window? = null): Color?

    companion object {
        /** Windows 用 comdlg32 `ChooseColorW`，其他系统（Mac 开发）用 Swing 的选色窗口。[defaultOwner] 在每次打开时求值。 */
        fun platformDefault(defaultOwner: () -> Window?): ColorDialogs =
            if (isWindows) WindowsColorDialogs(defaultOwner) else SwingColorDialogs(defaultOwner)
    }
}

/** Swing 的选色窗口：Mac 开发用；Windows 上只在原生对话框失败时用。 */
class SwingColorDialogs(private val defaultOwner: () -> Window?) : ColorDialogs {
    override fun pick(initial: Color, owner: Window?): Color? = try {
        JColorChooser.showDialog(owner ?: defaultOwner(), tr("状态颜色"), java.awt.Color(initial.toArgb()), false)
            ?.let { Color(it.red, it.green, it.blue) }
    } catch (e: Exception) {
        System.err.println("[WARN][colors] color dialog failed: ${e.javaClass.simpleName}")
        null
    }
}
