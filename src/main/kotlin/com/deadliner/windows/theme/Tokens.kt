// 设计令牌：design-tokens.json 的 Kotlin 版。初版由脚本按 JSON 生成后入库，之后手工维护。
// 字段名沿用 JSON 键名；DesignTokensTest 读 reference/design-tokens.json 逐项校验，Mac 改了 JSON 测试会失败，提醒跟进。
// 单位按 A6：1 pt = 1 dp，字号 1 pt = 1 sp；时长为秒。JSON 里写成说明文字的项照说明手写（见各处注释）。
@file:Suppress("ConstPropertyName", "PropertyName", "ObjectPropertyName")

package com.deadliner.windows.theme

import androidx.compose.ui.graphics.Color

object Tokens {
    /** SwiftUI 命名色（Color.blue 等）在 macOS 27.2.1 上的实测值。 */
    class SystemColorSet(val blue: Color, val green: Color, val orange: Color, val red: Color, val gray: Color, val indigo: Color, val teal: Color, val brown: Color, val cyan: Color, val mint: Color, val pink: Color, val purple: Color, val yellow: Color, val white: Color, val black: Color) {
        /** 按 JSON 里的名字取色（如 iconTileTints、celebration.colors 引用的 "yellow"）。 */
        fun named(name: String): Color = when (name) {
            "blue" -> blue
            "green" -> green
            "orange" -> orange
            "red" -> red
            "gray" -> gray
            "indigo" -> indigo
            "teal" -> teal
            "brown" -> brown
            "cyan" -> cyan
            "mint" -> mint
            "pink" -> pink
            "purple" -> purple
            "yellow" -> yellow
            "white" -> white
            "black" -> black
            else -> throw IllegalArgumentException("unknown system color: $name")
        }
    }
    object SystemColors {
        val light = SystemColorSet(blue = Color(0xFF0088FF), green = Color(0xFF34C759), orange = Color(0xFFFF8D28), red = Color(0xFFFF383C), gray = Color(0xFF8E8E93), indigo = Color(0xFF6155F5), teal = Color(0xFF00C3D0), brown = Color(0xFFAC7F5E), cyan = Color(0xFF00C0E8), mint = Color(0xFF00C8B3), pink = Color(0xFFFF2D55), purple = Color(0xFFCB30E0), yellow = Color(0xFFFFCC00), white = Color(0xFFFFFFFF), black = Color(0xFF000000))
        val dark = SystemColorSet(blue = Color(0xFF0091FF), green = Color(0xFF30D158), orange = Color(0xFFFF9230), red = Color(0xFFFF4245), gray = Color(0xFF98989D), indigo = Color(0xFF6D7CFF), teal = Color(0xFF00D2E0), brown = Color(0xFFB78A66), cyan = Color(0xFF3CD3FE), mint = Color(0xFF00DAC3), pink = Color(0xFFFF375F), purple = Color(0xFFDB34F2), yellow = Color(0xFFFFD600), white = Color(0xFFFFFFFF), black = Color(0xFF000000))
        fun of(isDark: Boolean) = if (isDark) dark else light
    }
    /** NSColor 语义色实测值。controlAccentColor 是经典主题下系统控件的强调色。 */
    class SemanticColorSet(val windowBackgroundColor: Color, val controlBackgroundColor: Color, val quaternaryLabelColor: Color, val labelColor: Color, val secondaryLabelColor: Color, val tertiaryLabelColor: Color, val separatorColor: Color, val controlAccentColor: Color)
    object SemanticColors {
        val light = SemanticColorSet(windowBackgroundColor = Color(0xFFFFFFFF), controlBackgroundColor = Color(0xFFFFFFFF), quaternaryLabelColor = Color(0x19000000), labelColor = Color(0xD8000000), secondaryLabelColor = Color(0x7F000000), tertiaryLabelColor = Color(0x42000000), separatorColor = Color(0x1A000000), controlAccentColor = Color(0xFF007AFF))
        val dark = SemanticColorSet(windowBackgroundColor = Color(0xFF1E1E1E), controlBackgroundColor = Color(0xFF1E1E1E), quaternaryLabelColor = Color(0x19FFFFFF), labelColor = Color(0xD8FFFFFF), secondaryLabelColor = Color(0x8CFFFFFF), tertiaryLabelColor = Color(0x3FFFFFFF), separatorColor = Color(0x1FFFFFFF), controlAccentColor = Color(0xFF007AFF))
        fun of(isDark: Boolean) = if (isDark) dark else light
    }
    /** 系统分组表单 Form(.grouped) 的近似实测值（弹窗表单用）。 */
    class GroupedFormColors(val background: Color, val groupBackground: Color, val rowSeparator: Color)
    object GroupedForm {
        val light = GroupedFormColors(background = Color(0xFFFFFFFF), groupBackground = Color(0xFFF9F9F9), rowSeparator = Color(0xFFEFEFEF))
        val dark = GroupedFormColors(background = Color(0xFF282828), groupBackground = Color(0xFF313131), rowSeparator = Color(0xFF3E3E3E))
        const val groupInsetHorizontal = 20.0f
        const val groupCornerRadiusApprox = 10.0f
        const val rowHeightApprox = 36.0f
        const val rowSeparatorWidth = 1.0f
        const val sectionHeaderBlockHeightApprox = 46.0f
        fun of(isDark: Boolean) = if (isDark) dark else light
    }
    /** DeadlinerPalette.light / .dark 的取值；主题色替换和自定义状态色在 DeadlinerPalette 里处理。 */
    class PaletteColors(val isDark: Boolean, val pageBg: Color, val groupBg: Color, val fieldBg: Color, val segmentedBg: Color, val segmentedSelected: Color, val searchBg: Color, val onSurface: Color, val onSurfaceVariant: Color, val cardBase: Color, val primary: Color, val secondary: Color, val tertiary: Color, val error: Color, val abandoned: Color, val accentFab: Color, val completedCheck: Color)
    object Palette {
        val light = PaletteColors(isDark = false, pageBg = Color(0xFFFFFFFF), groupBg = Color(0xFFFFFFFF), fieldBg = Color(0x0D000000), segmentedBg = Color(0x0F000000), segmentedSelected = Color(0xFFFFFFFF), searchBg = Color(0x0D000000), onSurface = Color(0xD8000000), onSurfaceVariant = Color(0x7F000000), cardBase = Color(0xFFFFFFFF), primary = Color(0xFF0088FF), secondary = Color(0xFF34C759), tertiary = Color(0xFFFF8D28), error = Color(0xFFFF383C), abandoned = Color(0xFF8E8E93), accentFab = Color(0xFFFF6D6D), completedCheck = Color(0xFF34C759))
        val dark = PaletteColors(isDark = true, pageBg = Color(0xFF1E1E1E), groupBg = Color(0xFF1E1E1E), fieldBg = Color(0x0DFFFFFF), segmentedBg = Color(0x0FFFFFFF), segmentedSelected = Color(0xFF1E1E1E), searchBg = Color(0x0DFFFFFF), onSurface = Color(0xD8FFFFFF), onSurfaceVariant = Color(0x8CFFFFFF), cardBase = Color(0xFF1E1E1E), primary = Color(0xFF0091FF), secondary = Color(0xFF30D158), tertiary = Color(0xFFFF9230), error = Color(0xFFFF4245), abandoned = Color(0xFF98989D), accentFab = Color(0xFFFF6D6D), completedCheck = Color(0xFF30D158))
        /** Mac 源码里没用到的两个字段。 */
        val unusedInMacSources = listOf("searchBg", "segmentedSelected")
    }
    /** 任务卡片状态色的透明度；默认色规则见 IndicatorStatus.defaultColor。 */
    class StatusAlphas(val indicatorAlpha: Float, val indicatorStartAlpha: Float, val backgroundAlpha: Float)
    object IndicatorStatus {
        val order = listOf("notStarted", "undergo", "near", "passed", "completed", "completedAhead", "completedEarly", "abandoned")
        val titles = mapOf("notStarted" to "未开始", "undergo" to "进行中", "near" to "即将到期", "passed" to "已逾期", "completed" to "已完成", "completedAhead" to "超前完成", "completedEarly" to "提前完成", "abandoned" to "已放弃")
        /** 默认色的来源（palette.xxx 或 systemColors.xxx）。 */
        val defaultColor = mapOf("notStarted" to "palette.primary", "undergo" to "palette.primary", "near" to "palette.tertiary", "passed" to "palette.error", "completed" to "palette.secondary", "completedAhead" to "systemColors.indigo", "completedEarly" to "systemColors.teal", "abandoned" to "palette.abandoned")
        val alphas = mapOf(
            "notStarted" to StatusAlphas(0.55f, 0.2475f, 0.18f),
            "undergo" to StatusAlphas(0.55f, 0.2475f, 0.18f),
            "near" to StatusAlphas(0.65f, 0.2925f, 0.2f),
            "passed" to StatusAlphas(0.65f, 0.2925f, 0.2f),
            "completed" to StatusAlphas(0.65f, 0.2925f, 0.2f),
            "completedAhead" to StatusAlphas(0.65f, 0.2925f, 0.2f),
            "completedEarly" to StatusAlphas(0.65f, 0.2925f, 0.2f),
            "abandoned" to StatusAlphas(0.65f, 0.2925f, 0.18f),
        )
    }
    object StatusColorSettings {
        const val storageKey = "task.statusColors"
        const val default = ""
        const val syncs = false
    }
    /** 主题色。color 为 null 表示经典（不替换 primary；系统控件用 semanticColors.controlAccentColor，A20）。 */
    class AccentValue(val displayName: String, val light: Color?, val dark: Color?, val glowColors: List<Color>)
    object ThemeAccent {
        const val storageKey = "theme.accent"
        const val default = "classic"
        val order = listOf("classic", "cool", "blue", "brown", "cyan", "gray", "green", "indigo", "mint", "orange", "pink", "purple", "red", "teal", "yellow")
        val values = mapOf(
            "classic" to AccentValue("经典", null, null, listOf(Color(0xFF6AA9FF), Color(0xFFFF6AE6), Color(0xFFFFC36A))),
            "cool" to AccentValue("冷调", Color(0xFF7F9CB9), Color(0xFF7F9CB9), listOf(Color(0xFF7F9CB9), Color(0xFF8DAECF), Color(0xFFB7CCD9))),
            "blue" to AccentValue("晴空", Color(0xFF0088FF), Color(0xFF0091FF), listOf(Color(0xFF7B8CFF), Color(0xFF6FD3FF), Color(0xFFA5C8FF))),
            "brown" to AccentValue("琥珀", Color(0xFFAC7F5E), Color(0xFFB78A66), listOf(Color(0xFFB07D52), Color(0xFFD59A73), Color(0xFFF4C58C))),
            "cyan" to AccentValue("冰川", Color(0xFF00C0E8), Color(0xFF3CD3FE), listOf(Color(0xFF78E7FF), Color(0xFFA5FFF4), Color(0xFF8FD8FF))),
            "gray" to AccentValue("雾灰", Color(0xFF8E8E93), Color(0xFF98989D), listOf(Color(0xFF94A3B8), Color(0xFFC0CAD6), Color(0xFFE2E8F0))),
            "green" to AccentValue("森屿", Color(0xFF34C759), Color(0xFF30D158), listOf(Color(0xFF6EE7B7), Color(0xFFB7F27D), Color(0xFF8EEBC4))),
            "indigo" to AccentValue("深海", Color(0xFF6155F5), Color(0xFF6D7CFF), listOf(Color(0xFF8B7CFF), Color(0xFF6AC7FF), Color(0xFFA99CFF))),
            "mint" to AccentValue("薄荷", Color(0xFF00C8B3), Color(0xFF00DAC3), listOf(Color(0xFF83F7D5), Color(0xFFC6FFE4), Color(0xFF9DF2E0))),
            "orange" to AccentValue("落日", Color(0xFFFF8D28), Color(0xFFFF9230), listOf(Color(0xFFFF8A65), Color(0xFFFFD36E), Color(0xFFFFAF7A))),
            "pink" to AccentValue("樱语", Color(0xFFFF2D55), Color(0xFFFF375F), listOf(Color(0xFFFF8AD8), Color(0xFFFFC38F), Color(0xFFFFA6E2))),
            "purple" to AccentValue("暮紫", Color(0xFFCB30E0), Color(0xFFDB34F2), listOf(Color(0xFFD28BFF), Color(0xFF8FA8FF), Color(0xFFC3A1FF))),
            "red" to AccentValue("绯红", Color(0xFFFF383C), Color(0xFFFF4245), listOf(Color(0xFFFF7A8A), Color(0xFFFFB86A), Color(0xFFFF9C9C))),
            "teal" to AccentValue("潮汐", Color(0xFF00C3D0), Color(0xFF00D2E0), listOf(Color(0xFF66E3D7), Color(0xFFA6FFF1), Color(0xFF7FD9E8))),
            "yellow" to AccentValue("晨光", Color(0xFFFFCC00), Color(0xFFFFD600), listOf(Color(0xFFFFD95A), Color(0xFFFFF1A8), Color(0xFFFFE27F))),
        )
    }
    object GlowStyle {
        const val storageKey = "theme.glowStyle"
        const val default = "immersive"
        val values = mapOf("immersive" to "沉浸", "vivid" to "幻彩", "off" to "关闭")
        val order = listOf("immersive", "vivid", "off")
    }
    /** 顶部氛围光。渐变层的结构（沉浸三层、幻彩三层、遮罩）照 JSON 的说明手写在 TopAtmosphere 组件里。 */
    object TopAtmosphere {
        const val height = 300.0f
        const val strengthLight = 0.18f
        const val strengthDark = 0.32f
        const val vividStrengthMultiplier = 1.25f
        const val animationDuration = 0.24f
        /** 自上而下的透明度遮罩 (位置, 不透明度)。 */
        val maskAlphaStops = listOf(0.0f to 1.0f, 0.5f to 1.0f, 1.0f to 0.0f)
        /** 专注记录页的氛围光颜色（JSON `topAtmosphere.pageTones.focus`，Mac `Features/Focus/FocusView.swift:18`）；其余页面取调色板的颜色。 */
        val focusTone = Color(0xFF10B981)
    }
    object Radius {
        const val card = 28.0f
        const val group = 20.0f
        const val field = 16.0f
        const val dialog = 28.0f
        const val CategoryChip = 10.0f
        const val CountPill = 12.0f
        const val monthGridCell = 7.0f
        const val timeField = 7.0f
        const val groupedFormGroupApprox = 10.0f
        /** IconTile：size × 0.27（JSON 为说明文字）。 */
        const val iconTileFactor = 0.27f
    }
    object Card {
        const val height = 76.0f
        const val padX = 16.0f
        const val padY = 12.0f
        const val gap = 10.0f
        const val minColumnWidth = 340.0f
    }
    class CardLayoutValue(val title: String, val columnCount: Int, val maxContentWidth: Float)
    object CardLayout {
        const val storageKey = "cards.layout"
        const val default = "single"
        val values = mapOf(
            "single" to CardLayoutValue("单列", 1, 760.0f),
            "double" to CardLayoutValue("双列", 2, 1320.0f),
            "triple" to CardLayoutValue("三列", 3, 1800.0f),
        )
        const val columnSpacing = 10.0f
        const val rowSpacing = 10.0f
        const val legacyScrollerWidth = 17.0f
        const val overlayScrollerWidth = 0.0f
    }
    class DisplayScaleValue(val title: String, val factor: Float)
    object DisplayScale {
        const val storageKey = "display.scale"
        const val default = "standard"
        val order = listOf("compact", "slightlyCompact", "standard", "slightlyLarge", "large")
        val values = mapOf(
            "compact" to DisplayScaleValue("更紧凑", 0.85f),
            "slightlyCompact" to DisplayScaleValue("稍紧凑", 0.92f),
            "standard" to DisplayScaleValue("标准", 1.0f),
            "slightlyLarge" to DisplayScaleValue("稍大", 1.1f),
            "large" to DisplayScaleValue("更大", 1.2f),
        )
    }
    class TextStyleToken(val size: Float, val weight: Int)
    object Typography {
        const val regular = 400
        const val medium = 500
        const val semibold = 600
        const val bold = 700
        /** SwiftUI 文本样式在 macOS 上的字号（实测），1 pt = 1 sp。 */
        val textStyles = mapOf(
            "largeTitle" to TextStyleToken(26.0f, 400),
            "title" to TextStyleToken(22.0f, 400),
            "title2" to TextStyleToken(17.0f, 400),
            "title3" to TextStyleToken(15.0f, 400),
            "headline" to TextStyleToken(13.0f, 700),
            "subheadline" to TextStyleToken(11.0f, 400),
            "body" to TextStyleToken(13.0f, 400),
            "callout" to TextStyleToken(12.0f, 400),
            "footnote" to TextStyleToken(10.0f, 400),
            "caption" to TextStyleToken(10.0f, 400),
            "caption2" to TextStyleToken(10.0f, 500),
        )
        // typography.components 的字号随各组件手写（见组件源码注释），DesignTokensTest 列为待各模块接入。
    }
    object Spacing {
        object page {
            const val paddingHorizontal = 24.0f
            const val paddingTop = 16.0f
            const val archivePaddingBottom = 32.0f
        }
        object ArchiveContent {
            const val sectionSpacing = 18.0f
            const val sectionTitleLeading = 4.0f
            const val emptyStateSpacing = 10.0f
        }
        object GroupedSection {
            const val titleSpacing = 6.0f
            const val titleLeading = 14.0f
            const val contentPaddingVertical = 6.0f
        }
        object GroupedRow {
            const val spacing = 12.0f
            const val paddingHorizontal = 14.0f
            const val minHeight = 44.0f
            const val trailingSpacerMin = 8.0f
            const val iconSize = 26.0f
        }
        object CategoryChip {
            const val iconTextSpacing = 4.0f
            const val paddingHorizontal = 6.0f
            const val height = 20.0f
            const val maxWidth = 128.0f
        }
        object CountPill {
            const val paddingHorizontal = 6.0f
            const val height = 20.0f
        }
        object FlowLayout {
            const val defaultSpacing = 8.0f
            const val colorSwatchSpacing = 10.0f
            const val iconGridSpacing = 8.0f
            const val sectionPaddingVertical = 4.0f
        }
        object CategoryRow {
            const val spacing = 12.0f
            const val iconSize = 26.0f
        }
        object CategoryContentsRow {
            const val spacing = 10.0f
            const val dotSize = 10.0f
        }
        object CategoryFormView {
            const val iconButtonSize = 34.0f
        }
        object ColorSwatch {
            const val size = 24.0f
            const val ringOutset = 4.0f
            const val ringWidth = 2.5f
        }
        object CategoryChoiceChip {
            const val iconTextSpacing = 4.0f
            const val paddingHorizontal = 10.0f
            const val height = 26.0f
        }
        object DeadlinerDatePicker {
            const val iconTextSpacing = 6.0f
            const val paddingHorizontal = 10.0f
            const val height = 26.0f
        }
        object DeadlinerDatePickerPanel {
            const val spacing = 12.0f
            const val padding = 14.0f
            const val width = 332.0f
            const val chipRowSpacing = 6.0f
            const val timeRowSpacerMin = 4.0f
            const val timeFieldWidth = 52.0f
            const val timeFieldHeight = 26.0f
        }
        object PickerChip {
            const val paddingHorizontal = 9.0f
            const val height = 26.0f
        }
        object DeadlinerMonthGrid {
            const val verticalSpacing = 6.0f
            const val columnSpacing = 4.0f
            const val cellHeight = 30.0f
            const val pageButtonSize = 26.0f
            const val rows = 6
            const val columns = 7
        }
        object DateRangeSheet {
            const val spacing = 16.0f
            const val padding = 20.0f
            const val presetSpacing = 8.0f
            const val presetPaddingHorizontal = 10.0f
            const val presetHeight = 26.0f
            const val gridSpacing = 20.0f
            const val gridsWidth = 580.0f
            const val summarySpacing = 2.0f
        }
        object IconTile {
            const val defaultSize = 20.0f
            const val sidebarSize = 20.0f
            const val settingsCardSize = 38.0f
            const val settingsHeaderSize = 40.0f
        }
        object sheets {
            object CategoryBrowserSheet {
                const val width = 520.0f
                const val height = 600.0f
            }
            object CategoryManagerSheet {
                const val width = 480.0f
                const val height = 560.0f
            }
            object NewCategorySheet {
                const val width = 480.0f
                const val height = 560.0f
            }
            object TaskEditorSheet {
                const val width = 520.0f
                const val height = 640.0f
            }
        }
        object mainWindow {
            const val minWidth = 820.0f
            const val minHeight = 520.0f
            object sidebarWidth {
                const val min = 180.0f
                const val ideal = 210.0f
                const val max = 280.0f
            }
        }
    }
    class ShadowToken(val color: Color, val alpha: Float, val radius: Float, val x: Float, val y: Float)
    object Shadow {
        val cardHoverLiftRest = ShadowToken(Color(0xFF000000), 0.04f, 1.0f, 0.0f, 1.0f)
        val cardHoverLiftHover = ShadowToken(Color(0xFF000000), 0.08f, 7.0f, 0.0f, 4.0f)
        /** 深色模式没有卡片阴影（JSON 里 dark.rest / dark.hover 为 null）。 */
        const val cardHoverOffsetY = -1.0f
        val glassFallback = ShadowToken(Color(0xFF000000), 0.12f, 6.0f, 0.0f, 3.0f)
        val IconTile = ShadowToken(Color(0xFF000000), 0.12f, 0.5f, 0.0f, 0.5f)
    }
    /** 玻璃回退样式（Windows 统一用它；见 Glass.kt）。 */
    object Glass {
        /**
         * 系统毛玻璃（`.regularMaterial`）的底色，不透明。JSON 里没有：从 `menubar-dashboard-*-legacy` 参考图量出来的（转 sRGB 后
         * 面板内部浅 241、深 35，描边处正好是它叠白 12%），取代 JSON `glass.windowsSuggestion` 的「cardBase 85%」（08 gaps N5）。
         */
        val materialLight = Color(0xFFF1F1F1)
        val materialDark = Color(0xFF232323)
        const val tintFillAlpha = 0.85f
        val borderColor = Color(0xFFFFFFFF)
        const val borderAlpha = 0.12f
        const val borderWidth = 0.5f
    }
    object Animation {
        const val cardHoverLiftDuration = 0.15f
        const val topAtmosphereDuration = 0.24f
        const val celebrationDuration = 1.8f
        const val celebrationFadeOutLast = 0.6f
        const val taskCardSweepDuration = 0.8f
        const val undoToastDuration = 0.2f
        const val undoToastVisibleSeconds = 5.0f
        const val mottoDuration = 0.4f
    }
    object Celebration {
        const val storageKey = "celebration.enabled"
        const val default = true
        const val particleCount = 90
        const val duration = 1.8f
        const val fadeOutLast = 0.6f
        const val gravity = 0.9f
        const val startLeftX = 0.05f
        const val startRightX = 0.95f
        const val startY = 0.02f
        const val velocityXMin = 0.15f
        const val velocityXMax = 0.65f
        const val velocityYMin = -0.15f
        const val velocityYMax = 0.35f
        const val spinRadPerSecondMin = -8.0f
        const val spinRadPerSecondMax = 8.0f
        const val sizeMin = 5.0f
        const val sizeMax = 10.0f
        /** systemColors 里的名字，按深浅色取值。 */
        val colors = listOf("red", "orange", "yellow", "green", "mint", "blue", "indigo", "pink", "purple")
        /** 落到窗口底部以下这么多时不再绘制。 */
        const val cullBelow = 20f
    }
    object CategoryColors {
        val values = listOf("#3B82F6", "#8B5CF6", "#10B981", "#EF4444", "#F59E0B", "#EC4899", "#06B6D4", "#6366F1")
        const val default = "#3B82F6"
    }
    object CategoryIcons {
        val order = listOf("folder", "inbox_tray", "briefcase", "office_building", "book", "education", "edit", "home", "shopping", "dining", "coffee", "health", "medical", "running", "fitness", "payment_card", "cash", "analytics", "group", "family", "creativity", "camera", "music", "reading", "inspiration", "calendar", "time", "flag", "idea", "travel", "flight", "gaming", "tools", "construction", "nature", "tag")
        const val default = "folder"
        /** Mac 显示的 SF Symbol（只作对照）。Windows 实际用的 Fluent 图标见 ui/icons/AppIcons.kt。 */
        val sfSymbol = mapOf("folder" to "folder", "inbox_tray" to "tray", "briefcase" to "briefcase", "office_building" to "building.2", "book" to "book", "education" to "graduationcap", "edit" to "pencil", "home" to "house", "shopping" to "cart", "dining" to "fork.knife", "coffee" to "cup.and.saucer", "health" to "heart", "medical" to "stethoscope", "running" to "figure.run", "fitness" to "dumbbell", "payment_card" to "creditcard", "cash" to "banknote", "analytics" to "chart.bar", "group" to "person.3", "family" to "figure.2.and.child.holdinghands", "creativity" to "paintpalette", "camera" to "camera", "music" to "music.note", "reading" to "book.closed", "inspiration" to "sparkles", "calendar" to "calendar", "time" to "clock", "flag" to "flag", "idea" to "lightbulb", "travel" to "globe", "flight" to "airplane", "gaming" to "gamecontroller", "tools" to "wrench.and.screwdriver", "construction" to "hammer", "nature" to "leaf", "tag" to "tag")
    }
    object IconTileTints {
        val pages = mapOf("today" to "yellow", "tasks" to "blue", "habits" to "green", "capture" to "orange", "overview" to "indigo", "focus" to "red", "archive" to "brown", "settings" to "gray")
        val settingsCategories = mapOf("sync" to "blue", "notifications" to "red", "lifi" to "purple", "backup" to "teal", "today" to "yellow", "menuBar" to "indigo", "taskCard" to "orange", "appearance" to "pink", "about" to "gray")
        /** 渐变：上 color × 0.85 → 下 color。 */
        const val gradientTopAlpha = 0.85f
    }
    /** 组件里写死的透明度（颜色 × alpha），深色时取 Dark。 */
    object ComponentAlphas {
        const val categoryChipBackgroundLight = 0.14f
        const val categoryChipBackgroundDark = 0.22f
        const val countPillBackground = 0.1f
        const val categoryChoiceChipUnselectedLight = 0.12f
        const val categoryChoiceChipUnselectedDark = 0.22f
        const val pickerChipUnselectedLight = 0.12f
        const val pickerChipUnselectedDark = 0.22f
        const val dateRangePresetUnselectedLight = 0.12f
        const val dateRangePresetUnselectedDark = 0.22f
        const val datePickerFieldClosedLight = 0.09f
        const val datePickerFieldClosedDark = 0.18f
        const val datePickerFieldOpenLight = 0.18f
        const val datePickerFieldOpenDark = 0.3f
        const val monthGridPageButtonLight = 0.09f
        const val monthGridPageButtonDark = 0.18f
        const val monthGridCellInRangeLight = 0.16f
        const val monthGridCellInRangeDark = 0.3f
        const val monthGridCellOther = 0.04f
        const val monthGridCellDisabledOpacity = 0.35f
        const val monthGridCellTodayStrokeWidth = 1.5f
        const val archiveTaskCardOpacity = 0.72f
        const val miuixCardBackgroundTintDefault = 0.18f
    }
}
