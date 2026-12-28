package com.deadliner.windows.theme

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.ui.components.DeadlinerScrollbar
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.SystemMotion

/** 本应用自己的外观设置（07 号规格定义界面，01 §2.17、08 §9 定义效果）。 */
@Immutable
data class AppearancePrefs(
    val appearance: Appearance = Appearance.DEFAULT,
    val fontSerif: Boolean = false,
    val displayScale: DisplayScale = DisplayScale.DEFAULT,
    val accent: ThemeAccent = ThemeAccent.DEFAULT,
    val statusOverrides: Map<IndicatorStatus, Color> = emptyMap(),
    /** 顶部浮光风格 `theme.glowStyle`（08 §9.4；Mac `TopAtmosphere` 的 `@AppStorage`）。 */
    val glowStyle: GlowStyle = GlowStyle.DEFAULT,
) {
    companion object {
        const val FONT_SERIF_KEY = "font.serif"

        fun read(settings: SettingsStore) = AppearancePrefs(
            appearance = Appearance.fromStorage(settings.string(Appearance.STORAGE_KEY)),
            fontSerif = settings.boolean(FONT_SERIF_KEY, false),
            displayScale = DisplayScale.fromStorage(settings.string(Tokens.DisplayScale.storageKey)),
            accent = ThemeAccent.fromStorage(settings.string(Tokens.ThemeAccent.storageKey)),
            statusOverrides = StatusColorSettings.decode(settings.string(StatusColorSettings.STORAGE_KEY).orEmpty()),
            glowStyle = GlowStyle.fromStorage(settings.string(Tokens.GlowStyle.storageKey)),
        )
    }
}

/** 设置变化时重新读取（Mac 的 `@AppStorage` 会自动刷新界面）。 */
@Composable
fun rememberAppearancePrefs(settings: SettingsStore): AppearancePrefs {
    val revision by settings.revision.collectAsState()
    return remember(settings, revision) { AppearancePrefs.read(settings) }
}

/** 系统控件（开关、分段控件、默认按钮等）的强调色：经典为 #007AFF，其他主题为主题色。 */
val LocalControlAccent = staticCompositionLocalOf { Tokens.SemanticColors.light.controlAccentColor }

/** 当前窗口的外观设置（顶部浮光读风格与主题的幻彩色；Mac 各视图直接读 `@AppStorage`）。 */
val LocalAppearancePrefs = staticCompositionLocalOf { AppearancePrefs() }

/** 当前窗口的正文字体族（衬线设置已套用）。 */
val LocalDeadlinerFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

/**
 * 每个窗口和弹窗根部套一次（Mac `.deadlinerTheme()` + `AppearancePreferences`）：
 * 按深浅色取调色板，非经典主题替换主色，填入自定义状态色；正文字体按「衬线字体」设置。
 *
 * @param applyFontPreference 托盘面板和「CLI 任务（只读）」窗口不受衬线设置影响（01 §2.17），传 false。
 * @param reduceMotion 减少动态效果（默认读系统「动画效果」设置；离屏截图传 true 画最终状态）。
 */
