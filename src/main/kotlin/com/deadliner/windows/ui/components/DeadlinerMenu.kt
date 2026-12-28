package com.deadliner.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Checkmark
import io.github.composefluent.icons.regular.ChevronRight
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

// Windows 11 风格的弹出菜单（MenuFlyout）：工具栏菜单按钮（Mac 工具栏的 `Menu`）与右键菜单（Mac `.contextMenu`）共用。
// 08 §0「Windows 做法」：菜单用自绘弹出层（不用 AWT 原生菜单），外观照 Windows 11：
// 纯色底（浅 #F9F9F9 / 深 #2C2C2C）、圆角 8、1 宽描边、柔和阴影；项高 28（外留 2）、圆角 4、悬停浅色底；
// 勾选列、图标列、快捷键文字、子菜单箭头。菜单不随「显示大小」缩放（用 LocalWindowDensity）。
//
// 键盘：↑↓ 移动（循环）、Home/End、→ 打开子菜单、← 关闭子菜单、Enter/Space 执行、Esc 逐级关闭。
// 鼠标：悬停高亮，停 250 ms 打开子菜单；点外部关闭（这次点按不会落到下面的控件上，同 Windows）。

/** 菜单里的一项。条目在打开菜单时生成（`entries` lambda），打开期间不变（Mac 菜单也是打开时求值）。 */
sealed interface MenuEntry {
    /** 普通命令。[shortcut] 只作显示（如 "Ctrl+N"）；[destructive] 为红字（Mac `role: .destructive`）。 */
    data class Action(
        val label: String,
        val icon: ImageVector? = null,
        val shortcut: String? = null,
        val enabled: Boolean = true,
        val destructive: Boolean = false,
        val onClick: () -> Unit,
    ) : MenuEntry

