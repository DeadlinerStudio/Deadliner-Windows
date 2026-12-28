package com.deadliner.windows.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFrom
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.theme.weight
import kotlinx.coroutines.CompletableDeferred

// 窗口内模态（01 §2.2「sheet → 窗口内居中的模态对话框（暗色遮罩）」；editor-detail §1；勘误 E13）。
//
// 结构：主窗口内容的根部套一层 ModalLayer（MainContent 已套好），它提供 LocalSheetHost / LocalMenuHost。
// 任何地方组合 DeadlinerSheet / ConfirmDialog / AlertDialog，内容都会经 ModalPortal 挂到 ModalLayer 上、画在整窗最上层：
// 不随「显示大小」缩放，在侧栏和页面之上居中。调用处离开组合（比如状态变回 null）即关闭。
//
// 行为（Mac `.sheet` 是模态的：开着时主窗口内容不可点、点外部无反应）：
// - 遮罩 #4D000000（WinUI SmokeFillColorDefault，浅深相同），吞掉所有指针事件，点遮罩不关闭；
// - 多层时只在最上层下面画一次遮罩；焦点陷在最上层卡片里（Tab 不出卡片，主窗口内容不能获得焦点）；
// - 进出 150 ms：遮罩淡入、卡片淡入并从 0.96 放大到 1；减少动态效果时无动画；
// - 退出动画期间仍按「最后一次」的内容画：内容 lambda 里不要对已经变回 null 的状态用 `!!`，先取成局部变量再用。

/** 一层窗口内模态（ModalLayer 内部使用）。 */
@Stable
class ModalEntry internal constructor(internal val id: Long, initialProgress: Float) {
    internal var content: @Composable () -> Unit by mutableStateOf({})
    internal var onExited: () -> Unit = {}
    internal var exiting by mutableStateOf(false)
    internal val progress = Animatable(initialProgress)
}

/**
 * 窗口内模态层的状态：从下到上打开着的 sheet / 对话框。`AppModel.sheets` 持有主窗口的这一份，
 * 菜单命令据 [isModalOpen] 判断「弹窗开着时不执行」（gaps §1.6）。只在 EDT 上访问。
 */
@Stable
class SheetHostState {
    internal val entries = mutableStateListOf<ModalEntry>()
    private var nextId = 0L

    /** 有打开着的窗口内模态（正在退出的不算）。 */
    val isModalOpen: Boolean get() = entries.any { !it.exiting }

    /** 打开着的层数（正在退出的不算）。 */
    val depth: Int get() = entries.count { !it.exiting }

    /**
     * 一层也没有了（退出动画也已结束）。退出中的卡片仍把焦点陷在里面，要等到这时页面才能重新拿到焦点；
     * 卡片移除后焦点落回窗口根部，页面自己的按键（如任务页多选的 Esc）需要再请求一次焦点。
     */
    val isEmpty: Boolean get() = entries.isEmpty()

    internal val top: ModalEntry? get() = entries.lastOrNull { !it.exiting }

    internal fun add(content: @Composable () -> Unit, onExited: () -> Unit, animate: Boolean): ModalEntry {
        val entry = ModalEntry(nextId++, if (animate) 0f else 1f)
        entry.content = content
        entry.onExited = onExited
        entries += entry
        return entry
    }

    internal fun beginExit(entry: ModalEntry) {
        if (entry in entries) entry.exiting = true
    }

    internal fun remove(entry: ModalEntry) {
        entries.remove(entry)
    }
}

/** 当前窗口的模态层（ModalLayer 提供；没有时 ModalPortal 就地画）。 */
val LocalSheetHost = staticCompositionLocalOf<SheetHostState?> { null }

/** 正在画的模态层（ModalLayer 画每一层时提供，卡片据此做进出动画、判断自己是不是最上层）。 */
internal val LocalModalEntry = staticCompositionLocalOf<ModalEntry?> { null }

/** 遮罩色：WinUI SmokeFillColorDefault（黑 30%，浅深相同；editor-detail §1.2）。 */
val ScrimColor = Color(0x4D000000)

/**
 * 主窗口根部的模态层：先画 [content]（侧栏、页面、各个弹窗宿主、整窗浮层），再画打开着的 sheet / 对话框和右键菜单。
 * 弹窗开着时 [content] 里的控件不能获得焦点。同时记下窗口本身的 Density（[LocalWindowDensity]），
 * 菜单和悬停提示据此不随「显示大小」缩放。
 */
