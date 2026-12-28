package com.deadliner.windows.ui.today

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.today.TodayBalance
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.today.TodayStickyColumn

/**
 * 「今天」页的两栏 / 单栏排布（gaps §1.8、N3：一次测量完成的自定义 `Layout`）。只在 `TodayContent` 里用。
 *
 * 为什么不用 Mac 的「量高度 → 改 state → 下一帧生效」（TodayView.swift:318-343）：离屏截图只渲染 2 帧，且换栏时会闪一帧。
 * 这里在一次 measure 里同时量左栏、右栏和 [extras]，当场算出 `TodayBalance.moved`；右栏的 `TodayStickyColumn.shift` 放在
 * placement 阶段、读 [scrollState] 的 `value`（滚动只重新放置，不重新测量、不重组）。
 *
 * - [twoColumns] 为 true（宽度 ≥ `TodayPlan.TWO_COLUMN_WIDTH`，TodayView.swift:319）：左栏 = [main] + 挪过来的 extras 末尾
 *   若干个，右栏宽 `TodayPlan.HABIT_COLUMN_WIDTH`（340）= [sideTop] + 其余 extras；栏内间距 22、两栏间距 28（:320-338）。
 *   右栏跟随滚动（Mac `TodayStickyColumn`），[viewportHeight] 是滚动视口高度，viewportTop 取 0（C14）。
 * - 为 false（:344-348）：[sideTop] → [main] → 全部 extras，间距 22，不平衡、不跟随。
 *
 * **extras 换栏不丢状态**（today-layout §9 末、§16-5 的规避）：[main]、[sideTop] 和每个 extra 在两种排布、两栏之间都在
 * 同一个组合位置（各包一个 `Box`），只换测量宽度和摆放位置，不重建——灵感输入框里没保存的文字、Lifi 的展开状态都留着。
 *
 * **extras 的高度**：每个 extra 的高度取决于它在哪一栏（884 宽和 340 宽折行不同）。一次 measure 里每个子项只能真正测量
 * 一次，所以迭代时用最小固有高度（`minIntrinsicHeight(栏宽)`）预估：先按现在的位置算 `moved`，变了就按新位置的高度再算，
 * 最多 [MAX_BALANCE_PASSES] 次（等于把 Mac 连续触发的 `onChange` 压进一帧；margin 60 防抖），定下来后每个 extra 按所在栏的
 * 宽度真正测量一次。extras 应当支持固有尺寸（Column / Row / Text 组成的卡片都可以）；不支持时（如含 `BoxWithConstraints`）
 * 退回上一次在那一栏实测的高度。结果存在 [state] 里，作为下一次的 `current`（Mac `movedExtras`）。
 *
 * **跟随的 `top`**：右栏未偏移时的顶边在滚动视口里的 y（Mac 在 offset 外面量的 `frame(in: .named("today.scroll")).minY`）
 * = 本布局在父布局内容区里的位置 + [contentTop]（父布局内容区顶边到滚动内容顶边的距离，即父布局的上内边距）
 * − `scrollState.value`。前两项与滚动无关，所以只要读 `value` 就能在滚动时当帧算出偏移，不会晚一帧。
 */
