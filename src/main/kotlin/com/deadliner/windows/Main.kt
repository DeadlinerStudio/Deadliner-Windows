package com.deadliner.windows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.deadliner.windows.ai.AiPorts
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.CliTasksWindow
import com.deadliner.windows.app.DatabaseErrorContent
import com.deadliner.windows.app.MainWindow
import com.deadliner.windows.app.LifiWindow
import com.deadliner.windows.lifi.LifiSessionFactory
import com.deadliner.windows.app.MainWindowMetrics
import com.deadliner.windows.app.SettingsWindow
import com.deadliner.windows.app.SingleInstance
import com.deadliner.windows.app.StartupErrorContent
import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.Diagnostics
import com.deadliner.windows.core.InvalidLaunchArgumentException
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.CredentialStore
import com.deadliner.windows.platform.DesktopToasts
import com.deadliner.windows.notifications.DesktopNotifications
import kotlinx.coroutines.delay
import com.deadliner.windows.platform.SessionEvents
import com.deadliner.windows.sync.SyncPorts
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.rememberAppearancePrefs
import com.deadliner.windows.ui.brief.DailyBriefWindow
import com.deadliner.windows.ui.tray.TrayHost
import com.deadliner.windows.ui.focus.FocusTimerWindow
import com.deadliner.windows.ui.focus.rememberFocusTimerWindowState
import com.deadliner.windows.app.BringToFrontOn
import com.deadliner.windows.app.MinimumContentSize
import com.deadliner.windows.app.watchAppActivation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.nio.charset.StandardCharsets
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * 启动顺序照 Mac（01 §2.1）：数据目录 → 单实例 → 日志 → 设置 → 设备 ID 与建库 → AppModel → 界面。
 * 已有实例在运行时，通知它把主窗口带到前台，自己直接退出（不碰日志和数据库）。
 * 数据目录建不了或不可写、设置读不了、数据库打开失败时主窗口只显示错误一行（01 §2.2「状态」），不建托盘、不排通知、没有菜单栏。
 */
fun main(args: Array<String>) {
    // region 05：网络请求跟随 Windows 系统代理（连接测试、月度洞察）；必须在任何 java.net 类初始化之前
    com.deadliner.windows.platform.SystemProxy.enable()
    // endregion 05
    // HTTPS 同时信任 Windows 证书库（同 Mac 信任系统钥匙串）；必须在任何 HTTP 客户端（含 Core 的静态共享客户端）建立之前。
    com.deadliner.windows.platform.SystemTrust.install()
    // `--unregister`：删掉本应用为当前用户的登记后直接退出；放在单实例检查之前，不激活已开着的窗口。
    if (com.deadliner.windows.platform.RegistrationCommand.handle(args)) return
    val (root, instance) = when (val prelude = prepareStartup(args)) {
        StartupPrelude.AlreadyRunning -> return
        is StartupPrelude.Failed -> {
            showDataDirectoryError(prelude)
            return
        }
        is StartupPrelude.Ready -> prelude.root to prelude.instance
    }
    val toast = DesktopToasts.open()
    var openedSettings: SettingsStore? = null
    var notificationController: DesktopNotifications? = null
    var startupError = ""
    val model = try {
        // settings.json 读不了时也走错误窗口（它不会被当成损坏的文件换掉，见 SettingsStore）
        val settings = SettingsStore(root.resolve(SettingsStore.FILE_NAME))
        openedSettings = settings
        val container = DesktopCoreContainer.open(root, settings)
        try {
            val notifications = DesktopNotifications(container.database, settings, toast)
            notificationController = notifications
            AppModel(
                settings, container, CredentialStore.platformDefault(),
                syncPorts = SyncPorts.production(), aiPorts = AiPorts.production(),
                lifiSessions = LifiSessionFactory.Core, toasts = toast, notifications = notifications,
            ).also {
                if (args.any { arg -> arg.equals("-Embedding", true) || arg.equals("/Embedding", true) }) it.beginNotificationLaunch()
            }
        } catch (e: Throwable) {
            notificationController?.close()
            container.close()
            throw e
        }
    } catch (e: Throwable) {
        val step = if (openedSettings == null) "settings read" else "database open"
        System.err.println("[ERROR][startup] $step failed: ${e::class.qualifiedName}: ${e.message}")
        startupError = startupErrorReason(e)
        null
    }
    val settings = openedSettings

    // Windows 注销、关机时 JVM 直接退出，不走窗口的关闭请求：用关闭钩子关数据库、删端口文件。钩子里不碰 Swing / Compose。
    val closed = AtomicBoolean(false)
    fun shutdown() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { model?.close() }.onFailure {
            System.err.println("[WARN][shutdown] model cleanup failed: ${it.javaClass.simpleName}")
        }
        runCatching { toast.close() }
        runCatching { model?.container?.close() }
        runCatching { instance.close() }
    }
    Runtime.getRuntime().addShutdownHook(Thread({ shutdown() }, "deadliner-shutdown"))

    application {
        val prefs = if (settings == null) AppearancePrefs() else rememberAppearancePrefs(settings)
        val exit = {
            shutdown()
            exitApplication()
        }
        if (model == null) {
            StartupErrorWindow(prefs, instance, onExit = exit) {
                if (settings == null) StartupErrorContent(startupError) else DatabaseErrorContent(startupError)
            }
            return@application
        }
        DisposableEffect(model) {
            // 通知冷启动后最后一个窗口关掉、托盘又不可用时由模型调用（A9）。
            model.exitHandler = exit
            notificationController?.onActivationHandled = { backgroundAction -> model.notificationHandled(backgroundAction, exit) }
            onDispose {
                model.exitHandler = null
                notificationController?.onActivationHandled = null
            }
        }
        LaunchedEffect(model.waitingForNotification) {
            if (model.waitingForNotification) {
                delay(60_000)
                if (model.waitingForNotification) model.showMainWindow()
            }
        }
        LaunchedEffect(Unit) {
            instance.onActivate = { SwingUtilities.invokeLater { model.showMainWindow() } }
            // 每日概览的检查随 start() 开始（立即一次、每 30 秒），唤醒 / 解锁事件由平台事件源接上（daily-brief §10.2、§10.7）。
            model.start(wakeEvents = SessionEvents.platform())
            // 回到前台、进入后台（Mac applicationDidBecomeActive / ResignActive，DeadlinerApp.swift:203-215）：在 start() 之后开始监听，含启动后第一次激活。
            // watchAppActivation 不会返回，后面不要再加语句。
            watchAppActivation(model::onActivated, model::onDeactivated)
        }
        // 每日概览弹窗挂在应用级（与主窗口是否可见无关，daily-brief §10.6）：宿主在组合里时才允许弹出
        // （Mac 在主窗口设好 openDailyBriefAction 之后才弹，DeadlinerApp.swift:180-189、264-268）。
        DisposableEffect(model) {
            model.dailyBriefHostReady = true
            onDispose { model.dailyBriefHostReady = false }
        }
        MainWindow(model, prefs, onExit = exit)
        TrayHost(model, prefs, onActiveChange = model::trayAvailabilityChanged, onExit = exit)
        if (model.settingsWindowOpen) SettingsWindow(model, prefs)
        if (model.cliTasksWindowOpen) CliTasksWindow(model, prefs)
        if (model.lifiWindowOpen) LifiWindow(model, prefs)
        if (model.dailyBriefOpen) DailyBriefWindow(model, prefs)
        // region 04：专注计时窗（位置放在应用级，关掉再打开还在原处）
        val focusWindowState = rememberFocusTimerWindowState()
        if (model.focusWindowOpen) FocusTimerWindow(model, prefs, focusWindowState)
        // endregion 04
    }
}

