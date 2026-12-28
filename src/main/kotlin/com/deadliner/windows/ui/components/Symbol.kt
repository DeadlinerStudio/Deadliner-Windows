package com.deadliner.windows.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * SF Symbol 的替身：Mac 里符号按字号 [pointSize] 画（如 `.callout` = 12），Fluent 图标是带留白的 24 格方框，
 * 画成字号 × [BOX_FACTOR] 的方框，图形本身大致与同字号的 SF Symbol 等大。
 */
@Composable
fun SymbolIcon(
    icon: ImageVector,
    pointSize: Float,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Icon(icon, contentDescription, modifier.size((pointSize * BOX_FACTOR).dp), tint)
}

const val BOX_FACTOR = 1.25f
