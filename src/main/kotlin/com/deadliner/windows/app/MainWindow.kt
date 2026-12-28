package com.deadliner.windows.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.archive.ArchivePage
import com.deadliner.windows.ui.capture.CapturePage
import com.deadliner.windows.ui.categories.CategorySheetsHost
import com.deadliner.windows.ui.components.DisplayScaled
import com.deadliner.windows.ui.components.LocalDisplayScaleFactor
import com.deadliner.windows.ui.components.LocalSearchFocusRequest
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.overlays.GlobalOverlays
import com.deadliner.windows.ui.profile.ProfileSheetHost
import com.deadliner.windows.ui.settings.SettingsPage
import com.deadliner.windows.ui.quickadd.QuickAddHost
import com.deadliner.windows.ui.share.ShareImportHost
import com.deadliner.windows.ui.tasks.TaskSheetsHost
import com.deadliner.windows.ui.tasks.TasksPage
import com.deadliner.windows.ui.sidebar.Sidebar
import com.deadliner.windows.ui.sidebar.SidebarLogic
import com.deadliner.windows.ui.sidebar.SidebarTags
import androidx.compose.ui.platform.testTag
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.event.KeyEvent as AwtKeyEvent
import com.deadliner.windows.ui.focus.FocusPage
import com.deadliner.windows.ui.focus.FocusStartGroup
import com.deadliner.windows.ui.focus.LocalFocusTimer
import com.deadliner.windows.ui.focus.LocalOpenFocusTimerWindow
import com.deadliner.windows.ui.habits.HabitSheetsHost
import com.deadliner.windows.ui.habits.HabitsPage
import com.deadliner.windows.ui.overview.OverviewPage
import com.deadliner.windows.ui.tasks.editor.FocusStartSectionContent
import com.deadliner.windows.ui.tasks.editor.LocalFocusStartSection
import com.deadliner.windows.ui.tasks.editor.LocalRunningFocus
import com.deadliner.windows.ui.tasks.editor.RunningFocus
import com.deadliner.windows.ui.today.TodayPage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** 主窗口尺寸（01 §2.2、design-tokens spacing.mainWindow）。 */
object MainWindowMetrics {
    val defaultSize = DpSize(1280.dp, 760.dp)
    val minContent = DpSize(820.dp, 520.dp)
    val sidebarMin = 180.dp
    val sidebarIdeal = 210.dp
    val sidebarMax = 280.dp

    /** 主窗口标题（与 Mac 相同；数据库打开失败时的窗口也用它）。 */
    const val TITLE = "Deadliner"
}

/**
 * 主窗口（01 §2.2）：标题「Deadliner」，系统标题栏 + 传统菜单栏（A13），左侧可拖动、可折叠的侧栏，右侧页面。
 * 菜单快捷键由菜单项的加速键处理；F5（与 Ctrl+R 相同）在窗口按键里处理。
 */
@Composable
fun ApplicationScope.MainWindow(model: AppModel, prefs: AppearancePrefs, onExit: () -> Unit) {
    val state = rememberWindowState(size = MainWindowMetrics.defaultSize, position = WindowPosition(Alignment.Center))
    Window(
        onCloseRequest = { model.requestMainWindowClose(onExit) },
        visible = model.mainWindowVisible,
        state = state,
        title = MainWindowMetrics.TITLE,
        onKeyEvent = { event -> handleWindowKey(event, model) },
    ) {
        MinimumContentSize(MainWindowMetrics.minContent.width.value.toInt(), MainWindowMetrics.minContent.height.value.toInt())
        BringToFrontOn(model.mainWindowActivation)
        // region 05：文件对话框的所有者
        DisposableEffect(model, window) {
            model.mainWindow = window
            onDispose { if (model.mainWindow === window) model.mainWindow = null }
        }
        // endregion 05
        AppMenuBar(model, onExit)
        DeadlinerTheme(prefs) {
            MainContent(model, prefs)
        }
    }
}

/**
 * 窗口按键（焦点控件没处理时才到这里）：F5 = 立即同步（Ctrl+R 由菜单加速键处理）；
 * Ctrl+Z = 撤销刚才的完成（Mac 撤销条按钮的 `.keyboardShortcut("z")`，`App/DeadlinerApp.swift:397`：只在撤销条显示时有效；
 * 文本框里归文本撤销，弹窗开着时不执行——Mac 的 sheet 开着时主窗口按钮的快捷键不生效）；
 * Ctrl+← / Ctrl+→ = 概览页翻月（同样的条件）。
 */
