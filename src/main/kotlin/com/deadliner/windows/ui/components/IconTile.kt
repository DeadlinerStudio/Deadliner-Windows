package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.Tokens

/**
 * 彩色圆角方块里的白色图标（08 §8.6，侧栏与设置）：圆角 size × 0.27，自上而下 color × 0.85 → color，
 * 符号 size × 0.56 semibold 白色，阴影黑 × 0.12、半径 0.5、y 0.5。
 * SF Symbol 在方块里约占 3/4（参考图 sidebar-* 实测 20 的方块里图形约 15）；Fluent 图标带留白、线条较细，
 * 画成 size × 0.56 × [TILE_GLYPH_FACTOR] 的方框，图形大小与参考图相当。
 */
@Composable
fun IconTile(
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = Tokens.Spacing.IconTile.defaultSize.dp,
) {
    val shape = RoundedCornerShape(size * Tokens.Radius.iconTileFactor)
    Box(
        modifier
            .size(size)
            .softShadow(shape, Tokens.Shadow.IconTile)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = color.alpha * Tokens.IconTileTints.gradientTopAlpha), color)), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(size * (0.56f * TILE_GLYPH_FACTOR)), Color.White)
    }
}

const val TILE_GLYPH_FACTOR = 1.6f