@Composable
fun ModalLayer(state: SheetHostState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val menus = remember { MenuHostState() }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalSheetHost provides state,
        LocalMenuHost provides menus,
        LocalWindowDensity provides density,
    ) {
        Box(modifier.fillMaxSize().onGloballyPositioned { menus.coordinates = it }) {
            Box(
                Modifier
                    .fillMaxSize()
                    .focusProperties { onEnter = { if (state.isModalOpen) cancelFocusChange() } }
                    .focusGroup(),
            ) {
                content()
            }
            ModalLayers(state)
            ContextMenuHost(menus)
        }
    }
}

@Composable
private fun ModalLayers(state: SheetHostState) {
    val entries = state.entries.toList()
    if (entries.isEmpty()) return
    val reduce = LocalReduceMotion.current
    val topIndex = entries.indexOfLast { !it.exiting }
    val scrimIndex = if (topIndex >= 0) topIndex else entries.lastIndex
    val fading = entries.size == 1 || topIndex < 0
    entries.forEachIndexed { index, entry ->
        key(entry.id) {
            if (index == scrimIndex) {
                val scrimEntry = entries[scrimIndex]
                Scrim { if (fading) scrimEntry.progress.value else 1f }
            }
            CompositionLocalProvider(LocalModalEntry provides entry) {
                entry.content()
            }
            if (entry.exiting) Box(Modifier.fillMaxSize().blockPointer())
            LaunchedEffect(entry, entry.exiting) {
                if (!entry.exiting) {
                    if (entry.progress.value < 1f) {
                        if (reduce) entry.progress.snapTo(1f) else entry.progress.animateTo(1f, tween(MODAL_ANIMATION_MILLIS, easing = SwiftEaseOut))
                    }
                } else {
                    if (!reduce) entry.progress.animateTo(0f, tween(MODAL_ANIMATION_MILLIS, easing = SwiftEaseOut))
                    entry.onExited()
                    state.remove(entry)
                }
            }
        }
    }
}

private const val MODAL_ANIMATION_MILLIS = 150

/** 全窗遮罩：吞掉所有指针事件（含悬停，下面的控件不会有悬停效果），点击不关闭。 */
@Composable
private fun Scrim(alpha: () -> Float) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha() }
            .background(ScrimColor)
            .blockPointer(),
    )
}

private fun Modifier.blockPointer(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
}

/**
 * 把 [content] 挂到当前窗口的模态层上（最上层，整窗大小）。调用处离开组合时开始退出动画，结束后调 [onExited]
 * （如详情 → 编辑：等详情退出后再开编辑器，editor-detail §1.6）。没有 [LocalSheetHost] 时（单独渲染组件的测试）
 * 就地画遮罩和内容。
 */
@Composable
fun ModalPortal(onExited: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val host = LocalSheetHost.current
    if (host == null) {
        Box(Modifier.fillMaxSize()) {
            Scrim { 1f }
            content()
        }
        return
    }
    val currentContent by rememberUpdatedState(content)
    val currentOnExited by rememberUpdatedState(onExited)
    val reduce = LocalReduceMotion.current
    DisposableEffect(host) {
        val entry = host.add({ currentContent() }, { currentOnExited?.invoke() }, animate = !reduce)
        onDispose { host.beginExit(entry) }
    }
}

/**
 * 模态卡片的外框：整窗居中、尺寸 = min(给定尺寸, 可用 − 2×16)（窗口太小时表单区滚动，editor-detail §1.2），
 * 圆角 8、1 宽分隔线色描边、阴影黑 0.28 半径 32 y 8；进出动画；焦点陷在卡片里；按键交给 [onPreviewKey] / [onKey]
 * （前者在子控件之前、后者在子控件没处理时）。成为最上层时把焦点放进卡片（第一次给 [initialFocus]，它拿不到焦点时给卡片本身）。
 * 同一个弹窗里换内容时（[pageKey] 变了）也重新放一次：原来有焦点的控件离开组合后焦点就丢了，Esc、Enter 都收不到（08，实测）。
 */
