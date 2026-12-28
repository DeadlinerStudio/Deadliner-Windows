package com.deadliner.windows.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.DisplayScaled
import com.deadliner.windows.ui.components.LocalDisplayScaleFactor
import com.deadliner.windows.ui.components.TopAtmosphere

/** 页面头部条的尺寸（参考图 `window-tasks-*` 实测：工具栏高 52，左右 20 / 8）。 */
object PageHeaderMetrics {
    val height = 52.dp
    val paddingStart = 20.dp
    val paddingEnd = 8.dp

    /** 右侧命令组之间的间距。 */
    val groupSpacing = 8.dp
}

/**
 * 窗口里的两条系统发丝线（Mac 由 AppKit 画：工具栏底边的分隔线、`NavigationSplitView` 的分栏线），都是 1 个物理像素
 * （2 倍图里 1 px，即 0.5pt；Windows 100% 缩放时 1 px）。2026-12-09 量参考图 `window-tasks-*`、`window-today-*`、
 * `window-habits-*`（2x，Display P3 原值，灰色在 sRGB 下相同）：
 * - 工具栏分隔线在第 104 行（52.0–52.5pt，紧贴工具栏下方、压在页面内容上），半透明：浅色约 10% 黑（各列 9.3%–10.8%，
 *   与 `separatorColor` 浅色 #0000001A 相同），深色约 7% 白（6.4%–8.0%，比 `separatorColor` 深色的 12% 暗）；
 * - 分栏线在第 420 列（210.0–210.5pt，紧贴侧栏右边缘、在页面一侧），不透明：浅色 #C9C9C9、深色 #0D0D0D，
 *   下面是氛围光还是白底都不变。第 419 列是侧栏自己的边（工具栏高度内浅色 #DEDEDE、深色 #3C3C3C，再往下在侧栏的
 *   离屏缺陷区里），不画。
 */
object WindowHairlines {
    fun toolbarSeparator(isDark: Boolean): Color = if (isDark) Color(0x12FFFFFF) else Color(0x1A000000)

    fun splitDivider(isDark: Boolean): Color = if (isDark) Color(0xFF0D0D0D) else Color(0xFFC9C9C9)

    /** 1 个物理像素的宽度。 */
    @Composable
    fun thickness(): Dp = with(LocalDensity.current) { 1.toDp() }
}

/**
 * 氛围光的几何起点到页面左边缘的距离（窗口 Density 下的 dp，不乘「显示大小」系数）：主窗口里 = 侧栏宽度，侧栏收起或
 * 不在主窗口里（截图、其它窗口）时为 0。
 *
 * Mac 的氛围光 `.ignoresSafeArea(edges: [.top, .leading])` + `backgroundExtensionEffect()`（`Theme/TopAtmosphere.swift:73-79`），
 * 视图横跨整个窗口，光斑圆心 `UnitPoint(0.15, 0)` / `(0.85, 0.1)` 是**窗口宽度**的比例。Windows 侧栏不透明、光不画到侧栏下面
 * （02 的决定），但光斑仍按窗口坐标排：[PageScaffold] 把氛围光加宽这么多、向左移这么多，再裁掉侧栏那一段。
 * 2026-12-09 量 `window-today-light`（1280 宽、侧栏 210）：按页面宽度排时左光斑圆心在 x≈371，Mac 在 ≈192。
 */
val LocalAtmosphereLeadingInset = compositionLocalOf { 0.dp }

/**
 * 页面骨架：头部条（[header]，不随「显示大小」缩放，对应 Mac 的系统工具栏）+ 主体（[content]，随「显示大小」缩放，
 * Mac `App/DeadlinerApp.swift:332` 的 `.displayScaled()` 只作用于 detail 内容）。
 *
 * [atmosphereTone] 非空时在最底层铺顶部氛围光：从页面顶边起（头部条下面也有，Mac `ignoresSafeArea(.top)`），
 * 高度随显示大小缩放；横向按窗口坐标排（[LocalAtmosphereLeadingInset]，侧栏那一段裁掉）。底色为 `t.pageBg`。主体裁剪在头部条以下；页面自己的底部浮层（批量操作栏、提示胶囊）放在 [content] 里。
 *
 * [header] 为 null 时没有头部条，主体从页面顶边开始（05：参考图 `desktop-*` 是无边框窗口，没有工具栏，氛围光同样从 y = 0 开始）。
 */
