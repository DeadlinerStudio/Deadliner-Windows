package com.deadliner.windows.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.deadliner.windows.theme.withLineHeight
import kotlin.math.roundToInt

/**
 * 每行正好 [lineHeight] 高的文字，行数 × 行高就是总高，与回退字体无关（Mac CoreText：callout 一行 15pt、subheadline 一行 14pt，
 * 不管里面有没有中文或弯引号；2026-12-10 用 SwiftUI 实测）。
 *
 * [withLineHeight] 单用做不到：Skia 把行高分别套在一行里的每种字体上（各自居中），再取上、下伸部的最大值，
 * 所以正文字体与回退字体混排的一行会比指定的高 0.5–1（callout 含中文在 2x 下 15.5，subheadline 含弯引号 15），
 * 重复的行越往下偏得越多。这里照旧排版，首行留在原处（含中文时基线低约 0.5，与 Mac 相同），
 * 其余各行按「第 i 行的基线 = 首行基线 + i × 行高」摆放。
 *
 * 只用于纯文字（没有选择、链接）：行的位置在绘制时调整，命中测试仍按原来的排版。
 */
@Composable
fun FixedLineText(
    text: String,
    style: TextStyle,
    lineHeight: Dp,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    // 正文测量时同步写入，同一帧的排布和绘制就用上；不需要触发重组。
    val lines = remember { LineLayout() }
    Text(
        text,
        modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0))
                val step = lineHeight.toPx()
                // 固有尺寸查询时排版结果可能不是这一次的，按高度估行数。
                val count = lines.value?.takeIf { it.size.height == placeable.height }?.lineCount
                    ?: (placeable.height / step).toInt().coerceAtLeast(1)
                val height = (count * step).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
                val first = placeable[FirstBaseline]
                val lastBaseline = if (first == AlignmentLine.Unspecified) first else first + ((count - 1) * step).roundToInt()
                layout(placeable.width, height, mapOf(LastBaseline to lastBaseline)) { placeable.place(0, 0) }
            }
            .drawWithContent {
                val result = lines.value ?: return@drawWithContent drawContent()
                if (result.lineCount <= 1) return@drawWithContent drawContent()
                val step = lineHeight.toPx()
                for (line in 0 until result.lineCount) {
                    // 字形的基线落在整像素上，按取整后的位置算位移，各行间距才一致。
                    val shift = (result.firstBaseline + line * step).roundToInt() - result.getLineBaseline(line).roundToInt()
                    translate(top = shift.toFloat()) {
                        // 首行以上、末行以下不裁：字形可以伸出行框。
                        val top = if (line == 0) -size.height else result.getLineTop(line)
                        val bottom = if (line == result.lineCount - 1) size.height * 2 else result.getLineBottom(line)
                        clipRect(left = -size.width, right = size.width * 2, top = top, bottom = bottom) { this@drawWithContent.drawContent() }
                    }
                }
            },
        color = color,
        style = style.withLineHeight(lineHeight),
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = { lines.value = it },
    )
}

/** [FixedLineText] 最近一次排版的结果。 */
private class LineLayout {
    var value: TextLayoutResult? = null
}
