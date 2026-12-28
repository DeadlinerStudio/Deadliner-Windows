package com.deadliner.windows.ui.share.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.theme.PlatformFonts
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// 分享卡片的文字。卡片高度固定（概要 360、活动 480），余量最小只有 4，所以行高不能由字体决定：
// - Windows 的字体（Segoe UI、Nunito、Georgia、Cascadia Mono）与回退的中文字体的行框各不相同，比 SF、New York 高；
// - 这里每行的高度和基线位置直接用 SwiftUI 在 macOS 上的值（[ShareLineMetrics]），换什么字体版面都一样，字形仍用当前字体画。

/** 风格的字体（Mac `StatsShareStyle.design`，StatsShareStyle.swift:57-64）。 */
internal fun PlatformFonts.forStyle(style: StatsShareStyle): FontFamily = when (style) {
    StatsShareStyle.CARDS -> rounded
    StatsShareStyle.MINIMAL -> sans
    StatsShareStyle.EDITORIAL -> serif
    StatsShareStyle.RECEIPT -> mono
}

/**
 * SwiftUI 里一行文字的高度与基线（pt，整数），只看字号和字体设计，与字重、斜体、有没有中文、倍率都无关。
 * 2026-12-10 在 Mac 上用 `ImageRenderer` + 自定义 `Layout` 读 `firstTextBaseline`，字号 4～62、步长 0.5，四种设计，公式全部吻合。
 */
@Immutable
internal data class ShareLineMetrics(val height: Int, val baseline: Int) {
    companion object {
        /** SF Pro、SF Pro Rounded、SF Mono 的值相同；[serif] 是 New York。 */
        fun of(size: Float, serif: Boolean): ShareLineMetrics {
            val ascent = floor(size * (if (serif) 0.952 else 0.9668) + 0.5).toInt()
            val raw = size * if (serif) 0.2412 else 0.2108
            val descent = if (size <= 21f) ceil(raw).toInt() else floor(raw + 0.5).toInt()
            return ShareLineMetrics(ascent + descent, ascent)
        }
    }
}

/** 一种文字样式（Mac `font(_:_:)` 加 `.italic()`、`.tracking`）：[size]、[tracking] 为 pt = sp。 */
@Immutable
internal data class ShareFont(
    val family: FontFamily,
    val serif: Boolean,
    val size: Float,
    val weight: FontWeight = FontWeight.Normal,
    val italic: Boolean = false,
    val tracking: Float = 0f,
) {
    fun metrics(scale: Float = 1f) = ShareLineMetrics.of(size * scale, serif)

    fun textStyle(scale: Float = 1f) = TextStyle(
        fontFamily = family,
        fontSize = (size * scale).sp,
        fontWeight = weight,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        letterSpacing = (tracking * scale).sp,
    )
}

/** 排好的文字：每行单独排，按 [ShareLineMetrics] 摆放。宽高是像素。 */
internal class ShareTextLayout(val lines: List<TextLayoutResult>, val lineHeight: Float, val baseline: Float, val scale: Float) {
    val width: Int = lines.maxOfOrNull { it.size.width } ?: 0
    val height: Float get() = lineHeight * lines.size
}

/** [align]：各行在给定宽度里的位置（0 靠左、0.5 居中、1 靠右）。 */
internal fun DrawScope.drawShareText(layout: ShareTextLayout, color: Color, topLeft: Offset = Offset.Zero, align: Float = 0f, width: Float = layout.width.toFloat()) {
    layout.lines.forEachIndexed { index, line ->
        val x = topLeft.x + (width - line.size.width) * align
        // 基线落在整像素上，字形才清楚。
        val baseline = (topLeft.y + layout.baseline + index * layout.lineHeight).roundToInt()
        drawText(line, color, Offset(x, baseline - line.firstBaseline))
    }
}

/**
 * 按 [maxWidth]（px）排 [text]：单行放不下时整体缩小，最小到 [minScale]（SwiftUI `minimumScaleFactor`），再放不下就在末尾省略；
 * [maxLines] 大于 1 时先按原字号折行。
 */
internal fun TextMeasurer.layoutShareText(
    text: String,
    font: ShareFont,
    density: Density,
    maxWidth: Int = Constraints.Infinity,
    maxLines: Int = 1,
    minScale: Float = 1f,
    wrappedScale: Float = 1f,
): ShareTextLayout {
    if (maxLines > 1 && maxWidth != Constraints.Infinity) return wrapped(text, font, density, maxWidth, maxLines, minScale, wrappedScale)
    fun single(scale: Float, width: Int = Constraints.Infinity) = measure(
        AnnotatedString(text), font.textStyle(scale), TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
        constraints = Constraints(maxWidth = width), density = density,
    )
    var scale = 1f
    var line = single(scale)
    if (line.size.width > maxWidth && minScale < 1f) {
        // 字宽不完全随字号成比例（光学尺寸、取整），按比例估一次后再逐步收。
        scale = (maxWidth.toFloat() / line.size.width).coerceIn(minScale, 1f)
        line = single(scale)
        while (line.size.width > maxWidth && scale > minScale) {
            scale = (scale - 0.01f).coerceAtLeast(minScale)
            line = single(scale)
        }
    }
    if (line.size.width > maxWidth) line = single(scale, maxWidth.coerceAtLeast(0))
    val metrics = font.metrics(scale)
    return with(density) { ShareTextLayout(listOf(line), metrics.height.sp.toPx(), metrics.baseline.sp.toPx(), scale) }
}

