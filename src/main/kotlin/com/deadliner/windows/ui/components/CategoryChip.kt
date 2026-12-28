package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.parseHexColor
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Airplane
import io.github.composefluent.icons.regular.Book
import io.github.composefluent.icons.regular.BookOpen
import io.github.composefluent.icons.regular.Briefcase
import io.github.composefluent.icons.regular.BuildingMultiple
import io.github.composefluent.icons.regular.CalendarLtr
import io.github.composefluent.icons.regular.Camera
import io.github.composefluent.icons.regular.Cart
import io.github.composefluent.icons.regular.Clock
import io.github.composefluent.icons.regular.Color as ColorIcon
import io.github.composefluent.icons.regular.DataBarVertical
import io.github.composefluent.icons.regular.DrinkCoffee
import io.github.composefluent.icons.regular.Dumbbell
import io.github.composefluent.icons.regular.Edit
import io.github.composefluent.icons.regular.Flag
import io.github.composefluent.icons.regular.Folder
import io.github.composefluent.icons.regular.Food
import io.github.composefluent.icons.regular.Games
import io.github.composefluent.icons.regular.Globe
import io.github.composefluent.icons.regular.HatGraduation
import io.github.composefluent.icons.regular.Heart
import io.github.composefluent.icons.regular.Home
import io.github.composefluent.icons.regular.LeafOne
import io.github.composefluent.icons.regular.Lightbulb
import io.github.composefluent.icons.regular.MailInbox
import io.github.composefluent.icons.regular.Money
import io.github.composefluent.icons.regular.MusicNote1
import io.github.composefluent.icons.regular.Payment
import io.github.composefluent.icons.regular.PeopleCommunity
import io.github.composefluent.icons.regular.PeopleTeam
import io.github.composefluent.icons.regular.Run
import io.github.composefluent.icons.regular.Sparkle
import io.github.composefluent.icons.regular.Stethoscope
import io.github.composefluent.icons.regular.Tag
import io.github.composefluent.icons.regular.Wrench
import io.github.composefluent.icons.regular.WrenchScrewdriver

/**
 * 分类图标：手机端共享的语义 ID（`Tokens.CategoryIcons.order`，36 个）→ Fluent 图标（08 §8.1 对照表；
 * Mac `Features/Common/CategoryChip.swift:4-17` 的 SF Symbol 见 `Tokens.CategoryIcons.sfSymbol`）。
 * 未知 key 回退到 folder（Mac `symbol(for:)` 的 `?? "folder"`）。
 */
object CategoryIcons {
    /** 全部 key，顺序同 Mac 的图标选择网格。 */
    val keys: List<String> get() = Tokens.CategoryIcons.order

    /** 默认 key（"folder"）。 */
    const val DEFAULT: String = Tokens.CategoryIcons.default

    private val icons: Map<String, ImageVector> by lazy {
        mapOf(
            "folder" to Icons.Regular.Folder,
            "inbox_tray" to Icons.Regular.MailInbox,
            "briefcase" to Icons.Regular.Briefcase,
            "office_building" to Icons.Regular.BuildingMultiple,
            "book" to Icons.Regular.BookOpen,
            "education" to Icons.Regular.HatGraduation,
            "edit" to Icons.Regular.Edit,
            "home" to Icons.Regular.Home,
            "shopping" to Icons.Regular.Cart,
            "dining" to Icons.Regular.Food,
            "coffee" to Icons.Regular.DrinkCoffee,
            "health" to Icons.Regular.Heart,
            "medical" to Icons.Regular.Stethoscope,
            "running" to Icons.Regular.Run,
            "fitness" to Icons.Regular.Dumbbell,
            "payment_card" to Icons.Regular.Payment,
            "cash" to Icons.Regular.Money,
            "analytics" to Icons.Regular.DataBarVertical,
            "group" to Icons.Regular.PeopleTeam,
            "family" to Icons.Regular.PeopleCommunity,
            "creativity" to Icons.Regular.ColorIcon,
            "camera" to Icons.Regular.Camera,
            "music" to Icons.Regular.MusicNote1,
            "reading" to Icons.Regular.Book,
            "inspiration" to Icons.Regular.Sparkle,
            "calendar" to Icons.Regular.CalendarLtr,
            "time" to Icons.Regular.Clock,
            "flag" to Icons.Regular.Flag,
            "idea" to Icons.Regular.Lightbulb,
            "travel" to Icons.Regular.Globe,
            "flight" to Icons.Regular.Airplane,
            "gaming" to Icons.Regular.Games,
            "tools" to Icons.Regular.WrenchScrewdriver,
            "construction" to Icons.Regular.Wrench,
            "nature" to Icons.Regular.LeafOne,
            "tag" to Icons.Regular.Tag,
        )
    }

    /** key 对应的图标；null 或未知 key 用 folder。 */
    fun icon(key: String?): ImageVector = key?.let { icons[it] } ?: icons.getValue(DEFAULT)

