package com.deadliner.windows.ui.overview.review

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.share.renderComposablePng
import com.deadliner.windows.stores.MonthReview
import com.deadliner.windows.stores.MonthlyInsight
import com.deadliner.windows.stores.ReviewPosterData
import com.deadliner.windows.theme.Appearance
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.FixedLineText
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath

/** 海报的尺寸（参考图 `review-export`：中文 620×765，英文 620×778）。 */
object ReviewPosterMetrics {
    const val WIDTH = 620
    const val EXPORT_SCALE = 2f

    internal val padding = 32.dp

    /** 各项之间的间距；星期表头、每一周的格子也都是海报的直接子项，所以行距也是它。 */
    internal val spacing = 22.dp
    internal val cellHeight = 38.dp
    internal val cellGap = 6.dp
    internal val cellRadius = 6.dp

    /** body（13pt）、largeTitle（26pt）一行的高度（参考图逐行反推）。 */
    internal val bodyLineHeight = 16.dp
    internal val largeTitleLineHeight = 31.dp

    /** SwiftUI `Divider()` 在浅色下的颜色：参考图 (193,200,209) 叠在 (234,244,255) 上，黑 0.18。不跟文字颜色走。 */
    internal val lightDivider = Color.Black.copy(alpha = 0.18f)
}

/**
 * 复盘海报（Mac `OverviewReviewPoster`，OverviewReviewWorkspace.swift:213-266；overview-cards §7.3），宽 620、高随内容，预览、导出、截图共用。
 * 文字内容取 `ReviewPosterData.from(review, insight)`。全部文字用一个颜色（[darkText] 黑，否则白）；[background] 为 null 时是渐变，
 * 否则铺满、居中裁剪。
 * 日历的绿色、浅色文字时的靛色和分隔线跟 `LocalPalette` 的深浅走：预览跟随主题，导出时外面套浅色主题（gaps §2.1-12）。
 */
@Composable
fun ReviewPoster(
    review: MonthReview,
    insight: MonthlyInsight?,
    modifier: Modifier = Modifier,
    darkText: Boolean = true,
    background: ImageBitmap? = null,
) {
    val t = LocalPalette.current
    val m = ReviewPosterMetrics
    val data = ReviewPosterData.from(review, insight)
    val text = if (darkText) Color.Black else Color.White
    val body = DeadlinerType.body.withLineHeight(m.bodyLineHeight)
    Box(modifier.width(m.WIDTH.dp).clipToBounds()) {
        if (background != null) {
            // 文字已经说明了内容，背景图是装饰，没有说明文字。
            Image(background, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        } else {
            val colors = if (darkText) listOf(Color(0.9f, 0.95f, 1f), Color.White) else listOf(t.system.indigo, Color.Black)
            Box(Modifier.matchParentSize().background(Brush.linearGradient(colors, Offset.Zero, Offset.Infinite)))
        }
        // 固定行高：中文、「·」用回退字体时行框会高 0.5～1.5，海报的总高就和参考图对不上。
        Column(Modifier.padding(m.padding), verticalArrangement = Arrangement.spacedBy(m.spacing)) {
            FixedLineText(tr("Deadliner · 月度复盘"), DeadlinerType.headline, DeadlinerType.headlineLineHeight, text)
            FixedLineText(data.title, DeadlinerType.largeTitle.weight(FontWeight.Bold), m.largeTitleLineHeight, text)
            if (data.summary != null) FixedLineText(data.summary, DeadlinerType.body, m.bodyLineHeight, text)
            // 没有关键词时也占一行（Mac 是一个空的 Text）。
            if (data.keywords != null) FixedLineText(data.keywords, DeadlinerType.callout, DeadlinerType.calloutLineHeight, text)
            Box(Modifier.fillMaxWidth().height(1.dp).background(if (t.isDark) t.semantic.separatorColor else m.lightDivider))
            for (row in data.metrics) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((name, value) in row) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FixedLineText(name, DeadlinerType.caption, DeadlinerType.captionLineHeight, text)
                            FixedLineText(value, DeadlinerType.title2.weight(FontWeight.Bold), DeadlinerType.title2LineHeight, text)
                        }
                    }
                }
            }
            FixedLineText(tr("每日完成活动"), DeadlinerType.headline, DeadlinerType.headlineLineHeight, text)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (day in DeadlinerDateMath.weekdayHeaders()) {
                    Text(day, style = body, color = text, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
                }
            }
            for (week in data.weeks) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(m.cellGap)) {
                    for (day in week) {
                        val fill = t.system.green.copy(alpha = ReviewPosterData.cellOpacity(day).toFloat())
                        Box(
                            Modifier.weight(1f).height(m.cellHeight).background(fill, RoundedCornerShape(m.cellRadius)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (day != null) Text(ReviewPosterData.dayLabel(day), style = body, color = text, maxLines = 1)
                        }
                    }
                }
            }
            FixedLineText(
                tr("指标按截止月份统计，活动按完成日期统计；逾期指标含放弃。AI 洞察为该月已保存结果。"),
                DeadlinerType.caption, DeadlinerType.captionLineHeight, text,
            )
        }
    }
}

/**
 * 导出的 PNG（Mac `ImageRenderer`，scale 2）：宽 1240，高随内容。`ImageRenderer` 不继承窗口的环境，所以固定浅色、默认字体，
 * 与应用的外观设置无关。失败返回 null。
 */
fun reviewPosterPng(review: MonthReview, insight: MonthlyInsight?, darkText: Boolean, background: ImageBitmap?): ByteArray? =
    renderComposablePng(ReviewPosterMetrics.WIDTH, ReviewPosterMetrics.EXPORT_SCALE) {
        DeadlinerTheme(AppearancePrefs(appearance = Appearance.LIGHT), systemDark = false, reduceMotion = true) {
            ReviewPoster(review, insight, darkText = darkText, background = background)
        }
    }