@Composable
fun DeadlinerTheme(
    prefs: AppearancePrefs,
    systemDark: Boolean = isSystemInDarkTheme(),
    applyFontPreference: Boolean = true,
    fonts: PlatformFonts = LocalPlatformFonts.current,
    reduceMotion: Boolean = SystemMotion.reduceMotion,
    content: @Composable () -> Unit,
) {
    val isDark = when (prefs.appearance) {
        Appearance.SYSTEM -> systemDark
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val palette = DeadlinerPalette.of(isDark, prefs.accent, prefs.statusOverrides)
    val controlAccent = prefs.accent.color(isDark) ?: Tokens.SemanticColors.of(isDark).controlAccentColor
    val family = if (applyFontPreference && prefs.fontSerif) fonts.serif else fonts.sans
    val semantic = Tokens.SemanticColors.of(isDark)
    val scheme = if (isDark) {
        darkColorScheme(
            primary = controlAccent, onPrimary = Color.White, background = palette.pageBg, onBackground = palette.onSurface,
            surface = palette.pageBg, onSurface = palette.onSurface, onSurfaceVariant = palette.onSurfaceVariant,
            error = palette.error, outline = semantic.separatorColor, outlineVariant = semantic.separatorColor,
        )
    } else {
        lightColorScheme(
            primary = controlAccent, onPrimary = Color.White, background = palette.pageBg, onBackground = palette.onSurface,
            surface = palette.pageBg, onSurface = palette.onSurface, onSurfaceVariant = palette.onSurfaceVariant,
            error = palette.error, outline = semantic.separatorColor, outlineVariant = semantic.separatorColor,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalPalette provides palette,
            LocalAppearancePrefs provides prefs,
            LocalReduceMotion provides reduceMotion,
            LocalPlatformFonts provides fonts,
            LocalControlAccent provides controlAccent,
            LocalDeadlinerFontFamily provides family,
            LocalContentColor provides palette.onSurface,
            LocalTextStyle provides TextStyle(fontFamily = family, fontSize = 13.sp, color = palette.onSurface),
            // 滚动条随深浅色（Compose 默认是黑色常显，深色下看不见；汇总 C13）。
            LocalScrollbarStyle provides DeadlinerScrollbar.style(isDark),
            content = content,
        )
    }
}

/**
 * SwiftUI 文本样式在 macOS 上的字号（design-tokens `typography.textStyles`，1 pt = 1 sp）。
 * 字体族取当前窗口的正文字体；颜色不设，跟随 LocalContentColor 或调用处指定。
 */
object DeadlinerType {
    @Composable
    @ReadOnlyComposable
    fun style(name: String): TextStyle {
        val token = Tokens.Typography.textStyles.getValue(name)
        return TextStyle(fontFamily = LocalDeadlinerFontFamily.current, fontSize = token.size.sp, fontWeight = FontWeight(token.weight))
    }

    val largeTitle: TextStyle @Composable @ReadOnlyComposable get() = style("largeTitle")
    val title: TextStyle @Composable @ReadOnlyComposable get() = style("title")
    val title2: TextStyle @Composable @ReadOnlyComposable get() = style("title2")
    val title3: TextStyle @Composable @ReadOnlyComposable get() = style("title3")
    val headline: TextStyle @Composable @ReadOnlyComposable get() = style("headline")
    val subheadline: TextStyle @Composable @ReadOnlyComposable get() = style("subheadline")
    val body: TextStyle @Composable @ReadOnlyComposable get() = style("body")
    val callout: TextStyle @Composable @ReadOnlyComposable get() = style("callout")
    val footnote: TextStyle @Composable @ReadOnlyComposable get() = style("footnote")
    val caption: TextStyle @Composable @ReadOnlyComposable get() = style("caption")
    val caption2: TextStyle @Composable @ReadOnlyComposable get() = style("caption2")

    /**
     * callout（12pt）一行的高度（Mac CoreText：SF Pro 12pt 一行 15pt）。胶囊里的单行文字（日期字段、面板小胶囊、分类选择）
     * 用它固定行高（[withLineHeight]），含中文时不随 PingFang 回退上移。
     */
    val calloutLineHeight: Dp = 15.dp

    /**
     * headline（13pt Bold）一行的高度：SwiftUI `Text(...).font(.headline)` 实测 16pt，中文、英文、中英混排相同
     * （2026-12-09 在 Mac 上用 NSHostingView 量；同一次实测 subheadline 14、caption 13）。
     * Compose 默认按实际用到的字体（含 PingFang 回退）排行框，标题 + 副标题两行比 Mac 高约 3pt，页面头部条和 README 外框用它固定行高。
     */
    val headlineLineHeight: Dp = 16.dp

    /** subheadline（11pt）一行的高度：SwiftUI 实测 14pt（见 [headlineLineHeight]）。 */
    val subheadlineLineHeight: Dp = 14.dp

    /** caption（10pt）一行的高度：SwiftUI 实测 13pt（见 [headlineLineHeight]）。 */
    val captionLineHeight: Dp = 13.dp

    /** title2（17pt）一行的高度：概览参考图 `desktop-*` 反推 20.5pt（月份条 20.5 + 4 + 13 = 37.5）。 */
    val title2LineHeight: Dp = 20.5.dp

    /**
     * 圆体数字（Mac `.font(.system(size:weight:design: .rounded))`，概要数字、计时、概览卡片）：字体取 [LocalPlatformFonts] 的
     * `rounded`（Windows 上是随应用打包的 Nunito，A19 b）。明确指定了圆体，所以不跟「衬线字体」设置走（同 SwiftUI）。
     * [monospacedDigits] 对应 `.monospacedDigit()`（`tnum`）。
     */
    @Composable
    @ReadOnlyComposable
    fun rounded(size: Float, weight: FontWeight, monospacedDigits: Boolean = false): TextStyle = TextStyle(
        fontFamily = LocalPlatformFonts.current.rounded,
        fontSize = size.sp,
        fontWeight = weight,
        fontFeatureSettings = if (monospacedDigits) "tnum" else null,
    )
}

/** 字重写法与 Mac 对应：`.weight(.semibold)` → [FontWeight.SemiBold]。 */
fun TextStyle.weight(weight: FontWeight): TextStyle = copy(fontWeight = weight)

/**
 * 固定行高（如 Mac 13pt 文字一行 16pt、12pt 一行 15pt）。Compose 默认按一行里实际用到的字体排行框：中文回退到 PingFang 时
 * 行框更高、居中的文字整体上移约 0.5pt（Mac 的 CoreText 不会），所以中英文、含不含中文的文字位置会不一样；固定行高后
 * 行框大致与回退字体无关。默认的 LineHeightStyle 不会把行高压到字体高度以下，所以同时指定居中、不裁剪。
 *
 * 不是精确值：Skia 按每种字体分别套行高，再取上、下伸部的最大值，一行里混用回退字体（中文、弯引号）时仍可能高 0.5–1。
 * 要求每行正好这么高的地方（重复的行、多行脚注）用 `ui/components/FixedLineText`。
 */
@Composable
@ReadOnlyComposable
fun TextStyle.withLineHeight(height: Dp): TextStyle = copy(
    lineHeight = with(LocalDensity.current) { height.toSp() },
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

