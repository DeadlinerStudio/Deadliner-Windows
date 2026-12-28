package com.deadliner.windows.ui.habits

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.SwiftEaseOut
import kotlin.math.floor

/** 圆环的线宽（Mac `lineWidth: 7`）。 */
private val RingLineWidth = 7.dp

/** 习惯卡片的渐变宽度与完成度圆环使用相同的动画，减少动态效果时直接显示目标值。 */
private val HabitProgressTween = tween<Float>(500, easing = SwiftEaseOut)
private val InstantProgressTween = tween<Float>(0, easing = SwiftEaseOut)
internal fun habitProgressAnimation(reduceMotion: Boolean) = if (reduceMotion) InstantProgressTween else HabitProgressTween

/**
 * 完成度圆环（Mac `ProgressRing`，Features/Habits/HabitsView.swift:303-324）。「今天」页 64、习惯页 112、托盘面板 78。
 * 线宽 7、收在 [size] 之内（内缩半个线宽）；底环 `segmentedBg`，进度环主题色、圆头、从 12 点顺时针，[fraction] 夹在 0…1，
 * 变化时 0.5 s easeOut（第一次出现不动画，同 SwiftUI `.animation(_:value:)`；减少动态效果时直接切换）；
 * 中间「NN%」（18 Bold、onSurface，不是圆体；数字跟着 [fraction] 立即变，Mac 的动画只挂在弧上）。
 */
@Composable
fun ProgressRing(fraction: Double, modifier: Modifier = Modifier, size: Dp = 92.dp) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val target = if (fraction.isNaN()) 0f else fraction.coerceIn(0.0, 1.0).toFloat()
    val shown by animateFloatAsState(target, habitProgressAnimation(reduce), label = "progressRing")
    Box(
        modifier
            .size(size)
            .testTag(HabitTags.PROGRESS_RING)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(target, 0f..1f) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = RingLineWidth.toPx()
            val inset = stroke / 2
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(t.segmentedBg, 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke))
            // Compose 的圆头在扫过 0° 时仍会画出一个点，SwiftUI `trim(to: 0)` 什么也不画。
            if (shown > 0f) {
                drawArc(
                    t.primary, -90f, 360f * shown, useCenter = false, topLeft = Offset(inset, inset), size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            "${percent(fraction)}%",
            style = DeadlinerType.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
            color = t.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 圆环中间的百分数：`Int((fraction * 100).rounded())`（Swift 的 `rounded()` 是四舍五入、.5 远离 0，0.125 → 13；
 * 不能用 `kotlin.math.round`，那是银行家舍入）。不夹在 0…100 之间，同 Mac。NaN 为 0（Mac 会崩溃）。
 */
internal fun percent(fraction: Double): Long {
    val value = fraction * 100
    if (value.isNaN()) return 0
    return if (value >= 0) floor(value + 0.5).toLong() else -floor(-value + 0.5).toLong()
}

/**
 * 不确定进度的转圈（Mac `ProgressView()`，默认 32；`.controlSize(.small)` 为 16）。控件手感按 Windows 11 `ProgressRing`：
 * 强调色（`LocalControlAccent`）的圆头弧，一边转一边伸缩；线宽为直径的 1/8（32 → 4，同 WinUI 默认）。
 * 离屏截图（第一帧）画的是起始状态：从 12 点起顺时针约 3/4 圈的弧。习惯列等待（32）与 Lifi 卡片「思考中」（16）共用。
 */
@Composable
fun BusyRing(modifier: Modifier = Modifier, size: Dp = 32.dp, color: Color = LocalControlAccent.current) {
    val transition = rememberInfiniteTransition(label = "busyRing")
    val rotation by transition.animateFloat(
        0f, 360f, infiniteRepeatable(tween(BUSY_ROTATION_MS, easing = LinearEasing)), label = "busyRotation",
    )
    val sweep by transition.animateFloat(
        BUSY_MAX_SWEEP, BUSY_MIN_SWEEP, infiniteRepeatable(tween(BUSY_SWEEP_MS, easing = SwiftEaseOut), RepeatMode.Reverse),
        label = "busySweep",
    )
    Canvas(modifier.size(size).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val stroke = this.size.minDimension / 8
        val inset = stroke / 2
        drawArc(
            color, rotation - 90f, sweep, useCenter = false, topLeft = Offset(inset, inset),
            size = Size(this.size.width - stroke, this.size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

private const val BUSY_ROTATION_MS = 1300
private const val BUSY_SWEEP_MS = 1000
private const val BUSY_MIN_SWEEP = 20f
private const val BUSY_MAX_SWEEP = 250f