@Composable
private fun ModalCardFrame(
    width: Dp,
    height: Dp?,
    background: Color,
    onPreviewKey: (KeyEvent) -> Boolean,
    onKey: (KeyEvent) -> Boolean,
    initialFocus: FocusRequester?,
    title: String?,
    pageKey: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalPalette.current
    val entry = LocalModalEntry.current
    val host = LocalSheetHost.current
    val cardFocus = remember { FocusRequester() }
    val firstLayout = remember { CompletableDeferred<Unit>() }
    val isTop = entry == null || host?.top == entry
    var focusedOnce by remember(pageKey) { mutableStateOf(false) }
    LaunchedEffect(isTop, pageKey) {
        if (!isTop) {
            // 上面又盖了一层（如保存失败的「操作失败」提示）：记下卡片里有焦点的控件，那一层关掉后还给它，
            // 同 WinUI ContentDialog 与 Mac（关掉提示后焦点回到原来的输入框，不用再点一下）。
            if (focusedOnce) cardFocus.saveFocusedChild()
            return@LaunchedEffect
        }
        // 换页时等一帧让输入框挂载。首次显示时 BoxWithConstraints 可能尚未测量，需等卡片实际完成排版。
        withFrameNanos { }
        firstLayout.await()
        if (focusedOnce && cardFocus.restoreFocusedChild()) return@LaunchedEffect
        val target = if (!focusedOnce) initialFocus ?: cardFocus else cardFocus
        focusedOnce = true
        // 初始输入框被禁用时，让卡片自身接收键盘事件。
        if (!target.requestFocus(FocusDirection.Enter) && target !== cardFocus) cardFocus.requestFocus()
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val margin = 32.dp
        val w = minOf(width, maxWidth - margin).coerceAtLeast(0.dp)
        val size = if (height != null) {
            Modifier.size(w, minOf(height, maxHeight - margin).coerceAtLeast(0.dp))
        } else {
            Modifier.width(w).heightIn(max = (maxHeight - margin).coerceAtLeast(0.dp))
        }
        val shape = RoundedCornerShape(8.dp)
        Column(
            size
                .graphicsLayer {
                    val p = entry?.progress?.value ?: 1f
                    alpha = p
                    scaleX = 0.96f + 0.04f * p
                    scaleY = 0.96f + 0.04f * p
                }
                .softShadow(shape, Color.Black.copy(alpha = 0.28f), 32.dp, y = 8.dp)
                .background(background, shape)
                .border(1.dp, t.semantic.separatorColor, shape)
                .clip(shape)
                .semantics { if (title != null) paneTitle = title }
                .focusProperties { onExit = { if (isTop) cancelFocusChange() } }
                .focusGroup()
                .onPreviewKeyEvent(onPreviewKey)
                .onKeyEvent(onKey)
                .focusRequester(cardFocus)
                .focusable()
                .onGloballyPositioned { firstLayout.complete(Unit) },
            content = content,
        )
    }
}

/** 不带修饰键的 Enter / 小键盘 Enter 按下（Shift+Enter 留给多行文本框换行）。弹窗、日期面板、灵感输入框共用。 */
internal fun KeyEvent.isPlainEnter(): Boolean =
    type == KeyEventType.KeyDown && (key == Key.Enter || key == Key.NumPadEnter) &&
        !isCtrlPressed && !isAltPressed && !isShiftPressed && !isMetaPressed

private fun KeyEvent.isCtrlEnter(): Boolean =
    type == KeyEventType.KeyDown && (key == Key.Enter || key == Key.NumPadEnter) && isCtrlPressed && !isAltPressed && !isMetaPressed

/** Esc 按下（弹窗取消；每日概览窗口的「Esc 关闭」也用它）。 */
internal fun KeyEvent.isEscape(): Boolean = type == KeyEventType.KeyDown && key == Key.Escape

// MARK: - Sheet

/**
 * 窗口内 sheet（Mac `.sheet` + `NavigationStack` 工具栏；详情、编辑器、快速添加、新建 / 管理分类共用）。
 * 结构按 08 §0「Windows 做法」与 editor-detail §1.3：
 * ```
 * ┌ 标题行 高 48：标题（15 SemiBold，左 20）…… [headerActions]（间距 4，右 12；按钮用 SheetHeaderButton）
 * ├ content（ColumnScope，通常是 GroupedForm，自己滚动）
 * └ 底栏 高 56：顶部 1 宽分隔线；[footer] 右对齐、间距 8、左右 20（[次按钮][主按钮]，按钮用 minWidth = DialogButtonMinWidth）
 * ```
 * [title] 为 null 时没有标题行，[footer] 为 null 时没有底栏。底色为分组表单底色（[FormColors]）。[navigationIcon] 画在标题左边
 * （推入页的返回按钮，用 [SheetHeaderButton]：左 20、按钮 28、隔 8 是标题）。
 *
 * 键盘（editor-detail §1.4）：Esc = [onDismissRequest]（[dismissOnEscape] 为 false 时吞掉不处理）；
 * Ctrl+Enter = [onPrimary]（[primaryEnabled] 时，任何焦点位置）；Enter = [onPrimary]（焦点在卡片本身，或单行文本框没有自己的
 * onSubmit 时，经 [LocalDefaultAction]）；焦点在按钮等控件上时 Enter 激活该控件；多行文本框里 Enter 换行。
 *
 * @param width / [height] 源码尺寸（详情 480×600、编辑器 520×640、新建 / 管理分类 480×560、快速添加 460×380）；
 *   [height] 为 null 时按内容高度。窗口放不下时缩小到「可用 − 32」。
 * @param initialFocus 打开时获得焦点的控件（编辑器 → 标题框）；为 null 时焦点在卡片本身（详情：Enter = 编辑）。
 * @param onExited 退出动画结束后调用。
 * @param pageKey 弹窗内换页（分类详情 ↔ 内容、管理分类列表 ↔ 表单）时传当前页：它一变就重新放一次焦点，
 *   有 [initialFocus] 给它，没有就给卡片本身。不换内容的弹窗不用传。
 * @param onPreviewKey 弹窗自己的快捷键（如 Alt+← 返回），在子控件之前、Esc 与 Ctrl+Enter 之后收到；返回 true 表示已处理。
 *   内容里的 `onPreviewKeyEvent` 在焦点位于卡片本身时收不到键，所以要从这里接。
 */
