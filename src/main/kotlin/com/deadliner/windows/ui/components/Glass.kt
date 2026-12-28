package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens

/**
 * 玻璃（08 §9.7）：Windows 10/11 统一用 macOS 26 以前的回退样式，对照 `*-legacy.png`。
 * 系统毛玻璃（`.regularMaterial`）在参考图里是不透明的 #F1F1F1 / #232323（离屏渲染，背后一点不透出来），照它画（[Tokens.Glass]）；
 * 有着色时再叠 tint × 0.85；0.5 白色 12% 描边；阴影黑 12%、半径 6、y 3。只用于浮在内容上的元素。
 */
@Composable
fun Modifier.deadlinerGlass(shape: Shape, tint: Color? = null): Modifier {
    val t = LocalPalette.current
    val g = Tokens.Glass
    var m = softShadow(shape, Tokens.Shadow.glassFallback)
        .background(if (t.isDark) g.materialDark else g.materialLight, shape)
    if (tint != null) m = m.background(tint.copy(alpha = tint.alpha * g.tintFillAlpha), shape)
    return m.border(g.borderWidth.dp, g.borderColor.copy(alpha = g.borderAlpha), shape)
}