private fun TextMeasurer.wrapped(
    text: String, font: ShareFont, density: Density, maxWidth: Int, maxLines: Int, minScale: Float, wrappedScale: Float,
): ShareTextLayout {
    fun paragraph(scale: Float) = measure(
        AnnotatedString(text), font.textStyle(scale), TextOverflow.Ellipsis, maxLines = maxLines, constraints = Constraints(maxWidth = maxWidth), density = density,
    )
    var scale = 1f
    var paragraph = paragraph(scale)
    while (paragraph.hasVisualOverflow && scale > minScale) {
        scale = (scale - 0.02f).coerceAtLeast(minScale)
        paragraph = paragraph(scale)
    }
    if (paragraph.lineCount > 1) scale *= wrappedScale
    val lines = List(paragraph.lineCount) { index ->
        // 最后一行取到结尾：放不下的部分由它自己省略。
        val end = if (index == paragraph.lineCount - 1) text.length else paragraph.getLineEnd(index)
        measure(
            AnnotatedString(text.substring(paragraph.getLineStart(index), end).trim()), font.textStyle(scale), TextOverflow.Ellipsis,
            softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = maxWidth), density = density,
        )
    }
    val metrics = font.metrics(scale)
    return with(density) { ShareTextLayout(lines, metrics.height.sp.toPx(), metrics.baseline.sp.toPx(), scale) }
}

/**
 * 卡片里的一段文字（SwiftUI `Text(…).font(…).lineLimit(…).minimumScaleFactor(…)`）。高度 = 行数 × [ShareLineMetrics.height]，提供基线；
 * 有固有尺寸，可以放进 `IntrinsicSize` 的等高行。[reservesSpace] 对应 `lineLimit(n, reservesSpace: true)`：不够 [maxLines] 行也留出高度。
 * [wrappedScale]：折成多行时字再缩小这么多，占的高度仍按原字号算（卡片风格的格子标题，见 `TileText`）。
 */
@Composable
internal fun ShareText(
    text: String,
    font: ShareFont,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    minScale: Float = 1f,
    reservesSpace: Boolean = false,
    align: Float = 0f,
    wrappedScale: Float = 1f,
) {
    val measurer = rememberTextMeasurer()
    val policy = remember(measurer, text, font, maxLines, minScale, reservesSpace, wrappedScale) {
        ShareTextPolicy(measurer, text, font, maxLines, minScale, reservesSpace, wrappedScale)
    }
    Layout(
        modifier = modifier
            .semantics {
                this.text = AnnotatedString(text)
                getTextLayoutResult { results -> policy.result?.let { results.addAll(it.lines) } ?: false }
            }
            .drawBehind { policy.result?.let { drawShareText(it, color, align = align, width = size.width) } },
        measurePolicy = policy,
    )
}

private class ShareTextPolicy(
    private val measurer: TextMeasurer,
    private val text: String,
    private val font: ShareFont,
    private val maxLines: Int,
    private val minScale: Float,
    private val reservesSpace: Boolean,
    private val wrappedScale: Float,
) : MeasurePolicy {
    /** 测量时写入、绘制时读取；大小没变、只是字号变了时也要重画，所以是快照状态。 */
    var result by mutableStateOf<ShareTextLayout?>(null, referentialEqualityPolicy())
        private set

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val layout = measurer.layoutShareText(text, font, this, constraints.maxWidth, maxLines, minScale, wrappedScale)
        result = layout
        val first = layout.baseline.roundToInt()
        val last = (layout.baseline + (layout.lines.size - 1) * layout.lineHeight).roundToInt()
        return layout(
            layout.width.coerceIn(constraints.minWidth, constraints.maxWidth),
            heightOf(layout).coerceIn(constraints.minHeight, constraints.maxHeight),
            mapOf(FirstBaseline to first, LastBaseline to last),
        ) {}
    }

    private fun Density.heightOf(layout: ShareTextLayout): Int {
        if (!reservesSpace) return layout.height.roundToInt()
        val lineHeight = font.metrics().height.sp.toPx()
        val missing = maxLines - layout.lines.size
        // SwiftUI 的实测：可以缩小的文字，空着的那几行留得矮一点（SF 11、10.5 的两行共 26、24，New York 没有这个差）。
        val spare = if (minScale < 1f && !font.serif) missing * EMPTY_LINE_REDUCTION else 0
        return (lineHeight * maxLines - spare.sp.toPx()).roundToInt()
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        (maxIntrinsicWidth(measurables, height) * minScale).roundToInt()

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        measurer.layoutShareText(text, font, this).width

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        heightOf(measurer.layoutShareText(text, font, this, width, maxLines, minScale))

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        minIntrinsicHeight(measurables, width)

    private companion object {
        const val EMPTY_LINE_REDUCTION = 2
    }
}
