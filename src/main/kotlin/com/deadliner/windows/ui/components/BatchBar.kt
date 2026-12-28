package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.LocalPalette

/**
 * 多选时页面底部的批量操作栏外壳（任务页 `Features/Tasks/TaskListView.swift:206-235`、灵感页 `Features/Capture/CaptureView.swift:124-151`
 * 写法相同：`HStack(spacing: 10)` + `.buttonStyle(.borderless)` + 左右 18、高 44、玻璃胶囊；距底 24 由调用处加）。
 * 里面放 [BorderlessButton]、[BatchBarDivider] 等。
 *
 * Windows 的无边框按钮自带左右 8 的悬停底，所以按钮间距取 2、两端内边距取 10：两端文字到胶囊边仍是 18（同 Mac），
 * 文字之间约 18（Mac 10）。无进出动画（Mac 没有给它 transition）。
 */
@Composable
fun BatchBarCapsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .height(44.dp)
            .deadlinerGlass(CircleShape)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 批量栏里的竖分隔线（Mac `Divider().frame(height: 18)`），左右各留 4。 */
@Composable
fun BatchBarDivider() {
    val t = LocalPalette.current
    Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(18.dp).background(t.semantic.separatorColor))
}