@Composable
fun DeadlinerSheet(
    title: String?,
    onDismissRequest: () -> Unit,
    width: Dp = 480.dp,
    height: Dp? = null,
    primaryEnabled: Boolean = true,
    onPrimary: (() -> Unit)? = null,
    dismissOnEscape: Boolean = true,
    initialFocus: FocusRequester? = null,
    onExited: (() -> Unit)? = null,
    pageKey: Any? = null,
    onPreviewKey: ((KeyEvent) -> Boolean)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalPortal(onExited) {
        val t = LocalPalette.current
        val colors = FormColors.of(t.isDark)
        val primary = if (primaryEnabled) onPrimary else null
        ModalCardFrame(
            width = width,
            height = height,
            background = colors.background,
            onPreviewKey = { event ->
                when {
                    event.isEscape() -> {
                        if (dismissOnEscape) onDismissRequest()
                        true
                    }
                    event.isCtrlEnter() && onPrimary != null -> {
                        primary?.invoke()
                        true
                    }
                    else -> onPreviewKey?.invoke(event) ?: false
                }
            },
            onKey = { event ->
                if (event.isPlainEnter() && onPrimary != null) {
                    primary?.invoke()
                    true
                } else {
                    false
                }
            },
            initialFocus = initialFocus,
            title = title,
            pageKey = pageKey,
        ) {
            CompositionLocalProvider(LocalDefaultAction provides primary) {
                if (title != null) SheetHeader(title, navigationIcon, headerActions)
                Column(Modifier.weight(1f, fill = height != null).fillMaxWidth(), content = content)
                if (footer != null) SheetFooter(footer)
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, navigationIcon: (@Composable () -> Unit)?, actions: (@Composable RowScope.() -> Unit)?) {
    val t = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().height(48.dp).padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigationIcon != null) {
            navigationIcon()
            Spacer(Modifier.width(8.dp))
        }
        Text(
            title,
            style = DeadlinerType.title3.weight(FontWeight.SemiBold),
            color = t.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (actions != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

@Composable
private fun SheetFooter(content: @Composable RowScope.() -> Unit) {
    val t = LocalPalette.current
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(t.semantic.separatorColor))
        Row(
            Modifier.fillMaxWidth().height(55.dp).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** sheet 标题行右侧的图标按钮（28×28、图标 16、悬停提示；editor-detail §1.3）。 */
@Composable
fun SheetHeaderButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tooltip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    toggled: Boolean = false,
) = CommandBarButton(icon, tooltip, onClick, modifier, enabled, toggled, height = 28.dp, minWidth = 28.dp)

// MARK: - 确认框与提示框

/** 对话框按钮的角色：[DEFAULT] 强调色、Enter 触发；[DESTRUCTIVE] 红字；[CANCEL] Esc 触发；[NORMAL] 普通。 */
enum class DialogButtonRole { DEFAULT, NORMAL, DESTRUCTIVE, CANCEL }

/** 对话框里的一个按钮。 */
class DialogButton(
    val label: String,
    val role: DialogButtonRole = DialogButtonRole.NORMAL,
    val enabled: Boolean = true,
    val onClick: () -> Unit = {},
)

/**
 * 确认框（Mac `confirmationDialog` / `alert`；08 §0：Windows 用 ContentDialog 风格）。
 * 内容区：标题（18 SemiBold）+ 说明（13），内边距 24；底部按钮区（SolidBackgroundFillColorBase 底，内边距 24）里
 * 按 [buttons] 的顺序等宽排开、间距 8（ContentDialog 的习惯：确认类在前，「取消」在后）；只有一个按钮时占右半边。
 *
 * 点按任一按钮：先 [onDismissRequest]（关闭，同 Mac 点了按钮对话框就收起），再执行按钮的 onClick。
 * 键盘：Enter（及 Ctrl+Enter）= [DialogButtonRole.DEFAULT] 按钮（没有就不处理；删除确认按 Mac 没有默认按钮，02 §3.5）；
 * Esc = [DialogButtonRole.CANCEL] 按钮，没有则 [onDismissRequest]。
 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String?,
    buttons: List<DialogButton>,
    onDismissRequest: () -> Unit,
    width: Dp = 400.dp,
) {
    ModalPortal {
        val t = LocalPalette.current
        fun activate(button: DialogButton) {
            if (!button.enabled) return
            onDismissRequest()
            button.onClick()
        }
        val default = buttons.firstOrNull { it.role == DialogButtonRole.DEFAULT && it.enabled }
        val cancel = buttons.firstOrNull { it.role == DialogButtonRole.CANCEL }
        ModalCardFrame(
            width = width,
            height = null,
            background = WinControlColors.dialogBody(t.isDark),
            onPreviewKey = { event ->
                when {
                    event.isEscape() -> {
                        if (cancel != null) activate(cancel) else onDismissRequest()
                        true
                    }
                    event.isCtrlEnter() && default != null -> {
                        activate(default)
                        true
                    }
                    else -> false
                }
            },
            onKey = { event ->
                if (event.isPlainEnter() && default != null) {
                    activate(default)
                    true
                } else {
                    false
                }
            },
            initialFocus = null,
            title = title,
        ) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, style = DeadlinerType.body, color = t.onSurface)
                if (!message.isNullOrEmpty()) Text(message, style = DeadlinerType.body, color = t.onSurface)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.semantic.separatorColor))
            Row(
                Modifier.fillMaxWidth().background(WinControlColors.dialogFooter(t.isDark)).padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (buttons.size == 1) Spacer(Modifier.weight(1f))
                for (button in buttons) {
                    val m = Modifier.weight(1f)
                    when (button.role) {
                        DialogButtonRole.DEFAULT -> AccentButton(button.label, { activate(button) }, m, button.enabled)
                        DialogButtonRole.DESTRUCTIVE -> DestructiveButton(button.label, { activate(button) }, m, button.enabled)
                        DialogButtonRole.NORMAL, DialogButtonRole.CANCEL -> StandardButton(button.label, { activate(button) }, m, button.enabled)
                    }
                }
            }
        }
    }
}

/**
 * 提示框（Mac `.alert`，如「操作失败」「无法完成操作」，`App/DeadlinerApp.swift:423-427`）：一个默认按钮（默认「好」），
 * Enter 与 Esc 都关闭（editor-detail §1.4）。
 */
@Composable
fun AlertDialog(
    title: String,
    message: String?,
    onDismissRequest: () -> Unit,
    buttonLabel: String = tr("好"),
    width: Dp = 400.dp,
) = ConfirmDialog(title, message, listOf(DialogButton(buttonLabel, DialogButtonRole.DEFAULT)), onDismissRequest, width)

// MARK: - 分组表单

/**
 * 分组表单的颜色（Mac `Form(.grouped)`，按 `zh-Hans/editor-light|dark.png` 逐像素实测，editor-detail §2）。
 * design-tokens 的 `groupedForm`（浅 #F9F9F9 / 深 #313131 等）与所有参考图不符（勘误 E14，归 08 修正），这里用实测值。
 */
object FormColors {
    class Set(
        /** 表单底（= 页面底）。 */
        val background: Color,
        /** 分组块底。 */
        val group: Color,
        /** 行分隔线。 */
        val separator: Color,
        /** 行内输入文字（AppKit textColor）。 */
        val inputText: Color,
        /** 输入框占位（比次要文字深）。 */
        val placeholder: Color,
        /** 链接按钮（macOS linkColor，转 sRGB 后实测），如「管理分类…」。 */
        val link: Color,
    )

    val light = Set(Color(0xFFFFFFFF), Color(0xFFF7F7F7), Color(0xFFEBEBEB), Color(0xFF060606), Color.Black.copy(alpha = 0.75f), Color(0xFF0068DA))
    val dark = Set(Color(0xFF1E1E1E), Color(0xFF252525), Color(0xFF2F2F2F), Color(0xFFFAFAFA), Color.White.copy(alpha = 0.80f), Color(0xFF419CFF))

    /**
     * 透明底表单（专注记录页，Mac `.scrollContentBackground(.hidden)`）：底全透明，分组块与分隔线是半透明的黑 / 白，让页面的氛围光透出来。
     * 参考图 `focus-*` 原始像素：组底 α 8/255；叠在白 / #1E1E1E 上是 #F7F7F7 / #252525，分隔线再叠上去是 #EBEBEB / #303030，与不透明版相同。
     */
    val translucentLight = Set(Color.Transparent, Color(0x08000000), Color(0x0C000000), light.inputText, light.placeholder, light.link)
    val translucentDark = Set(Color.Transparent, Color(0x08FFFFFF), Color(0x0DFFFFFF), dark.inputText, dark.placeholder, dark.link)

    fun of(isDark: Boolean) = if (isDark) dark else light

    internal fun of(isDark: Boolean, translucent: Boolean) = if (!translucent) of(isDark) else if (isDark) translucentDark else translucentLight
}

/** 当前表单是不是透明底（[GroupedForm] 的 `transparentBackground`）；[FormGroup]、[FormDivider] 据此取半透明的颜色。 */
private val LocalFormTranslucent = compositionLocalOf { false }

/** 分组表单的几何（editor-detail §2；1pt = 1dp）。 */
object FormMetrics {
    /** 分组左右内缩（组宽 = 弹窗宽 − 40）。 */
    val groupInset = 20.dp

    /** 分组圆角。 */
    val groupRadius = 10.dp

    /** 行左右内边距（文字从组边 10 起），分隔线左右也各缩 10。 */
    val rowPadding = 10.dp

    /** 普通文字行、子任务行。 */
    val rowHeight = 36.dp

    /**
     * 开关行（[FormToggleRow]）：36.5（Mac 表单按内容算出半点；编辑器「标星」与设置 `settings-notifications-*` 的开关行
     * 参考图实测都是 73px，2x）。
     */
    val toggleRowHeight = 36.5.dp

    /** 带说明的开关行（标题 16 + 说明 13，上下各约 5.5；Mac 探针实测）。 */
    val detailToggleRowHeight = 40.dp

    /** 标题输入行。 */
    val titleRowHeight = 40.dp

    /** 含 26 高日期胶囊的行。 */
    val chipRowHeight = 42.dp

    /** 备注区（3 行最小）：3 × [notesLineHeight] + 2 × [notesPadding]。 */
    val notesRowHeight = 68.dp

    /**
     * 多行输入（任务备注 `lineLimit(3...6)`、习惯描述 `lineLimit(2...5)`）每行的高度：Mac 正文 13pt 一行 16，中英文相同
     * （参考图 editor-*：三行的备注区 68 = 3 × 16 + 20）。Compose 默认英文一行 15.5、中文 18，行数多了就比 Mac 矮或高，
     * 最多行数按英文行高算，中文五行就开始滚动（全面检查复检 g4）。
     */
    val notesLineHeight = 16.dp

    /** 多行输入的上下内边距（Mac 各 10）。 */
    val notesPadding = 10.dp

    /** 相邻两组之间（无标题）；第一组距顶 = 表单顶部留白 10 + 10。 */
    val groupSpacing = 10.dp

    /** 组标题块高（含上面的 10，组与组之间合计 56）。 */
    val headerBlockHeight = 46.dp
}

/**
 * 分组表单（Mac `Form { Section … }.formStyle(.grouped)`）：表单底色、竖向滚动（[OverlayVerticalScrollbar]：叠在内容上、不占宽、静止时不显示），
 * 顶部留白 10、底部 20。里面放 [FormGroup]。
 *
 * [transparentBackground]：不画表单底色，里面的 [FormGroup]、[FormDivider] 改用半透明的颜色（[FormColors.translucentLight] /
 * [FormColors.translucentDark]），页面的氛围光透得出来（专注记录页）。
 * [contentInset]：内容左右各再缩多少（Mac `contentMargins(.horizontal)`，设置页 680 居中）；底色、滚动条仍占满宽度。
 */
@Composable
fun GroupedForm(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    transparentBackground: Boolean = false,
    contentInset: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalPalette.current
    val scrollbarActivity = rememberScrollbarActivity()
    Box(modifier.fillMaxWidth().background(FormColors.of(t.isDark, transparentBackground).background).revealsScrollbar(scrollbarActivity)) {
        CompositionLocalProvider(LocalFormTranslucent provides transparentBackground) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(scrollState).padding(start = contentInset, end = contentInset, top = FormMetrics.groupSpacing, bottom = 20.dp),
                content = content,
            )
        }
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(scrollState),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp),
            scrollbarActivity,
        )
    }
}

/**
 * 一个分组（Mac `Section`）：左右内缩 20、圆角 10 的分组块。[header] 非空时组上方有标题块（13 SemiBold，与行文字对齐；
 * [headerAccessory] 右对齐，如「管理分类…」）；[footer] 非空时组下方有脚注（subheadline 11、次要色；错误脚注用 [footerColor]，
 * Mac `.foregroundStyle(.red)` = `t.system.red`）。
 * 行与行之间用 [FormDivider] 分开（Mac 自动画，这里显式放）。
 */
@Composable
fun FormGroup(
    modifier: Modifier = Modifier,
    header: String? = null,
    headerAccessory: (@Composable () -> Unit)? = null,
    footer: String? = null,
    footerColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalPalette.current
    val colors = FormColors.of(t.isDark, LocalFormTranslucent.current)
    Column(modifier.fillMaxWidth().padding(horizontal = FormMetrics.groupInset)) {
        Spacer(Modifier.height(FormMetrics.groupSpacing))
        if (header != null) FormSectionHeader(header, headerAccessory)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(FormMetrics.groupRadius)).background(colors.group),
            content = content,
        )
        if (footer != null) FormSectionFooter(footer, footerColor)
    }
}

