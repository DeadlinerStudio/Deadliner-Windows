package com.deadliner.windows.ui.share.stats

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.swiftRound
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.i18n.trGrouped
import com.deadliner.windows.share.renderComposablePng
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.FocusSlice
import com.deadliner.windows.stores.OverviewFormats
import com.deadliner.windows.stores.StatsShareData
import com.deadliner.windows.stores.StatsShareItem
import com.deadliner.windows.stores.StatsShareLayout
import com.deadliner.windows.stores.StatsShareMetric
import com.deadliner.windows.stores.StatsShareOptions
import com.deadliner.windows.stores.StatsSharePalette
import com.deadliner.windows.stores.StatsShareSection
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.theme.AppIcon
import com.deadliner.windows.theme.LocalPlatformFonts
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.ui.components.softShadow
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** 分享卡片的尺寸（Mac StatsShareCard.swift:15-20）。 */
object StatsShareCardMetrics {
    const val WIDTH = 360

    /** 导出倍率：宽 1080 像素。 */
    const val EXPORT_SCALE = 3f

    internal val padding = 24.dp

    /** 票据：纸条离卡片边缘的距离、纸条里的边距、锯齿高。 */
    internal val slipInset = 14.dp
    internal val slipPadding = 18.dp
    internal val slipTooth = 5.dp

    internal fun contentWidth(style: StatsShareStyle): Dp =
        if (style == StatsShareStyle.RECEIPT) WIDTH.dp - (slipInset + slipPadding) * 2 else WIDTH.dp - padding * 2

    /** 格子、色块的圆角（StatsShareStyle.swift:67-75）。 */
    internal fun corner(style: StatsShareStyle): Dp = when (style) {
        StatsShareStyle.CARDS -> 14.dp
        StatsShareStyle.MINIMAL -> 3.dp
        StatsShareStyle.EDITORIAL -> 0.dp
        StatsShareStyle.RECEIPT -> 2.dp
    }
}

/**
 * 任务统计分享卡片（Mac `StatsShareCard`，StatsShareCard.swift；stats-share §6）：宽 360，高由 [layout] 决定（长图随内容），
 * 预览、风格缩略图、导出、截图共用。只读 `palette.theme` 和 `LocalPlatformFonts`，不读 `LocalPalette`，所以能单独离屏渲染。
 * [natural] 为 true 时不固定高度（测试量内容本来需要多高）。长图放进更高的等高行（`modifier.fillMaxHeight()`）时页脚贴底。
 */
@Composable
fun StatsShareCard(
    data: StatsShareData,
    layout: StatsShareLayout,
    style: StatsShareStyle,
    palette: StatsSharePalette,
    options: StatsShareOptions,
    modifier: Modifier = Modifier,
    natural: Boolean = false,
) {
    val card = CardScope(data, layout, style, palette, options, LocalPlatformFonts.current.forStyle(style))
    val fixedHeight = if (natural) null else layout.height?.dp
    Box(
        modifier
            .width(StatsShareCardMetrics.WIDTH.dp)
            .then(if (fixedHeight != null) Modifier.height(fixedHeight) else Modifier)
            .clipToBounds(),
        propagateMinConstraints = true,
    ) {
        StatsShareBackground(palette, Modifier.matchParentSize())
        if (style == StatsShareStyle.RECEIPT) {
            val shadow = if (palette == StatsSharePalette.VIVID) 0f else if (palette.isDark) 0.4f else 0.12f
            Box(
                Modifier
                    .padding(StatsShareCardMetrics.slipInset)
                    .softShadow(ReceiptSlip, Color.Black.copy(alpha = shadow), radius = 10.dp, y = 4.dp)
                    .background(card.th.surface, ReceiptSlip)
                    .padding(StatsShareCardMetrics.slipPadding, StatsShareCardMetrics.slipPadding + StatsShareCardMetrics.slipTooth),
                propagateMinConstraints = true,
            ) { card.Stack() }
        } else {
            Box(Modifier.padding(StatsShareCardMetrics.padding), propagateMinConstraints = true) { card.Stack() }
        }
    }
}

/** 卡片画成 PNG（Mac `StatsShareExport.png`，StatsShareSheet.swift:257-263）；失败返回 null，界面显示「无法生成图片」。 */
fun statsShareCardPng(
    data: StatsShareData,
    layout: StatsShareLayout,
    style: StatsShareStyle,
    palette: StatsSharePalette,
    options: StatsShareOptions,
    scale: Float = StatsShareCardMetrics.EXPORT_SCALE,
): ByteArray? = renderComposablePng(StatsShareCardMetrics.WIDTH, scale, layout.height) {
    StatsShareCard(data, layout, style, palette, options)
}