/**
 * 启动失败的原因：异常的描述，没有描述时为「未知错误」（同 Mac）。
 * Java 的文件异常没有系统说明时 message 只是路径（Mac 的 localizedDescription 是一句话），补成一句话：没有权限、找不到、
 * 已有同名文件、不是文件夹，其余为「无法访问 …」；Windows 不接受的路径写明「路径 … 无效」。类初始化失败时用其原因。
 * 数据文件夹所在的盘不在了时 `Files.createDirectories` 抛的是带 JDK 英文说明的 [FileSystemException]（[MISSING_ROOT_REASON]），
 * 同样用「找不到 …」；`--deadliner-data-dir` 坏了（[InvalidLaunchArgumentException]）用 `file.invalidLaunchArgument`。
 */
internal fun startupErrorReason(error: Throwable): String {
    val e = (error as? ExceptionInInitializerError)?.cause ?: error
    return when {
        e is InvalidLaunchArgumentException -> tr("file.invalidLaunchArgument")
        e is AccessDeniedException && e.file != null -> tr("file.accessDenied", e.file)
        e is FileSystemException && e.reason == MISSING_ROOT_REASON && e.file != null -> tr("file.notFound", e.file)
        e is FileSystemException && e.reason.isNullOrBlank() && e.file != null -> when (e) {
            is NoSuchFileException -> tr("file.notFound", e.file)
            is FileAlreadyExistsException -> tr("file.alreadyExists", e.file)
            is NotDirectoryException -> tr("file.notDirectory", e.file)
            else -> tr("file.unavailable", e.file)
        }
        e is InvalidPathException -> tr("file.invalidPath", e.input)
        else -> e.message?.takeIf { it.isNotBlank() } ?: tr("未知错误")
    }
}

/**
 * `Files.createDirectories` 向上找不到任何已有的文件夹（连盘的根都不存在：盘符没有映射、U 盘已拔出）时抛出的
 * `FileSystemException` 的 reason，是 JDK 写死的英文（zulu-21 `java/nio/file/Files.java` createDirectories），不是系统说明。
 */
internal const val MISSING_ROOT_REASON = "Unable to determine if root directory exists"

