package com.deadliner.windows.theme

import androidx.compose.ui.graphics.Color
import com.deadliner.windows.i18n.tr

/**
 * 外观相关的枚举设置（08 §9、01 §2.17）。存储值、默认值、显示名与 Mac 相同；
 * 读到无法识别的值一律按默认值处理（08 §9.12）。
 */

/** 深浅色 `appearance`：跟随系统 / 浅色 / 深色（设置界面在 07；Mac `AppearanceMode`，SettingsView.swift:6-23）。 */
enum class Appearance(val storageValue: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark");

    /** 显示名：外观设置的「深浅色」下拉、设置卡片总览的外观卡状态。 */
    val title: String
        get() = when (this) {
            SYSTEM -> tr("跟随系统")
            LIGHT -> tr("浅色")
            DARK -> tr("深色")
        }

    companion object {
        const val STORAGE_KEY = "appearance"
        val DEFAULT = SYSTEM
        fun fromStorage(raw: String?): Appearance = entries.firstOrNull { it.storageValue == raw } ?: DEFAULT
    }
}

/** 主题色 `theme.accent`（08 §9.2）。经典不替换主色，系统控件强调色用 controlAccentColor（A20）。 */
enum class ThemeAccent(val storageValue: String) {
    CLASSIC("classic"), COOL("cool"), BLUE("blue"), BROWN("brown"), CYAN("cyan"), GRAY("gray"), GREEN("green"),
    INDIGO("indigo"), MINT("mint"), ORANGE("orange"), PINK("pink"), PURPLE("purple"), RED("red"), TEAL("teal"),
    YELLOW("yellow");

    private val token: Tokens.AccentValue get() = Tokens.ThemeAccent.values.getValue(storageValue)

    /** 显示名（中文原文即 key）。 */
    val displayName: String get() = tr(token.displayName)

    /** 主色；经典为 null。 */
    fun color(isDark: Boolean): Color? = if (isDark) token.dark else token.light

    /** 「幻彩」浮光的三种颜色。 */
    val glowColors: List<Color> get() = token.glowColors

    companion object {
        val DEFAULT = CLASSIC
        fun fromStorage(raw: String?): ThemeAccent = entries.firstOrNull { it.storageValue == raw } ?: DEFAULT
    }
}

/** 顶部浮光风格 `theme.glowStyle`（08 §9.4）。 */
enum class GlowStyle(val storageValue: String) {
    IMMERSIVE("immersive"), VIVID("vivid"), OFF("off");

    val displayName: String get() = tr(Tokens.GlowStyle.values.getValue(storageValue))

    companion object {
        val DEFAULT = IMMERSIVE
        fun fromStorage(raw: String?): GlowStyle = entries.firstOrNull { it.storageValue == raw } ?: DEFAULT
    }
}

/** 显示大小 `display.scale`（08 §9.9）：只缩放主窗口的侧栏与页面内容。 */
enum class DisplayScale(val storageValue: String) {
    COMPACT("compact"), SLIGHTLY_COMPACT("slightlyCompact"), STANDARD("standard"), SLIGHTLY_LARGE("slightlyLarge"), LARGE("large");

    private val token: Tokens.DisplayScaleValue get() = Tokens.DisplayScale.values.getValue(storageValue)
    val title: String get() = tr(token.title)
    val factor: Float get() = token.factor

    companion object {
        val DEFAULT = STANDARD
        fun fromStorage(raw: String?): DisplayScale = entries.firstOrNull { it.storageValue == raw } ?: DEFAULT
    }
}

/** 卡片列数 `cards.layout`（08 §9.8）。 */
enum class CardLayout(val storageValue: String) {
    SINGLE("single"), DOUBLE("double"), TRIPLE("triple");

    private val token: Tokens.CardLayoutValue get() = Tokens.CardLayout.values.getValue(storageValue)
    val title: String get() = tr(token.title)
    val columnCount: Int get() = token.columnCount
    val maxContentWidth: Float get() = token.maxContentWidth

    companion object {
        val DEFAULT = SINGLE
        fun fromStorage(raw: String?): CardLayout = entries.firstOrNull { it.storageValue == raw } ?: DEFAULT
    }
}
