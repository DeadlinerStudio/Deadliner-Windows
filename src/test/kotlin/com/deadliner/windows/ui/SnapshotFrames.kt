package com.deadliner.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.softShadow

// 截图共用的外框。

/**
 * README 截图的外框（Mac `TaskListSnapshotTests.swift:516-530`；`readme-tasks-*`、`readme-habits-*`）：渐变底、内缩 36、圆角 14 的页面、
 * 头部两行（普通字符串，英文图也是中文）。
 * 两行按 SwiftUI 的行高固定为 headline 16 + 间距 1 + caption 13（Mac 卡片网格从 100pt 开始 = 36 + 18 + 30 + 16）。
 */
@Composable
fun ReadmeFrame(title: String, subtitle: String, content: @Composable () -> Unit) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Color(0xFF6D83F2), Color(0xFFC084FC)), Offset.Zero, Offset.Infinite))
            .padding(36.dp),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .softShadow(shape, Color.Black.copy(alpha = 0.18f), 18.dp, y = 8.dp)
                .clip(shape)
                .background(t.pageBg),
        ) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight), color = t.onSurface)
                Text(subtitle, style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant)
            }
            content()
        }
    }
}