/**
 * 组标题块（高 46，左缩进 10 与行文字对齐）。一般经 [FormGroup] 的 header 使用。
 *
 * - 字：13 SemiBold。Mac 分组表单的组标题不是 `.headline`（13 Bold）：en editor 参考图「Category」墨迹宽 115px（2x），
 *   SF Pro 13 SemiBold 约 116、Bold 约 119；中文 PingFang 最粗就是 Semibold，两种写法几乎一样。
 * - 位置：标题和附件都按**基线**定位，不贴底、不居中。Compose 按一行里实际用到的字体排行框，中文回退到 PingFang 时行框更高，
 *   贴底时中文基线比英文高约 1.25pt，与字体有关（Windows 上回退的是微软雅黑，差得更多）。Mac 的组标题贴底排、按 CoreText 的度量，
 *   中文基线也比英文高，但只高约 0.85pt（参考图 editor 三个组标题，2x：en 基线在组顶上方 25px，zh 约 26.7px）。
 *   按基线定位与字体无关，取两种语言的中间值 [HeaderBaselineAboveGroup] = 13：en 比 Mac 高 0.5pt、zh 低约 0.4pt。
 *   附件（「管理分类…」，caption 10）的基线再高 [HeaderAccessoryRaise]。附件应是文字类控件（要有基线）。
 */
