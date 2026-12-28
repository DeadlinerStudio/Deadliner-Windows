package com.deadliner.windows.tray

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.deadliner.windows.stores.FocusTimerStore
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CalendarClock
import io.github.composefluent.icons.filled.CalendarError
import io.github.composefluent.icons.filled.PauseCircle
import io.github.composefluent.icons.filled.Timer
import org.jetbrains.skia.EncodedImageFormat
import java.awt.BasicStroke
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

enum class TrayGlyph { CALENDAR, OVERDUE, COUNT, TIMER, PAUSED }

data class TrayIconStyle(val glyph: TrayGlyph, val count: Int = 0, val alert: Boolean = false) {
    companion object {
        fun of(summary: TraySummary, settings: TraySettings.Values, running: FocusTimerStore.Running?): TrayIconStyle = when {
            running != null -> TrayIconStyle(if (running.isRunning) TrayGlyph.TIMER else TrayGlyph.PAUSED)
            settings.style != StatusItemStyle.ICON && summary.pending > 0 -> TrayIconStyle(TrayGlyph.COUNT, summary.pending, summary.overdue > 0)
            summary.overdue > 0 -> TrayIconStyle(TrayGlyph.OVERDUE)
            else -> TrayIconStyle(TrayGlyph.CALENDAR)
        }
    }
}

/** Fluent 的单色图标按实际 DPI 光栅化。计数日历保留足够空间显示两位数。 */
internal fun renderTrayIcon(style: TrayIconStyle, size: Int, lightTaskbar: Boolean): BufferedImage {
    val ink = if (lightTaskbar) java.awt.Color(0x1A1A1A) else java.awt.Color.WHITE
    if (style.glyph != TrayGlyph.COUNT) {
        val glyph = when (style.glyph) {
            TrayGlyph.TIMER -> Icons.Filled.Timer
            TrayGlyph.PAUSED -> Icons.Filled.PauseCircle
            TrayGlyph.OVERDUE -> Icons.Filled.CalendarError
            else -> Icons.Filled.CalendarClock
        }
        val scene = ImageComposeScene(size, size, Density(size / 16f)) {
            Icon(glyph, contentDescription = null, modifier = Modifier.fillMaxSize(), tint = Color(ink.rgb))
        }
        return try {
            scene.render().use { image ->
                requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { ImageIO.read(it.bytes.inputStream()) }
            }
        } finally {
            scene.close()
        }
    }
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    try {
        g.scale(size / 16.0, size / 16.0)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = ink
        g.stroke = BasicStroke(1.25f)
        g.draw(RoundRectangle2D.Double(1.0, 1.0, 14.0, 14.0, 3.0, 3.0))
        g.fill(Rectangle2D.Double(1.5, 1.5, 13.0, 2.5))
        if (style.alert) g.color = java.awt.Color(if (lightTaskbar) 0xD92D20 else 0xFF6B6B)
        val label = style.count.coerceAtMost(99).toString()
        g.font = Font("Segoe UI", Font.BOLD, if (label.length == 1) 10 else 9)
        val shape = g.font.createGlyphVector(g.fontRenderContext, label).outline
        val bounds = shape.bounds2D
        if (style.count > 99) g.fill(Ellipse2D.Double(13.0, 0.1, 2.8, 2.8))
        g.translate(8.0 - bounds.centerX, 9.6 - bounds.centerY)
        g.fill(shape)
    } finally {
        g.dispose()
    }
    return image
}
