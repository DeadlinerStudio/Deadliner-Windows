package com.deadliner.windows.tray

import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import kotlin.math.abs

/** AWT 用户坐标，包含任务栏在上、下、左、右及有负坐标的副屏。 */
internal object TrayPanelPlacement {
    private enum class Edge { BOTTOM, TOP, LEFT, RIGHT }

    fun place(anchor: Point?, screen: Rectangle, workArea: Rectangle, panel: Dimension): Point {
        val right = workArea.x + workArea.width
        val bottom = workArea.y + workArea.height
        val occupied = mapOf(
            Edge.BOTTOM to (screen.y + screen.height - bottom), Edge.TOP to (workArea.y - screen.y),
            Edge.LEFT to (workArea.x - screen.x), Edge.RIGHT to (screen.x + screen.width - right),
        )
        val edge = occupied.maxBy { it.value }.takeIf { it.value > 0 }?.key ?: if (anchor == null) Edge.BOTTOM else {
            mapOf(
                Edge.BOTTOM to abs(bottom - anchor.y), Edge.TOP to abs(anchor.y - workArea.y),
                Edge.LEFT to abs(anchor.x - workArea.x), Edge.RIGHT to abs(right - anchor.x),
            ).minBy { it.value }.key
        }
        // 对任务栏留 6，在显示器的其他外边留 8。自动隐藏时也不要挨到物理屏幕边缘。
        fun gap(side: Edge) = if (side == edge && occupied.getValue(side) > 0) 6 else 8
        val minX = workArea.x + gap(Edge.LEFT)
        val minY = workArea.y + gap(Edge.TOP)
        val maxX = (right - gap(Edge.RIGHT) - panel.width).coerceAtLeast(minX)
        val maxY = (bottom - gap(Edge.BOTTOM) - panel.height).coerceAtLeast(minY)
        val x = when (edge) {
            Edge.LEFT -> minX
            Edge.RIGHT -> maxX
            else -> anchor?.let { it.x - panel.width / 2 } ?: maxX
        }
        val y = when (edge) {
            Edge.TOP -> minY
            Edge.BOTTOM -> maxY
            else -> anchor?.let { it.y - panel.height / 2 } ?: maxY
        }
        return Point(x.coerceIn(minX, maxX), y.coerceIn(minY, maxY))
    }
}

/** 点击图标时面板先失焦关闭，同一次鼠标抬起不能把它再次打开。 */
internal class TrayToggleGuard(private val clockNanos: () -> Long = System::nanoTime) {
    private var lostFocusAt: Long? = null

    fun lostFocus() { lostFocusAt = clockNanos() }

    fun canOpen(): Boolean {
        val elapsed = lostFocusAt?.let { clockNanos() - it }
        lostFocusAt = null
        return elapsed == null || elapsed >= 300_000_000L
    }
}
