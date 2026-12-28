package com.deadliner.windows.ui.share.stats

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.stores.StatsSharePalette

/** 一种配色的颜色（Mac `StatsShareTheme`，StatsShareStyle.swift:152-173；stats-share §8.1）。分享卡片只读它，不读 `LocalPalette`。 */
@Immutable
class StatsShareTheme(
    val text: Color,
    val secondary: Color,
    /** 大数字、完成率、柱状图。 */
    val accent: Color,
    /** 逾期等需要提醒的数字。 */
    val negative: Color,
    val panel: Color,
    val panelBorder: Color,
    /** 票据风格的纸条底色。 */
    val surface: Color,
    /** 圆环、格子没有数据时的底色。 */
    val track: Color,
    /** 完成活动格子的颜色（按多少调深浅）与格子上的文字颜色。 */
    val heat: Color,
    val onHeat: Color,
    /** 完成时机四段：超前、提前、按时、逾期。 */
    val series: List<Color>,
    /** 专注分类环形图的颜色（按时长从多到少，11 种；「其他」用次要文字色）。 */
    val chart: List<Color>,
)

/** 深色配色（Mac `StatsSharePalette.isDark`，StatsShareStyle.swift:95）。 */
val StatsSharePalette.isDark: Boolean
    get() = this == StatsSharePalette.NIGHT || this == StatsSharePalette.VIVID || this == StatsSharePalette.INK

/** 这种配色的颜色（StatsShareStyle.swift:97-148）；与 design-tokens.json `statsShare.palettes` 一致，测试逐项核对。 */
val StatsSharePalette.theme: StatsShareTheme
    get() = when (this) {
        StatsSharePalette.FRESH -> freshTheme
        StatsSharePalette.NIGHT -> nightTheme
        StatsSharePalette.VIVID -> vividTheme
        StatsSharePalette.PAPER -> paperTheme
        StatsSharePalette.FOREST -> forestTheme
        StatsSharePalette.SUNSET -> sunsetTheme
        StatsSharePalette.INK -> inkTheme
    }

private val freshTheme = StatsShareTheme(
    text = Color(0xFF0F172A), secondary = Color(0xFF64748B),
    accent = Color(0xFF2563EB), negative = Color(0xFFE5484D),
    panel = Color.White.copy(alpha = 0.78f), panelBorder = Color(0xFF2563EB).copy(alpha = 0.12f),
    surface = Color.White, track = Color(0xFF2563EB).copy(alpha = 0.08f),
    heat = Color(0xFF2563EB), onHeat = Color.White,
    series = listOf(
        Color(0xFF6366F1), Color(0xFF14B8A6), Color(0xFF10B981), Color(0xFFE5484D),
    ),
    chart = listOf(
        Color(0xFF2563EB), Color(0xFF14B8A6), Color(0xFFF59E0B), Color(0xFFEC4899), Color(0xFF8B5CF6), Color(0xFF10B981),
        Color(0xFFF97316), Color(0xFF0EA5E9), Color(0xFFE11D48), Color(0xFF84CC16), Color(0xFF6366F1),
    ),
)

private val nightTheme = StatsShareTheme(
    text = Color.White, secondary = Color.White.copy(alpha = 0.62f),
    accent = Color(0xFF5EEAD4), negative = Color(0xFFFB7185),
    panel = Color.White.copy(alpha = 0.07f), panelBorder = Color.White.copy(alpha = 0.12f),
    surface = Color(0xFF172036), track = Color.White.copy(alpha = 0.07f),
    heat = Color(0xFF34D399), onHeat = Color(0xFF052E2B),
    series = listOf(
        Color(0xFFA78BFA), Color(0xFF22D3EE), Color(0xFF34D399), Color(0xFFFB7185),
    ),
    chart = listOf(
        Color(0xFF5EEAD4), Color(0xFF818CF8), Color(0xFFFBBF24), Color(0xFFF472B6), Color(0xFF60A5FA), Color(0xFFA3E635),
        Color(0xFFFB923C), Color(0xFFC084FC), Color(0xFF34D399), Color(0xFFF87171), Color(0xFF22D3EE),
    ),
)

