package com.deadliner.windows.today

import kotlin.math.abs

/**
 * 「今天」页两栏的平衡（Mac `TodayBalance`，`Features/Today/TodayLayout.swift:3-28`）：任务固定在左栏，日程、习惯固定在右栏；
 * 只有灵感与 Lifi（附加内容，放在哪一栏都不影响阅读顺序）会在右栏明显更长时，从末尾开始挪到左栏底部。
 */
object TodayBalance {
    /** 右栏比左栏长出这么多才开始挪。 */
    const val THRESHOLD = 120f

    /** 防抖：换一种放法要让两栏的差距至少缩小这么多，避免内容稍有变化就来回跳。 */
    const val MARGIN = 60f

    /** 模块之间的间距（Mac 两栏的 `spacing: 22`）。 */
    const val GAP = 22f

    /**
     * 右栏末尾有几个模块放到左栏底部。[main]、[side] 是两栏各自固定内容的高度，[extras] 是右栏末尾可以挪动的模块
     * （灵感、Lifi）按顺序的高度，[current] 是现在挪过去的个数。
     */
    fun moved(current: Int, main: Float, side: Float, extras: List<Float>, gap: Float = GAP): Int {
        if (main <= 0 || extras.isEmpty()) return 0
        fun difference(count: Int): Float {
            val split = extras.size - count
            val kept = extras.subList(0, split).fold(0f) { acc, h -> acc + gap + h }
            val moved = extras.subList(split, extras.size).fold(0f) { acc, h -> acc + gap + h }
            return (main + moved) - (side + kept) // 正数：左栏更长
        }
        val clamped = minOf(current, extras.size)
        // Swift `min(by:)`：并列时取第一个。
        val best = (0..extras.size).minByOrNull { abs(difference(it)) } ?: 0
        if (best == clamped || abs(difference(best)) + MARGIN >= abs(difference(clamped))) return clamped
        // 从不挪开始挪，要右栏确实明显更长。
        if (clamped == 0 && difference(0) > -THRESHOLD) return 0
        return best
    }
}

/**
 * 右栏随页面滚动保持可见（Mac `TodayStickyColumn`，`TodayLayout.swift:30-64`，参照 X 的右栏）：比可见区域矮时，
 * 滚过去后贴在顶部；比可见区域高时，先跟着页面滚，底部露出来后贴在底部。只在左栏更长时移动，不会超出左栏的底部。
 */
object TodayStickyColumn {
    const val SPACING = 16f

    /**
     * 右栏应该往下移多少。[top] 是右栏原本的顶部在滚动区域中的位置（往下滚时变成负数），[height] 是右栏高度，
     * [containerHeight] 是左栏高度，[viewportTop] 是顶部被遮住的高度（Windows 页头不盖住内容，为 0），
     * [viewportHeight] 是整个滚动区域的高度。
     */
    fun shift(top: Float, height: Float, containerHeight: Float, viewportTop: Float, viewportHeight: Float, spacing: Float = SPACING): Float {
        val room = containerHeight - height
        if (room <= 1 || height <= 0) return 0f
        val visible = viewportHeight - viewportTop
        val wanted = if (height + spacing * 2 <= visible) {
            viewportTop + spacing - top // 放得下：贴在顶部
        } else {
            viewportHeight - spacing - height - top // 放不下：底部露出来后贴在底部
        }
        return minOf(maxOf(0f, wanted), room)
    }
}
