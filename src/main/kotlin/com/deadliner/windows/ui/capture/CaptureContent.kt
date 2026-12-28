package com.deadliner.windows.ui.capture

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.isPlainEnter
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.CardGrid
import com.deadliner.windows.ui.components.ControlCornerRadius
import com.deadliner.windows.ui.components.DeadlinerDropdown
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DisabledAlpha
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.contextMenu
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.ChevronDown
import io.github.composefluent.icons.regular.Delete
import io.github.composefluent.icons.regular.Edit
import io.github.composefluent.icons.regular.Lightbulb
import io.github.composefluent.icons.regular.Target
import io.github.composefluent.icons.regular.TaskListLtr
import io.github.composefluent.icons.regular.Wand
import java.time.Instant
import java.time.ZoneId

/** 整理灵感的去向（Mac `CaptureView.Organize.Target`）。 */
enum class OrganizeTarget { TASK, HABIT }

/** 灵感页的测试标签。 */
object CaptureTags {
    const val COMPOSER = "capture.composer"
    const val SAVE = "capture.save"
    const val CARD = "capture.card."
    const val CARD_ORGANIZE = "capture.card.organize."
    const val CARD_DELETE = "capture.card.delete."
    const val BATCH_BAR = "capture.batchBar"
    const val EMPTY = "capture.empty"
}

/** 灵感页的尺寸（Mac `CaptureView.swift:175-291`，1pt = 1dp）。 */
object CaptureMetrics {
    val horizontalPadding = 24.dp
    val topPadding = 16.dp

    /** 底部留白（给批量操作栏让位）。 */
    val bottomPadding = 100.dp
    val sectionSpacing = 18.dp
    val cardPadding = 16.dp
    val cardSpacing = 8.dp
    val composerSpacing = 10.dp
    val cardRadius = Tokens.Radius.card.dp

    /** 卡片底行（相对时间与悬停按钮）高度。 */
    val footerHeight = 20.dp

    /** 正文与输入框的行高：Mac 13pt 正文（中文回退 PingFang）一行 16pt（参考图单行卡高 76 = 16+16+8+20+16）。 */
    val bodyLineHeight = 16.dp
}

/**
 * 灵感页主体（Mac `CaptureContent`，`Features/Capture/CaptureView.swift:161-229`）：不依赖 Core，截图测试直接渲染它。
 * 竖向滚动；内容宽度不超过 [CardLayout.maxContentWidth] 并居中，外加左右 24、上 16、下 100；自上而下间距 18：
 * 输入块 → 空状态（图标 + 说明）或「最近的灵感」+ 卡片网格。不画背景（参考图是透明底）。
 *
 * @param searchText 用**原始**搜索词判断空状态文案（未去空白，`CaptureView.swift:182`）。
 * @param selection null 表示不在多选；否则卡片画选中描边，点按切换选择。
 * @param now 相对时间的基准（灵感页每分钟、以及列表变化时取一次当时的现在）。
 */