private val vividTheme = StatsShareTheme(
    text = Color.White, secondary = Color.White.copy(alpha = 0.78f),
    accent = Color.White, negative = Color(0xFFFFE4E6),
    panel = Color.White.copy(alpha = 0.16f), panelBorder = Color.White.copy(alpha = 0.24f),
    surface = Color.White.copy(alpha = 0.16f), track = Color.White.copy(alpha = 0.14f),
    heat = Color.White, onHeat = Color(0xFF7C3AED),
    series = listOf(
        Color.White, Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0.5f), Color(0xFFFDA4AF),
    ),
    chart = listOf(
        Color(0xFFFFFFFF), Color(0xFFFDE68A), Color(0xFF99F6E4), Color(0xFFFBCFE8), Color(0xFFBAE6FD), Color(0xFFD9F99D),
        Color(0xFFFED7AA), Color(0xFFC7D2FE), Color(0xFFA7F3D0), Color(0xFFFECACA), Color(0xFFE9D5FF),
    ),
)

private val paperTheme = StatsShareTheme(
    text = Color(0xFF1C1917), secondary = Color(0xFF78716C),
    accent = Color(0xFFB4441E), negative = Color(0xFFB4441E),
    panel = Color(0xFF1C1917).copy(alpha = 0.03f), panelBorder = Color(0xFF1C1917).copy(alpha = 0.18f),
    surface = Color(0xFFFBF8F2), track = Color(0xFF1C1917).copy(alpha = 0.06f),
    heat = Color(0xFF1C1917), onHeat = Color(0xFFF4EFE6),
    series = listOf(
        Color(0xFF1C1917), Color(0xFF57534E), Color(0xFFA8A29E), Color(0xFFB4441E),
    ),
    chart = listOf(
        Color(0xFF1C1917), Color(0xFFB4441E), Color(0xFF2F5D62), Color(0xFFD6A35C), Color(0xFF57534E), Color(0xFF6B2D2D),
        Color(0xFF4A6B3F), Color(0xFFC9A227), Color(0xFF3E4C6E), Color(0xFF8C6A4F), Color(0xFFA8A29E),
    ),
)

private val forestTheme = StatsShareTheme(
    text = Color(0xFF052E16), secondary = Color(0xFF4D7C68),
    accent = Color(0xFF059669), negative = Color(0xFFDC2626),
    panel = Color.White.copy(alpha = 0.72f), panelBorder = Color(0xFF059669).copy(alpha = 0.14f),
    surface = Color.White, track = Color(0xFF059669).copy(alpha = 0.09f),
    heat = Color(0xFF059669), onHeat = Color.White,
    series = listOf(
        Color(0xFF0EA5E9), Color(0xFF14B8A6), Color(0xFF22C55E), Color(0xFFDC2626),
    ),
    chart = listOf(
        Color(0xFF059669), Color(0xFF84CC16), Color(0xFF0EA5E9), Color(0xFFF59E0B), Color(0xFF0D9488), Color(0xFF6366F1),
        Color(0xFFEA580C), Color(0xFF16A34A), Color(0xFFCA8A04), Color(0xFF7C3AED), Color(0xFF65A30D),
    ),
)

private val sunsetTheme = StatsShareTheme(
    text = Color(0xFF431407), secondary = Color(0xFF9A5B3F),
    accent = Color(0xFFEA580C), negative = Color(0xFFBE123C),
    panel = Color.White.copy(alpha = 0.6f), panelBorder = Color(0xFFEA580C).copy(alpha = 0.16f),
    surface = Color(0xFFFFF7ED), track = Color(0xFFEA580C).copy(alpha = 0.1f),
    heat = Color(0xFFEA580C), onHeat = Color.White,
    series = listOf(
        Color(0xFFDB2777), Color(0xFFF59E0B), Color(0xFFEA580C), Color(0xFFBE123C),
    ),
    chart = listOf(
        Color(0xFFEA580C), Color(0xFFDB2777), Color(0xFFF59E0B), Color(0xFF7C3AED), Color(0xFFE11D48), Color(0xFF0D9488),
        Color(0xFFC026D3), Color(0xFFD97706), Color(0xFF9F1239), Color(0xFF2563EB), Color(0xFFFBBF24),
    ),
)