@Composable
fun FormSectionHeader(text: String, accessory: (@Composable () -> Unit)? = null) {
    val t = LocalPalette.current
    val baseline = FormMetrics.headerBlockHeight - HeaderBaselineAboveGroup
    Row(Modifier.fillMaxWidth().height(FormMetrics.headerBlockHeight).padding(horizontal = FormMetrics.rowPadding)) {
        Text(
            text,
            style = DeadlinerType.headline.weight(FontWeight.SemiBold),
            color = t.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).paddingFrom(FirstBaseline, before = baseline),
        )
        if (accessory != null) {
            Box(Modifier.paddingFrom(FirstBaseline, before = baseline - HeaderAccessoryRaise)) { accessory() }
        }
    }
}

/** 组标题的基线在组顶上方的距离（参考图 editor，2x：组顶 370 / 728 / 1016，en 基线 345 / 703 / 991，zh 约高 1.7px；见 [FormSectionHeader]）。 */
private val HeaderBaselineAboveGroup = 13.dp

/** 组标题右侧附件的基线比标题基线高出的距离（en 参考图：「Manage Categories…」基线 699，「Category」702，2x）。 */
private val HeaderAccessoryRaise = 1.5.dp

/**
 * 组脚注（subheadline 11、次要色、左缩进 10、在组下方 10、行距 14）。一般经 [FormGroup] 的 footer 使用。
 * 位置与行距按参考图 `settings-today-*` / `settings-notifications-*` 实测（2x：脚注墨迹从组底下方 +24 / +25 起，
 * 行距 28；脚注到下一组标题 68）。行距用 [FixedLineText] 固定：英文脚注的弯引号也是回退字体，会把那一行撑高 1。
 * [color] 为 null 时是次要色。
 */
