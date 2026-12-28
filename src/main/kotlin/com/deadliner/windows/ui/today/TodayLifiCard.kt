package com.deadliner.windows.ui.today

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.LifiMarkdown
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.lifi.LifiLabel
import com.deadliner.windows.ui.lifi.SafeLinkHandler
import com.deadliner.windows.ui.lifi.lifiReplyText
import com.deadliner.windows.ui.lifi.trimOuterLineSpacing
import com.deadliner.windows.ui.habits.BusyRing
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.SmallButton
import com.deadliner.windows.ui.components.ControlCornerRadius
import com.deadliner.windows.ui.components.DeadlinerTextSelection
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.SwiftEaseOut
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.miuixCardBackground
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.HandRight
import io.github.composefluent.icons.filled.Sparkle
import io.github.composefluent.icons.filled.Warning
import io.github.composefluent.icons.regular.AddCircle
import io.github.composefluent.icons.regular.ArrowClockwise
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 完整样式的「Lifi 今日建议」（Mac `TodayLifiCard`，Features/Today/TodayExtras.swift:594-761；gaps §1.4、§1.5）。
 *
 * 头部行（首行基线对齐）：小标题「Lifi 今日建议」，有这一轮时 detail 是发起时间（`TodayPlan.clock`，caption）；
 * 有这一轮且有 `actions.openLifi` 时右侧「在 Lifi 中继续」。下面是卡片：内边距 16、子项间距 12、底 = 卡片底叠紫 10%。
 *
 * - [brief] 为 null（今天还没安排过；调用方已用 `TodayLifiBrief.forToday` 只留今天的）：介绍文字 +「安排今天」。
 *   介绍的 key 是 Mac 原文「让 Lifi 根据进行中的任务、今天的习惯和日程，…」，Windows 平台覆盖为不提日程（A8=b）。
 * - 有回复时先显示回复（[LifiReply]：Markdown、可选中、超过 8 行折叠），再按阶段：
 *   运行中（转圈 + 阶段文字 +「停止」）、等待确认（标题、说明、允许一次 / 记住本会话 / 永久开启 / 拒绝）、
 *   完成（没有建议的提示、草案条数、「重新安排」）、失败（红色错误 +「重试」）。
 * - 「安排今天」「允许一次」是紫色强调按钮（Mac `.borderedProminent.tint(.purple)`：`LocalControlAccent provides t.system.purple`）；
 *   `actions.canStart` 为 false 时「安排今天」「重新安排」「重试」禁用，介绍里另有「Lifi 正在回答其他问题」。
 * - Mac `.controlSize(.small)` 的按钮用 [SmallButton]（高 20、11 号字），无边框按钮用 [TodayLinkButton]。
 *
 * 06 号模块前 `AppModel.lifi` 是 `NotConfiguredLifiSource`：点「安排今天」后这一轮直接失败（未配置），与 Mac 未配置时相同。
 */
@Composable
fun TodayLifiCard(
    brief: TodayLifiBrief?,
    actions: TodayLifiActions,
    modifier: Modifier = Modifier,
    zone: ZoneId = LocalClock.current.zone,
) {
    val t = LocalPalette.current
    // 属于整张卡片（Mac `TodayLifiCard` 的 `@State`，:612）：「重新安排」后回复先变空再逐字出现，展开状态不变。
    var expanded by remember { mutableStateOf(false) }
    Column(modifier.testTag(TodayExtrasTags.LIFI), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 头部行固定 16 高（同灵感卡片）。
        Row(Modifier.fillMaxWidth().height(DeadlinerType.headlineLineHeight)) {
            TodaySectionTitle(
                tr("Lifi 今日建议"),
                Modifier.alignByBaseline(),
                detail = brief?.date?.let { TodayPlan.clock(it, zone) },
            )
            Spacer(Modifier.weight(1f))
            val openLifi = actions.openLifi
            if (brief != null && openLifi != null) {
                TodayLinkButton(tr("在 Lifi 中继续"), openLifi, Modifier.alignByBaseline().testTag(TodayExtrasTags.LIFI_OPEN))
            }
        }
        Column(
            Modifier.fillMaxWidth().miuixCardBackground(t.system.purple, 0.1f).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (brief == null) {
                Intro(actions)
            } else {
                if (brief.reply.isNotEmpty()) LifiReply(brief.reply, expanded, onExpandedChange = { expanded = it })
                Phase(brief, actions)
            }
        }
    }
}

