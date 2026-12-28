package com.deadliner.windows.ui.overlays

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.platform.testTag
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.tasks.TaskTags
import kotlin.random.Random

/**
 * 完成任务时的彩带（Mac `CelebrationOverlay`，`Features/Common/Celebration.swift`；01 §2.5.2）：从窗口顶部两侧喷出、受重力下落并淡出。
 * 整窗、不缩放、不接收指针事件。[trigger] 每加 1 播放一次（第一次的值不播，同 Mac `onChange`）；新的一次替换正在播的。
 * [enabled]（设置 `celebration.enabled`）为 false 或「减少动态效果」开着时不播。
 *
 * 动画挂在这一次的 [Celebration.Burst] 上，不挂在 [trigger] 上：被跳过的触发（播放中关掉设置或打开「减少动态效果」后又完成一个任务）
 * 不打断正在播的这一次，它照常在 1.8 秒后消失。Mac 每一次播放各自 `asyncAfter(1.8 s)` 清除，跳过的触发直接 `return`（Celebration.swift:39-45）。
 */
@Composable
fun CelebrationOverlay(trigger: Int, enabled: Boolean, modifier: Modifier = Modifier, random: Random = Random.Default) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val initial = remember { trigger }
    var burst by remember { mutableStateOf<Celebration.Burst?>(null) }
    var elapsed by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(trigger) {
        if (trigger == initial || !enabled || reduce) return@LaunchedEffect
        elapsed = 0f
        burst = Celebration.Burst(Celebration.makeParticles(random))
    }
    LaunchedEffect(burst) {
        val current = burst ?: return@LaunchedEffect
        val start = withFrameNanos { it }
        while (elapsed < Tokens.Celebration.duration) {
            val frame = withFrameNanos { it }
            elapsed = (frame - start) / 1_000_000_000f
        }
        if (burst === current) burst = null
    }
    val current = burst ?: return
    val palette = Tokens.Celebration.colors.map { t.system.named(it) }
    Canvas(modifier.fillMaxSize().testTag(TaskTags.CELEBRATION)) {
        Celebration.draw(this, current, elapsed, palette)
    }
}

/** 彩带的粒子与绘制（纯函数，便于测试）。位置是窗口宽高的比例，速度是每秒的比例。 */
object Celebration {
    class Particle(
        val x: Float,
        val y: Float,
        val vx: Float,
        val vy: Float,
        val spin: Float,
        val size: Float,
        /** [Tokens.Celebration.colors] 里的序号。 */
        val colorIndex: Int,
        val isCircle: Boolean,
    )

    class Burst(val particles: List<Particle>)

    /** 偶数号从左边（x 0.05）向右，奇数号从右边（x 0.95）向左（Mac `makeParticles`，52-63）。 */
    fun makeParticles(random: Random = Random.Default, count: Int = Tokens.Celebration.particleCount): List<Particle> {
        val c = Tokens.Celebration
        return List(count) { index ->
            val left = index % 2 == 0
            Particle(
                x = if (left) c.startLeftX else c.startRightX,
                y = c.startY,
                vx = (if (left) 1 else -1) * random.nextFloat(c.velocityXMin, c.velocityXMax),
                vy = random.nextFloat(c.velocityYMin, c.velocityYMax),
                spin = random.nextFloat(c.spinRadPerSecondMin, c.spinRadPerSecondMax),
                size = random.nextFloat(c.sizeMin, c.sizeMax),
                colorIndex = random.nextInt(c.colors.size),
                isCircle = random.nextBoolean(),
            )
        }
    }

    private fun Random.nextFloat(from: Float, until: Float) = from + nextFloat() * (until - from)

    /** 最后 0.6 秒线性淡出（Mac 68）。 */
    fun opacity(t: Float): Float = ((Tokens.Celebration.duration - t) / Tokens.Celebration.fadeOutLast).coerceIn(0f, 1f)

    /** 第 [t] 秒的位置（px）：x = (x0 + vx·t)·W，y = (y0 + vy·t + ½·0.9·t²)·H（Mac 70-71）。 */
    fun position(p: Particle, t: Float, size: Size): Offset = Offset(
        (p.x + p.vx * t) * size.width,
        (p.y + p.vy * t + 0.5f * Tokens.Celebration.gravity * t * t) * size.height,
    )

    /**
     * 画第 [t] 秒（Mac `draw`，65-80）：落到窗口底下 20 以外的不画；每片绕自身位置转 spin·t；
     * 矩形 (−s/2, −s/4, s, 圆形 ? s : s/2)，圆形画在这个矩形里（圆心比位置低 s/4，照抄 Mac，勘误 9）。粒子尺寸按 pt。
     */
    fun draw(scope: DrawScope, burst: Burst, t: Float, colors: List<Color>) = with(scope) {
        if (t < 0f || t >= Tokens.Celebration.duration) return@with
        val alpha = opacity(t)
        val cull = Tokens.Celebration.cullBelow * density
        for (p in burst.particles) {
            val center = position(p, t, size)
            if (center.y >= size.height + cull) continue
            val s = p.size * density
            val topLeft = Offset(center.x - s / 2, center.y - s / 4)
            val rect = Size(s, if (p.isCircle) s else s / 2)
            val color = colors[p.colorIndex % colors.size]
            rotateRad(p.spin * t, center) {
                if (p.isCircle) drawOval(color, topLeft, rect, alpha) else drawRect(color, topLeft, rect, alpha)
            }
        }
    }
}
