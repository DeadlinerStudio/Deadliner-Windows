package com.deadliner.windows.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.FocusAlarmPort
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.TitleCollation
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.FocusAlarmScheduler
import com.deadliner.windows.platform.NoopToastPort
import com.deadliner.windows.platform.ToastPort
import com.deadliner.windows.share.ShareClipboard
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.stores.ArchiveStore
import com.deadliner.windows.stores.AutoArchive
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.FocusStore
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListState
import com.deadliner.windows.stores.HabitListStore
// region 05
import com.deadliner.windows.ai.AiPorts
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.platform.FileDialogs
import com.deadliner.windows.platform.TimeZoneWatch
import com.deadliner.windows.stores.MonthlyInsightStore
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.stores.OverviewStorage
import com.deadliner.windows.stores.OverviewStore
import java.time.ZoneId
// endregion 05
// region 07
import com.deadliner.windows.notifications.NoopNotificationPort
import com.deadliner.windows.notifications.NotificationPort
import com.deadliner.windows.platform.ColorDialogs
import com.deadliner.windows.sync.LocalBackup
import com.deadliner.windows.sync.SyncController
import com.deadliner.windows.sync.SyncPorts
import java.nio.file.Path
// endregion 07
import com.deadliner.windows.stores.ProfileStore
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.stores.TimerConflict
import com.deadliner.windows.lifi.LifiSessionFactory
import com.deadliner.windows.stores.LifiAssistantStore
import com.deadliner.windows.sync.SyncSettings
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.SystemMotion
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.share.ShareClipboardWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * 应用级状态（Mac `AppModel`）：Core 容器、各页面的订阅层、当前页面和全局弹层的开关。
 * 任何写入完成后调用 [refreshAll]，让所有页面重新读取 Core。
 *
 * 线程：Core 读写都排在 [CoreDispatchers.db] 上；[uiScope] 在 EDT（`Dispatchers.Main`），Compose 状态只在这里改。
 * 已接入：任务列表、任务命令、灵感、归档（任务匹配数）、个人资料、撤销完成、完成动画计数、自动归档、分享链接导入的解析、
 * 回到前台时的自动归档与刷新（[onActivated]）。
 * 习惯、专注、概览、同步（[sync]）、系统通知（[notifications]，01 接入前是空实现）也在这里；Lifi 随 06 号规格接入。
 */
