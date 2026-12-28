package com.deadliner.windows.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaPaint
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.Tokens
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter

/**
 * SwiftUI `.shadow(color:radius:x:y:)` 的近似：按形状画一层高斯模糊的阴影（sigma = radius / 2）。
 * Compose 的 `shadow(elevation)` 外观不同（08 §9.6），这里自己画。
 */
fun Modifier.softShadow(shape: Shape, color: Color, radius: Dp, x: Dp = 0.dp, y: Dp = 0.dp): Modifier =
    if (color.alpha == 0f) this else drawBehind {
        val outline = shape.createOutline(size, layoutDirection, this)
        drawIntoCanvas { canvas ->
            val paint = Paint().also { it.color = color }
            val sigma = radius.toPx() / 2f
            if (sigma > 0f) paint.skiaPaint.maskFilter = MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma)
            canvas.save()
            canvas.translate(x.toPx(), y.toPx())
            canvas.drawOutline(outline, paint)
            canvas.restore()
        }
    }

fun Modifier.softShadow(shape: Shape, token: Tokens.ShadowToken): Modifier =
    softShadow(shape, token.color.copy(alpha = token.alpha), token.radius.dp, token.x.dp, token.y.dp)
