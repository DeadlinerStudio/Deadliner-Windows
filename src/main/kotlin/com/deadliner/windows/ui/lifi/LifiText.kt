package com.deadliner.windows.ui.lifi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.today.LifiMarkdown
import com.deadliner.windows.ui.components.SymbolIcon
import java.awt.Desktop
import java.net.URI

/**
 * SwiftUI `Label`（图标 + 文字）：图标放在宽为字号 1.2 倍的格子里居中（与文字第一行居中对齐），文字在格子后 8 处开始；文字可换行。
 * `today-full-1300-{light,dark}` 实测：caption 的 plus.circle 中心在 6、文字在 21；callout 的 hand.raised.fill 中心在 7.25、文字在 23。
 */
@Composable
internal fun LifiLabel(icon: ImageVector, text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val size = style.fontSize.value
    val lineHeight = style.lineHeight.value.takeIf { !it.isNaN() } ?: (size * 1.25f)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width((size * 1.2f).dp).height(lineHeight.dp), contentAlignment = Alignment.Center) {
            SymbolIcon(icon, size, color)
        }
        Text(text, style = style, color = color)
    }
}

/**
 * SwiftUI 的行距只加在行与行之间；Compose 固定行高后每行上下各多出行距的一半（桌面版不支持 `LineHeightStyle.Trim`），
 * 所以首行上方、末行下方各收回 [inset]：布局高度少 2 × [inset]、内容上移 [inset]（文字位置与 Mac 相同）。
 */
internal fun Modifier.trimOuterLineSpacing(inset: Dp): Modifier = layout { measurable, constraints ->
    val trim = inset.roundToPx()
    val placeable = measurable.measure(constraints)
    val height = (placeable.height - trim * 2).coerceAtLeast(0)
    layout(placeable.width, height) { placeable.place(0, -trim) }
}

internal fun lifiReplyText(runs: List<LifiMarkdown.Run>, linkColor: Color): AnnotatedString =
    LifiMarkdown.attributed(
        runs,
        TextLinkStyles(
            style = SpanStyle(color = linkColor),
            hoveredStyle = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
        ),
    )

/**
 * 回复里的链接怎么打开：再经 `LifiMarkdown.openableUrl` 过一遍（只认 http、https、mailto），通过的交给 [open]
 * （默认 `java.awt.Desktop` 的浏览 / 写邮件）；其他地址什么都不做。打不开时记一条警告，不弹窗（Mac 交给系统，同样静默）。
 */
internal class SafeLinkHandler(private val open: (String) -> Unit = ::openWithSystem) : UriHandler {
    override fun openUri(uri: String) {
        val safe = LifiMarkdown.openableUrl(uri) ?: return
        open(safe)
    }

    private companion object {
        fun openWithSystem(url: String) {
            try {
                if (!Desktop.isDesktopSupported()) return
                val desktop = Desktop.getDesktop()
                val target = URI(url)
                if (target.scheme.equals("mailto", ignoreCase = true)) {
                    if (desktop.isSupported(Desktop.Action.MAIL)) desktop.mail(target)
                } else if (desktop.isSupported(Desktop.Action.BROWSE)) {
                    desktop.browse(target)
                }
            } catch (e: Exception) {
                System.err.println("[WARN][lifi] open link failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
