package com.deadliner.windows.stores

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import com.deadliner.domain.task.TaskStateMachine
import com.deadliner.service.NotificationOrchestrator
import com.deadliner.viewmodel.task.TaskListUiState
import com.deadliner.viewmodel.task.TaskListViewModel
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.TextQuery
import com.deadliner.windows.i18n.TitleCollation
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/**
 * 任务列表的订阅层（Mac `Stores/TaskListStore.swift`；Core appleMain 的 `IosTaskListStateBridge`）。
 *
 * - Core 数据：`TaskListViewModel` 跑在 [CoreDispatchers.db] 上（显式传后台 scope，默认 scope 是 EDT），
 *   [uiState] 原样暴露（侧栏角标在用），[tasks] / [isLoading] / [errorMessage] / [categories] 是界面用的 `StateFlow`，
 *   Compose 里 `collectAsState()`。
 * - 界面状态（Mac `@Observable` 的可写属性）用 Compose `mutableStateOf`，只在 EDT 上改。
 * - 可见列表与排序是纯函数 [visible] / [sorted]（业务规则 §4、§5）。
 *
 * [settings] 不为 null 时 [hideFinished] 跟随设置 `tasks.hideFinished`（Mac `TaskListView.swift:145` 的 `onChange`）。
 */
class TaskListStore(
    private val database: DeadlinerDatabase,
    private val settings: SettingsStore? = null,
    orchestrator: NotificationOrchestrator? = null,
    dispatcher: CoroutineDispatcher = CoreDispatchers.db,
    uiDispatcher: CoroutineDispatcher = Dispatchers.Main,
) : AutoCloseable {
    /** 排序方式（启动时为截止时间，不持久化）。 */
    enum class SortOrder(val rawValue: String, private val labelKey: String) {
        DUE_DATE("dueDate", "截止时间"),
        CREATED_AT("createdAt", "创建时间"),
        TITLE("title", "标题");

        val label: String get() = tr(labelKey)
    }

    /** 正在查看详情的任务。 */
    data class DetailRequest(val id: String)

    /**
     * 正在打开的编辑器（新建或编辑）；每次请求一个新的 [id]，同一草稿再次打开也能触发。
     * [onSaved]：保存成功后、关闭编辑器前由编辑器调用（参数是保存后的任务 uid）。灵感「整理成任务」用它把灵感标记为已整理
     * （Mac `TaskEditorSheet(onSaved:)`，`Features/Capture/CaptureView.swift:109-110`；`TaskEditorSheet.swift:178-185` 先存、再回调、再关）。
     */
    data class EditorRequest(
        val draft: TaskDraft,
        val id: UUID = UUID.randomUUID(),
        val onSaved: (suspend (uid: String) -> Unit)? = null,
    )

    private val worker = CoroutineScope(dispatcher + SupervisorJob())
    private val ui = CoroutineScope(uiDispatcher + SupervisorJob())
    private val viewModel = TaskListViewModel(database.tasks, worker, orchestrator)

    /** Core 的原始状态（侧栏角标 `SidebarLogic.dueTaskCount` 用；含归档与已删除前的过滤）。 */
    val uiState: StateFlow<TaskListUiState> = viewModel.uiState

    /** 主列表的任务：未删除且 `isVisibleInMainList`（ACTIVE / COMPLETED / ABANDONED），Core 的顺序（TaskListStore.swift:118-125）。 */
    val tasks: StateFlow<List<TaskItem>> =
        uiState.map { mainList(it.tasks) }.stateIn(worker, SharingStarted.Eagerly, mainList(uiState.value.tasks))

    /** 每次刷新都会短暂为 true，`tasks` 保留旧值（同 Mac）。 */
    val isLoading: StateFlow<Boolean> = uiState.map { it.isLoading }.stateIn(worker, SharingStarted.Eagerly, uiState.value.isLoading)

    /** Core 读取失败的描述；界面显示「读取任务失败：%@」。 */
    val errorMessage: StateFlow<String?> = uiState.map { it.error }.stateIn(worker, SharingStarted.Eagerly, uiState.value.error)

    private val _categories = MutableStateFlow<Map<String, CategoryItem>>(emptyMap())

    /** 未删除的分类（按 id；同 id 取第一个）。 */
    val categories: StateFlow<Map<String, CategoryItem>> = _categories.asStateFlow()

    var searchText by mutableStateOf("")
    var sortOrder by mutableStateOf(SortOrder.DUE_DATE)

    /** 分类筛选：null 为全部，[UNCATEGORIZED] 为未分类，其余为分类 id。 */
    var categoryFilter by mutableStateOf<String?>(null)

    /** 完成时机筛选；null 为不筛选。 */
    var timingFilter by mutableStateOf<CompletionTiming?>(null)

    /** 只看标星的任务。 */
    var starredOnly by mutableStateOf(false)

    /** 设置中的「任务页不显示已完成和已放弃的任务」。 */
    var hideFinished by mutableStateOf(
        settings?.boolean(TaskDisplaySettings.HIDE_FINISHED_KEY, TaskDisplaySettings.HIDE_FINISHED_DEFAULT)
            ?: TaskDisplaySettings.HIDE_FINISHED_DEFAULT,
    )

    /** 卡片进度动画的轮次。 */
    var sweep by mutableStateOf(CardSweep())

    var editor by mutableStateOf<EditorRequest?>(null)
    var detail by mutableStateOf<DetailRequest?>(null)

    /** 卡片操作的界面状态（任务页与「今天」页共用）：等待确认删除的任务、「操作失败」的内容、底部的简短提示。 */
    var pendingDelete by mutableStateOf<TaskItem?>(null)

    /** Android v6 仅分享三个字段。在用户确认之前不写剪贴板。 */
    var pendingAndroidShare by mutableStateOf<String?>(null)
    var actionError by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)

    /** 是否有任何筛选条件（分类、完成时机、星标）；不含搜索、不含隐藏已结束。 */
    val isFiltered: Boolean get() = categoryFilter != null || timingFilter != null || starredOnly

    init {
        val s = settings
        if (s != null) {
            ui.launch {
                s.revision.collect {
                    hideFinished = s.boolean(TaskDisplaySettings.HIDE_FINISHED_KEY, TaskDisplaySettings.HIDE_FINISHED_DEFAULT)
                }
            }
        }
    }

    /** 开始接收状态并做第一次读取。 */
    fun start() = refresh()

    /** 在别处写入（命令、同步合并）之后重新读取：同一条串行线程上先读分类、再读任务，顺序同 Mac（TaskListStore.swift:85-88）。 */
    fun refresh() {
        worker.launch {
            try {
                _categories.value = CategoryItem.dictionary(database.categories.list())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][tasks] category read failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        viewModel.initialize()
    }

    /** 用当前的搜索、筛选和排序算出可见任务（[all] 默认为 [tasks] 的当前值）。 */
    fun visibleTasks(all: List<TaskItem> = tasks.value, zone: ZoneId = ZoneId.systemDefault()): List<TaskItem> =
        visible(all, categories.value, searchText, categoryFilter, starredOnly, timingFilter, hideFinished, sortOrder, zone)

    /**
     * 执行一个卡片操作；失败时把描述放进 [actionError]（界面弹「操作失败」；Mac `TaskInteractions.swift:54-56`）。
     * Mac 里 Core 未声明的异常会直接崩溃，这里统一接住。
     */
    fun perform(body: suspend () -> Unit) {
        ui.launch {
            try {
                body()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionError = e.message ?: e.toString()
            }
        }
    }

    /** 底部的简短提示，2.5 秒后消失（同一条才清除；TaskInteractions.swift:46-51）。 */
    fun show(notice: String) {
        this.notice = notice
        ui.launch {
            delay(NOTICE_MILLIS)
            if (this@TaskListStore.notice == notice) this@TaskListStore.notice = null
        }
    }

    override fun close() {
        ui.cancel()
        worker.cancel()
    }

    companion object {
        const val UNCATEGORIZED = "__uncategorized"
        const val NOTICE_MILLIS = 2500L

        private fun mainList(tasks: List<Task>): List<TaskItem> {
            val zone = ZoneId.systemDefault()
            return tasks.filter { !it.isDeleted && TaskStateMachine.isVisibleInMainList(it.state) }.map { TaskItem.from(it, zone) }
        }

        /**
         * 可见列表（业务规则 §4，TaskListStore.swift:96-116）：
         * 1. 搜索词去首尾空白（含换行），非空时保留标题或备注包含它的（不区分大小写）；
         * 2. 分类筛选：[UNCATEGORIZED] 保留没有分类或分类已不在 [categories] 里的；其余按 id 相等；
         * 3. 只看星标；
         * 4. 有完成时机筛选时按它过滤（此时不隐藏已结束），否则 [hideFinished] 时去掉已完成和已放弃；
         * 5. 排序（[sorted]）。
         */
        fun visible(
            all: List<TaskItem>,
            categories: Map<String, CategoryItem>,
            searchText: String,
            categoryFilter: String?,
            starredOnly: Boolean,
            timingFilter: CompletionTiming?,
            hideFinished: Boolean,
            order: SortOrder,
            zone: ZoneId = ZoneId.systemDefault(),
            titleOrder: Comparator<String> = titleCollator(),
        ): List<TaskItem> {
            val query = TextQuery(searchText.trimSwift())
            var filtered = all.filter { query.matches(it.title) || query.matches(it.note) }
            if (categoryFilter != null) {
                filtered = filtered.filter {
                    if (categoryFilter == UNCATEGORIZED) it.categoryId?.let(categories::get) == null else it.categoryId == categoryFilter
                }
            }
            if (starredOnly) filtered = filtered.filter { it.isStarred }
            if (timingFilter != null) {
                filtered = filtered.filter { CompletionTiming.of(it, zone) == timingFilter }
            } else if (hideFinished) {
                // 按完成时机筛选时仍显示已完成的任务，否则筛选结果总是空的。
                filtered = filtered.filter { !it.isCompleted && !it.isAbandoned }
            }
            return sorted(filtered, order, titleOrder)
        }

        /**
         * 排序（业务规则 §5，TaskListStore.swift:133-150）：进行中在前，标星在前，再按所选字段
         * （截止升序、没有截止的视为最早；创建时间降序、没有的排最后；标题本地化不区分大小写），最后按创建时间升序。稳定排序。
         */
        fun sorted(items: List<TaskItem>, order: SortOrder, titleOrder: Comparator<String> = titleCollator()): List<TaskItem> {
            val byField: Comparator<TaskItem> = when (order) {
                SortOrder.DUE_DATE -> compareBy { it.dueAt ?: Instant.MIN }
                SortOrder.CREATED_AT -> compareByDescending { it.createdAt ?: Instant.MIN }
                SortOrder.TITLE -> Comparator { a, b -> titleOrder.compare(a.title, b.title) }
            }
            val comparator = compareBy<TaskItem> { it.state != TaskState.ACTIVE }
                .thenBy { !it.isStarred }
                .then(byField)
                .thenBy { it.createdAt ?: Instant.MIN }
            return items.sortedWith(comparator)
        }

        /**
         * Swift `localizedCaseInsensitiveCompare`：按系统显示语言（`Locale.getDefault()`）的规则，不区分大小写、区分重音。
         * 中文按 Mac 实测的拼音顺序、汉字在拉丁字母前；做法和与 Mac 仍有的差异见 [TitleCollation]。
         */
        fun titleCollator(locale: Locale = Locale.getDefault()): Comparator<String> = TitleCollation.comparator(locale)
    }
}
