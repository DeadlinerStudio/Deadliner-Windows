package com.deadliner.windows.ui.habits

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.Page
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.ui.components.AlertDialog
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 习惯的删除确认与出错提示（Mac `HabitSheets`，Features/Habits/HabitsView.swift:174-201；习惯页与「今天」页共用）。
 * 主窗口整窗层（`MainLayout`，与 `TaskSheetsHost` 并列）已挂载，不随「显示大小」缩放。
 *
 * - `habitList.pendingDelete` 不为 null → 确认框：标题「确定要删除习惯「名称」吗？」、说明「打卡记录会一并删除。…」，
 *   按钮「删除」（红色）与「取消」（Esc）。确认后 `AppModel.deleteHabit`（在模型的协程里执行，切页面不会打断）。
 * - `habitList.actionError` 不为 null →「操作失败」提示框（「好」，Enter / Esc 关闭），关闭时清空。来源：归档失败
 *   （「习惯不存在，可能已在其他设备上删除」）、删除失败，以及归档 / 删除一个本机还不知道的专注计时中的习惯
 *   （例如 CLI 刚开始的习惯专注：Core 拒绝，提示「请先结束正在进行的专注」，同时核对计时、让计时条出现；
 *   Mac 在这里会崩溃，gaps G8 / C8）。
 *   本机知道的计时由 `HabitCommands.onTimerConflict` 交给根部的计时冲突确认，不走这里。
 * - Mac 把这些分别挂在今天页、习惯页上（TodayView.swift:201、HabitsView.swift），这里只在这两页显示。离开页面时
 *   （包括今天页与习惯页之间互切）SwiftUI 收起弹窗，并通过 `isPresented` 的 Binding 把 `pendingDelete` / `actionError`
 *   写回 nil，回来不再出现；离开之后才到的出错提示留着，回到这两页时显示（2026-12-10 在 macOS 27 上用同样的
 *   `.confirmationDialog` / `.alert` 小程序实测）。这里在离开时清掉，效果相同。
 * - 编辑器（`habitList.editor`，HabitsView.swift:180-186；`AppModel.openHabitEditor` 与点习惯卡片都设它）在任何页面都显示：灵感页的
 *   「整理成习惯」也从这里打开（Mac 由 `CaptureView` 自己弹同一个编辑器），窗口内模态挡住了切页，不需要切页时关闭的规则。
 */
@Composable
fun HabitSheetsHost(model: AppModel) {
    val store = model.habitList
    val page = model.page
    val onHabitPage = page.hostsHabitSheets

    DisposableEffect(page) {
        onDispose {
            if (onHabitPage) {
                store.pendingDelete = null
                store.actionError = null
            }
        }
    }

    store.editor?.let { request ->
        key(request.id) {
            HabitEditorSheet(
                model = model,
                draft = request.draft,
                onClose = { if (store.editor?.id == request.id) store.editor = null },
                onSaved = request.onSaved,
            )
        }
    }
    if (!onHabitPage) return

    store.pendingDelete?.let { habit ->
        ConfirmDialog(
            title = tr("确定要删除习惯「%@」吗？", habit.name),
            message = tr("打卡记录会一并删除。启用同步后，删除也会同步到手机。"),
            buttons = listOf(
                DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE) { model.deleteHabit(habit) },
                DialogButton(tr("取消"), DialogButtonRole.CANCEL),
            ),
            onDismissRequest = { if (store.pendingDelete == habit) store.pendingDelete = null },
        )
    }

    store.actionError?.let { message ->
        AlertDialog(tr("操作失败"), message, onDismissRequest = { store.actionError = null })
    }
}

/** 挂着习惯弹窗的页面：今天页与习惯页（Mac `TodayView.swift:201`、`HabitsView.swift` 的 `.habitSheets`）。 */
private val Page.hostsHabitSheets: Boolean get() = this == Page.TODAY || this == Page.HABITS

/**
 * 习惯卡片的四个操作（Mac 今天页 TodayView.swift:135-138、习惯页 HabitsView.swift 的同名回调），按 `AppModel` 组装，
 * 「今天」页（`TodayCallbacks` 的 `onHabitPrimary` / `onHabitOpen` / `onHabitArchive` / `onHabitDelete`）与习惯页（04）共用。
 */
@Immutable
class HabitRowActions(
    /** 打卡 / 加量：`habitList.applyPrimaryAction`（不能打卡的直接忽略）。 */
    val primary: (HabitItem) -> Unit,
    /** 点按卡片 / 右键「编辑」：读草稿后打开编辑器（`habitList.open`；习惯已删除时不打开，读取出错进「操作失败」）。 */
    val open: (HabitItem) -> Unit,
    /** 右键「归档」：`AppModel.archiveHabit`（切页面不会打断），失败进「操作失败」。 */
    val archive: (HabitItem) -> Unit,
    /** 右键「删除」：只记下待删除（`habitList.pendingDelete`），由 [HabitSheetsHost] 的确认框执行。 */
    val delete: (HabitItem) -> Unit,
) {
    companion object {
        /**
         * 用 [scope]（通常是调用页面的 `rememberCoroutineScope()`）读草稿：只读不写，读到之前离开页面就不再打开编辑器
         * （Mac 同步打开，离开页面时编辑器随页面收起，结果相同）。写入的归档不用它，见 [AppModel.archiveHabit]。
         */
        fun of(model: AppModel, scope: CoroutineScope): HabitRowActions {
            val store = model.habitList
            val commands = model.habitCommands
            return HabitRowActions(
                primary = store::applyPrimaryAction,
                open = { habit -> scope.launch { store.open(habit, commands) } },
                archive = { habit -> model.archiveHabit(habit) },
                delete = { habit -> store.pendingDelete = habit },
            )
        }
    }
}

/** 在组合里记住 [HabitRowActions]（协程跟随调用方的组合）。 */
@Composable
fun rememberHabitRowActions(model: AppModel): HabitRowActions {
    val scope = rememberCoroutineScope()
    return remember(model, scope) { HabitRowActions.of(model, scope) }
}
