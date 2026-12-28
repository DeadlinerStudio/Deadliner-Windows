package com.deadliner.windows.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.theme.LocalDeadlinerFontFamily
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.stores.ProfileStore
import com.deadliner.windows.ui.overview.charts.macGradient
import com.deadliner.windows.ui.overview.charts.macGradientTop

/**
 * 头像（Mac `ProfileAvatar`，Features/Onboarding/OnboardingView.swift:212-232）：有 [image]（`ProfileStore.avatar`）时裁成圆形铺满；
 * 没有时在主色渐变圆上写昵称首字，字号 size × 0.45 semibold 白色。
 */
@Composable
fun ProfileAvatar(nickname: String, size: Dp, modifier: Modifier = Modifier, image: ImageBitmap? = null) {
    val t = LocalPalette.current
    if (image != null) {
        Image(image, contentDescription = null, modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        return
    }
    Box(
        modifier.size(size).clip(CircleShape).background(swiftUIGradient(t.primary)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            ProfileStore.initial(nickname),
            color = Color.White,
            fontSize = (size.value * 0.45f).sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = LocalDeadlinerFontFamily.current,
        )
    }
}

/**
 * SwiftUI `Color.gradient`（Mac 头像 `.background(t.primary.gradient)`）：与统计页柱子同一个渐变，见 [macGradient]——
 * 顶端是 [macGradientTop] 的浅色，线性过渡到 70% 高处的原色，下面 30% 是原色；画满整个头像。
 * 参考图 sidebar-* 换算到 sRGB 后逐行量过：浅色 #0088FF 的头像顶部约 (39,161,255)，70% 以下为 (0,136,255)；深色 #0091FF 同理。
 * 以前按参考图原始像素（未换算色彩配置）拟合的 HSB 系数偏淡，已弃用。
 */
fun swiftUIGradient(color: Color): Brush = macGradient(color, 0f, Float.POSITIVE_INFINITY)