/** 一张卡片的内容与样式；各部分是它的方法，写法与 Mac 的 `private var` 一一对应。 */
private class CardScope(
    private val data: StatsShareData,
    private val layout: StatsShareLayout,
    private val style: StatsShareStyle,
    private val palette: StatsSharePalette,
    private val options: StatsShareOptions,
    private val family: androidx.compose.ui.text.font.FontFamily,
) {
    val th: StatsShareTheme = palette.theme
    private val english = Strings.language.isEnglish
    private val contentWidth = StatsShareCardMetrics.contentWidth(style)
    private val corner = StatsShareCardMetrics.corner(style)

    /** 英文标题较长，格子里给标题留两行。 */
    private val titleLines = if (english) 2 else 1

    private val blockGap: Dp = when (layout) {
        StatsShareLayout.SUMMARY -> if (style == StatsShareStyle.RECEIPT) 12.dp else 16.dp
        StatsShareLayout.ACTIVITY -> 12.dp
        StatsShareLayout.REPORT -> if (style == StatsShareStyle.RECEIPT) 18.dp else 22.dp
    }

    private val metrics = StatsShareMetric.metrics(data, layout, options)

    // region 字体与线条

    private fun font(size: Float, weight: FontWeight = FontWeight.Normal, italic: Boolean = false, tracking: Float = 0f) =
        ShareFont(family, style == StatsShareStyle.EDITORIAL, size, weight, italic, tracking)

    private val hairlineColor = th.text.opacity(if (palette.isDark) 0.2f else 0.14f)
    private val editorialRule = 1.5.dp

    @Composable
    private fun Hairline() = Line(0.5.dp, hairlineColor)

    @Composable
    private fun Rule(height: Dp, modifier: Modifier = Modifier) = Line(height, th.text.opacity(0.85f), modifier)

    @Composable
    private fun Line(height: Dp, color: Color, modifier: Modifier = Modifier) = Spacer(modifier.fillMaxWidth().height(height).background(color))

    @Composable
    private fun Dashed() {
        val color = th.secondary.opacity(0.8f)
        Spacer(
            Modifier.fillMaxWidth().height(1.dp).drawBehind {
                drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            },
        )
    }

    /** 「Deadliner · 任务统计」，不显示应用名称时只有「任务统计」。 */
    private val masthead = if (options.brand) "Deadliner · " + tr("任务统计") else tr("任务统计")

    // endregion

    /** 各部分都按本来的高度画，多出来的空间留在页脚上面；放不下时从下面溢出（不压缩），由卡片边缘裁掉。 */
    @Composable
    fun Stack() {
        val hasFooter = hasFooter
        Layout(
            content = {
                Box(Modifier.layoutId("header")) { Header() }
                Box(Modifier.layoutId("main")) { Main() }
                if (hasFooter) Box(Modifier.layoutId("footer")) { Footer() }
            },
        ) { measurables, constraints ->
            val loose = Constraints(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)
            val header = measurables[0].measure(loose)
            val main = measurables[1].measure(loose)
            val footer = measurables.getOrNull(2)?.measure(loose)
            val gap = blockGap.roundToPx()
            val needed = header.height + gap + main.height + if (footer != null) gap + footer.height else 0
            val height = needed.coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(constraints.maxWidth, height) {
                header.place(0, 0)
                main.place(0, header.height + gap)
                footer?.place(0, maxOf(needed, height) - footer.height)
            }
        }
    }

    @Composable
    private fun Main() = Column(verticalArrangement = Arrangement.spacedBy(blockGap)) {
        when (layout) {
            StatsShareLayout.SUMMARY -> {
                Hero()
                MetricsBlock()
            }
            StatsShareLayout.ACTIVITY -> {
                InlineHero()
                StatsShareActivity(data, style, th, contentWidth, roomy = true)
                MetricsBlock()
            }
            StatsShareLayout.REPORT -> {
                Hero()
                MetricsBlock()
                for (section in sections()) when (section) {
                    StatsShareSection.ACTIVITY -> Section(section.title, activityDetail()) { StatsShareActivity(data, style, th, contentWidth) }
                    StatsShareSection.FOCUS_CATEGORIES -> FocusSection()
                    StatsShareSection.TIMING -> TimingSection()
                    StatsShareSection.PERIODS -> PeriodsSection()
                }
            }
        }
    }

    // region 标题与页脚

    @Composable
    private fun Header() {
        val summary = layout == StatsShareLayout.SUMMARY
        when (style) {
            StatsShareStyle.CARDS -> Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f).padding(end = if (options.brand) 20.dp else 10.dp), Arrangement.spacedBy(3.dp)) {
                    ShareText(data.title, font(if (summary) 28f else 26f, FontWeight.Bold), th.text, minScale = 0.6f)
                    if (options.span) SpanText(font(12f))
                }
                // Mac `Image(nsImage: NSApp.applicationIconImage)` 在 30×30 的框里（StatsShareCard.swift:119-120）：macOS 画应用图标时
                // 四周留透明边，看得到的图标约 24pt。这里的 PNG 是满幅的，按同样的比例缩进居中。
                if (options.brand) Box(Modifier.size(30.dp).testTag(StatsShareCardTags.BRAND_FRAME), contentAlignment = Alignment.Center) {
                    Image(AppIcon.bitmap, null, Modifier.size(30.dp * AppIcon.MAC_ICON_BODY).testTag(StatsShareCardTags.BRAND_ICON),
                        filterQuality = FilterQuality.High)
                }
            }
            StatsShareStyle.MINIMAL -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                ShareText(data.title, font(if (summary) 30f else 28f, FontWeight.Light), th.text, minScale = 0.6f)
                if (options.span) SpanText(font(11f))
            }
            StatsShareStyle.EDITORIAL -> Column {
                Row(Modifier.fillMaxWidth()) {
                    ShareText(masthead.uppercase(Locale.ROOT), font(9.5f, FontWeight.SemiBold, tracking = 1.4f), th.text, Modifier.alignByBaseline())
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f).alignByBaseline(), Alignment.TopEnd) { if (options.span) SpanText(font(10f, italic = true)) }
                }
                Rule(editorialRule, Modifier.padding(top = 5.dp))
                ShareText(data.title, font(if (summary) 30f else 27f, FontWeight.Bold), th.text, Modifier.padding(top = 8.dp), minScale = 0.6f)
            }
            StatsShareStyle.RECEIPT -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                ShareText(masthead.uppercase(Locale.ROOT), font(11f, FontWeight.Bold, tracking = 1.2f), th.text, minScale = 0.7f)
                Dashed()
                ShareText(data.title, font(18f, FontWeight.Bold), th.text, minScale = 0.6f)
                if (options.span) SpanText(font(10f))
            }
        }
    }

    @Composable
    private fun SpanText(font: ShareFont) = ShareText(data.span, font, th.secondary, minScale = 0.7f)

    /** 卡片、极简的页脚总有「任务统计」；杂志、票据的标题里已经有了，页脚只放生成日期。 */
    private val hasFooter = style == StatsShareStyle.CARDS || style == StatsShareStyle.MINIMAL || options.generated

    @Composable
    private fun Footer() {
        when (style) {
            StatsShareStyle.CARDS, StatsShareStyle.MINIMAL -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (style == StatsShareStyle.MINIMAL) Hairline()
                Row(Modifier.fillMaxWidth()) {
                    ShareText(masthead, font(10f), th.secondary, Modifier.alignByBaseline())
                    Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                    if (options.generated) ShareText(data.generated, font(10f), th.secondary, Modifier.alignByBaseline())
                }
            }
            StatsShareStyle.EDITORIAL -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Rule(0.75.dp)
                ShareText(data.generated, font(10f, italic = true), th.secondary)
            }
            StatsShareStyle.RECEIPT -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Dashed()
                ShareText(data.generated, font(10f), th.secondary)
            }
        }
    }

    // endregion

    // region 主数字

    private val rateText = OverviewFormats.percent(data.completionRate)
    private val rate = (data.completionRate / 100).coerceIn(0.0, 1.0).toFloat()

    /** 完成的任务与完成率（概要、长图）。 */
    @Composable
    private fun Hero() {
        val size = if (layout == StatsShareLayout.SUMMARY) (if (english) 50f else 56f) else 58f
        val completed = "${data.completed}"
        when (style) {
            StatsShareStyle.CARDS -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 28.dp), Arrangement.spacedBy(2.dp)) {
                    ShareText(completed, font(size, FontWeight.Bold), th.accent, minScale = 0.5f)
                    ShareText(tr("完成的任务"), font(13f, FontWeight.Medium), th.secondary)
                }
                Ring(size * 1.45f)
            }
            StatsShareStyle.MINIMAL -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Row(Modifier.weight(1f).alignBy(LastBaseline), Arrangement.spacedBy(8.dp)) {
                        ShareText(completed, font(size + 4, FontWeight.Thin), th.accent, Modifier.weight(1f, fill = false).alignBy(LastBaseline), minScale = 0.5f)
                        ShareText(tr("完成的任务"), font(12f), th.secondary, Modifier.alignBy(LastBaseline))
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.alignBy(LastBaseline), horizontalAlignment = Alignment.End) {
                        ShareText(rateText, font(size * 0.45f, FontWeight.Light), th.text)
                        ShareText(tr("完成率"), font(10f), th.secondary)
                    }
                }
                val (track, accent, rate) = Triple(th.track, th.accent, rate)
                Spacer(
                    Modifier.fillMaxWidth().height(3.dp).drawBehind {
                        drawRect(track)
                        drawRect(accent, size = Size(this.size.width * rate, this.size.height))
                    },
                )
            }
            StatsShareStyle.EDITORIAL -> Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f, fill = false)) {
                    ShareText(completed, font(size, FontWeight.Bold), th.accent, minScale = 0.5f)
                    ShareText(tr("完成的任务"), font(12f, italic = true), th.secondary)
                }
                Spacer(Modifier.padding(vertical = 6.dp).width(0.75.dp).fillMaxHeight().background(th.text.opacity(0.35f)))
                Column {
                    ShareText(rateText, font(size * 0.5f, FontWeight.Bold), th.text)
                    ShareText(tr("完成率"), font(12f, italic = true), th.secondary)
                }
            }
            StatsShareStyle.RECEIPT -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
                ShareText(completed, font(size * 0.75f, FontWeight.Bold), th.text, minScale = 0.5f)
                ShareText(tr("完成的任务"), font(10.5f), th.secondary)
                // 勾选了「完成率」时下面的清单里已经有，不重复。
                if (metrics.none { it.item == StatsShareItem.COMPLETION_RATE }) {
                    LeaderRow(tr("完成率"), rateText, 12f, Modifier.padding(top = 8.dp))
                }
            }
        }
    }

    /** 一行的完成数与完成率（活动排版，留出空间给完成活动）。 */
    @Composable
    private fun InlineHero() {
        val number = when (style) {
            StatsShareStyle.CARDS, StatsShareStyle.EDITORIAL -> font(30f, FontWeight.Bold)
            StatsShareStyle.MINIMAL -> font(32f, FontWeight.Thin)
            StatsShareStyle.RECEIPT -> font(24f, FontWeight.Bold)
        }
        val label = when (style) {
            StatsShareStyle.EDITORIAL -> font(12f, italic = true)
            StatsShareStyle.CARDS -> font(13f, FontWeight.Medium)
            else -> font(12f)
        }
        // 两个数字保持原字号，剩余宽度按标签原宽分配。若总让完成率标签占足原宽，
        // 英文的四位数完成量会把左侧 Tasks completed 挤出省略号。
        Layout(content = {
            ShareText("${data.completed}", number, if (style == StatsShareStyle.RECEIPT) th.text else th.accent)
            ShareText(tr("完成的任务"), label, th.secondary, minScale = 0.7f)
            ShareText(rateText, font(20f, if (style == StatsShareStyle.MINIMAL) FontWeight.Light else FontWeight.Bold), th.text)
            ShareText(tr("完成率"), label, th.secondary, minScale = 0.7f)
        }) { children, constraints ->
            val completed = children[0].measure(Constraints())
            val rate = children[2].measure(Constraints())
            val gap = 6.dp.roundToPx()
            val available = (constraints.maxWidth - completed.width - rate.width - 3 * gap - 8.dp.roundToPx()).coerceAtLeast(0)
            val left = children[1].maxIntrinsicWidth(Constraints.Infinity)
            val right = children[3].maxIntrinsicWidth(Constraints.Infinity)
            val share = (available * (left.toFloat() / (left + right).coerceAtLeast(1))).roundToInt()
            val countLabel = children[1].measure(Constraints(maxWidth = share))
            val rateLabel = children[3].measure(Constraints(maxWidth = available - share))
            val parts = listOf(completed, countLabel, rate, rateLabel)
            val baseline = parts.maxOf { it[FirstBaseline] }
            val height = baseline + parts.maxOf { it.height - it[FirstBaseline] }
            layout(constraints.maxWidth, height) {
                completed.place(0, baseline - completed[FirstBaseline])
                countLabel.place(completed.width + gap, baseline - countLabel[FirstBaseline])
                rate.place(constraints.maxWidth - rateLabel.width - gap - rate.width, baseline - rate[FirstBaseline])
                rateLabel.place(constraints.maxWidth - rateLabel.width, baseline - rateLabel[FirstBaseline])
            }
        }
    }

    /** 完成率圆环：描边以圆为中线，向外凸出半个线宽（SwiftUI `Circle().stroke`）。 */
    @Composable
    private fun Ring(diameter: Float) {
        val (track, accent, rate) = Triple(th.track, th.accent, rate)
        Box(
            Modifier.size(diameter.dp).drawBehind {
                val width = 9.dp.toPx()
                drawCircle(track, radius = size.minDimension / 2, style = Stroke(width))
                // 0 时不画：圆头的 0 度弧会画出一个点，SwiftUI 的 `trim(0, 0)` 什么也没有。
                if (rate > 0f) drawArc(accent, -90f, 360f * rate, useCenter = false, style = Stroke(width, cap = StrokeCap.Round))
            },
            Alignment.Center,
        ) {
            Column(Modifier.widthIn(max = (diameter - 20).dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ShareText(rateText, font(diameter * 0.22f, FontWeight.Bold), th.text)
                ShareText(tr("完成率"), font(10f), th.secondary, minScale = 0.5f)
            }
        }
    }

    // endregion

    // region 数字

    @Composable
    private fun MetricsBlock() {
        if (metrics.isEmpty()) return
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.End) {
            when (style) {
                StatsShareStyle.CARDS -> Tiles()
                StatsShareStyle.MINIMAL -> HairlineGrid()
                StatsShareStyle.EDITORIAL -> if (layout == StatsShareLayout.REPORT) LeaderList() else StatBox()
                StatsShareStyle.RECEIPT -> LeaderList()
            }
            // 差值只写「+9%」，在下面说明是和哪段时间比。
            val label = data.comparisonLabel
            if (label != null && metrics.any { it.delta != null }) ShareText("± $label", font(9.5f), th.secondary)
        }
    }

    /** 每行 3 个，最后一行用空位补齐，让格子一样宽。 */
    private fun rows(): List<List<StatsShareMetric?>> = metrics.chunked(COLUMNS).map { row -> row + List(COLUMNS - row.size) { null } }

    private val hasNote = metrics.any { it.note != null }

    @Composable
    private fun ValueLine(metric: StatsShareMetric, size: Float, weight: FontWeight, modifier: Modifier = Modifier) {
        Row(modifier) {
            ShareText(
                metric.value, font(size, weight), if (metric.negative) th.negative else th.text,
                Modifier.weight(1f, fill = false).alignByBaseline(), minScale = 0.5f,
            )
            if (metric.delta != null) {
                Spacer(Modifier.width(3.dp))
                ShareText(metric.delta, font(maxOf(9f, size * 0.48f), FontWeight.SemiBold), if (metric.deltaGood) th.accent else th.negative, Modifier.alignByBaseline())
            }
        }
    }

    /** 格子里的标题与说明都预留固定行数，所以每个格子一样高。 */
    @Composable
    private fun TileText(metric: StatsShareMetric, size: Float, italic: Boolean = false, centered: Boolean = false) {
        Column(
            if (centered) Modifier.fillMaxWidth() else Modifier,
            Arrangement.spacedBy(2.dp),
            if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            ShareText(
                metric.title, font(size, italic = italic), th.secondary, maxLines = titleLines, minScale = 0.85f, reservesSpace = true,
                align = if (centered) 0.5f else 0f,
                // 参考图里卡片风格折成两行的标题：行距 13（不是 14）、首行高 1，即字缩到约 10.8（英文，SwiftUI 在等高行里的取舍）。
                wrappedScale = if (style == StatsShareStyle.CARDS) 0.985f else 1f,
            )
            if (hasNote) {
                val note = metric.note
                // Mac 空注释的保留行高 14 pt（含注释与无注释的格子对照 share-natural-*）。
                // 按 9.5 pt 字号排一个空字符串只占 12 pt，多行时会把下方图表逐行上移。
                if (note == null) Spacer(Modifier.height(14.dp))
                else ShareText(note, font(9.5f), th.secondary.opacity(0.85f), minScale = 0.8f, reservesSpace = true)
            }
        }
    }

    /** 卡片：等高的圆角格子。 */
    @Composable
    private fun Tiles() {
        val shape = RoundedCornerShape(corner)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in rows()) EqualHeightRow(Arrangement.spacedBy(8.dp)) {
                for (metric in row) {
                    if (metric == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(th.panel, shape)
                                .border(1.dp, th.panelBorder, shape)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            Arrangement.spacedBy(3.dp),
                        ) {
                            ValueLine(metric, 19f, FontWeight.Bold)
                            TileText(metric, 11f)
                        }
                    }
                }
            }
        }
    }

    /** 极简：没有底色，用细线分隔。 */
    @Composable
    private fun HairlineGrid() = Column {
        Hairline()
        for ((index, row) in rows().withIndex()) {
            EqualHeightRow(modifier = divider(index + 1, 0.5.dp, bottom = true)) {
                row.forEachIndexed { column, metric ->
                    if (column > 0) Spacer(Modifier.width(0.5.dp).fillMaxHeight().background(if (metric == null) Color.Transparent else hairlineColor))
                    Box(Modifier.weight(1f).padding(start = if (column > 0) 12.dp else 0.dp).padding(vertical = 11.dp)) {
                        if (metric != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                ValueLine(metric, 22f, FontWeight.Light)
                                TileText(metric, 10.5f)
                            }
                        }
                    }
                }
            }
        }
    }

    /** 杂志（概要、活动）：上下粗线、竖线分栏的数据框。 */
    @Composable
    private fun StatBox() = Column {
        Rule(1.dp)
        EqualHeightRow {
            metrics.forEachIndexed { index, metric ->
                if (index > 0) Spacer(Modifier.padding(vertical = 8.dp).width(0.75.dp).fillMaxHeight().background(th.text.opacity(0.3f)))
                Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 7.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
                    ValueLine(metric, 22f, FontWeight.Bold)
                    TileText(metric, 11f, italic = true, centered = true)
                }
            }
        }
        Rule(1.dp)
    }

    @Composable
    private fun EqualHeightRow(arrangement: Arrangement.Horizontal = Arrangement.Start, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
        Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), arrangement, content = content)

    /** 杂志或极简的标题线与分隔线累计取整，避免每条 0.5 dp 都向上取整使长图变高。
     * 线画在行内，分给此行的额外高度即使是 0 px 也能显示。 */
    @Composable
    private fun divider(index: Int, firstRule: Dp, bottom: Boolean = false): Modifier {
        val stroke = 0.5.dp
        val extra = with(LocalDensity.current) {
            val before = firstRule + stroke * (index - 1)
            ((before + stroke).roundToPx() - before.roundToPx()).toDp()
        }
        return Modifier.drawBehind {
            val y = if (bottom) size.height - stroke.toPx() else 0f
            drawRect(hairlineColor, Offset(0f, y), Size(size.width, stroke.toPx()))
        }.padding(top = if (bottom) 0.dp else extra, bottom = if (bottom) extra else 0.dp)
    }

    /** 杂志长图、票据：「标题 …… 数字」一行一项。 */
    @Composable
    private fun LeaderList() {
        val editorial = style == StatsShareStyle.EDITORIAL
        Column(verticalArrangement = Arrangement.spacedBy(if (editorial) 0.dp else 6.dp)) {
            metrics.forEachIndexed { index, metric ->
                val separator = if (editorial && index > 0) divider(index, editorialRule) else Modifier
                LeaderRow(
                    metric.title, metric.value, if (editorial) 13f else 11.5f, separator.padding(vertical = if (editorial) 7.dp else 0.dp),
                    metric.note, metric.delta, metric.deltaGood, metric.negative,
                )
            }
        }
    }

    /** 引导点线占剩下的宽度（至少 10）；放不下时先省略 [note]，再省略标题，数字最后。 */
    @Composable
    private fun LeaderRow(
        title: String,
        value: String,
        size: Float,
        modifier: Modifier = Modifier,
        note: String? = null,
        delta: String? = null,
        deltaGood: Boolean = true,
        negative: Boolean = false,
    ) {
        val editorial = style == StatsShareStyle.EDITORIAL
        val dots = th.secondary.opacity(0.7f)
        Row(modifier.fillMaxWidth()) {
            Row(Modifier.weight(1f).alignByBaseline()) {
                ShareText(title, font(size), th.text, Modifier.alignByBaseline())
                if (note != null) {
                    Spacer(Modifier.width(5.dp))
                    ShareText(note, font(size - 2, italic = editorial), th.secondary, Modifier.alignByBaseline())
                }
                // 线的下边在基线上。
                Spacer(
                    Modifier.padding(horizontal = 5.dp).weight(1f).height(1.2.dp).alignBy { it.measuredHeight }.drawBehind {
                        val y = this.size.height / 2
                        drawLine(dots, Offset(0f, y), Offset(this.size.width, y), 1.2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0f, 3.5.dp.toPx())))
                    },
                )
            }
            ShareText(value, font(size + if (editorial) 2f else 0.5f, FontWeight.Bold), if (negative) th.negative else th.text, Modifier.alignByBaseline())
            if (delta != null) {
                Spacer(Modifier.width(5.dp))
                ShareText(delta, font(size - 2.5f, FontWeight.SemiBold), if (deltaGood) th.accent else th.negative, Modifier.alignByBaseline())
            }
        }
    }

    // endregion

    // region 长图的图表

    private fun sections(): List<StatsShareSection> = StatsShareSection.entries.filter { section ->
        section in options.sections && section.isAvailable(data.isAllTime) && when (section) {
            StatsShareSection.ACTIVITY -> true
            StatsShareSection.FOCUS_CATEGORIES -> data.focusSlices.isNotEmpty()
            StatsShareSection.TIMING -> data.timingTotal > 0
            StatsShareSection.PERIODS -> data.periods.any { it.count > 0 }
        }
    }

    private fun activityDetail(): String = when {
        data.activityShape == StatsShareData.ActivityShape.MONTH_BARS -> tr("近 12 个月")
        style == StatsShareStyle.RECEIPT -> if (data.weekly) tr("每条一周") else tr("每条一天")
        data.activityShape == StatsShareData.ActivityShape.YEAR_ROWS -> tr("每格一个月")
        else -> tr("每格一天")
    }

    @Composable
    private fun Section(title: String, detail: String? = null, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            when (style) {
                StatsShareStyle.CARDS -> Unit
                StatsShareStyle.MINIMAL -> Hairline()
                StatsShareStyle.EDITORIAL -> Rule(1.dp)
                StatsShareStyle.RECEIPT -> Dashed()
            }
            Row(Modifier.fillMaxWidth()) {
                when (style) {
                    StatsShareStyle.CARDS -> ShareText(title, font(13f, FontWeight.SemiBold), th.text, Modifier.alignByBaseline())
                    StatsShareStyle.MINIMAL -> ShareText(title, font(11f, FontWeight.Medium, tracking = 0.6f), th.secondary, Modifier.alignByBaseline())
                    StatsShareStyle.EDITORIAL -> ShareText(title, font(15f, FontWeight.Bold, italic = true), th.text, Modifier.alignByBaseline())
                    StatsShareStyle.RECEIPT -> ShareText(title.uppercase(Locale.ROOT), font(11f, FontWeight.Bold, tracking = 0.8f), th.text, Modifier.alignByBaseline())
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f).alignByBaseline(), Alignment.TopEnd) {
                    if (detail != null) ShareText(detail, font(10f, italic = style == StatsShareStyle.EDITORIAL), th.secondary, minScale = 0.8f)
                }
            }
            content()
        }
    }

    @Composable
    private fun RowScope.Swatch(color: Color) {
        val round = style == StatsShareStyle.MINIMAL || style == StatsShareStyle.CARDS
        Spacer(Modifier.align(Alignment.CenterVertically).size(8.dp).drawBehind { if (round) drawCircle(color) else drawRect(color) })
    }

    /** 专注分类的颜色：依次取配色里的 11 种，「其他」用次要文字色。 */
    private fun sliceColors(slices: List<FocusSlice>): List<Color> =
        slices.mapIndexed { index, slice -> if (slice.isOther) th.secondary.opacity(0.45f) else th.chart[index % th.chart.size] }

    /** 专注分类：环形图（杂志为饼图）与图例。6 类以内图例在右边；更多时环形图在上、图例分两栏。 */
    @Composable
    private fun FocusSection() {
        val slices = data.focusSlices
        val colors = sliceColors(slices)
        val total = maxOf(1L, slices.sumOf { it.seconds })
        val detail = trGrouped("专注 %@ · %lld 次", OverviewFormats.focusCompact(data.focusSeconds), data.focusSessions)
        Section(StatsShareSection.FOCUS_CATEGORIES.title, detail) {
            if (slices.size > 6) {
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    Donut(slices, colors, total, 150f)
                    TwoColumns(slices.size, 7.dp) { index -> LegendRow(slices[index], colors[index], total, compact = true) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                    Donut(slices, colors, total, 112f)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                        slices.forEachIndexed { index, slice -> LegendRow(slice, colors[index], total, compact = false) }
                    }
                }
            }
        }
    }

    /** 两栏网格（列间距 14），先行后列。 */
    @Composable
    private fun TwoColumns(count: Int, rowSpacing: Dp, cell: @Composable (Int) -> Unit) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(rowSpacing)) {
            for (row in 0 until (count + 1) / 2) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                for (index in row * 2..row * 2 + 1) Box(Modifier.weight(1f)) { if (index < count) cell(index) }
            }
        }
    }

    private val donutInner = when (style) {
        StatsShareStyle.CARDS -> 0.62f
        StatsShareStyle.MINIMAL -> 0.86f
        StatsShareStyle.EDITORIAL -> 0f
        StatsShareStyle.RECEIPT -> 0.7f
    }

    @Composable
    private fun Donut(slices: List<FocusSlice>, colors: List<Color>, total: Long, size: Float) {
        val separator = th.surface
        Box(
            Modifier.size(size.dp).drawBehind {
                val gap = if (slices.size > 1 && style != StatsShareStyle.EDITORIAL) 0.005 else 0.0
                StatsShareData.donutRanges(slices).forEachIndexed { index, range ->
                    val start = range.start + gap / 2
                    val path = donutSlicePath(this.size, start, maxOf(start, range.endInclusive - gap / 2), donutInner) ?: return@forEachIndexed
                    drawPath(path, colors[index])
                    if (donutInner == 0f && slices.size > 1) drawPath(path, separator, style = Stroke(1.5.dp.toPx()))
                }
            },
            Alignment.Center,
        ) {
            if (donutInner > 0.5f) {
                val minimal = style == StatsShareStyle.MINIMAL
                Column(Modifier.widthIn(max = (size * donutInner - 12).dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ShareText(
                        OverviewFormats.focusCompact(total), font(size * if (minimal) 0.15f else 0.14f, if (minimal) FontWeight.Light else FontWeight.Bold),
                        th.text, minScale = 0.6f,
                    )
                    ShareText(tr("专注"), font(9.5f), th.secondary)
                }
            }
        }
    }

    @Composable
    private fun LegendRow(slice: FocusSlice, color: Color, total: Long, compact: Boolean) {
        val share = slice.seconds.toDouble() / total * 100
        val percent = if (share > 0 && share < 0.5) "<1%" else "${swiftRound(share)}%"
        val size = if (compact) 10.5f else 11f
        val gap = if (compact) 5.dp else 6.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Swatch(color)
            Box(Modifier.weight(1f).padding(start = gap, end = gap * 2 + 4.dp)) { ShareText(slice.title, font(size), th.text, minScale = 0.8f) }
            ShareText(OverviewFormats.focusCompact(slice.seconds), font(size, FontWeight.SemiBold), th.text)
            Spacer(Modifier.width(gap))
            Box(Modifier.width(if (compact) 28.dp else 32.dp), Alignment.CenterEnd) { ShareText(percent, font(size), th.secondary) }
        }
    }

    @Composable
    private fun TimingSection() {
        val total = data.timingTotal
        fun count(timing: CompletionTiming) = data.timing[timing] ?: 0
        fun percent(count: Int) = "${swiftRound(count.toDouble() / maxOf(1, total) * 100)}%"
        Section(tr("完成时机")) {
            StackedBar(CompletionTiming.entries.mapIndexed { index, timing -> th.series[index] to count(timing) }, total)
            if (style == StatsShareStyle.RECEIPT) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (timing in CompletionTiming.entries) LeaderRow(timing.title, "${count(timing)}  ${percent(count(timing))}", 11f)
                }
            } else {
                TwoColumns(CompletionTiming.entries.size, 6.dp) { index ->
                    val timing = CompletionTiming.entries[index]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Swatch(th.series[index])
                        Box(Modifier.weight(1f).padding(start = 6.dp, end = 16.dp)) { ShareText(timing.title, font(11f), th.secondary, minScale = 0.8f) }
                        ShareText("${count(timing)}", font(11f, FontWeight.SemiBold), th.text)
                        Spacer(Modifier.width(6.dp))
                        ShareText(percent(count(timing)), font(11f), th.secondary)
                    }
                }
            }
        }
    }

    @Composable
    private fun StackedBar(parts: List<Pair<Color, Int>>, total: Int) {
        val height = if (style == StatsShareStyle.MINIMAL) 5.dp else 10.dp
        val shown = parts.filter { it.second > 0 }
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(if (style == StatsShareStyle.CARDS) height / 2 else minOf(corner, 1.5.dp)))
                .drawBehind {
                    val gap = 2.dp.toPx()
                    val available = size.width - gap * maxOf(0, shown.size - 1)
                    var x = 0f
                    for ((color, count) in shown) {
                        val width = maxOf(3.dp.toPx(), available * count / maxOf(1, total))
                        // 边落在整像素上，段与段的空隙才一样宽。
                        val left = x.roundToInt().toFloat()
                        drawRect(color, Offset(left, 0f), Size((x + width).roundToInt() - left, size.height))
                        x += width + gap
                    }
                },
        )
    }

    @Composable
    private fun PeriodsSection() {
        val peak = maxOf(1, data.periods.maxOfOrNull { it.count } ?: 1)
        Section(tr("完成时间分布")) {
            if (style == StatsShareStyle.RECEIPT) {
                // 票据：横向的条。
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (item in data.periods) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(52.dp)) { ShareText(item.period.title, font(11f), th.text, minScale = 0.7f) }
                        Spacer(Modifier.width(8.dp))
                        val width = maxOf(2f, (contentWidth.value - 96) * item.count / peak)
                        Spacer(Modifier.width(width.dp).height(8.dp).background(if (item.count == 0) th.track else th.text.opacity(0.85f)))
                        Spacer(Modifier.weight(1f))
                        ShareText("${item.count}", font(11f, FontWeight.Bold), th.text)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
                    val shape = RoundedCornerShape(if (style == StatsShareStyle.CARDS) 6.dp else minOf(corner, 1.5.dp))
                    for (item in data.periods) Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                        ShareText("${item.count}", font(10f, FontWeight.SemiBold), th.secondary)
                        Spacer(
                            (if (style == StatsShareStyle.MINIMAL) Modifier.width(22.dp) else Modifier.fillMaxWidth())
                                .height(maxOf(4f, 54f * item.count / peak).dp)
                                .background(if (item.count == 0) th.track else th.accent.opacity(0.35f + 0.65f * item.count / peak), shape),
                        )
                        ShareText(item.period.title, font(11f), th.text, minScale = 0.7f)
                    }
                }
            }
        }
    }

    // endregion

    private companion object {
        const val COLUMNS = 3
    }
}