/** 启动第一步（数据目录 → 单实例锁 → 诊断日志）的结果。 */
internal sealed interface StartupPrelude {
    /** 数据目录可用，拿到了单实例锁；诊断日志接上了，或接不上时已记下警告。 */
    class Ready(val root: Path, val instance: SingleInstance) : StartupPrelude

    /** 已有实例在运行，已通知它把主窗口带到前台。 */
    data object AlreadyRunning : StartupPrelude

    /**
     * 数据目录不可用（建不了、不可写、所在的盘不在了，或 `--deadliner-data-dir` 无效），也就没有单实例锁。
     * [reason] 是错误窗口里的原因。
     */
    class Failed(val reason: String) : StartupPrelude
}

/**
 * 打开数据目录、拿单实例锁、接诊断日志，都不抛出。
 * - 数据目录或单实例锁失败：返回 [StartupPrelude.Failed]，由错误窗口显示「数据库打开失败：<原因>」（Mac 在
 *   `MacCoreContainer.makeDefault()` 里建目录，失败同样落到这一行，DeadlinerApp.swift:135-143、270-274）。
 *   无效的 `--deadliner-data-dir` 不回退到默认目录。
 * - 诊断日志接不上：照常启动（Mac `Diagnostics.configureCoreLog` 里是 `try?`，Diagnostics.swift:22）。
 * 这两种情况下 stderr 都没接到诊断日志（javaw 没有控制台），所以另写一份到 [fallbackLog]
 * （默认 `%TEMP%\Deadliner-startup-error.log`，只留最近一次），写不了就算了。
 * [resolveRoot]、[configureLog] 只给测试替换：真实的会改进程级状态（数据目录覆盖、stderr）。
 */
internal fun prepareStartup(
    args: Array<String>,
    fallbackLog: Path? = defaultStartupFailureLog(),
    resolveRoot: (Array<String>) -> Path = AppPaths::startupRoot,
    configureLog: (Path) -> Unit = { Diagnostics.configureCoreLog(it) },
): StartupPrelude {
    fun report(line: String) {
        System.err.println(line)
        fallbackLog?.let { writeStartupFailureLog(it, line) }
    }
    // 类初始化失败（ExceptionInInitializerError、NoClassDefFoundError）是 Error 而不是 Exception，同样要落到错误窗口；内存耗尽等虚拟机错误照常抛出。
    val (root, instance) = try {
        val root = resolveRoot(args)
        root to (SingleInstance.acquire(root) ?: return StartupPrelude.AlreadyRunning)
    } catch (e: Throwable) {
        if (e is VirtualMachineError) throw e
        report("[ERROR][startup] data directory unavailable: ${e::class.qualifiedName}: ${e.message ?: e.cause}")
        return StartupPrelude.Failed(startupErrorReason(e))
    }
    try {
        configureLog(root)
    } catch (e: Throwable) {
        if (e is VirtualMachineError) throw e
        report("[WARN][startup] diagnostics log unavailable: ${e::class.qualifiedName}: ${e.message}")
    }
    return StartupPrelude.Ready(root, instance)
}

internal const val STARTUP_FAILURE_LOG = "Deadliner-startup-error.log"

private fun defaultStartupFailureLog(): Path? =
    runCatching { Path.of(System.getProperty("java.io.tmpdir"), STARTUP_FAILURE_LOG) }.getOrNull()

/** 覆盖写入（只留最近一次失败）；时间用 ISO-8601 UTC。写不了时不影响错误窗口。 */
internal fun writeStartupFailureLog(file: Path, line: String) {
    runCatching {
        Files.writeString(
            file, "${Instant.now()} $line\n", StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS,
        )
    }
}

/** 数据目录不可用时只有错误窗口：没有单实例锁、设置、数据库、托盘和通知，外观用默认值。 */
private fun showDataDirectoryError(failure: StartupPrelude.Failed) {
    application {
        StartupErrorWindow(AppearancePrefs(), instance = null, onExit = { exitApplication() }) {
            DatabaseErrorContent(failure.reason)
        }
    }
}

/**
 * 启动失败时的主窗口：数据目录不可用、数据库打不开是「数据库打开失败：<原因>」（同 Mac），`settings.json` 读不了时只有原因
 * （Mac 没有这种情况）。[instance] 为 null（没拿到单实例锁）时不响应再次启动。
 */
@Composable
private fun ApplicationScope.StartupErrorWindow(prefs: AppearancePrefs, instance: SingleInstance?, onExit: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberWindowState(size = MainWindowMetrics.defaultSize, position = WindowPosition(Alignment.Center))
    Window(onCloseRequest = onExit, state = state, title = MainWindowMetrics.TITLE) {
        MinimumContentSize(MainWindowMetrics.minContent.width.value.toInt(), MainWindowMetrics.minContent.height.value.toInt())
        var activation by remember { mutableIntStateOf(0) }
        BringToFrontOn(activation)
        if (instance != null) DisposableEffect(instance) {
            instance.onActivate = { SwingUtilities.invokeLater { activation += 1 } }
            onDispose { instance.onActivate = {} }
        }
        DeadlinerTheme(prefs) { content() }
    }
}
