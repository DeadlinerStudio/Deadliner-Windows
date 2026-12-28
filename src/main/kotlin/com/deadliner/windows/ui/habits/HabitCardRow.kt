package com.deadliner.windows.ui.habits

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.CategoryChip
import com.deadliner.windows.ui.components.CountPill
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.cardHoverLift
import com.deadliner.windows.ui.components.contextMenu
import com.deadliner.windows.ui.components.miuixCardBackground
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Archive
import io.github.composefluent.icons.regular.Delete
import io.github.composefluent.icons.regular.Edit

/** 名称（17 Bold）一行的高度：SwiftUI 实测 20pt（SF Pro 17pt），中文回退时也不变。 */
private val NameLineHeight = 20.dp

/** 习惯界面的测试标签（习惯页与「今天」页共用）。 */
object HabitTags {
    fun card(id: String) = "habit-card-$id"

    fun action(id: String) = "habit-action-$id"

    const val PROGRESS_RING = "habit-progress-ring"
    const val BUSY = "habit-busy"
    const val COLUMN = "today-habit-column"
}

/**
 * 习惯卡片（Mac `HabitCard`，Features/Habits/HabitsView.swift:220-301）；习惯页（04）、「今天」页共用。
 *
 * - 与任务卡片同尺寸：高 76、左右 16、上下 12、圆角 28；底色 + 主题色 18% + 从左起的完成比例渐变（[HabitItem.progress]，
 *   变化时 0.5 s easeOut）。**始终用「进行中」的主题色**（`IndicatorStatus.UNDERGO`），不用习惯自己的颜色，完成状态只看左侧对勾。
 * - 左边打卡按钮（`actionIcon`，:287-300）：计量型且未完成是「+250」胶囊，其余是空心圆 / 绿色实心勾；
 *   习惯不能打卡（未来日期、当天不需要）或 [onPrimaryAction] 为 null 时禁用（整体淡到 [DisabledAlpha]），悬停提示
 *   [HabitTexts.actionHelp]。按钮先消费点按，不会同时触发卡片的点按。
 * - 右侧两行：名称（17 Bold，单行截断）+ 右上角说明（[HabitTexts.side]，12，不截断）；分类胶囊 + 进度胶囊
 *   （[HabitTexts.progress]）+ 备注（12，单行截断）。
 * - 当天不需要打卡的习惯整张卡片 0.7 不透明度（习惯页会出现；「今天」页只显示需要打卡的）。
 * - 悬停上浮与任务卡片相同（`cardHoverLift`）。
 */
