package com.deadliner.windows.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.FocusRecords
import com.deadliner.windows.stores.FocusStore
import com.deadliner.windows.stores.FocusSummary
import com.deadliner.windows.stores.FocusTexts
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.LocalMenuHost
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.contextMenu
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Delete
import io.github.composefluent.icons.regular.Target
import io.github.composefluent.icons.regular.TaskListLtr
import io.github.composefluent.icons.regular.Timer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor

/** 专注记录页的几何。 */
object FocusLayout {
    /**
     * 表单的最大宽度（分组宽 = 它 − 40 = 704）。Mac 源码外面是 `readableWidth(860)`，但 `Form(.grouped)` 自己把内容限制在 744：
     * 2026-12-10 用同样的 SwiftUI 写法在 macOS 27 上实测，离屏与真窗口、内容宽 820 / 1000 / 1400 时分组都是 704，窄于 744 时才是宽度 − 40
     * （参考图 `focus-*` 1000 宽时同为 704；gaps §1 #3、D10 由此有了结论）。
     */
    val groupMaxWidth = 744.dp

    /** 汇总网格：每块最窄 160、间距 10（`GridItem(.adaptive(minimum: 160), spacing: 10)`）。 */
    val tileMinWidth = 160.dp
    val tileSpacing = 10.dp

    /** [width] 宽里放得下几列汇总块。 */
    fun tileColumns(width: Dp): Int = floor((width + tileSpacing) / (tileMinWidth + tileSpacing) + 0.001f).toInt().coerceAtLeast(1)
}

/** 习惯、本周的绿色（FocusView.swift:19、99、176）；页面氛围光也用它。 */
private val FocusGreen = Color(0xFF10B981)

/**
 * 专注记录页（Mac `FocusView`，Features/Focus/FocusView.swift:5-50）：[FocusContent]，加上调整时长（[FocusAdjustSheet]）、
 * 删除确认与「操作失败」。页面没有命令栏按钮和搜索（同 Mac）。
 */
@Composable
fun FocusPage(model: AppModel) {
    val store = model.focus
    val summary by store.summary.collectAsState()
    val sessions by store.sessions.collectAsState()
    var adjusting by remember { mutableStateOf<FocusStore.Session?>(null) }
    var pendingDelete by remember { mutableStateOf<FocusStore.Session?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // 出现时读一次（FocusView.swift:21 的 onAppear）；之后由 AppModel 的 refreshAll 更新。
    LaunchedEffect(store) { store.refresh() }
    // 每分钟重算「今天」：跨天后分组标题、日均的天数跟着变（A27）。
    rememberMinuteTick()

    PageScaffold(
        header = { PageHeader(tr("专注"), tr("在任务或习惯中开始专注；右键记录可以调整时长或删除")) },
        atmosphereTone = FocusGreen,
    ) {
        FocusContent(
            summary = summary,
            sessions = sessions,
            today = model.today(),
            zone = ZoneId.systemDefault(),
            onAdjust = { adjusting = it },
            onDelete = { pendingDelete = it },
        )
    }

    adjusting?.let { session ->
        FocusAdjustSheet(
            session,
            onSave = { minutes ->
                adjusting = null
                scope.launchCommand({ store.adjust(session.id, minutes) }) { errorMessage = it }
            },
            onCancel = { adjusting = null },
        )
    }
    pendingDelete?.let { session ->
        ConfirmDialog(
            title = tr("删除这条专注记录？"),
            message = FocusRecords.deleteMessage(session),
            buttons = listOf(
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) {
                    scope.launchCommand({ store.delete(session.id) }) { errorMessage = it }
                },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { pendingDelete = null },
        )
    }
    errorMessage?.let { message -> AlertDialog(tr("操作失败"), message, onDismissRequest = { errorMessage = null }) }
}

/** 执行一条写命令：已经确认的修改不因为切走页面而取消（那时只是不再显示出错提示）。 */
private fun CoroutineScope.launchCommand(command: suspend () -> String?, onError: (String) -> Unit) {
    launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable) { command() }?.let(onError)
    }
}

/**
 * 专注记录页主体（Mac `FocusContent`，FocusView.swift:84-202），不依赖 AppModel，`focus-*` 截图直接用：四个汇总块 + 按日期分组的记录
 * （分组用 `FocusRecords.groups`）。[onAdjust]、[onDelete] 有一个为 null 时没有右键菜单（同 Mac）。
 * 表单没有底色、分组块半透明，页面的氛围光透得出来；滚动条贴页面右边。
 */
