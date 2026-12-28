package com.deadliner.windows.ui.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.deadlinerGlass
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkCircle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 卡片上的操作（Mac `TaskCard.Actions`，`Features/Tasks/TaskCard.swift:9-27`）；为 null 时卡片只读（截图测试）。
 * [tap] 非空时点按卡片执行它（「点按打开详情」），否则执行 [open]（编辑）。
 */
class TaskCardActions(
    val toggleComplete: () -> Unit,
    val open: () -> Unit,
    val toggleStar: () -> Unit,
    val toggleGiveUp: () -> Unit,
    val archive: () -> Unit,
    val delete: () -> Unit,
    /** 延期：数量与单位（true 为小时）。 */
    val postpone: (amount: Int, inHours: Boolean) -> Unit = { _, _ -> },
    /** 选中 / 取消选中（多选；只有任务页用）。 */
    val select: () -> Unit = {},
    /** 复制与安卓相同格式的分享链接。 */
    val share: () -> Unit = {},
    val detail: (() -> Unit)? = null,
    val tap: (() -> Unit)? = null,
    /** 添加到日历（只有有截止时间的任务显示）：导出 .ics。 */
    val addToCalendar: (() -> Unit)? = null,
    val shareAndroid: () -> Unit = {},
)

/**
 * 卡片操作（Mac `TaskListStore.cardActions`，`Features/Tasks/TaskInteractions.swift:7-28`；任务页与「今天」页共用）。
 * 写入都经 [TaskListStore.perform]（失败 → `actionError` →「操作失败」）；删除只记下 `pendingDelete`，由确认框执行。
 * 「编辑」先读最新的草稿再打开编辑器（读不到时什么也不做，同 Mac）。[select] 只有任务页的多选传。
 */
fun TaskListStore.cardActions(
    task: TaskItem,
    commands: TaskCommands,
    tapOpensDetail: Boolean,
    select: (() -> Unit)? = null,
    calendar: TaskCalendarExport = TaskCalendarExport.default,
): TaskCardActions {
    val store = this
    val detail = { store.detail = TaskListStore.DetailRequest(task.id) }
    return TaskCardActions(
        toggleComplete = { store.perform { commands.toggleComplete(task.id) } },
        open = { store.perform { commands.draft(task.id)?.let { store.editor = TaskListStore.EditorRequest(it) } } },
        toggleStar = { store.perform { commands.setStarred(task.id, !task.isStarred) } },
        toggleGiveUp = { store.perform { commands.toggleGiveUp(task.id) } },
        archive = { store.perform { commands.archive(task.id) } },
        delete = { store.pendingDelete = task },
        postpone = { amount, inHours -> store.perform { commands.postpone(task.id, amount, inHours) } },
        select = select ?: {},
        shareAndroid = { store.pendingAndroidShare = task.id },
        share = {
            store.perform {
                commands.copyShareLink(task.id)
                store.show(tr("已复制「%@」的分享链接", task.title))
            }
        },
        detail = detail,
        tap = if (tapOpensDetail) detail else null,
        addToCalendar = { store.addToCalendar(task.id, commands, calendar) },
    )
}

/**
 * 添加到日历（Mac `TaskListStore.addToCalendar`，`TaskInteractions.swift:31-43`）：读最新草稿 → 写 `.ics` → 默认程序打开，
 * 成功时底部提示「已在默认日历程序中打开「标题」」，失败（没有截止、没有关联程序、写文件出错）进「操作失败」。
 * 详情窗口的「分享 → 添加到日历」也调它。
 */
fun TaskListStore.addToCalendar(id: String, commands: TaskCommands, calendar: TaskCalendarExport = TaskCalendarExport.default) {
    val store = this
    perform {
        val draft = commands.draft(id) ?: return@perform
        val title = withContext(Dispatchers.IO) { calendar.export(draft) }
        store.show(tr("calendar.icsOpened", title))
    }
}

/**
 * 页面底部的简短提示（Mac `NoticeCapsule`，`TaskInteractions.swift:123-135`）：对勾 + 文字（callout）、左右 16、高 36、玻璃胶囊、距底 24。
 * 进出：从底边滑入并淡入（SwiftUI 默认 `withAnimation`，近似临界阻尼弹簧）；减少动态效果时直接出现。
 * [text] 为 null 时隐藏；消失过程中仍显示最后一次的文字。
 */
@Composable
fun BoxScope.NoticeCapsule(text: String?, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    var last by remember { mutableStateOf(text) }
    if (text != null) last = text
    AnimatedVisibility(
        visible = text != null,
        modifier = modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
        enter = if (reduce) fadeIn(snap()) else slideInVertically(spring(dampingRatio = 1f, stiffness = NOTICE_STIFFNESS, visibilityThreshold = IntOffset(1, 1))) { it } + fadeIn(spring(dampingRatio = 1f, stiffness = NOTICE_STIFFNESS)),
        exit = if (reduce) fadeOut(snap()) else slideOutVertically(spring(dampingRatio = 1f, stiffness = NOTICE_STIFFNESS, visibilityThreshold = IntOffset(1, 1))) { it } + fadeOut(spring(dampingRatio = 1f, stiffness = NOTICE_STIFFNESS)),
    ) {
        Row(
            Modifier
                .testTag(TaskTags.NOTICE)
                .height(36.dp)
                .deadlinerGlass(CircleShape)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SymbolIcon(Icons.Filled.CheckmarkCircle, 12f, t.onSurface)
            Text(last.orEmpty(), style = DeadlinerType.callout, color = t.onSurface, maxLines = 1)
        }
    }
}

/** SwiftUI 默认动画（`.spring(response: 0.5, dampingFraction: 1)`）的刚度：(2π / 0.5)² ≈ 158。 */
private const val NOTICE_STIFFNESS = 158f

/** 任务页里便于测试定位的标记。 */
object TaskTags {
    const val NOTICE = "tasks.notice"
    const val BATCH_BAR = "tasks.batchBar"
    const val GRID = "tasks.grid"
    const val EMPTY = "tasks.empty"
    const val MOTTO = "tasks.motto"
    const val UNDO_BAR = "overlay.undo"
    const val CELEBRATION = "overlay.celebration"
    fun card(id: String) = "tasks.card.$id"
    fun moreButton(id: String) = "tasks.card.$id.more"
}
