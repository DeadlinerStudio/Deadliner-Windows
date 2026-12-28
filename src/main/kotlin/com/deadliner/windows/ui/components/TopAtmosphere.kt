package com.deadliner.windows.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.GlowStyle
import com.deadliner.windows.theme.LocalAppearancePrefs
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens

/**
 * 页面顶部的氛围光（08 §9.4；Mac `Theme/TopAtmosphere.swift`）：一层随页面语义色 [tone] 变色的柔和渐变，向下淡出。
 * - 风格取设置 `theme.glowStyle`（[LocalAppearancePrefs]）：沉浸 = 单色线性渐变 + 两团光斑；幻彩 = 主题 [glowColors] 三色光斑、
 *   强度 × 1.25；关闭 = 不画。
 * - 强度：浅色 0.18、深色 0.32。高 [height]（默认 300），整体再乘「上半不透明、下半线性淡出」的遮罩。
 * - [tone] 与风格变化时 0.24 s easeInOut 过渡（减少动态效果时直接切换）。不接收指针事件。
 *
 * 一般不直接用：`PageScaffold(atmosphereTone = …)` 会把它铺在页面顶部（头部条下面，随「显示大小」缩放高度）。
 */
@Composable
fun TopAtmosphere(
    tone: Color,
    modifier: Modifier = Modifier,
    height: Dp = Tokens.TopAtmosphere.height.dp,
    style: GlowStyle = LocalAppearancePrefs.current.glowStyle,
    glowColors: List<Color> = LocalAppearancePrefs.current.accent.glowColors,
) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val duration = if (reduce) 0 else (Tokens.TopAtmosphere.animationDuration * 1000).toInt()
    val animatedTone by animateColorAsState(tone, tween(duration, easing = SwiftEaseInOut), label = "atmosphereTone")
    val strength = if (t.isDark) Tokens.TopAtmosphere.strengthDark else Tokens.TopAtmosphere.strengthLight
    Crossfade(style, modifier.fillMaxWidth().height(height), animationSpec = tween(duration, easing = SwiftEaseInOut), label = "atmosphereStyle") { current ->
        if (current == GlowStyle.OFF) {
            Spacer(Modifier.fillMaxWidth().height(height))
        } else {
            Canvas(Modifier.fillMaxWidth().height(height).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                drawTopAtmosphere(current, animatedTone, glowColors, strength, t.pageBg)
            }
        }
    }
}

/**
 * 按 Mac 的层结构画氛围光（含遮罩；需要在离屏图层里画，遮罩用 DstIn）。尺寸取 DrawScope 的大小：
 * 光斑的圆心按宽高的比例放（SwiftUI `UnitPoint`），半径按高度。
 */
fun DrawScope.drawTopAtmosphere(style: GlowStyle, tone: Color, glowColors: List<Color>, strength: Float, pageBg: Color) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    when (style) {
        GlowStyle.OFF -> return
        GlowStyle.IMMERSIVE -> {
            val base = tone.atmosphereTint(pageBg, strength)
            val spot = tone.atmosphereTint(base.withAlpha(strength).compositeOver(pageBg), strength * 0.9f)
            drawRect(
                Brush.verticalGradient(
                    0f to base.withAlpha(strength),
                    0.45f to base.withAlpha(strength * 0.45f),
                    1f to base.withAlpha(0f),
                    startY = 0f,
                    endY = h,
                ),
            )
            glow(spot, strength * 0.9f, Offset(w * 0.15f, 0f), h * 0.9f)
            glow(spot, strength * 0.6f, Offset(w * 0.85f, h * 0.1f), h * 0.7f)
        }
        GlowStyle.VIVID -> {
            val s = strength * Tokens.TopAtmosphere.vividStrengthMultiplier
            val colors = if (glowColors.size >= 3) glowColors else List(3) { tone }
            glow(colors[0], s, Offset(w * 0.1f, 0f), h)
            glow(colors[1], s * 0.9f, Offset(w * 0.55f, -h * 0.1f), h * 0.9f)
            glow(colors[2], s * 0.85f, Offset(w * 0.95f, h * 0.05f), h * 0.85f)
        }
    }
    // 遮罩：上半不透明，下半线性淡出（Mac `.mask(LinearGradient([.black, .black, .clear]))`）。
    val stops = Tokens.TopAtmosphere.maskAlphaStops
    drawRect(
        Brush.verticalGradient(*stops.map { (position, alpha) -> position to Color.Black.copy(alpha = alpha) }.toTypedArray(), startY = 0f, endY = h),
        blendMode = BlendMode.DstIn,
    )
}

/** 一团径向光斑：中心 color × alpha，向外淡到同色透明（避免向黑色插值发灰）。 */
private fun DrawScope.glow(color: Color, alpha: Float, center: Offset, radius: Float) {
    if (radius <= 0f) return
    drawRect(Brush.radialGradient(listOf(color.withAlpha(alpha), color.withAlpha(0f)), center, radius))
}

private fun Color.withAlpha(factor: Float): Color = copy(alpha = (alpha * factor).coerceIn(0f, 1f))

/**
 * Mac 参考图在 Display P3 上合成，再转到 sRGB。直接在 sRGB 上叠加半透明的饱和色会偏色。
 * 以每层最亮处为基准，先在 P3 合成，再反推出同一透明度下的 sRGB 前景色，保留原渐变和遮罩。
 */
private fun Color.atmosphereTint(background: Color, strength: Float): Color {
    val coverage = alpha * strength
    if (coverage <= 0f) return this
    val bg = background.convert(ColorSpaces.Srgb)
    val mixed = convert(ColorSpaces.DisplayP3).copy(alpha = coverage)
        .compositeOver(bg.convert(ColorSpaces.DisplayP3)).convert(ColorSpaces.ExtendedSrgb)
    fun channel(value: Float, base: Float) = (base + (value - base) / coverage).coerceIn(0f, 1f)
    return Color(channel(mixed.red, bg.red), channel(mixed.green, bg.green), channel(mixed.blue, bg.blue), alpha)
}
