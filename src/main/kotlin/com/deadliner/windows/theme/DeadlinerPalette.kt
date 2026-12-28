package com.deadliner.windows.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.deadliner.windows.i18n.tr
import kotlin.math.roundToInt

/**
 * 调色板（08 §9.1，Mac `DeadlinerPalette`）。表面色取自系统语义色、品牌与状态色取自系统命名色，
 * 数值固定用 design-tokens.json 里的 macOS 实测值，不跟随 Windows 的强调色（08 §9.1 末段）。
 */
@Immutable
data class DeadlinerPalette(
    val isDark: Boolean,
    val pageBg: Color,
    val groupBg: Color,
    val fieldBg: Color,
    val segmentedBg: Color,
    val segmentedSelected: Color,
    val searchBg: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val cardBase: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val error: Color,
    val abandoned: Color,
    val accentFab: Color,
    val completedCheck: Color,
    /** 用户在设置中自定义的状态色；没有的状态用默认色。 */
    val statusOverrides: Map<IndicatorStatus, Color> = emptyMap(),
) {
    /** SwiftUI 命名色（Color.indigo 等）在当前深浅色下的值。 */
    val system: Tokens.SystemColorSet get() = Tokens.SystemColors.of(isDark)

    /** NSColor 语义色在当前深浅色下的值（tertiaryLabel、separator 等）。 */
    val semantic: Tokens.SemanticColorSet get() = Tokens.SemanticColors.of(isDark)

    companion object {
        private fun from(p: Tokens.PaletteColors) = DeadlinerPalette(
            isDark = p.isDark,
            pageBg = p.pageBg, groupBg = p.groupBg, fieldBg = p.fieldBg, segmentedBg = p.segmentedBg,
            segmentedSelected = p.segmentedSelected, searchBg = p.searchBg,
            onSurface = p.onSurface, onSurfaceVariant = p.onSurfaceVariant, cardBase = p.cardBase,
            primary = p.primary, secondary = p.secondary, tertiary = p.tertiary, error = p.error,
            abandoned = p.abandoned, accentFab = p.accentFab, completedCheck = p.completedCheck,
        )

        val light = from(Tokens.Palette.light)
        val dark = from(Tokens.Palette.dark)

        /** 主题色不是经典时，primary 与 accentFab 都换成主题色（08 §9.2）。 */
        fun of(isDark: Boolean, accent: ThemeAccent = ThemeAccent.CLASSIC, statusOverrides: Map<IndicatorStatus, Color> = emptyMap()): DeadlinerPalette {
            val base = if (isDark) dark else light
            val color = accent.color(isDark)
            val themed = if (color == null) base else base.copy(primary = color, accentFab = color)
            return if (statusOverrides.isEmpty()) themed else themed.copy(statusOverrides = statusOverrides)
        }
    }
}

/** 当前窗口的调色板（Mac `@Environment(\.palette)`）。 */
val LocalPalette = staticCompositionLocalOf { DeadlinerPalette.light }

/**
 * SwiftUI `Color.opacity(_:)` 的写法：在颜色自身的不透明度上**相乘**，不是替换。
 * 调色板里的 `onSurface`（labelColor，0.85）、`onSurfaceVariant` 等本身就带透明度，Mac 写 `t.onSurface.opacity(0.8)`
 * 得到的是 0.85 × 0.8 = 0.68；照抄 Mac 时用它，不要用 `copy(alpha = 0.8f)`。
 */
fun Color.opacity(factor: Float): Color = copy(alpha = alpha * factor)

/**
 * 任务状态色（08 §9.3，Mac `IndicatorStatus`）。顺序即设置里的顺序。
 * 「未开始」（开始时间还没到）默认与「进行中」同色，可以在设置中单独改。
 */
enum class IndicatorStatus(val storageValue: String) {
    NOT_STARTED("notStarted"), UNDERGO("undergo"), NEAR("near"), PASSED("passed"), COMPLETED("completed"),
    COMPLETED_AHEAD("completedAhead"), COMPLETED_EARLY("completedEarly"), ABANDONED("abandoned");

    val title: String get() = tr(Tokens.IndicatorStatus.titles.getValue(storageValue))

    class Colors(val indicator: Color, val indicatorStart: Color, val overlay: Color, val base: Color)

    fun colors(t: DeadlinerPalette): Colors {
        val role = solid(t)
        val alphas = Tokens.IndicatorStatus.alphas.getValue(storageValue)
        return Colors(
            indicator = role.copy(alpha = role.alpha * alphas.indicatorAlpha),
            indicatorStart = role.copy(alpha = role.alpha * alphas.indicatorAlpha * 0.45f),
            overlay = role.copy(alpha = role.alpha * alphas.backgroundAlpha),
            base = t.cardBase,
        )
    }

    /** 星标、状态圆点用的不透明色。 */
    fun solid(t: DeadlinerPalette): Color = t.statusOverrides[this] ?: defaultColor(t)

    /** 没有自定义时的状态色。超前、提前完成彼此、以及与「已完成」都能明显区分。 */
    fun defaultColor(t: DeadlinerPalette): Color = when (this) {
        NOT_STARTED, UNDERGO -> t.primary
        NEAR -> t.tertiary
        PASSED -> t.error
        COMPLETED -> t.secondary
        COMPLETED_AHEAD -> t.system.indigo
        COMPLETED_EARLY -> t.system.teal
        ABANDONED -> t.abandoned
    }

    companion object {
        fun fromStorage(raw: String): IndicatorStatus? = entries.firstOrNull { it.storageValue == raw }
    }
}

/**
 * 自定义状态色 `task.statusColors`（08 §9.3）：只存本机、不同步，格式 `undergo=#RRGGBB;near=#RRGGBB`。
 */
object StatusColorSettings {
    const val STORAGE_KEY = Tokens.StatusColorSettings.storageKey

    fun decode(raw: String): Map<IndicatorStatus, Color> {
        val result = LinkedHashMap<IndicatorStatus, Color>()
        for (pair in raw.split(';')) {
            if (pair.isEmpty()) continue
            val separator = pair.indexOf('=')
            if (separator < 0) continue
            val status = IndicatorStatus.fromStorage(pair.substring(0, separator)) ?: continue
            val color = parseHexColor(pair.substring(separator + 1)) ?: continue
            result[status] = color
        }
        return result
    }

    /** 设置或清除（null）某个状态的颜色，返回新的保存值（按状态顺序写出）。 */
    fun updating(raw: String, status: IndicatorStatus, color: Color?): String {
        val hexes = decode(raw).mapValues { hex(it.value) }.toMutableMap()
        if (color == null) hexes.remove(status) else hexes[status] = hex(color)
        return IndicatorStatus.entries.mapNotNull { s -> hexes[s]?.let { "${s.storageValue}=$it" } }.joinToString(";")
    }

    /** sRGB，每个分量 round(clamp(v,0,1)×255)，大写 `#RRGGBB`。 */
    fun hex(color: Color): String {
        fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255).roundToInt()
        return String.format("#%02X%02X%02X", byte(color.red), byte(color.green), byte(color.blue))
    }
}

/** 解析 `#RRGGBB`（可不带 #，分类颜色也用它）；格式不对返回 null。 */
fun parseHexColor(text: String): Color? {
    val trimmed = text.removePrefix("#")
    if (trimmed.length != 6 || trimmed.any { it.digitToIntOrNull(16) == null }) return null
    return Color(0xFF000000 or trimmed.toLong(16))
}
