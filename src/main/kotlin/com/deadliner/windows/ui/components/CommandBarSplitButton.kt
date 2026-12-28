package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.theme.LocalPalette
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.ChevronDown

/**
 * 页面头部条（Win11 命令栏）里的分割按钮：左边是主命令（[icon]），右边是下拉箭头，点箭头弹出 [menu]
 * （Mac 工具栏 `Menu { … } label: { Label("新建", systemImage: "plus") } primaryAction: { … }`，TodayView.swift:176-186）。
 * today-layout §2.2、gaps §1.9。
 *
 * 外观照 Win11 命令栏的扁平样式，与 [CommandBarButton] 同高（32）、同悬停 / 按下底色（SubtleFill）：
 * - 左半：图标 16，最小宽 36，点按 [onClick]；
 * - 中间一条竖分隔线（宽 1、高 16、分隔线色，同 [CommandBarSeparator] 但没有左右外边距）；
 * - 右半：ChevronDown 10，宽 [CommandBarSplitMetrics.arrowWidth]，点按弹出菜单；菜单开着时右半保持按下态。
 * 两半各自有悬停底色，外侧两角圆角 4、内侧直角。
 *
 * 键盘照 Win11 SplitButton（WinUI `SplitButton::OnKeyDown`）：整个按钮是**一个** Tab 停靠点（两半不单独取焦点），
 * 焦点框画在整个按钮外；Enter / 空格执行主命令（按住时左半显示按下态，松开时执行），Alt+↓ 或 F4 打开菜单。
 * 菜单关闭后焦点回到按钮。
 *
 * [label] 是主命令的无障碍名称（Mac 工具栏只显示图标，`Label` 的文字给辅助功能）；箭头沿用同一个名称、角色是下拉列表。
 * [help] 是整个按钮的悬停提示（[HelpTooltip]），菜单开着时不显示（只关提示、不换组合结构，否则按钮会被重建、丢焦点）。
 * 菜单用 [DeadlinerDropdown]，在按钮下方、右对齐（[alignEnd]，头部条靠右）；点外部关闭菜单的那次按下若落在箭头上，
 * 不立刻重新打开（同 [MenuButton] 的 300 ms）。头部条不做像素对照。习惯页（04）以后也用它。
 */
@Composable
fun CommandBarSplitButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    menu: () -> List<MenuEntry>,
    modifier: Modifier = Modifier,
    help: String? = null,
    enabled: Boolean = true,
    alignEnd: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    var dismissedAt by remember { mutableLongStateOf(0L) }
    var keyPressed by remember { mutableStateOf(false) }
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val body = @Composable {
        Row(
            Modifier
                .testTag(CommandBarSplitTags.ROOT)
                .height(CommandBarSplitMetrics.height)
                .alpha(if (enabled) 1f else DisabledAlpha)
                .focusVisual(focused, t.onSurface)
                .onPreviewKeyEvent { event ->
                    if (!enabled) return@onPreviewKeyEvent false
                    when {
                        event.key in ACTIVATE_KEYS -> {
                            when (event.type) {
                                KeyEventType.KeyDown -> keyPressed = true
                                KeyEventType.KeyUp -> if (keyPressed) {
                                    keyPressed = false
                                    onClick()
                                }
                            }
                            true
                        }
                        event.type == KeyEventType.KeyDown &&
                            (event.key == Key.F4 || (event.key == Key.DirectionDown && event.isAltPressed)) -> {
                            keyPressed = false
                            open = true
                            true
                        }
                        else -> false
                    }
                }
                .onFocusChanged { if (!it.isFocused) keyPressed = false }
                .semantics {
                    // 焦点在整个按钮上，读屏时要有名称和角色（两半各自的语义只供指针和测试）。
                    contentDescription = label
                    role = Role.Button
                    if (enabled) onClick(label = null) { onClick(); true } else disabled()
                }
                .focusable(enabled, source),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SplitHalf(
                shape = RoundedCornerShape(topStart = ControlCornerRadius, bottomStart = ControlCornerRadius),
                onClick = onClick,
                enabled = enabled,
                forcePressed = keyPressed,
                description = label,
                role = Role.Button,
                minWidth = CommandBarSplitMetrics.primaryMinWidth,
                modifier = Modifier.testTag(CommandBarSplitTags.PRIMARY),
            ) { tint -> Icon(icon, null, Modifier.size(16.dp), tint) }
            Box(Modifier.width(1.dp).height(16.dp).background(t.semantic.separatorColor))
            SplitHalf(
                shape = RoundedCornerShape(topEnd = ControlCornerRadius, bottomEnd = ControlCornerRadius),
                onClick = { if (System.currentTimeMillis() - dismissedAt > MENU_REOPEN_GUARD_MILLIS) open = true },
                enabled = enabled,
                forcePressed = open,
                description = label,
                role = Role.DropdownList,
                minWidth = CommandBarSplitMetrics.arrowWidth,
                modifier = Modifier.testTag(CommandBarSplitTags.ARROW),
            ) { tint -> Icon(Icons.Regular.ChevronDown, null, Modifier.size(10.dp), tint) }
        }
    }
    Box(modifier) {
        if (help != null) HelpTooltip(help, enabled = !open) { body() } else body()
        DeadlinerDropdown(
            expanded = open,
            onDismissRequest = {
                open = false
                dismissedAt = System.currentTimeMillis()
            },
            entries = menu,
            alignEnd = alignEnd,
        )
    }
}

/** 分割按钮的一半：扁平透明底，悬停 / 按下照 [CommandBarButton]；按下时内容变淡。只接指针，不单独取焦点（焦点在整个按钮上）。 */
@Composable
private fun SplitHalf(
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    enabled: Boolean,
    forcePressed: Boolean,
    description: String,
    role: Role,
    minWidth: Dp,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.(tint: Color) -> Unit,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressedNow by source.collectIsPressedAsState()
    val pressed = enabled && (pressedNow || forcePressed)
    val background = when {
        pressed -> WinControlColors.subtlePressed(t.isDark)
        enabled && hovered -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    val tint = if (pressed) t.onSurface.copy(alpha = t.onSurface.alpha * 0.6f) else t.onSurface
    Row(
        modifier
            .fillMaxHeight()
            .defaultMinSize(minWidth = minWidth)
            .clip(shape)
            .background(background, shape)
            .hoverable(source, enabled)
            .focusProperties { canFocus = false }
            .clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) { content(tint) }
}

/** 分割按钮的尺寸（命令栏按钮高 32、最小宽 36；箭头半边宽 20）。 */
object CommandBarSplitMetrics {
    val height = 32.dp
    val primaryMinWidth = 36.dp
    val arrowWidth = 20.dp
}

/** 测试定位用的标记。 */
object CommandBarSplitTags {
    /** 整个按钮（唯一的焦点停靠点）。 */
    const val ROOT = "commandBar.split"
    const val PRIMARY = "commandBar.split.primary"
    const val ARROW = "commandBar.split.arrow"
}

/** 执行主命令的键（Win11 按钮：Enter、空格）。 */
private val ACTIVATE_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar)

/** 关闭菜单后这段时间内再点箭头不重新打开（点外部关闭的那次按下落在箭头上；同 [MenuButton]）。 */
private const val MENU_REOPEN_GUARD_MILLIS = 300L