internal fun handleWindowKey(event: KeyEvent, model: AppModel): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.F5 && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && !event.isMetaPressed) {
        model.refreshAndSync()
        return true
    }
    if (event.key == Key.Z && event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && !event.isMetaPressed) {
        if (model.undoCompletion == null || TextInputFocus.isActive || model.isModalOpen) return false
        model.undoLastCompletion()
        return true
    }
    if (model.page == Page.SETTINGS && !model.isModalOpen && !TextInputFocus.isActive &&
        !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed &&
        ((event.key == Key.DirectionLeft && event.isAltPressed) || (event.key == Key.Backspace && !event.isAltPressed))
    ) {
        val back = model.settingsBack ?: return false
        back()
        return true
    }
    // region 05：概览页 Ctrl+←/→ 翻月（Mac 月份条按钮的 ⌘←/⌘→，OverviewWorkbench.swift:173-180）。
    // 当前分区没有月份条或按钮禁用时页面返回 false，这次按键不消费。
    if ((event.key == Key.DirectionLeft || event.key == Key.DirectionRight) &&
        event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && !event.isMetaPressed
    ) {
        if (model.page != Page.OVERVIEW || TextInputFocus.isActive || model.isModalOpen) return false
        return model.overviewMonthStep?.invoke(if (event.key == Key.DirectionLeft) -1 else 1) == true
    }
    // endregion 05
    return false
}

/**
 * 菜单栏（01 §2.3，A13）：「文件 / 编辑 / 前往 / 显示」逐项对应 Mac 应用自己加的命令，另加「设置…」「退出」（放在「文件」里）。
 * 焦点在文本框里时，Ctrl+Shift+V 让给文本框（A15）；Ctrl+Alt+N 会输入字符时（AltGr 布局）不拦截（A14）。
 */
@Composable
fun FrameWindowScope.AppMenuBar(model: AppModel, onExit: () -> Unit) {
    LaunchedEffect(Unit) { KeyPressTracker.install() }
    MenuBar {
        Menu(tr("menu.file"), mnemonic = 'F') {
            Item(tr("新建任务"), shortcut = KeyShortcut(Key.N, ctrl = true), onClick = model::newTask)
            Item(tr("快速添加"), shortcut = KeyShortcut(Key.N, ctrl = true, alt = true), onClick = {
                if (!(TextInputFocus.isActive && KeyPressTracker.justTypedPrintable(AwtKeyEvent.VK_N))) model.quickAdd()
            })
            Item(tr("新建分类…"), shortcut = KeyShortcut(Key.N, ctrl = true, shift = true), onClick = model::newCategory)
            Item(tr("Lifi AI"), shortcut = KeyShortcut(Key.L, ctrl = true), onClick = model::openLifi)
            Separator()
            Item(tr("设置…"), shortcut = KeyShortcut(Key.Comma, ctrl = true), onClick = model::openSettingsWindow)
            Item(tr("关闭"), shortcut = KeyShortcut(Key.W, ctrl = true), enabled = !model.isModalOpen,
                onClick = { model.requestMainWindowClose(onExit) })
            Separator()
            Item(tr("退出"), onClick = onExit)
        }
        Menu(tr("编辑"), mnemonic = 'E') {
            Item(tr("从剪贴板导入分享链接"), shortcut = KeyShortcut(Key.V, ctrl = true, shift = true), onClick = {
                if (!(TextInputFocus.isActive && KeyPressTracker.justPressed(AwtKeyEvent.VK_V))) model.importShareLinkFromClipboard()
            })
            Item(tr("搜索"), shortcut = KeyShortcut(Key.F, ctrl = true), onClick = model::focusSearch)
        }
        Menu(tr("前往"), mnemonic = 'G') {
            Item(tr("CLI 任务（只读）"), onClick = model::openCliTasks)
            Separator()
            Page.entries.forEachIndexed { index, page ->
                Item(page.title, shortcut = KeyShortcut(digitKeys[index], ctrl = true), onClick = { model.select(page) })
            }
        }
        Menu(tr("menu.view"), mnemonic = 'V') {
            Item(tr("立即同步"), shortcut = KeyShortcut(Key.R, ctrl = true), onClick = model::refreshAndSync)
            Item(
                if (model.sidebarCollapsed) tr("menu.showSidebar") else tr("menu.hideSidebar"),
                onClick = { model.sidebarCollapsed = !model.sidebarCollapsed },
            )
        }
    }
}