class AppModel(
    val settings: SettingsStore,
    val container: DesktopCoreContainer,
    /**
     * 05：凭据（gaps §1.9；05、06、07 共用）。没有默认值：`Main.kt` 传 [CredentialStore.platformDefault]（Windows 上是凭据管理器，
     * Mac 开发时是内存替身），测试一律传 `InMemoryCredentialStore()`，在 Windows 上跑测试也不碰真实的凭据管理器。
     */
    val credentials: CredentialStore,
    /** 回到前台时自动识别剪贴板里的分享链接（测试换成用替身序号和文字的实例）。 */
    private val shareClipboardWatch: ShareClipboardWatch = ShareClipboardWatch(),
    /** 03：本地「今天」（习惯跟日、跨天检查、托盘 / 每日概览、侧栏角标）；截图与集成测试注入固定日期。 */
    private val currentDate: () -> LocalDate = LocalDate::now,
    // region 04：Toast 端口（01 / 09 号模块实现；接入前不可用，专注提醒退回进程内提醒）与倒计时提醒。
    // [focusAlarm] 为 null 时用默认的 [FocusAlarmScheduler]（含 [toasts]）；传了就直接用它，[toasts] 不再使用。
    // Mac 测试传 NONE（AppModel.swift:97）；Windows 测试经 `TestAppModels.create`（src/test/.../TestAppModels.kt）传 NONE，只有 AppModelFocusTest 故意用默认。
    toasts: ToastPort = NoopToastPort,
    focusAlarm: FocusAlarmPort? = null,
    // endregion 04
    // region 05：概览的「现在」（截图固定到 exportClock 等具体时刻；null = 由 currentDate 推出，见 OverviewClock）
    overviewNow: (() -> Instant)? = null,
    // 05：文件对话框（null = 系统的，见 [FileDialogs.platformDefault]；测试经 `TestAppModels.create` 传替身，不弹真的对话框）
    fileDialogs: FileDialogs? = null,
    // 05：AI 服务的网络口子，默认不连网络（只有 `Main.kt` 传 [AiPorts.production]，同 [syncPorts]）；「测试连接」用 `model.aiPorts.probe`
    val aiPorts: AiPorts = AiPorts.refusing(),
    // endregion 05
    // region 07：同步接触外界的口子，默认一联网就抛异常（gaps C4；只有 `Main.kt` 传 [SyncPorts.production]）；
    // 系统通知（01 实现，接入前什么也不做）；选色对话框（null = 系统的，同 [fileDialogs]）
    syncPorts: SyncPorts = SyncPorts.refusing(),
    notifications: NotificationPort? = NoopNotificationPort,
    colorDialogs: ColorDialogs? = null,
    lifiSessions: LifiSessionFactory = LifiSessionFactory.Refusing,
    copyShareToClipboard: (String) -> Unit = ShareClipboard::copy,
    // endregion 07
) : AutoCloseable {
    // 窗口的组合、通知和退出钩子共用一个模型。关闭后，排队中的宿主回调也不能重新启动服务。
    private enum class Lifecycle { NEW, RUNNING, CLOSED }
    @Volatile private var lifecycle = Lifecycle.NEW
    private val closed get() = lifecycle == Lifecycle.CLOSED

    val settingsCategories = SettingsCategory.available.filter { it != SettingsCategory.NOTIFICATIONS || notifications != null }
    val notifications: NotificationPort = notifications ?: NoopNotificationPort

    private val worker = CoroutineScope(CoreDispatchers.db + SupervisorJob())

    /** 界面协程（EDT）：撤销条计时、跨天检查、自动归档等。 */
    private val uiScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    val taskList = TaskListStore(container.database, settings)
    val profile = ProfileStore(container.database, avatarDirectory = container.databasePath.parent.resolve("avatars")) // 07：头像目录

    /** 灵感（今天页与灵感页共用）。Mac 建它时不传 didChange（AppModel.swift:91）。 */
    val capture = CaptureStore(container)

    /** 归档页，以及任务页搜索时的归档匹配数；恢复、删除习惯后 [refreshAll]（AppModel.swift:88）。 */
    // region 08：didChange
    val archive = ArchiveStore(container) { refreshAll() }
    // endregion 08

    /** 任务的写入命令；写入后 [refreshAll]（AppModel.swift:94）。 */
    val taskCommands = TaskCommands(container.database, copyToClipboard = copyShareToClipboard, writeScope = container) { refreshAll() }

    /** 习惯的写入命令（02 只用新建：快速添加的习惯；其余随 04 号规格）。写入后 [refreshAll]（AppModel.swift:95）。 */
    val habitCommands = HabitCommands(container.database, writeScope = container) { refreshAll() }

    // region 08：分类

    /** 分类的写入命令；写入后 [refreshAll]（AppModel.swift:96）。 */
    val categoryCommands = CategoryCommands(container.database) { refreshAll() }

    // endregion 08

    // region 04：倒计时结束提醒（Mac AppModel.swift:97-98 传 `FocusAlarmScheduler()`，测试传 NONE；这里没有「是否在测试」的判断，由调用方传）

    /** 默认的倒计时提醒：计划 Toast，不可用时进程内提醒（到点打开计时窗，[pendingFocusAlarm] 让界面闪烁任务栏、响一声）。 */
    private val focusAlarmScheduler: FocusAlarmScheduler? = if (focusAlarm != null) null else FocusAlarmScheduler(
        settings,
        toasts,
        onInAppAlarm = { sessionUid -> uiScope.launch { ringFocusAlarm(sessionUid) } },
    )
    private val focusAlarmPort: FocusAlarmPort = focusAlarm ?: requireNotNull(focusAlarmScheduler)

    // endregion 04

    // region 03：习惯、专注统计、专注计时、Lifi（Mac AppModel.swift:87-101）

    /** 习惯列表（习惯页、今天页、侧栏角标）；打卡后刷新习惯页以外的页面（Mac AppModel.swift:87）。 */
    val habitList = HabitListStore(container.database, today = currentDate) { refreshAll(except = Page.HABITS) }

    /** 专注统计（今天页「今天专注」、每日概览、托盘）与专注记录列表（专注页）。 */
    val focus = FocusStore(container.database)

    /** 专注计时；一次专注新结束时刷新全部（Mac AppModel.swift:97-98）。倒计时提醒是 region 04 的 [focusAlarmPort]。 */
    // region 04：传入倒计时提醒
    val focusTimer = FocusTimerStore(container.database, alarm = focusAlarmPort) { refreshAll() }
    // endregion 04

    /** 对话、今天页的建议和快速添加共用同一个 Lifi 会话管理器。 */
    val lifi = LifiAssistantStore(
        settings, credentials, container, taskCommands, habitCommands, lifiSessions, uiScope,
        didChange = { refreshAll() },
    )

    // endregion 03

    // region 05：概览与月度洞察（Mac AppModel.swift:90、MonthlyInsightStore.shared）

    /**
     * 概览的「现在」：[overview]、[insight] 的「本月」和 05 UI 的工作台共用这一个时钟（Mac 三处都是 `Date()`）。
     * 05 UI 建工作台时写 `OverviewWorkbenchModel(model.overview, model.insight, model.settings, clock = model.overviewClock)`。
     */
    val overviewClock: () -> Instant = overviewNow ?: OverviewClock.derived(currentDate)

    /** 概览统计；概览页显示时随 [refreshAll] 刷新（Mac AppModel.swift:257）。 */
    val overview = OverviewStore(container.database, clock = overviewClock)

    /**
     * 月度洞察，随应用存活（切页面、关窗口都不取消分析；Mac `MonthlyInsightStore.shared`）。
     * 未配置 AI 服务时显示「配置 AI 服务后可生成月度洞察」。
     */
    val insight = MonthlyInsightStore(
        // 与数据库同一个数据目录（Mac MonthlyInsightStore.swift:29）；测试里随 TestCore 的临时目录隔离。
        directory = container.databasePath.parent.resolve("MonthlyReviews"),
        configuration = { MonthlyInsightSettings.configuration(settings, credentials) },
        connectionRevision = AiServiceSettings.insightRevision(settings),
        generator = aiPorts.generator,
        currentMonth = { OverviewPeriod.key(OverviewPeriod.month(LocalDate.ofInstant(overviewClock(), ZoneId.systemDefault()))) },
    )

    /**
     * 概览页的刷新信号（gaps §2.1-2）：回到前台、跨天、系统时区变化时加一。`OverviewPage` 写
     * `LaunchedEffect(model.overviewRefreshTick) { workbench.onRefreshTick(model.overviewRefreshTick) }`：进入页面时只记下当前值
     * （由 `appear()` 读取），之后变了才刷新（审查修复，更正 gaps §2.1-2 的 `if (it > 0) refresh()`）。EDT 上读写。
     */
    var overviewRefreshTick by mutableIntStateOf(0)
        private set

    /**
     * 概览页注册的 Ctrl+←/→ 翻月（返回 false 表示当前分区没有月份条或按钮禁用，不消费按键）；`MainWindow.handleWindowKey` 调用。
     * `OverviewPage` 注册 `workbench::monthStep`（条件都在工作台里判断）。
     */
    var overviewMonthStep: ((Int) -> Boolean)? = null

    /** 仅在主窗口的设置分类详情显示时注册。 */
    var settingsBack: (() -> Unit)? = null

    private val timeZoneWatch = TimeZoneWatch()

    /** 主窗口（`MainWindow` 显示期间登记），系统对话框以它为所有者。EDT 上读写。 */
    var mainWindow: java.awt.Window? = null

    /** 「打开 / 另存为」对话框（gaps §1.10）：复盘导出、分享窗口用；07 的备份、01 的头像以后也用它。 */
    val fileDialogs: FileDialogs = fileDialogs ?: FileDialogs.platformDefault { mainWindow }

    /** 切到某页并把主窗口带到前台（每日汇总通知打开概览，Mac DeadlinerApp.swift:164；01 的 Toast 激活回调调用）。 */
    fun openPage(page: Page) {
        select(page)
        showMainWindow()
    }

    // endregion 05

    // region 07：同步、备份、个人资料、选色

    /**
     * 同步的宿主层（Mac AppModel.swift:93）。合并了云端修改后 [refreshAll]。数据子目录都取数据库所在目录（G4），测试里随 TestCore 的临时目录隔离。
     */
    val sync = SyncController(
        database = container.database,
        settingsStore = settings,
        credentials = credentials,
        ports = syncPorts,
        cloudBackupDirectory = container.databasePath.parent.resolve("cloud-backups"),
        scope = uiScope,
    ) { refreshAll() }

    /** 本机备份的导出、导入（「设置 → 备份」）。 */
    val localBackup = LocalBackup(container.database, safetyDirectory = container.databasePath.parent.resolve("local-backups"))

    /** 选色对话框（「设置 → 任务卡片 → 状态颜色」）；设置窗口里打开时把它的窗口作为 owner 传进去。 */
    val colorDialogs: ColorDialogs = colorDialogs ?: ColorDialogs.platformDefault { mainWindow }

    /** 个人资料 sheet（[editProfile]；由 `ProfileSheetHost` 呈现）。 */
    var profileSheetOpen by mutableStateOf(false)

    /**
     * 用备份替换本机全部数据（确认之后调）：在 db 线程上 [LocalBackup.restore]，成功后 [refreshAll] 并核对专注计时（Core 导入时清掉了
     * 正在进行的计时，N5）。放在 [uiScope] 上：设置窗口中途关掉也会做完并刷新。返回自动备份的位置；失败时 `await()` 抛原来的异常。
     */
    fun importBackup(raw: String): Deferred<Path> = uiScope.async {
        val safety = withContext(CoreDispatchers.db) { localBackup.restore(raw) }
        refreshAll()
        focusTimer.reconcile()
        safety
    }

    /**
     * 改个人资料（改昵称、换 / 移除头像）：在 db 线程上执行 [change]，失败时把说明交给 [onError]（EDT）。[ProfileStore] 自己会重读。
     * 写法：`model.changeProfile(onError = { error = it }) { setAvatar(path) }`。
     */
    fun changeProfile(onError: (String) -> Unit = {}, change: ProfileStore.() -> Unit): Job = uiScope.launch {
        try {
            withContext(CoreDispatchers.db) { profile.change() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.message ?: tr("操作失败"))
        }
    }

    // endregion 07

    private var pageState by mutableStateOf(Page.DEFAULT)

    /** 打开应用时先看「今天」。切到之前标记为过期的页面时重新读取（Mac `page.didSet`，AppModel.swift:43-45）。 */
    var page: Page
        get() = pageState
        set(value) {
            if (value == pageState) return
            pageState = value
            refreshIfStale(value)
        }

    /** 写入后没有立即刷新、切换过去时再读取的页面（见 [refreshAll]）；只在 EDT 上访问。 */
    private val stalePages = mutableSetOf<Page>()

    /** 任务正在专注计时、又要改变状态时，等待用户确认（对话框随 02/04 界面接入）。 */
    var timerConflict by mutableStateOf<TimerConflict?>(null)

    /** 每次 +1 播放一次完成动画。 */
    var celebration by mutableIntStateOf(0)
        private set

    /** 任务页多选的批量操作正在执行（[runTaskBatch]）；期间批量栏的「完成」「归档」「删除」不可用。 */
    var taskBatchRunning by mutableStateOf(false)
        private set

    /** 批量操作期间有任务被完成：动画留到批量结束时只播一次。 */
    private var batchCelebrationPending = false

    /** 刚完成的任务，可以撤销（与安卓的「撤销完成」相同），[UNDO_SECONDS] 秒后消失。 */
    var undoCompletion by mutableStateOf<UndoCompletion?>(null)
        private set

    /** 解析出的分享链接（成功是草稿，失败是原因），等待用户确认导入（`ShareImportHost` 弹确认框）。 */
    var pendingShare by mutableStateOf<PendingShare?>(null)

    private var shareDecodeGeneration = 0

    /** 每次 +1 时，当前页面的搜索框获得焦点（Ctrl+F）。 */
    var searchFocusRequest by mutableIntStateOf(0)
        private set

    /** 每次 +1 时把主窗口带到前台（单实例激活、Ctrl+N 等，A17）。 */
    var mainWindowActivation by mutableIntStateOf(0)
        private set

    /** 侧栏折叠。 */
    var sidebarCollapsed by mutableStateOf(false)

    /**
     * 主窗口的窗口内模态层（sheet、确认框）。`MainContent` 把它交给 `ModalLayer`；菜单命令据 [isModalOpen]
     * 判断弹窗开着时是否执行（gaps §1.6，默认照 Mac）。
     */
    val sheets = SheetHostState()

    /** 主窗口里有打开着的 sheet / 对话框（不含正在退出的）。 */
    val isModalOpen: Boolean get() = sheets.isModalOpen

    /** 快速添加 sheet（Mac `showingQuickAdd`，`App/AppModel.swift:78`；由 `QuickAddHost` 呈现）。 */
    var showingQuickAdd by mutableStateOf(false)

    /** 「文件 → 新建分类…」的新建分类 sheet（Mac `showingNewCategory`，`App/AppModel.swift:80`；由 `CategorySheetsHost` 呈现）。 */
    var showingNewCategory by mutableStateOf(false)

    // region 08：分类弹窗（由 `CategorySheetsHost` 呈现）

    /** 任务页筛选菜单「分类详情…」的分类详情（Mac 是任务页的 `@State showingCategories`，TaskListView.swift:173-184）。 */
    var showingCategoryBrowser by mutableStateOf(false)

    /** 任务编辑器的「新建」请求（[createCategoryForEditor]）：非 null 时在编辑器之上显示新建分类，创建成功后以新分类 id 调它。 */
    var editorNewCategory by mutableStateOf<((String) -> Unit)?>(null)

    /** 任务编辑器的「管理分类…」请求（[manageCategoriesForEditor]）：非 null 时在编辑器之上显示管理分类，关闭时调它。 */
    var editorManageCategories by mutableStateOf<(() -> Unit)?>(null)

    // endregion 08

    private var settingsWindowOpenState by mutableStateOf(false)
    private var cliTasksWindowOpenState by mutableStateOf(false)

    /** 独立设置窗口（Ctrl+,，A12）。窗口自己的关闭（标题栏、Ctrl+W）直接设为 false。 */
    var settingsWindowOpen: Boolean
        get() = settingsWindowOpenState
        set(value) {
            val wasOpen = settingsWindowOpenState
            settingsWindowOpenState = value
            if (wasOpen && !value) auxiliaryWindowClosed()
        }

    /** 「CLI 任务（只读）」窗口（前往菜单）。窗口自己的关闭直接设为 false。 */
    var cliTasksWindowOpen: Boolean
        get() = cliTasksWindowOpenState
        set(value) {
            val wasOpen = cliTasksWindowOpenState
            cliTasksWindowOpenState = value
            if (wasOpen && !value) auxiliaryWindowClosed()
        }

    /** 设置窗口已开着时再次 Ctrl+, / 「设置…」：+1，把它带到前台。 */
    var settingsWindowActivation by mutableIntStateOf(0)
        private set

    /** CLI 任务窗口已开着时再次打开：+1，把它带到前台。 */
    var cliTasksWindowActivation by mutableIntStateOf(0)
        private set

    /** 同步状态（[SyncController.status]）。`internal set` 只给界面测试和截图用。 */
    var syncStatus: SyncStatus
        get() = sync.status
        internal set(value) {
            sync.status = value
        }

    init {
        // 剪贴板自动识别的基准：不管开关开没开都记下当时的变更序号（不读内容），启动时已在剪贴板里的链接不识别
        // （Mac 启动时记下 changeCount，AppModel.swift:65）。取不到序号的开发机上退回读文字，开关关着时不读。
        shareClipboardWatch.markSeen(allowRead = settings.boolean(ShareClipboardWatch.SETTING_KEY, false))
        taskCommands.onTimerConflict = {
            timerConflict = if (it.creation == null) it else it.copy(sessionId = focusTimer.state.value.running?.sessionId)
        }
        // region 03：正在计时的习惯不能直接归档或删除，先弹冲突确认（Mac AppModel.swift:100-101）
        habitCommands.onTimerConflict = {
            timerConflict = if (it.creation == null) it else it.copy(sessionId = focusTimer.state.value.running?.sessionId)
        }
        habitCommands.isTiming = focusTimer::isTiming
        // Core 因本机还不知道的计时拒绝时立即核对，让计时条出现（窗口已在前台时没有 [onActivated] 来核对）
        habitCommands.onFocusUnresolved = focusTimer::reconcile
        // endregion 03
        // region 08：归档页删除习惯时同样
        archive.onFocusUnresolved = focusTimer::reconcile
        // endregion 08
        taskCommands.onCompleted = { id, title ->
            if (taskBatchRunning) batchCelebrationPending = true else celebration += 1
            registerCompletion(id, title)
        }
    }

    /**
     * 启动（AppModel.swift:218-237）：自动归档 → 任务 → 归档 → 灵感 → 个人资料；之后每分钟看一次是否跨天；最后开始同步。
     * 同时在后台建好标题排序规则（[TitleCollation.warmUp]，简体中文约 2 万条规则），免得第一次按标题排序时卡住 EDT。
     * [wakeEvents]：系统唤醒 / 解锁事件源，交给每日概览的检查（`Main.kt` 传 `SessionEvents.platform()`；测试不传）。
     */
    @Synchronized
    fun start(wakeEvents: SystemWakeEvents = SystemWakeEvents.NONE) {
        if (lifecycle != Lifecycle.NEW) return
        lifecycle = Lifecycle.RUNNING
        initializeOnboarding()
        uiScope.launch(Dispatchers.Default) { TitleCollation.warmUp() }
        // region 05：旧版中文分区名换成英文标识（Mac AppModel.swift:84）
        OverviewStorage.migrate(settings)
        // endregion 05
        runAutoArchive()
        taskList.start()
        // region 03：习惯、专注（Mac AppModel.swift:231-235），每日概览的检查（Mac DeadlinerApp.swift:180-189）
        habitList.start()
        focus.refresh()
        focusTimer.start()
        startDailyBrief(wakeEvents)
        // endregion 03
        archive.refresh()
        capture.refresh()
        refreshProfile()
        watchDayChange()
        watchAutoArchiveSetting()
        notifications.start(this)
        // region 07（Mac AppModel.swift:236，最后一步）
        sync.start()
        // endregion 07
    }

    /** 本次运行里应用到过前台（[onActivated] 调用过）。每日概览据此分辨「刚启动、主窗口还没拿到焦点」和「在后台」。 */
    var hasBeenActivated = false
        private set

    /**
     * 应用回到前台（Mac `applicationDidBecomeActive`，DeadlinerApp.swift:203-210；01 §2.1 第 5 步，含启动后第一次激活）：
     * 先自动归档，再全部刷新，拿到后台期间到期的归档和别处（CLI、同步）写入的数据。
     * 再核对计时 → `sync.setForeground(true)` → `notifications.refresh()`，
     * 然后是剪贴板自动识别 [checkClipboardForShareLink]，最后通知概览页刷新（[overviewRefreshTick]）。
     * 由 [watchAppActivation] 在任意一个本应用窗口从后台获得焦点时调用（EDT）。
     */
    fun onActivated(now: Instant = Instant.now()) {
        if (closed) return
        hasBeenActivated = true
        runAutoArchive(now)
        refreshAll()
        // region 03：重新核对计时（倒计时可能已结束、CLI 可能开始或结束了计时；DeadlinerApp.swift:206）；
        // 重读「始终显示滚动条」（C13、gaps G4：不监听 WM_SETTINGCHANGE，回到前台时读）
        focusTimer.reconcile()
        PlatformScrollbars.refresh()
        // endregion 03
        // region 07（Mac DeadlinerApp.swift:207-208）
        sync.setForeground(true)
        notifications.refresh()
        // endregion 07
        // region 08：重读「动画效果」（减少动态效果，gaps G9）
        SystemMotion.refresh()
        // endregion 08
        checkClipboardForShareLink()
        // region 05：概览回到前台时刷新（OverviewWorkbench.swift:158）
        overviewRefreshTick++
        // endregion 05
    }

    // region 07

    /** 应用的窗口都失去焦点（Mac `applicationDidResignActive`，DeadlinerApp.swift:213-215）：同步改用后台间隔。EDT。 */
    fun onDeactivated() {
        if (!closed) sync.setForeground(false)
    }

    // endregion 07

    /**
     * 回到前台时看剪贴板里有没有新的分享链接（Mac `checkPasteboardForShareLink`，AppModel.swift:180-199）：
     * 开关 `share.detectClipboard` 打开、剪贴板变更序号变过（没变不读内容）、没有待确认的分享、不是本机刚复制的
     * → 后台解析后弹确认框。
     */
    fun checkClipboardForShareLink() {
        val link = shareClipboardWatch.poll(
            enabled = settings.boolean(ShareClipboardWatch.SETTING_KEY, false),
            hasPendingShare = pendingShare != null,
            lastCopied = taskCommands.lastCopiedShareLink,
        ) ?: return
        receiveShareLink(link)
    }

    /**
     * 所有页面重新读取 Core（写入后、同步合并后、回到前台时；AppModel.swift:248-259）。
     * 归档页要读整张表，只在正在显示、或任务页正在搜索（显示「归档中还有 N 个匹配的任务」）时刷新，否则标记过期，
     * 切过去时再读。灵感、个人资料总是刷新。
     * 03：先让习惯跟到新的今天；习惯总是刷新（[except] 为发起刷新、自己已重读的页面）；专注页显示时整页刷新，否则只更新汇总并标记过期。
     */
    fun refreshAll(except: Page? = null) {
        if (closed) return
        // region 03：跨天跟到新的今天；[except] 跳过刚自己刷新过的页面（Mac AppModel.swift:248-251）
        habitList.rollOverIfNeeded()
        // endregion 03
        // region 03：任务页自己刷新过时跳过（原为无条件 taskList.refresh()）
        if (except != Page.TASKS) taskList.refresh()
        if (except != Page.HABITS) habitList.refresh()
        // endregion 03
        if (page == Page.ARCHIVE || (page == Page.TASKS && taskList.searchText.isNotEmpty())) archive.refresh() else stalePages += Page.ARCHIVE
        // region 03：专注页显示时整页刷新，否则只更新汇总并标记过期（Mac AppModel.swift:254）
        if (page == Page.FOCUS) focus.refresh() else {
            focus.refreshSummary()
            stalePages += Page.FOCUS
        }
        // endregion 03
        capture.refresh()
        refreshProfile()
        // region 05：概览显示时刷新（Mac AppModel.swift:257）
        if (page == Page.OVERVIEW) overview.refresh()
        // endregion 05
        // region 07：每日摘要的数字随数据变化（Mac AppModel.swift:258）
        notifications.scheduleDailySummary()
        // endregion 07
    }

    /** 页面在过期列表中时重新读取（切换页面、任务页开始搜索时调用；AppModel.swift:278-285）。 */
    fun refreshIfStale(target: Page) {
        if (!stalePages.remove(target)) return
        when (target) {
            Page.ARCHIVE -> archive.refresh()
            // region 03（Mac AppModel.swift:282）
            Page.FOCUS -> focus.refresh()
            // endregion 03
            else -> Unit
        }
    }

    private fun refreshProfile() {
        worker.launch {
            try {
                profile.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][profile] read failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    // MARK: - 自动归档

    /** 自动归档：启动、跨天、回到前台和设置变化时检查一次；开关关闭时不处理（AppModel.swift:240-244）。 */
    fun runAutoArchive(now: Instant = Instant.now()) {
        val setting = AutoArchive.settings(settings)
        if (!setting.enabled) return
        uiScope.launch {
            try {
                taskCommands.archiveExpired(setting.days, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][archive] auto archive failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** 跨午夜（Mac `NSCalendarDayChanged`，AppModel.swift:220-224）：每到整分钟比较一次本地日期，变了就让习惯跟到新的一天、自动归档。 */
    private fun watchDayChange() {
        uiScope.launch {
            var day = currentDate() // 03：可注入的今天
            while (true) {
                val current = ZonedDateTime.now()
                val next = current.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
                delay(Duration.between(current, next).toMillis().coerceAtLeast(1) + 20)
                // region 05：系统时区变了就全部刷新（gaps §2.1-1；Mac NSSystemTimeZoneDidChange）。
                // 概览显示时 refreshAll 与刷新信号会各刷新一次概览（每次时区变化只有一次，接受）。
                if (timeZoneWatch.poll()) {
                    overviewRefreshTick++
                    refreshAll()
                }
                // endregion 05
                val today = currentDate() // 03
                if (today != day) {
                    day = today
                    // region 03：习惯页跟到新的一天（Mac AppModel.swift:220-224）
                    habitList.rollOverIfNeeded(today)
                    habitList.refresh()
                    // endregion 03
                    runAutoArchive()
                    // region 05：跨天刷新概览（OverviewWorkbench.swift:159）
                    overviewRefreshTick++
                    // endregion 05
                }
            }
        }
    }

    /** 自动归档的开关或天数变了（Mac `AutoArchive.settingsChanged`，AppModel.swift:227-229）：立即检查一次。 */
    private fun watchAutoArchiveSetting() {
        uiScope.launch {
            var last = AutoArchive.settings(settings)
            settings.revision.collect {
                val current = AutoArchive.settings(settings)
                if (current != last) {
                    last = current
                    runAutoArchive()
                }
            }
        }
    }

    // MARK: - 撤销完成

    /** 一条撤销提示：1 秒内连续完成的任务合并成一条（AppModel.swift:111-116）。 */
    data class UndoCompletion(val ids: List<String>, val title: String, val startedAt: Instant, val token: UUID = UUID.randomUUID())

    /**
     * 登记一次完成（AppModel.swift:121-134）：距上一条开始不到 1 秒 → 合并（标题「N 个任务」，不重新计时）；
     * 否则新的一条「「标题」」，[UNDO_SECONDS] 秒后同一条才清除。
     */
    fun registerCompletion(id: String, title: String, now: Instant = Instant.now()) {
        val current = undoCompletion
        if (current != null && Duration.between(current.startedAt, now) < Duration.ofSeconds(1)) {
            val ids = current.ids + id
            undoCompletion = current.copy(ids = ids, title = tr("%lld 个任务", ids.size))
            return
        }
        val next = UndoCompletion(listOf(id), "「$title」", now)
        undoCompletion = next
        uiScope.launch {
            delay(UNDO_SECONDS * 1000)
            if (undoCompletion?.token == next.token) undoCompletion = null
        }
    }

    /**
     * 撤销：把刚完成的任务改回进行中；已经被改成其他状态的跳过，失败忽略（AppModel.swift:137-143）。
     *
     * 不是 suspend：Mac 在同一次主线程调用里清掉撤销条再逐个改回。这里清掉 [undoCompletion] 后撤销条立即离开组合，
     * 它自己的 `rememberCoroutineScope` 随之取消，所以改回的读写放在模型自己的 [uiScope] 上，不受调用方取消影响。
     * 返回执行撤销的协程（没有可撤销的为 null），供测试等待。
     */
    fun undoLastCompletion(): Job? {
        val undo = undoCompletion ?: return null
        undoCompletion = null
        return uiScope.launch {
            for (id in undo.ids) {
                if (taskCommands.currentState(id) != TaskState.COMPLETED) continue
                try {
                    taskCommands.toggleComplete(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Mac `try?`：撤销失败不提示。
                }
            }
        }
    }

    // MARK: - 批量操作

    /**
     * 任务页多选的批量操作（Mac `TaskListView.batch`，`Features/Tasks/TaskListView.swift:238-246`）：对 [targets] 逐个执行 [body]，
     * 遇到错误停下，把「「标题」：错误」放进 `taskList.actionError`（弹「操作失败」），已完成的不回滚；全部结束后调 [onFinished]（退出多选）。
     *
     * Mac 是主线程上的同步循环，一定跑完、期间界面不响应。这里每一项都要挂起到 db 线程，所以放在模型自己的 [uiScope] 上：
     * 中途离开任务页（页面的 `rememberCoroutineScope` 被取消）也会跑完。另外：
     * - 同一时间只跑一批，正在跑时再请求直接忽略（返回 null；批量栏的按钮据 [taskBatchRunning] 禁用）。
     * - 完成动画只在结束时播一次：Mac 在同一次主线程调用里把 `celebration` 连加 N 次，彩带的 `onChange(of: trigger)` 只触发一次
     *   （`Features/Common/Celebration.swift:39`，`App/DeadlinerApp.swift:389`）；这里每完成一个就要隔一次 db 调度，逐个 +1 会让彩带每帧重新开始。
     *   撤销条照常逐个登记（1 秒内的合并成「N 个任务」，与 Mac 相同）。
     * 返回执行批量的协程，供测试等待。
     */
    fun runTaskBatch(targets: List<TaskItem>, body: suspend (TaskItem) -> Unit, onFinished: () -> Unit = {}): Job? {
        if (taskBatchRunning) return null
        taskBatchRunning = true
        return uiScope.launch {
            try {
                for (task in targets) {
                    try {
                        body(task)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        taskList.actionError = "「${task.title}」：${e.message ?: e.toString()}"
                        break
                    }
                }
            } finally {
                taskBatchRunning = false
                if (batchCelebrationPending) {
                    batchCelebrationPending = false
                    celebration += 1
                }
                onFinished()
            }
        }
    }

    // MARK: - 分享链接

    /** 待确认的分享链接（AppModel.swift:147-150）。成功时 [draft] 非空，失败时 [error] 非空。 */
    data class PendingShare(val draft: TaskDraft?, val error: TaskShareLink.LinkError?, val id: UUID = UUID.randomUUID())

    /**
     * 解析分享链接：密钥计算较慢，在后台线程进行，结果回到 EDT 后只采用最后一次请求（AppModel.swift:154-166）。
     */
    fun receiveShareLink(text: String) {
        shareDecodeGeneration += 1
        val generation = shareDecodeGeneration
        uiScope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    PendingShare(TaskShareLink.decode(text), null)
                } catch (e: TaskShareLink.LinkException) {
                    PendingShare(null, e.error)
                } catch (e: Exception) {
                    PendingShare(null, TaskShareLink.LinkError.CORRUPTED)
                }
            }
            if (generation == shareDecodeGeneration) pendingShare = result
        }
    }

    /** 确认导入：无条件切到任务页，打开编辑器（新任务，保存后才写入；AppModel.swift:203-207）。 */
    fun acceptShare(draft: TaskDraft) {
        pendingShare = null
        page = Page.TASKS
        taskList.editor = TaskListStore.EditorRequest(draft)
    }

    var mainWindowVisible by mutableStateOf(true)
        private set

    internal var waitingForNotification by mutableStateOf(false)
        private set

    internal fun beginNotificationLaunch() {
        if (closed) return
        mainWindowVisible = false
        waitingForNotification = true
        // 通知按钮冷启动没有窗口失焦事件，在 sync.start() 之前就按后台同步策略处理。
        sync.setForeground(false)
    }

    /**
     * 通知冷启动的一次激活处理完（[DesktopNotifications] 在 EDT 上回调；[backgroundAction] 为按钮，false 为正文点击）。
     * - 正文点击：Mac 冷启动总会打开主窗口（WindowGroup，DeadlinerApp.swift:10-14），专注提醒再在它之上打开计时窗
     *   （:157-162、262-268）。路由没有显示主窗口时（只有专注提醒）这里让它出现，但不置前，计时窗留在最前。
     * - 按钮：队列里的操作全部做完后，什么都看不见就退出（A9）；还有窗口开着时，等它关掉再判断（[auxiliaryWindowClosed]）。
     */
    internal fun notificationHandled(backgroundAction: Boolean, exit: () -> Unit) {
        if (closed || !waitingForNotification) return
        if (backgroundAction && notifications.hasPendingActivations) return
        waitingForNotification = false
        if (!backgroundAction) {
            if (!mainWindowVisible) mainWindowVisible = true
        } else if (!hasVisibleSurface) {
            exit()
        }
    }

    /**
     * 退出应用（`Main.kt` 登记：关闭模型并结束 `application`）。通知冷启动后最后一个窗口关掉、托盘又不可用时调用（A9）；
     * 没有登记时（测试、组合尚未开始）什么也不做。只在 EDT 上读写。
     */
    internal var exitHandler: (() -> Unit)? = null

    /** 用户还看得见、找得回本应用：主窗口、托盘图标、尚未处理完的通知冷启动，或任一辅助窗口。 */
    private val hasVisibleSurface: Boolean
        get() = mainWindowVisible || trayActive || waitingForNotification || focusWindowOpen || dailyBriefOpen ||
            lifiWindowOpen || settingsWindowOpen || cliTasksWindowOpen

    private var visibilityCheckQueued = false

    /**
     * 一个辅助窗口（专注、每日概览、Lifi、设置、CLI 任务）刚关掉。判断延后到这一轮事件之后：同一次点击里紧接着
     * [showMainWindow]（每日概览的「打开 Deadliner」）时不退出。之后仍然什么都看不见（只会发生在通知冷启动且托盘关闭时），
     * 照 A9 退出，不留下没有窗口、没有图标的进程。
     */
    private fun auxiliaryWindowClosed() {
        if (closed || visibilityCheckQueued) return
        visibilityCheckQueued = true
        uiScope.launch {
            visibilityCheckQueued = false
            if (!closed && !hasVisibleSurface) exitHandler?.invoke()
        }
    }

    var onboardingOpen by mutableStateOf(false)
        private set

    internal fun initializeOnboarding() {
        if (!settings.contains(ONBOARDING_DONE) && settings.boolean(SyncSettings.ENABLED_KEY, false)) {
            settings.putBoolean(ONBOARDING_DONE, true)
        }
        onboardingOpen = !settings.boolean(ONBOARDING_DONE, false)
    }

    fun replayOnboarding() {
        settings.putBoolean(ONBOARDING_DONE, false)
        onboardingOpen = true
        showMainWindow()
    }

    fun finishOnboarding(openSync: Boolean = false) {
        settings.putBoolean(ONBOARDING_DONE, true)
        onboardingOpen = false
        if (openSync) {
            SettingsCategory.requestOpen(settings, SettingsCategory.SYNC)
            openPage(Page.SETTINGS)
        }
    }

    var trayActive by mutableStateOf(false)
        private set

    fun trayAvailabilityChanged(active: Boolean) {
        if (closed) return
        trayActive = active
        // 后台通知操作仍在排队时，由 notificationHandled 或 60 秒兜底决定是否显示窗口。
        if (!active && !mainWindowVisible && !waitingForNotification) showMainWindow()
    }

    fun requestMainWindowClose(exit: () -> Unit) {
        if (trayActive) mainWindowVisible = false else exit()
    }

    fun showMainWindow() {
        if (closed) return
        waitingForNotification = false
        mainWindowVisible = true
        mainWindowActivation += 1
    }

    fun select(page: Page) {
        this.page = page
    }

    /**
     * Ctrl+N：当前页不是「今天」则切到「任务」，打开空白任务编辑器（AppModel.swift:294-297）。A17：带主窗口到前台。
     * 弹窗开着时（gaps §1.6，默认照 Mac）：编辑器开着 → 换成空白草稿（Mac 同样丢掉未保存的修改）；
     * 其他弹窗（详情、快速添加、确认框等）开着 → 只带主窗口到前台（Mac 的 sheet 开着时不会再弹出新的）。
     */
    fun newTask() {
        showMainWindow()
        if (isModalOpen && taskList.editor == null) return
        if (page != Page.TODAY) page = Page.TASKS
        taskList.editor = TaskListStore.EditorRequest(TaskDraft())
    }

    /** Ctrl+Alt+N：快速添加（06 号规格；Mac `DeadlinerApp.swift:22`）。弹窗开着时只带主窗口到前台。 */
    fun quickAdd() {
        showMainWindow()
        if (isModalOpen) return
        showingQuickAdd = true
    }

    /** Ctrl+Shift+N：新建分类（08 号规格 §4；Mac `DeadlinerApp.swift:27`）。弹窗开着时只带主窗口到前台。 */
    fun newCategory() {
        showMainWindow()
        if (isModalOpen) return
        showingNewCategory = true
    }

    // region 03：习惯的归档与删除

    /**
     * 归档习惯（今天页、习惯页的右键「归档」；Mac `HabitListStore.archive`，HabitsView.swift:215-217）。
     * Mac 在主线程上一次做完；这里写入要挂起到 db 线程，所以放在模型自己的 [uiScope] 上：点完立刻切页面也会写完、
     * 全部刷新，正在计时时照样弹出冲突确认（页面的 `rememberCoroutineScope` 会随页面取消）。返回执行的协程，供测试等待。
     */
    fun archiveHabit(habit: HabitItem): Job = uiScope.launch { habitList.archive(habit, habitCommands) }

    /** 删除习惯（确认框的「删除」；Mac `commands.delete(habit.id)`，HabitsView.swift:191）。放在 [uiScope] 上的原因同 [archiveHabit]。 */
    fun deleteHabit(habit: HabitItem): Job = uiScope.launch { habitList.delete(habit, habitCommands) }

    // endregion 03

    // region 03：今天页添加灵感

    /**
     * 记下一条灵感（今天页灵感卡片；Mac `capture.create`，TodayView.swift:149、TodayExtras.swift:528-533）。放在 [uiScope] 上的原因同
     * [archiveHabit]：回车后立刻切页面也会写完。返回是否写入，供卡片决定要不要清空输入框；出错时只记日志、返回 false（卡片保留文字）。
     */
    fun addIdea(text: String): Deferred<Boolean> = uiScope.async {
        try {
            capture.create(text) != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[WARN][capture] create failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    // endregion 03

    // region 03：专注冲突的处理（03 已接上 isTiming 与冲突提示，确认按钮不能是空操作）

    /**
     * 专注冲突确认后「结束专注并继续」（Mac `AppModel.resolveTimerConflict`，`App/AppModel.swift:209-216`）：先结束并保存这次专注，
     * 再执行原操作（Core 在同一事务里完成），之后 `didRecord` 全部刷新；失败时把「无法完成操作」的内容交给 [onError]。
     * 计时不在本机记录里（例如 CLI 刚开始、还没核对）时什么也不做，同 Mac。
     */
    fun resolveTimerConflict(conflict: TimerConflict, onError: (String) -> Unit) {
        uiScope.launch {
            val message = try {
                if (!lifi.permitsTimerDeletion(conflict)) return@launch
                val onDeleted = lifi.timerDeletionCallback(conflict)
                if (conflict.isHabit) {
                    focusTimer.resolveHabitChange(conflict.targetId, conflict.delete, conflict, onDeleted)
                } else {
                    focusTimer.resolveTaskChange(conflict.targetId, conflict.action, conflict.delete, conflict, onDeleted)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: tr("操作失败")
            }
            message?.let(onError)
        }
    }

    // endregion 03

    /**
     * 任务编辑器分类组的「新建」（Mac `TaskEditorSheet.swift:83, 143-149`）：在编辑器之上叠一层新建分类 sheet，
     * 创建成功后以新分类 id 回调 [onCreated]（编辑器重读分类并选中它），取消则不回调。编辑器自己就是弹窗，所以不看 [isModalOpen]。
     */
    fun createCategoryForEditor(onCreated: (String) -> Unit) {
        editorNewCategory = onCreated // 08（原为 pending）
    }

    /**
     * 任务编辑器分类组标题右侧的「管理分类…」（Mac `TaskEditorSheet.swift:90, 150-153`）：在编辑器之上叠一层分类管理 sheet，
     * 关闭时回调 [onClosed]（编辑器重读分类）。
     */
    fun manageCategoriesForEditor(onClosed: () -> Unit) {
        editorManageCategories = onClosed // 08（原为 pending）
    }

    // region 04：习惯编辑器（原为 pending("openHabitEditor")）

    /**
     * 打开习惯编辑器（快速添加「展开完整表单」、灵感「整理成习惯」、今天页「新建习惯」；Mac `habitList.editor = .init(draft:)` 与
     * `HabitEditorSheet(onSaved:)`，`App/DeadlinerApp.swift:353-359`、`Features/Capture/CaptureView.swift:111-119`）。
     * 不切页：快速添加自己切页并延迟（QuickAddHost），灵感页就地打开；编辑器宿主挂在主窗口根部。
     * [onSaved] 在编辑器保存成功后调用（灵感据此标记为已整理）。
     */
    fun openHabitEditor(draft: HabitDraft, onSaved: (suspend (uid: String) -> Unit)? = null) {
        habitList.editor = HabitListStore.EditorRequest(draft, onSaved = onSaved)
    }

    /** 本地「今天」（构造时注入的 `currentDate`）：习惯页的今天高亮、新建习惯的开始日期、专注记录的分组标题。 */
    fun today(): LocalDate = currentDate()

    // endregion 04

    /** Ctrl+L：Lifi AI 窗口（06 号规格）。 */
    var lifiWindowOpen by mutableStateOf(false)
        private set
    var lifiWindowActivation by mutableIntStateOf(0)
        private set

    fun openLifi() {
        lifiWindowOpen = true
        lifiWindowActivation += 1
    }

    fun closeLifiWindow() {
        if (!lifiWindowOpen) return
        lifiWindowOpen = false
        auxiliaryWindowClosed()
    }

    fun openLifiSettings() {
        SettingsCategory.requestOpen(settings, SettingsCategory.LIFI)
        openPage(Page.SETTINGS)
    }

    // region 04：专注计时窗（Mac `Window("专注", id: "focus-timer")`，DeadlinerApp.swift:64-73；原为 pending("openFocusTimerWindow")）

    /** 计时窗开着（`Main.kt` 据此显示窗口；只在 EDT 上改）。关闭窗口不结束计时、不清结果。 */
    var focusWindowOpen by mutableStateOf(false)
        private set

    /** 计时窗已开着时再次打开：+1，把它带到前台（`BringToFrontOn`，置顶时保持置顶）。 */
    var focusWindowActivation by mutableIntStateOf(0)
        private set

    /**
     * 打开计时窗（Mac `openWindow(id: FocusTimerWindow.id)`）：专注区的「开始专注」「打开计时窗」「查看」、计时条主体（今天页、托盘面板）、
     * 专注提醒 Toast 的点击（01 的激活路由；不改主窗口页面，Mac DeadlinerApp.swift:157-162）、进程内提醒到点。
     * 「今天」页计时条经 `LocalOpenFocusTimerWindow` 调用。
     */
    fun openFocusTimerWindow() {
        if (focusWindowOpen) focusWindowActivation += 1 else focusWindowOpen = true
    }

    /** 标题栏关闭、Alt+F4：只隐藏窗口（结果保留，再打开时仍显示）。 */
    fun closeFocusTimerWindow() {
        if (!focusWindowOpen) return
        focusWindowOpen = false
        auxiliaryWindowClosed()
    }

    /** 结果页的「关闭」（Esc）：先清掉结果，再关窗口（Mac FocusTimerViews.swift:114-117）。 */
    fun closeFocusResult() {
        focusTimer.dismissResult()
        closeFocusTimerWindow()
    }

    /**
     * 专注区的「开始专注」（Mac FocusTimerViews.swift:45-51 的前两步）：按设置（倒计时 / 正计时、分钟数）开始，**不等结果**立即打开计时窗。
     * 第三步（有 `onStarted` 就调；否则设置了「开始专注后关闭编辑窗口」时关闭所在弹窗）由界面做。
     * 开始失败时错误只在专注区（`running == null` 时）和计时中 / 结果视图显示，计时窗空状态不显示（照 Mac）。
     */
    fun startFocus(targetId: String, isHabit: Boolean) {
        focusTimer.startFocus(targetId, isHabit, FocusSettings.plannedMinutes(settings))
        openFocusTimerWindow()
    }

    /**
     * 进程内提醒刚响过、界面还没处理的专注（sessionUid）：计时窗宿主看到它不为 null 时闪烁任务栏（`WindowsNative.flashUntilForeground`）、
     * 响一声，再调 [acknowledgeFocusAlarm]。Toast 可用时不经过这里（Toast 自己有声音）。
     */
    var pendingFocusAlarm by mutableStateOf<String?>(null)
        private set

    fun acknowledgeFocusAlarm() {
        pendingFocusAlarm = null
    }

    /** 进程内提醒到点（EDT）：打开计时窗（Core 在 1 秒内结束计时，窗口显示结果页），交给界面闪烁、响一声。 */
    private fun ringFocusAlarm(sessionUid: String) {
        pendingFocusAlarm = sessionUid
        openFocusTimerWindow()
    }

    // endregion 04

    /** Ctrl+F：当前页的搜索框获得焦点；任务 / 习惯 / 灵感 / 归档以外的页面没有反应。弹窗开着时不执行（搜索框在遮罩下）。 */
    fun focusSearch() {
        if (isModalOpen) return
        searchFocusRequest += 1
    }

    /**
     * Ctrl+Shift+V：读剪贴板里的分享链接（01 §2.5.4，AppModel.swift:169-176）：是链接 → 后台解析；否则「不是 Deadliner 的分享链接」。
     * 结果放在 [pendingShare]，由 `ShareImportHost` 弹确认框。弹窗开着时只带主窗口到前台（gaps §1.6）。
     */
    fun importShareLinkFromClipboard() {
        showMainWindow()
        if (isModalOpen) return
        // 手动导入也算「看过」这次剪贴板，回到前台的自动识别不再重复弹出（AppModel.swift:170）。
        shareClipboardWatch.markSeen()
        val link = ShareClipboard.readShareLink()
        if (link != null) receiveShareLink(link) else pendingShare = PendingShare(null, TaskShareLink.LinkError.NOT_A_LINK)
    }

    /** Ctrl+R / F5：先刷新全部页面，再立即同步。 */
    fun refreshAndSync() {
        refreshAll()
        syncNow()
    }

    /** 侧栏底栏的「立即同步」（不先刷新，与 Ctrl+R 不同）。 */
    fun syncNow() = sync.syncNow() // 07（原为 pending）

    fun openSettingsWindow() {
        if (settingsWindowOpen) settingsWindowActivation += 1 else settingsWindowOpen = true
    }

    fun openCliTasks() {
        if (cliTasksWindowOpen) cliTasksWindowActivation += 1 else cliTasksWindowOpen = true
    }

    /** 侧栏头部：编辑个人资料（Mac DeadlinerApp.swift:281, 364-366）。 */
    fun editProfile() {
        profileSheetOpen = true // 07（原为 pending）
    }

    // region 03：托盘 / 每日概览的准备、侧栏习惯角标、每日概览

    /**
     * 打开托盘面板或每日概览前：习惯回到今天，刷新专注统计（Mac `prepareMenuBarPanel`，AppModel.swift:287-291）。
     * 用 `select` 而不是 `goToToday`，与 Mac 相同（不更新跟日的「今天」）。比较用 Core 的 `uiState`（db 线程上同步更新），
     * 不用派生的 `state`（可能还差一跳）。
     */
    fun prepareMenuBarPanel(today: LocalDate = currentDate()) {
        val raw = today.toString()
        if (habitList.uiState.value.selectedDate != raw) habitList.select(raw)
        focus.refresh()
    }

    /** 侧栏「习惯」角标：今天应打卡、还没完成的习惯数（Mac `Sidebar.pendingHabitCount`，Sidebar.swift:72-79）。 */
    fun pendingHabitCount(state: HabitListState = habitList.state.value, today: LocalDate = currentDate()): Int =
        HabitListStore.pendingCount(state, today)

    /** 每日概览弹窗开着（宿主据此显示窗口）。 */
    var dailyBriefOpen by mutableStateOf(false)
        private set

    /** 弹窗已开着时再次弹出：+1，把它带到最前。 */
    var dailyBriefActivation by mutableIntStateOf(0)
        private set

    /**
     * 每日概览窗口的宿主已在组合中（宿主出现时设为 true、离开时设回 false）。为 false 时到了弹出时机也不弹、不记日期，
     * 下次检查再试（Mac `openDailyBriefAction` 为 nil 时 `show` 返回 false，DeadlinerApp.swift:182-184）。
     * 从 false 变成 true 时立即检查一次：启动时宿主晚于 [start] 就绪，也不用等下一个 30 秒（Mac 在主窗口 onAppear 设好入口后
     * 才开始判断，DeadlinerApp.swift:180-189、264-268）。在 EDT 上设置。
     */
    var dailyBriefHostReady = false
        set(value) {
            val wasReady = field
            field = value
            if (value && !wasReady) dailyBrief?.check()
        }

    private var dailyBrief: DailyBriefController? = null

    /** 开始判断每日概览（立即一次、每 30 秒、唤醒 / 解锁时）。[events] 由 01 号模块提供系统事件；重复调用会替换旧的。 */
    @Synchronized
    fun startDailyBrief(events: SystemWakeEvents = SystemWakeEvents.NONE) {
        if (closed) return
        dailyBrief?.stop()
        dailyBrief = DailyBriefController(settings, show = ::openDailyBrief).also { it.start(uiScope, events) }
    }

    /** 系统唤醒、解锁或会话重新激活（没有用 [SystemWakeEvents] 订阅时，由平台层直接调用）。 */
    fun onSystemWake() {
        dailyBrief?.check()
    }

    /**
     * 弹出每日概览；宿主未就绪时返回 false（[DailyBriefController] 的 `show`）。
     * Mac 弹出前 `NSApp.activate`，随之 `applicationDidBecomeActive` 自动归档、全部刷新、核对计时（DeadlinerApp.swift:182-187、
     * 203-210）；Windows 弹窗不抢焦点时不会有激活，这里直接做同样三步（不看剪贴板：用户没有切回应用）。
     * 弹窗已开着时（A47 的第二个原因、托盘入口）只把它带到最前，不再 [prepareMenuBarPanel]：Mac 那一步在弹窗的 `.onAppear`
     * 里（DailyBrief.swift:147），已开着的窗口不会再触发，用户在习惯页翻到的日期不受影响。
     */
    var dailyBriefManual by mutableStateOf(false)
        private set

    fun openDailyBrief(): Boolean = openDailyBrief(manual = false)
    fun openDailyBriefFromTray(): Boolean = openDailyBrief(manual = true)

    private fun openDailyBrief(manual: Boolean): Boolean {
        if (closed || !dailyBriefHostReady) return false
        dailyBriefManual = manual
        runAutoArchive()
        refreshAll()
        focusTimer.reconcile()
        if (dailyBriefOpen) {
            dailyBriefActivation += 1
        } else {
            prepareMenuBarPanel()
            dailyBriefOpen = true
        }
        return true
    }

    /** 「知道了」或关闭窗口。「打开 Deadliner」先调它再 [showMainWindow]。 */
    fun closeDailyBrief() {
        if (!dailyBriefOpen) return
        dailyBriefOpen = false
        auxiliaryWindowClosed()
    }

    /** 每日概览的内容（界面每分钟用新的 [now] 重算）。 */
    fun dailyBriefContent(now: Instant = Instant.now()): DailyBriefContent =
        DailyBriefContent.build(taskList.tasks.value, habitList.state.value, focus.summary.value, now)

    // endregion 03

    override fun close() {
        synchronized(this) {
            if (closed) return
            lifecycle = Lifecycle.CLOSED
        }
        // 关机钩子可能从非 EDT 调用。等待服务停止时不持有模型锁，也不写界面状态。
        // 一个端口出错仍要释放其余资源，最后向调用方报告原始错误。
        var failure: Exception? = null
        fun release(action: () -> Unit) {
            try {
                action()
            } catch (e: Exception) {
                val first = failure
                if (first == null) failure = e else if (first !== e) first.addSuppressed(e)
            }
        }
        release { lifi.close() }
        release { sync.stop() }
        release { notifications.close() }
        release { dailyBrief?.stop() }
        release { focusTimer.close() }
        release { habitList.close() }
        release { focus.close() }
        release { focusAlarmScheduler?.close() } // 保留系统已排程的 Toast。
        release { overview.stop() }
        release { insight.close() }
        release { uiScope.cancel() }
        release { worker.cancel() }
        release { taskList.close() }
        release { capture.close() }
        release { archive.close() }
        failure?.let { throw it }
    }

    companion object {
        internal const val ONBOARDING_DONE = "onboarding.done"
        /** 撤销条显示的秒数。 */
        const val UNDO_SECONDS = 5L
    }
}
