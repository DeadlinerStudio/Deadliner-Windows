package com.deadliner.windows.ui.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CardSweep
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.IndicatorStatus
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.CategoryChip
import com.deadliner.windows.ui.components.CountPill
import com.deadliner.windows.ui.components.DeadlinerDropdown
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.SwiftEaseInOut
import com.deadliner.windows.ui.components.SwiftEaseOut
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.contextMenu
import com.deadliner.windows.ui.components.deadlinerGlass
import com.deadliner.windows.ui.components.softShadow
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkCircle
import io.github.composefluent.icons.filled.Star
import io.github.composefluent.icons.regular.ArrowUndo
import io.github.composefluent.icons.regular.Checkmark
import io.github.composefluent.icons.regular.Circle
import io.github.composefluent.icons.regular.MoreHorizontal
import java.time.Instant

/**
 * 卡片的两个显示设置（Mac 卡片里的 `@AppStorage`，`Features/Tasks/TaskCard.swift:35-36`）：正向进度条、剩余时间带第二单位。
 * 任务页 / 今天页按设置提供 [LocalTaskCardDisplay]。
 */
data class TaskCardDisplay(
    val forwardProgress: Boolean = TaskDisplaySettings.FORWARD_PROGRESS_DEFAULT,
    val detailedRemaining: Boolean = TaskDisplaySettings.DETAILED_REMAINING_DEFAULT,
) {
    companion object {
        fun read(settings: SettingsStore) = TaskCardDisplay(
            forwardProgress = settings.boolean(TaskDisplaySettings.FORWARD_PROGRESS_KEY, TaskDisplaySettings.FORWARD_PROGRESS_DEFAULT),
            detailedRemaining = settings.boolean(TaskDisplaySettings.DETAILED_REMAINING_KEY, TaskDisplaySettings.DETAILED_REMAINING_DEFAULT),
        )
    }
}

val LocalTaskCardDisplay = compositionLocalOf { TaskCardDisplay() }

/** 进度动画的轮次（Mac `\.cardSweep`，`TaskCard.swift:258-260`），由列表提供。 */
val LocalCardSweep = compositionLocalOf { CardSweep() }

/**
 * 已经播放过进度动画的「任务#轮次」（Mac `CardSweep.played`，`TaskCard.swift:255`）。只在 EDT 上访问。
 * 离屏截图与界面测试把 [enabled] 设为 false，直接画最终进度（参考图 `tasks-*` 是最终值，02 §2.7）。
 */
object CardSweepPlayed {
    val played = HashSet<String>()
    var enabled = true
}

/** 卡片尺寸（Tokens.Card、Tokens.Radius.card）。 */
private val CardShape = RoundedCornerShape(Tokens.Radius.card.dp)

/**
 * 任务卡片（Mac `TaskCard`，`Features/Tasks/TaskCard.swift:40-121`）：高 76、圆角 28；底色 + 状态色浅层 + 剩余时间渐变进度。
 * 第一行 星标 / 标题 / 分类 / 剩余时间，第二行 子任务进度 / 备注（没有备注时留一行空白，标题位置固定）。
 *
 * - [actions] 为 null 时只读（截图）：没有点按、悬停按钮和菜单，但仍有悬停抬升（Mac 103-106 不看 actions，勘误 4）。
 * - [selected] 非 null 表示多选中：描边 + 右上角勾选圈，点按切换选中，不显示悬停按钮；右键菜单照常（勘误 5）。
 * - 点按：多选中或按住 Ctrl（Mac ⌘）→ [TaskCardActions.select]；否则 [TaskCardActions.tap]（打开详情），没有时 [TaskCardActions.open]。
 */