@Composable
fun TodayColumns(
    twoColumns: Boolean,
    scrollState: ScrollState,
    viewportHeight: Dp,
    main: @Composable () -> Unit,
    sideTop: @Composable () -> Unit,
    extras: List<@Composable () -> Unit>,
    modifier: Modifier = Modifier,
    contentTop: Dp = 0.dp,
    state: TodayColumnsState = remember { TodayColumnsState() },
) {
    Layout(
        content = {
            Box { main() }
            Box { sideTop() }
            extras.forEach { extra -> Box { extra() } }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = TodayBalance.GAP.dp.roundToPx()
        val count = measurables.size - 2
        val extraMeasurables = measurables.drop(2)
        if (!twoColumns) {
            val fixed = Constraints.fixedWidth(width)
            val placeables = listOf(measurables[1].measure(fixed), measurables[0].measure(fixed)) + extraMeasurables.map { it.measure(fixed) }
            val height = placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)
            return@Layout layout(width, height) {
                var y = 0
                placeables.forEach {
                    it.place(0, y)
                    y += it.height + gap
                }
            }
        }

        val sideWidth = TodayPlan.HABIT_COLUMN_WIDTH.dp.roundToPx().coerceAtMost(width)
        val columnGap = COLUMN_SPACING.roundToPx()
        val leftWidth = (width - columnGap - sideWidth).coerceAtLeast(0)
        val mainPlaceable = measurables[0].measure(Constraints.fixedWidth(leftWidth))
        val sidePlaceable = measurables[1].measure(Constraints.fixedWidth(sideWidth))
        val mainHeight = mainPlaceable.height.toDp().value
        val sideHeight = sidePlaceable.height.toDp().value

        /** extra [index] 在左栏（[left]）或右栏时的预估高度（dp）。 */
        fun estimate(index: Int, left: Boolean): Float {
            val columnWidth = if (left) leftWidth else sideWidth
            val px = intrinsicHeight(extraMeasurables[index], columnWidth) ?: state.measuredHeight(index, left) ?: 0
            return px.toDp().value
        }

        var moved = state.moved.coerceIn(0, count)
        var passes = 0
        while (passes++ < MAX_BALANCE_PASSES) {
            val heights = (0 until count).map { estimate(it, left = it >= count - moved) }
            val next = TodayBalance.moved(moved, mainHeight, sideHeight, heights)
            if (next == moved) break
            moved = next
        }
        state.moved = moved

        val extraPlaceables: List<Placeable> = extraMeasurables.mapIndexed { index, measurable ->
            val left = index >= count - moved
            measurable.measure(Constraints.fixedWidth(if (left) leftWidth else sideWidth)).also {
                state.record(index, left, it.height)
            }
        }
        val kept = extraPlaceables.take(count - moved)
        val movedPlaceables = extraPlaceables.drop(count - moved)
        val leftHeight = mainPlaceable.height + movedPlaceables.sumOf { gap + it.height }
        val rightHeight = sidePlaceable.height + kept.sumOf { gap + it.height }
        val contentTopPx = contentTop.toPx()
        layout(width, maxOf(leftHeight, rightHeight)) {
            // 先读滚动位置：placement 依赖它，滚动时只重新执行这一段。
            val scroll = scrollState.value
            mainPlaceable.place(0, 0)
            var leftY = mainPlaceable.height
            movedPlaceables.forEach {
                it.place(0, leftY + gap)
                leftY += gap + it.height
            }
            val own = coordinates
            val parent = own?.takeIf { it.isAttached }?.parentLayoutCoordinates
            val shift = if (own != null && parent != null && parent.isAttached) {
                val rest = parent.localPositionOf(own, Offset.Zero).y + contentTopPx
                TodayStickyColumn.shift(
                    top = (rest - scroll).toDp().value,
                    height = rightHeight.toDp().value,
                    containerHeight = leftHeight.toDp().value,
                    viewportTop = 0f,
                    viewportHeight = viewportHeight.value,
                ).dp.roundToPx()
            } else {
                0
            }
            state.shift = shift
            val x = leftWidth + columnGap
            sidePlaceable.place(x, shift)
            var rightY = sidePlaceable.height
            kept.forEach {
                it.place(x, shift + rightY + gap)
                rightY += gap + it.height
            }
        }
    }
}

/**
 * [TodayColumns] 跨帧保留的结果：挪到左栏的 extras 个数（Mac `movedExtras`，下一次平衡的 `current`）、
 * 每个 extra 在两栏各自最近一次的实测高度（固有尺寸不可用时的后备），以及右栏当前的跟随偏移（px，测试用）。
 * 只在布局阶段（UI 线程）读写，不是快照状态：它们只是上一次布局的结果，变化本身不需要触发重组或重新布局。
 */
@Stable
class TodayColumnsState {
    /** 右栏末尾有几个 extras 放在左栏底部。 */
    var moved: Int = 0
        internal set

    /** 右栏现在往下移了多少（px）。 */
    var shift: Int = 0
        internal set

    private val heights = HashMap<Int, Int>()

    internal fun measuredHeight(index: Int, left: Boolean): Int? = heights[index * 2 + if (left) 1 else 0]

    internal fun record(index: Int, left: Boolean, height: Int) {
        heights[index * 2 + if (left) 1 else 0] = height
    }
}

/** 两栏之间的间距（TodayView.swift:320）。 */
private val COLUMN_SPACING = 28.dp

/** 一次测量内平衡的最多轮数（gaps §1.8）。 */
private const val MAX_BALANCE_PASSES = 3

/** 子项在 [width] 宽时的最小固有高度；子项不支持固有尺寸（如 SubcomposeLayout）时为 null。 */
private fun intrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int? =
    try {
        measurable.minIntrinsicHeight(width)
    } catch (_: IllegalStateException) {
        null
    }