@Composable
fun FormSectionFooter(text: String, color: Color? = null) {
    val t = LocalPalette.current
    FixedLineText(
        text,
        style = DeadlinerType.subheadline,
        lineHeight = DeadlinerType.subheadlineLineHeight,
        color = color ?: t.onSurfaceVariant,
        modifier = Modifier.padding(start = FormMetrics.rowPadding, end = FormMetrics.rowPadding, top = 10.dp),
    )
}

/** 一行（左右内边距 10、最小高 [minHeight]，内容竖直居中，横向间距 [spacing]，对应 Mac 行内 `HStack(spacing:)`）。 */
@Composable
fun FormRow(
    modifier: Modifier = Modifier,
    minHeight: Dp = FormMetrics.rowHeight,
    spacing: Dp = 8.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = FormMetrics.rowPadding),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 带标签的一行（Mac `LabeledContent` / 带标题的控件）：左标签（body 13、`t.onSurface`，[indent] 只缩标签），右侧 [trailing] 按自身宽度贴右边。
 *
 * 放不下时（标签宽 + 12 + 右侧宽 > 行宽）分成两行：标签在上，右侧控件右对齐在下（Mac `LabeledContent` 的做法；参考图 en/settings-menuBar 的
 * 「Due-soon range」，07 gaps G15）。几何：标签占行顶下方 10–26，右侧控件的中线在行顶下方 46；配合 `SettingsRowMetrics` 的写法整行高 68。
 */