    /** 开关项（Mac 菜单里的 `Toggle`）：左侧勾选列显示对勾。点按后菜单关闭，再调 [onClick]（由调用方取反）。 */
    data class Toggle(
        val label: String,
        val checked: Boolean,
        val icon: ImageVector? = null,
        val shortcut: String? = null,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : MenuEntry

    /** 单选项（Mac 菜单里的 `Picker`，如排序方式）：左侧勾选列显示圆点。 */
    data class Radio(
        val label: String,
        val selected: Boolean,
        val icon: ImageVector? = null,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : MenuEntry

    /** 子菜单（Mac 嵌套 `Menu`）：向右展开，放不下时向左。 */
    data class Submenu(
        val label: String,
        val entries: List<MenuEntry>,
        val icon: ImageVector? = null,
        val enabled: Boolean = true,
    ) : MenuEntry

    /** 分隔线（Mac `Divider()`）。 */
    data object Divider : MenuEntry

    /** 不可点的小标题（Mac `Section("…")` 的标题）。 */
    data class Header(val label: String) : MenuEntry
}

private val MenuEntry.isSelectable: Boolean
    get() = when (this) {
        is MenuEntry.Action -> enabled
        is MenuEntry.Toggle -> enabled
        is MenuEntry.Radio -> enabled
        is MenuEntry.Submenu -> enabled && entries.isNotEmpty()
        MenuEntry.Divider, is MenuEntry.Header -> false
    }

/**
 * 一级菜单的状态：条目、高亮项、展开着的子菜单。打开菜单时新建；画内联菜单面板（如组件总览截图）时可以手动给高亮项。
 */
@Stable
class MenuLevelState(val entries: List<MenuEntry>, highlighted: Int = -1) {
    /** 高亮项下标（-1 表示无）。 */
    var highlighted by mutableIntStateOf(highlighted)

    internal var expandedIndex by mutableIntStateOf(-1)
    internal var child by mutableStateOf<MenuLevelState?>(null)

    /** 键盘焦点在子菜单里（按 → 进入；鼠标悬停打开的子菜单键盘仍在本级）。 */
    internal var keyboardInChild by mutableStateOf(false)

    internal fun expand(index: Int, viaKeyboard: Boolean) {
        val sub = entries.getOrNull(index) as? MenuEntry.Submenu ?: return
        if (!sub.isSelectable) return
        val current = child
        if (expandedIndex == index && current != null) {
            if (viaKeyboard) {
                keyboardInChild = true
                if (current.highlighted < 0) current.highlighted = current.nextSelectable(-1, 1)
            }
            return
        }
        expandedIndex = index
        child = MenuLevelState(sub.entries, if (viaKeyboard) firstSelectable(sub.entries) else -1)
        keyboardInChild = viaKeyboard
    }

    internal fun collapse() {
        expandedIndex = -1
        child = null
        keyboardInChild = false
    }

    internal fun nextSelectable(from: Int, step: Int): Int {
        if (entries.none { it.isSelectable }) return -1
        var i = from
        repeat(entries.size) {
            i = ((i + step) % entries.size + entries.size) % entries.size
            if (entries[i].isSelectable) return i
        }
        return -1
    }

    private fun firstSelectable(list: List<MenuEntry>) = list.indexOfFirst { it.isSelectable }
}

/** 一次打开的菜单（根级 + 展开着的子菜单），负责按键、悬停计时与执行。 */
private class MenuSession(val root: MenuLevelState, val dismiss: () -> Unit) {
    var hoverJob: Job? = null

    /** 键盘所在的一级，以及它的上一级。 */
    private fun activeChain(): List<MenuLevelState> {
        val chain = mutableListOf(root)
        while (true) {
            val last = chain.last()
            val child = last.child
            if (child != null && last.keyboardInChild) chain += child else break
        }
        return chain
    }

    fun activate(entry: MenuEntry) {
        if (!entry.isSelectable) return
        val action = when (entry) {
            is MenuEntry.Action -> entry.onClick
            is MenuEntry.Toggle -> entry.onClick
            is MenuEntry.Radio -> entry.onClick
            else -> return
        }
        hoverJob?.cancel()
        dismiss()
        action()
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) {
            return event.key in HANDLED_KEYS
        }
        val chain = activeChain()
        val level = chain.last()
        val parent = chain.getOrNull(chain.size - 2)
        when (event.key) {
            Key.DirectionDown -> level.highlighted = level.nextSelectable(level.highlighted, 1)
            Key.DirectionUp -> level.highlighted = level.nextSelectable(if (level.highlighted < 0) 0 else level.highlighted, -1)
            Key.MoveHome -> level.highlighted = level.nextSelectable(-1, 1)
            Key.MoveEnd -> level.highlighted = level.nextSelectable(0, -1)
            Key.DirectionRight -> level.expand(level.highlighted, viaKeyboard = true)
            Key.DirectionLeft -> parent?.let { p -> p.collapse() }
            Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                val entry = level.entries.getOrNull(level.highlighted) ?: return true
                if (entry is MenuEntry.Submenu) level.expand(level.highlighted, viaKeyboard = true) else activate(entry)
            }
            Key.Escape -> if (parent != null) parent.collapse() else dismiss()
            Key.Tab -> Unit
            else -> return false
        }
        return true
    }

    companion object {
        val HANDLED_KEYS = setOf(
            Key.DirectionDown, Key.DirectionUp, Key.MoveHome, Key.MoveEnd, Key.DirectionRight, Key.DirectionLeft,
            Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.Escape, Key.Tab,
        )
        const val SUBMENU_HOVER_DELAY = 250L
    }
}

/** 菜单面板的外观（Windows 11 MenuFlyoutPresenter）。 */
private object MenuLook {
    val radius = 8.dp
    val itemRadius = 4.dp
    val itemHeight = 28.dp
    val itemOuterPaddingH = 4.dp
    val itemOuterPaddingV = 2.dp
    val itemPaddingH = 12.dp
    val iconSize = 16.dp
    val columnGap = 12.dp
    val minWidth = 140.dp
    val maxWidth = 360.dp
    val labelSize = 13.sp
    val shortcutSize = 12.sp
}

/**
 * 内联画一个菜单面板（不弹出；用于组件总览截图、测试）。正常使用请用 [MenuButton]、[DeadlinerDropdown]、[Modifier.contextMenu]。
 */