@Composable
fun CaptureContent(
    items: List<CaptureStore.Idea>,
    draft: String,
    onDraftChange: (String) -> Unit,
    now: Instant,
    modifier: Modifier = Modifier,
    searchText: String = "",
    selection: Set<String>? = null,
    layout: CardLayout = CardLayout.SINGLE,
    zone: ZoneId = ZoneId.systemDefault(),
    draftState: CaptureStore.DraftState = CaptureStore.DraftState.IDLE,
    composerFocus: FocusRequester? = null,
    scrollState: ScrollState = rememberScrollState(),
    onSave: () -> Unit = {},
    onOpen: (CaptureStore.Idea) -> Unit = {},
    onOrganize: (CaptureStore.Idea, OrganizeTarget) -> Unit = { _, _ -> },
    onDelete: (CaptureStore.Idea) -> Unit = {},
    onToggle: (CaptureStore.Idea) -> Unit = {},
) {
    val t = LocalPalette.current
    val scrollbarActivity = rememberScrollbarActivity()
    Box(modifier.fillMaxSize().revealsScrollbar(scrollbarActivity)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    start = CaptureMetrics.horizontalPadding,
                    end = CaptureMetrics.horizontalPadding,
                    top = CaptureMetrics.topPadding,
                    bottom = CaptureMetrics.bottomPadding,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = layout.maxContentWidth.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(CaptureMetrics.sectionSpacing),
            ) {
                Composer(draft, onDraftChange, draftState, composerFocus, onSave)
                if (items.isEmpty()) {
                    EmptyState(searchText)
                } else {
                    Text(
                        tr("最近的灵感"),
                        style = DeadlinerType.body.weight(FontWeight.SemiBold).withLineHeight(CaptureMetrics.bodyLineHeight),
                        color = t.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    CardGrid(items, layout.columnCount, key = { it.id }) { idea ->
                        CaptureCard(
                            idea = idea,
                            relativeTime = idea.createdAt?.let { RelativeTime.format(it, now, zone) }.orEmpty(),
                            selected = selection?.let { idea.id in it },
                            onOpen = { onOpen(idea) },
                            onOrganize = { onOrganize(idea, it) },
                            onDelete = { onDelete(idea) },
                            onToggle = { onToggle(idea) },
                        )
                    }
                }
            }
        }
        // 叠在内容上、静止时不显示（Mac 叠加式滚动条；汇总 C13）。
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(scrollState),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp),
            scrollbarActivity,
        )
    }
}

/**
 * 输入块（`CaptureView.swift:209-228`）：标题「先记下一个想法」、无边框多行输入框（2～6 行）、
 * 底行说明 +「保存灵感」（填充强调色按钮；去空白后为空时禁用）。底色 `groupBg`、圆角 28、内边距 16、间距 10。
 *
 * 按键（quickadd-capture §2.5）：Enter 与 Ctrl+Enter 保存（Mac `.onSubmit` 与按钮的 ⌘↩），Shift+Enter 换行。
 *
 * 保存排队期间（[CaptureStore.DraftState.SAVING]）只禁用「保存灵感」，输入框保持可用：禁用会让它失去焦点、写完也不会回来，
 * 而 Mac 同步写入、输入框一直有焦点，可以接着打下一条（`CaptureView.swift:88-90、212-216`）。锁定由
 * [CaptureStore.editDraft] 负责：排队期间的编辑一律丢弃，框里仍显示已提交的原文。用 [TextFieldValue] 版文本框：String 版会记住
 * 最后一次回调的文字，被丢弃的编辑留在里面，写入失败后再打出同样的文字时不再回调。
 */