@Composable
fun TaskCard(
    task: TaskItem,
    category: CategoryItem?,
    now: Instant,
    modifier: Modifier = Modifier,
    actions: TaskCardActions? = null,
    selected: Boolean? = null,
) {
    val t = LocalPalette.current
    val zone = LocalClock.current.zone
    val display = LocalTaskCardDisplay.current
    val status = TaskStatus.indicator(task, now, zone)
    val colors = status.colors(t)
    val progress = TaskStatus.displayedProgress(task, now, display.forwardProgress)
    val remaining = TaskStatus.remainingText(task, now, display.detailedRemaining, zone)
    val muted = task.isCompleted || task.isAbandoned

    val hoverSource = remember { MutableInteractionSource() }
    val hovering by hoverSource.collectIsHoveredAsState()
    val reduce = LocalReduceMotion.current
    val lift by animateFloatAsState(
        if (hovering) 1f else 0f,
        tween(if (reduce) 0 else (Tokens.Animation.cardHoverLiftDuration * 1000).toInt(), easing = SwiftEaseOut),
        label = "cardLift",
    )
    // 「…」菜单的开关挂在卡片上：鼠标移进菜单时卡片失去悬停，按钮淡出，但菜单要留着。
    var menuOpen by remember { mutableStateOf(false) }
    var ctrlOnPress by remember { mutableStateOf(false) }

    val rest = Tokens.Shadow.cardHoverLiftRest
    val hover = Tokens.Shadow.cardHoverLiftHover
    val shadowAlpha = if (t.isDark) 0f else rest.alpha + (hover.alpha - rest.alpha) * lift
    val interactive = if (actions == null) {
        Modifier
    } else {
        Modifier
            .pointerInput(Unit) {
                // 记下按下时的修饰键（Ctrl 点按进入多选；Mac 的 ⌘ 换成 Ctrl，A7 惯例）。
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            ctrlOnPress = event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed
                        }
                    }
                }
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                if (selected != null || ctrlOnPress) actions.select() else (actions.tap ?: actions.open)()
                ctrlOnPress = false
            }
            .contextMenu { taskCardMenu(task, actions, withToggle = true) }
    }

    Box(
        modifier
            .testTag(TaskTags.card(task.id))
            .fillMaxWidth()
            .height(Tokens.Card.height.dp)
            .graphicsLayer { translationY = -lift * density }
            .softShadow(CardShape, Color.Black.copy(alpha = shadowAlpha), (rest.radius + (hover.radius - rest.radius) * lift).dp, y = (rest.y + (hover.y - rest.y) * lift).dp)
            .clip(CardShape)
            .hoverable(hoverSource)
            .semantics {
                if (selected != null) this.selected = selected
            }
            .then(interactive),
    ) {
        CardBackground(task.id, colors, IndicatorStatus.UNDERGO.colors(t), progress, display.forwardProgress)
        Box(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Card.padX.dp, vertical = Tokens.Card.padY.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (task.isStarred) SymbolIcon(Icons.Filled.Star, 15f, status.solid(t))
                    Text(
                        task.title,
                        style = DeadlinerType.title3.weight(FontWeight.Bold),
                        // Mac :56 `t.onSurface.opacity(muted ? 0.6 : 1)`：与 onSurface 自身的 0.85 相乘。
                        color = t.onSurface.opacity(if (muted) 0.6f else 1f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    // Mac `Spacer(minLength: 8)`：标题与右侧之间至少再留 8（加上两边的间距 8）。
                    Spacer(Modifier.width(8.dp))
                    if (category != null) CategoryChip(category)
                    if (remaining.isNotEmpty()) {
                        Text(remaining, style = DeadlinerType.caption, color = t.onSurface.opacity(0.8f), maxLines = 1, softWrap = false)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (task.subtaskTotal > 0) CountPill("${task.subtaskDone}/${task.subtaskTotal}")
                    Text(
                        task.note.ifEmpty { " " },
                        style = DeadlinerType.caption,
                        color = t.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (actions != null && selected == null) {
            AnimatedVisibility(
                visible = hovering || menuOpen,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 8.dp),
                // Mac `.transition(.opacity)`，随 `hovering` 的 easeOut 0.15 s。
                enter = fadeIn(tween(if (reduce) 0 else 150, easing = SwiftEaseOut)),
                exit = fadeOut(tween(if (reduce) 0 else 150, easing = SwiftEaseOut)),
            ) {
                CardHoverActions(task, actions, menuOpen, onMenuOpenChange = { menuOpen = it })
            }
        }
        if (selected != null) {
            Box(
                Modifier.matchParentSize().border(
                    if (selected) 2.5.dp else 1.dp,
                    if (selected) t.primary else t.onSurface.opacity(0.15f),
                    CardShape,
                ),
            )
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Box(Modifier.size((15f * 1.25f).dp).padding(3.dp).background(t.cardBase, CircleShape))
                SymbolIcon(
                    if (selected) Icons.Filled.CheckmarkCircle else Icons.Regular.Circle,
                    15f,
                    if (selected) t.primary else t.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 悬停时浮在右下角的玻璃按钮（Mac `hoverActions`，`TaskCard.swift:123-154`）：完成 / 取消完成（已放弃时没有），以及「更多」菜单
 * （与右键菜单相同，但没有第一项）。不占卡片布局。
 */
@Composable
private fun CardHoverActions(task: TaskItem, actions: TaskCardActions, menuOpen: Boolean, onMenuOpenChange: (Boolean) -> Unit) {
    val t = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!task.isAbandoned) {
            HelpTooltip(if (task.isCompleted) tr("取消完成") else tr("标记完成")) {
                GlassCapsuleButton(onClick = actions.toggleComplete, contentDescription = if (task.isCompleted) tr("取消完成") else tr("完成")) {
                    Row(
                        Modifier.padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SymbolIcon(if (task.isCompleted) Icons.Regular.ArrowUndo else Icons.Regular.Checkmark, 10f, t.onSurface)
                        Text(
                            if (task.isCompleted) tr("取消完成") else tr("完成"),
                            style = DeadlinerType.caption.weight(FontWeight.SemiBold),
                            color = t.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box {
            HelpTooltip(tr("更多操作")) {
                GlassCapsuleButton(
                    onClick = { onMenuOpenChange(true) },
                    contentDescription = tr("更多操作"),
                    modifier = Modifier.testTag(TaskTags.moreButton(task.id)).width(28.dp),
                    pressed = menuOpen,
                ) {
                    SymbolIcon(Icons.Regular.MoreHorizontal, 10f, t.onSurface, Modifier.align(Alignment.Center))
                }
            }
            DeadlinerDropdown(
                expanded = menuOpen,
                onDismissRequest = { onMenuOpenChange(false) },
                entries = { taskCardMenu(task, actions, withToggle = false) },
                alignEnd = true,
            )
        }
    }
}

/** 悬停按钮的外观：高 24 的玻璃胶囊，悬停 / 按下时叠一层浅色（Mac `deadlinerGlass(interactive: true)`）。 */
@Composable
private fun GlassCapsuleButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    pressed: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val isPressed by source.collectIsPressedAsState()
    val overlay = when {
        isPressed || pressed -> t.onSurface.copy(alpha = 0.10f)
        hovered -> t.onSurface.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    Box(
        modifier
            .height(24.dp)
            .deadlinerGlass(CircleShape)
            .clip(CircleShape)
            .background(overlay)
            .hoverable(source)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * 卡片背景（Mac `CardBackground`，`TaskCard.swift:183-210`）：底色、状态色浅层、从左到右的剩余时间渐变。
 * 进度不跟随数值做隐式动画；轮次（[LocalCardSweep]）或编辑保存变了才在原位重新播放一次（`key(token)` = 新的色块）。
 */
@Composable
private fun CardBackground(
    taskId: String,
    colors: IndicatorStatus.Colors,
    sweepFrom: IndicatorStatus.Colors,
    progress: Double,
    forward: Boolean,
) {
    val sweep = LocalCardSweep.current
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(colors.base)
            drawRect(colors.overlay)
        },
    ) {
        if (progress > 0) {
            val token = "$taskId#${sweep.key(taskId)}"
            key(token) { SweepBar(token, colors, sweepFrom, progress.toFloat(), forward) }
        }
    }
}

/**
 * 一次性的进度色块（Mac `SweepBar`，`TaskCard.swift:212-244`）：同一 token 第一次出现时从满格（「进行中」的颜色）缩到当前进度、
 * 并过渡到当前状态色；正向进度条时从 0 长到当前进度。0.8 s easeInOut，等一帧（卡片排好位置）再开始。
 * 本轮里已经播放过的 token（滚出又滚回、切换排列）直接画最终状态。
 */
@Composable
private fun SweepBar(token: String, colors: IndicatorStatus.Colors, sweepFrom: IndicatorStatus.Colors, progress: Float, forward: Boolean) {
    val fresh = remember(token) { CardSweepPlayed.enabled && CardSweepPlayed.played.add(token) }
    if (!CardSweepPlayed.enabled) CardSweepPlayed.played.add(token)
    // 1 = 正在扫（Mac `sweeping = true`），0 = 最终状态。
    val sweeping = remember(token) { Animatable(if (fresh) 1f else 0f) }
    LaunchedEffect(token) {
        if (fresh) {
            withFrameNanos { }
            sweeping.animateTo(0f, tween(800, easing = SwiftEaseInOut))
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val s = sweeping.value
        val from = if (forward) 0.001f else 1f
        val fraction = from + (progress - from) * (1 - s)
        val width = size.width * fraction
        if (width <= 0f) return@Canvas
        val barSize = Size(width, size.height)
        drawRect(Brush.horizontalGradient(listOf(sweepFrom.indicatorStart, sweepFrom.indicator), 0f, width), Offset.Zero, barSize)
        if (s < 1f) {
            drawRect(Brush.horizontalGradient(listOf(colors.indicatorStart, colors.indicator), 0f, width), Offset.Zero, barSize, alpha = 1 - s)
        }
    }
}