@Composable
fun DeadlinerMenuPanel(
    entries: List<MenuEntry>,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    state: MenuLevelState = remember(entries) { MenuLevelState(entries) },
) {
    val session = remember(state) { MenuSession(state, onDismissRequest) }
    MenuPanel(state, session, modifier)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MenuPanel(level: MenuLevelState, session: MenuSession, modifier: Modifier) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(MenuLook.radius)
    val hasCheck = level.entries.any { it is MenuEntry.Toggle || it is MenuEntry.Radio }
    val hasIcon = level.entries.any { it.iconOrNull != null }
    Column(
        modifier
            .softShadow(shape, Color.Black.copy(alpha = if (t.isDark) 0.26f else 0.14f), 16.dp, y = 8.dp)
            .background(WinControlColors.flyout(t.isDark), shape)
            .border(1.dp, t.semantic.separatorColor, shape)
            .width(IntrinsicSize.Max)
            .widthIn(min = MenuLook.minWidth, max = MenuLook.maxWidth)
            .padding(vertical = 2.dp)
            .onPointerEvent(PointerEventType.Enter) { session.hoverJob?.cancel() },
    ) {
        level.entries.forEachIndexed { index, entry ->
            when (entry) {
                MenuEntry.Divider -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(t.semantic.separatorColor),
                )
                is MenuEntry.Header -> Box(
                    Modifier.fillMaxWidth().height(MenuLook.itemHeight + MenuLook.itemOuterPaddingV * 2)
                        .padding(horizontal = MenuLook.itemOuterPaddingH + MenuLook.itemPaddingH),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(entry.label, fontSize = MenuLook.shortcutSize, color = t.onSurfaceVariant, style = DeadlinerType.body, maxLines = 1)
                }
                else -> MenuItem(level, index, entry, session, hasCheck, hasIcon)
            }
        }
    }
}

private val MenuEntry.iconOrNull: ImageVector?
    get() = when (this) {
        is MenuEntry.Action -> icon
        is MenuEntry.Toggle -> icon
        is MenuEntry.Radio -> icon
        is MenuEntry.Submenu -> icon
        else -> null
    }