@Composable
private fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    draftState: CaptureStore.DraftState,
    focusRequester: FocusRequester?,
    onSave: () -> Unit,
) {
    val t = LocalPalette.current
    val editable = draftState != CaptureStore.DraftState.SAVING
    val saveEnabled = editable && draft.trimSwift().isNotEmpty()
    val saveFailed = draftState == CaptureStore.DraftState.FAILED
    val shape = RoundedCornerShape(CaptureMetrics.cardRadius)
    val bodyStyle = DeadlinerType.body.withLineHeight(CaptureMetrics.bodyLineHeight)
    // 光标、选区和输入法组字跟着文本框走；文字以 [draft] 为准（被丢弃或从外面改掉时光标放到末尾）。
    var field by remember { mutableStateOf(TextFieldValue(draft)) }
    val shown = if (field.text == draft) field else TextFieldValue(draft, TextRange(draft.length))
    Column(
        Modifier.fillMaxWidth().background(t.groupBg, shape).padding(CaptureMetrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(CaptureMetrics.composerSpacing),
    ) {
        Text(tr("先记下一个想法"), style = DeadlinerType.headline.withLineHeight(CaptureMetrics.bodyLineHeight), color = t.onSurface)
        DeadlinerTextField(
            value = shown,
            onValueChange = {
                field = it
                if (it.text != shown.text) onDraftChange(it.text)
            },
            modifier = Modifier.fillMaxWidth().testTag(CaptureTags.COMPOSER),
            placeholder = tr("例如：也许可以开始每周复盘……"),
            singleLine = false,
            minLines = 2,
            maxLines = 6,
            look = TextFieldLook.PLAIN,
            textStyle = bodyStyle,
            focusRequester = focusRequester,
            onSubmit = { if (saveEnabled) onSave() },
            onPreviewKey = { event ->
                if (event.isPlainEnter()) {
                    if (saveEnabled) onSave()
                    true
                } else {
                    false
                }
            },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (saveFailed) tr("capture.saveFailed") else tr("之后再整理成任务或习惯"),
                style = DeadlinerType.caption,
                color = if (saveFailed) t.error else t.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            AccentButton(tr("保存灵感"), onSave, Modifier.testTag(CaptureTags.SAVE), enabled = saveEnabled, height = 24.dp)
        }
    }
}

/** 空状态（`CaptureView.swift:179-187`）：灯泡 30 + callout，次要色，居中，上留 40。 */
@Composable
private fun EmptyState(searchText: String) {
    val t = LocalPalette.current
    Column(
        Modifier.fillMaxWidth().padding(top = 40.dp).testTag(CaptureTags.EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Regular.Lightbulb, null, Modifier.size(30.dp), t.onSurfaceVariant)
        Text(
            if (searchText.isEmpty()) tr("还没有新的灵感。先写下来，之后再整理成任务或习惯。") else tr("没有找到匹配的灵感"),
            style = DeadlinerType.callout,
            color = t.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 一条灵感（`CaptureView.swift:232-291`）：正文（body，最多 5 行，原样不去空白）+ 底行（高 20：相对时间；悬停且不在多选时
 * 右侧出现「整理」菜单与删除按钮，无动画）。底色 tertiary 12%、圆角 28、内边距 16、间距 8；**没有**悬停抬升、阴影和勾选角标。
 * 多选时画内侧描边：选中 primary 2.5，未选中 onSurface 15% 1。
 *
 * 点按：多选中或按住 Ctrl → 切换选择（Ctrl 点按会进入多选），否则打开详情。右键菜单在多选中也有。
 */
@Composable
private fun CaptureCard(
    idea: CaptureStore.Idea,
    relativeTime: String,
    selected: Boolean?,
    onOpen: () -> Unit,
    onOrganize: (OrganizeTarget) -> Unit,
    onDelete: () -> Unit,
    onToggle: () -> Unit,
) {
    val t = LocalPalette.current
    val shape = RoundedCornerShape(CaptureMetrics.cardRadius)
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var ctrlOnPress by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val showActions = (hovered || menuOpen) && selected == null
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(CaptureTags.CARD + idea.id)
            .clip(shape)
            // Mac `.opacity()` 是乘在颜色自身的不透明度上（CaptureView.swift:270、274）；onSurface 本身带 0.85，
            // 描边实际为 0.85 × 0.15，不能用 copy(alpha = 0.15f) 替换。
            .background(t.tertiary.opacity(0.12f), shape)
            .then(
                when (selected) {
                    null -> Modifier
                    true -> Modifier.border(2.5.dp, t.primary, shape)
                    false -> Modifier.border(1.dp, t.onSurface.opacity(0.15f), shape)
                },
            )
            .hoverable(source)
            .pointerInput(Unit) {
                // 记下按下时是否按住 Ctrl（clickable 的回调里拿不到修饰键）。
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) ctrlOnPress = event.keyboardModifiers.isCtrlPressed
                    }
                }
            }
            .contextMenu {
                listOf(
                    MenuEntry.Action(tr("编辑"), Icons.Regular.Edit, onClick = onOpen),
                    MenuEntry.Action(tr("整理成任务"), Icons.Regular.TaskListLtr) { onOrganize(OrganizeTarget.TASK) },
                    MenuEntry.Action(tr("整理成习惯"), Icons.Regular.Target) { onOrganize(OrganizeTarget.HABIT) },
                    MenuEntry.Divider,
                    MenuEntry.Action(tr("选择"), Icons.Regular.CheckmarkCircle, onClick = onToggle),
                    MenuEntry.Action(tr("删除"), Icons.Regular.Delete, destructive = true, onClick = onDelete),
                )
            }
            .clickable(source, indication = null, role = Role.Button) {
                val ctrl = ctrlOnPress
                ctrlOnPress = false
                if (selected != null || ctrl) onToggle() else onOpen()
            }
            .semantics { if (selected != null) this.selected = selected }
            .padding(CaptureMetrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(CaptureMetrics.cardSpacing),
    ) {
        Text(
            idea.text,
            style = DeadlinerType.body.withLineHeight(CaptureMetrics.bodyLineHeight),
            color = t.onSurface,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth().height(CaptureMetrics.footerHeight), verticalAlignment = Alignment.CenterVertically) {
            Text(relativeTime, style = DeadlinerType.caption, color = t.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
            if (showActions) {
                Box {
                    MenuTrigger(
                        icon = Icons.Regular.Wand,
                        label = tr("整理"),
                        color = t.onSurfaceVariant,
                        textStyle = DeadlinerType.caption.weight(FontWeight.SemiBold),
                        iconSize = 12.dp,
                        height = CaptureMetrics.footerHeight,
                        modifier = Modifier.testTag(CaptureTags.CARD_ORGANIZE + idea.id),
                        onClick = { menuOpen = true },
                    )
                    DeadlinerDropdown(menuOpen, { menuOpen = false }, entries = { organizeEntries(onOrganize) })
                }
                HelpTooltip(tr("删除")) {
                    SubtleIconButton(
                        Icons.Regular.Delete,
                        tr("删除"),
                        t.onSurfaceVariant,
                        Modifier.testTag(CaptureTags.CARD_DELETE + idea.id),
                        onClick = onDelete,
                    )
                }
            }
        }
    }
}

/** 「整理成任务 / 整理成习惯」两项（卡片上的「整理」菜单与批量栏共用前两项）。 */
internal fun organizeEntries(onOrganize: (OrganizeTarget) -> Unit): List<MenuEntry> = listOf(
    MenuEntry.Action(tr("整理成任务"), Icons.Regular.TaskListLtr) { onOrganize(OrganizeTarget.TASK) },
    MenuEntry.Action(tr("整理成习惯"), Icons.Regular.Target) { onOrganize(OrganizeTarget.HABIT) },
)

/**
 * 下拉菜单的触发控件（Mac 无边框样式的 `Menu`：图标 + 文字 + 小箭头；与 [DeadlinerDropdown] 放在同一个 Box 里）。
 * 外观同无边框按钮：透明底，悬停 / 按下浅色底，圆角 4；禁用整体 0.4。
 */
@Composable
internal fun MenuTrigger(
    icon: ImageVector,
    label: String,
    color: Color,
    textStyle: TextStyle,
    iconSize: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(ControlCornerRadius)
    Row(
        modifier
            .alpha(if (enabled) 1f else DisabledAlpha)
            .height(height)
            .clip(shape)
            .background(
                when {
                    enabled && pressed -> WinControlColors.subtlePressed(t.isDark)
                    enabled && hovered -> WinControlColors.subtleHover(t.isDark)
                    else -> Color.Transparent
                },
                shape,
            )
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(iconSize), color)
        Text(label, style = textStyle, color = color, maxLines = 1)
        Icon(Icons.Regular.ChevronDown, null, Modifier.size(8.dp), color)
    }
}

/** 只有图标的无边框小按钮（卡片底行的删除）：20×20，图标 14，悬停 / 按下浅色底。 */
@Composable
private fun SubtleIconButton(icon: ImageVector, description: String, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(ControlCornerRadius)
    Box(
        modifier
            .size(CaptureMetrics.footerHeight)
            .clip(shape)
            .background(
                when {
                    pressed -> WinControlColors.subtlePressed(t.isDark)
                    hovered -> WinControlColors.subtleHover(t.isDark)
                    else -> Color.Transparent
                },
                shape,
            )
            .hoverable(source)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint)
    }
}