private val inkTheme = StatsShareTheme(
    text = Color.White, secondary = Color.White.copy(alpha = 0.55f),
    accent = Color(0xFFFACC15), negative = Color(0xFFF87171),
    panel = Color.White.copy(alpha = 0.06f), panelBorder = Color.White.copy(alpha = 0.16f),
    surface = Color(0xFF171717), track = Color.White.copy(alpha = 0.08f),
    heat = Color(0xFFFACC15), onHeat = Color.Black,
    series = listOf(
        Color.White, Color.White.copy(alpha = 0.7f), Color(0xFFFACC15), Color(0xFFF87171),
    ),
    chart = listOf(
        Color(0xFFFACC15), Color(0xFFFFFFFF), Color(0xFFF87171), Color(0xFF60A5FA), Color(0xFF4ADE80), Color(0xFFC084FC),
        Color(0xFFFB923C), Color(0xFF2DD4BF), Color(0xFFF472B6), Color(0xFFA3E635), Color(0xFF818CF8),
    ),
)

/**
 * 配色的背景（Mac `StatsShareBackground`，StatsShareStyle.swift:175-217；stats-share §8.2）：卡片与配色色块共用，铺满 [modifier] 给的大小。
 * 光斑的半径是绝对值（pt = dp），在小色块上几乎铺满，与 Mac 相同。
 */
@Composable
fun StatsShareBackground(palette: StatsSharePalette, modifier: Modifier = Modifier) {
    Spacer(modifier.drawBehind { drawStatsShareBackground(palette) })
}

private enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

private fun DrawScope.drawStatsShareBackground(palette: StatsSharePalette) {
    when (palette) {
        StatsSharePalette.FRESH -> {
            vertical(listOf(Color(0xFFE6EEFF), Color(0xFFF8FAFF), Color.White))
            glow(Color(0xFF93C5FD).copy(alpha = 0.55f), Corner.TOP_RIGHT, 260.dp)
            glow(Color(0xFF6EE7B7).copy(alpha = 0.22f), Corner.BOTTOM_LEFT, 240.dp)
        }
        StatsSharePalette.NIGHT -> {
            vertical(listOf(Color(0xFF0B1220), Color(0xFF0F172A), Color(0xFF111827)))
            glow(Color(0xFF4F46E5).copy(alpha = 0.45f), Corner.TOP_LEFT, 280.dp)
            glow(Color(0xFF0D9488).copy(alpha = 0.30f), Corner.BOTTOM_RIGHT, 260.dp)
        }
        StatsSharePalette.VIVID -> {
            diagonal(listOf(Color(0xFF4F46E5), Color(0xFF9333EA), Color(0xFFDB2777)))
            glow(Color(0xFFFDBA74).copy(alpha = 0.45f), Corner.BOTTOM_RIGHT, 260.dp)
        }
        StatsSharePalette.PAPER -> drawRect(Color(0xFFF4EFE6))
        StatsSharePalette.FOREST -> {
            vertical(listOf(Color(0xFFE7F8EF), Color(0xFFF4FBF7), Color.White))
            glow(Color(0xFF6EE7B7).copy(alpha = 0.45f), Corner.TOP_LEFT, 260.dp)
            glow(Color(0xFFBEF264).copy(alpha = 0.25f), Corner.BOTTOM_RIGHT, 240.dp)
        }
        StatsSharePalette.SUNSET -> {
            diagonal(listOf(Color(0xFFFFEDD5), Color(0xFFFFE4E6)))
            glow(Color(0xFFFDBA74).copy(alpha = 0.55f), Corner.TOP_RIGHT, 260.dp)
            glow(Color(0xFFF9A8D4).copy(alpha = 0.35f), Corner.BOTTOM_LEFT, 240.dp)
        }
        StatsSharePalette.INK -> drawRect(Color(0xFF0A0A0A))
    }
}

/** 上 → 下的线性渐变，各色均匀分布。 */
private fun DrawScope.vertical(colors: List<Color>) = drawRect(Brush.verticalGradient(colors, startY = 0f, endY = size.height))

/** 左上 → 右下的线性渐变（按点坐标投影，长图上也与 Mac 一致）。 */
private fun DrawScope.diagonal(colors: List<Color>) =
    drawRect(Brush.linearGradient(colors, start = Offset.Zero, end = Offset(size.width, size.height)))

/** 一角的光斑。终点是同色、不透明度 0：SwiftUI 渐到 `.clear` 是预乘插值；渐到 `Color.Transparent`（透明黑）边缘会发灰。 */
private fun DrawScope.glow(color: Color, corner: Corner, radius: Dp) {
    val center = Offset(
        if (corner == Corner.TOP_RIGHT || corner == Corner.BOTTOM_RIGHT) size.width else 0f,
        if (corner == Corner.BOTTOM_LEFT || corner == Corner.BOTTOM_RIGHT) size.height else 0f,
    )
    drawRect(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center, radius.toPx()))
}