private val MenuEntry.labelOrNull: String?
    get() = when (this) {
        is MenuEntry.Action -> label
        is MenuEntry.Toggle -> label
        is MenuEntry.Radio -> label
        is MenuEntry.Submenu -> label
        is MenuEntry.Header -> label
        MenuEntry.Divider -> null
    }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MenuItem(
    level: MenuLevelState,
    index: Int,
    entry: MenuEntry,
    session: MenuSession,
    hasCheck: Boolean,
    hasIcon: Boolean,
) {
    val t = LocalPalette.current
    val scope = rememberCoroutineScope()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val enabled = entry.isSelectable
    val highlighted = level.highlighted == index && enabled
    val isOpenSubmenu = entry is MenuEntry.Submenu && level.expandedIndex == index
    val shape = RoundedCornerShape(MenuLook.itemRadius)
    val baseColor = if (entry is MenuEntry.Action && entry.destructive) t.error else t.onSurface
    val contentColor = if (pressed) baseColor.copy(alpha = baseColor.alpha * 0.8f) else baseColor
    val background = when {
        pressed && enabled -> WinControlColors.subtlePressed(t.isDark)
        highlighted || isOpenSubmenu -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MenuLook.itemOuterPaddingH, vertical = MenuLook.itemOuterPaddingV),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(MenuLook.itemHeight)
                .background(background, shape)
                .alpha(if (enabled) 1f else 0.38f)
                .onPointerEvent(PointerEventType.Enter) {
                    if (!enabled) return@onPointerEvent
                    session.hoverJob?.cancel()
                    level.highlighted = index
                    level.keyboardInChild = false
                    if (entry is MenuEntry.Submenu) {
                        if (level.expandedIndex != index) {
                            session.hoverJob = scope.launch {
                                delay(MenuSession.SUBMENU_HOVER_DELAY)
                                level.expand(index, viaKeyboard = false)
                            }
                        }
                    } else if (level.child != null) {
                        session.hoverJob = scope.launch {
                            delay(MenuSession.SUBMENU_HOVER_DELAY)
                            level.collapse()
                        }
                    }
                }
                .onPointerEvent(PointerEventType.Exit) {
                    if (level.highlighted == index && level.expandedIndex != index) level.highlighted = -1
                }
                .clickable(source, indication = null, enabled = enabled, role = Role.Button) {
                    if (entry is MenuEntry.Submenu) {
                        session.hoverJob?.cancel()
                        level.highlighted = index
                        level.expand(index, viaKeyboard = false)
                    } else {
                        session.activate(entry)
                    }
                }
                .semantics { entry.labelOrNull?.let { contentDescription = it } }
                .padding(horizontal = MenuLook.itemPaddingH),
            horizontalArrangement = Arrangement.spacedBy(MenuLook.columnGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasCheck) {
                Box(Modifier.size(MenuLook.iconSize), contentAlignment = Alignment.Center) {
                    when {
                        entry is MenuEntry.Toggle && entry.checked -> Icon(Icons.Regular.Checkmark, null, Modifier.size(MenuLook.iconSize), contentColor)
                        entry is MenuEntry.Radio && entry.selected -> Box(Modifier.size(6.dp).background(contentColor, CircleShape))
                    }
                }
            }
            if (hasIcon) {
                Box(Modifier.size(MenuLook.iconSize), contentAlignment = Alignment.Center) {
                    entry.iconOrNull?.let { Icon(it, null, Modifier.size(MenuLook.iconSize), contentColor) }
                }
            }
            Text(
                entry.labelOrNull.orEmpty(),
                fontSize = MenuLook.labelSize,
                style = DeadlinerType.body,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val shortcut = when (entry) {
                is MenuEntry.Action -> entry.shortcut
                is MenuEntry.Toggle -> entry.shortcut
                else -> null
            }
            if (shortcut != null) {
                Text(shortcut, fontSize = MenuLook.shortcutSize, style = DeadlinerType.body, color = t.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
            }
            if (entry is MenuEntry.Submenu) {
                Icon(Icons.Regular.ChevronRight, null, Modifier.size(12.dp), contentColor)
            }
        }
        // 展开着的子菜单：以本项为锚点的非聚焦弹出层（按键仍由根菜单转发）。
        val child = level.child
        if (isOpenSubmenu && child != null) {
            SubmenuPopup(child, session)
        }
    }
}

@Composable
private fun SubmenuPopup(level: MenuLevelState, session: MenuSession) {
    val density = LocalWindowDensity.current ?: LocalDensity.current
    val provider = remember(density) { SubmenuPositionProvider(density) }
    Popup(provider, onDismissRequest = null, properties = PopupProperties(focusable = false)) {
        CompositionLocalProvider(LocalDensity provides density) {
            MenuPanel(level, session, Modifier)
        }
    }
}

/**
 * 根菜单的弹出层：聚焦（拿走键盘，点外部关闭且不穿透），按键经 [MenuSession.handleKey] 分到当前级。
 * [onClickOutside] 是点外部关闭（默认同 [onDismissRequest]）；执行菜单项、Esc 走 [onDismissRequest]。
 */
@Composable
private fun MenuPopup(
    root: MenuLevelState,
    provider: PopupPositionProvider,
    onDismissRequest: () -> Unit,
    onClickOutside: () -> Unit = onDismissRequest,
) {
    val density = LocalWindowDensity.current ?: LocalDensity.current
    val dismiss by rememberUpdatedState(onDismissRequest)
    val outside by rememberUpdatedState(onClickOutside)
    val session = remember(root) { MenuSession(root) { dismiss() } }
    val focus = remember { FocusRequester() }
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = { session.hoverJob?.cancel(); outside() },
        properties = PopupProperties(focusable = true, dismissOnBackPress = false, dismissOnClickOutside = true),
        onPreviewKeyEvent = { session.handleKey(it) },
        onKeyEvent = null,
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            MenuPanel(root, session, Modifier.focusRequester(focus).focusable())
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

/** 下拉位置：锚点下方（间距 4），[alignEnd] 时右对齐；下方放不下时翻到上方；左右夹在窗口内。 */
private class DropdownPositionProvider(private val alignEnd: Boolean, density: Density) : PopupPositionProvider {
    private val gap = with(density) { 4.dp.roundToPx() }
    private val margin = with(density) { 8.dp.roundToPx() }

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val rawX = if (alignEnd) anchorBounds.right - w else anchorBounds.left
        val x = rawX.coerceIn(margin, max(margin, windowSize.width - w - margin))
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - h
        val y = when {
            below + h <= windowSize.height - margin -> below
            above >= margin -> above
            else -> max(margin, windowSize.height - h - margin)
        }
        return IntOffset(x, y)
    }
}

