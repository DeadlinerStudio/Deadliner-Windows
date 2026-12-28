package com.deadliner.windows.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.habits.BusyRing

/**
 * 转圈加文字（Mac `ProgressView("加载月份…")`；gaps §1.5、§1.21）。转圈用 03 的 [BusyRing]。
 * - [size] < 32（Mac `.controlSize(.small)`，传 16）：环在左，间距 6，文字 caption；
 * - 32（默认尺寸）：环在上，间距 8，文字 body。
 * 文字都是次要色。居中、最小高度由调用处给（概览的加载块用 `OverviewLoading`）。
 */
@Composable
fun BusyLabel(text: String, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val t = LocalPalette.current
    if (size < 32.dp) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BusyRing(size = size)
            Text(text, style = DeadlinerType.caption, color = t.onSurfaceVariant)
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BusyRing(size = size)
            Text(text, style = DeadlinerType.body, color = t.onSurfaceVariant)
        }
    }
}