@Composable
fun FormLabeledRow(
    label: String,
    modifier: Modifier = Modifier,
    minHeight: Dp = FormMetrics.rowHeight,
    indent: Dp = 0.dp,
    trailing: @Composable RowScope.() -> Unit,
) {
    val t = LocalPalette.current
    Layout(
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = FormMetrics.rowPadding),
        content = {
            Text(
                label,
                style = DeadlinerType.body,
                color = t.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = indent),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(LabeledRowSpacing), verticalAlignment = Alignment.CenterVertically, content = trailing)
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        // 右侧先按自身宽度排好；最小高度照传，里面的控件自己在行里竖直居中。
        val control = measurables[1].measure(constraints.copy(minWidth = 0))
        val wraps = measurables[0].maxIntrinsicWidth(Constraints.Infinity) + LabeledRowWrapGap.roundToPx() + control.width > width && control.width > 0
        val labelWidth = if (wraps) width else (width - control.width - LabeledRowSpacing.roundToPx()).coerceAtLeast(0)
        val text = measurables[0].measure(Constraints(minWidth = labelWidth, maxWidth = labelWidth))
        if (wraps) {
            val top = LabeledRowWrappedTop.roundToPx()
            layout(width, top + control.height) {
                text.placeRelative(0, LabeledRowWrappedLabelCenter.roundToPx() - text.height / 2)
                control.placeRelative(width - control.width, top)
            }
        } else {
            val height = maxOf(constraints.minHeight, text.height, control.height)
            layout(width, height) {
                text.placeRelative(0, Alignment.CenterVertically.align(text.height, height))
                control.placeRelative(width - control.width, Alignment.CenterVertically.align(control.height, height))
            }
        }
    }
}

private val LabeledRowSpacing = 8.dp
private val LabeledRowWrapGap = 12.dp
private val LabeledRowWrappedLabelCenter = 18.dp
private val LabeledRowWrappedTop = 28.dp

/**
 * 开关行（Mac 分组表单里的 `Toggle`：左标签、右 [ToggleSwitch]），行高 [FormMetrics.toggleRowHeight]；标签也是开关的无障碍名称。
 *
 * [indent]：子项的标签缩进（托盘设置 16），分隔线仍整宽，由调用方照常放。
 * [detail]：标签下面的说明（Mac `Toggle { Text(title); Text(detail) }`，托盘「概况数据」的子项）：caption、次要色，行高 40，
 * 开关与标题那一行对齐。禁用时只有开关变淡，文字不变。
 */
@Composable
fun FormToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    indent: Dp = 0.dp,
    detail: String? = null,
) {
    val t = LocalPalette.current
    val title = @Composable { titleModifier: Modifier ->
        // 有说明时两行都固定行高，中文回退字体不撑高整行。
        Text(label, style = if (detail == null) DeadlinerType.body else DeadlinerType.body.withLineHeight(16.dp), color = t.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = titleModifier)
    }
    if (detail == null) {
        FormRow(modifier, minHeight = FormMetrics.toggleRowHeight) {
            title(Modifier.weight(1f).padding(start = indent))
            ToggleSwitch(checked, onCheckedChange, enabled = enabled, contentDescription = label)
        }
        return
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = FormMetrics.detailToggleRowHeight).padding(horizontal = FormMetrics.rowPadding, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(start = indent), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            title(Modifier)
            Text(detail, style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight), color = t.onSurfaceVariant)
        }
        ToggleSwitch(checked, onCheckedChange, enabled = enabled, contentDescription = label)
    }
}

/** 行分隔线（1 宽，左右各缩 10；浅 #EBEBEB / 深 #2F2F2F，透明底表单里是叠出来差不多的半透明色）。 */
@Composable
fun FormDivider(modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Box(modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding).height(1.dp).background(FormColors.of(t.isDark, LocalFormTranslucent.current).separator))
}

/** 链接样式的按钮（Mac 表单里的 `.link` 按钮，如编辑器分类组标题右侧的「管理分类…」）：caption 10、链接色。 */
@Composable
fun FormLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = LocalPalette.current
    Text(
        text,
        style = DeadlinerType.caption,
        color = FormColors.of(t.isDark).link.copy(alpha = if (enabled) 1f else DisabledAlpha),
        maxLines = 1,
        modifier = modifier.clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
    )
}