private val digitKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight)

/**
 * 主窗口内容：侧栏 | 页面（分隔线叠在侧栏右边缘上），外面套窗口内模态层（[ModalLayer]，sheet / 确认框 / 右键菜单画在最上层）。
 * 「显示大小」（08 §9.9）：侧栏整体缩放；页面只缩放主体（`PageScaffold`，头部条不缩放）；侧栏宽度不随缩放变化。
 * 页面区之上依次叠：任务弹窗宿主、习惯弹窗宿主、分类弹窗宿主、快速添加、分享导入、整窗浮层（撤销条、完成动画、全局提示框），都不缩放。
 *
 * 专注计时（Mac 根部的 `.environment(\.focusTimer, …)`）在 [ModalLayer] 之外提供：弹窗内容画在 ModalLayer 的组合里，
 * 放在里面的话编辑器、详情读不到（「专注」分组 [LocalFocusStartSection] 同样）。[LocalRunningFocus] 只在「正在计时的目标」变化时更新（计时每秒的变化不会让整窗重组）。
 */
@Composable
fun MainContent(model: AppModel, prefs: AppearancePrefs) {
    val runningFlow = remember(model) {
        model.focusTimer.state.map { state -> state.running?.let { RunningFocus(it.targetId, it.isHabit) } }.distinctUntilChanged()
    }
    val running by runningFlow.collectAsState(model.focusTimer.state.value.running?.let { RunningFocus(it.targetId, it.isHabit) })
    // region 04：编辑器、详情里的「专注」分组（静态 Local，函数要记住，免得每次重组都让整窗失效）
    val focusStartSection: FocusStartSectionContent = remember(model) {
        { targetId, isHabit, onStarted, onDismiss -> FocusStartGroup(model, targetId, isHabit, onStarted, onDismiss) }
    }
    // endregion 04
    CompositionLocalProvider(
        LocalFocusTimer provides model.focusTimer,
        LocalOpenFocusTimerWindow provides model::openFocusTimerWindow,
        LocalRunningFocus provides running,
        LocalFocusStartSection provides focusStartSection,
    ) {
        ModalLayer(model.sheets) {
            CompositionLocalProvider(LocalSearchFocusRequest provides model.searchFocusRequest) {
                MainLayout(model, prefs)
            }
        }
    }
}