@Composable
fun HabitCard(
    habit: HabitItem,
    category: CategoryItem?,
    modifier: Modifier = Modifier,
    onPrimaryAction: (() -> Unit)? = null,
) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val colors = IndicatorStatus.UNDERGO.colors(t)
    val progress by animateFloatAsState(
        habit.progress.toFloat(),
        habitProgressAnimation(reduce),
        label = "habitProgress",
    )
    Row(
        modifier
            .testTag(HabitTags.card(habit.id))
            .fillMaxWidth()
            .height(Tokens.Card.height.dp)
            .alpha(if (habit.isDue) 1f else 0.7f)
            .cardHoverLift()
            .miuixCardBackground(t.primary)
            .drawBehind {
                if (progress > 0f) {
                    val width = size.width * progress
                    drawRect(
                        Brush.horizontalGradient(listOf(colors.indicatorStart, colors.indicator), 0f, width),
                        size = Size(width, size.height),
                    )
                }
            }
            .padding(horizontal = Tokens.Card.padX.dp, vertical = Tokens.Card.padY.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HabitActionButton(habit, onPrimaryAction)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                // 行高固定为 SwiftUI 17pt 一行的 20（Compose 按 PingFang 回退排行框会高 1.5pt，名称整体下移；参考图 today-1300 实测）。
                Text(
                    habit.name,
                    style = DeadlinerType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold).withLineHeight(NameLineHeight),
                    color = t.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    HabitTexts.side(habit),
                    style = DeadlinerType.body.copy(fontSize = 12.sp).withLineHeight(DeadlinerType.calloutLineHeight),
                    color = t.onSurface.opacity(0.85f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (category != null) CategoryChip(category)
                CountPill(HabitTexts.progress(habit))
                Text(
                    habit.note,
                    style = DeadlinerType.body.copy(fontSize = 12.sp),
                    color = t.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * 打卡按钮（Mac `actionIcon` + `.buttonStyle(.plain)`，HabitsView.swift:229-232, 287-300）。颜色看 `canApplyPrimaryAction`，
 * 能不能点还要看有没有 [onPrimaryAction]（截图测试不传，按钮整体变淡，同参考图 `today-1300-*`）。
 */
@Composable
private fun HabitActionButton(habit: HabitItem, onPrimaryAction: (() -> Unit)?) {
    val t = LocalPalette.current
    val canApply = habit.canApplyPrimaryAction
    val enabled = canApply && onPrimaryAction != null
    val help = HabitTexts.actionHelp(habit)
    HelpTooltip(help) {
        Box(
            Modifier
                .testTag(HabitTags.action(habit.id))
                .alpha(if (enabled) 1f else DisabledAlpha)
                .clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Button) {
                    onPrimaryAction?.invoke()
                }
                .semantics { contentDescription = help },
            contentAlignment = Alignment.Center,
        ) {
            if (habit.actionKind == HabitPrimaryActionKind.ADD_QUANTITY && !habit.isCompleted) {
                Box(
                    Modifier.size(30.dp, 22.dp).background(if (canApply) t.primary else t.onSurfaceVariant.opacity(0.2f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    // Mac 的文字按内容宽度画，「+1000」会伸出 30 宽的胶囊，不截断。
                    Text(
                        "+${habit.actionAmount}",
                        style = DeadlinerType.body.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = if (canApply) Color.White else t.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.wrapContentWidth(unbounded = true),
                    )
                }
            } else {
                // 占 SF Symbols `circle` 21 号的框（24.75 × 26.25，与原先的 Fluent 图标框同高，行高不变），圆圈自己画：
                // Fluent 的圆环在 26.25 的图标框里约 22.5 宽、对勾的形状也不同，见 [HabitCheckCircle]。
                HabitCheckCircle(
                    completed = habit.isCompleted,
                    color = if (habit.isCompleted) t.completedCheck else t.onSurfaceVariant.opacity(if (canApply) 0.9f else 0.35f),
                    modifier = Modifier.size(CIRCLE_FRAME_WIDTH, CIRCLE_FRAME_HEIGHT),
                )
            }
        }
    }
}

/**
 * 打卡圆圈（Mac `Image(systemName: habit.isCompleted ? "checkmark.circle.fill" : "circle").font(.system(size: 21))`，
 * HabitsView.swift:296-298），照 SF Symbols 的墨迹画：
 * - 未完成：直径 21 的圆环，描边 1.75；
 * - 已完成：直径 21 的实心圆，对勾镂空（透出卡片底色），描边 2.1、圆头，三点取圆的比例。
 * 2026-12-09 量 `today-1300-light`（2x）：Mac 墨迹 954.0–975.0 × 212.5–233.5（习惯 A）/ 384.5–405.5（习惯 C），
 * 圆环描边 3.5 px；对勾短臂端点约 (0.30, 0.52)、拐点 (0.43, 0.67)、长臂端点 (0.69, 0.33)。墨迹中心比框中心偏左上 0.25（[inkShift]）。
 *
 * 其他字号（每日概览的 12 号，`ui/brief`）传 [diameter]，描边按比例；画在框的正中时 [inkShift] 传 0。
 */
@Composable
internal fun HabitCheckCircle(
    completed: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    diameter: Dp = CIRCLE_DIAMETER,
    inkShift: Dp = CIRCLE_INK_SHIFT,
) {
    val scale = diameter / CIRCLE_DIAMETER
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val width = diameter.toPx()
        val radius = width / 2
        val center = Offset(size.width / 2 - inkShift.toPx(), size.height / 2 - inkShift.toPx())
        if (!completed) {
            val stroke = (CIRCLE_STROKE * scale).toPx()
            drawCircle(color, radius - stroke / 2, center, style = Stroke(stroke))
            return@Canvas
        }
        drawCircle(color, radius, center)
        val origin = Offset(center.x - radius, center.y - radius)
        fun point(x: Float, y: Float) = Offset(origin.x + x * width, origin.y + y * width)
        val check = Path().apply {
            moveTo(point(0.30f, 0.52f).x, point(0.30f, 0.52f).y)
            lineTo(point(0.43f, 0.667f).x, point(0.43f, 0.667f).y)
            lineTo(point(0.69f, 0.333f).x, point(0.69f, 0.333f).y)
        }
        drawPath(
            check,
            Color.Black,
            style = Stroke((CHECK_STROKE * scale).toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Clear,
        )
    }
}

/** 打卡圆圈的框宽（Mac `Image(systemName: "circle").font(.system(size: 21))` 的宽度）。 */
private val CIRCLE_FRAME_WIDTH = 24.75.dp

/** 打卡圆圈框的高（原 Fluent 图标框 21 × 1.25，保持行高不变）。 */
private val CIRCLE_FRAME_HEIGHT = 26.25.dp
private val CIRCLE_DIAMETER = 21.dp
private val CIRCLE_STROKE = 1.75.dp
private val CHECK_STROKE = 2.1.dp
private val CIRCLE_INK_SHIFT = 0.25.dp

/**
 * 习惯卡片加上点按编辑与右键菜单（Mac `HabitCardRow`，HabitsView.swift:150-172；习惯页与「今天」页共用）。
 * 点按卡片（打卡按钮以外）= [onOpen]；[onOpen] 不为 null 时右键菜单「编辑」「归档」、分隔线、「删除」（红字）。
 * 菜单用 `Modifier.contextMenu`，需要在 `ModalLayer` 里（主窗口已有；截图测试包一层 `ModalLayer(SheetHostState())`）。
 */
@Composable
fun HabitCardRow(
    habit: HabitItem,
    category: CategoryItem?,
    modifier: Modifier = Modifier,
    onPrimaryAction: ((HabitItem) -> Unit)? = null,
    onOpen: ((HabitItem) -> Unit)? = null,
    onArchive: ((HabitItem) -> Unit)? = null,
    onDelete: ((HabitItem) -> Unit)? = null,
) {
    val interactive = if (onOpen == null) {
        Modifier
    } else {
        Modifier
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { onOpen(habit) }
            .contextMenu { habitCardMenu(habit, onOpen, onArchive, onDelete) }
    }
    HabitCard(
        habit = habit,
        category = category,
        modifier = modifier.then(interactive),
        onPrimaryAction = onPrimaryAction?.let { action -> { action(habit) } },
    )
}

/** 右键菜单（HabitsView.swift:162-169）：Mac 的「归档」「删除」在回调为 null 时也列出、点了没反应，这里相同。 */
internal fun habitCardMenu(
    habit: HabitItem,
    onOpen: (HabitItem) -> Unit,
    onArchive: ((HabitItem) -> Unit)?,
    onDelete: ((HabitItem) -> Unit)?,
): List<MenuEntry> = listOf(
    MenuEntry.Action(tr("编辑"), Icons.Regular.Edit) { onOpen(habit) },
    MenuEntry.Action(tr("归档"), Icons.Regular.Archive) { onArchive?.invoke(habit) },
    MenuEntry.Divider,
    MenuEntry.Action(tr("删除"), Icons.Regular.Delete, destructive = true) { onDelete?.invoke(habit) },
)