/**
 * 介绍（TodayExtras.swift:670-697）：紫色 sparkles 18 + 说明（callout、次要文字色），下面「安排今天」。
 * 图标占 Mac 的 SF Symbol 框（18 号 semibold 实测 21.5 × 23.5，2026-12-09 量 `today-full-few-tasks`：说明从 x 71.5 起、
 * 按钮顶边 574.5），Fluent 图标居中画在里面。
 */
@Composable
private fun Intro(actions: TodayLifiActions) {
    val t = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(INTRO_ICON_WIDTH, INTRO_ICON_HEIGHT), contentAlignment = Alignment.Center) {
                SymbolIcon(Icons.Filled.Sparkle, 18f, t.system.purple, Modifier.wrapContentSize(unbounded = true))
            }
            Text(
                tr("让 Lifi 根据进行中的任务、今天的习惯和日程，排一个今天的做事顺序。日历中今天的安排会随请求一起发给 Lifi。"),
                style = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight),
                color = t.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalControlAccent provides t.system.purple) {
                // Mac 常规尺寸按钮高 24（同灵感页「保存灵感」，AccentButton 的说明）。
                AccentButton(
                    tr("安排今天"),
                    actions.plan,
                    Modifier.testTag(TodayExtrasTags.LIFI_PLAN),
                    enabled = actions.canStart,
                    icon = Icons.Filled.Sparkle,
                    height = 24.dp,
                )
            }
            if (!actions.canStart) {
                Text(tr("Lifi 正在回答其他问题"), style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant)
            }
        }
    }
}

/** 各阶段（TodayExtras.swift:699-760）。每一项都是卡片里间距 12 的独立子项（Mac `@ViewBuilder` 放在 `VStack(spacing: 12)` 里）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Phase(brief: TodayLifiBrief, actions: TodayLifiActions) {
    val t = LocalPalette.current
    val callout = DeadlinerType.callout.withLineHeight(DeadlinerType.calloutLineHeight)
    val caption = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight)
    when (val phase = brief.phase) {
        is TodayLifiBrief.Phase.Running -> Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Mac `ProgressView().controlSize(.small)`：16 的不定进度环（Windows 11 ProgressRing）。
            BusyRing(Modifier.testTag(TodayExtrasTags.LIFI_PROGRESS), size = 16.dp)
            Text(
                phase.status ?: tr("Lifi 正在思考…"),
                Modifier.weight(1f),
                style = callout,
                color = t.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // Mac `Spacer(minLength: 4)`：文字与「停止」之间至少 8 + 4 + 8。
            Spacer(Modifier.width(4.dp))
            SmallButton(tr("停止"), actions.stop, Modifier.testTag(TodayExtrasTags.LIFI_STOP))
        }
        is TodayLifiBrief.Phase.AwaitingApproval -> {
            val approval = phase.approval
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LifiLabel(Icons.Filled.HandRight, approval.title, callout.weight(FontWeight.SemiBold), t.onSurface)
                if (approval.detail.isNotEmpty()) {
                    Text(approval.detail, style = caption, color = t.onSurfaceVariant)
                }
                FlowRow(
                    Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompositionLocalProvider(LocalControlAccent provides t.system.purple) {
                        SmallButton(
                            tr("允许一次"),
                            { actions.resolve(approval.id, LifiApproval.ONCE) },
                            Modifier.testTag(TodayExtrasTags.LIFI_ALLOW_ONCE),
                            prominent = true,
                        )
                    }
                    if (approval.isRead && approval.canRemember) {
                        SmallButton(
                            tr("记住本会话"),
                            { actions.resolve(approval.id, LifiApproval.SESSION) },
                            Modifier.testTag(TodayExtrasTags.LIFI_ALLOW_SESSION),
                        )
                        SmallButton(
                            tr("永久开启"),
                            { actions.resolve(approval.id, LifiApproval.ALWAYS) },
                            Modifier.testTag(TodayExtrasTags.LIFI_ALLOW_ALWAYS),
                        )
                    }
                    SmallButton(
                        tr("拒绝"),
                        { actions.resolve(approval.id, LifiApproval.DENY) },
                        Modifier.testTag(TodayExtrasTags.LIFI_DENY),
                    )
                }
            }
        }
        TodayLifiBrief.Phase.Done -> {
            if (brief.reply.isEmpty() && brief.proposals == 0) {
                Text(tr("Lifi 这次没有给出建议。"), style = callout, color = t.onSurfaceVariant)
            }
            if (brief.proposals > 0) {
                LifiLabel(Icons.Regular.AddCircle, tr("Lifi 提出了 %lld 条任务或习惯，可以在 Lifi 中添加", brief.proposals), caption, t.onSurfaceVariant)
            }
            SmallButton(
                tr("重新安排"),
                actions.plan,
                Modifier.testTag(TodayExtrasTags.LIFI_REPLAN),
                icon = Icons.Regular.ArrowClockwise,
                enabled = actions.canStart,
            )
        }
        is TodayLifiBrief.Phase.Failed -> {
            LifiLabel(Icons.Filled.Warning, phase.message, callout, t.error, Modifier.testTag(TodayExtrasTags.LIFI_ERROR))
            SmallButton(
                tr("重试"),
                actions.plan,
                Modifier.testTag(TodayExtrasTags.LIFI_RETRY),
                icon = Icons.Regular.ArrowClockwise,
                enabled = actions.canStart,
            )
        }
    }
}

/** 介绍图标的框（Mac `sparkles` 18 号 semibold 的 SF Symbol 框）。 */
private val INTRO_ICON_WIDTH = 21.5.dp
private val INTRO_ICON_HEIGHT = 23.5.dp