@Composable
private fun MainLayout(model: AppModel, prefs: AppearancePrefs) {
    val t = LocalPalette.current
    val tasks by model.taskList.tasks.collectAsState()
    val nickname by model.profile.nickname.collectAsState()
    val avatar by model.profile.avatar.collectAsState() // 07
    // 习惯角标只收集合并后的 state（拆开的 StateFlow 各晚一跳，见 HabitListStore）。
    val habitState by model.habitList.state.collectAsState()
    val now = rememberMinuteTick()
    var sidebarWidth by remember { mutableStateOf(MainWindowMetrics.sidebarIdeal) }
    Box(Modifier.fillMaxSize().background(t.pageBg)) {
        Row(Modifier.fillMaxSize()) {
            if (!model.sidebarCollapsed) {
                Box(Modifier.testTag(SidebarTags.SIDEBAR).width(sidebarWidth).fillMaxHeight()) {
                    DisplayScaled(prefs.displayScale.factor) {
                        Sidebar(
                            page = model.page,
                            onSelect = model::select,
                            nickname = nickname,
                            onEditProfile = model::editProfile,
                            badge = { page ->
                                when (page) {
                                    // 与 Mac 同一数据源 `taskList.tasks`（App/Sidebar.swift:56；结果与 Core 原始列表等价，gaps §1.7）。
                                    Page.TASKS -> SidebarLogic.dueTaskCount(tasks, now)
                                    // 今天应打卡、还没完成的习惯数（Mac Sidebar.swift:72-79）；「今天」取 AppModel 可注入的日期。
                                    Page.HABITS -> model.pendingHabitCount(habitState)
                                    else -> 0
                                }
                            },
                            syncStatus = model.syncStatus,
                            onSyncNow = model::syncNow,
                            avatar = avatar,
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(
                    LocalDisplayScaleFactor provides prefs.displayScale.factor,
                    // 氛围光按窗口坐标排（Mac 横跨整个窗口，见 LocalAtmosphereLeadingInset）。
                    LocalAtmosphereLeadingInset provides if (model.sidebarCollapsed) 0.dp else sidebarWidth,
                ) {
                    PageHost(model)
                }
            }
        }
        if (!model.sidebarCollapsed) {
            // 分栏线：1 个物理像素、不透明，紧贴侧栏右边缘、压在页面的第一列像素上（Mac 参考图 window-tasks-* 2x 的第 420 列，
            // 颜色见 [WindowHairlines]），不占布局宽度：页面从侧栏宽度处开始，宽度与 Mac 相同。
            Box(
                Modifier.offset(x = sidebarWidth).width(WindowHairlines.thickness()).fillMaxHeight()
                    .background(WindowHairlines.splitDivider(t.isDark)),
            )
            // 拖动手柄叠在页面之上，以分隔线为中心、左右各 4.5，命中优先于侧栏和页面。
            SidebarResizeHandle(sidebarWidth, Modifier.offset(x = sidebarWidth - 4.5.dp)) { sidebarWidth = it }
        }
        // 整窗层（不缩放）：各自用 DeadlinerSheet / ConfirmDialog（经 ModalLayer 画到最上层）或整窗浮层。
        TaskSheetsHost(model)
        HabitSheetsHost(model)
        CategorySheetsHost(model)
        QuickAddHost(model)
        ShareImportHost(model)
        ProfileSheetHost(model) // 07
        GlobalOverlays(model)
        OnboardingHost(model)
    }
}

/** 侧栏与页面之间的拖动手柄（宽 9，以分隔线即侧栏右边缘为中心）；拖动改侧栏宽度（180–280）。 */
@Composable
private fun SidebarResizeHandle(width: Dp, modifier: Modifier, onWidthChange: (Dp) -> Unit) {
    val density = LocalDensity.current
    var dragWidth by remember { mutableStateOf(width) }
    Box(
        modifier
            .testTag(SidebarTags.DIVIDER)
            .width(9.dp)
            .fillMaxHeight()
            .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
            .draggable(
                orientation = Orientation.Horizontal,
                onDragStarted = { dragWidth = width },
                state = rememberDraggableState { delta ->
                    dragWidth += with(density) { delta.toDp() }
                    onWidthChange(dragWidth.coerceIn(MainWindowMetrics.sidebarMin, MainWindowMetrics.sidebarMax))
                },
            ),
    )
}

/** 页面区（Mac `DeadlinerApp.swift:294-330` 的 detail）。未实现的页面显示占位（同样用 [PageScaffold]）。 */
@Composable
fun PageHost(model: AppModel) {
    when (model.page) {
        Page.TODAY -> TodayPage(model)
        Page.TASKS -> TasksPage(model)
        Page.CAPTURE -> CapturePage(model)
        // region 04：习惯页、专注记录页
        Page.HABITS -> HabitsPage(model)
        Page.FOCUS -> FocusPage(model)
        // endregion 04
        // region 05：概览页
        Page.OVERVIEW -> OverviewPage(model)
        // endregion 05
        // region 08：归档页
        Page.ARCHIVE -> ArchivePage(model)
        // endregion 08
        // region 07：设置页
        Page.SETTINGS -> SettingsPage(model)
        // endregion 07
    }
}

/** 尚未实现的页面：头部条只有标题，主体显示页面名（「今天」页的 S1 占位也用它）。 */
@Composable
internal fun PlaceholderPage(page: Page) {
    val t = LocalPalette.current
    PageScaffold(header = { PageHeader(page.title) }) {
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text(page.title, style = DeadlinerType.title3, color = t.onSurfaceVariant)
        }
    }
}

/** 数据库打开失败时主窗口只显示这一行（红字、居中；01 §2.1），不出现托盘图标、不排通知。 */
@Composable
fun DatabaseErrorContent(reason: String) = StartupErrorContent(tr("数据库打开失败：%@", reason))

/** 启动失败时窗口里的一行错误。 */
@Composable
fun StartupErrorContent(message: String) {
    val t = LocalPalette.current
    Box(Modifier.fillMaxSize().background(t.pageBg).padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, style = DeadlinerType.body, color = t.error, textAlign = TextAlign.Center)
    }
}
