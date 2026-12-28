package com.deadliner.windows.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.opacity

// 任务卡片、习惯卡片共用的「Miuix 卡片」外观（Mac `Theme/DeadlinerPalette.swift:194-221`）。
// TaskCard 有自己的一份同样的实现（02 号模块），这里不去改它；03 起的新卡片（习惯卡片等）用这里的两个修饰符。

/** 卡片的圆角（Mac `MiuixRadius.card` = 28，连续圆角用普通圆角近似，同 TaskCard）。 */
val MiuixCardShape: Shape = RoundedCornerShape(Tokens.Radius.card.dp)

/**
 * 与任务、习惯卡片相同的底（Mac `miuixCardBackground(_:palette:opacity:)`，DeadlinerPalette.swift:196-205）：
 * 卡片底色 `cardBase` 上叠一层 [tint] × [opacity]（乘在 [tint] 自带的不透明度上），裁成 28 圆角，没有边框。
 * 之后的内容也被裁剪（Mac `.clipShape`）。阴影、悬停上浮用 [cardHoverLift]，要写在它前面（阴影画在裁剪之外）。
 */
@Composable
fun Modifier.miuixCardBackground(
    tint: Color,
    opacity: Float = Tokens.ComponentAlphas.miuixCardBackgroundTintDefault,
    shape: Shape = MiuixCardShape,
): Modifier {
    val t = LocalPalette.current
    return clip(shape).background(t.cardBase).background(tint.opacity(opacity))
}

/**
 * 与任务、习惯卡片相同的悬停效果（Mac `cardHoverLift()`，DeadlinerPalette.swift:208-221）：指针移上去时上移 1，
 * 阴影由「黑 4%、半径 1、y 1」变为「黑 8%、半径 7、y 4」（深色模式没有阴影），0.15 s easeOut；减少动态效果时直接切换。
 * 数值与 TaskCard.kt 的同一效果相同（`Tokens.Shadow.cardHoverLift*`、`Tokens.Animation.cardHoverLiftDuration`）。
 *
 * 这个修饰符自己挂 `hoverable([source])`：调用方需要同一个悬停状态（例如悬停时才显示的按钮）就传入自己的 [source]
 * 并用 `collectIsHoveredAsState()` 读，不要再挂一次 `hoverable`。写在 [miuixCardBackground] 之前：
 * `Modifier.cardHoverLift().miuixCardBackground(tint)`。
 */
@Composable
fun Modifier.cardHoverLift(source: MutableInteractionSource? = null, shape: Shape = MiuixCardShape): Modifier {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val own = remember { MutableInteractionSource() }
    val interaction = source ?: own
    val hovering by interaction.collectIsHoveredAsState()
    val lift by animateFloatAsState(
        if (hovering) 1f else 0f,
        tween(if (reduce) 0 else (Tokens.Animation.cardHoverLiftDuration * 1000).toInt(), easing = SwiftEaseOut),
        label = "cardHoverLift",
    )
    val rest = Tokens.Shadow.cardHoverLiftRest
    val hover = Tokens.Shadow.cardHoverLiftHover
    val shadowAlpha = if (t.isDark) 0f else rest.alpha + (hover.alpha - rest.alpha) * lift
    return this
        .graphicsLayer { translationY = Tokens.Shadow.cardHoverOffsetY * lift * density }
        .softShadow(
            shape,
            Color.Black.copy(alpha = shadowAlpha),
            (rest.radius + (hover.radius - rest.radius) * lift).dp,
            y = (rest.y + (hover.y - rest.y) * lift).dp,
        )
        .hoverable(interaction)
}