@Composable
fun PageScaffold(
    header: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    atmosphereTone: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val t = LocalPalette.current
    val factor = LocalDisplayScaleFactor.current
    Box(modifier.fillMaxSize().background(t.pageBg)) {
        if (atmosphereTone != null) {
            val inset = LocalAtmosphereLeadingInset.current
            Box(
                Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                    val insetPx = inset.roundToPx()
                    val width = constraints.maxWidth + insetPx
                    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(-insetPx, 0) }
                },
            ) {
                DisplayScaled(factor) { TopAtmosphere(atmosphereTone) }
            }
        }
        Column(Modifier.fillMaxSize()) {
            // 头部条画在主体之后：它的分隔线压在主体顶边上，内容滚到下面时仍在最上面（Mac 工具栏的分隔线同样在内容之上）。
            if (header != null) Box(Modifier.zIndex(1f)) { header() }
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                DisplayScaled(factor) {
                    Box(Modifier.fillMaxSize(), content = content)
                }
            }
        }
    }
}

/**
 * 页面头部条（Mac 工具栏的位置与内容；外观按 Windows 11 命令栏，汇总决定）：高 52，左侧标题 + 副标题，
 * 右侧 [trailing]（命令栏按钮、菜单按钮、搜索框，组间距 8）。底色透明（氛围光透出来）。
 * 分隔线是 1 个物理像素的发丝线（[WindowHairlines.toolbarSeparator]），画在 52 高的框外、紧贴下方（Mac 第 104 行，
 * 即 52.0–52.5pt），压在 [PageScaffold] 主体的顶边上，不占高度。
 *
 * 标题、副标题照 Mac 工具栏（`navigationTitle` / `navigationSubtitle`，由 AppKit 画）的实测：
 * - 标题 headline 13 Bold，副标题 11pt 常规（AppKit 窗口副标题的字号，不是 caption 10：参考图 `window-tasks-*` 里
 *   「5 个任务」墨迹宽 41pt、「5 tasks」36pt，与 CoreText 11pt 的 41.35 / 36.2 一致，10pt 只有 37.7 / 33.3）；
 * - 两行固定行高 16 + 14、间距 0（Mac 标题墨迹顶到副标题墨迹顶 15.5pt），整组在 52 高里居中（Mac 右侧分段控件
 *   中心在 26，参考图 2x 的 17–87）。
 * 2026-12-09 实测（2x）：标题墨迹顶 zh 26 / en 28（Mac 27 / 28），副标题 zh 58 / en 60（Mac 58 / 59）。
 * 固定行高后中文回退字体不再撑高行框，中英文两行的位置一致。
 *
 * [center]（Mac 工具栏的 `.principal`，概览页的分区切换）：按整条头部条的宽度、高度居中，与标题、[trailing] 的排布互不影响；
 * 窗口太窄时会与标题重叠（画在标题下面），由调用方保证放得下。
 *
 * [leading]（07：设置页里打开一个分类后的返回按钮，28×28）：标题左边，与标题间隔 8。
 */
@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    center: (@Composable () -> Unit)? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val t = LocalPalette.current
    val separator = WindowHairlines.toolbarSeparator(t.isDark)
    Box(
        modifier
            .fillMaxWidth()
            .height(PageHeaderMetrics.height)
            .drawWithContent {
                drawContent()
                drawRect(separator, topLeft = Offset(0f, size.height), size = Size(size.width, 1f))
            },
    ) {
        if (center != null) Box(Modifier.align(Alignment.Center)) { center() }
        Row(
            Modifier.fillMaxSize().padding(start = PageHeaderMetrics.paddingStart, end = PageHeaderMetrics.paddingEnd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = DeadlinerType.headline.withLineHeight(DeadlinerType.headlineLineHeight),
                    color = t.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = DeadlinerType.subheadline.withLineHeight(DeadlinerType.subheadlineLineHeight),
                        color = t.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(PageHeaderMetrics.groupSpacing),
                verticalAlignment = Alignment.CenterVertically,
                content = trailing,
            )
        }
    }
}