    /** 「未分类」行的图标（Mac `tray`，`Features/Categories/CategoryBrowserSheet.swift:56`）。 */
    val uncategorized: ImageVector get() = icons.getValue("inbox_tray")

    /**
     * Mac 上这个图标按 10pt Semibold 画时的排版宽度（卡片小标签 `.system(size: 10, weight: .semibold)`、分类选择胶囊
     * `.caption.weight(.semibold)` 都是这个字号）。Fluent 图标一律是正方形方框，SF Symbol 却各有宽窄（`person.3` 21、
     * `music.note` 8.5），照方框排会让胶囊宽度和后面文字的位置偏 1～7pt；所以图标占位按这张表留宽，字形在占位里居中。
     * 2026-12-09 在 Mac（2x 屏）上用 SwiftUI `GeometryReader` 实测，与参考图 editor-* 里各胶囊的宽度一致。未知 key 同 folder。
     */
    fun symbolWidth(key: String?): Dp = (key?.let { symbolWidths[it] } ?: symbolWidths.getValue(DEFAULT)).dp

    private val symbolWidths: Map<String, Float> = mapOf(
        "folder" to 13.5f, "inbox_tray" to 14f, "briefcase" to 14f, "office_building" to 12.5f,
        "book" to 13.5f, "education" to 16f, "edit" to 10.5f, "home" to 14.5f,
        "shopping" to 13.5f, "dining" to 9.5f, "coffee" to 15.5f, "health" to 12f,
        "medical" to 15f, "running" to 11f, "fitness" to 15.5f, "payment_card" to 14f,
        "cash" to 15f, "analytics" to 15.5f, "group" to 21f, "family" to 17.5f,
        "creativity" to 14.5f, "camera" to 14.5f, "music" to 8.5f, "reading" to 11f,
        "inspiration" to 11.5f, "calendar" to 12.5f, "time" to 12.5f, "flag" to 11.5f,
        "idea" to 9f, "travel" to 12.5f, "flight" to 13f, "gaming" to 16.5f,
        "tools" to 14.5f, "construction" to 15.5f, "nature" to 13f, "tag" to 13.5f,
    )

    /**
     * 按 Mac 10pt Semibold 画这个图标时 [SymbolSlot] / [SymbolIcon] 用的字号（[symbolWidth] 同一个字号）。
     * Fluent 图标方框里的留白各不相同，同字号下多数比 SF Symbol 小，最多差三成（铅笔、音符反而大），所以逐个放缩，
     * 让墨迹与 SF 的墨迹框等大：系数 = 两者墨迹框面积比的平方根，且放缩后的高不超过 SF 墨迹高的 1.25 倍
     * （`person.3` 这类扁长的符号）。2026-12-10 实测：SF 用 SwiftUI `Image(systemName:)` 10pt Semibold（`ImageRenderer`
     * 16 倍；2 倍时房子 12 × 10.5、公文包 12 × 10，与参考图 `today-1300-light` 一致。`NSImage` 会把符号吸附到整点，偏大）、Fluent 用
     * [SymbolIcon] 离屏渲染，各取不透明度 > 0.4 的外接框。只放缩字形，占位宽不变。未知 key 同 folder。
     */
    fun glyphPointSize(key: String?): Float = 10f * (key?.let { glyphScales[it] } ?: glyphScales.getValue(DEFAULT))

    private val glyphScales: Map<String, Float> = mapOf(
        "folder" to 1.09f, "inbox_tray" to 1.07f, "briefcase" to 1.18f, "office_building" to 1.12f,
        "book" to 1.1f, "education" to 1.27f, "edit" to 0.81f, "home" to 1.18f,
        "shopping" to 1.16f, "dining" to 1.11f, "coffee" to 1.09f, "health" to 0.99f,
        "medical" to 1.19f, "running" to 0.98f, "fitness" to 0.98f, "payment_card" to 1.15f,
        "cash" to 1.14f, "analytics" to 1.19f, "group" to 1.22f, "family" to 1.25f,
        "creativity" to 1.11f, "camera" to 1.07f, "music" to 0.84f, "reading" to 1.01f,
        "inspiration" to 1.09f, "calendar" to 1.03f, "time" to 0.98f, "flag" to 0.97f,
        "idea" to 1.0f, "travel" to 0.98f, "flight" to 1.03f, "gaming" to 1.31f,
        "tools" to 1.16f, "construction" to 1.21f, "nature" to 1.16f, "tag" to 1.11f,
    )

    /** `plus`（编辑器分类区的「新建」胶囊，Mac `TaskEditorSheet.swift` 的 `CategoryChoiceChip(icon: "plus")`）按同一字号的排版宽度。 */
    val plusSymbolWidth: Dp = 10.5.dp
}

