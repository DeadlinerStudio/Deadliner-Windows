package com.deadliner.windows.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.Tokens

// 卡片页面的排布（Mac `Theme/CardLayout.swift`）：灵感页、归档页、习惯页用这里的网格；任务页卡片多，用自己的懒加载网格。

/**
 * 卡片网格（Mac `LazyVGrid(columns: layout.columns, spacing: MiuixCard.gap)`，各列等宽、`alignment = .top`）：按行排，行内顶对齐、
 * 行高取最高的卡，横竖间距 10；最后一行不满时卡片不变宽。一次全部排出，不滚动，放在页面自己的纵向滚动里。
 *
 * @param columns 列数（`CardLayout.columnCount`），小于 1 时按 1。
 * @param key 每项的稳定标识。
 */
@Composable
fun <T> CardGrid(
    items: List<T>,
    columns: Int,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    card: @Composable (T) -> Unit,
) {
    val count = columns.coerceAtLeast(1)
    val gap = Arrangement.spacedBy(Tokens.Card.gap.dp)
    Column(modifier, verticalArrangement = gap) {
        for (row in items.chunked(count)) {
            Row(horizontalArrangement = gap, verticalAlignment = Alignment.Top) {
                for (index in 0 until count) {
                    Box(Modifier.weight(1f)) {
                        row.getOrNull(index)?.let { item -> androidx.compose.runtime.key(key(item)) { card(item) } }
                    }
                }
            }
        }
    }
}

/**
 * 限制内容宽度并在可用空间里居中（Mac `readableWidth(_:)`，CardLayout.swift:49-53）：内容宽 = min([max], 可用宽度)，撑满这个宽度。
 * 页面左右的留白写在它外面：`Modifier.padding(horizontal = 24.dp).readableWidth(layout.maxContentWidth.dp)`。
 */
fun Modifier.readableWidth(max: Dp): Modifier =
    fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max).fillMaxWidth()

/**
 * 整体不透明度（Mac `.opacity(_:)`：整组合成以后再乘，重叠的底色和文字不会互相透出来）。
 *
 * 归档卡片用它，不用 `Modifier.alpha`：后者按边界裁剪，卡片外面的阴影和悬停时的上移会被切掉（08 gaps G1，实测）。
 * 边界外 [bleed] 以内的内容都保留；16 够悬停阴影（半径 7、下移 4）用。外层也不要再 `clip`。
 */
fun Modifier.groupAlpha(alpha: Float, bleed: Dp = 16.dp): Modifier = drawWithContent {
    val outset = bleed.toPx()
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(-outset, -outset, size.width + outset, size.height + outset), Paint().also { it.alpha = alpha })
    drawContent()
    canvas.restore()
}
