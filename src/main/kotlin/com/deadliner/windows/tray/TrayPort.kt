package com.deadliner.windows.tray

import com.deadliner.windows.platform.WindowsNative
import com.deadliner.windows.platform.isWindows
import java.awt.AWTException
import java.awt.GraphicsEnvironment
import java.awt.MenuItem
import java.awt.MouseInfo
import java.awt.Point
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import kotlin.math.roundToInt

enum class TrayAction { OPEN, DAILY_BRIEF, SYNC, SETTINGS, QUIT }
data class TrayMenuItem(val action: TrayAction, val title: String, val enabled: Boolean = true)

/** 全部方法及回调在 EDT。只有图标确实装上以后，关主窗才可以隐藏。 */
interface TrayPort {
    var onToggle: (Point?) -> Unit
    var onMenuOpening: () -> Unit
    var onMenuAction: (TrayAction) -> Unit
    fun update(style: TrayIconStyle, tooltip: String, menu: List<TrayMenuItem>): Boolean
    fun hide()

    companion object {
        fun platform(): TrayPort? {
            if (!isWindows || GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) return null
            return runCatching { AwtTrayPort(SystemTray.getSystemTray()) }.getOrNull()
        }
    }
}

private class AwtTrayPort(private val tray: SystemTray) : TrayPort {
    override var onToggle: (Point?) -> Unit = {}
    override var onMenuOpening: () -> Unit = {}
    override var onMenuAction: (TrayAction) -> Unit = {}
    private var icon: TrayIcon? = null
    private data class ImageKey(val style: TrayIconStyle, val size: Int, val light: Boolean)
    private var imageKey: ImageKey? = null
    private var currentMenu: List<TrayMenuItem> = emptyList()

    override fun update(style: TrayIconStyle, tooltip: String, menu: List<TrayMenuItem>): Boolean {
        val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val key = ImageKey(style, (screen.defaultTransform.scaleX * 16).roundToInt().coerceAtLeast(1), WindowsNative.lightTaskbar() == true)
        try {
            var current = icon
            if (current == null) {
                current = TrayIcon(renderTrayIcon(style, key.size, key.light), tooltip, createMenu(menu))
                current.isImageAutoSize = true
                attach(current)
                tray.add(current)
                icon = current
                imageKey = key
                currentMenu = menu
            } else {
                if (key != imageKey) {
                    current.image = renderTrayIcon(style, key.size, key.light)
                    imageKey = key
                }
                if (current.toolTip != tooltip) current.toolTip = tooltip
                if (currentMenu != menu) {
                    current.popupMenu = createMenu(menu)
                    currentMenu = menu
                }
            }
            return true
        } catch (e: AWTException) {
            System.err.println("[WARN][tray] icon unavailable: ${e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            System.err.println("[WARN][tray] icon unavailable: ${e.javaClass.simpleName}")
        }
        hide()
        return false
    }

    private fun attach(item: TrayIcon) {
        var lastPrimaryPress = Long.MIN_VALUE
        item.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) lastPrimaryPress = event.`when`
                if (event.button == MouseEvent.BUTTON3) onMenuOpening()
            }
            override fun mouseReleased(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 1) {
                    onToggle(runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull())
                }
            }
        })
        // Win+B 后按 Enter 可能只发 ActionEvent；双击也会收到同一事件，应忽略。
        item.addActionListener { event ->
            if (lastPrimaryPress == Long.MIN_VALUE || event.`when` - lastPrimaryPress !in 0..500) onToggle(null)
        }
    }

    private fun createMenu(items: List<TrayMenuItem>) = PopupMenu().apply {
        for (entry in items) {
            if (entry.action == TrayAction.SYNC || entry.action == TrayAction.QUIT) addSeparator()
            add(MenuItem(entry.title).apply {
                isEnabled = entry.enabled
                addActionListener { onMenuAction(entry.action) }
            })
        }
    }

    override fun hide() {
        icon?.let(tray::remove)
        icon = null
        imageKey = null
        currentMenu = emptyList()
    }
}