/** 右键菜单位置：左上角在指针处（[point] 为锚点内坐标）；右 / 下放不下时翻到指针左 / 上。 */
private class AtPointPositionProvider(private val point: IntOffset, density: Density) : PopupPositionProvider {
    private val margin = with(density) { 4.dp.roundToPx() }

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val px = anchorBounds.left + point.x
        val py = anchorBounds.top + point.y
        val w = popupContentSize.width
        val h = popupContentSize.height
        val x = (if (px + w <= windowSize.width - margin) px else px - w).coerceIn(margin, max(margin, windowSize.width - w - margin))
        val y = (if (py + h <= windowSize.height - margin) py else py - h).coerceIn(margin, max(margin, windowSize.height - h - margin))
        return IntOffset(x, y)
    }
}

/** 子菜单位置：父项右侧（与父面板稍有重叠），放不下时到左侧；顶部与父项对齐（减去面板内边距）。 */
private class SubmenuPositionProvider(density: Density) : PopupPositionProvider {
    private val overlap = with(density) { 2.dp.roundToPx() }
    private val padding = with(density) { 4.dp.roundToPx() }
    private val margin = with(density) { 4.dp.roundToPx() }

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val right = anchorBounds.right + overlap
        val left = anchorBounds.left - w - overlap
        val x = when {
            right + w <= windowSize.width - margin -> right
            left >= margin -> left
            else -> max(margin, windowSize.width - w - margin)
        }
        val y = (anchorBounds.top - padding).coerceIn(margin, max(margin, windowSize.height - h - margin))
        return IntOffset(x, y)
    }
}

// MARK: - 菜单按钮

/**
 * 菜单按钮（Mac 工具栏里的 `Menu`，如任务页的「筛选」「排序」「更多操作」）：[CommandBarButton] 外观，点按后在下方弹出菜单，
 * 打开期间按钮保持按下态。[entries] 在每次打开时求值。
 */
@Composable
fun MenuButton(
    icon: ImageVector,
    tooltip: String?,
    entries: () -> List<MenuEntry>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    toggled: Boolean = false,
    label: String? = null,
    showChevron: Boolean = true,
    alignEnd: Boolean = false,
    iconTint: Color? = null,
    height: androidx.compose.ui.unit.Dp = 32.dp,
) {
    DropdownAnchor(entries, modifier, alignEnd) { open, onClick ->
        CommandBarButtonImpl(
            icon = icon,
            tooltip = tooltip,
            onClick = onClick,
            modifier = Modifier,
            enabled = enabled,
            toggled = toggled,
            label = label,
            showChevron = showChevron,
            height = height,
            minWidth = height + 4.dp,
            iconTint = iconTint,
            contentDescription = tooltip ?: label,
            forcePressed = open,
            // 菜单开着时不显示提示（不换调用点，按钮不重建，Esc 关菜单后焦点回到按钮）。
            tooltipEnabled = !open,
        )
    }
}

/**
 * 自己画触发控件的下拉菜单：[trigger] 收到「菜单是否开着」和点按时要调的 `onClick`，菜单弹在它下方（放不下时翻到上方）。
 * [MenuButton]、[FormPickerRow]、专注的「结束」胶囊（`FocusEndButton`）都用它；计时窗的「…」胶囊也用它。[entries] 在每次打开时求值。
 * 点外部关闭菜单的那次按下若落在触发控件上，不会立刻重新打开。
 */