@Composable
fun FocusContent(
    summary: FocusSummary,
    sessions: List<FocusStore.Session>,
    today: LocalDate,
    zone: ZoneId,
    modifier: Modifier = Modifier,
    onAdjust: ((FocusStore.Session) -> Unit)? = null,
    onDelete: ((FocusStore.Session) -> Unit)? = null,
) {
    GroupedForm(modifier, transparentBackground = true) {
        Column(Modifier.widthIn(max = FocusLayout.groupMaxWidth).align(Alignment.CenterHorizontally)) {
            FormGroup { SummaryGrid(summary, today) }
            if (sessions.isEmpty()) {
                FormGroup { EmptyRecords() }
            } else {
                for (group in FocusRecords.groups(sessions, today, zone)) {
                    FormGroup(header = group.title) {
                        group.sessions.forEachIndexed { index, session ->
                            if (index > 0) FormDivider()
                            SessionRow(session, zone, onAdjust, onDelete)
                        }
                    }
                }
            }
        }
    }
}

// MARK: - 汇总

/** 四个汇总块（FocusView.swift:96-102）：按宽度 1～4 列，最后一行不足时留空。 */
@Composable
private fun SummaryGrid(summary: FocusSummary, today: LocalDate) {
    val t = LocalPalette.current
    val tiles = listOf(
        Tile(tr("今天"), summary.today, t.primary, null),
        Tile(tr("本周"), summary.thisWeek, FocusGreen, FocusTexts.elapsedDays(FocusTexts.Span.WEEK, today)),
        Tile(tr("本月"), summary.thisMonth, Color(0xFFF59E0B), FocusTexts.elapsedDays(FocusTexts.Span.MONTH, today)),
        Tile(tr("累计"), summary.allTime, Color(0xFF8B5CF6), null),
    )
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = FormMetrics.rowPadding + 4.dp)) {
        val columns = FocusLayout.tileColumns(maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(FocusLayout.tileSpacing)) {
            for (row in tiles.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(FocusLayout.tileSpacing)) {
                    for (tile in row) SummaryTile(tile, Modifier.weight(1f))
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private class Tile(val title: String, val totals: FocusSummary.Totals, val tint: Color, val days: Int?)

/** 一个汇总块（FocusView.swift:125-147）：四行、高度固定 122；总时长放不下时先缩小到 80%。 */
@Composable
private fun SummaryTile(tile: Tile, modifier: Modifier) {
    val t = LocalPalette.current
    Column(
        modifier
            .background(t.groupBg, RoundedCornerShape(20.dp))
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TileLine(tile.title, 12.5f, 15.dp, tile.tint, FontWeight.SemiBold)
        ShrinkingText(
            FocusTexts.duration(tile.totals.totalSeconds),
            DeadlinerType.body.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold).withLineHeight(26.dp),
            t.onSurface,
            minSize = 22f * 0.8f,
            modifier = Modifier.height(26.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            TileLine(FocusTexts.sessionCount(tile.totals), 12f, 15.dp, t.onSurfaceVariant)
            TileLine(FocusTexts.tileAverage(tile.totals, tile.days), 12f, 15.dp, t.onSurfaceVariant)
        }
    }
}

@Composable
private fun TileLine(text: String, size: Float, lineHeight: Dp, color: Color, weight: FontWeight = FontWeight.Normal) {
    Text(
        text,
        Modifier.height(lineHeight).wrapContentHeight(unbounded = true),
        style = DeadlinerType.body.copy(fontSize = size.sp, fontWeight = weight).withLineHeight(lineHeight),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// MARK: - 记录

@Composable
private fun EmptyRecords() {
    val t = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = FormMetrics.rowPadding + 24.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolIcon(Icons.Regular.Timer, 13f, t.onSurfaceVariant)
        Text(tr("还没有专注记录"), style = DeadlinerType.body, color = t.onSurfaceVariant)
    }
}

/**
 * 一条记录（FocusView.swift:149-188）：左边图标（习惯靶子、任务清单）、标题与「超前 / 提前完成」标签，右边时长与明细（时间段 · 计时方式 · 结束方式），
 * 两边首行对齐。行高 55。标题太长时省略，右边总是完整。
 * 右键「调整时长…」「删除」；Windows 上行可以用 Tab 选中，菜单键或 Shift+F10 打开同一个菜单。
 */
@Composable
private fun SessionRow(
    session: FocusStore.Session,
    zone: ZoneId,
    onAdjust: ((FocusStore.Session) -> Unit)?,
    onDelete: ((FocusStore.Session) -> Unit)?,
) {
    val t = LocalPalette.current
    val menu = if (onAdjust == null || onDelete == null) Modifier else Modifier.recordMenu {
        listOf(
            MenuEntry.Action(tr("调整时长…"), Icons.Regular.Timer, enabled = session.canAdjust) { onAdjust(session) },
            MenuEntry.Action(tr("删除"), Icons.Regular.Delete, destructive = true) { onDelete(session) },
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(menu)
            .semantics(mergeDescendants = true) {}
            .height(SESSION_ROW_HEIGHT)
            .padding(horizontal = FormMetrics.rowPadding)
            .padding(top = 12.5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(17.dp).height(BODY_LINE_HEIGHT), contentAlignment = Alignment.Center) {
            if (session.isHabit) SymbolIcon(Icons.Regular.Target, 13f, FocusGreen) else SymbolIcon(Icons.Regular.TaskListLtr, 13f, t.primary)
        }
        Row(
            Modifier.weight(1f).padding(start = 10.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Line(session.displayTitle, DeadlinerType.body, BODY_LINE_HEIGHT, t.onSurface, Modifier.weight(1f, fill = false))
            session.timingBadge?.let { TimingBadge(it) }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Line(
                FocusTexts.duration(session.durationSeconds),
                DeadlinerType.callout.weight(FontWeight.SemiBold),
                DeadlinerType.calloutLineHeight,
                t.onSurface,
                Modifier.padding(top = 0.5.dp),
            )
            Line(FocusRecords.detail(session, zone), DeadlinerType.caption, DeadlinerType.captionLineHeight, t.onSurfaceVariant)
        }
    }
}

/** 固定行高的一行字，放不下时省略。 */
@Composable
private fun Line(text: String, style: TextStyle, lineHeight: Dp, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.height(lineHeight).wrapContentHeight(unbounded = true),
        style = style.withLineHeight(lineHeight),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 超前、提前完成的任务的标签（FocusView.swift:164-173），与卡片同色。 */
@Composable
private fun TimingBadge(timing: CompletionTiming) {
    val color = timing.status.solid(LocalPalette.current)
    Box(
        Modifier.height(BODY_LINE_HEIGHT).background(color.opacity(0.15f), CircleShape).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            timing.title,
            style = DeadlinerType.caption2.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.captionLineHeight),
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 记录的菜单：右键（[contextMenu]），以及键盘：行可以获得焦点（画焦点框），菜单键 / Shift+F10 在行的左下方打开。
 */
private fun Modifier.recordMenu(entries: () -> List<MenuEntry>): Modifier = composed {
    val host = LocalMenuHost.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val t = LocalPalette.current
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    Modifier
        .onGloballyPositioned { holder[0] = it }
        // 分组块会裁掉画在外面的焦点框，所以画在行里面；同其他焦点框只在键盘输入模式下画（规格 08 Q14）。
        .then(if (focused && keyboard) Modifier.border(2.dp, t.onSurface, RoundedCornerShape(FormMetrics.groupRadius)) else Modifier)
        .contextMenu(entries = entries)
        .onKeyEvent { event ->
            val plain = !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
            val opens = plain && (event.key == Key.Menu && !event.isShiftPressed || event.key == Key.F10 && event.isShiftPressed)
            if (!opens) return@onKeyEvent false
            val own = holder[0]?.takeIf { it.isAttached }
            val root = host?.coordinates?.takeIf { it.isAttached }
            if (event.type == KeyEventType.KeyDown && own != null && root != null) {
                host.show(entries(), root.localPositionOf(own, Offset(own.size.height / 2f, own.size.height.toFloat())))
            }
            true
        }
        .focusable(interactionSource = source)
}

private val BODY_LINE_HEIGHT = 16.dp

/** 记录行高（参考图 `focus-*`：行 55 + 分隔线 1）。 */
private val SESSION_ROW_HEIGHT = 55.dp
