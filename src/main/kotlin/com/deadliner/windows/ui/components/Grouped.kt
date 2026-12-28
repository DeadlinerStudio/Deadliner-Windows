package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.weight

// 卡片页面里的分组块（Mac `Features/Common/CommonControls.swift:3-50`，现在只有归档页的习惯用）。
// 弹窗和设置里的分组表单是另一种样子，用 Sheet.kt 的 GroupedForm / FormGroup。

/**
 * 分组块：圆角 20、`t.groupBg` 底、上下内边距 6，行与行之间没有分隔线；撑满可用宽度。
 * [title] 非空时在块外上方（12 Medium、次要色、左缩进 14、与块隔 6）。里面放 [GroupedRow]。
 */
@Composable
fun GroupedSection(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalPalette.current
    val m = Tokens.Spacing.GroupedSection
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(m.titleSpacing.dp)) {
        if (title != null) {
            // 12 Medium（JSON typography.components."GroupedSection.title"）。
            Text(title, style = DeadlinerType.callout.weight(FontWeight.Medium), color = t.onSurfaceVariant, modifier = Modifier.padding(start = m.titleLeading.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(t.groupBg, RoundedCornerShape(Tokens.Radius.group.dp))
                .padding(vertical = m.contentPaddingVertical.dp),
            content = content,
        )
    }
}

/**
 * 分组块里的一行：可选的圆标（直径 26，[tint] 底、白色图标 13，默认主色）、标题（14，可以换行）、右侧控件 [trailing]
 * （直接是这一行的子项，彼此间距 12）。最小高 44、左右内边距 14。
 */
@Composable
fun GroupedRow(
    title: String,
    icon: ImageVector? = null,
    tint: Color? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val t = LocalPalette.current
    val m = Tokens.Spacing.GroupedRow
    Row(
        modifier.fillMaxWidth().heightIn(min = m.minHeight.dp).padding(horizontal = m.paddingHorizontal.dp),
        horizontalArrangement = Arrangement.spacedBy(m.spacing.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.size(m.iconSize.dp).background(tint ?: t.primary, CircleShape), contentAlignment = Alignment.Center) {
                SymbolIcon(icon, 13f, Color.White)
            }
        }
        // 标题占满剩余宽度；后面的 8 加两侧间距 12，标题到右侧控件最少 32，同 Mac 的 `Spacer(minLength: 8)`。
        Text(title, style = DeadlinerType.body, fontSize = 14.sp, color = t.onSurface, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(m.trailingSpacerMin.dp))
        trailing()
    }
}