/** 票据的纸条：上下是锯齿边（Mac `ReceiptSlip`，StatsShareCard.swift:736-769）。 */
internal val ReceiptSlip = GenericShape { size, _ ->
    val density = size.width / (StatsShareCardMetrics.WIDTH.dp - StatsShareCardMetrics.slipInset * 2).value
    val tooth = StatsShareCardMetrics.slipTooth.value * density
    val count = maxOf(1, (size.width / (tooth * 2.4f)).roundToInt())
    val step = size.width / count
    moveTo(0f, tooth)
    for (index in 0 until count) {
        val x = index * step
        lineTo(x + step / 2, 0f)
        lineTo(x + step, tooth)
    }
    lineTo(size.width, size.height - tooth)
    for (index in 0 until count) {
        val x = size.width - index * step
        lineTo(x - step / 2, size.height)
        lineTo(x - step, size.height - tooth)
    }
    close()
}

/**
 * 环形或饼图的一块（Mac `StatsShareSliceShape`，StatsShareCard.swift:772-801）：[start]、[end] 为 0～1，从 12 点钟方向顺时针；
 * [inner] 为内圈半径的比例（0 为饼图）。没有宽度时为 null，整圈时是完整的圆（环）。
 */
internal fun donutSlicePath(size: Size, start: Double, end: Double, inner: Float): Path? {
    if (end <= start) return null
    val radius = min(size.width, size.height) / 2
    val center = Offset(size.width / 2, size.height / 2)
    val outer = Rect(center, radius)
    val hole = Rect(center, radius * inner)
    val path = Path()
    path.fillType = PathFillType.EvenOdd
    if (end - start >= 0.9999) {
        path.addOval(outer)
        if (inner > 0) path.addOval(hole)
        return path
    }
    val from = (start * 360 - 90).toFloat()
    val sweep = ((end - start) * 360).toFloat()
    if (inner > 0) {
        path.arcTo(outer, from, sweep, forceMoveTo = true)
        path.arcTo(hole, from + sweep, -sweep, forceMoveTo = false)
    } else {
        path.moveTo(center.x, center.y)
        path.arcTo(outer, from, sweep, forceMoveTo = false)
    }
    path.close()
    return path
}

/** 分享卡片的测试标签。 */
internal object StatsShareCardTags {
    /** 卡片风格标题右边 30×30 的图标框（Mac `.frame(width: 30, height: 30)`）。 */
    const val BRAND_FRAME = "statsShare.brandFrame"
    /** 框里看得到的图标。 */
    const val BRAND_ICON = "statsShare.brandIcon"
}
