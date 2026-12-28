package com.deadliner.windows.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.TodayRelativeTime
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.cardHoverLift
import com.deadliner.windows.ui.components.miuixCardBackground
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.ArrowCircleUp
import io.github.composefluent.icons.regular.Lightbulb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/**
 * 完整样式的灵感卡片（Mac `TodayIdeasCard` / `TodayIdeaRow`，Features/Today/TodayExtras.swift:455-566）。
 *
 * - 头部行（首行基线对齐）：小标题「灵感」+ 数量（没有灵感时不显示数量），右侧有 [onOpen] 时「全部灵感」（无边框、caption）。
 * - 下面间距 10（`MiuixCard.gap`）依次是：输入行、最近 [SHOWN] 条灵感、多于 [SHOWN] 条时「还有 N 条」（caption、次要文字色、左留 4）。
 * - 颜色用系统黄（灯泡色），故意不用灵感页的第三色（「今天」页上它是「今天到期」的颜色）。
 *
 * 输入框的文字是卡片自己的状态：卡片在两栏之间挪动时不会重建（`TodayColumns` 只换位置），文字保留。
 * 回车（A16=a：单行 Enter 提交）或点「保存灵感」时去掉首尾空白，非空才 [onAdd]，写入成功（返回 true）后清空
 * （TodayExtras.swift:528-533；Mac 的写入是同步的、不会失败，这里写入失败时只记日志，文字留在输入框里，同灵感页）。
 * [onAdd] 在点按的当下就开始执行（`UNDISPATCHED`）：回车后立刻离开页面，卡片的协程被取消，交给模型的写入已经排上。
 * 点哪一条灵感都只是 [onOpen]（切到灵感页），不定位到那一条。
 */
@Composable
fun TodayIdeasCard(
    ideas: List<CaptureStore.Idea>,
    now: Instant,
    onAdd: suspend (String) -> Boolean,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    zone: ZoneId = LocalClock.current.zone,
) {
    val t = LocalPalette.current
    Column(modifier.testTag(TodayExtrasTags.IDEAS), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 头部行固定 16 高（Mac 实测；小标题自己也是 16 高）：小标题与「全部灵感」按基线排也不能把行撑高。
        Row(Modifier.fillMaxWidth().height(DeadlinerType.headlineLineHeight)) {
            TodaySectionTitle(
                tr("灵感"),
                Modifier.alignByBaseline(),
                count = if (ideas.isEmpty()) null else ideas.size,
            )
            Spacer(Modifier.weight(1f))
            if (onOpen != null) {
                TodayLinkButton(tr("全部灵感"), onOpen, Modifier.alignByBaseline().testTag(TodayExtrasTags.IDEAS_ALL))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IdeaComposer(onAdd)
            for (idea in ideas.take(SHOWN)) {
                key(idea.id) { IdeaRow(idea, now, zone, onOpen) }
            }
            if (ideas.size > SHOWN) {
                TodayLinkButton(
                    tr("还有 %lld 条", ideas.size - SHOWN),
                    { onOpen?.invoke() },
                    Modifier.padding(start = 4.dp).testTag(TodayExtrasTags.IDEAS_MORE),
                    color = t.onSurfaceVariant,
                )
            }
        }
    }
}

/** 卡片上显示的灵感条数（Mac `TodayIdeasCard.shown`）。 */
private const val SHOWN = 3

/**
 * 输入行（TodayExtras.swift:498-519）：灯泡（15 SemiBold、黄）、无边框单行输入（14 号，占位「记下一个想法，按回车保存」），
 * 有内容时右侧「保存灵感」图标按钮（arrow.up.circle.fill 20、黄）；左右 16、高 48、底 = 卡片底叠黄 8%。
 */
@Composable
private fun IdeaComposer(onAdd: suspend (String) -> Boolean) {
    val t = LocalPalette.current
    val yellow = t.system.yellow
    var text by remember { mutableStateOf("") }
    val trimmed = text.trimSwift()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val add = {
        val submitted = text
        val idea = submitted.trimSwift()
        if (!saving && idea.isNotEmpty()) {
            saving = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (onAdd(idea) && text == submitted) text = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    System.err.println("[WARN][capture] create failed: ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    saving = false
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().height(48.dp).miuixCardBackground(yellow, 0.08f).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 占 SF Symbols `lightbulb` 15 号的框宽（14.5），Fluent 图标居中画在里面：输入文字与 Mac 同一处起
        // （2026-12-09 量 `today-full-1300-light`：Mac 占位文字从 x 977 起；按 Fluent 方框 18.75 排时晚 4.5）。
        Box(Modifier.width(BULB_FRAME_WIDTH), contentAlignment = Alignment.Center) {
            SymbolIcon(Icons.Regular.Lightbulb, 15f, yellow, Modifier.wrapContentSize(unbounded = true))
        }
        DeadlinerTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f).testTag(TodayExtrasTags.IDEAS_FIELD),
            placeholder = tr("记下一个想法，按回车保存"),
            look = TextFieldLook.PLAIN,
            textStyle = DeadlinerType.body.copy(fontSize = 14.sp),
            onSubmit = add,
        )
        if (trimmed.isNotEmpty()) {
            val label = tr("保存灵感")
            HelpTooltip(label) {
                SymbolIcon(
                    Icons.Filled.ArrowCircleUp,
                    20f,
                    yellow,
                    Modifier
                        .testTag(TodayExtrasTags.IDEAS_SAVE)
                        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = add)
                        .semantics { contentDescription = label },
                )
            }
        }
    }
}

/**
 * 一条灵感（`TodayIdeaRow`，TodayExtras.swift:536-566）：正文（15 SemiBold、正文色、最多两行）与记下的时间（12、次要文字色，
 * `TodayRelativeTime`：向下取整、晚于现在的算「现在」）；左右 16、上下 12、间距 4，底 = 卡片底叠黄 18%，悬停上浮。
 * 整块可点（[onOpen]），悬停提示「打开灵感」。
 *
 * 行高固定，含中文时不因回退字体变高：正文 18、时间 15.32——`today-full-1300-light` 中英文实测卡片高 62（每行间隔 72）、
 * 正文字形顶在卡片顶下 14.5、时间字形顶在 37（中文），比按 SF 自然行高（15 号 18、12 号 14.3）算的 60.3 高。
 */
@Composable
private fun IdeaRow(idea: CaptureStore.Idea, now: Instant, zone: ZoneId, onOpen: (() -> Unit)?) {
    val t = LocalPalette.current
    HelpTooltip(tr("打开灵感")) {
        Column(
            Modifier
                .testTag(TodayExtrasTags.IDEA_ROW + idea.id)
                .fillMaxWidth()
                .cardHoverLift()
                .miuixCardBackground(t.system.yellow, 0.18f)
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { onOpen?.invoke() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                idea.text,
                style = DeadlinerType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold).withLineHeight(18.dp),
                color = t.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val created = idea.createdAt
            if (created != null) {
                Text(
                    TodayRelativeTime.format(created, now, zone),
                    style = DeadlinerType.body.copy(fontSize = 12.sp).withLineHeight(15.32.dp),
                    color = t.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 输入行灯泡的框宽（Mac `Image(systemName: "lightbulb").font(.system(size: 15))` 的宽度）。 */
private val BULB_FRAME_WIDTH = 14.5.dp
