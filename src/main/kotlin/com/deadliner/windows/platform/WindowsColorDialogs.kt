package com.deadliner.windows.platform

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

/** Win32 CHOOSECOLORW。DWORD / COLORREF 是 32 位，句柄、回调、LPARAM 是指针宽度。 */
@Structure.FieldOrder("structSize", "owner", "instance", "rgb", "customColors", "flags", "customData", "hook", "templateName")
internal class ChooseColorParameters : Structure() {
    @JvmField var structSize: Int = 0
    @JvmField var owner: Pointer? = null
    @JvmField var instance: Pointer? = null
    @JvmField var rgb: Int = 0
    @JvmField var customColors: Pointer? = null
    @JvmField var flags: Int = 0
    @JvmField var customData: Pointer? = null
    @JvmField var hook: Pointer? = null
    @JvmField var templateName: Pointer? = null
}

/** Win32 COLORREF 是 0x00BBGGRR；选色结果始终不透明。 */
internal fun colorFromRef(rgb: Int) = Color(rgb and 0xff, (rgb ushr 8) and 0xff, (rgb ushr 16) and 0xff)

internal fun colorToRef(color: Color): Int {
    val argb = color.toArgb()
    return ((argb ushr 16) and 0xff) or (argb and 0xff00) or ((argb and 0xff) shl 16)
}

class WindowsColorDialogs(private val defaultOwner: () -> Window?) : ColorDialogs {
    private interface Comdlg32 : StdCallLibrary {
        fun ChooseColorW(parameters: ChooseColorParameters): Boolean
        fun CommDlgExtendedError(): Int
    }

    private val api by lazy { Native.load("comdlg32", Comdlg32::class.java) }
    private val palette = IntArray(16) { 0x00ffffff }
    private val fallback = SwingColorDialogs(defaultOwner)

    override fun pick(initial: Color, owner: Window?): Color? =
        showWindowsDialog(owner ?: defaultOwner(), "colors", { hwnd -> choose(hwnd, initial) }) {
            fallback.pick(initial, owner)
        }

    private fun choose(hwnd: Pointer?, initial: Color): Color? = Memory(palette.size * 4L).use { buffer ->
        synchronized(palette) { buffer.write(0, palette, 0, palette.size) }
        val parameters = ChooseColorParameters().apply {
            structSize = size()
            owner = hwnd
            rgb = colorToRef(initial)
            flags = 0x3 // CC_RGBINIT | CC_FULLOPEN
            customColors = buffer
        }
        val chosen = api.ChooseColorW(parameters)
        if (!chosen) {
            val error = api.CommDlgExtendedError()
            check(error == 0) { "ChooseColorW failed (" + error + ")" }
        }
        synchronized(palette) { buffer.read(0, palette, 0, palette.size) }
        if (chosen) colorFromRef(parameters.rgb) else null
    }
}