@Composable
fun DropdownAnchor(
    entries: () -> List<MenuEntry>,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
    trigger: @Composable (open: Boolean, onClick: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf<MenuLevelState?>(null) }
    var dismissedAt by remember { mutableLongStateOf(0L) }
    Box(modifier) {
        trigger(open != null) {
            if (System.currentTimeMillis() - dismissedAt > 300) open = MenuLevelState(entries())
        }
        val root = open
        if (root != null) {
            val density = LocalWindowDensity.current ?: LocalDensity.current
            val provider = remember(alignEnd, density) { DropdownPositionProvider(alignEnd, density) }
            MenuPopup(
                root,
                provider,
                onDismissRequest = { open = null },
                onClickOutside = {
                    open = null
                    dismissedAt = System.currentTimeMillis()
                },
            )
        }
    }
}

/**
 * 以所在位置为锚点的下拉菜单（自定义触发控件用，如编辑器里的胶囊按钮）：放在触发控件同一个 Box 里，
 * [expanded] 为 true 时在其下方弹出。[entries] 在打开时取值。
 */
@Composable
fun DeadlinerDropdown(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    entries: () -> List<MenuEntry>,
    alignEnd: Boolean = false,
) {
    if (!expanded) return
    val root = remember { MenuLevelState(entries()) }
    val density = LocalWindowDensity.current ?: LocalDensity.current
    val provider = remember(alignEnd, density) { DropdownPositionProvider(alignEnd, density) }
    MenuPopup(root, provider, onDismissRequest)
}

// MARK: - 右键菜单

/** 右键菜单宿主（ModalLayer 提供；一个窗口同时只有一个右键菜单）。 */
@Stable
class MenuHostState {
    internal var coordinates: LayoutCoordinates? = null
    internal var open by mutableStateOf<OpenContextMenu?>(null)

    /** 在宿主坐标 [position]（px）处打开菜单。 */
    fun show(entries: List<MenuEntry>, position: Offset) {
        if (entries.isEmpty()) return
        open = OpenContextMenu(MenuLevelState(entries), IntOffset(position.x.toInt(), position.y.toInt()))
    }

    /** 关闭右键菜单。 */
    fun dismiss() {
        open = null
    }

    /** 是否有右键菜单开着。 */
    val isOpen: Boolean get() = open != null
}

internal class OpenContextMenu(val root: MenuLevelState, val position: IntOffset)

/** 当前窗口的右键菜单宿主。 */
val LocalMenuHost = staticCompositionLocalOf<MenuHostState?> { null }

/** 画右键菜单（ModalLayer 内部调用）。 */
@Composable
internal fun ContextMenuHost(state: MenuHostState) {
    val menu = state.open ?: return
    val density = LocalWindowDensity.current ?: LocalDensity.current
    val provider = remember(menu, density) { AtPointPositionProvider(menu.position, density) }
    androidx.compose.runtime.key(menu) {
        MenuPopup(menu.root, provider, onDismissRequest = { if (state.open === menu) state.dismiss() })
    }
}

/**
 * 右键菜单（Mac `.contextMenu`）：在本元素上按下鼠标右键时，在指针处弹出 [entries]（打开时求值，空列表不弹）。
 * 嵌套时最里层的先处理（处理后消费事件，外层不再弹）。需要祖先里有 ModalLayer（主窗口已有）；没有时什么也不做。
 */
fun Modifier.contextMenu(enabled: Boolean = true, entries: () -> List<MenuEntry>): Modifier = composed {
    val host = LocalMenuHost.current
    if (host == null || !enabled) return@composed Modifier
    val currentEntries by rememberUpdatedState(entries)
    val holder = remember { CoordinatesHolder() }
    Modifier
        .onGloballyPositioned { holder.coordinates = it }
        .pointerInput(host) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed) continue
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.isConsumed) continue
                    val own = holder.coordinates ?: continue
                    val hostCoordinates = host.coordinates ?: continue
                    if (!own.isAttached || !hostCoordinates.isAttached) continue
                    val position = hostCoordinates.localPositionOf(own, change.position)
                    event.changes.forEach { it.consume() }
                    host.show(currentEntries(), position)
                }
            }
        }
}

private class CoordinatesHolder {
    var coordinates: LayoutCoordinates? = null
}
