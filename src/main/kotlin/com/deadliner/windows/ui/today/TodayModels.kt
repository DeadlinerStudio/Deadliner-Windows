package com.deadliner.windows.ui.today

import androidx.compose.runtime.Immutable
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.TodayLifiSource
import com.deadliner.windows.today.TodayPlan
import com.deadliner.windows.ui.tasks.TaskCardActions
import java.time.Instant
import java.time.ZoneId

// 「今天」页界面层的类型（gaps §5.1）。纯逻辑与数据（TodayStyle、TodayPlan、TodayLifiBrief、TodayDates…）在 `today` 包，
// 这里只放界面要的回调集合。共享文件：切片只用、不改。

/**
 * `TodayContent` 的全部回调（Mac `TodayContent` 的参数，TodayView.swift:244-275，逐一对应；为 null 时对应的入口不显示或只读）。
 * 页面（`TodayPage`）用 AppModel 组装，截图测试传默认值（全部 null，只读）。
 *
 * 不移植：`onAllowCalendar`、`onOpenTask`——只有日程 / 时间轴用，A8=b 后 Windows 不显示这一块（gaps §1.1）。
 * 数据参数（`collapsed`、`lifiBrief`、`lifiActions` 等）直接是 `TodayContent` 的参数，不在这里。
 */
@Immutable
class TodayCallbacks(
    /** 任务卡片的操作（Mac `taskActions`）；页面里是 `taskList.cardActions(task, commands, tapOpensDetail)`，不传 `select`（A55=a）。 */
    val taskActions: ((TaskItem) -> TaskCardActions)? = null,
    /** 习惯卡片的主操作：打卡 / 加量（Mac `onHabitPrimary` = `habits.applyPrimaryAction`）。 */
    val onHabitPrimary: ((HabitItem) -> Unit)? = null,
    /** 点按习惯卡片 / 右键「编辑」（Mac `onHabitOpen` = `habits.open`）；为 null 时没有右键菜单。 */
    val onHabitOpen: ((HabitItem) -> Unit)? = null,
    /** 右键「归档」（Mac `onHabitArchive` = `habits.archive`）。 */
    val onHabitArchive: ((HabitItem) -> Unit)? = null,
    /** 右键「删除」：只记下待删除，由确认框执行（Mac `onHabitDelete` = `habits.pendingDelete = $0`）。 */
    val onHabitDelete: ((HabitItem) -> Unit)? = null,
    /** 没有进行中的任务时「新建任务」按钮（Mac `onNewTask`）；为 null 时不显示按钮。 */
    val onNewTask: (() -> Unit)? = null,
    /**
     * 折叠 / 展开任务分组（Mac `collapsed` 的 Binding 的 set）：传入新的折叠集合，页面写进 `today.collapsedGroups`
     * （`TodaySettings.setCollapsedGroups`）。为 null 时点标题不响应。
     */
    val onCollapsedChange: ((Set<TodayPlan.Group>) -> Unit)? = null,
    /** 灵感卡片的「添加」（Mac `onAddIdea` = `capture.create`；「今天」页接 `AppModel.addIdea`），返回是否写入，返回 false 或抛出时卡片保留文字；为 null 时完整样式也不显示灵感卡片（Mac `extraKinds`）。 */
    val onAddIdea: (suspend (String) -> Boolean)? = null,
    /** 灵感卡片的「全部灵感」与点按灵感（Mac `onOpenIdeas`：切到灵感页）。 */
    val onOpenIdeas: (() -> Unit)? = null,
)

/**
 * Lifi 今日建议卡片的操作（Mac `TodayLifiCard.Actions`，TodayExtras.swift:597-607）。为 null 时不显示卡片
 * （Mac：当前构建没有 Lifi）。06 号模块接入前由 [from] 用 `AppModel.lifi`（`NotConfiguredLifiSource`）组装（gaps §1.4）。
 */
@Immutable
class TodayLifiActions(
    /** 可以开始「安排今天」（没有正在进行的对话；Mac `lifi.canSend`）。 */
    val canStart: Boolean,
    /** 「安排今天」/「重新安排」：发出 `TodayPlan.lifiPrompt(now)`。 */
    val plan: () -> Unit,
    /** 运行中的「停止」。 */
    val stop: () -> Unit,
    /** 回答工具调用的确认（允许一次 / 本次对话 / 始终 / 拒绝）。 */
    val resolve: (id: String, answer: LifiApproval) -> Unit,
    /** 「在 Lifi 中继续」（打开 Lifi 对话窗口）；为 null 时不显示。 */
    val openLifi: (() -> Unit)?,
) {
    companion object {
        /**
         * 用 [TodayLifiSource] 组装（Mac `TodayView.lifiActions`，TodayView.swift:226-235）：[canStart] 由调用方从
         * `source.canSend` 收集后传入；「安排今天」在点按时取 [now] 生成请求文字（A8=b：不带日程）。
         * [source] 不可用（`isAvailable` 为 false）时返回 null，卡片不显示。
         */
        fun from(
            source: TodayLifiSource,
            canStart: Boolean,
            openLifi: (() -> Unit)?,
            now: () -> Instant = Instant::now,
            zone: () -> ZoneId = ZoneId::systemDefault,
        ): TodayLifiActions? {
            if (!source.isAvailable) return null
            return TodayLifiActions(
                canStart = canStart,
                plan = { source.sendBrief(TodayPlan.lifiPrompt(now(), zone = zone())) },
                stop = source::cancel,
                resolve = source::resolve,
                openLifi = openLifi,
            )
        }
    }
}