/** 回复折叠时显示的行数（Mac `TodayLifiCard.collapsedLines`）。 */
internal const val LIFI_COLLAPSED_LINES = 8

/**
 * 回复正文（TodayExtras.swift:643-668）：`LifiMarkdown` 的行内样式（13 号、正文色、行距 +3），可选中；超过
 * [LIFI_COLLAPSED_LINES] 行时折叠（末行省略号），下面「展开」/「收起」（caption SemiBold 无边框），0.2 s easeOut 展开。
 * 展开状态在整张卡片上（[TodayLifiCard]，Mac `@State`），不持久化。展开着时短回复也显示「收起」（Mac `if expanded || …`，:662）。
 *
 * 是否折叠在测量阶段当场决定（[ReplyMeasurePolicy]：按所在栏的宽度排一遍不限行数的全文，同 Mac 比较限制行数前后的高度，
 * :645-662），所以软折行的回复第一帧就有「展开」，卡片换栏（340 ↔ 884 宽）时当帧更新，不经过重组。只有点「展开」「收起」
 * 才有动画（Mac `withAnimation` 只包着 `expanded.toggle()`，:663）：高度按 `reveal`（0 折叠、1 展开）插值，宽度变化引起的
 * 高度变化直接生效。收起的过程中仍显示全文，逐渐裁短，到底后才换成带省略号的 8 行。
 *
 * Skia 在末行以硬换行结束时不画省略号，这时在第 8 行末尾补画「…」（[drawHardBreakEllipsis]；Mac `today-full-long-scrolled`：
 * 「8. 示例建议第 8 条…」）。
 *
 * 行距：Mac `.lineSpacing(3)` 在 13 号（含中文一行 16）上实测每行 19（`today-full-long-scrolled`），首行上方、末行下方不加；
 * 这里固定 19 行高，再收回首尾各 1.5（[trimOuterLineSpacing]）。链接只有 `LifiMarkdown.openableUrl` 认可的才可点（强调色，悬停加下划线），由
 * [SafeLinkHandler] 交给系统浏览器 / 邮件程序。
 */