/**
 * 按 Mac SF Symbol 的排版宽度 [width] 留出的图标占位（见 [CategoryIcons.symbolWidth]）：Fluent 字形按 [pointSize] 画、
 * 在占位里水平居中，比占位宽时向两边伸出、不撑宽布局。
 */
@Composable
fun SymbolSlot(icon: ImageVector, pointSize: Float, tint: Color, width: Dp, modifier: Modifier = Modifier) {
    Box(modifier.width(width), contentAlignment = Alignment.Center) {
        SymbolIcon(icon, pointSize, tint, Modifier.wrapContentSize(unbounded = true))
    }
}

/**
 * 分类颜色：解析 `#RRGGBB`（可不带 #；Mac `Color(hexString:)`），解析失败用 [fallback]。
 * 卡片、编辑器、分类管理用 `t.primary` 作回退（`CategoryChip.swift:25`、`CategoryManagerSheet.swift:66`）；
 * 分类浏览用灰色（`CategoryBrowserSheet.swift:60`）。
 */
fun categoryColor(colorHex: String?, fallback: Color): Color = colorHex?.let(::parseHexColor) ?: fallback

/**
 * 分类小标签（Mac `CategoryChip`，`Features/Common/CategoryChip.swift:20-40`）：
 * 图标 10 SemiBold（占位宽和字形大小按 Mac SF Symbol，[CategoryIcons.symbolWidth]、[CategoryIcons.glyphPointSize]）+ 名称 11.5 SemiBold、间距 4、左右 6、高 20、圆角 10；
 * 字和图标用分类色，底为分类色 × 0.14（深色 0.22）；最宽 128，名称尾部截断，按内容收缩。
 */
@Composable
fun CategoryChip(category: CategoryItem, modifier: Modifier = Modifier) =
    CategoryChip(category.name, category.iconKey, category.colorHex, modifier)

/** 分类小标签（按字段画，用于还没有 [CategoryItem] 的场合，如编辑器里的预览）。 */
@Composable
fun CategoryChip(name: String, iconKey: String?, colorHex: String?, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val color = categoryColor(colorHex, t.primary)
    val alpha = if (t.isDark) Tokens.ComponentAlphas.categoryChipBackgroundDark else Tokens.ComponentAlphas.categoryChipBackgroundLight
    val spec = Tokens.Spacing.CategoryChip
    Row(
        modifier
            .widthIn(max = spec.maxWidth.dp)
            .height(spec.height.dp)
            .background(color.copy(alpha = alpha), RoundedCornerShape(10.dp))
            .padding(horizontal = spec.paddingHorizontal.dp),
        horizontalArrangement = Arrangement.spacedBy(spec.iconTextSpacing.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolSlot(CategoryIcons.icon(iconKey), CategoryIcons.glyphPointSize(iconKey), color, CategoryIcons.symbolWidth(iconKey))
        Text(
            name,
            style = DeadlinerType.body.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/**
 * 小胶囊（Mac `CountPill`，`CategoryChip.swift:67-80`；子任务进度、打卡次数等）：11.5 SemiBold、次要色、
 * 左右 6、高 20、底为（深色白 / 浅色黑）× 0.10、圆角 12，不截断。
 */
@Composable
fun CountPill(text: String, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val spec = Tokens.Spacing.CountPill
    val base = if (t.isDark) Color.White else Color.Black
    Box(
        modifier
            .height(spec.height.dp)
            .background(base.copy(alpha = Tokens.ComponentAlphas.countPillBackground), RoundedCornerShape(12.dp))
            .padding(horizontal = spec.paddingHorizontal.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = DeadlinerType.body.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = t.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 分类圆标（分类管理 / 分类浏览的行首；Mac `CategoryManagerSheet.swift:62-66`）：直径 26 的分类色圆，
 * 中间白色图标（`.callout.weight(.semibold)`，12）。
 */
@Composable
fun CategoryCircle(icon: ImageVector, color: Color, modifier: Modifier = Modifier, size: Dp = 26.dp, iconPointSize: Float = 12f) {
    Box(modifier.size(size).background(color, CircleShape), contentAlignment = Alignment.Center) {
        SymbolIcon(icon, iconPointSize, Color.White)
    }
}

/**
 * 分类圆标（按分类画）：[category] 为 null 表示「未分类」，用 tray 图标 + 灰色（`CategoryBrowserSheet.swift:56-60`）。
 * 颜色解析失败时用 [fallback]（管理页 `t.primary`，浏览页灰色）。
 */
@Composable
fun CategoryCircle(category: CategoryItem?, modifier: Modifier = Modifier, fallback: Color? = null) {
    val t = LocalPalette.current
    if (category == null) {
        CategoryCircle(CategoryIcons.uncategorized, t.system.gray, modifier)
    } else {
        CategoryCircle(CategoryIcons.icon(category.iconKey), categoryColor(category.colorHex, fallback ?: t.primary), modifier)
    }
}