@Composable
private fun LifiReply(text: String, expanded: Boolean, onExpandedChange: (Boolean) -> Unit) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    val reduce = LocalReduceMotion.current
    val reveal = animateFloatAsState(
        if (expanded) 1f else 0f,
        if (reduce) snap() else tween(200, easing = SwiftEaseOut),
    )
    // 收起动画没走完之前还显示全文。
    val showsAll by remember(expanded) { derivedStateOf { expanded || reveal.value > 0f } }
    val annotated = remember(text, accent) { lifiReplyText(LifiMarkdown.runs(text), accent) }
    val style = DeadlinerType.body.copy(
        lineHeight = LIFI_REPLY_LINE_HEIGHT.sp,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    val measurer = rememberTextMeasurer()
    val placed = remember { ReplyPlacement() }
    val policy = remember(annotated, style, measurer, expanded, reveal, placed) {
        ReplyMeasurePolicy(annotated, style, measurer, expanded, reveal, placed)
    }
    Layout(
        content = {
            CompositionLocalProvider(LocalUriHandler provides remember { SafeLinkHandler() }) {
                DeadlinerTextSelection {
                    SelectionContainer(Modifier.fillMaxWidth()) {
                        Text(
                            annotated,
                            Modifier
                                .drawWithContent { clipRect(bottom = placed.clipBottom) { this@drawWithContent.drawContent() } }
                                .testTag(TodayExtrasTags.LIFI_REPLY)
                                .trimOuterLineSpacing((LIFI_REPLY_LINE_SPACING / 2).dp)
                                .fillMaxWidth()
                                .drawWithContent {
                                    drawContent()
                                    if (!showsAll) placed.full?.let { drawHardBreakEllipsis(it, measurer, style, t.onSurface) }
                                },
                            style = style,
                            color = t.onSurface,
                            maxLines = if (showsAll) Int.MAX_VALUE else LIFI_COLLAPSED_LINES,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // 总是组合，要不要摆放由测量决定；没有摆放时（下一次重组起）从读屏和测试的语义树里去掉，画面不受影响。
            Box(if (placed.linkShown) Modifier else Modifier.clearAndSetSemantics {}) {
                TodayLinkButton(
                    if (expanded) tr("收起") else tr("展开"),
                    { onExpandedChange(!expanded) },
                    Modifier.testTag(TodayExtrasTags.LIFI_EXPAND),
                    style = DeadlinerType.caption.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.captionLineHeight),
                )
            }
        },
        measurePolicy = policy,
    )
}

/** [LifiReply] 上一次摆放的结果。绘制阶段读 [full]、[clipBottom]（同一帧就用上）；组合阶段只有语义读 [linkShown]。 */
private class ReplyPlacement {
    /** 不限行数的全文排版（宽度 = 正文现在的宽度）。 */
    var full by mutableStateOf<TextLayoutResult?>(null, neverEqualPolicy())

    /** 正文显示到哪里（px）：展开、收起的动画里是当时的高度，其他时候不裁。 */
    var clipBottom by mutableFloatStateOf(Float.POSITIVE_INFINITY)

    /** 「展开」/「收起」有没有摆出来。 */
    var linkShown by mutableStateOf(false)
}

/**
 * [LifiReply] 的排布：正文，需要时下面 6 处放「展开」/「收起」。子项固定两个：正文、链接。
 * 支持固有尺寸（`TodayColumns` 用 `minIntrinsicHeight` 预估卡片在两栏里的高度）；预估给的是展开 / 收起动画结束后的高度，
 * 动画途中不会反复换栏。
 */
private class ReplyMeasurePolicy(
    private val text: AnnotatedString,
    private val style: TextStyle,
    private val measurer: TextMeasurer,
    private val expanded: Boolean,
    private val reveal: State<Float>,
    private val placed: ReplyPlacement,
) : MeasurePolicy {
    /** 正文高 [body]，链接（连同上面的间距）占 [link]。 */
    private class Heights(val body: Int, val link: Int)

    private fun Density.layoutAll(width: Int, direction: LayoutDirection): TextLayoutResult =
        measurer.measure(text, style, constraints = Constraints(maxWidth = width), layoutDirection = direction, density = this)

    /**
     * 展开了 [fraction] 时的高度。[bodyHeight] 是正文子项的高度：全文（展开着，或正在收起）或最多 8 行。
     * 全文不足 8 行却展开着（例如展开后换成了短回复或更宽的一栏）时，「收起」随 [fraction] 收掉。
     */
    private fun Density.heights(full: TextLayoutResult, bodyHeight: Int, linkHeight: Int, fraction: Float): Heights {
        val truncated = full.lineCount > LIFI_COLLAPSED_LINES
        val showsAll = expanded || reveal.value > 0f
        val hidden = if (truncated && showsAll) full.size.height - ceil(full.getLineBottom(LIFI_COLLAPSED_LINES - 1)) else 0f
        return Heights(
            body = bodyHeight - (hidden * (1 - fraction)).roundToInt(),
            link = ((6.dp.roundToPx() + linkHeight) * if (truncated) 1f else fraction).roundToInt(),
        )
    }

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val full = layoutAll(constraints.maxWidth, layoutDirection)
        val body = measurables[0].measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val link = measurables[1].measure(Constraints(maxWidth = constraints.maxWidth))
        val fraction = reveal.value
        val heights = heights(full, body.height, link.height, fraction)
        return layout(constraints.constrainWidth(body.width), heights.body + heights.link) {
            placed.full = full
            placed.clipBottom = if (heights.body < body.height) heights.body.toFloat() else Float.POSITIVE_INFINITY
            placed.linkShown = heights.link > 0
            body.place(0, 0)
            if (heights.link > 0) link.placeRelative(0, heights.body + 6.dp.roundToPx())
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int {
        val full = layoutAll(width, layoutDirection)
        val heights = heights(full, measurables[0].minIntrinsicHeight(width), measurables[1].minIntrinsicHeight(width), if (expanded) 1f else 0f)
        return heights.body + heights.link
    }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        minIntrinsicHeight(measurables, width)
}

/** 全文 [full] 的第 8 行以硬换行结束、后面还有内容时，在这一行末尾（同一基线）画「…」；软折行时 Skia 自己画省略号。 */
private fun DrawScope.drawHardBreakEllipsis(full: TextLayoutResult, measurer: TextMeasurer, style: TextStyle, color: Color) {
    if (!endsWithHardBreak(full, LIFI_COLLAPSED_LINES - 1)) return
    val ellipsis = measurer.measure("…", style, density = this)
    val line = LIFI_COLLAPSED_LINES - 1
    drawText(ellipsis, color, Offset(full.getLineRight(line), full.getLineBaseline(line) - ellipsis.firstBaseline))
}

/** 第 [line] 行后面还有一行，而且是硬换行隔开的。 */
internal fun endsWithHardBreak(layout: TextLayoutResult, line: Int): Boolean =
    layout.lineCount > line + 1 && layout.layoutInput.text.text[layout.getLineStart(line + 1) - 1] == '\n'

/** 回复的行距（Mac `.lineSpacing(3)`）。 */
private const val LIFI_REPLY_LINE_SPACING = 3f

/** 回复每行的高度（sp，13 号字 1:1）：含中文的自然行高 16 + 行距 3。 */
private const val LIFI_REPLY_LINE_HEIGHT = 16f + LIFI_REPLY_LINE_SPACING

// MARK: - 「今天」页附加模块共用的小控件（灵感、Lifi 卡片用；小号按钮是 `ui/components/Controls.kt` 的 `SmallButton`）

/**
 * Mac `.buttonStyle(.borderless)` 加 caption 字号的文字按钮（「全部灵感」「还有 N 条」「在 Lifi 中继续」「展开 / 收起」）：
 * 只占文字本身的大小（Mac 无边框按钮没有内边距：`today-full-1300-light` 里「还有 1 条」占 903～916，其下 22 是 Lifi 小标题），
 * 文字默认 `LocalControlAccent`；
 * 悬停 / 按下时在文字四周外扩 4×2 画 Windows 的 SubtleFill 底（不占布局），按下时文字 80%。
 */
@Composable
internal fun TodayLinkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalControlAccent.current,
    style: TextStyle = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val fill = when {
        pressed -> WinControlColors.subtlePressed(t.isDark)
        hovered -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    Text(
        text,
        modifier
            .focusVisual(focused, t.onSurface)
            .drawBehind {
                if (fill.alpha > 0f) {
                    val dx = 4.dp.toPx()
                    val dy = 2.dp.toPx()
                    drawRoundRect(
                        fill,
                        topLeft = Offset(-dx, -dy),
                        size = Size(size.width + dx * 2, size.height + dy * 2),
                        cornerRadius = CornerRadius(ControlCornerRadius.toPx()),
                    )
                }
            }
            .hoverable(source)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        style = style,
        color = if (pressed) color.copy(alpha = color.alpha * 0.8f) else color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 「今天」页附加模块（7 天条、灵感、Lifi）的测试标记（行为测试与布局测试用）。 */
object TodayExtrasTags {
    const val WEEK = "today.week"
    const val WEEK_COLUMN = "today.week.column."
    const val WEEK_BAR = "today.week.bar."
    const val IDEAS = "today.ideas"
    const val IDEAS_ALL = "today.ideas.all"
    const val IDEAS_MORE = "today.ideas.more"
    const val IDEAS_FIELD = "today.ideas.field"
    const val IDEAS_SAVE = "today.ideas.save"
    const val IDEA_ROW = "today.ideas.row."
    const val LIFI = "today.lifi"
    const val LIFI_OPEN = "today.lifi.open"
    const val LIFI_PLAN = "today.lifi.plan"
    const val LIFI_STOP = "today.lifi.stop"
    const val LIFI_PROGRESS = "today.lifi.progress"
    const val LIFI_REPLY = "today.lifi.reply"
    const val LIFI_EXPAND = "today.lifi.expand"
    const val LIFI_REPLAN = "today.lifi.replan"
    const val LIFI_RETRY = "today.lifi.retry"
    const val LIFI_ERROR = "today.lifi.error"
    const val LIFI_ALLOW_ONCE = "today.lifi.allowOnce"
    const val LIFI_ALLOW_SESSION = "today.lifi.allowSession"
    const val LIFI_ALLOW_ALWAYS = "today.lifi.allowAlways"
    const val LIFI_DENY = "today.lifi.deny"
}
